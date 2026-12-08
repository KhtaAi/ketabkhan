package com.ketabkhan.app.ui.screens

import android.content.Context
import android.net.Uri
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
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
import java.util.concurrent.CopyOnWriteArrayList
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
class BookFollowAlongRobolectricTest {

  @get:Rule
  val composeTestRule = createComposeRule()

  @get:Rule
  val tempFolder = TemporaryFolder()

  private val context: Context
    get() = ApplicationProvider.getApplicationContext()

  private class HoldableFollowAlongTtsEngine : TtsEngine {
    override val engineState: StateFlow<TtsAvailability> = MutableStateFlow(TtsAvailability.Ready)
    private val voices = listOf(TtsVoice(id = "parisa", displayName = "پریسا"))
    private val _selected = MutableStateFlow<TtsVoice?>(voices.first())
    override val selectedVoice: StateFlow<TtsVoice?> = _selected

    val synthesizedTexts = CopyOnWriteArrayList<String>()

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
            pcm16Mono = ShortArray(480) { 900 },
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
  fun `resolveActiveBlockId strips _toc_announce and trailing _s or _fn suffixes deterministically`() {
    assertEquals("p1_b0", resolveActiveBlockId("p1_b0_toc_announce"))
    assertEquals("p2_b3", resolveActiveBlockId("p2_b3_s0"))
    assertEquals("p2_b3", resolveActiveBlockId("p2_b3_s14"))
    assertEquals("p4_b2", resolveActiveBlockId("p4_b2_fn2"))
    assertEquals("p1_b1", resolveActiveBlockId("p1_b1"))
    assertEquals("sample_test", resolveActiveBlockId("sample_test"))
  }

  @Test
  fun `playback shows PlaybackMiniBar without opening sheet, hides footer, highlights active_reading_block, and auto-scrolls page_card_2 into view`() {
    val engine = HoldableFollowAlongTtsEngine()
    val viewModel = setupTallMultiPageBook(engine)

    val loaded = viewModel.uiState.value as BookUiState.Loaded
    val page1Bodies = loaded.content.pages[0].blocks.filter { it.type == DocumentBlockType.BODY_PARAGRAPH }
    val page2Title = loaded.content.pages[1].blocks.first { it.type == DocumentBlockType.PAGE_TITLE }
    assertTrue("Expected multiple body blocks on tall Page 1", page1Bodies.size >= 2)

    // Page 2 starts off-screen because Page 1 exceeds viewport height
    composeTestRule.onNodeWithTag("page_card_2").assertDoesNotExist()

    // Start from the first body block on Page 1 -> mini bar replaces footer, sheet remains closed
    composeTestRule.onNodeWithTag("start_from_block_${page1Bodies.first().id}")
      .assertIsDisplayed()
      .performClick()

    waitForPlayingMatching(viewModel) { it.pageNumber == 1 && it.itemIndex == 1 }
    composeTestRule.waitForIdle()

    composeTestRule.onNodeWithTag("mini_play_pause_button").assertIsDisplayed()
    composeTestRule.onNodeWithTag("read_aloud_button").assertDoesNotExist()
    composeTestRule.onNodeWithTag("reading_playback_sheet").assertDoesNotExist()
    composeTestRule.onNodeWithTag("active_reading_block")
      .assertIsDisplayed()
      .assertTextContains("بخش نخست متن طولانی صفحه اول", substring = true)

    // Advance sequentially through remaining items on Page 1 into Page 2 WITHOUT any manual scroll
    val page1ItemsCount = loaded.rangeSummary.readingPlan.items.count { it.pageNumber == 1 }
    for (nextIdx in 2..page1ItemsCount) {
      engine.releaseHold()
      waitForPlayingMatching(viewModel) { it.itemIndex == nextIdx }
    }
    engine.releaseHold()
    waitForPlayingMatching(viewModel) { it.pageNumber == 2 }
    composeTestRule.waitForIdle()

    composeTestRule.onNodeWithTag("page_card_2").assertIsDisplayed()
    composeTestRule.onNodeWithTag("mini_play_pause_button").assertIsDisplayed()
    composeTestRule.onNodeWithTag("read_aloud_button").assertDoesNotExist()
    composeTestRule.onNodeWithTag("reading_playback_sheet").assertDoesNotExist()
    composeTestRule.onNodeWithTag("active_reading_block")
      .assertIsDisplayed()
      .assertTextContains(page2Title.text, substring = true)

    viewModel.stopReadingPlayback()
  }

  @Test
  fun `mini bar pause transitions to Paused and resume returns to Playing`() {
    val engine = HoldableFollowAlongTtsEngine()
    val viewModel = setupTallMultiPageBook(engine)

    val loaded = viewModel.uiState.value as BookUiState.Loaded
    val page1Body = loaded.content.pages[0].blocks.first { it.type == DocumentBlockType.BODY_PARAGRAPH }

    composeTestRule.onNodeWithTag("start_from_block_${page1Body.id}")
      .assertIsDisplayed()
      .performClick()
    waitForPlayingMatching(viewModel) { it.pageNumber == 1 }
    composeTestRule.waitForIdle()

    composeTestRule.onNodeWithTag("mini_play_pause_button").performClick()
    waitForCondition { viewModel.playbackState.value is PlaybackState.Paused }
    composeTestRule.waitForIdle()

    assertTrue(viewModel.playbackState.value is PlaybackState.Paused)
    composeTestRule.onNodeWithTag("mini_progress_text").assertTextContains("مکث", substring = true)
    composeTestRule.onNodeWithTag("active_reading_block").assertIsDisplayed()

    composeTestRule.onNodeWithTag("mini_play_pause_button").performClick()
    waitForPlayingMatching(viewModel) { it.pageNumber == 1 }
    composeTestRule.waitForIdle()

    assertTrue(viewModel.playbackState.value is PlaybackState.Playing)
    composeTestRule.onNodeWithTag("mini_progress_text").assertTextContains("در حال پخش", substring = true)

    viewModel.stopReadingPlayback()
  }

  @Test
  fun `mini bar stop sets Idle, restores TtsActionFooter, clears activePlaybackPlan, and clears highlight`() {
    val engine = HoldableFollowAlongTtsEngine()
    val viewModel = setupTallMultiPageBook(engine)

    val loaded = viewModel.uiState.value as BookUiState.Loaded
    val page1Body = loaded.content.pages[0].blocks.first { it.type == DocumentBlockType.BODY_PARAGRAPH }

    composeTestRule.onNodeWithTag("start_from_block_${page1Body.id}")
      .assertIsDisplayed()
      .performClick()
    waitForPlayingMatching(viewModel) { it.pageNumber == 1 }
    composeTestRule.waitForIdle()

    composeTestRule.onNodeWithTag("playback_mini_bar").assertIsDisplayed()
    composeTestRule.onNodeWithTag("read_aloud_button").assertDoesNotExist()
    composeTestRule.onNodeWithTag("active_reading_block").assertIsDisplayed()

    composeTestRule.onNodeWithTag("mini_stop_button").assertIsDisplayed().performClick()
    waitForCondition { viewModel.playbackState.value == PlaybackState.Idle }
    composeTestRule.waitForIdle()

    assertEquals(PlaybackState.Idle, viewModel.playbackState.value)
    assertNull(viewModel.activePlaybackPlan.value)
    composeTestRule.onNodeWithTag("playback_mini_bar").assertDoesNotExist()
    composeTestRule.onNodeWithTag("read_aloud_button").assertIsDisplayed()
    composeTestRule.onNodeWithTag("active_reading_block").assertDoesNotExist()
  }

  @Test
  fun `sample sentence test creates no active_reading_block highlight and triggers no auto-scroll`() {
    val engine = HoldableFollowAlongTtsEngine()
    val viewModel = setupTallMultiPageBook(engine)

    composeTestRule.onNodeWithTag("page_card_2").assertDoesNotExist()

    composeTestRule.onNodeWithTag("read_aloud_button").assertIsDisplayed().performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("reading_playback_sheet").assertIsDisplayed()

    composeTestRule.onNodeWithTag("test_sample_sentence_button").performClick()
    waitForPlayingMatching(viewModel) { it.currentItem.sourceBlockId == "sample_test" }
    composeTestRule.waitForIdle()

    assertNull(viewModel.activePlaybackPlan.value)

    // Dismiss sheet while sample sentence is active -> mini bar is visible, no highlight & no scroll to page 2
    composeTestRule.onNodeWithTag("playback_sheet_close_button").performClick()
    composeTestRule.waitForIdle()

    composeTestRule.onNodeWithTag("playback_mini_bar").assertIsDisplayed()
    composeTestRule.onNodeWithTag("active_reading_block").assertDoesNotExist()
    composeTestRule.onNodeWithTag("page_card_2").assertDoesNotExist()

    engine.releaseHold()
    waitForCondition { viewModel.playbackState.value is PlaybackState.Completed }
    viewModel.stopReadingPlayback()
  }

  @Test
  fun `starting playback from sheet dismisses sheet and selected range follow-along highlights active item badge`() {
    val engine = HoldableFollowAlongTtsEngine()
    val viewModel = setupTallMultiPageBook(engine)

    // Switch to SELECTED_RANGE via display settings sheet
    composeTestRule.onNodeWithTag("book_display_settings_button").performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("selected_range_tab").performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("display_settings_done_button").performClick()
    composeTestRule.waitForIdle()

    val loaded = viewModel.uiState.value as BookUiState.Loaded
    val plan = loaded.rangeSummary.readingPlan
    assertTrue("Expected at least 3 reading items", plan.items.size >= 3)

    // Open sheet via footer and click "شروع خواندن بازه" -> sheet closes automatically
    composeTestRule.onNodeWithTag("read_aloud_button").performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("reading_playback_sheet").assertIsDisplayed()
    composeTestRule.onNodeWithTag("playback_start_button").performClick()

    waitForPlayingMatching(viewModel) { it.itemIndex == 1 }
    composeTestRule.waitForIdle()

    composeTestRule.onNodeWithTag("reading_playback_sheet").assertDoesNotExist()
    composeTestRule.onNodeWithTag("playback_mini_bar").assertIsDisplayed()
    composeTestRule.onNodeWithTag("active_reading_item_badge")
      .assertIsDisplayed()
      .assertTextContains("در حال خواندن")

    // Advance to item 2 -> badge moves inside item 2 and reading_item_2 stays visible
    engine.releaseHold()
    waitForPlayingMatching(viewModel) { it.itemIndex == 2 }
    composeTestRule.waitForIdle()

    composeTestRule.onNodeWithTag("reading_item_2").assertIsDisplayed()
    composeTestRule.onNodeWithTag("active_reading_item_badge")
      .assertIsDisplayed()
      .assertTextContains("در حال خواندن")
    composeTestRule.onNodeWithTag("mini_progress_text")
      .assertTextContains(
        "قلم ${PersianDigits.formatInt(2)} از ${PersianDigits.formatInt(plan.items.size)}",
        substring = true,
      )

    composeTestRule.onNodeWithTag("mini_stop_button").performClick()
    waitForCondition { viewModel.playbackState.value == PlaybackState.Idle }
  }

  private fun waitForPlayingMatching(
    viewModel: BookViewModel,
    predicate: (PlaybackState.Playing) -> Boolean,
  ) {
    waitForCondition {
      val state = viewModel.playbackState.value
      if (state is PlaybackState.Error) {
        throw AssertionError("Playback entered Error state: ${state.message}")
      }
      state is PlaybackState.Playing && predicate(state)
    }
  }

  private fun waitForCondition(condition: () -> Boolean) {
    val deadline = System.currentTimeMillis() + 6_000L
    while (System.currentTimeMillis() < deadline) {
      ShadowLooper.idleMainLooper()
      if (condition()) return
      Thread.sleep(25)
    }
    throw AssertionError("Condition timed out")
  }

  private fun setupTallMultiPageBook(engine: TtsEngine): BookViewModel {
    // 18 two-line paragraphs on Page 1 with 13.5f intra-gap and 26f inter-gap
    // so DocumentStructureAnalyzer produces 18 distinct BODY_PARAGRAPHs, making
    // page_card_1 height ~1100dp (> 891dp viewport height), ensuring page_card_2 starts off-screen.
    val page1Lines = buildList {
      var y = 785f
      add(LineSpec("عنوان تکراری کتاب", y = 810f, fontSize = 9f, rightX = 420f))
      repeat(18) { paraIdx ->
        val pNum = PersianDigits.formatInt(paraIdx + 1)
        val text1 = if (paraIdx == 0) {
          "بخش نخست متن طولانی صفحه اول کتابخوان فارسی برای آزمایش هم‌نمایشی صوتی"
        } else {
          "سطر اول از بند شمارهٔ $pNum کتاب فارسی برای پر کردن ارتفاع صفحه"
        }
        val text2 = "و جملهٔ پایانی همین بند $pNum در سطر دوم بسته می‌شود."
        add(LineSpec(text1, y = y, fontSize = 11f, rightX = 540f))
        y -= 13.5f
        add(LineSpec(text2, y = y, fontSize = 11f, rightX = 540f))
        y -= 26f // inter-paragraph gap > 13.5 * 1.42 breaks paragraph cleanly
      }
    }

    val pdfFile = buildMultiLineStructuredPdf(
      target = tempFolder.newFile("follow_along_${System.nanoTime()}.pdf"),
      title = "کتاب آزمایشی هم‌نمایشی",
      pages = listOf(
        page1Lines,
        listOf(
          LineSpec("عنوان تکراری کتاب", y = 805f, fontSize = 9f, rightX = 420f),
          LineSpec("فصل دوم: صفحه مقصد اسکرول خودکار", y = 710f, fontSize = 17f, isBold = true, rightX = 460f),
          LineSpec("نخستین بند بدنه در صفحه دوم کتاب برای آزمایش هایلایت فعال است.", y = 650f, fontSize = 12f, rightX = 535f),
          LineSpec("جمله دوم همین بند بدنه در صفحه دوم کتاب ادامه پیدا می‌کند.", y = 632f, fontSize = 12f, rightX = 535f),
        ),
        listOf(
          LineSpec("عنوان تکراری کتاب", y = 805f, fontSize = 9f, rightX = 420f),
          LineSpec("این متن صفحه سوم و پایانی کتاب آزمایشی است.", y = 650f, fontSize = 12f, rightX = 535f),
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
    objBodies += "<< /Type /Font /Subtype /Type0 /BaseFont /FollowFont /Encoding /Identity-H /DescendantFonts [<< /Type /Font /Subtype /CIDFontType2 /BaseFont /FollowFont /CIDSystemInfo << /Registry (Adobe) /Ordering (Identity) /Supplement 0 >> /DW 500 >>] /ToUnicode 6 0 R >>"
    objBodies += "<< /Type /Font /Subtype /Type0 /BaseFont /FollowFont-Bold /Encoding /Identity-H /DescendantFonts [<< /Type /Font /Subtype /CIDFontType2 /BaseFont /FollowFont-Bold /CIDSystemInfo << /Registry (Adobe) /Ordering (Identity) /Supplement 0 >> /DW 500 /FontDescriptor << /Type /FontDescriptor /FontName /FollowFont-Bold /FontWeight 700 /Flags 262144 >> >>] /ToUnicode 6 0 R >>"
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
