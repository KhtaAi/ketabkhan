package com.ketabkhan.app.data.model.remote

import com.ketabkhan.app.data.model.ModelImportSource
import com.ketabkhan.app.data.model.ModelImporter
import com.ketabkhan.app.data.model.ModelManifest
import com.ketabkhan.app.domain.text.PersianDigits
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.UUID
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

data class ModelDownloadProgress(
  val phaseLabel: String,
  val currentFilePath: String,
  val currentFileIndex: Int,
  val totalFiles: Int,
  val currentFileBytes: Long,
  val currentFileTotalBytes: Long,
  val totalDownloadedBytes: Long,
  val totalExpectedBytes: Long,
  val attempt: Int = 1,
) {
  val overallFraction: Float?
    get() = when {
      totalExpectedBytes > 0L -> (totalDownloadedBytes.toFloat() / totalExpectedBytes.toFloat()).coerceIn(0f, 1f)
      totalFiles > 0 -> ((currentFileIndex - 1).coerceAtLeast(0).toFloat() / totalFiles.toFloat()).coerceIn(0f, 1f)
      else -> null
    }

  val currentFileFraction: Float?
    get() = if (currentFileTotalBytes > 0L) {
      (currentFileBytes.toFloat() / currentFileTotalBytes.toFloat()).coerceIn(0f, 1f)
    } else {
      null
    }
}

sealed interface ModelDownloadResult {
  data class Success(
    val manifest: ModelManifest,
    val modelDir: File,
  ) : ModelDownloadResult

  data class Failure(
    val message: String,
  ) : ModelDownloadResult
}

/**
 * Downloads planned Hugging Face model files sequentially on Dispatchers.IO with:
 * - Bearer Authorization header ONLY (never in URL)
 * - HTTP Range resume when supported
 * - Exponential backoff retries (up to 3 attempts on transient errors)
 * - Per-file & overall progress + instant coroutine cancellation
 * - Full size + SHA-256 verification followed by ModelPackageValidator + cleanup on any abort/failure
 */
class ModelDownloadManager(
  private val client: HuggingFaceClient,
  private val importer: ModelImporter,
  private val availableSpaceProvider: (File) -> Long = { dir -> ModelImporter.defaultAvailableSpaceBytes(dir) },
  private val retryDelayMillisProvider: (Int) -> Long = { attempt -> 1_000L * (1L shl (attempt - 1)) },
) {

  suspend fun downloadAndValidate(
    plan: ModelDownloadPlan,
    token: String?,
    modelsRootDir: File,
    onProgress: suspend (ModelDownloadProgress) -> Unit = {},
  ): ModelDownloadResult = withContext(Dispatchers.IO) {
    if (plan.selectedFiles.isEmpty()) {
      return@withContext ModelDownloadResult.Failure(
        "هیچ فایلی در برنامهٔ دانلود انتخاب نشده است."
      )
    }
    if (plan.selectedFiles.size > ModelImporter.MAX_IMPORT_ENTRIES) {
      return@withContext ModelDownloadResult.Failure(
        "تعداد فایل‌های انتخابی بیش از سقف مجاز (${PersianDigits.formatInt(ModelImporter.MAX_IMPORT_ENTRIES)}) است."
      )
    }
    if (plan.totalSelectedBytes > ModelImporter.MAX_IMPORT_TOTAL_BYTES) {
      return@withContext ModelDownloadResult.Failure(
        "حجم کل فایل‌های انتخاب‌شده از سقف مجاز فراتر است."
      )
    }

    val requiredBytes = if (plan.totalSelectedBytes > 0L) {
      plan.totalSelectedBytes + ModelImporter.SPACE_SAFETY_MARGIN_BYTES
    } else {
      ModelImporter.DEFAULT_MIN_REQUIRED_FREE_BYTES
    }

    modelsRootDir.mkdirs()
    val freeBytes = availableSpaceProvider(modelsRootDir)
    if (freeBytes < requiredBytes) {
      return@withContext ModelDownloadResult.Failure(
        "فضای خالی حافظه برای دانلود مدل کافی نیست (نیاز به حداقل ${PersianDigits.formatFileSize(requiredBytes)}، فضای آزاد: ${PersianDigits.formatFileSize(freeBytes)})."
      )
    }

    val modelId = UUID.randomUUID().toString()
    val stagingDir = File(modelsRootDir, ".staging_$modelId")
    val targetModelDir = File(modelsRootDir, modelId)
    val verifiedCacheRoot = File(modelsRootDir, VERIFIED_CACHE_ROOT_DIR)
    val verifiedCacheDir = File(verifiedCacheRoot, sha256OfString("${plan.repoId}@${plan.revision}"))
    val verifiedFiles = mutableSetOf<String>()
    var committed = false

    try {
      stagingDir.mkdirs()
      val totalExpected = plan.totalSelectedBytes
      var completedBytesSoFar = 0L
      val totalFiles = plan.selectedFiles.size

      for ((index, plannedFile) in plan.selectedFiles.withIndex()) {
        coroutineContext.ensureActive()
        val destFile = resolveSafeChildFile(stagingDir, plannedFile.remotePath)
        val partFile = File(destFile.parentFile, "${destFile.name}.part")
        destFile.parentFile?.mkdirs()

        val cachedVerifiedBytes = tryReuseVerifiedFile(
          plannedFile = plannedFile,
          destFile = destFile,
          partFile = partFile,
          verifiedCacheDir = verifiedCacheDir,
        )
        if (cachedVerifiedBytes != null) {
          verifiedFiles += plannedFile.remotePath
          completedBytesSoFar += cachedVerifiedBytes
          onProgress(
            ModelDownloadProgress(
              phaseLabel = VERIFIED_CACHE_HIT_PHASE_LABEL,
              currentFilePath = plannedFile.remotePath,
              currentFileIndex = index + 1,
              totalFiles = totalFiles,
              currentFileBytes = cachedVerifiedBytes,
              currentFileTotalBytes = plannedFile.sizeBytes,
              totalDownloadedBytes = completedBytesSoFar,
              totalExpectedBytes = totalExpected,
            )
          )
          continue
        }

        val headerSha256 = downloadSingleFileWithRetry(
          repoId = plan.repoId,
          revision = plan.revision,
          plannedFile = plannedFile,
          partFile = partFile,
          token = token,
          fileIndex = index + 1,
          totalFiles = totalFiles,
          completedBytesBeforeFile = completedBytesSoFar,
          totalExpectedBytes = totalExpected,
          onProgress = onProgress,
        )

        coroutineContext.ensureActive()

        val actualSize = partFile.length()
        if (plannedFile.sizeBytes > 0L && actualSize != plannedFile.sizeBytes) {
          throw IllegalStateException(
            "اندازهٔ فایل دانلودشده «${plannedFile.remotePath}» با اندازهٔ مخزن هم‌خوانی ندارد " +
              "(${PersianDigits.formatFileSize(actualSize)} به جای ${PersianDigits.formatFileSize(plannedFile.sizeBytes)})."
          )
        }

        val expectedSha256 = plannedFile.sha256?.takeIf { HuggingFaceClient.isValidSha256Hex(it) }
          ?: headerSha256?.takeIf { HuggingFaceClient.isValidSha256Hex(it) }
        var verifiedSha256: String? = null
        if (expectedSha256 != null) {
          onProgress(
            ModelDownloadProgress(
              phaseLabel = "در حال بررسی اصالت و هش SHA-256 فایل...",
              currentFilePath = plannedFile.remotePath,
              currentFileIndex = index + 1,
              totalFiles = totalFiles,
              currentFileBytes = actualSize,
              currentFileTotalBytes = plannedFile.sizeBytes,
              totalDownloadedBytes = completedBytesSoFar + actualSize,
              totalExpectedBytes = totalExpected,
            )
          )
          val actualSha256 = computeSha256Hex(partFile)
          if (!actualSha256.equals(expectedSha256, ignoreCase = true)) {
            partFile.delete()
            throw IllegalStateException(
              "ناسازگاری هش SHA-256 در فایل «${plannedFile.remotePath}»؛ فایل ناقص یا تغییریافته است."
            )
          }
          verifiedSha256 = actualSha256
        }

        if (destFile.exists()) destFile.delete()
        if (!partFile.renameTo(destFile)) {
          partFile.copyTo(destFile, overwrite = true)
          partFile.delete()
        }
        verifiedFiles += plannedFile.remotePath
        if (plannedFile.sizeBytes > 0L && actualSize == plannedFile.sizeBytes) {
          val shaToRecord = verifiedSha256 ?: computeSha256Hex(destFile)
          persistToVerifiedCache(
            verifiedCacheDir = verifiedCacheDir,
            relativePath = plannedFile.remotePath,
            sourceFile = destFile,
            sha256Hex = shaToRecord,
          )
        }
        completedBytesSoFar += if (plannedFile.sizeBytes > 0L) plannedFile.sizeBytes else actualSize
      }

      onProgress(
        ModelDownloadProgress(
          phaseLabel = "در حال اعتبارسنجی ساختار و سرآیند مدل...",
          currentFilePath = "",
          currentFileIndex = totalFiles,
          totalFiles = totalFiles,
          currentFileBytes = 0L,
          currentFileTotalBytes = 0L,
          totalDownloadedBytes = totalExpected,
          totalExpectedBytes = totalExpected,
        )
      )

      coroutineContext.ensureActive()
      val displayName = plan.repoId.substringAfterLast('/').ifBlank { plan.repoId }
      val outcome = importer.finalizeValidatedPackage(
        modelId = modelId,
        displayName = displayName,
        stagingDir = stagingDir,
        targetModelDir = targetModelDir,
        importSource = ModelImportSource.HUGGING_FACE,
        sourceRepoId = plan.repoId,
        sourceRevision = plan.revision,
        preferExplicitDisplayName = true,
      )

      when (outcome) {
        is com.ketabkhan.app.data.model.ModelImportResult.Success -> {
          committed = true
          cleanupVerifiedCache(verifiedCacheDir, verifiedCacheRoot)
          ModelDownloadResult.Success(
            manifest = outcome.manifest,
            modelDir = outcome.modelDir,
          )
        }
        is com.ketabkhan.app.data.model.ModelImportResult.Failure -> {
          cleanupVerifiedCache(verifiedCacheDir, verifiedCacheRoot)
          ModelDownloadResult.Failure(HfTokenStore.redactToken(outcome.message, token))
        }
      }
    } catch (e: CancellationException) {
      withContext(NonCancellable) {
        stagingDir.deleteRecursively()
        targetModelDir.deleteRecursively()
      }
      throw e
    } catch (t: Throwable) {
      withContext(NonCancellable) {
        stagingDir.deleteRecursively()
        targetModelDir.deleteRecursively()
      }
      val safeMessage = HfTokenStore.redactToken(
        t.message?.takeIf { it.isNotBlank() } ?: "خطا در دانلود یا بررسی بستهٔ مدل.",
        token,
      )
      ModelDownloadResult.Failure(safeMessage)
    } finally {
      if (!committed) {
        stagingDir.deleteRecursively()
      }
    }
  }

  private fun tryReuseVerifiedFile(
    plannedFile: PlannedDownloadFile,
    destFile: File,
    partFile: File,
    verifiedCacheDir: File,
  ): Long? {
    val expectedSize = plannedFile.sizeBytes
    if (expectedSize <= 0L) return null
    val plannedSha = plannedFile.sha256?.takeIf { HuggingFaceClient.isValidSha256Hex(it) }

    if (destFile.isFile && destFile.length() == expectedSize && plannedSha != null) {
      val actualSha = runCatching { computeSha256Hex(destFile) }.getOrNull()
      if (actualSha != null && actualSha.equals(plannedSha, ignoreCase = true)) {
        if (partFile.exists()) partFile.delete()
        return expectedSize
      }
    }

    if (!verifiedCacheDir.isDirectory) return null
    val cachedFile = resolveSafeChildFile(verifiedCacheDir, plannedFile.remotePath)
    if (!cachedFile.isFile || cachedFile.length() != expectedSize) return null

    val expectedShaForCached = plannedSha ?: run {
      val metaFile = File(cachedFile.parentFile, "${cachedFile.name}$VERIFIED_META_SUFFIX")
      if (!metaFile.isFile) return null
      runCatching { metaFile.readText(Charsets.UTF_8).trim() }
        .getOrNull()
        ?.takeIf { HuggingFaceClient.isValidSha256Hex(it) }
        ?: return null
    }

    val cachedSha = runCatching { computeSha256Hex(cachedFile) }.getOrNull() ?: return null
    if (!cachedSha.equals(expectedShaForCached, ignoreCase = true)) {
      cachedFile.delete()
      File(cachedFile.parentFile, "${cachedFile.name}$VERIFIED_META_SUFFIX").delete()
      return null
    }

    destFile.parentFile?.mkdirs()
    cachedFile.copyTo(destFile, overwrite = true)
    if (partFile.exists()) partFile.delete()
    return expectedSize
  }

  private fun persistToVerifiedCache(
    verifiedCacheDir: File,
    relativePath: String,
    sourceFile: File,
    sha256Hex: String,
  ) {
    runCatching {
      val cachedFile = resolveSafeChildFile(verifiedCacheDir, relativePath)
      cachedFile.parentFile?.mkdirs()
      val tmpFile = File(cachedFile.parentFile, "${cachedFile.name}.tmp")
      sourceFile.copyTo(tmpFile, overwrite = true)
      if (cachedFile.exists()) cachedFile.delete()
      if (!tmpFile.renameTo(cachedFile)) {
        tmpFile.copyTo(cachedFile, overwrite = true)
        tmpFile.delete()
      }
      val metaFile = File(cachedFile.parentFile, "${cachedFile.name}$VERIFIED_META_SUFFIX")
      metaFile.writeText(sha256Hex.lowercase(), Charsets.UTF_8)
    }
  }

  private fun cleanupVerifiedCache(verifiedCacheDir: File, verifiedCacheRoot: File) {
    runCatching {
      verifiedCacheDir.deleteRecursively()
      if (verifiedCacheRoot.isDirectory && verifiedCacheRoot.listFiles().isNullOrEmpty()) {
        verifiedCacheRoot.delete()
      }
    }
  }

  private suspend fun downloadSingleFileWithRetry(
    repoId: String,
    revision: String,
    plannedFile: PlannedDownloadFile,
    partFile: File,
    token: String?,
    fileIndex: Int,
    totalFiles: Int,
    completedBytesBeforeFile: Long,
    totalExpectedBytes: Long,
    onProgress: suspend (ModelDownloadProgress) -> Unit,
  ): String? {
    val buffer = ByteArray(DOWNLOAD_BUFFER_SIZE)
    var attempt = 1
    var transientFailures = 0
    var rangeResetFailures = 0

    while (true) {
      coroutineContext.ensureActive()
      var usedRangeOffset = false
      try {
        val existingBytes = if (partFile.exists()) partFile.length() else 0L
        if (plannedFile.sizeBytes > 0L && existingBytes == plannedFile.sizeBytes) {
          onProgress(
            ModelDownloadProgress(
              phaseLabel = "در حال دریافت فایل‌های مدل...",
              currentFilePath = plannedFile.remotePath,
              currentFileIndex = fileIndex,
              totalFiles = totalFiles,
              currentFileBytes = existingBytes,
              currentFileTotalBytes = plannedFile.sizeBytes,
              totalDownloadedBytes = completedBytesBeforeFile + existingBytes,
              totalExpectedBytes = totalExpectedBytes,
              attempt = attempt,
            )
          )
          return null
        }

        val resumeOffset = if (plannedFile.sizeBytes > 0L && existingBytes in 1 until plannedFile.sizeBytes) {
          existingBytes
        } else {
          if (partFile.exists()) partFile.delete()
          0L
        }
        usedRangeOffset = resumeOffset > 0L

        client.openFileDownloadStream(
          repoId = repoId,
          revision = revision,
          remotePath = plannedFile.remotePath,
          token = token,
          resumeFromByte = resumeOffset,
        ).use { stream ->
          val isPartial = stream.statusCode == java.net.HttpURLConnection.HTTP_PARTIAL && resumeOffset > 0L
          val startByte = if (isPartial) resumeOffset else 0L
          val fileTotal = plannedFile.sizeBytes.takeIf { it > 0L }
            ?: stream.totalExpectedBytes
            ?: 0L

          var currentFileWritten = startByte
          var lastReportedBytes = -1L

          FileOutputStream(partFile, isPartial).use { output ->
            val input = stream.inputStream
            while (true) {
              coroutineContext.ensureActive()
              val read = input.read(buffer)
              if (read <= 0) break
              output.write(buffer, 0, read)
              currentFileWritten += read

              if (
                currentFileWritten - lastReportedBytes >= PROGRESS_NOTIFY_STEP_BYTES ||
                (fileTotal > 0L && currentFileWritten >= fileTotal)
              ) {
                lastReportedBytes = currentFileWritten
                onProgress(
                  ModelDownloadProgress(
                    phaseLabel = "در حال دریافت فایل‌های مدل...",
                    currentFilePath = plannedFile.remotePath,
                    currentFileIndex = fileIndex,
                    totalFiles = totalFiles,
                    currentFileBytes = currentFileWritten,
                    currentFileTotalBytes = fileTotal,
                    totalDownloadedBytes = completedBytesBeforeFile + currentFileWritten,
                    totalExpectedBytes = totalExpectedBytes,
                    attempt = attempt,
                  )
                )
              }
            }
            output.flush()
          }
          if (fileTotal > 0L && currentFileWritten < fileTotal) {
            throw IOException(
              "ارتباط شبکه پیش از تکمیل دریافت «${plannedFile.remotePath}» قطع شد."
            )
          }
          return stream.responseSha256
        }
      } catch (e: CancellationException) {
        throw e
      } catch (e: HuggingFaceClientException) {
        if (HuggingFaceClient.isContentRangeMismatch(e) && usedRangeOffset) {
          partFile.delete()
          rangeResetFailures += 1
          if (rangeResetFailures > MAX_RANGE_RESET_ATTEMPTS) {
            throw e
          }
          attempt += 1
          continue
        }
        if (e.httpCode == 416) {
          partFile.delete()
        }
        val isTransient = e.kind == HuggingFaceClientException.Kind.NETWORK ||
          e.kind == HuggingFaceClientException.Kind.RATE_LIMITED ||
          e.kind == HuggingFaceClientException.Kind.SERVER
        transientFailures += 1
        if (!isTransient || transientFailures >= MAX_RETRY_ATTEMPTS) {
          throw e
        }
      } catch (t: Throwable) {
        transientFailures += 1
        if (transientFailures >= MAX_RETRY_ATTEMPTS) {
          throw t
        }
      }

      val delayMs = retryDelayMillisProvider(transientFailures).coerceAtLeast(0L)
      if (delayMs > 0L) {
        delay(delayMs)
      }
      attempt += 1
    }
  }

  private fun resolveSafeChildFile(baseDir: File, relativePath: String): File {
    if (!HuggingFaceClient.isSafeRelativePath(relativePath)) {
      throw SecurityException("مسیر غیرمجاز در فایل دانلودی: $relativePath")
    }
    val file = File(baseDir, relativePath)
    val baseCanonical = baseDir.canonicalPath + File.separator
    val targetCanonical = file.canonicalPath
    if (!targetCanonical.startsWith(baseCanonical)) {
      throw SecurityException("مسیر غیرمجاز خارج از پوشهٔ مقصد: $relativePath")
    }
    return file
  }

  companion object {
    const val MAX_RETRY_ATTEMPTS = 3
    private const val MAX_RANGE_RESET_ATTEMPTS = 3
    private const val DOWNLOAD_BUFFER_SIZE = 32 * 1024
    private const val PROGRESS_NOTIFY_STEP_BYTES = 64 * 1024L
    private const val VERIFIED_CACHE_ROOT_DIR = ".hf_verified_cache"
    private const val VERIFIED_META_SUFFIX = ".verified.sha256"
    const val VERIFIED_CACHE_HIT_PHASE_LABEL = "فایل تأییدشدهٔ قبلی"

    fun computeSha256Hex(file: File): String {
      val digest = MessageDigest.getInstance("SHA-256")
      val buf = ByteArray(32 * 1024)
      FileInputStream(file).use { input ->
        while (true) {
          val read = input.read(buf)
          if (read <= 0) break
          digest.update(buf, 0, read)
        }
      }
      return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun sha256OfString(value: String): String {
      val digest = MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray(Charsets.UTF_8))
      return digest.joinToString("") { "%02x".format(it) }
    }
  }
}
