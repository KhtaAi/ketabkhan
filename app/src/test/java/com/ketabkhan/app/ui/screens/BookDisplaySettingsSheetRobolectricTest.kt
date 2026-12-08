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
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ApplicationProvider
import com.ketabkhan.app.data.pdf.BookRepository
import com.ketabkhan.app.data.pdf.ImportOutcome
import com.ketabkhan.app.data.reading.ReadingSettingsRepository
import com.ketabkhan.app.ui.theme.KetabkhanTheme
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h891dp")
class BookDisplaySettingsSheetRobolectricTest {

  @get:Rule
  val composeTestRule = createComposeRule()

  @get:Rule
  val tempFolder = TemporaryFolder()

  private val context: Context
    get() = ApplicationProvider.getApplicationContext()

  @Test
  fun `main screen omits inline control bar and exposes book display settings button by default`() {
    val (viewModel, _) = setupBookScreen(
      pdfName = "sheet_default.pdf",
      pages = listOf("صفحهٔ نخست کتاب آزمایشی."),
    )

    composeTestRule.onNodeWithTag("book_top_controls_bar").assertDoesNotExist()
    composeTestRule.onNodeWithTag("book_display_settings_sheet").assertDoesNotExist()
    composeTestRule.onNodeWithTag("book_display_settings_button").assertIsDisplayed()
    composeTestRule.onNodeWithTag("reading_settings_button").assertIsDisplayed()
    assertEquals(BookViewMode.FULL_PAGES, (viewModel.uiState.value as BookUiState.Loaded).viewMode)
  }

  @Test
  fun `opening display settings sheet displays all three segmented rows, range button, and done button`() {
    setupBookScreen(
      pdfName = "sheet_contents.pdf",
      pages = listOf("محتوای صفحهٔ اول برای بررسی شیت تنظیمات نمایش."),
    )

    composeTestRule.onNodeWithTag("book_display_settings_button").performClick()
    composeTestRule.waitForIdle()

    composeTestRule.onNodeWithTag("book_display_settings_sheet").assertIsDisplayed()
    composeTestRule.onNodeWithTag("view_mode_segmented_row").assertIsDisplayed()
    composeTestRule.onNodeWithTag("display_format_segmented_row").assertIsDisplayed()
    composeTestRule.onNodeWithTag("text_source_segmented_row").assertIsDisplayed()
    composeTestRule.onNodeWithTag("open_range_picker_button").assertIsDisplayed()
    composeTestRule.onNodeWithTag("display_settings_done_button").assertIsDisplayed()
  }

  @Test
  fun `clicking open range picker closes display settings sheet first and opens range picker without nested sheets`() {
    setupBookScreen(
      pdfName = "sheet_handoff.pdf",
      pages = listOf("صفحهٔ اول کتاب.", "صفحهٔ دوم کتاب."),
    )

    composeTestRule.onNodeWithTag("book_display_settings_button").performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("book_display_settings_sheet").assertIsDisplayed()

    composeTestRule.onNodeWithTag("open_range_picker_button").performClick()
    ShadowLooper.idleMainLooper()
    composeTestRule.waitForIdle()

    composeTestRule.onNodeWithTag("book_display_settings_sheet").assertDoesNotExist()
    composeTestRule.onNodeWithTag("range_start_input").assertIsDisplayed()
    composeTestRule.onNodeWithTag("range_end_input").assertIsDisplayed()
    composeTestRule.onNodeWithTag("confirm_range_button").assertIsDisplayed()
  }

  @Test
  fun `confirming range activates SELECTED_RANGE mode and shows reading_plan_header on main screen`() {
    val (viewModel, _) = setupBookScreen(
      pdfName = "sheet_range_confirm.pdf",
      pages = listOf(
        "مقدمه دربارهٔ تاریخ معاصر ایران و نکات خواندنی.",
        "ادامهٔ متن صفحهٔ دوم برای بررسی بازه.",
      ),
    )

    composeTestRule.onNodeWithTag("book_display_settings_button").performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("open_range_picker_button").performClick()
    composeTestRule.waitForIdle()

    composeTestRule.onNodeWithTag("book_display_settings_sheet").assertDoesNotExist()
    composeTestRule.onNodeWithTag("range_start_input").performTextReplacement("1")
    composeTestRule.onNodeWithTag("range_end_input").performTextReplacement("2")
    composeTestRule.waitForIdle()

    composeTestRule.onNodeWithTag("confirm_range_button").performClick()
    ShadowLooper.idleMainLooper()
    composeTestRule.waitForIdle()

    val loaded = viewModel.uiState.value as BookUiState.Loaded
    assertEquals(BookViewMode.SELECTED_RANGE, loaded.viewMode)
    assertEquals(1, loaded.rangeStart)
    assertEquals(2, loaded.rangeEnd)

    composeTestRule.onNodeWithTag("range_start_input").assertDoesNotExist()
    composeTestRule.onNodeWithTag("reading_plan_header").assertIsDisplayed()
  }

  @Test
  fun `changing textSource inside display settings sheet updates main screen text after closing`() {
    val rawPersianLine = "در سال ۱۲۹۹رضاخان م یزد و نو شآفرین در خانه بود."
    val (viewModel, _) = setupBookScreen(
      pdfName = "sheet_text_source.pdf",
      pages = listOf(rawPersianLine),
    )

    composeTestRule.onNodeWithTag("book_display_settings_button").performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("plain_view_tab").performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("display_settings_done_button").performClick()
    composeTestRule.waitForIdle()

    composeTestRule.onNodeWithTag("full_pages_list").performScrollToNode(hasTestTag("page_card_1"))
    composeTestRule.onNodeWithTag("page_text_1")
      .assertTextContains("۱۲۹۹ رضاخان می‌زد و نوش\u200Cآفرین", substring = true)

    composeTestRule.onNodeWithTag("book_display_settings_button").performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("raw_text_tab").performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("display_settings_done_button").performClick()
    composeTestRule.waitForIdle()

    val loaded = viewModel.uiState.value as BookUiState.Loaded
    assertEquals(BookTextSource.RAW, loaded.textSource)
    composeTestRule.onNodeWithTag("page_text_1")
      .assertTextContains("م یزد", substring = true)
  }

  private fun setupBookScreen(
    pdfName: String,
    pages: List<String>,
  ): Pair<BookViewModel, BookRepository> {
    val pdfFile = buildMultiPagePersianPdf(
      target = tempFolder.newFile(pdfName),
      title = "کتاب آزمایشی شیت نمایش",
      pages = pages,
    )
    val bookRepo = BookRepository(context)
    val settingsRepo = ReadingSettingsRepository(context)
    val bookId = runBlocking {
      (bookRepo.importAndExtractBook(Uri.fromFile(pdfFile)) {} as ImportOutcome.Success).book.id
    }
    val viewModel = BookViewModel(
      bookId = bookId,
      repository = bookRepo,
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
    return viewModel to bookRepo
  }

  private fun buildMultiPagePersianPdf(
    target: File,
    title: String,
    pages: List<String>,
  ): File {
    val visualPages = pages.map { toVisual(it) }
    val allChars = (visualPages.joinToString("") + " ").toSet().toList()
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
    val pageObjStart = 6
    val kidsRefs = visualPages.indices.joinToString(" ") { idx -> "${pageObjStart + idx * 2} 0 R" }
    val titleHex = title.toByteArray(Charsets.UTF_16BE).joinToString("") { "%02X".format(it) }

    objBodies += "<< /Type /Catalog /Pages 2 0 R >>"
    objBodies += "<< /Type /Pages /Kids [$kidsRefs] /Count ${visualPages.size} >>"
    objBodies += "<< /Title <FEFF$titleHex> >>"
    objBodies += "<< /Type /Font /Subtype /Type0 /BaseFont /DisplaySheetFont /Encoding /Identity-H /DescendantFonts [<< /Type /Font /Subtype /CIDFontType2 /BaseFont /DisplaySheetFont /CIDSystemInfo << /Registry (Adobe) /Ordering (Identity) /Supplement 0 >> /DW 500 >>] /ToUnicode 5 0 R >>"
    objBodies += "<< /Length ${toUnicodeCMap.toByteArray(Charsets.US_ASCII).size} >>\nstream\n${toUnicodeCMap}endstream"

    visualPages.forEachIndexed { index, visualText ->
      val hexText = visualText.map { ch -> "%04X".format(charToCode[ch] ?: 1) }.joinToString("")
      val contentStream = "BT /F1 12 Tf 50 700 Td <$hexText> Tj ET\n"
      val contentObjId = pageObjStart + index * 2 + 1
      objBodies += "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 595 842] /Resources << /Font << /F1 4 0 R >> >> /Contents $contentObjId 0 R >>"
      objBodies += "<< /Length ${contentStream.toByteArray(Charsets.US_ASCII).size} >>\nstream\n${contentStream}endstream"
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
