package com.ketabkhan.app.ui.diagnostics

import android.content.ClipboardManager
import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ApplicationProvider
import com.ketabkhan.app.data.model.ModelImporter
import com.ketabkhan.app.data.model.ModelManifest
import com.ketabkhan.app.data.model.ModelPackageValidator
import com.ketabkhan.app.data.model.TtsModelRepository
import com.ketabkhan.app.data.pdf.BookRepository
import com.ketabkhan.app.data.pdf.CURRENT_EXTRACTION_SCHEMA_VERSION
import com.ketabkhan.app.domain.diagnostics.DiagnosticsCollector
import com.ketabkhan.app.domain.diagnostics.DiagnosticsSnapshot
import com.ketabkhan.app.domain.diagnostics.FontWeightDiagnostics
import com.ketabkhan.app.domain.diagnostics.InstallStatusKind
import com.ketabkhan.app.domain.diagnostics.NativeEngineDiagnostics
import com.ketabkhan.app.domain.text.PersianDigits
import com.ketabkhan.app.ui.screens.LibraryScreen
import com.ketabkhan.app.ui.screens.LibraryViewModel
import com.ketabkhan.app.ui.theme.KetabkhanTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h891dp")
class DiagnosticsRobolectricTest {

  @get:Rule
  val composeTestRule = createComposeRule()

  @get:Rule
  val tempFolder = TemporaryFolder()

  private val context: Context
    get() = ApplicationProvider.getApplicationContext()

  @Test
  fun `determineInstallStatus distinguishes fresh install vs update over previous install`() {
    assertEquals(
      InstallStatusKind.UNKNOWN,
      DiagnosticsCollector.determineInstallStatus(0L, 0L),
    )
    assertEquals(
      InstallStatusKind.FRESH_INSTALL,
      DiagnosticsCollector.determineInstallStatus(1_700_000_000_000L, 1_700_000_000_000L),
    )
    assertEquals(
      InstallStatusKind.UPDATED_OVER_PREVIOUS,
      DiagnosticsCollector.determineInstallStatus(1_700_000_000_000L, 1_700_086_400_000L),
    )
  }

  @Test
  fun `formatClipboardReport contains required fields and strips sensitive tokens and private paths`() {
    val snapshot = DiagnosticsSnapshot(
      appName = "کتابخوان",
      versionName = "0.1.10",
      versionCode = 100010L,
      packageId = "com.ketabkhan.app",
      deviceManufacturer = "Samsung",
      deviceModel = "SM-G973F",
      androidVersionRelease = "12",
      apiLevel = 31,
      supportedAbis = listOf("arm64-v8a", "armeabi-v7a"),
      primaryAbi = "arm64-v8a",
      firstInstallTimeMillis = 1_700_000_000_000L,
      lastUpdateTimeMillis = 1_700_086_400_000L,
      installStatus = InstallStatusKind.UPDATED_OVER_PREVIOUS,
      fontWeights = listOf(
        FontWeightDiagnostics("وزیرمتن معمولی (Regular)", true, "بارگذاری‌شده"),
        FontWeightDiagnostics("وزیرمتن متوسط (Medium)", true, "بارگذاری‌شده"),
        FontWeightDiagnostics("وزیرمتن ضخیم (Bold)", true, "بارگذاری‌شده"),
      ),
      importedModelsCount = 1,
      activeModelName = "cilla-mini hf_secretToken123 /data/user/0/com.ketabkhan.app/files/tts_models/abc",
      extractionCacheSchemaVersion = CURRENT_EXTRACTION_SCHEMA_VERSION,
      nativeEngine = NativeEngineDiagnostics(
        isLibraryAvailable = true,
        libraryStatusText = "حاضر (libptts_ffi.so)",
        pinnedTag = "v0.8.1",
        pinnedCommitSha = "c59d579471b6fb5d90bff307ed109b55b6e2c294",
        isModelReady = true,
        activeModelName = "cilla-mini",
        resolvedCheckpointRelativePath = "phonon/model",
        identifiedVoicesCount = 3,
        declaredLanguages = listOf("en", "none"),
        acceptedLanguageCode = "none",
        languageResolutionReason = "fallback",
        configuredThreads = 2,
      ),
    )

    val report = DiagnosticsCollector.formatClipboardReport(snapshot)

    assertTrue(report.contains("۰.۱.۱۰"))
    assertTrue(report.contains("۱۰۰۰۱۰"))
    assertTrue(report.contains("com.ketabkhan.app"))
    assertTrue(report.contains("arm64-v8a (اصلی)"))
    assertTrue(report.contains("به‌روزرسانی روی نصب قبلی"))
    assertTrue(report.contains("وزیرمتن معمولی"))
    assertTrue(report.contains(PersianDigits.formatInt(CURRENT_EXTRACTION_SCHEMA_VERSION)))
    assertTrue(report.contains("phonon/model"))
    assertTrue(report.contains("۳"))
    assertTrue(report.contains("en، none"))

    assertFalse("HF token must never appear in report", report.contains("hf_secretToken123"))
    assertFalse("Private filesystem path must never appear in report", report.contains("/data/user/0/"))
    assertFalse("Private model folder path must never appear in report", report.contains("tts_models/abc"))
  }

  @Test
  fun `LibraryScreen opens DiagnosticsScreen, displays live snapshot, and copies sanitized report to clipboard`() {
    val modelsRoot = tempFolder.newFolder("diag_models")
    val importer = ModelImporter(context, ModelPackageValidator(minWeightsSizeBytes = 128L))
    val modelRepo = TtsModelRepository(context, importer, modelsRoot)
    val bookRepo = BookRepository(context)

    val libraryViewModel = LibraryViewModel(bookRepo, modelRepo)
    var openedDiagnostics = false

    val sampleModel = ModelManifest(
      id = "m1",
      displayName = "cilla-mini",
      rootDirPath = "/data/user/0/com.ketabkhan.app/files/tts_models/m1",
      weightsRelativePath = "phonon/model/tts.safetensors",
      tokenizerRelativePath = "phonon/model/tokenizer.json",
      configRelativePath = "phonon/model/config.json",
      phononRelativePath = "phonon",
      checkpointRelativePath = "phonon/model",
      totalSizeBytes = 123_456L,
      voices = emptyList(),
      importedAtMillis = 1_700_000_000_000L,
    )

    val diagnosticsViewModel = DiagnosticsViewModel(
      appContext = context,
      modelRepository = modelRepo,
      snapshotBuilder = { _, _ ->
        val collected = DiagnosticsCollector.collect(context, listOf(sampleModel), sampleModel)
        collected.copy(
          firstInstallTimeMillis = 1_700_000_000_000L,
          lastUpdateTimeMillis = 1_700_050_000_000L,
          installStatus = InstallStatusKind.UPDATED_OVER_PREVIOUS,
          nativeEngine = collected.nativeEngine.copy(
            identifiedVoicesCount = 3,
            declaredLanguages = listOf("en", "none"),
          ),
        )
      },
    )

    var showDiagnostics by mutableStateOf(false)
    composeTestRule.setContent {
      KetabkhanTheme {
        if (!showDiagnostics) {
          LibraryScreen(
            viewModel = libraryViewModel,
            onOpenBook = {},
            onOpenModels = {},
            onOpenDiagnostics = {
              openedDiagnostics = true
              showDiagnostics = true
            },
          )
        } else {
          DiagnosticsScreen(
            viewModel = diagnosticsViewModel,
            onNavigateBack = {},
          )
        }
      }
    }
    composeTestRule.waitForIdle()

    composeTestRule.onNodeWithTag("open_diagnostics_button").assertIsDisplayed().performClick()
    composeTestRule.waitForIdle()
    assertTrue(openedDiagnostics)

    composeTestRule.onNodeWithTag("diagnostics_install_status_badge").assertIsDisplayed()
    composeTestRule.onNodeWithText("به‌روزرسانی روی نصب قبلی").assertIsDisplayed()
    composeTestRule.onNodeWithTag("diagnostics_list")
      .performScrollToNode(hasTestTag("diagnostics_models_card"))
    composeTestRule.onNodeWithText("cilla-mini").assertIsDisplayed()
    composeTestRule.onNodeWithTag("diagnostics_list")
      .performScrollToNode(hasTestTag("diagnostics_native_engine_card"))
    composeTestRule.onNodeWithTag("diagnostics_native_engine_card").assertIsDisplayed()
    composeTestRule.onNodeWithTag("diagnostics_list")
      .performScrollToNode(hasTestTag("diagnostics_checkpoint_relative_path"))
    composeTestRule.onNodeWithText("phonon/model").assertIsDisplayed()
    composeTestRule.onNodeWithTag("diagnostics_list")
      .performScrollToNode(hasTestTag("diagnostics_identified_voices_count"))
    composeTestRule.onNodeWithText("۳").assertIsDisplayed()
    composeTestRule.onNodeWithTag("diagnostics_list")
      .performScrollToNode(hasTestTag("diagnostics_declared_languages"))
    composeTestRule.onNodeWithText("en، none").assertIsDisplayed()

    composeTestRule.onNodeWithTag("copy_diagnostics_button").performClick()
    composeTestRule.waitForIdle()

    composeTestRule.onNodeWithTag("diagnostics_list")
      .performScrollToNode(hasTestTag("diagnostics_copied_banner"))
    composeTestRule.onNodeWithTag("diagnostics_copied_banner").assertIsDisplayed()
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    val clipText = clipboard.primaryClip?.getItemAt(0)?.text?.toString().orEmpty()
    assertTrue(clipText.contains("com.ketabkhan.app"))
    assertTrue(clipText.contains("cilla-mini"))
    assertTrue(clipText.contains("موتور صوتی نیتیو (Phonon)"))
    assertTrue(clipText.contains("phonon/model"))
    assertTrue(clipText.contains("en، none"))
    assertFalse(clipText.contains("/data/user/0/"))
  }
}
