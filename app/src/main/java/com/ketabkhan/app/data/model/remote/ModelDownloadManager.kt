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
            throw IllegalStateException(
              "ناسازگاری هش SHA-256 در فایل «${plannedFile.remotePath}»؛ فایل ناقص یا تغییریافته است."
            )
          }
        }

        if (destFile.exists()) destFile.delete()
        if (!partFile.renameTo(destFile)) {
          partFile.copyTo(destFile, overwrite = true)
          partFile.delete()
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
          ModelDownloadResult.Success(
            manifest = outcome.manifest,
            modelDir = outcome.modelDir,
          )
        }
        is com.ketabkhan.app.data.model.ModelImportResult.Failure -> {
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
    var lastError: Throwable? = null
    val buffer = ByteArray(DOWNLOAD_BUFFER_SIZE)

    for (attempt in 1..MAX_RETRY_ATTEMPTS) {
      coroutineContext.ensureActive()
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
        if (e.httpCode == 416) {
          partFile.delete()
        }
        val isTransient = e.kind == HuggingFaceClientException.Kind.NETWORK ||
          e.kind == HuggingFaceClientException.Kind.RATE_LIMITED ||
          e.kind == HuggingFaceClientException.Kind.SERVER
        if (!isTransient || attempt >= MAX_RETRY_ATTEMPTS) {
          throw e
        }
        lastError = e
      } catch (t: Throwable) {
        if (attempt >= MAX_RETRY_ATTEMPTS) {
          throw t
        }
        lastError = t
      }

      val delayMs = retryDelayMillisProvider(attempt).coerceAtLeast(0L)
      if (delayMs > 0L) {
        delay(delayMs)
      }
    }

    throw lastError ?: IllegalStateException("دریافت فایل «${plannedFile.remotePath}» ناموفق بود.")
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
    private const val DOWNLOAD_BUFFER_SIZE = 32 * 1024
    private const val PROGRESS_NOTIFY_STEP_BYTES = 64 * 1024L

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
  }
}
