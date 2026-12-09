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

private data class ResumeCacheManifest(
  val repoId: String,
  val revision: String,
  val entries: List<ResumeCacheEntry>,
)

private data class ResumeCacheEntry(
  val relativePath: String,
  val sizeBytes: Long,
  val expectedSha256: String,
  val verified: Boolean,
  val savedAtMillis: Long,
)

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
    val resumeCacheRoot = File(modelsRootDir, RESUME_CACHE_ROOT_DIR)
    val resumeCacheDir = resumeCacheDirFor(modelsRootDir, plan.repoId, plan.revision)
    pruneOtherResumeCaches(resumeCacheRoot, resumeCacheDir)

    val freeBytes = availableSpaceProvider(modelsRootDir)
    if (freeBytes < requiredBytes) {
      return@withContext ModelDownloadResult.Failure(
        "فضای خالی حافظه برای دانلود مدل کافی نیست (نیاز به حداقل ${PersianDigits.formatFileSize(requiredBytes)}، فضای آزاد: ${PersianDigits.formatFileSize(freeBytes)})."
      )
    }

    val modelId = UUID.randomUUID().toString()
    val stagingDir = File(modelsRootDir, ".staging_$modelId")
    val targetModelDir = File(modelsRootDir, modelId)

    val resolvedExpectedShaByPath = mutableMapOf<String, String>()
    for (f in plan.selectedFiles) {
      f.sha256?.takeIf { HuggingFaceClient.isValidSha256Hex(it) }?.let {
        resolvedExpectedShaByPath[f.remotePath] = it.lowercase()
      }
    }
    var activePlannedFile: PlannedDownloadFile? = null
    var committed = false

    try {
      stagingDir.mkdirs()
      val preloadedVerified = preloadResumeCacheIntoStaging(
        plan = plan,
        stagingDir = stagingDir,
        resumeCacheDir = resumeCacheDir,
        resolvedExpectedShaByPath = resolvedExpectedShaByPath,
      )

      val totalExpected = plan.totalSelectedBytes
      var completedBytesSoFar = 0L
      val totalFiles = plan.selectedFiles.size

      for ((index, plannedFile) in plan.selectedFiles.withIndex()) {
        coroutineContext.ensureActive()
        activePlannedFile = plannedFile
        val destFile = resolveSafeChildFile(stagingDir, plannedFile.remotePath)
        val partFile = File(destFile.parentFile, "${destFile.name}.part")
        destFile.parentFile?.mkdirs()

        val preloadedBytes = preloadedVerified[plannedFile.remotePath]
        if (preloadedBytes != null && destFile.isFile) {
          completedBytesSoFar += preloadedBytes
          onProgress(
            ModelDownloadProgress(
              phaseLabel = VERIFIED_CACHE_HIT_PHASE_LABEL,
              currentFilePath = plannedFile.remotePath,
              currentFileIndex = index + 1,
              totalFiles = totalFiles,
              currentFileBytes = preloadedBytes,
              currentFileTotalBytes = plannedFile.sizeBytes,
              totalDownloadedBytes = completedBytesSoFar,
              totalExpectedBytes = totalExpected,
            )
          )
          activePlannedFile = null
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
          partFile.delete()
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
            partFile.delete()
            throw IllegalStateException(
              "ناسازگاری هش SHA-256 در فایل «${plannedFile.remotePath}»؛ فایل ناقص یا تغییریافته است."
            )
          }
          resolvedExpectedShaByPath[plannedFile.remotePath] = actualSha256.lowercase()
        }

        if (destFile.exists()) destFile.delete()
        if (!partFile.renameTo(destFile)) {
          partFile.copyTo(destFile, overwrite = true)
          partFile.delete()
        }
        activePlannedFile = null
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
          cleanupResumeCache(resumeCacheDir, resumeCacheRoot)
          ModelDownloadResult.Success(
            manifest = outcome.manifest,
            modelDir = outcome.modelDir,
          )
        }
        is com.ketabkhan.app.data.model.ModelImportResult.Failure -> {
          cleanupResumeCache(resumeCacheDir, resumeCacheRoot)
          ModelDownloadResult.Failure(HfTokenStore.redactToken(outcome.message, token))
        }
      }
    } catch (e: CancellationException) {
      withContext(NonCancellable) {
        salvageStagingToResumeCache(
          plan = plan,
          stagingDir = stagingDir,
          resumeCacheDir = resumeCacheDir,
          resumeCacheRoot = resumeCacheRoot,
          resolvedExpectedShaByPath = resolvedExpectedShaByPath,
          allowPartial = true,
          failedFilePath = null,
        )
        stagingDir.deleteRecursively()
        targetModelDir.deleteRecursively()
      }
      throw e
    } catch (t: Throwable) {
      withContext(NonCancellable) {
        activePlannedFile?.let { failed ->
          runCatching {
            val failedDest = resolveSafeChildFile(stagingDir, failed.remotePath)
            File(failedDest.parentFile, "${failedDest.name}.part").delete()
            failedDest.delete()
          }
        }
        salvageStagingToResumeCache(
          plan = plan,
          stagingDir = stagingDir,
          resumeCacheDir = resumeCacheDir,
          resumeCacheRoot = resumeCacheRoot,
          resolvedExpectedShaByPath = resolvedExpectedShaByPath,
          allowPartial = false,
          failedFilePath = activePlannedFile?.remotePath,
        )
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

  private fun pruneOtherResumeCaches(resumeCacheRoot: File, activeResumeCacheDir: File) {
    runCatching {
      if (!resumeCacheRoot.isDirectory) return
      val activeCanonical = activeResumeCacheDir.canonicalPath
      resumeCacheRoot.listFiles()?.forEach { child ->
        if (child.canonicalPath != activeCanonical) {
          child.deleteRecursively()
        }
      }
    }
  }

  private fun preloadResumeCacheIntoStaging(
    plan: ModelDownloadPlan,
    stagingDir: File,
    resumeCacheDir: File,
    resolvedExpectedShaByPath: MutableMap<String, String>,
  ): Map<String, Long> {
    if (!resumeCacheDir.isDirectory) return emptyMap()
    val manifestFile = File(resumeCacheDir, RESUME_MANIFEST_FILE_NAME)
    if (!manifestFile.isFile) {
      resumeCacheDir.deleteRecursively()
      return emptyMap()
    }

    val manifest = readResumeManifest(manifestFile)
    if (manifest == null || manifest.repoId != plan.repoId || manifest.revision != plan.revision) {
      resumeCacheDir.deleteRecursively()
      return emptyMap()
    }

    val plannedByPath = plan.selectedFiles.associateBy { it.remotePath }
    val preloadedVerified = mutableMapOf<String, Long>()
    val seenPaths = mutableSetOf<String>()

    for (entry in manifest.entries) {
      if (!seenPaths.add(entry.relativePath)) continue
      val plannedFile = plannedByPath[entry.relativePath]
      val cachedDest = runCatching { resolveSafeChildFile(resumeCacheDir, entry.relativePath) }.getOrNull()
      val cachedPart = cachedDest?.let { File(it.parentFile, "${it.name}.part") }

      if (plannedFile == null || cachedDest == null || cachedPart == null) {
        cachedDest?.delete()
        cachedPart?.delete()
        continue
      }

      val planSha = plannedFile.sha256?.takeIf { HuggingFaceClient.isValidSha256Hex(it) }

      if (entry.verified) {
        if (!cachedDest.isFile || entry.sizeBytes <= 0L || cachedDest.length() != entry.sizeBytes) {
          cachedDest.delete()
          cachedPart.delete()
          continue
        }
        if (plannedFile.sizeBytes > 0L && entry.sizeBytes != plannedFile.sizeBytes) {
          cachedDest.delete()
          cachedPart.delete()
          continue
        }
        val shaMatchesPlan = if (planSha != null) {
          entry.expectedSha256.equals(planSha, ignoreCase = true) &&
            runCatching { computeSha256Hex(cachedDest).equals(planSha, ignoreCase = true) }.getOrDefault(false)
        } else if (HuggingFaceClient.isValidSha256Hex(entry.expectedSha256)) {
          runCatching { computeSha256Hex(cachedDest).equals(entry.expectedSha256, ignoreCase = true) }.getOrDefault(false)
        } else {
          true
        }
        if (!shaMatchesPlan) {
          cachedDest.delete()
          cachedPart.delete()
          continue
        }

        val stagingDest = resolveSafeChildFile(stagingDir, plannedFile.remotePath)
        val stagingPart = File(stagingDest.parentFile, "${stagingDest.name}.part")
        moveFile(cachedDest, stagingDest)
        if (stagingPart.exists()) stagingPart.delete()
        if (cachedPart.exists()) cachedPart.delete()

        val actualLen = stagingDest.length()
        preloadedVerified[plannedFile.remotePath] = actualLen
        if (HuggingFaceClient.isValidSha256Hex(entry.expectedSha256)) {
          resolvedExpectedShaByPath[plannedFile.remotePath] = entry.expectedSha256.lowercase()
        }
      } else {
        if (!cachedPart.isFile || plannedFile.sizeBytes <= 0L) {
          cachedDest.delete()
          cachedPart.delete()
          continue
        }
        val partLen = cachedPart.length()
        if (partLen !in 1 until plannedFile.sizeBytes || partLen != entry.sizeBytes) {
          cachedDest.delete()
          cachedPart.delete()
          continue
        }
        if (planSha != null && entry.expectedSha256.isNotBlank() &&
          !entry.expectedSha256.equals(planSha, ignoreCase = true)
        ) {
          cachedDest.delete()
          cachedPart.delete()
          continue
        }

        val stagingDest = resolveSafeChildFile(stagingDir, plannedFile.remotePath)
        val stagingPart = File(stagingDest.parentFile, "${stagingDest.name}.part")
        moveFile(cachedPart, stagingPart)
        if (cachedDest.exists()) cachedDest.delete()
      }
    }

    // Clear consumed/stale manifest and leftover files in resumeCacheDir; active state now lives in stagingDir
    resumeCacheDir.deleteRecursively()
    return preloadedVerified
  }

  private fun salvageStagingToResumeCache(
    plan: ModelDownloadPlan,
    stagingDir: File,
    resumeCacheDir: File,
    resumeCacheRoot: File,
    resolvedExpectedShaByPath: Map<String, String>,
    allowPartial: Boolean,
    failedFilePath: String?,
  ) {
    runCatching {
      if (!stagingDir.isDirectory) return
      val salvagedEntries = mutableListOf<ResumeCacheEntry>()
      val now = System.currentTimeMillis()

      for (plannedFile in plan.selectedFiles) {
        if (!allowPartial && plannedFile.remotePath == failedFilePath) {
          break
        }
        val stagingDest = resolveSafeChildFile(stagingDir, plannedFile.remotePath)
        val stagingPart = File(stagingDest.parentFile, "${stagingDest.name}.part")
        val expectedSha = plannedFile.sha256?.takeIf { HuggingFaceClient.isValidSha256Hex(it) }
          ?: resolvedExpectedShaByPath[plannedFile.remotePath]

        if (stagingDest.isFile) {
          val len = stagingDest.length()
          val sizeMatches = len > 0L && (plannedFile.sizeBytes <= 0L || len == plannedFile.sizeBytes)
          if (sizeMatches) {
            val actualSha = runCatching { computeSha256Hex(stagingDest) }.getOrNull()
            val shaMatches = expectedSha == null || (actualSha != null && actualSha.equals(expectedSha, ignoreCase = true))
            if (shaMatches && actualSha != null) {
              val cachedDest = resolveSafeChildFile(resumeCacheDir, plannedFile.remotePath)
              moveFile(stagingDest, cachedDest)
              if (stagingPart.exists()) stagingPart.delete()
              salvagedEntries += ResumeCacheEntry(
                relativePath = plannedFile.remotePath,
                sizeBytes = len,
                expectedSha256 = (expectedSha ?: actualSha).lowercase(),
                verified = true,
                savedAtMillis = now,
              )
              continue
            }
          }
        }

        if (allowPartial && stagingPart.isFile && plannedFile.sizeBytes > 0L) {
          val partLen = stagingPart.length()
          if (partLen in 1 until plannedFile.sizeBytes) {
            val cachedDest = resolveSafeChildFile(resumeCacheDir, plannedFile.remotePath)
            val cachedPart = File(cachedDest.parentFile, "${cachedDest.name}.part")
            moveFile(stagingPart, cachedPart)
            salvagedEntries += ResumeCacheEntry(
              relativePath = plannedFile.remotePath,
              sizeBytes = partLen,
              expectedSha256 = expectedSha?.lowercase().orEmpty(),
              verified = false,
              savedAtMillis = now,
            )
          }
        } else if (stagingPart.exists()) {
          stagingPart.delete()
        }
      }

      if (salvagedEntries.isEmpty()) {
        cleanupResumeCache(resumeCacheDir, resumeCacheRoot)
      } else {
        resumeCacheDir.mkdirs()
        writeResumeManifest(
          manifestFile = File(resumeCacheDir, RESUME_MANIFEST_FILE_NAME),
          manifest = ResumeCacheManifest(
            repoId = plan.repoId,
            revision = plan.revision,
            entries = salvagedEntries,
          ),
        )
      }
    }
  }

  private fun moveFile(source: File, target: File) {
    target.parentFile?.mkdirs()
    if (target.exists()) target.delete()
    if (!source.renameTo(target)) {
      source.copyTo(target, overwrite = true)
      source.delete()
    }
  }

  private fun readResumeManifest(manifestFile: File): ResumeCacheManifest? {
    return runCatching {
      val root = org.json.JSONObject(manifestFile.readText(Charsets.UTF_8))
      val repoId = root.optString("repoId", "")
      val revision = root.optString("revision", "")
      if (repoId.isBlank() || revision.isBlank()) return@runCatching null
      val arr = root.optJSONArray("entries") ?: org.json.JSONArray()
      val list = ArrayList<ResumeCacheEntry>(arr.length())
      for (i in 0 until arr.length()) {
        val obj = arr.optJSONObject(i) ?: continue
        val path = obj.optString("relativePath", "")
        if (path.isBlank() || !HuggingFaceClient.isSafeRelativePath(path)) continue
        list += ResumeCacheEntry(
          relativePath = path,
          sizeBytes = obj.optLong("sizeBytes", -1L),
          expectedSha256 = obj.optString("sha256", ""),
          verified = obj.optBoolean("verified", false),
          savedAtMillis = obj.optLong("savedAtMillis", 0L),
        )
      }
      ResumeCacheManifest(repoId = repoId, revision = revision, entries = list)
    }.getOrNull()
  }

  private fun writeResumeManifest(manifestFile: File, manifest: ResumeCacheManifest) {
    manifestFile.parentFile?.mkdirs()
    val entriesArray = org.json.JSONArray()
    for (entry in manifest.entries) {
      entriesArray.put(
        org.json.JSONObject()
          .put("relativePath", entry.relativePath)
          .put("sizeBytes", entry.sizeBytes)
          .put("sha256", entry.expectedSha256)
          .put("verified", entry.verified)
          .put("savedAtMillis", entry.savedAtMillis)
      )
    }
    val json = org.json.JSONObject()
      .put("repoId", manifest.repoId)
      .put("revision", manifest.revision)
      .put("entries", entriesArray)
    val tmp = File(manifestFile.parentFile, "${manifestFile.name}.tmp")
    tmp.writeText(json.toString(2), Charsets.UTF_8)
    if (manifestFile.exists()) manifestFile.delete()
    if (!tmp.renameTo(manifestFile)) {
      tmp.copyTo(manifestFile, overwrite = true)
      tmp.delete()
    }
  }

  private fun cleanupResumeCache(resumeCacheDir: File, resumeCacheRoot: File) {
    runCatching {
      resumeCacheDir.deleteRecursively()
      if (resumeCacheRoot.isDirectory && resumeCacheRoot.listFiles().isNullOrEmpty()) {
        resumeCacheRoot.delete()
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
    if (!HuggingFaceClient.isSafeRelativePath(relativePath) || relativePath == RESUME_MANIFEST_FILE_NAME) {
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
    const val RESUME_CACHE_ROOT_DIR = ".resume_cache"
    const val RESUME_MANIFEST_FILE_NAME = "resume_manifest.json"
    const val VERIFIED_CACHE_HIT_PHASE_LABEL = "فایل تأییدشدهٔ قبلی"

    fun resumeCacheDirFor(modelsRootDir: File, repoId: String, revision: String): File {
      val root = File(modelsRootDir, RESUME_CACHE_ROOT_DIR)
      val safeRepo = sanitizeCacheKeyPart(repoId)
      val safeRev = sanitizeCacheKeyPart(revision)
      val dir = File(root, "${safeRepo}__${safeRev}")
      val rootCanonical = root.canonicalPath + File.separator
      if (!dir.canonicalPath.startsWith(rootCanonical)) {
        throw SecurityException("مسیر نامعتبر برای کش ازسرگیری")
      }
      return dir
    }

    private fun sanitizeCacheKeyPart(raw: String): String {
      val cleaned = raw.trim()
        .replace("..", "_")
        .replace(Regex("[^A-Za-z0-9._-]+"), "_")
        .trim('_')
      return cleaned.ifEmpty { "default" }
    }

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
