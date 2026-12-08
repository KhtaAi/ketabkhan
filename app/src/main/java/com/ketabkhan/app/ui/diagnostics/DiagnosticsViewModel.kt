package com.ketabkhan.app.ui.diagnostics

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.ketabkhan.app.data.model.TtsModelRepository
import com.ketabkhan.app.data.tts.`native`.PhononRuntimeDiagnostics
import com.ketabkhan.app.data.tts.`native`.TtsEngineProvider
import com.ketabkhan.app.domain.diagnostics.DiagnosticsCollector
import com.ketabkhan.app.domain.diagnostics.DiagnosticsSnapshot
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn

class DiagnosticsViewModel(
  private val appContext: Context,
  private val modelRepository: TtsModelRepository,
  private val snapshotBuilder: (
    models: List<com.ketabkhan.app.data.model.ModelManifest>,
    activeModel: com.ketabkhan.app.data.model.ModelManifest?,
  ) -> DiagnosticsSnapshot = { models, activeModel ->
    DiagnosticsCollector.collect(appContext, models, activeModel)
  },
) : ViewModel() {

  private val runtimeDiagnosticsFlow: StateFlow<PhononRuntimeDiagnostics?> =
    TtsEngineProvider.currentPhononEngine()?.runtimeDiagnostics ?: MutableStateFlow(null)

  val snapshot: StateFlow<DiagnosticsSnapshot> = combine(
    modelRepository.models,
    modelRepository.activeModel,
    runtimeDiagnosticsFlow,
  ) { models, activeModel, _ ->
    snapshotBuilder(models, activeModel)
  }.stateIn(
    scope = viewModelScope,
    started = SharingStarted.WhileSubscribed(5_000),
    initialValue = snapshotBuilder(
      modelRepository.models.value,
      modelRepository.activeModel.value,
    ),
  )

  fun buildClipboardReport(): String = DiagnosticsCollector.formatClipboardReport(snapshot.value)

  class Factory(
    private val appContext: Context,
    private val modelRepository: TtsModelRepository,
  ) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
      return DiagnosticsViewModel(appContext.applicationContext, modelRepository) as T
    }
  }
}
