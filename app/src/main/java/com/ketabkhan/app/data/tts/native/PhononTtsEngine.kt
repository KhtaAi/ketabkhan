package com.ketabkhan.app.data.tts.`native`

import android.content.Context
import android.os.SystemClock
import android.system.Os
import android.util.Log
import com.ketabkhan.app.data.model.ModelManifest
import com.ketabkhan.app.data.model.TtsModelRepository
import com.ketabkhan.app.domain.tts.TTS_CHANNEL_COUNT_MONO
import com.ketabkhan.app.domain.tts.TTS_SAMPLE_RATE_HZ
import com.ketabkhan.app.domain.tts.TtsAudioChunk
import com.ketabkhan.app.domain.tts.TtsAvailability
import com.ketabkhan.app.domain.tts.TtsEngine
import com.ketabkhan.app.domain.tts.TtsSynthesisEvent
import com.ketabkhan.app.domain.tts.TtsVoice
import com.sun.jna.Pointer
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Phonon TTS engine implementation powered by the native Phonon C runtime (libptts_ffi.so).
 * Supports lazy loading, Rayon thread pool configuration, fa -> none language fallback,
 * sentence-by-sentence streaming, and voice selection.
 */
class PhononTtsEngine(
  private val context: Context,
  private val modelRepository: TtsModelRepository,
  private val bindingProvider: () -> PhononNativeInterface? = { PhononLibraryLocator.getBinding() },
) : TtsEngine {

  private val mutex = Mutex()
  private val isCancelled = AtomicBoolean(false)

  private var activeHandle: Pointer? = null
  private var loadedModelId: String? = null

  private val _engineState = MutableStateFlow<TtsAvailability>(TtsAvailability.Ready)
  override val engineState: StateFlow<TtsAvailability> = _engineState.asStateFlow()

  private val _selectedVoice = MutableStateFlow<TtsVoice?>(null)
  override val selectedVoice: StateFlow<TtsVoice?> = _selectedVoice.asStateFlow()

  private var _configuredThreads: Int = DEFAULT_RAYON_THREADS
  val configuredThreads: Int
    get() = _configuredThreads

  var acceptedLanguageCode: String? = null
    private set

  var languageResolutionReason: String? = null
    private set

  var lastBenchmarkResult: PhononSynthesisResult? = null
    private set

  var modelLoadTimeMs: Long? = null
    private set

  val activeModelManifest: ModelManifest?
    get() = modelRepository.activeModel.value ?: modelRepository.models.value.firstOrNull()

  init {
    applyRayonThreads(DEFAULT_RAYON_THREADS)
  }

  fun setThreadCount(threads: Int) {
    applyRayonThreads(threads)
  }

  private fun applyRayonThreads(threads: Int) {
    val clamped = when (threads) {
      1 -> 1
      4 -> 4
      else -> 2
    }
    _configuredThreads = clamped
    try {
      Os.setenv("RAYON_NUM_THREADS", clamped.toString(), true)
    } catch (e: Throwable) {
      runCatching { Log.w(TAG, "Could not set RAYON_NUM_THREADS in environment: ${e.message}") }
    }
  }

  override suspend fun checkAvailability(): TtsAvailability = withContext(Dispatchers.IO) {
    val libraryStatus = PhononLibraryLocator.checkStatus()
    if (!libraryStatus.isAvailable) {
      val state = TtsAvailability.Unavailable(
        reason = libraryStatus.failureReason ?: "کتابخانهٔ نیتیو Phonon (libptts_ffi.so) در دسترس نیست.",
        missingModel = false,
      )
      _engineState.value = state
      return@withContext state
    }

    modelRepository.ensureLoaded()
    val model = activeModelManifest
    if (model == null) {
      val state = TtsAvailability.Unavailable(
        reason = "هیچ مدل صوتی انتخاب نشده است. از بخش «مدل‌های صوتی» مدل cilla-mini را وارد یا انتخاب کنید.",
        missingModel = true,
      )
      _engineState.value = state
      return@withContext state
    }

    val state = TtsAvailability.Ready
    _engineState.value = state
    if (_selectedVoice.value == null) {
      val voices = listAvailableVoices()
      _selectedVoice.value = voices.firstOrNull()
    }
    state
  }

  override suspend fun isModelPresent(): Boolean = withContext(Dispatchers.IO) {
    modelRepository.ensureLoaded()
    activeModelManifest != null
  }

  override suspend fun listAvailableVoices(): List<TtsVoice> = withContext(Dispatchers.IO) {
    val model = activeModelManifest ?: return@withContext emptyList()
    val handle = activeHandle
    val binding = bindingProvider()

    val rawVoiceNames = if (handle != null && binding != null) {
      val queried = binding.pttsVoices(handle)
      if (queried.isNotEmpty()) queried else model.voices.map { it.id }
    } else {
      model.voices.map { it.id }
    }

    rawVoiceNames.map { rawId ->
      TtsVoice(
        id = rawId,
        displayName = mapFriendlyPersianVoiceName(rawId),
        languageTag = "fa-IR",
      )
    }
  }

  override suspend fun selectVoice(voiceId: String): Boolean = withContext(Dispatchers.IO) {
    val voices = listAvailableVoices()
    val match = voices.firstOrNull { it.id == voiceId } ?: return@withContext false
    _selectedVoice.value = match

    val handle = activeHandle
    val binding = bindingProvider()
    if (handle != null && binding != null) {
      binding.pttsSetVoice(handle, voiceId)
    }
    true
  }

  override fun synthesizeSentence(sentence: String): Flow<TtsSynthesisEvent> = channelFlow {
    isCancelled.set(false)
    val trimmed = sentence.trim()
    if (trimmed.isEmpty()) {
      send(TtsSynthesisEvent.Completed)
      return@channelFlow
    }

    val binding = bindingProvider()
    if (binding == null) {
      send(TtsSynthesisEvent.Failed("کتابخانهٔ نیتیو Phonon یافت نشد."))
      return@channelFlow
    }

    val handle = try {
      ensureModelLoaded(binding)
    } catch (e: Throwable) {
      send(TtsSynthesisEvent.Failed(e.message ?: "خطا در بارگذاری اولیهٔ مدل صوتی."))
      return@channelFlow
    }

    _selectedVoice.value?.id?.let { voiceId ->
      binding.pttsSetVoice(handle, voiceId)
    }

    send(TtsSynthesisEvent.Progress(0.05f, "در حال تولید صوت..."))

    var anyAudioEmitted = false
    try {
      val result = binding.pttsSpeak(handle, trimmed) { floatChunk ->
        if (isCancelled.get()) {
          return@pttsSpeak false
        }
        if (floatChunk.isNotEmpty()) {
          val pcm16 = ShortArray(floatChunk.size) { i ->
            val clamped = floatChunk[i].coerceIn(-1.0f, 1.0f)
            (clamped * 32767.0f).toInt().toShort()
          }
          val audioChunk = TtsAudioChunk(
            pcm16Mono = pcm16,
            sampleRateHz = TTS_SAMPLE_RATE_HZ,
            channelCount = TTS_CHANNEL_COUNT_MONO,
            isFinal = false,
          )
          trySend(TtsSynthesisEvent.AudioChunk(audioChunk))
          anyAudioEmitted = true
        }
        !isCancelled.get()
      }

      lastBenchmarkResult = result

      if (isCancelled.get()) {
        send(TtsSynthesisEvent.Cancelled)
      } else {
        send(TtsSynthesisEvent.Completed)
      }
    } catch (e: Throwable) {
      if (isCancelled.get()) {
        send(TtsSynthesisEvent.Cancelled)
      } else {
        send(TtsSynthesisEvent.Failed(e.message ?: "خطا در سنتز جمله"))
      }
    }
  }.flowOn(Dispatchers.IO)

  override fun cancel() {
    isCancelled.set(true)
  }

  override fun release() {
    isCancelled.set(true)
    val handle = activeHandle
    val binding = bindingProvider()
    if (handle != null && binding != null) {
      binding.pttsFree(handle)
    }
    activeHandle = null
    loadedModelId = null
  }

  private suspend fun ensureModelLoaded(binding: PhononNativeInterface): Pointer = mutex.withLock {
    val currentModel = activeModelManifest
      ?: throw IllegalStateException("مدل صوتی انتخاب نشده است.")

    if (activeHandle != null && loadedModelId == currentModel.id) {
      return activeHandle!!
    }

    // Release old handle if switching models
    activeHandle?.let { binding.pttsFree(it) }
    activeHandle = null
    loadedModelId = null

    _engineState.value = TtsAvailability.Loading("در حال بارگذاری مدل صوتی ${currentModel.displayName}...")

    val checkpointDir = prepareCheckpointDirectory(currentModel)
    applyRayonThreads(_configuredThreads)

    val startTime = SystemClock.elapsedRealtime()

    // 1. Try language "fa" first per spec
    var lang = "fa"
    var handle = binding.pttsNew(checkpointDir.absolutePath, 0, lang)

    if (handle == null) {
      val faError = binding.pttsLastError(null) ?: "کد زبان fa توسط ران‌تایم Phonon پشتیبانی نشد"
      runCatching { Log.i(TAG, "ptts_new failed with 'fa': $faError. Falling back to 'none'...") }

      // 2. Fallback to "none" per spec
      lang = "none"
      handle = binding.pttsNew(checkpointDir.absolutePath, 0, lang)

      if (handle == null) {
        val noneError = binding.pttsLastError(null) ?: "پوشهٔ چک‌پوینت Phonon معتبر نیست"
        _engineState.value = TtsAvailability.Unavailable("خطا در بارگذاری مدل صوتی Phonon: $noneError")
        throw IllegalStateException("خطا در ساخت نمونهٔ موتور Phonon: $noneError")
      }

      acceptedLanguageCode = "none"
      languageResolutionReason = "کد fa در جدول زبان‌های ران‌تایم Phonon یافت نشد ($faError)؛ کد none پذیرفته شد و به پاکسازی متن کتابخوان متکی است."
    } else {
      acceptedLanguageCode = "fa"
      languageResolutionReason = "کد زبان fa با موفقیت در ران‌تایم Phonon پذیرفته شد."
    }

    val loadDuration = SystemClock.elapsedRealtime() - startTime
    modelLoadTimeMs = loadDuration
    activeHandle = handle
    loadedModelId = currentModel.id
    _engineState.value = TtsAvailability.Ready

    // Set voice if chosen
    _selectedVoice.value?.id?.let { voiceId ->
      binding.pttsSetVoice(handle, voiceId)
    }

    handle
  }

  /**
   * Prepares and returns the checkpoint folder containing weights, tokenizer, config, and voices.
   */
  private fun prepareCheckpointDirectory(manifest: ModelManifest): File {
    val root = File(manifest.rootDirPath)
    val phononModelDir = File(root, "phonon/model")
    val targetDir = if (phononModelDir.exists() && phononModelDir.isDirectory) phononModelDir else root

    if (targetDir != root && targetDir.exists()) {
      root.listFiles()?.forEach { file ->
        if (file.isFile && (file.name.startsWith("tokenizer") || file.name.startsWith("config"))) {
          val dest = File(targetDir, file.name)
          if (!dest.exists()) {
            runCatching { file.copyTo(dest, overwrite = false) }
          }
        }
        if (file.isDirectory && (file.name == "prompts" || file.name == "voices")) {
          val destDir = File(targetDir, file.name)
          if (!destDir.exists()) {
            runCatching { file.copyRecursively(destDir, overwrite = false) }
          }
        }
      }
    }

    return targetDir
  }

  private fun mapFriendlyPersianVoiceName(voiceId: String): String {
    return when (voiceId.lowercase()) {
      "parisa" -> "پریسا"
      "voice1" -> "صدای ۱"
      "voice2" -> "صدای ۲"
      "cilla" -> "سیلا"
      else -> voiceId
    }
  }

  companion object {
    private const val TAG = "PhononTtsEngine"
    const val DEFAULT_RAYON_THREADS = 2
  }
}
