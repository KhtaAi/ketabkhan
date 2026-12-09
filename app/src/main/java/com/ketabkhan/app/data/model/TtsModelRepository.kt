package com.ketabkhan.app.data.model

import android.content.Context
import android.net.Uri
import java.io.File
import java.io.InputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject

sealed interface ModelRepositoryImportOutcome {
  data class Success(val manifest: ModelManifest) : ModelRepositoryImportOutcome
  data class Failure(val message: String) : ModelRepositoryImportOutcome
}

/**
 * Persistent repository for locally imported Persian TTS models stored in private app storage.
 */
class TtsModelRepository(
  private val context: Context,
  private val importer: ModelImporter = ModelImporter(context),
  private val modelsRootOverride: File? = null,
  private val availableSpaceProvider: (File) -> Long = { dir -> ModelImporter.defaultAvailableSpaceBytes(dir) },
) {

  internal val appContext: Context
    get() = context.applicationContext

  private val mutex = Mutex()

  private val modelsRootDir: File
    get() = (modelsRootOverride ?: File(context.filesDir, "tts_models")).apply { mkdirs() }

  private val indexFile: File
    get() = File(modelsRootDir, "models_index.json")

  private val _models = MutableStateFlow<List<ModelManifest>>(emptyList())
  val models: StateFlow<List<ModelManifest>> = _models.asStateFlow()

  private val _activeModelId = MutableStateFlow<String?>(null)
  val activeModelId: StateFlow<String?> = _activeModelId.asStateFlow()

  private val _activeModel = MutableStateFlow<ModelManifest?>(null)
  val activeModel: StateFlow<ModelManifest?> = _activeModel.asStateFlow()

  private val _isLicenseAccepted = MutableStateFlow(false)
  val isLicenseAccepted: StateFlow<Boolean> = _isLicenseAccepted.asStateFlow()

  @Volatile
  private var hasLoadedOnce = false
  private var licenseAcceptedAtMillis: Long? = null

  suspend fun ensureLoaded() {
    if (!hasLoadedOnce) {
      loadModels()
    }
  }

  suspend fun loadModels() {
    withContext(Dispatchers.IO) {
      mutex.withLock {
        val snapshot = readIndexLocked()
        var anyManifestMigrated = false
        val verifiedModels = snapshot.models.mapNotNull { indexed ->
          val modelDir = File(indexed.rootDirPath)
          val perModelManifestFile = File(modelDir, MANIFEST_FILE_NAME)
          val packageDir = File(modelDir, "package")
          if (!modelDir.exists() || !packageDir.exists()) {
            null
          } else {
            val loaded = if (perModelManifestFile.isFile) {
              runCatching {
                ModelManifestJson.fromJson(JSONObject(perModelManifestFile.readText(Charsets.UTF_8)))
              }.getOrDefault(indexed)
            } else {
              indexed
            }
            val migrated = migrateManifestOnLoad(loaded, modelDir)
            if (migrated != loaded) {
              anyManifestMigrated = true
              atomicWriteText(perModelManifestFile, ModelManifestJson.toJson(migrated).toString(2))
            }
            migrated
          }
        }.sortedByDescending { it.importedAtMillis }

        val resolvedActiveId = resolveActiveModelId(snapshot.activeModelId, verifiedModels)
        if (anyManifestMigrated || verifiedModels.size != snapshot.models.size || resolvedActiveId != snapshot.activeModelId) {
          writeIndexLocked(
            ModelsIndexSnapshot(
              activeModelId = resolvedActiveId,
              licenseAccepted = snapshot.licenseAccepted,
              licenseAcceptedAtMillis = snapshot.licenseAcceptedAtMillis,
              models = verifiedModels,
            )
          )
        }

        licenseAcceptedAtMillis = snapshot.licenseAcceptedAtMillis
        _isLicenseAccepted.value = snapshot.licenseAccepted
        _models.value = verifiedModels
        _activeModelId.value = resolvedActiveId
        _activeModel.value = verifiedModels.firstOrNull { it.id == resolvedActiveId }
        hasLoadedOnce = true
      }
    }
  }

  suspend fun acceptLicense() {
    withContext(Dispatchers.IO) {
      mutex.withLock {
        val now = System.currentTimeMillis()
        val snapshot = readIndexLocked()
        val updated = snapshot.copy(
          licenseAccepted = true,
          licenseAcceptedAtMillis = snapshot.licenseAcceptedAtMillis ?: now,
        )
        writeIndexLocked(updated)
        licenseAcceptedAtMillis = updated.licenseAcceptedAtMillis
        _isLicenseAccepted.value = true
      }
    }
  }

  suspend fun importFromFolder(
    treeUri: Uri,
    onProgress: suspend (ModelImportProgress) -> Unit = {},
  ): ModelRepositoryImportOutcome {
    if (!_isLicenseAccepted.value) {
      return ModelRepositoryImportOutcome.Failure(
        "پیش از ایمپورت مدل صوتی، تأیید شرایط لایسنس غیرتجاری الزامی است."
      )
    }

    return when (val result = importer.importFromFolder(treeUri, modelsRootDir, onProgress)) {
      is ModelImportResult.Failure -> ModelRepositoryImportOutcome.Failure(result.message)
      is ModelImportResult.Success -> persistImportedModel(result)
    }
  }

  suspend fun importFromZip(
    zipUri: Uri,
    onProgress: suspend (ModelImportProgress) -> Unit = {},
  ): ModelRepositoryImportOutcome {
    if (!_isLicenseAccepted.value) {
      return ModelRepositoryImportOutcome.Failure(
        "پیش از ایمپورت مدل صوتی، تأیید شرایط لایسنس غیرتجاری الزامی است."
      )
    }

    return when (val result = importer.importFromZip(zipUri, modelsRootDir, onProgress)) {
      is ModelImportResult.Failure -> ModelRepositoryImportOutcome.Failure(result.message)
      is ModelImportResult.Success -> persistImportedModel(result)
    }
  }

  suspend fun importFromZipStream(
    zipStreamProvider: () -> InputStream,
    zipDisplayName: String,
    zipFileSizeBytes: Long,
    onProgress: suspend (ModelImportProgress) -> Unit = {},
  ): ModelRepositoryImportOutcome {
    if (!_isLicenseAccepted.value) {
      return ModelRepositoryImportOutcome.Failure(
        "پیش از ایمپورت مدل صوتی، تأیید شرایط لایسنس غیرتجاری الزامی است."
      )
    }

    return when (
      val result = importer.importFromZipStream(
        zipStreamProvider = zipStreamProvider,
        zipDisplayName = zipDisplayName,
        zipFileSizeBytes = zipFileSizeBytes,
        modelsRootDir = modelsRootDir,
        onProgress = onProgress,
      )
    ) {
      is ModelImportResult.Failure -> ModelRepositoryImportOutcome.Failure(result.message)
      is ModelImportResult.Success -> persistImportedModel(result)
    }
  }

  fun availableStorageBytes(): Long = availableSpaceProvider(modelsRootDir)

  suspend fun downloadFromHuggingFace(
    plan: com.ketabkhan.app.data.model.remote.ModelDownloadPlan,
    token: String?,
    downloadManager: com.ketabkhan.app.data.model.remote.ModelDownloadManager =
      com.ketabkhan.app.data.model.remote.ModelDownloadManager(
        client = com.ketabkhan.app.data.model.remote.HuggingFaceClient(),
        importer = importer,
        availableSpaceProvider = availableSpaceProvider,
      ),
    onProgress: suspend (com.ketabkhan.app.data.model.remote.ModelDownloadProgress) -> Unit = {},
  ): ModelRepositoryImportOutcome {
    if (!_isLicenseAccepted.value) {
      return ModelRepositoryImportOutcome.Failure(
        "پیش از دانلود مدل صوتی، تأیید شرایط لایسنس غیرتجاری الزامی است."
      )
    }

    return when (
      val result = downloadManager.downloadAndValidate(
        plan = plan,
        token = token,
        modelsRootDir = modelsRootDir,
        onProgress = onProgress,
      )
    ) {
      is com.ketabkhan.app.data.model.remote.ModelDownloadResult.Failure ->
        ModelRepositoryImportOutcome.Failure(result.message)
      is com.ketabkhan.app.data.model.remote.ModelDownloadResult.Success ->
        persistImportedModel(
          ModelImportResult.Success(
            manifest = result.manifest,
            modelDir = result.modelDir,
          )
        )
    }
  }

  suspend fun selectActiveModel(modelId: String): Boolean {
    return withContext(Dispatchers.IO) {
      mutex.withLock {
        val snapshot = readIndexLocked()
        val target = snapshot.models.firstOrNull { it.id == modelId } ?: return@withLock false
        val updated = snapshot.copy(activeModelId = target.id)
        writeIndexLocked(updated)
        _models.value = snapshot.models.sortedByDescending { it.importedAtMillis }
        _activeModelId.value = target.id
        _activeModel.value = target
        true
      }
    }
  }

  suspend fun deleteModel(modelId: String) {
    withContext(Dispatchers.IO) {
      mutex.withLock {
        val snapshot = readIndexLocked()
        val target = snapshot.models.firstOrNull { it.id == modelId }
        val remaining = snapshot.models.filterNot { it.id == modelId }
          .sortedByDescending { it.importedAtMillis }

        if (target != null) {
          File(target.rootDirPath).deleteRecursively()
        } else {
          File(modelsRootDir, modelId).deleteRecursively()
        }

        val nextActiveId = if (snapshot.activeModelId == modelId) {
          remaining.firstOrNull()?.id
        } else {
          resolveActiveModelId(snapshot.activeModelId, remaining)
        }

        writeIndexLocked(
          snapshot.copy(
            activeModelId = nextActiveId,
            models = remaining,
          )
        )
        _models.value = remaining
        _activeModelId.value = nextActiveId
        _activeModel.value = remaining.firstOrNull { it.id == nextActiveId }
      }
    }
  }

  suspend fun updateCheckpointRelativePath(modelId: String, checkpointRelativePath: String) {
    withContext(Dispatchers.IO) {
      mutex.withLock {
        val snapshot = readIndexLocked()
        val target = snapshot.models.firstOrNull { it.id == modelId } ?: return@withLock
        if (target.checkpointRelativePath == checkpointRelativePath) return@withLock

        val updatedTarget = target.copy(checkpointRelativePath = checkpointRelativePath)
        val perModelManifestFile = File(target.rootDirPath, MANIFEST_FILE_NAME)
        if (File(target.rootDirPath).exists()) {
          atomicWriteText(perModelManifestFile, ModelManifestJson.toJson(updatedTarget).toString(2))
        }

        val updatedModels = snapshot.models.map { if (it.id == modelId) updatedTarget else it }
          .sortedByDescending { it.importedAtMillis }
        val resolvedActiveId = resolveActiveModelId(snapshot.activeModelId, updatedModels)

        writeIndexLocked(
          snapshot.copy(
            activeModelId = resolvedActiveId,
            models = updatedModels,
          )
        )
        _models.value = updatedModels
        _activeModelId.value = resolvedActiveId
        _activeModel.value = updatedModels.firstOrNull { it.id == resolvedActiveId }
      }
    }
  }

  private suspend fun persistImportedModel(result: ModelImportResult.Success): ModelRepositoryImportOutcome {
    return withContext(Dispatchers.IO) {
      mutex.withLock {
        val snapshot = readIndexLocked()
        val packageRoot = ModelCheckpointResolver.resolvePackageRoot(result.modelDir)
        val checkpointResolution = ModelCheckpointResolver.resolve(packageRoot)
        val resolvedCheckpointRel = (checkpointResolution as? ModelCheckpointResolver.ResolutionResult.Found)?.relativePath

        val resolvedCheckpoint = resolvedCheckpointRel ?: result.manifest.checkpointRelativePath
        val resolvedValidationMsg = if (resolvedCheckpoint != null) {
          null
        } else {
          result.manifest.validationMessage ?: ModelImporter.PHONON_CHECKPOINT_INCOMPATIBLE_MESSAGE
        }

        val manifest = result.manifest.copy(
          checkpointRelativePath = resolvedCheckpoint,
          validationMessage = resolvedValidationMsg,
          licenseAcceptedAtMillis = snapshot.licenseAcceptedAtMillis ?: licenseAcceptedAtMillis,
        )
        val perModelManifestFile = File(result.modelDir, MANIFEST_FILE_NAME)
        atomicWriteText(perModelManifestFile, ModelManifestJson.toJson(manifest).toString(2))

        val updatedModels = (snapshot.models.filterNot { it.id == manifest.id } + manifest)
          .sortedByDescending { it.importedAtMillis }

        val nextActiveId = snapshot.activeModelId?.takeIf { activeId ->
          updatedModels.any { it.id == activeId }
        } ?: manifest.id

        writeIndexLocked(
          snapshot.copy(
            activeModelId = nextActiveId,
            models = updatedModels,
          )
        )

        _models.value = updatedModels
        _activeModelId.value = nextActiveId
        _activeModel.value = updatedModels.firstOrNull { it.id == nextActiveId }
        ModelRepositoryImportOutcome.Success(manifest)
      }
    }
  }

  private fun migrateManifestOnLoad(manifest: ModelManifest, modelDir: File): ModelManifest {
    var updated = manifest
    if (updated.checkpointRelativePath.isNullOrBlank()) {
      val packageRoot = ModelCheckpointResolver.resolvePackageRoot(modelDir)
      when (val resolution = ModelCheckpointResolver.resolve(packageRoot)) {
        is ModelCheckpointResolver.ResolutionResult.Found -> {
          updated = updated.copy(
            checkpointRelativePath = resolution.relativePath,
            validationMessage = if (updated.validationMessage == ModelImporter.PHONON_CHECKPOINT_INCOMPATIBLE_MESSAGE) {
              null
            } else {
              updated.validationMessage
            },
          )
        }
        is ModelCheckpointResolver.ResolutionResult.NotFound -> {
          if (updated.validationMessage.isNullOrBlank()) {
            updated = updated.copy(validationMessage = ModelImporter.PHONON_CHECKPOINT_INCOMPATIBLE_MESSAGE)
          }
        }
      }
    }

    val normalizedVoices = updated.voices.map { voice ->
      if (SYNTHETIC_VOICE_ID_REGEX.matches(voice.id)) {
        val realStem = File(voice.relativePath).nameWithoutExtension.trim()
        if (realStem.isNotEmpty() && realStem != voice.id) {
          voice.copy(id = realStem)
        } else {
          voice
        }
      } else {
        voice
      }
    }
    if (normalizedVoices != updated.voices) {
      updated = updated.copy(voices = normalizedVoices)
    }

    return updated
  }

  private fun resolveActiveModelId(
    storedActiveId: String?,
    models: List<ModelManifest>,
  ): String? {
    if (models.isEmpty()) return null
    if (storedActiveId != null && models.any { it.id == storedActiveId }) {
      return storedActiveId
    }
    return models.first().id
  }

  private fun readIndexLocked(): ModelsIndexSnapshot {
    if (!indexFile.exists()) {
      return ModelsIndexSnapshot(
        activeModelId = null,
        licenseAccepted = false,
        licenseAcceptedAtMillis = null,
        models = emptyList(),
      )
    }
    return try {
      val root = JSONObject(indexFile.readText(Charsets.UTF_8))
      ModelManifestJson.indexFromJson(root)
    } catch (_: Throwable) {
      ModelsIndexSnapshot(
        activeModelId = null,
        licenseAccepted = false,
        licenseAcceptedAtMillis = null,
        models = emptyList(),
      )
    }
  }

  private fun writeIndexLocked(snapshot: ModelsIndexSnapshot) {
    atomicWriteText(indexFile, ModelManifestJson.indexToJson(snapshot).toString(2))
  }

  private fun atomicWriteText(target: File, content: String) {
    target.parentFile?.mkdirs()
    val tmp = File(target.parentFile, "${target.name}.tmp")
    tmp.writeText(content, Charsets.UTF_8)
    if (target.exists()) {
      target.delete()
    }
    if (!tmp.renameTo(target)) {
      tmp.copyTo(target, overwrite = true)
      tmp.delete()
    }
  }

  private companion object {
    const val MANIFEST_FILE_NAME = "manifest.json"
    val SYNTHETIC_VOICE_ID_REGEX = Regex("^voice_\\d+$")
  }
}
