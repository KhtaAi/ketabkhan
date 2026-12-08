package com.ketabkhan.app.domain.reading

import com.ketabkhan.app.data.pdf.DocumentBlockType
import com.ketabkhan.app.domain.tts.TTS_CHANNEL_COUNT_MONO
import com.ketabkhan.app.domain.tts.TTS_SAMPLE_RATE_HZ
import com.ketabkhan.app.domain.tts.TtsAudioChunk
import com.ketabkhan.app.domain.tts.TtsAvailability
import com.ketabkhan.app.domain.tts.TtsEngine
import com.ketabkhan.app.domain.tts.TtsSynthesisEvent
import com.ketabkhan.app.domain.tts.TtsVoice
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ReadingPlaybackControllerTest {

  class FakeAudioSink : TtsAudioSink {
    val totalAudioSamplesWritten = AtomicLong(0L)
    val totalSilenceMillisWritten = AtomicLong(0L)
    val openCount = AtomicInteger(0)
    val playCount = AtomicInteger(0)
    val pauseCount = AtomicInteger(0)
    val flushCount = AtomicInteger(0)
    val releaseCount = AtomicInteger(0)
    private var _isPlaying = false

    override val isPlaying: Boolean
      get() = _isPlaying

    override fun open(sampleRateHz: Int, channelCount: Int) {
      openCount.incrementAndGet()
    }

    override fun writeAudio(pcm16: ShortArray): Int {
      _isPlaying = true
      totalAudioSamplesWritten.addAndGet(pcm16.size.toLong())
      return pcm16.size
    }

    override fun writeSilence(durationMillis: Long) {
      totalSilenceMillisWritten.addAndGet(durationMillis)
    }

    override fun play() {
      _isPlaying = true
      playCount.incrementAndGet()
    }

    override fun pause() {
      _isPlaying = false
      pauseCount.incrementAndGet()
    }

    override fun flush() {
      _isPlaying = false
      flushCount.incrementAndGet()
    }

    override fun release() {
      _isPlaying = false
      releaseCount.incrementAndGet()
    }
  }

  class FakeTtsEngine(
    var availability: TtsAvailability = TtsAvailability.Ready,
    var failMessage: String? = null,
    var emitAudioChunks: Boolean = true,
  ) : TtsEngine {
    private val _engineState = MutableStateFlow(availability)
    override val engineState: StateFlow<TtsAvailability> = _engineState

    private val _selectedVoice = MutableStateFlow<TtsVoice?>(TtsVoice("parisa", "پریسا"))
    override val selectedVoice: StateFlow<TtsVoice?> = _selectedVoice

    private val _availableVoices = MutableStateFlow(listOf(TtsVoice("parisa", "پریسا")))
    val availableVoices: StateFlow<List<TtsVoice>> = _availableVoices

    val synthesizeCalls = mutableListOf<String>()
    val cancelled = AtomicBoolean(false)

    override suspend fun checkAvailability(): TtsAvailability = availability

    override suspend fun isModelPresent(): Boolean = true

    override suspend fun listAvailableVoices(): List<TtsVoice> = _availableVoices.value

    override suspend fun selectVoice(voiceId: String): Boolean {
      val v = _availableVoices.value.firstOrNull { it.id == voiceId } ?: return false
      _selectedVoice.value = v
      return true
    }

    override fun synthesizeSentence(sentence: String): Flow<TtsSynthesisEvent> = flow {
      synthesizeCalls.add(sentence)
      emit(TtsSynthesisEvent.Progress(0.1f, "تولید صوت..."))
      failMessage?.let { msg ->
        emit(TtsSynthesisEvent.Failed(msg))
        return@flow
      }
      if (emitAudioChunks) {
        emit(
          TtsSynthesisEvent.AudioChunk(
            TtsAudioChunk(
              pcm16Mono = ShortArray(480) { 1000 },
              sampleRateHz = TTS_SAMPLE_RATE_HZ,
              channelCount = TTS_CHANNEL_COUNT_MONO,
              isFinal = false,
            )
          )
        )
      }
      emit(TtsSynthesisEvent.Completed)
    }

    override fun cancel() {
      cancelled.set(true)
    }

    override fun release() {}
  }

  @Test
  fun `startPlayback with empty plan transitions directly to Completed`() = runTest {
    val engine = FakeTtsEngine()
    val sink = FakeAudioSink()
    val controller = ReadingPlaybackController(engine, sink, this, UnconfinedTestDispatcher(testScheduler))

    controller.startPlayback(ReadingPlan(items = emptyList(), skippedBlocks = emptyList(), startPage = 1, endPage = 1))
    advanceUntilIdle()

    assertTrue(controller.state.value is PlaybackState.Completed)
    assertEquals(0, (controller.state.value as PlaybackState.Completed).totalItemsPlayed)
    assertEquals(0, sink.totalAudioSamplesWritten.get())
  }

  @Test
  fun `startPlayback plays audio chunks and inserts role-aware silence intervals`() = runTest {
    val engine = FakeTtsEngine()
    val sink = FakeAudioSink()
    val controller = ReadingPlaybackController(engine, sink, this, UnconfinedTestDispatcher(testScheduler))

    val plan = ReadingPlan(
      items = listOf(
        ReadingItem(
          order = 1,
          role = DocumentBlockType.PAGE_TITLE,
          spokenText = "فصل اول",
          pageNumber = 1,
          pauseAfterMillis = 800L,
          sourceBlockId = "b1",
        ),
        ReadingItem(
          order = 2,
          role = DocumentBlockType.BODY_PARAGRAPH,
          spokenText = "این متن اول است.",
          pageNumber = 1,
          pauseAfterMillis = 400L,
          sourceBlockId = "b2",
        ),
      ),
      skippedBlocks = emptyList(),
      startPage = 1,
      endPage = 1,
    )

    controller.startPlayback(plan)
    advanceUntilIdle()

    assertEquals(2, engine.synthesizeCalls.size)
    assertEquals("فصل اول", engine.synthesizeCalls[0])
    assertEquals("این متن اول است.", engine.synthesizeCalls[1])

    assertEquals(960L, sink.totalAudioSamplesWritten.get())
    assertEquals(1200L, sink.totalSilenceMillisWritten.get())

    assertTrue(controller.state.value is PlaybackState.Completed)
    assertEquals(2, (controller.state.value as PlaybackState.Completed).totalItemsPlayed)
  }

  @Test
  fun `stopPlayback cancels engine, flushes sink, and returns to Idle`() = runTest {
    val engine = FakeTtsEngine()
    val sink = FakeAudioSink()
    val controller = ReadingPlaybackController(engine, sink, this, UnconfinedTestDispatcher(testScheduler))

    val plan = ReadingPlan(
      items = listOf(
        ReadingItem(
          order = 1,
          role = DocumentBlockType.BODY_PARAGRAPH,
          spokenText = "جملهٔ اول",
          pageNumber = 1,
          pauseAfterMillis = 400L,
          sourceBlockId = "b1",
        ),
      ),
      skippedBlocks = emptyList(),
      startPage = 1,
      endPage = 1,
    )

    controller.startPlayback(plan)
    controller.stopPlayback()
    advanceUntilIdle()

    assertTrue(engine.cancelled.get())
    assertEquals(PlaybackState.Idle, controller.state.value)
  }

  @Test
  fun `startPlayback with unavailable engine sets PlaybackState Error`() = runTest {
    val engine = FakeTtsEngine(availability = TtsAvailability.Unavailable("مدل بارگذاری نشده است"))
    val sink = FakeAudioSink()
    val controller = ReadingPlaybackController(engine, sink, this, UnconfinedTestDispatcher(testScheduler))

    val plan = ReadingPlan(
      items = listOf(
        ReadingItem(
          order = 1,
          role = DocumentBlockType.BODY_PARAGRAPH,
          spokenText = "تست",
          pageNumber = 1,
          pauseAfterMillis = 400L,
          sourceBlockId = "b1",
        ),
      ),
      skippedBlocks = emptyList(),
      startPage = 1,
      endPage = 1,
    )

    controller.startPlayback(plan)
    advanceUntilIdle()

    assertTrue(controller.state.value is PlaybackState.Error)
    val error = controller.state.value as PlaybackState.Error
    assertTrue(error.message.contains("مدل بارگذاری نشده است"))
    assertEquals(0L, sink.totalAudioSamplesWritten.get())
  }

  @Test
  fun `testSampleSentence synthesizes and produces benchmark metrics`() = runTest {
    val engine = FakeTtsEngine()
    val sink = FakeAudioSink()
    val controller = ReadingPlaybackController(engine, sink, this, UnconfinedTestDispatcher(testScheduler))

    controller.testSampleSentence("یک جمله برای آزمایش سرعت سنتز").join()
    val metrics = controller.testMetrics.value

    assertNotNull(metrics)
    assertEquals("پریسا", metrics!!.voiceName)
    assertTrue(metrics.audioDurationMs > 0.0)
    assertTrue(metrics.ttfaMs > 0.0)
    assertTrue(metrics.speedMultiplier > 0.0)
    assertTrue(sink.totalAudioSamplesWritten.get() > 0L)
  }

  @Test
  fun `testSampleSentence leaves testMetrics null and enters Error when synthesis fails`() = runTest {
    val engine = FakeTtsEngine(failMessage = "خطای بارگذاری مدل در مسیر phonon/model")
    val sink = FakeAudioSink()
    val controller = ReadingPlaybackController(engine, sink, this, UnconfinedTestDispatcher(testScheduler))

    controller.testSampleSentence("جملهٔ آزمایشی").join()

    assertNull("Failed synthesis must never produce fabricated benchmark metrics", controller.testMetrics.value)
    assertTrue(controller.state.value is PlaybackState.Error)
    assertTrue((controller.state.value as PlaybackState.Error).message.contains("phonon/model"))
  }

  @Test
  fun `testSampleSentence leaves testMetrics null when synthesis yields zero audio chunks`() = runTest {
    val engine = FakeTtsEngine(emitAudioChunks = false)
    val sink = FakeAudioSink()
    val controller = ReadingPlaybackController(engine, sink, this, UnconfinedTestDispatcher(testScheduler))

    controller.testSampleSentence("جملهٔ آزمایشی").join()

    assertNull("Zero-sample synthesis must never produce benchmark metrics", controller.testMetrics.value)
    assertTrue(controller.state.value is PlaybackState.Error)
  }

  @Test
  fun `startPlayback with positive startIndex synthesizes only from that index onward`() = runTest {
    val engine = FakeTtsEngine()
    val sink = FakeAudioSink()
    val controller = ReadingPlaybackController(engine, sink, this, UnconfinedTestDispatcher(testScheduler))

    val plan = ReadingPlan(
      items = listOf(
        ReadingItem(
          order = 1,
          role = DocumentBlockType.PAGE_TITLE,
          spokenText = "قلم اول نباید خوانده شود",
          pageNumber = 1,
          pauseAfterMillis = 1000L,
          sourceBlockId = "b1",
        ),
        ReadingItem(
          order = 2,
          role = DocumentBlockType.BODY_PARAGRAPH,
          spokenText = "قلم دوم نقطه شروع",
          pageNumber = 1,
          pauseAfterMillis = 350L,
          sourceBlockId = "b2",
        ),
        ReadingItem(
          order = 3,
          role = DocumentBlockType.BODY_PARAGRAPH,
          spokenText = "قلم سوم انتهای برنامه",
          pageNumber = 2,
          pauseAfterMillis = 400L,
          sourceBlockId = "b3",
        ),
      ),
      skippedBlocks = emptyList(),
      startPage = 1,
      endPage = 2,
    )

    controller.startPlayback(plan, startIndex = 1)
    advanceUntilIdle()

    assertEquals(
      listOf("قلم دوم نقطه شروع", "قلم سوم انتهای برنامه"),
      engine.synthesizeCalls,
    )
    assertEquals(960L, sink.totalAudioSamplesWritten.get())
    assertEquals(750L, sink.totalSilenceMillisWritten.get())
    assertTrue(controller.state.value is PlaybackState.Completed)
    assertEquals(3, (controller.state.value as PlaybackState.Completed).totalItemsPlayed)
  }
}
