package com.ketabkhan.app.data.tts.`native`

import android.content.Context
import android.system.Os
import android.util.Log
import com.ketabkhan.app.data.model.ModelCheckpointResolver
import com.ketabkhan.app.data.model.ModelManifest
import com.ketabkhan.app.data.model.TtsModelRepository
import com.ketabkhan.app.domain.text.PersianSpeechNormalizer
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
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

data class PhononRuntimeDiagnostics(
  val resolvedCheckpointRelativePath: String? = null,
  val identifiedVoicesCount: Int = 0,
  val declaredLanguages: List<String> = emptyList(),
  val acceptedLanguageCode: String? = null,
  val languageResolutionReason: String? = null,
  val configuredThreads: Int = PhononTtsEngine.DEFAULT_RAYON_THREADS,
  val modelLoadTimeMs: Long? = null,
  val lastBenchmarkResult: PhononSynthesisResult? = null,
)

/**
 * Phonon TTS engine implementation powered by the native Phonon C runtime (libptts_ffi.so).
 * Resolves the real Phonon checkpoint directory structurally, performs clean `fa -> none`
 * language negotiation without surfacing false first-attempt errors, reads real voice IDs
 * directly from the engine, and measures real synthesis benchmarks.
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

  private val _availableVoicesFlow = MutableStateFlow<List<TtsVoice>>(emptyList())
  val availableVoicesFlow: StateFlow<List<TtsVoice>> = _availableVoicesFlow.asStateFlow()

  private val _runtimeDiagnostics = MutableStateFlow(PhononRuntimeDiagnostics())
  val runtimeDiagnostics: StateFlow<PhononRuntimeDiagnostics> = _runtimeDiagnostics.asStateFlow()

  private var _configuredThreads: Int = DEFAULT_RAYON_THREADS
  val configuredThreads: Int
    get() = _configuredThreads

  var acceptedLanguageCode: String? = null
    private set

  var languageResolutionReason: String? = null
    private set

  var resolvedCheckpointRelativePath: String? = null
    private set

  var identifiedVoicesCount: Int = 0
    private set

  var declaredLanguages: List<String> = emptyList()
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
    publishDiagnostics()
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
      resolvedCheckpointRelativePath = null
      identifiedVoicesCount = 0
      _availableVoicesFlow.value = emptyList()
      _selectedVoice.value = null
      publishDiagnostics()
      val state = TtsAvailability.Unavailable(
        reason = "هیچ مدل صوتی انتخاب نشده است. از بخش «مدل‌های صوتی» مدل cilla-mini را وارد یا انتخاب کنید.",
        missingModel = true,
      )
      _engineState.value = state
      return@withContext state
    }

    val packageRoot = ModelCheckpointResolver.resolvePackageRoot(File(model.rootDirPath))
    val resolution = ModelCheckpointResolver.resolve(packageRoot)
    if (resolution is ModelCheckpointResolver.ResolutionResult.NotFound) {
      resolvedCheckpointRelativePath = null
      identifiedVoicesCount = 0
      _availableVoicesFlow.value = emptyList()
      publishDiagnostics()
      val state = TtsAvailability.Unavailable(
        reason = resolution.errorMessage,
        missingModel = false,
        activeModelName = model.displayName,
        voiceCount = 0,
      )
      _engineState.value = state
      return@withContext state
    }

    val found = resolution as ModelCheckpointResolver.ResolutionResult.Found
    resolvedCheckpointRelativePath = found.relativePath
    if (model.checkpointRelativePath != found.relativePath) {
      modelRepository.updateCheckpointRelativePath(model.id, found.relativePath)
    }

    val voices = listAvailableVoices()
    _availableVoicesFlow.value = voices
    identifiedVoicesCount = voices.size
    if (_selectedVoice.value == null || voices.none { it.id == _selectedVoice.value?.id }) {
      _selectedVoice.value = voices.firstOrNull()
    }
    publishDiagnostics()

    val state = TtsAvailability.Ready
    _engineState.value = state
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

    val rawVoiceNames: List<String> = if (handle != null && binding != null && loadedModelId == model.id) {
      binding.pttsVoices(handle).filter { it.isNotBlank() }
    } else {
      resolvePreloadVoiceIds(model)
    }

    val mapped = rawVoiceNames.distinct().map { rawId ->
      TtsVoice(
        id = rawId,
        displayName = mapFriendlyPersianVoiceName(rawId),
        languageTag = "fa-IR",
      )
    }
    _availableVoicesFlow.value = mapped
    identifiedVoicesCount = mapped.size
    publishDiagnostics()
    mapped
  }

  override suspend fun selectVoice(voiceId: String): Boolean = withContext(Dispatchers.IO) {
    val voices = listAvailableVoices()
    val match = voices.firstOrNull { it.id == voiceId } ?: return@withContext false
    _selectedVoice.value = match

    val handle = activeHandle
    val binding = bindingProvider()
    if (handle != null && binding != null) {
      binding.pttsSetVoice(handle, match.id)
    }
    true
  }

  override fun synthesizeSentence(sentence: String): Flow<TtsSynthesisEvent> = channelFlow {
    isCancelled.set(false)
    lastBenchmarkResult = null
    publishDiagnostics()

    val trimmed = sentence.trim()
    val segments = PersianSpeechNormalizer.toSpokenSegments(trimmed)
      .filter { it.spokenText.isNotBlank() }
    if (segments.isEmpty()) {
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

    var totalFrames = 0
    var totalSamples = 0L
    var firstTtfaMs: Double? = null
    var totalSynthMs = 0.0
    var overallAnyAudioEmitted = false

    try {
      for ((index, segment) in segments.withIndex()) {
        if (isCancelled.get() || !currentCoroutineContext().isActive) {
          lastBenchmarkResult = null
          publishDiagnostics()
          send(TtsSynthesisEvent.Cancelled)
          return@channelFlow
        }

        var segmentAudioEmitted = false
        val segmentResult = binding.pttsSpeak(handle, segment.spokenText) { floatChunk ->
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
            segmentAudioEmitted = true
            overallAnyAudioEmitted = true
          }
          !isCancelled.get()
        }

        if (isCancelled.get() || !currentCoroutineContext().isActive) {
          lastBenchmarkResult = null
          publishDiagnostics()
          send(TtsSynthesisEvent.Cancelled)
          return@channelFlow
        }

        if (!segmentAudioEmitted || segmentResult.samples <= 0L) {
          lastBenchmarkResult = null
          publishDiagnostics()
          send(TtsSynthesisEvent.Failed("موتور صوتی Phonon هیچ بافر صوتی برای این جمله تولید نکرد."))
          return@channelFlow
        }

        totalFrames += segmentResult.frames
        totalSamples += segmentResult.samples
        if (firstTtfaMs == null) {
          firstTtfaMs = segmentResult.ttfaMs
        }
        totalSynthMs += segmentResult.totalMs

        if (index < segments.lastIndex && segment.pauseAfterMs > 0L) {
          val silenceSamples = ((segment.pauseAfterMs * TTS_SAMPLE_RATE_HZ) / 1000L).toInt()
          if (silenceSamples > 0) {
            if (isCancelled.get() || !currentCoroutineContext().isActive) {
              lastBenchmarkResult = null
              publishDiagnostics()
              send(TtsSynthesisEvent.Cancelled)
              return@channelFlow
            }
            send(
              TtsSynthesisEvent.AudioChunk(
                TtsAudioChunk(
                  pcm16Mono = ShortArray(silenceSamples),
                  sampleRateHz = TTS_SAMPLE_RATE_HZ,
                  channelCount = TTS_CHANNEL_COUNT_MONO,
                  isFinal = false,
                )
              )
            )
          }
        }
      }

      if (isCancelled.get()) {
        lastBenchmarkResult = null
        publishDiagnostics()
        send(TtsSynthesisEvent.Cancelled)
      } else if (!overallAnyAudioEmitted || totalSamples <= 0L) {
        lastBenchmarkResult = null
        publishDiagnostics()
        send(TtsSynthesisEvent.Failed("موتور صوتی Phonon هیچ بافر صوتی برای این جمله تولید نکرد."))
      } else {
        lastBenchmarkResult = PhononSynthesisResult(
          frames = totalFrames,
          samples = totalSamples,
          ttfaMs = firstTtfaMs ?: 0.0,
          totalMs = totalSynthMs,
        )
        publishDiagnostics()
        send(TtsSynthesisEvent.Completed)
      }
    } catch (e: Throwable) {
      lastBenchmarkResult = null
      publishDiagnostics()
      if (isCancelled.get()) {
        send(TtsSynthesisEvent.Cancelled)
      } else {
        val modelRoot = activeModelManifest?.rootDirPath?.let(::File)
        val safeErr = sanitizeNativeError(e.message, modelRoot) ?: "خطا در سنتز جمله"
        send(TtsSynthesisEvent.Failed(safeErr))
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
    lastBenchmarkResult = null
    modelLoadTimeMs = null
    acceptedLanguageCode = null
    languageResolutionReason = null
    declaredLanguages = emptyList()
    publishDiagnostics()
  }

  private suspend fun ensureModelLoaded(binding: PhononNativeInterface): Pointer = mutex.withLock {
    modelRepository.ensureLoaded()
    val currentModel = activeModelManifest
      ?: throw IllegalStateException("مدل صوتی انتخاب نشده است.")

    if (activeHandle != null && loadedModelId == currentModel.id) {
      return activeHandle!!
    }

    // Release old handle if switching models
    activeHandle?.let { binding.pttsFree(it) }
    activeHandle = null
    loadedModelId = null
    lastBenchmarkResult = null
    modelLoadTimeMs = null
    acceptedLanguageCode = null
    languageResolutionReason = null
    declaredLanguages = emptyList()

    _engineState.value = TtsAvailability.Loading("در حال بارگذاری مدل صوتی ${currentModel.displayName}...")

    val modelDir = File(currentModel.rootDirPath)
    val packageRoot = ModelCheckpointResolver.resolvePackageRoot(modelDir)
    val resolution = ModelCheckpointResolver.resolve(packageRoot)
    if (resolution is ModelCheckpointResolver.ResolutionResult.NotFound) {
      resolvedCheckpointRelativePath = null
      identifiedVoicesCount = 0
      publishDiagnostics()
      _engineState.value = TtsAvailability.Unavailable(
        reason = resolution.errorMessage,
        missingModel = false,
        activeModelName = currentModel.displayName,
      )
      throw IllegalStateException(resolution.errorMessage)
    }

    val found = resolution as ModelCheckpointResolver.ResolutionResult.Found
    resolvedCheckpointRelativePath = found.relativePath

    // If legacy manifest lacked checkpointRelativePath or it changed, heal & persist without re-download
    if (currentModel.checkpointRelativePath != found.relativePath) {
      modelRepository.updateCheckpointRelativePath(currentModel.id, found.relativePath)
    }

    val checkpointDir = found.checkpointDir
    applyRayonThreads(_configuredThreads)

    val loadStartNs = System.nanoTime()

    // 1. Try language "fa" first. If rejected, consume/clear any leftover native error silently
    // and never expose the first-attempt error to the user.
    var handle = binding.pttsNew(checkpointDir.absolutePath, 0, "fa")

    if (handle == null) {
      val faInternalReason = runCatching { binding.pttsLastError(null) }.getOrNull()
      runCatching {
        Log.i(TAG, "ptts_new rejected 'fa' (${faInternalReason ?: "unsupported"}); clearing error and trying 'none'.")
      }

      // 2. Fallback to "none"
      handle = binding.pttsNew(checkpointDir.absolutePath, 0, "none")

      if (handle == null) {
        val rawNoneError = runCatching { binding.pttsLastError(null) }.getOrNull()
        val sanitizedNoneError = sanitizeNativeError(rawNoneError, checkpointDir, packageRoot, modelDir)
          ?: "ساخت نمونهٔ موتور نیتیو ناموفق بود"
        val relativeLabel = formatRelativeCheckpointLabel(found.relativePath)
        val actionableMessage = "خطا در بارگذاری مدل صوتی Phonon از مسیر چک‌پوینت «$relativeLabel»: " +
          "$sanitizedNoneError. لطفاً ساختار بستهٔ مدل (وجود config.json، فایل safetensors.، tokenizer.json و پوشهٔ صداها) را بررسی کنید یا مدل را دوباره وارد نمایید."

        publishDiagnostics()
        _engineState.value = TtsAvailability.Unavailable(
          reason = actionableMessage,
          missingModel = false,
          activeModelName = currentModel.displayName,
        )
        throw IllegalStateException(actionableMessage)
      }

      acceptedLanguageCode = "none"
      languageResolutionReason =
        "کد زبان fa در جدول زبان‌های ران‌تایم Phonon پشتیبانی نشد؛ موتور به‌طور خودکار با کد none بارگذاری شد و به پاکسازی متن کتابخوان متکی است."
    } else {
      acceptedLanguageCode = "fa"
      languageResolutionReason = "کد زبان fa با موفقیت در ران‌تایم Phonon پذیرفته شد."
    }

    val loadDurationMs = ((System.nanoTime() - loadStartNs) / 1_000_000L).coerceAtLeast(0L)
    modelLoadTimeMs = loadDurationMs
    activeHandle = handle
    loadedModelId = currentModel.id

    declaredLanguages = runCatching { binding.pttsLanguages(handle) }
      .getOrDefault(emptyList())
      .map { it.trim() }
      .filter { it.isNotEmpty() }
      .distinct()

    val nativeVoiceIds = runCatching { binding.pttsVoices(handle) }
      .getOrDefault(emptyList())
      .map { it.trim() }
      .filter { it.isNotEmpty() }
      .distinct()

    val mappedVoices = nativeVoiceIds.map { rawId ->
      TtsVoice(
        id = rawId,
        displayName = mapFriendlyPersianVoiceName(rawId),
        languageTag = "fa-IR",
      )
    }
    _availableVoicesFlow.value = mappedVoices
    identifiedVoicesCount = mappedVoices.size

    val currentSelected = _selectedVoice.value
    val nextSelected = if (currentSelected != null && mappedVoices.any { it.id == currentSelected.id }) {
      mappedVoices.first { it.id == currentSelected.id }
    } else {
      mappedVoices.firstOrNull()
    }
    _selectedVoice.value = nextSelected
    nextSelected?.let { binding.pttsSetVoice(handle, it.id) }

    _engineState.value = TtsAvailability.Ready
    publishDiagnostics()

    handle
  }

  private fun resolvePreloadVoiceIds(model: ModelManifest): List<String> {
    val packageRoot = ModelCheckpointResolver.resolvePackageRoot(File(model.rootDirPath))
    val resolution = ModelCheckpointResolver.resolve(packageRoot)
    if (resolution is ModelCheckpointResolver.ResolutionResult.Found && resolution.voiceFiles.isNotEmpty()) {
      return resolution.voiceFiles.mapNotNull { file ->
        file.nameWithoutExtension.trim().takeIf { it.isNotEmpty() }
      }.distinct()
    }
    return model.voices.mapNotNull { voice ->
      val fromRelative = File(voice.relativePath).nameWithoutExtension.trim()
      when {
        SYNTHETIC_VOICE_ID_REGEX.matches(voice.id) && fromRelative.isNotEmpty() -> fromRelative
        voice.id.isNotBlank() -> voice.id
        fromRelative.isNotEmpty() -> fromRelative
        else -> null
      }
    }.distinct()
  }

  private fun formatRelativeCheckpointLabel(relativePath: String): String {
    return if (relativePath == ModelCheckpointResolver.ROOT_RELATIVE_PATH) {
      "ریشهٔ بسته (.)"
    } else {
      relativePath
    }
  }

  private fun sanitizeNativeError(rawError: String?, vararg sensitiveDirs: File?): String? {
    val trimmed = rawError?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    var cleaned = trimmed
    for (dir in sensitiveDirs) {
      if (dir != null) {
        val abs = dir.absolutePath
        if (abs.isNotEmpty()) {
          cleaned = cleaned.replace(abs, "[مسیر چک‌پوینت]")
        }
        val canonical = runCatching { dir.canonicalPath }.getOrNull()
        if (!canonical.isNullOrEmpty()) {
          cleaned = cleaned.replace(canonical, "[مسیر چک‌پوینت]")
        }
      }
    }
    cleaned = cleaned.replace(PRIVATE_PATH_REGEX, "[مسیر خصوصی]")
    return cleaned.trim().takeIf { it.isNotEmpty() }
  }

  private fun publishDiagnostics() {
    _runtimeDiagnostics.value = PhononRuntimeDiagnostics(
      resolvedCheckpointRelativePath = resolvedCheckpointRelativePath,
      identifiedVoicesCount = identifiedVoicesCount,
      declaredLanguages = declaredLanguages,
      acceptedLanguageCode = acceptedLanguageCode,
      languageResolutionReason = languageResolutionReason,
      configuredThreads = _configuredThreads,
      modelLoadTimeMs = modelLoadTimeMs,
      lastBenchmarkResult = lastBenchmarkResult,
    )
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
    private val SYNTHETIC_VOICE_ID_REGEX = Regex("^voice_\\d+$")
    private val PRIVATE_PATH_REGEX = Regex("(/data/[^\\s]+|/storage/[^\\s]+|/sdcard/[^\\s]+|/tmp/[^\\s]+|tts_models/[^\\s]+|[A-Za-z]:\\\\[^\\s]+)")
  }
}
