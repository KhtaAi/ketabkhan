package com.ketabkhan.app.ui.models

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.ketabkhan.app.data.model.ModelImportProgress
import com.ketabkhan.app.data.model.ModelImporter
import com.ketabkhan.app.data.model.ModelManifest
import com.ketabkhan.app.data.model.ModelRepositoryImportOutcome
import com.ketabkhan.app.data.model.TtsModelRepository
import com.ketabkhan.app.data.model.remote.HfTokenStore
import com.ketabkhan.app.data.model.remote.HuggingFaceClient
import com.ketabkhan.app.data.model.remote.HuggingFaceTreeEntry
import com.ketabkhan.app.data.model.remote.ModelDownloadManager
import com.ketabkhan.app.data.model.remote.ModelDownloadPlan
import com.ketabkhan.app.data.model.remote.ModelDownloadPlanner
import com.ketabkhan.app.data.model.remote.ModelDownloadProgress
import com.ketabkhan.app.data.model.remote.ModelDownloadSelection
import com.ketabkhan.app.data.model.remote.SaveTokenResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

enum class PendingLicenseAction {
  IMPORT_SHEET,
  DOWNLOAD_SHEET,
}

data class HfDownloadSheetState(
  val repoInput: String = HuggingFaceClient.DEFAULT_REPO_ID,
  val revisionInput: String = HuggingFaceClient.DEFAULT_REVISION,
  val tokenInput: String = "",
  val rememberToken: Boolean = false,
  val hasSavedToken: Boolean = false,
  val selection: ModelDownloadSelection = ModelDownloadSelection(),
  val isFetchingTree: Boolean = false,
  val discoveredEntries: List<HuggingFaceTreeEntry>? = null,
  val downloadPlan: ModelDownloadPlan? = null,
  val availableSpaceBytes: Long = 0L,
  val requiredSpaceBytes: Long = 0L,
  val hasEnoughSpace: Boolean = true,
  val incompatibleCheckpointAcknowledged: Boolean = false,
  val errorMessage: String? = null,
  val statusMessage: String? = null,
)

data class ModelsUiState(
  val isImporting: Boolean = false,
  val importProgress: ModelImportProgress? = null,
  val isDownloading: Boolean = false,
  val downloadProgress: ModelDownloadProgress? = null,
  val errorMessage: String? = null,
  val statusMessage: String? = null,
  val showLicenseSheet: Boolean = false,
  val showImportSheet: Boolean = false,
  val showDownloadSheet: Boolean = false,
  val showLicenseInfoOnly: Boolean = false,
  val pendingLicenseAction: PendingLicenseAction = PendingLicenseAction.IMPORT_SHEET,
  val modelPendingDeletion: ModelManifest? = null,
  val hfDownload: HfDownloadSheetState = HfDownloadSheetState(),
)

class ModelsViewModel(
  private val modelRepository: TtsModelRepository,
  private val hfClient: HuggingFaceClient = HuggingFaceClient(),
  private val tokenStore: HfTokenStore = HfTokenStore(modelRepository.appContext),
  private val downloadManagerOverride: ModelDownloadManager? = null,
) : ViewModel() {

  val models: StateFlow<List<ModelManifest>> = modelRepository.models.stateIn(
    scope = viewModelScope,
    started = SharingStarted.WhileSubscribed(5_000),
    initialValue = modelRepository.models.value,
  )

  val activeModelId: StateFlow<String?> = modelRepository.activeModelId.stateIn(
    scope = viewModelScope,
    started = SharingStarted.WhileSubscribed(5_000),
    initialValue = modelRepository.activeModelId.value,
  )

  val isLicenseAccepted: StateFlow<Boolean> = modelRepository.isLicenseAccepted.stateIn(
    scope = viewModelScope,
    started = SharingStarted.WhileSubscribed(5_000),
    initialValue = modelRepository.isLicenseAccepted.value,
  )

  private val _uiState = MutableStateFlow(ModelsUiState())
  val uiState: StateFlow<ModelsUiState> = _uiState.asStateFlow()

  private var activeImportJob: Job? = null
  private var activeDownloadJob: Job? = null

  init {
    viewModelScope.launch {
      modelRepository.loadModels()
    }
    syncSavedTokenToState()
  }

  private fun syncSavedTokenToState() {
    val isRemembered = tokenStore.isRememberEnabled()
    val saved = if (isRemembered) tokenStore.loadSavedToken() else null
    _uiState.value = _uiState.value.copy(
      hfDownload = _uiState.value.hfDownload.copy(
        tokenInput = saved ?: _uiState.value.hfDownload.tokenInput,
        rememberToken = isRemembered && saved != null,
        hasSavedToken = saved != null,
      )
    )
  }

  fun onImportButtonClicked() {
    if (_uiState.value.isImporting || _uiState.value.isDownloading) return
    if (modelRepository.isLicenseAccepted.value) {
      _uiState.value = _uiState.value.copy(
        showImportSheet = true,
        showLicenseSheet = false,
        errorMessage = null,
      )
    } else {
      _uiState.value = _uiState.value.copy(
        showLicenseSheet = true,
        showLicenseInfoOnly = false,
        showImportSheet = false,
        pendingLicenseAction = PendingLicenseAction.IMPORT_SHEET,
        errorMessage = null,
      )
    }
  }

  fun onDownloadFromHuggingFaceClicked() {
    if (_uiState.value.isImporting || _uiState.value.isDownloading) return
    if (modelRepository.isLicenseAccepted.value) {
      openDownloadSheetInternal()
    } else {
      _uiState.value = _uiState.value.copy(
        showImportSheet = false,
        showLicenseSheet = true,
        showLicenseInfoOnly = false,
        pendingLicenseAction = PendingLicenseAction.DOWNLOAD_SHEET,
        errorMessage = null,
      )
    }
  }

  private fun openDownloadSheetInternal() {
    val isRemembered = tokenStore.isRememberEnabled()
    val saved = if (isRemembered) tokenStore.loadSavedToken() else null
    val sessionToken = _uiState.value.hfDownload.tokenInput
    val resolvedToken = saved ?: sessionToken
    val freeBytes = modelRepository.availableStorageBytes()

    _uiState.value = _uiState.value.copy(
      showImportSheet = false,
      showLicenseSheet = false,
      showDownloadSheet = true,
      errorMessage = null,
      hfDownload = _uiState.value.hfDownload.copy(
        tokenInput = resolvedToken,
        rememberToken = isRemembered && saved != null,
        hasSavedToken = saved != null,
        availableSpaceBytes = freeBytes,
        errorMessage = null,
        statusMessage = null,
      ),
    )
  }

  fun openLicenseInfo() {
    _uiState.value = _uiState.value.copy(
      showLicenseSheet = true,
      showLicenseInfoOnly = true,
    )
  }

  fun dismissLicenseSheet() {
    _uiState.value = _uiState.value.copy(
      showLicenseSheet = false,
      showLicenseInfoOnly = false,
    )
  }

  fun acceptLicenseAndContinue() {
    viewModelScope.launch {
      modelRepository.acceptLicense()
      val wasInfoOnly = _uiState.value.showLicenseInfoOnly
      val pendingAction = _uiState.value.pendingLicenseAction
      if (wasInfoOnly) {
        _uiState.value = _uiState.value.copy(
          showLicenseSheet = false,
          showLicenseInfoOnly = false,
          errorMessage = null,
        )
      } else if (pendingAction == PendingLicenseAction.DOWNLOAD_SHEET) {
        openDownloadSheetInternal()
      } else {
        _uiState.value = _uiState.value.copy(
          showLicenseSheet = false,
          showLicenseInfoOnly = false,
          showImportSheet = true,
          errorMessage = null,
        )
      }
    }
  }

  fun dismissImportSheet() {
    _uiState.value = _uiState.value.copy(showImportSheet = false)
  }

  fun dismissDownloadSheet() {
    _uiState.value = _uiState.value.copy(
      showDownloadSheet = false,
      hfDownload = _uiState.value.hfDownload.copy(
        errorMessage = null,
        statusMessage = null,
      ),
    )
  }

  fun onHfRepoInputChanged(value: String) {
    _uiState.value = _uiState.value.copy(
      hfDownload = _uiState.value.hfDownload.copy(
        repoInput = value,
        discoveredEntries = null,
        downloadPlan = null,
        incompatibleCheckpointAcknowledged = false,
        errorMessage = null,
      )
    )
  }

  fun onHfRevisionInputChanged(value: String) {
    _uiState.value = _uiState.value.copy(
      hfDownload = _uiState.value.hfDownload.copy(
        revisionInput = value,
        discoveredEntries = null,
        downloadPlan = null,
        incompatibleCheckpointAcknowledged = false,
        errorMessage = null,
      )
    )
  }

  fun onHfTokenInputChanged(value: String) {
    _uiState.value = _uiState.value.copy(
      hfDownload = _uiState.value.hfDownload.copy(
        tokenInput = value,
        errorMessage = null,
      )
    )
  }

  fun onHfRememberTokenChanged(remember: Boolean) {
    if (!remember) {
      tokenStore.clearSavedToken()
      _uiState.value = _uiState.value.copy(
        hfDownload = _uiState.value.hfDownload.copy(
          rememberToken = false,
          hasSavedToken = false,
          statusMessage = null,
        )
      )
      return
    }

    if (!tokenStore.isSecureEncryptionAvailable()) {
      tokenStore.clearSavedToken()
      _uiState.value = _uiState.value.copy(
        hfDownload = _uiState.value.hfDownload.copy(
          rememberToken = false,
          hasSavedToken = false,
          statusMessage = HfTokenStore.INSECURE_STORAGE_REJECTED_MESSAGE,
          errorMessage = null,
        )
      )
      return
    }

    val currentToken = _uiState.value.hfDownload.tokenInput
    val saveOutcome = if (currentToken.isNotBlank()) {
      tokenStore.saveTokenIfRemembered(currentToken, true)
    } else {
      SaveTokenResult.SavedEncrypted
    }

    when (saveOutcome) {
      is SaveTokenResult.RejectedInsecureStorage -> {
        _uiState.value = _uiState.value.copy(
          hfDownload = _uiState.value.hfDownload.copy(
            rememberToken = false,
            hasSavedToken = false,
            statusMessage = saveOutcome.message,
            errorMessage = null,
          )
        )
      }
      SaveTokenResult.SavedEncrypted, SaveTokenResult.Cleared -> {
        _uiState.value = _uiState.value.copy(
          hfDownload = _uiState.value.hfDownload.copy(
            rememberToken = true,
            hasSavedToken = tokenStore.loadSavedToken() != null,
            statusMessage = null,
          )
        )
      }
    }
  }

  fun clearSavedHfToken() {
    tokenStore.clearSavedToken()
    _uiState.value = _uiState.value.copy(
      hfDownload = _uiState.value.hfDownload.copy(
        tokenInput = "",
        rememberToken = false,
        hasSavedToken = false,
        statusMessage = "توکن ذخیره‌شده و توکن نشست فعلی پاک شد.",
        errorMessage = null,
      )
    )
  }

  fun onHfIncompatibleAckChanged(acknowledged: Boolean) {
    _uiState.value = _uiState.value.copy(
      hfDownload = _uiState.value.hfDownload.copy(
        incompatibleCheckpointAcknowledged = acknowledged,
        errorMessage = null,
      )
    )
  }

  fun onHfSelectionChanged(selection: ModelDownloadSelection) {
    val current = _uiState.value.hfDownload
    val existingEntries = current.discoveredEntries
    val existingPlan = current.downloadPlan
    if (existingEntries != null && existingPlan != null) {
      val updatedPlan = ModelDownloadPlanner.buildPlan(
        repoId = existingPlan.repoId,
        revision = existingPlan.revision,
        entries = existingEntries,
        selection = selection,
      )
      val space = computeSpaceStatus(updatedPlan)
      _uiState.value = _uiState.value.copy(
        hfDownload = current.copy(
          selection = selection,
          downloadPlan = updatedPlan,
          availableSpaceBytes = space.first,
          requiredSpaceBytes = space.second,
          hasEnoughSpace = space.third,
          incompatibleCheckpointAcknowledged = false,
          errorMessage = null,
        )
      )
    } else {
      _uiState.value = _uiState.value.copy(
        hfDownload = current.copy(selection = selection)
      )
    }
  }

  fun fetchHuggingFaceFileTree() {
    val current = _uiState.value.hfDownload
    if (current.isFetchingTree || _uiState.value.isDownloading) return

    val activeToken = current.tokenInput
    var effectiveRemember = current.rememberToken
    var persistenceNote: String? = null
    if (effectiveRemember && activeToken.isNotBlank()) {
      when (val saveRes = tokenStore.saveTokenIfRemembered(activeToken, true)) {
        is SaveTokenResult.RejectedInsecureStorage -> {
          effectiveRemember = false
          persistenceNote = saveRes.message
        }
        else -> Unit
      }
    } else if (!effectiveRemember) {
      tokenStore.clearSavedToken()
    }

    _uiState.value = _uiState.value.copy(
      hfDownload = current.copy(
        isFetchingTree = true,
        rememberToken = effectiveRemember,
        hasSavedToken = effectiveRemember && tokenStore.loadSavedToken() != null,
        errorMessage = null,
        statusMessage = persistenceNote,
        downloadPlan = null,
      )
    )

    viewModelScope.launch {
      val result = hfClient.fetchRepositoryTree(
        repoIdOrUrl = current.repoInput,
        revision = current.revisionInput,
        token = activeToken,
      )
      val latest = _uiState.value.hfDownload
      if (result.isFailure) {
        val rawMsg = result.exceptionOrNull()?.message
          ?: "دریافت فهرست فایل‌ها از هاگینگ‌فیس ناموفق بود."
        _uiState.value = _uiState.value.copy(
          hfDownload = latest.copy(
            isFetchingTree = false,
            errorMessage = HfTokenStore.redactToken(rawMsg, activeToken),
            discoveredEntries = null,
            downloadPlan = null,
          )
        )
        return@launch
      }

      val repoId = HuggingFaceClient.parseRepoId(current.repoInput)
      val revision = HuggingFaceClient.parseRevision(current.revisionInput)
      val entries = result.getOrThrow()
      val plan = ModelDownloadPlanner.buildPlan(
        repoId = repoId,
        revision = revision,
        entries = entries,
        selection = latest.selection,
      )
      val space = computeSpaceStatus(plan)

      _uiState.value = _uiState.value.copy(
        hfDownload = latest.copy(
          isFetchingTree = false,
          discoveredEntries = entries,
          downloadPlan = plan,
          availableSpaceBytes = space.first,
          requiredSpaceBytes = space.second,
          hasEnoughSpace = space.third,
          incompatibleCheckpointAcknowledged = false,
          errorMessage = null,
          statusMessage = null,
        )
      )
    }
  }

  fun confirmAndStartHuggingFaceDownload() {
    val current = _uiState.value.hfDownload
    val plan = current.downloadPlan ?: return
    if (_uiState.value.isDownloading || _uiState.value.isImporting) return

    if (!modelRepository.isLicenseAccepted.value) {
      _uiState.value = _uiState.value.copy(
        showDownloadSheet = false,
        showLicenseSheet = true,
        showLicenseInfoOnly = false,
        pendingLicenseAction = PendingLicenseAction.DOWNLOAD_SHEET,
      )
      return
    }

    if (plan.selectedFiles.isEmpty()) {
      _uiState.value = _uiState.value.copy(
        hfDownload = current.copy(
          errorMessage = "هیچ فایلی برای دانلود انتخاب نشده است. فیلتر اجزا را بررسی کنید."
        )
      )
      return
    }

    if (!plan.hasPhononCompatibleCheckpoint && !current.incompatibleCheckpointAcknowledged) {
      _uiState.value = _uiState.value.copy(
        hfDownload = current.copy(
          errorMessage = "برای دانلود مخزن فاقد چک‌پوینت Phonon، ابتدا تیک تأیید ریسک را روشن کنید."
        )
      )
      return
    }

    val (freeBytes, requiredBytes, enoughSpace) = computeSpaceStatus(plan)
    if (!enoughSpace) {
      _uiState.value = _uiState.value.copy(
        hfDownload = current.copy(
          availableSpaceBytes = freeBytes,
          requiredSpaceBytes = requiredBytes,
          hasEnoughSpace = false,
          errorMessage = "فضای خالی حافظه برای دانلود کافی نیست.",
        )
      )
      return
    }

    val token = current.tokenInput
    var statusNotice: String? = null
    if (current.rememberToken && token.isNotBlank()) {
      when (val saveRes = tokenStore.saveTokenIfRemembered(token, true)) {
        is SaveTokenResult.RejectedInsecureStorage -> {
          statusNotice = saveRes.message
        }
        else -> Unit
      }
    } else {
      tokenStore.clearSavedToken()
    }

    _uiState.value = _uiState.value.copy(
      showDownloadSheet = false,
      isDownloading = true,
      hfDownload = current.copy(
        rememberToken = current.rememberToken && statusNotice == null,
        hasSavedToken = statusNotice == null && tokenStore.loadSavedToken() != null,
      ),
      downloadProgress = ModelDownloadProgress(
        phaseLabel = "در حال آماده‌سازی دانلود از هاگینگ‌فیس...",
        currentFilePath = plan.selectedFiles.first().remotePath,
        currentFileIndex = 1,
        totalFiles = plan.selectedFiles.size,
        currentFileBytes = 0L,
        currentFileTotalBytes = plan.selectedFiles.first().sizeBytes,
        totalDownloadedBytes = 0L,
        totalExpectedBytes = plan.totalSelectedBytes,
      ),
      errorMessage = null,
      statusMessage = statusNotice,
    )

    activeDownloadJob = viewModelScope.launch {
      try {
        val outcome = if (downloadManagerOverride != null) {
          modelRepository.downloadFromHuggingFace(
            plan = plan,
            token = token,
            downloadManager = downloadManagerOverride,
          ) { progress ->
            _uiState.value = _uiState.value.copy(downloadProgress = progress)
          }
        } else {
          modelRepository.downloadFromHuggingFace(
            plan = plan,
            token = token,
          ) { progress ->
            _uiState.value = _uiState.value.copy(downloadProgress = progress)
          }
        }

        when (outcome) {
          is ModelRepositoryImportOutcome.Success -> {
            _uiState.value = _uiState.value.copy(
              isDownloading = false,
              downloadProgress = null,
              errorMessage = null,
              statusMessage = "مدل «${outcome.manifest.displayName}» با موفقیت دانلود، اعتبارسنجی و ثبت شد.",
            )
          }
          is ModelRepositoryImportOutcome.Failure -> {
            _uiState.value = _uiState.value.copy(
              isDownloading = false,
              downloadProgress = null,
              errorMessage = HfTokenStore.redactToken(outcome.message, token),
            )
          }
        }
      } catch (_: CancellationException) {
        _uiState.value = _uiState.value.copy(
          isDownloading = false,
          downloadProgress = null,
          statusMessage = "دانلود مدل لغو شد؛ پیشرفت دانلود برای ادامهٔ بعدی نگه داشته شد.",
        )
      } finally {
        activeDownloadJob = null
      }
    }
  }

  fun cancelDownload() {
    activeDownloadJob?.cancel()
  }

  fun importFromFolder(treeUri: Uri) {
    if (_uiState.value.isImporting || _uiState.value.isDownloading) return
    if (!modelRepository.isLicenseAccepted.value) {
      _uiState.value = _uiState.value.copy(
        showImportSheet = false,
        showLicenseSheet = true,
        showLicenseInfoOnly = false,
        pendingLicenseAction = PendingLicenseAction.IMPORT_SHEET,
      )
      return
    }

    _uiState.value = _uiState.value.copy(
      showImportSheet = false,
      isImporting = true,
      importProgress = ModelImportProgress(phaseLabel = "در حال آماده‌سازی پوشهٔ مدل..."),
      errorMessage = null,
      statusMessage = null,
    )

    activeImportJob = viewModelScope.launch {
      try {
        val outcome = modelRepository.importFromFolder(treeUri) { progress ->
          _uiState.value = _uiState.value.copy(importProgress = progress)
        }
        handleImportOutcome(outcome)
      } catch (_: CancellationException) {
        _uiState.value = _uiState.value.copy(
          isImporting = false,
          importProgress = null,
          statusMessage = "وارد کردن مدل لغو شد و فایل‌های موقت پاک شدند.",
        )
      } finally {
        activeImportJob = null
      }
    }
  }

  fun importFromZip(zipUri: Uri) {
    if (_uiState.value.isImporting || _uiState.value.isDownloading) return
    if (!modelRepository.isLicenseAccepted.value) {
      _uiState.value = _uiState.value.copy(
        showImportSheet = false,
        showLicenseSheet = true,
        showLicenseInfoOnly = false,
        pendingLicenseAction = PendingLicenseAction.IMPORT_SHEET,
      )
      return
    }

    _uiState.value = _uiState.value.copy(
      showImportSheet = false,
      isImporting = true,
      importProgress = ModelImportProgress(phaseLabel = "در حال آماده‌سازی فایل فشرده..."),
      errorMessage = null,
      statusMessage = null,
    )

    activeImportJob = viewModelScope.launch {
      try {
        val outcome = modelRepository.importFromZip(zipUri) { progress ->
          _uiState.value = _uiState.value.copy(importProgress = progress)
        }
        handleImportOutcome(outcome)
      } catch (_: CancellationException) {
        _uiState.value = _uiState.value.copy(
          isImporting = false,
          importProgress = null,
          statusMessage = "استخراج مدل لغو شد و فایل‌های موقت پاک شدند.",
        )
      } finally {
        activeImportJob = null
      }
    }
  }

  fun cancelImport() {
    activeImportJob?.cancel()
  }

  fun selectActiveModel(modelId: String) {
    viewModelScope.launch {
      val selected = modelRepository.selectActiveModel(modelId)
      if (selected) {
        val modelName = modelRepository.models.value.firstOrNull { it.id == modelId }?.displayName
        _uiState.value = _uiState.value.copy(
          statusMessage = modelName?.let { "مدل «$it» به‌عنوان مدل فعال انتخاب شد." },
          errorMessage = null,
        )
      }
    }
  }

  fun requestDeleteModel(model: ModelManifest) {
    _uiState.value = _uiState.value.copy(modelPendingDeletion = model)
  }

  fun dismissDeleteDialog() {
    _uiState.value = _uiState.value.copy(modelPendingDeletion = null)
  }

  fun confirmDeleteModel() {
    val target = _uiState.value.modelPendingDeletion ?: return
    _uiState.value = _uiState.value.copy(modelPendingDeletion = null)
    viewModelScope.launch {
      modelRepository.deleteModel(target.id)
      _uiState.value = _uiState.value.copy(
        statusMessage = "مدل «${target.displayName}» و تمام فایل‌های آن حذف شدند.",
      )
    }
  }

  fun dismissError() {
    _uiState.value = _uiState.value.copy(errorMessage = null)
  }

  fun dismissStatusMessage() {
    _uiState.value = _uiState.value.copy(statusMessage = null)
  }

  override fun onCleared() {
    super.onCleared()
    // Ensure transient session token is cleared from memory when ViewModel clears
    _uiState.value = _uiState.value.copy(
      hfDownload = _uiState.value.hfDownload.copy(tokenInput = "")
    )
  }

  private fun computeSpaceStatus(plan: ModelDownloadPlan): Triple<Long, Long, Boolean> {
    val freeBytes = modelRepository.availableStorageBytes()
    val required = if (plan.totalSelectedBytes > 0L) {
      plan.totalSelectedBytes + ModelImporter.SPACE_SAFETY_MARGIN_BYTES
    } else {
      ModelImporter.DEFAULT_MIN_REQUIRED_FREE_BYTES
    }
    return Triple(freeBytes, required, freeBytes >= required)
  }

  private fun handleImportOutcome(outcome: ModelRepositoryImportOutcome) {
    when (outcome) {
      is ModelRepositoryImportOutcome.Success -> {
        _uiState.value = _uiState.value.copy(
          isImporting = false,
          importProgress = null,
          errorMessage = null,
          statusMessage = "مدل «${outcome.manifest.displayName}» با موفقیت اعتبارسنجی و ذخیره شد.",
        )
      }

      is ModelRepositoryImportOutcome.Failure -> {
        _uiState.value = _uiState.value.copy(
          isImporting = false,
          importProgress = null,
          errorMessage = outcome.message,
        )
      }
    }
  }

  class Factory(
    private val modelRepository: TtsModelRepository,
  ) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
      return ModelsViewModel(modelRepository) as T
    }
  }
}
