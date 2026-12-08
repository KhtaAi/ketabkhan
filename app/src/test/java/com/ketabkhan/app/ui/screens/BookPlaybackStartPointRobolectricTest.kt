package com.ketabkhan.app.ui.screens

import android.content.Context
import android.net.Uri
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ApplicationProvider
import com.ketabkhan.app.data.pdf.BookRepository
import com.ketabkhan.app.data.pdf.DocumentBlockType
import com.ketabkhan.app.data.pdf.ImportOutcome
import com.ketabkhan.app.data.reading.ReadingSettingsRepository
import com.ketabkhan.app.domain.reading.PlaybackState
import com.ketabkhan.app.domain.text.PersianDigits
import com.ketabkhan.app.domain.tts.TTS_CHANNEL_COUNT_MONO
import com.ketabkhan.app.domain.tts.TTS_SAMPLE_RATE_HZ
import com.ketabkhan.app.domain.tts.TtsAudioChunk
import com.ketabkhan.app.domain.tts.TtsAvailability
import com.ketabkhan.app.domain.tts.TtsEngine
import com.ketabkhan.app.domain.tts.TtsSynthesisEvent
import com.ketabkhan.app.domain.tts.TtsVoice
import com.ketabkhan.app.ui.theme.KetabkhanTheme
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h891dp")
class BookPlaybackStartPointRobolectricTest {

  @get:Rule
  val composeTestRule = createComposeRule()

  @get:Rule
  val tempFolder = TemporaryFolder()

  private val context: Context
    get() = ApplicationProvider.getApplicationContext()

  private class HoldableSuccessTtsEngine : TtsEngine {
    override val engineState: StateFlow<TtsAvailability> = MutableStateFlow(TtsAvailability.Ready)
    private val voices = listOf(TtsVoice(id = "parisa", displayName = "پریسا"))
    private val _selected = MutableStateFlow<TtsVoice?>(voices.first())
    override val selectedVoice: StateFlow<TtsVoice?> = _selected

    val synthesizedTexts = mutableListOf<String>()

    @Volatile
    private var currentHold: CompletableDeferred<Unit>? = null

    fun releaseHold() {
      currentHold?.complete(Unit)
    }

    override suspend fun checkAvailability(): TtsAvailability = TtsAvailability.Ready
    override suspend fun isModelPresent(): Boolean = true
    override suspend fun listAvailableVoices(): List<TtsVoice> = voices
    override suspend fun selectVoice(voiceId: String): Boolean {
      val found = voices.firstOrNull { it.id == voiceId } ?: return false
      _selected.value = found
      return true
    }

    override fun synthesizeSentence(sentence: String): Flow<TtsSynthesisEvent> = flow {
      synthesizedTexts += sentence
      val hold = CompletableDeferred<Unit>()
      currentHold = hold
      emit(
        TtsSynthesisEvent.AudioChunk(
          TtsAudioChunk(
            pcm16Mono = ShortArray(480) { 800 },
            sampleRateHz = TTS_SAMPLE_RATE_HZ,
            channelCount = TTS_CHANNEL_COUNT_MONO,
            isFinal = false,
          )
        )
      )
      hold.await()
      emit(TtsSynthesisEvent.Completed)
    }

    override fun cancel() {
      currentHold?.cancel()
      currentHold = null
    }

    override fun release() {
      currentHold?.cancel()
      currentHold = null
    }
  }

  @Test
  fun `starting from item 2 in selected range sets playback itemIndex 2, activePlaybackPlan matches range, and stop clears it`() {
    val engine = HoldableSuccessTtsEngine()
    val viewModel = setupThreePageBook(engine)

    // Switch to SELECTED_RANGE mode via display settings sheet
    composeTestRule.onNodeWithTag("book_display_settings_button").performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("selected_range_tab").performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("display_settings_done_button").performClick()
    composeTestRule.waitForIdle()

    val loaded = viewModel.uiState.value as BookUiState.Loaded
    val rangePlan = loaded.rangeSummary.readingPlan
    assertTrue("Expected at least 3 reading items", rangePlan.items.size >= 3)

    composeTestRule.onNodeWithTag("range_preview_list").performScrollToNode(hasTestTag("reading_item_2"))
    composeTestRule.onNodeWithTag("start_from_item_2").assertIsDisplayed().performClick()

    waitForPlaying(viewModel)
    composeTestRule.waitForIdle()

    val playing = viewModel.playbackState.value as PlaybackState.Playing
    assertEquals(2, playing.itemIndex)
    assertEquals(rangePlan.items[1], playing.currentItem)
    assertEquals(rangePlan, viewModel.activePlaybackPlan.value)

    composeTestRule.onNodeWithTag("reading_playback_sheet").assertDoesNotExist()
    composeTestRule.onNodeWithTag("playback_mini_bar").assertIsDisplayed()
    composeTestRule.onNodeWithTag("mini_play_pause_button").assertIsDisplayed()
    composeTestRule.onNodeWithTag("mini_progress_text")
      .assertTextContains(
        "قلم ${PersianDigits.formatInt(2)} از ${PersianDigits.formatInt(rangePlan.items.size)}",
        substring = true,
      )

    composeTestRule.onNodeWithTag("mini_stop_button").assertIsDisplayed().performClick()
    ShadowLooper.idleMainLooper()
    composeTestRule.waitForIdle()

    assertNull(viewModel.activePlaybackPlan.value)
    assertEquals(PlaybackState.Idle, viewModel.playbackState.value)
  }

  @Test
  fun `starting from readable body block on page 2 builds page-2-to-end plan without changing range or viewMode`() {
    val engine = HoldableSuccessTtsEngine()
    val viewModel = setupThreePageBook(engine)

    val initial = viewModel.uiState.value as BookUiState.Loaded
    assertEquals(BookViewMode.FULL_PAGES, initial.viewMode)
    assertEquals(BookDisplayFormat.STRUCTURED, initial.displayFormat)
    val initialRangeStart = initial.rangeStart
    val initialRangeEnd = initial.rangeEnd

    val page2 = initial.content.pages[1]
    val headerBlock = page2.blocks.firstOrNull { it.type == DocumentBlockType.HEADER }
    val bodyBlockPage2 = page2.blocks.first { it.type == DocumentBlockType.BODY_PARAGRAPH }

    composeTestRule.onNodeWithTag("full_pages_list").performScrollToNode(hasTestTag("page_card_2"))
    composeTestRule.waitForIdle()

    // Non-readable header block must never render a start button
    if (headerBlock != null) {
      composeTestRule.onNodeWithTag("start_from_block_${headerBlock.id}").assertDoesNotExist()
    }

    composeTestRule.onNodeWithTag("start_from_block_${bodyBlockPage2.id}")
      .assertIsDisplayed()
      .performClick()

    waitForPlaying(viewModel)
    composeTestRule.waitForIdle()

    val playing = viewModel.playbackState.value as PlaybackState.Playing
    val activePlan = viewModel.activePlaybackPlan.value
    assertNotNull(activePlan)
    assertEquals(2, activePlan!!.startPage)
    assertEquals(3, activePlan.endPage)
    assertTrue(
      "Expected currentItem to match clicked block (${bodyBlockPage2.id}) but got ${playing.currentItem.sourceBlockId}",
      playing.currentItem.sourceBlockId == bodyBlockPage2.id ||
        playing.currentItem.sourceBlockId.startsWith("${bodyBlockPage2.id}_"),
    )

    // Verify range & viewMode & displayFormat & textSource were NOT altered
    val after = viewModel.uiState.value as BookUiState.Loaded
    assertEquals(BookViewMode.FULL_PAGES, after.viewMode)
    assertEquals(BookDisplayFormat.STRUCTURED, after.displayFormat)
    assertEquals(BookTextSource.CLEANED, after.textSource)
    assertEquals(initialRangeStart, after.rangeStart)
    assertEquals(initialRangeEnd, after.rangeEnd)

    // Verify mini bar progress counter matches activePlaybackPlan size, and playback sheet stays closed
    composeTestRule.onNodeWithTag("reading_playback_sheet").assertDoesNotExist()
    composeTestRule.onNodeWithTag("playback_mini_bar").assertIsDisplayed()
    composeTestRule.onNodeWithTag("mini_play_pause_button").assertIsDisplayed()
    composeTestRule.onNodeWithTag("mini_progress_text")
      .assertTextContains(
        "قلم ${PersianDigits.formatInt(playing.itemIndex)} از ${PersianDigits.formatInt(activePlan.items.size)}",
        substring = true,
      )

    viewModel.stopReadingPlayback()
    assertNull(viewModel.activePlaybackPlan.value)
  }

  @Test
  fun `starting from skipped footnote block falls back to first readable item on that same page`() {
    val engine = HoldableSuccessTtsEngine()
    val viewModel = setupThreePageBook(engine)

    val loaded = viewModel.uiState.value as BookUiState.Loaded
    assertEquals(false, loaded.readingSettings.readFootnotes)

    val page2 = loaded.content.pages[1]
    val footnoteBlock = page2.blocks.first { it.type == DocumentBlockType.FOOTNOTE }

    composeTestRule.onNodeWithTag("full_pages_list").performScrollToNode(hasTestTag("page_card_2"))
    composeTestRule.waitForIdle()

    composeTestRule.onNodeWithTag("start_from_block_${footnoteBlock.id}")
      .assertIsDisplayed()
      .performClick()

    waitForPlaying(viewModel)
    composeTestRule.waitForIdle()

    val playing = viewModel.playbackState.value as PlaybackState.Playing
    val activePlan = viewModel.activePlaybackPlan.value
    assertNotNull(activePlan)
    assertEquals(1, playing.itemIndex)
    assertEquals(2, playing.pageNumber)
    assertEquals(activePlan!!.items.first { it.pageNumber == 2 }, playing.currentItem)

    viewModel.stopReadingPlayback()
    assertNull(viewModel.activePlaybackPlan.value)
  }

  private fun waitForPlaying(viewModel: BookViewModel) {
    val deadline = System.currentTimeMillis() + 5_000L
    while (System.currentTimeMillis() < deadline) {
      ShadowLooper.idleMainLooper()
      val state = viewModel.playbackState.value
      if (state is PlaybackState.Playing) return
      if (state is PlaybackState.Error) {
        throw AssertionError("Playback entered Error state: ${state.message}")
      }
      Thread.sleep(25)
    }
    throw AssertionError("Timed out waiting for Playing; last playbackState=${viewModel.playbackState.value}, activePlan=${viewModel.activePlaybackPlan.value}")
  }

  private fun setupThreePageBook(engine: TtsEngine): BookViewModel {
    val pdfFile = buildMultiLineStructuredPdf(
      target = tempFolder.newFile("playback_start_${System.nanoTime()}.pdf"),
      title = "کتاب آزمایشی نقطه شروع",
      pages = listOf(
        listOf(
          LineSpec("عنوان تکراری کتاب", y = 785f, fontSize = 9f, rightX = 420f),
          LineSpec("فصل اول: آغاز روایت", y = 700f, fontSize = 18f, isBold = true, rightX = 430f),
          LineSpec("متن نخست صفحه اول کتابخوان درباره تاریخ و ادبیات فارسی است.", y = 650f, fontSize = 12f, rightX = 535f),
          LineSpec("جمله دوم صفحه اول درباره ساختار صفحات و خوانش صوتی است.", y = 632f, fontSize = 12f, rightX = 535f),
        ),
        listOf(
          LineSpec("عنوان تکراری کتاب", y = 785f, fontSize = 9f, rightX = 420f),
          LineSpec("مقدمه صفحه دوم", y = 700f, fontSize = 16f, isBold = true, rightX = 410f),
          LineSpec("این بند نخست بدنه در صفحه دوم کتاب برای آزمایش پخش صوتی است.", y = 650f, fontSize = 12f, rightX = 535f),
          LineSpec("جمله دوم همین بند بدنه در صفحه دوم کتاب ادامه پیدا می‌کند.", y = 632f, fontSize = 12f, rightX = 535f),
          LineSpec("پاورقی نمونه در پایین صفحه دوم.", y = 100f, fontSize = 9f, rightX = 500f),
        ),
        listOf(
          LineSpec("عنوان تکراری کتاب", y = 785f, fontSize = 9f, rightX = 420f),
          LineSpec("این متن صفحه سوم و پایانی کتاب است.", y = 650f, fontSize = 12f, rightX = 535f),
        ),
      ),
    )

    val bookRepo = BookRepository(context)
    val settingsRepo = ReadingSettingsRepository(context)
    val bookId = runBlocking {
      (bookRepo.importAndExtractBook(Uri.fromFile(pdfFile)) {} as ImportOutcome.Success).book.id
    }
    val viewModel = BookViewModel(
      bookId = bookId,
      repository = bookRepo,
      ttsEngine = engine,
      readingSettingsRepository = settingsRepo,
    )

    composeTestRule.setContent {
      KetabkhanTheme {
        BookScreen(viewModel = viewModel, onNavigateBack = {})
      }
    }

    composeTestRule.waitUntil(timeoutMillis = 15_000) {
      ShadowLooper.idleMainLooper()
      viewModel.uiState.value is BookUiState.Loaded
    }
    ShadowLooper.idleMainLooper()
    composeTestRule.waitForIdle()
    return viewModel
  }

  private data class LineSpec(
    val logicalText: String,
    val y: Float,
    val fontSize: Float,
    val isBold: Boolean = false,
    val rightX: Float,
  )

  private fun buildMultiLineStructuredPdf(
    target: File,
    title: String,
    pages: List<List<LineSpec>>,
  ): File {
    val allChars = mutableSetOf(' ')
    val visualPages = pages.map { lines ->
      lines.map { spec ->
        val visual = toVisual(spec.logicalText)
        visual.forEach { allChars.add(it) }
        spec to visual
      }
    }
    val charToCode = mutableMapOf<Char, Int>()
    allChars.forEachIndexed { idx, ch -> charToCode[ch] = idx + 1 }

    val toUnicodeCMap = buildString {
      append("/CIDInit /ProcSet findresource begin\n12 dict begin\nbegincmap\n")
      append("/CIDSystemInfo << /Registry (Adobe) /Ordering (UCS) /Supplement 0 >> def\n")
      append("/CMapName /Adobe-Identity-UCS def\n/CMapType 2 def\n")
      append("1 begincodespacerange\n<0001> <00FF>\nendcodespacerange\n")
      append("${charToCode.size} beginbfchar\n")
      for ((ch, code) in charToCode) {
        append("<${"%04X".format(code)}> <${"%04X".format(ch.code)}>\n")
      }
      append("endbfchar\nendcmap\nCMapName currentdict /CMap defineresource pop\nend\nend\n")
    }

    val objBodies = mutableListOf<String>()
    val pageObjStart = 7
    val kidsRefs = visualPages.indices.joinToString(" ") { idx -> "${pageObjStart + idx * 2} 0 R" }
    val titleHex = title.toByteArray(Charsets.UTF_16BE).joinToString("") { "%02X".format(it) }

    objBodies += "<< /Type /Catalog /Pages 2 0 R >>"
    objBodies += "<< /Type /Pages /Kids [$kidsRefs] /Count ${visualPages.size} >>"
    objBodies += "<< /Title <FEFF$titleHex> >>"
    objBodies += "<< /Type /Font /Subtype /Type0 /BaseFont /StartPointFont /Encoding /Identity-H /DescendantFonts [<< /Type /Font /Subtype /CIDFontType2 /BaseFont /StartPointFont /CIDSystemInfo << /Registry (Adobe) /Ordering (Identity) /Supplement 0 >> /DW 500 >>] /ToUnicode 6 0 R >>"
    objBodies += "<< /Type /Font /Subtype /Type0 /BaseFont /StartPointFont-Bold /Encoding /Identity-H /DescendantFonts [<< /Type /Font /Subtype /CIDFontType2 /BaseFont /StartPointFont-Bold /CIDSystemInfo << /Registry (Adobe) /Ordering (Identity) /Supplement 0 >> /DW 500 /FontDescriptor << /Type /FontDescriptor /FontName /StartPointFont-Bold /FontWeight 700 /Flags 262144 >> >>] /ToUnicode 6 0 R >>"
    objBodies += "<< /Length ${toUnicodeCMap.toByteArray(Charsets.US_ASCII).size} >>\nstream\n${toUnicodeCMap}endstream"

    for (page in visualPages) {
      val stream = buildString {
        for ((spec, visual) in page) {
          val adv = spec.fontSize * 0.45f
          val leftX = (spec.rightX - visual.length * adv).coerceAtLeast(40f)
          val hex = visual.map { "%04X".format(charToCode[it] ?: 1) }.joinToString("")
          val fontRef = if (spec.isBold) "/F2" else "/F1"
          append("BT $fontRef ${spec.fontSize} Tf 1 0 0 1 $leftX ${spec.y} Tm <$hex> Tj ET\n")
        }
      }
      val contentObjId = pageObjStart + visualPages.indexOf(page) * 2 + 1
      objBodies += "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 595 842] /Resources << /Font << /F1 4 0 R /F2 5 0 R >> >> /Contents $contentObjId 0 R >>"
      objBodies += "<< /Length ${stream.toByteArray(Charsets.US_ASCII).size} >>\nstream\n${stream}endstream"
    }

    val out = StringBuilder("%PDF-1.4\n")
    val offsets = mutableListOf<Int>()
    for ((idx, body) in objBodies.withIndex()) {
      offsets += out.toString().toByteArray(Charsets.US_ASCII).size
      out.append("${idx + 1} 0 obj\n$body\nendobj\n")
    }
    val xrefOffset = out.toString().toByteArray(Charsets.US_ASCII).size
    out.append("xref\n0 ${objBodies.size + 1}\n0000000000 65535 f \n")
    offsets.forEach { out.append(String.format("%010d 00000 n \n", it)) }
    out.append("trailer\n<< /Size ${objBodies.size + 1} /Root 1 0 R /Info 3 0 R >>\nstartxref\n$xrefOffset\n%%EOF\n")

    target.writeBytes(out.toString().toByteArray(Charsets.US_ASCII))
    return target
  }

  private fun toVisual(logical: String): String {
    val bidi = java.text.Bidi(logical, java.text.Bidi.DIRECTION_DEFAULT_RIGHT_TO_LEFT)
    val runCount = bidi.runCount
    val levels = ByteArray(runCount)
    val runs = Array(runCount) { "" }
    for (i in 0 until runCount) {
      levels[i] = bidi.getRunLevel(i).toByte()
      val slice = logical.substring(bidi.getRunStart(i), bidi.getRunLimit(i))
      runs[i] = if (levels[i].toInt() % 2 == 1) slice.reversed() else slice
    }
    java.text.Bidi.reorderVisually(levels, 0, runs, 0, runCount)
    return runs.joinToString("")
  }
}
