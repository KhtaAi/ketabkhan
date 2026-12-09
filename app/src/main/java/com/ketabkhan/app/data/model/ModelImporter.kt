package com.ketabkhan.app.data.model

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.StatFs
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import com.ketabkhan.app.domain.text.PersianDigits
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.util.UUID
import java.util.zip.ZipInputStream
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

data class ModelImportProgress(
  val phaseLabel: String,
  val currentFileName: String? = null,
  val copiedBytes: Long = 0L,
  val totalBytes: Long = 0L,
  val copiedFiles: Int = 0,
  val totalFiles: Int = 0,
) {
  val fraction: Float?
    get() = when {
      totalBytes > 0L -> (copiedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
      totalFiles > 0 -> (copiedFiles.toFloat() / totalFiles.toFloat()).coerceIn(0f, 1f)
      else -> null
    }
}

sealed interface ModelImportResult {
  data class Success(
    val manifest: ModelManifest,
    val modelDir: File,
  ) : ModelImportResult

  data class Failure(
    val message: String,
  ) : ModelImportResult
}

/**
 * Handles background SAF folder & ZIP import of TTS model packages into private app storage
 * with Zip-Slip defense, entry/size limits, free-space check, cancellation, and full cleanup.
 */
class ModelImporter(
  private val context: Context,
  private val validator: ModelPackageValidator = ModelPackageValidator(),
  private val availableSpaceProvider: (File) -> Long = { dir -> defaultAvailableSpaceBytes(dir) },
  private val minFallbackRequiredSpaceBytes: Long = DEFAULT_MIN_REQUIRED_FREE_BYTES,
) {

  private data class SafTreeFileEntry(
    val uri: Uri,
    val relativePath: String,
    val sizeBytes: Long,
  )

  suspend fun importFromFolder(
    treeUri: Uri,
    modelsRootDir: File,
    onProgress: suspend (ModelImportProgress) -> Unit = {},
  ): ModelImportResult = withContext(Dispatchers.IO) {
    takePersistableReadPermission(treeUri)

    val modelId = UUID.randomUUID().toString()
    val stagingDir = File(modelsRootDir, ".staging_$modelId")
    val targetModelDir = File(modelsRootDir, modelId)
    var committed = false

    try {
      modelsRootDir.mkdirs()
      onProgress(ModelImportProgress(phaseLabel = "در حال بررسی پوشهٔ انتخاب‌شده..."))

      val rootDocId = DocumentsContract.getTreeDocumentId(treeUri)
      val rootDocUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, rootDocId)
      val folderDisplayName = queryDocumentDisplayName(rootDocUri)
        ?.takeIf { it.isNotBlank() }
        ?: "مدل صوتی فارسی"

      val entries = mutableListOf<SafTreeFileEntry>()
      collectTreeEntries(
        treeUri = treeUri,
        parentDocId = rootDocId,
        relativePrefix = "",
        depth = 0,
        out = entries,
      )

      if (entries.isEmpty()) {
        return@withContext ModelImportResult.Failure(
          "پوشهٔ «$folderDisplayName» خالی است یا دسترسی به فایل‌های آن ممکن نیست."
        )
      }

      if (entries.size > MAX_IMPORT_ENTRIES) {
        return@withContext ModelImportResult.Failure(
          "تعداد فایل‌های پوشه بیش از حد مجاز (${PersianDigits.formatInt(MAX_IMPORT_ENTRIES)}) است."
        )
      }

      val totalSourceBytes = entries.sumOf { it.sizeBytes.coerceAtLeast(0L) }
      if (totalSourceBytes > MAX_IMPORT_TOTAL_BYTES) {
        return@withContext ModelImportResult.Failure(
          "حجم کل بستهٔ مدل از سقف مجاز فراتر است."
        )
      }

      val requiredBytes = if (totalSourceBytes > 0L) {
        totalSourceBytes + SPACE_SAFETY_MARGIN_BYTES
      } else {
        minFallbackRequiredSpaceBytes
      }
      val freeBytes = availableSpaceProvider(modelsRootDir)
      if (freeBytes < requiredBytes) {
        return@withContext ModelImportResult.Failure(
          "فضای خالی حافظه برای وارد کردن مدل کافی نیست (نیاز به حداقل ${PersianDigits.formatFileSize(requiredBytes)}، فضای آزاد: ${PersianDigits.formatFileSize(freeBytes)})."
        )
      }

      stagingDir.mkdirs()
      var copiedBytes = 0L
      var copiedFiles = 0
      val buffer = ByteArray(32 * 1024)

      for (entry in entries) {
        coroutineContext.ensureActive()
        val destFile = resolveSafeChildFile(stagingDir, entry.relativePath)
        destFile.parentFile?.mkdirs()

        onProgress(
          ModelImportProgress(
            phaseLabel = "در حال کپی کردن فایل‌های مدل...",
            currentFileName = destFile.name,
            copiedBytes = copiedBytes,
            totalBytes = totalSourceBytes,
            copiedFiles = copiedFiles,
            totalFiles = entries.size,
          )
        )

        val stream = context.contentResolver.openInputStream(entry.uri)
          ?: throw IllegalStateException("امکان خواندن فایل «${entry.relativePath}» وجود ندارد.")

        stream.use { input ->
          FileOutputStream(destFile).use { output ->
            while (true) {
              coroutineContext.ensureActive()
              val read = input.read(buffer)
              if (read <= 0) break
              copiedBytes += read
              if (copiedBytes > MAX_IMPORT_TOTAL_BYTES) {
                throw IllegalStateException("حجم فایل‌های کپی‌شده از سقف مجاز فراتر رفت.")
              }
              output.write(buffer, 0, read)
            }
            output.flush()
          }
        }
        copiedFiles += 1
      }

      onProgress(
        ModelImportProgress(
          phaseLabel = "در حال اعتبارسنجی ساختار و سرآیند مدل...",
          copiedBytes = copiedBytes,
          totalBytes = totalSourceBytes,
          copiedFiles = copiedFiles,
          totalFiles = entries.size,
        )
      )

      coroutineContext.ensureActive()
      val outcome = finalizeValidatedPackage(
        modelId = modelId,
        displayName = sanitizeDisplayName(folderDisplayName),
        stagingDir = stagingDir,
        targetModelDir = targetModelDir,
        importSource = ModelImportSource.FOLDER,
      )
      committed = outcome is ModelImportResult.Success
      outcome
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
      ModelImportResult.Failure(
        t.message?.takeIf { it.isNotBlank() }
          ?: "خطا در وارد کردن پوشهٔ مدل صوتی."
      )
    } finally {
      if (!committed) {
        stagingDir.deleteRecursively()
      }
    }
  }

  suspend fun importFromZip(
    zipUri: Uri,
    modelsRootDir: File,
    onProgress: suspend (ModelImportProgress) -> Unit = {},
  ): ModelImportResult = withContext(Dispatchers.IO) {
    takePersistableReadPermission(zipUri)
    val (displayName, queriedSize) = queryOpenableMetadata(zipUri)
    importFromZipStream(
      zipStreamProvider = {
        context.contentResolver.openInputStream(zipUri)
          ?: throw IllegalStateException("دسترسی به فایل فشردهٔ انتخاب‌شده امکان‌پذیر نیست.")
      },
      zipDisplayName = displayName,
      zipFileSizeBytes = queriedSize,
      modelsRootDir = modelsRootDir,
      onProgress = onProgress,
    )
  }

  suspend fun importFromZipStream(
    zipStreamProvider: () -> InputStream,
    zipDisplayName: String,
    zipFileSizeBytes: Long,
    modelsRootDir: File,
    onProgress: suspend (ModelImportProgress) -> Unit = {},
  ): ModelImportResult = withContext(Dispatchers.IO) {
    val modelId = UUID.randomUUID().toString()
    val stagingDir = File(modelsRootDir, ".staging_$modelId")
    val targetModelDir = File(modelsRootDir, modelId)
    var committed = false

    try {
      modelsRootDir.mkdirs()

      val requiredBytes = if (zipFileSizeBytes > 0L) {
        zipFileSizeBytes + SPACE_SAFETY_MARGIN_BYTES
      } else {
        minFallbackRequiredSpaceBytes
      }
      val freeBytes = availableSpaceProvider(modelsRootDir)
      if (freeBytes < requiredBytes) {
        return@withContext ModelImportResult.Failure(
          "فضای خالی حافظه برای استخراج فایل فشرده کافی نیست (نیاز به حداقل ${PersianDigits.formatFileSize(requiredBytes)}، فضای آزاد: ${PersianDigits.formatFileSize(freeBytes)})."
        )
      }

      onProgress(
        ModelImportProgress(
          phaseLabel = "در حال استخراج فایل فشردهٔ مدل...",
          currentFileName = zipDisplayName,
          totalBytes = zipFileSizeBytes.coerceAtLeast(0L),
        )
      )

      stagingDir.mkdirs()
      val destCanonicalPrefix = stagingDir.canonicalPath + File.separator

      var entryCount = 0
      var extractedBytes = 0L
      val buffer = ByteArray(32 * 1024)

      zipStreamProvider().use { rawStream ->
        val buffered = BufferedInputStream(rawStream)
        buffered.mark(4)
        val sig = ByteArray(2)
        val sigRead = buffered.read(sig)
        buffered.reset()
        if (sigRead < 2 || sig[0] != 'P'.code.toByte() || sig[1] != 'K'.code.toByte()) {
          return@withContext ModelImportResult.Failure(
            "فایل «$zipDisplayName» یک فایل فشردهٔ ZIP معتبر نیست."
          )
        }

        ZipInputStream(buffered).use { zis ->
          while (true) {
            coroutineContext.ensureActive()
            val entry = zis.nextEntry ?: break
            entryCount += 1
            if (entryCount > MAX_IMPORT_ENTRIES) {
              throw IllegalStateException(
                "تعداد فایل‌های داخل فایل فشرده بیش از سقف مجاز (${PersianDigits.formatInt(MAX_IMPORT_ENTRIES)}) است."
              )
            }

            val entryName = entry.name
            if (isUnsafeZipEntryName(entryName)) {
              throw SecurityException(
                "مسیر ناامن در فایل فشرده شناسایی شد (Zip-Slip): $entryName"
              )
            }

            val targetFile = File(stagingDir, entryName)
            val targetCanonical = targetFile.canonicalPath
            if (!targetCanonical.startsWith(destCanonicalPrefix) && targetCanonical != stagingDir.canonicalPath) {
              throw SecurityException(
                "مسیر غیرمجاز خارج از پوشهٔ مقصد در فایل فشرده شناسایی شد (Zip-Slip): $entryName"
              )
            }

            if (isIgnoredZipPath(entryName)) {
              zis.closeEntry()
              continue
            }

            if (entry.isDirectory) {
              targetFile.mkdirs()
              zis.closeEntry()
              continue
            }

            targetFile.parentFile?.mkdirs()
            onProgress(
              ModelImportProgress(
                phaseLabel = "در حال استخراج فایل فشرده...",
                currentFileName = targetFile.name,
                copiedBytes = extractedBytes,
                totalBytes = zipFileSizeBytes.coerceAtLeast(0L),
                copiedFiles = entryCount,
              )
            )

            FileOutputStream(targetFile).use { output ->
              while (true) {
                coroutineContext.ensureActive()
                val read = zis.read(buffer)
                if (read <= 0) break
                extractedBytes += read
                if (extractedBytes > MAX_IMPORT_TOTAL_BYTES) {
                  throw IllegalStateException(
                    "حجم استخراج‌شدهٔ فایل فشرده از سقف مجاز (${PersianDigits.formatFileSize(MAX_IMPORT_TOTAL_BYTES)}) بیشتر شد."
                  )
                }
                output.write(buffer, 0, read)
              }
              output.flush()
            }
            zis.closeEntry()
          }
        }
      }

      if (entryCount == 0) {
        return@withContext ModelImportResult.Failure(
          "فایل فشردهٔ «$zipDisplayName» خالی است یا فایلی برای استخراج ندارد."
        )
      }

      onProgress(
        ModelImportProgress(
          phaseLabel = "در حال اعتبارسنجی ساختار و سرآیند مدل...",
          copiedBytes = extractedBytes,
          totalBytes = extractedBytes,
          copiedFiles = entryCount,
          totalFiles = entryCount,
        )
      )

      coroutineContext.ensureActive()
      val fallbackName = zipDisplayName
        .removeSuffix(".zip")
        .removeSuffix(".ZIP")
        .ifBlank { "مدل صوتی فارسی" }

      val outcome = finalizeValidatedPackage(
        modelId = modelId,
        displayName = sanitizeDisplayName(fallbackName),
        stagingDir = stagingDir,
        targetModelDir = targetModelDir,
        importSource = ModelImportSource.ZIP,
      )
      committed = outcome is ModelImportResult.Success
      outcome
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
      ModelImportResult.Failure(
        t.message?.takeIf { it.isNotBlank() }
          ?: "خطا در استخراج و بررسی فایل فشردهٔ مدل."
      )
    } finally {
      if (!committed) {
        stagingDir.deleteRecursively()
      }
    }
  }

  fun finalizeValidatedPackage(
    modelId: String,
    displayName: String,
    stagingDir: File,
    targetModelDir: File,
    importSource: ModelImportSource,
    sourceRepoId: String? = null,
    sourceRevision: String? = null,
    preferExplicitDisplayName: Boolean = false,
  ): ModelImportResult {
    val validation = validator.validateDirectory(stagingDir)
    if (validation is ModelPackageValidator.ValidationResult.Invalid) {
      stagingDir.deleteRecursively()
      return ModelImportResult.Failure(validation.errorMessage)
    }

    val valid = validation as ModelPackageValidator.ValidationResult.Valid
    targetModelDir.mkdirs()
    val packageDestDir = File(targetModelDir, "package")

    val sourcePackageDir = valid.packageRoot
    val moved = sourcePackageDir.renameTo(packageDestDir)
    if (!moved) {
      sourcePackageDir.copyRecursively(packageDestDir, overwrite = true)
    }
    stagingDir.deleteRecursively()

    val voices = valid.voiceFiles.map { voice ->
      val realId = voice.file.nameWithoutExtension.trim().ifEmpty { voice.file.name }
      ModelVoiceAsset(
        id = realId,
        displayName = voice.displayName,
        relativePath = voice.relativePath,
        fileSizeBytes = voice.sizeBytes,
      )
    }

    val resolvedDisplayName = if (
      !preferExplicitDisplayName &&
      valid.packageRoot != stagingDir &&
      valid.packageRoot.name.isNotBlank() &&
      !valid.packageRoot.name.equals("phonon", ignoreCase = true)
    ) {
      valid.packageRoot.name
    } else {
      displayName
    }

    val resolvedCheckpointRelativePath =
      (ModelCheckpointResolver.resolve(packageDestDir) as? ModelCheckpointResolver.ResolutionResult.Found)
        ?.relativePath

    val manifest = ModelManifest(
      id = modelId,
      displayName = resolvedDisplayName,
      rootDirPath = targetModelDir.absolutePath,
      weightsRelativePath = valid.weightsRelativePath,
      tokenizerRelativePath = valid.tokenizerRelativePath,
      configRelativePath = valid.configRelativePath,
      phononRelativePath = valid.phononRelativePath,
      checkpointRelativePath = resolvedCheckpointRelativePath,
      totalSizeBytes = valid.totalSizeBytes,
      voices = voices,
      importedAtMillis = System.currentTimeMillis(),
      validationStatus = ModelValidationStatus.VALID,
      validationMessage = if (resolvedCheckpointRelativePath == null) {
        PHONON_CHECKPOINT_INCOMPATIBLE_MESSAGE
      } else {
        null
      },
      importSource = importSource,
      sourceRepoId = sourceRepoId,
      sourceRevision = sourceRevision,
    )

    return ModelImportResult.Success(
      manifest = manifest,
      modelDir = targetModelDir,
    )
  }

  private fun collectTreeEntries(
    treeUri: Uri,
    parentDocId: String,
    relativePrefix: String,
    depth: Int,
    out: MutableList<SafTreeFileEntry>,
  ) {
    if (depth > MAX_TREE_DEPTH || out.size > MAX_IMPORT_ENTRIES) return
    val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
    val projection = arrayOf(
      DocumentsContract.Document.COLUMN_DOCUMENT_ID,
      DocumentsContract.Document.COLUMN_DISPLAY_NAME,
      DocumentsContract.Document.COLUMN_MIME_TYPE,
      DocumentsContract.Document.COLUMN_SIZE,
    )

    context.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
      val idIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
      val nameIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
      val mimeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
      val sizeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)

      while (cursor.moveToNext()) {
        val childId = if (idIdx >= 0) cursor.getString(idIdx) else continue
        val childName = if (nameIdx >= 0) cursor.getString(nameIdx) else continue
        if (childName.isNullOrBlank() || childName.startsWith(".") || childName == "__MACOSX") continue
        if (childName == ".." || childName.contains("/") || childName.contains("\\")) {
          throw SecurityException("نام فایل غیرمجاز در پوشهٔ انتخاب‌شده: $childName")
        }

        val mime = if (mimeIdx >= 0) cursor.getString(mimeIdx) else ""
        val relPath = if (relativePrefix.isEmpty()) childName else "$relativePrefix/$childName"

        if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
          collectTreeEntries(treeUri, childId, relPath, depth + 1, out)
        } else {
          val size = if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) cursor.getLong(sizeIdx) else 0L
          val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, childId)
          out += SafTreeFileEntry(uri = docUri, relativePath = relPath, sizeBytes = size)
          if (out.size > MAX_IMPORT_ENTRIES) return
        }
      }
    }
  }

  private fun resolveSafeChildFile(baseDir: File, relativePath: String): File {
    val file = File(baseDir, relativePath)
    val baseCanonical = baseDir.canonicalPath + File.separator
    val targetCanonical = file.canonicalPath
    if (!targetCanonical.startsWith(baseCanonical)) {
      throw SecurityException("مسیر غیرمجاز خارج از پوشهٔ مقصد: $relativePath")
    }
    return file
  }

  private fun takePersistableReadPermission(uri: Uri) {
    try {
      context.contentResolver.takePersistableUriPermission(
        uri,
        Intent.FLAG_GRANT_READ_URI_PERMISSION,
      )
    } catch (_: SecurityException) {
      // Ignored for providers without persistable grant support; private copy handles durability.
    } catch (_: UnsupportedOperationException) {
      // Ignored.
    }
  }

  private fun queryDocumentDisplayName(docUri: Uri): String? {
    return try {
      context.contentResolver.query(
        docUri,
        arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME),
        null,
        null,
        null,
      )?.use { cursor ->
        if (cursor.moveToFirst()) {
          val idx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
          if (idx >= 0) cursor.getString(idx) else null
        } else {
          null
        }
      }
    } catch (_: Throwable) {
      null
    }
  }

  private fun queryOpenableMetadata(uri: Uri): Pair<String, Long> {
    var displayName: String? = null
    var fileSize = 0L
    try {
      context.contentResolver.query(
        uri,
        arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
        null,
        null,
        null,
      )?.use { cursor ->
        if (cursor.moveToFirst()) {
          val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
          if (nameIdx >= 0) displayName = cursor.getString(nameIdx)
          val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
          if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) fileSize = cursor.getLong(sizeIdx)
        }
      }
    } catch (_: Throwable) {
      // Fallback below
    }
    val resolvedName = displayName?.takeIf { it.isNotBlank() }
      ?: uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
      ?: "model.zip"
    return resolvedName to fileSize
  }

  private fun sanitizeDisplayName(name: String): String {
    return name.replace(Regex("[\\\\/:*?\"<>|]"), "_").trim().ifEmpty { "مدل صوتی فارسی" }
  }

  private fun isIgnoredZipPath(name: String): Boolean {
    val parts = name.split('/', '\\')
    return parts.any { it == "__MACOSX" || (it.startsWith(".") && it != ".") }
  }

  companion object {
    const val MAX_IMPORT_ENTRIES = 1_000
    const val MAX_TREE_DEPTH = 6
    const val MAX_IMPORT_TOTAL_BYTES = 2L * 1024L * 1024L * 1024L // 2 GB cap
    const val SPACE_SAFETY_MARGIN_BYTES = 16L * 1024L * 1024L // 16 MB safety margin
    const val DEFAULT_MIN_REQUIRED_FREE_BYTES = 64L * 1024L * 1024L // 64 MB when source size unknown
    const val PHONON_CHECKPOINT_INCOMPATIBLE_MESSAGE =
      "ساختار بسته معتبر است ولی چک‌پوینت Phonon (config.json + tokenizer.json + وزن‌ها + صداها در یک پوشه) یافت نشد؛ موتور صوتی نیتیو نمی‌تواند این مدل را برای خواندن صوتی بارگذاری کند. مدل سازگار (مانند mehdi-hf/cilla-mini) انتخاب یا بستهٔ دارای پوشهٔ phonon/model وارد کنید."

    fun isUnsafeZipEntryName(entryName: String): Boolean {
      if (entryName.isBlank()) return true
      if (entryName.startsWith("/") || entryName.startsWith("\\")) return true
      if (entryName.length >= 2 && entryName[1] == ':') return true
      if (entryName.contains('\u0000')) return true
      val segments = entryName.split('/', '\\')
      return segments.any { it == ".." }
    }

    fun defaultAvailableSpaceBytes(dir: File): Long {
      dir.mkdirs()
      return runCatching {
        StatFs(dir.absolutePath).availableBytes
      }.getOrElse {
        dir.usableSpace
      }
    }
  }
}
