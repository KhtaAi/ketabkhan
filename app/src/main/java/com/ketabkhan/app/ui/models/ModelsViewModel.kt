package com.ketabkhan.app.ui.models

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.ketabkhan.app.data.model.ModelImportProgress
import com.ketabkhan.app.data.model.ModelManifest
import com.ketabkhan.app.data.model.ModelRepositoryImportOutcome
import com.ketabkhan.app.data.model.TtsModelRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class ModelsUiState(
  val isImporting: Boolean = false,
  val importProgress: ModelImportProgress? = null,
  val errorMessage: String? = null,
  val statusMessage: String? = null,
  val showLicenseSheet: Boolean = false,
  val showImportSheet: Boolean = false,
  val showLicenseInfoOnly: Boolean = false,
  val modelPendingDeletion: ModelManifest? = null,
)

class ModelsViewModel(
  private val modelRepository: TtsModelRepository,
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

  init {
    viewModelScope.launch {
      modelRepository.loadModels()
    }
  }

  fun onImportButtonClicked() {
    if (_uiState.value.isImporting) return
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
        errorMessage = null,
      )
    }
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
      _uiState.value = _uiState.value.copy(
        showLicenseSheet = false,
        showLicenseInfoOnly = false,
        showImportSheet = !wasInfoOnly,
        errorMessage = null,
      )
    }
  }

  fun dismissImportSheet() {
    _uiState.value = _uiState.value.copy(showImportSheet = false)
  }

  fun importFromFolder(treeUri: Uri) {
    if (_uiState.value.isImporting) return
    if (!modelRepository.isLicenseAccepted.value) {
      _uiState.value = _uiState.value.copy(
        showImportSheet = false,
        showLicenseSheet = true,
        showLicenseInfoOnly = false,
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
    if (_uiState.value.isImporting) return
    if (!modelRepository.isLicenseAccepted.value) {
      _uiState.value = _uiState.value.copy(
        showImportSheet = false,
        showLicenseSheet = true,
        showLicenseInfoOnly = false,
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
