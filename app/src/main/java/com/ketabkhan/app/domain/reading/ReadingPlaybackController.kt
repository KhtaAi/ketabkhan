package com.ketabkhan.app.domain.reading

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import com.ketabkhan.app.data.tts.`native`.PhononTtsEngine
import com.ketabkhan.app.domain.tts.TTS_CHANNEL_COUNT_MONO
import com.ketabkhan.app.domain.tts.TTS_SAMPLE_RATE_HZ
import com.ketabkhan.app.domain.tts.TtsAvailability
import com.ketabkhan.app.domain.tts.TtsEngine
import com.ketabkhan.app.domain.tts.TtsSynthesisEvent
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface PlaybackState {
  data object Idle : PlaybackState

  data class LoadingModel(
    val message: String = "در حال بارگذاری مدل صوتی...",
  ) : PlaybackState

  data class Synthesizing(
    val currentItem: ReadingItem,
    val itemIndex: Int,
    val totalItems: Int,
    val pageNumber: Int,
    val progressFraction: Float,
  ) : PlaybackState

  data class Playing(
    val currentItem: ReadingItem,
    val itemIndex: Int,
    val totalItems: Int,
    val pageNumber: Int,
    val progressFraction: Float,
  ) : PlaybackState

  data class Paused(
    val currentItem: ReadingItem,
    val itemIndex: Int,
    val totalItems: Int,
    val pageNumber: Int,
    val progressFraction: Float,
  ) : PlaybackState

  data class Completed(
    val totalItemsPlayed: Int,
  ) : PlaybackState

  data class Error(
    val message: String,
    val itemIndex: Int? = null,
  ) : PlaybackState
}

data class SingleSentenceTestMetrics(
  val modelLoadTimeMs: Long,
  val ttfaMs: Double,
  val totalSynthesisMs: Double,
  val audioDurationMs: Double,
  val speedMultiplier: Double,
  val realTimeFactor: Double,
  val voiceName: String,
)

/**
 * Interface for audio playback output.
 * Default is [AudioTrackTtsSink], easily swappable for testing.
 */
interface TtsAudioSink {
  fun open(sampleRateHz: Int = TTS_SAMPLE_RATE_HZ, channelCount: Int = TTS_CHANNEL_COUNT_MONO)
  fun writeAudio(pcm16: ShortArray): Int
  fun writeSilence(durationMillis: Long)
  fun play()
  fun pause()
  fun flush()
  fun release()
  val isPlaying: Boolean
}

class AudioTrackTtsSink : TtsAudioSink {
  private var track: AudioTrack? = null
  private var _isPlaying = false

  override val isPlaying: Boolean
    get() = _isPlaying

  override fun open(sampleRateHz: Int, channelCount: Int) {
    if (track != null) return

    val minBuf = AudioTrack.getMinBufferSize(
      sampleRateHz,
      AudioFormat.CHANNEL_OUT_MONO,
      AudioFormat.ENCODING_PCM_16BIT,
    )
    val bufferSize = maxOf(minBuf * 4, sampleRateHz * 2)

    val audioAttributes = AudioAttributes.Builder()
      .setUsage(AudioAttributes.USAGE_MEDIA)
      .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
      .build()

    val audioFormat = AudioFormat.Builder()
      .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
      .setSampleRate(sampleRateHz)
      .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
      .build()

    track = AudioTrack.Builder()
      .setAudioAttributes(audioAttributes)
      .setAudioFormat(audioFormat)
      .setBufferSizeInBytes(bufferSize)
      .setTransferMode(AudioTrack.MODE_STREAM)
      .build()
  }

  override fun writeAudio(pcm16: ShortArray): Int {
    val t = track ?: return 0
    if (!_isPlaying && t.state == AudioTrack.STATE_INITIALIZED) {
      t.play()
      _isPlaying = true
    }
    return t.write(pcm16, 0, pcm16.size)
  }

  override fun writeSilence(durationMillis: Long) {
    if (durationMillis <= 0L) return
    val sampleCount = ((TTS_SAMPLE_RATE_HZ * durationMillis) / 1000L).toInt()
    if (sampleCount <= 0) return
    val silence = ShortArray(sampleCount)
    writeAudio(silence)
  }

  override fun play() {
    track?.let { t ->
      if (t.state == AudioTrack.STATE_INITIALIZED && t.playState != AudioTrack.PLAYSTATE_PLAYING) {
        t.play()
        _isPlaying = true
      }
    }
  }

  override fun pause() {
    track?.let { t ->
      if (t.state == AudioTrack.STATE_INITIALIZED && t.playState == AudioTrack.PLAYSTATE_PLAYING) {
        t.pause()
        _isPlaying = false
      }
    }
  }

  override fun flush() {
    track?.let { t ->
      if (t.state == AudioTrack.STATE_INITIALIZED) {
        t.pause()
        t.flush()
        _isPlaying = false
      }
    }
  }

  override fun release() {
    _isPlaying = false
    track?.let { t ->
      try {
        if (t.state == AudioTrack.STATE_INITIALIZED) {
          t.pause()
          t.flush()
          t.stop()
        }
      } catch (_: Throwable) {
      } finally {
        t.release()
      }
    }
    track = null
  }
}

/**
 * Controller orchestrating sentence-by-sentence reading plan playback.
 * Handles AudioTrack streaming, role-based silence intervals, pause/resume,
 * cancellation, and sample sentence benchmarking.
 */
class ReadingPlaybackController(
  private val ttsEngine: TtsEngine,
  private val audioSink: TtsAudioSink = AudioTrackTtsSink(),
  private val scope: CoroutineScope,
  private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
) {

  private val _state = MutableStateFlow<PlaybackState>(PlaybackState.Idle)
  val state: StateFlow<PlaybackState> = _state.asStateFlow()

  private val _testMetrics = MutableStateFlow<SingleSentenceTestMetrics?>(null)
  val testMetrics: StateFlow<SingleSentenceTestMetrics?> = _testMetrics.asStateFlow()

  private var activeJob: Job? = null
  private var pauseSignal = CompletableDeferred<Unit>().apply { complete(Unit) }
  private val isPaused = AtomicBoolean(false)

  fun startPlayback(plan: ReadingPlan, startIndex: Int = 0) {
    stopPlayback()

    if (plan.items.isEmpty()) {
      _state.value = PlaybackState.Completed(0)
      return
    }

    isPaused.set(false)
    pauseSignal = CompletableDeferred<Unit>().apply { complete(Unit) }

    activeJob = scope.launch(dispatcher) {
      try {
        val availability = ttsEngine.checkAvailability()
        if (availability is TtsAvailability.Unavailable) {
          _state.value = PlaybackState.Error(availability.reason)
          return@launch
        }

        _state.value = PlaybackState.LoadingModel()
        audioSink.open()

        val items = plan.items
        val total = items.size
        val safeStart = startIndex.coerceIn(0, total - 1)

        for (i in safeStart until total) {
          checkPaused()

          val item = items[i]
          val fraction = if (total > 0) (i + 1).toFloat() / total.toFloat() else 1f

          _state.value = PlaybackState.Synthesizing(
            currentItem = item,
            itemIndex = i + 1,
            totalItems = total,
            pageNumber = item.pageNumber,
            progressFraction = fraction,
          )

          var sentenceFailedError: String? = null

          ttsEngine.synthesizeSentence(item.spokenText).collect { event ->
            checkPaused()
            when (event) {
              is TtsSynthesisEvent.AudioChunk -> {
                _state.value = PlaybackState.Playing(
                  currentItem = item,
                  itemIndex = i + 1,
                  totalItems = total,
                  pageNumber = item.pageNumber,
                  progressFraction = fraction,
                )
                audioSink.writeAudio(event.chunk.pcm16Mono)
              }

              is TtsSynthesisEvent.Failed -> {
                sentenceFailedError = event.message
              }

              is TtsSynthesisEvent.Cancelled -> {
                throw CancellationException("Playback cancelled")
              }

              else -> Unit
            }
          }

          if (sentenceFailedError != null) {
            _state.value = PlaybackState.Error(sentenceFailedError, itemIndex = i + 1)
            audioSink.flush()
            return@launch
          }

          checkPaused()

          // Role-aware pause between reading items inserted via audio sink silence
          if (item.pauseAfterMillis > 0L) {
            audioSink.writeSilence(item.pauseAfterMillis)
          }
        }

        _state.value = PlaybackState.Completed(total)
      } catch (_: CancellationException) {
        _state.value = PlaybackState.Idle
      } catch (t: Throwable) {
        _state.value = PlaybackState.Error(t.message ?: "خطای ناشناخته در پخش صوتی")
      } finally {
        audioSink.flush()
      }
    }
  }

  fun pause() {
    if (activeJob?.isActive == true && isPaused.compareAndSet(false, true)) {
      pauseSignal = CompletableDeferred()
      audioSink.pause()
      val current = _state.value
      if (current is PlaybackState.Playing) {
        _state.value = PlaybackState.Paused(
          currentItem = current.currentItem,
          itemIndex = current.itemIndex,
          totalItems = current.totalItems,
          pageNumber = current.pageNumber,
          progressFraction = current.progressFraction,
        )
      } else if (current is PlaybackState.Synthesizing) {
        _state.value = PlaybackState.Paused(
          currentItem = current.currentItem,
          itemIndex = current.itemIndex,
          totalItems = current.totalItems,
          pageNumber = current.pageNumber,
          progressFraction = current.progressFraction,
        )
      }
    }
  }

  fun resume() {
    if (activeJob?.isActive == true && isPaused.compareAndSet(true, false)) {
      audioSink.play()
      pauseSignal.complete(Unit)
      val current = _state.value
      if (current is PlaybackState.Paused) {
        _state.value = PlaybackState.Playing(
          currentItem = current.currentItem,
          itemIndex = current.itemIndex,
          totalItems = current.totalItems,
          pageNumber = current.pageNumber,
          progressFraction = current.progressFraction,
        )
      }
    }
  }

  fun stopPlayback() {
    ttsEngine.cancel()
    activeJob?.cancel()
    activeJob = null
    isPaused.set(false)
    pauseSignal.complete(Unit)
    audioSink.flush()
    audioSink.release()
    _state.value = PlaybackState.Idle
  }

  /**
   * Synthesizes and plays a single test sentence, recording real model load time,
   * TTFA (time to first audio buffer), and real-time speed multiplier ONLY if
   * synthesis completes successfully with actual audio frames.
   */
  fun testSampleSentence(
    sentence: String = "کتابخوان، برنامهٔ متن‌باز فارسی برای خواندن کتاب‌های متنی و پی‌دی‌اف.",
    voiceId: String? = null,
  ): Job {
    stopPlayback()
    _testMetrics.value = null

    val job = scope.launch(dispatcher) {
      try {
        val prepStartNs = System.nanoTime()
        val availability = ttsEngine.checkAvailability()
        if (availability is TtsAvailability.Unavailable) {
          _testMetrics.value = null
          _state.value = PlaybackState.Error(availability.reason)
          return@launch
        }

        if (voiceId != null) {
          ttsEngine.selectVoice(voiceId)
        }

        _state.value = PlaybackState.LoadingModel("در حال آماده‌سازی آزمایش یک جمله...")
        audioSink.open()

        val sampleItem = ReadingItem(
          order = 1,
          role = com.ketabkhan.app.data.pdf.DocumentBlockType.BODY_PARAGRAPH,
          spokenText = sentence,
          pageNumber = 1,
          pauseAfterMillis = 0L,
          sourceBlockId = "sample_test",
        )

        _state.value = PlaybackState.Synthesizing(
          currentItem = sampleItem,
          itemIndex = 1,
          totalItems = 1,
          pageNumber = 1,
          progressFraction = 0.5f,
        )

        var totalSamplesDelivered = 0L
        var firstAudioTtfaMs: Double? = null
        var failedMessage: String? = null
        var wasCancelled = false
        var wasCompleted = false
        val synthesisStartNs = System.nanoTime()

        ttsEngine.synthesizeSentence(sentence).collect { event ->
          when (event) {
            is TtsSynthesisEvent.AudioChunk -> {
              if (firstAudioTtfaMs == null && event.chunk.pcm16Mono.isNotEmpty()) {
                firstAudioTtfaMs = ((System.nanoTime() - synthesisStartNs).coerceAtLeast(1L)) / 1_000_000.0
              }
              _state.value = PlaybackState.Playing(
                currentItem = sampleItem,
                itemIndex = 1,
                totalItems = 1,
                pageNumber = 1,
                progressFraction = 0.9f,
              )
              totalSamplesDelivered += event.chunk.pcm16Mono.size
              audioSink.writeAudio(event.chunk.pcm16Mono)
            }

            is TtsSynthesisEvent.Failed -> {
              failedMessage = event.message
            }

            is TtsSynthesisEvent.Cancelled -> {
              wasCancelled = true
            }

            is TtsSynthesisEvent.Completed -> {
              wasCompleted = true
            }

            else -> Unit
          }
        }

        if (wasCancelled) {
          _testMetrics.value = null
          _state.value = PlaybackState.Idle
          return@launch
        }

        if (failedMessage != null) {
          _testMetrics.value = null
          _state.value = PlaybackState.Error(failedMessage!!)
          return@launch
        }

        if (!wasCompleted || totalSamplesDelivered <= 0L || firstAudioTtfaMs == null) {
          _testMetrics.value = null
          _state.value = PlaybackState.Error("سنتز صوتی کامل نشد یا هیچ بافر صوتی تولید نکرد.")
          return@launch
        }

        val totalSynthesisMs = ((System.nanoTime() - synthesisStartNs).coerceAtLeast(1L)) / 1_000_000.0
        val audioDurationMs = (totalSamplesDelivered.toDouble() / TTS_SAMPLE_RATE_HZ.toDouble()) * 1000.0
        val ttfaMs = firstAudioTtfaMs!!
        val rtf = totalSynthesisMs / audioDurationMs
        val speedMultiplier = audioDurationMs / totalSynthesisMs

        val phononEngine = ttsEngine as? PhononTtsEngine
        val measuredPrepMs = ((synthesisStartNs - prepStartNs) / 1_000_000L).coerceAtLeast(0L)
        val modelLoadTimeMs = phononEngine?.modelLoadTimeMs ?: measuredPrepMs

        val activeVoice = ttsEngine.selectedVoice.value?.let { voice ->
          voice.displayName.ifBlank { voice.id }
        } ?: "نامشخص"

        _testMetrics.value = SingleSentenceTestMetrics(
          modelLoadTimeMs = modelLoadTimeMs,
          ttfaMs = ttfaMs,
          totalSynthesisMs = totalSynthesisMs,
          audioDurationMs = audioDurationMs,
          speedMultiplier = speedMultiplier,
          realTimeFactor = rtf,
          voiceName = activeVoice,
        )

        _state.value = PlaybackState.Completed(1)
      } catch (_: CancellationException) {
        _testMetrics.value = null
        _state.value = PlaybackState.Idle
      } catch (t: Throwable) {
        _testMetrics.value = null
        _state.value = PlaybackState.Error(t.message ?: "خطا در آزمایش جمله")
      } finally {
        audioSink.flush()
      }
    }
    activeJob = job
    return job
  }

  fun clearTestMetrics() {
    _testMetrics.value = null
  }

  private suspend fun checkPaused() {
    if (isPaused.get()) {
      pauseSignal.await()
    }
  }

  fun release() {
    stopPlayback()
  }
}
