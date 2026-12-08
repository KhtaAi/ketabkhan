package com.ketabkhan.app.ui.screens

import android.content.Context
import android.net.Uri
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.ketabkhan.app.data.pdf.BookRepository
import com.ketabkhan.app.data.pdf.ImportOutcome
import com.ketabkhan.app.domain.tts.TtsAvailability
import com.ketabkhan.app.domain.tts.TtsEngine
import com.ketabkhan.app.domain.tts.TtsSynthesisEvent
import com.ketabkhan.app.domain.tts.TtsVoice
import com.ketabkhan.app.ui.theme.KetabkhanTheme
import java.io.File
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h891dp")
class ReadingPlaybackSheetRobolectricTest {

  @get:Rule
  val composeTestRule = createComposeRule()

  @get:Rule
  val tempFolder = TemporaryFolder()

  private val context: Context
    get() = ApplicationProvider.getApplicationContext()

  private class StubVoiceTtsEngine : TtsEngine {
    override val engineState: StateFlow<TtsAvailability> = MutableStateFlow(TtsAvailability.Ready)
    private val voices = listOf(
      TtsVoice(id = "parisa", displayName = "پریسا"),
      TtsVoice(id = "voice1", displayName = "صدای ۱"),
      TtsVoice(id = "voice2", displayName = "صدای ۲"),
    )
    private val _selected = MutableStateFlow<TtsVoice?>(voices.first())
    override val selectedVoice: StateFlow<TtsVoice?> = _selected

    override suspend fun checkAvailability(): TtsAvailability = TtsAvailability.Ready
    override suspend fun isModelPresent(): Boolean = true
    override suspend fun listAvailableVoices(): List<TtsVoice> = voices
    override suspend fun selectVoice(voiceId: String): Boolean {
      val found = voices.firstOrNull { it.id == voiceId } ?: return false
      _selected.value = found
      return true
    }

    override fun synthesizeSentence(sentence: String): Flow<TtsSynthesisEvent> = flow {
      emit(TtsSynthesisEvent.Failed("failed"))
    }

    override fun cancel() {}
    override fun release() {}
  }

  @OptIn(ExperimentalMaterial3Api::class)
  @Test
  fun `playback sheet shows unmeasured state before synthesis and renders exact package voice IDs`() {
    val pdfFile = buildPdf(tempFolder.newFile("sample.pdf"))
    val repo = BookRepository(context)
    val bookId = runBlocking {
      val outcome = repo.importAndExtractBook(Uri.fromFile(pdfFile)) {}
      (outcome as ImportOutcome.Success).book.id
    }

    val viewModel = BookViewModel(
      bookId = bookId,
      repository = repo,
      ttsEngine = StubVoiceTtsEngine(),
    )

    composeTestRule.setContent {
      KetabkhanTheme {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ReadingPlaybackSheet(
          viewModel = viewModel,
          onDismiss = {},
          sheetState = sheetState,
        )
      }
    }

    composeTestRule.waitUntil(timeoutMillis = 10_000) {
      org.robolectric.shadows.ShadowLooper.idleMainLooper()
      viewModel.uiState.value is BookUiState.Loaded && viewModel.availableVoices.value.size == 3
    }
    composeTestRule.waitForIdle()

    composeTestRule.onNodeWithTag("voice_option_parisa").assertIsDisplayed()
    composeTestRule.onNodeWithTag("voice_option_voice1").assertIsDisplayed()
    composeTestRule.onNodeWithTag("voice_option_voice2").assertIsDisplayed()
    composeTestRule.onNodeWithTag("voice_option_voice_1").assertDoesNotExist()

    composeTestRule.onNodeWithTag("test_sentence_metrics_banner").performScrollTo().assertIsDisplayed()
    composeTestRule.onNodeWithTag("test_sentence_metrics_empty")
      .assertIsDisplayed()
      .assertTextContains("هنوز اندازه‌گیری نشده است")
    composeTestRule.onNodeWithText("برابر سرعت واقعی", substring = true).assertDoesNotExist()
  }

  private fun buildPdf(target: File): File {
    val text = "Hello ketabkhan"
    val contentStream = "BT /F1 12 Tf 50 700 Td ($text) Tj ET\n"
    val objBodies = listOf(
      "<< /Type /Catalog /Pages 2 0 R >>",
      "<< /Type /Pages /Kids [5 0 R] /Count 1 >>",
      "<< /Title (Test Book) >>",
      "<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>",
      "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 595 842] /Resources << /Font << /F1 4 0 R >> >> /Contents 6 0 R >>",
      "<< /Length ${contentStream.toByteArray(Charsets.US_ASCII).size} >>\nstream\n${contentStream}endstream",
    )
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
}
