package com.ketabkhan.app.domain.tts

import com.ketabkhan.app.data.model.TtsModelRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flow

class UnavailableTtsEngine(
  private val modelRepository: TtsModelRepository? = null,
) : TtsEngine {

  private val _engineState = MutableStateFlow<TtsAvailability>(computeAvailability())
  override val engineState: StateFlow<TtsAvailability> = _engineState.asStateFlow()

  private val _selectedVoice = MutableStateFlow<TtsVoice?>(resolveDefaultVoice())
  override val selectedVoice: StateFlow<TtsVoice?> = _selectedVoice.asStateFlow()

  val unavailabilityReason: String
    get() = (_engineState.value as? TtsAvailability.Unavailable)?.reason ?: NO_MODEL_REASON

  override suspend fun checkAvailability(): TtsAvailability {
    modelRepository?.ensureLoaded()
    val updated = computeAvailability()
    _engineState.value = updated
    if (_selectedVoice.value == null) {
      _selectedVoice.value = resolveDefaultVoice()
    } else {
      val voices = listAvailableVoices()
      if (voices.none { it.id == _selectedVoice.value?.id }) {
        _selectedVoice.value = voices.firstOrNull()
      }
    }
    return updated
  }

  override suspend fun isModelPresent(): Boolean {
    modelRepository?.ensureLoaded()
    return modelRepository?.models?.value?.isNotEmpty() == true
  }

  override suspend fun listAvailableVoices(): List<TtsVoice> {
    val active = currentTargetModel() ?: return emptyList()
    return active.voices.map { voice ->
      TtsVoice(
        id = voice.id,
        displayName = voice.displayName,
        languageTag = "fa-IR",
      )
    }
  }

  override suspend fun selectVoice(voiceId: String): Boolean {
    val match = listAvailableVoices().firstOrNull { it.id == voiceId } ?: return false
    _selectedVoice.value = match
    return true
  }

  override fun synthesizeSentence(sentence: String): Flow<TtsSynthesisEvent> = flow {
    val current = checkAvailability()
    val msg = (current as? TtsAvailability.Unavailable)?.reason ?: NO_MODEL_REASON
    emit(TtsSynthesisEvent.Failed(msg))
  }

  override fun cancel() {
    // No native synthesis runtime is attached in this phase.
  }

  override fun release() {
    // No native resources allocated in this phase.
  }

  private fun currentTargetModel() =
    modelRepository?.activeModel?.value ?: modelRepository?.models?.value?.firstOrNull()

  private fun resolveDefaultVoice(): TtsVoice? {
    val first = currentTargetModel()?.voices?.firstOrNull() ?: return null
    return TtsVoice(
      id = first.id,
      displayName = first.displayName,
      languageTag = "fa-IR",
    )
  }

  private fun computeAvailability(): TtsAvailability {
    val model = currentTargetModel()
    return if (model == null) {
      TtsAvailability.Unavailable(
        reason = NO_MODEL_REASON,
        missingModel = true,
      )
    } else {
      TtsAvailability.Unavailable(
        reason = "مدل صوتی «${model.displayName}» آماده و انتخاب شده است، اما موتور صوتی هنوز متصل نیست و در مرحلهٔ بعد فعال می‌شود.",
        missingModel = false,
        activeModelName = model.displayName,
        voiceCount = model.voices.size,
      )
    }
  }

  companion object {
    const val NO_MODEL_REASON =
      "هیچ مدل صوتی فارسی وارد نشده است. برای استفاده از خواندن صوتی، از بخش «مدل‌های صوتی» در صفحهٔ کتابخانه مدل را از حافظهٔ دستگاه وارد کنید."
  }
}
