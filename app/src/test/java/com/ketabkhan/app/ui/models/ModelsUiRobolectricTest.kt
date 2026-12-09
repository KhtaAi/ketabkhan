package com.ketabkhan.app.ui.models

import android.content.Context
import android.net.Uri
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ApplicationProvider
import com.ketabkhan.app.data.model.ModelImporter
import com.ketabkhan.app.data.model.ModelManifest
import com.ketabkhan.app.data.model.ModelManifestJson
import com.ketabkhan.app.data.model.ModelPackageValidator
import com.ketabkhan.app.data.model.ModelRepositoryImportOutcome
import com.ketabkhan.app.data.model.ModelValidationStatus
import com.ketabkhan.app.data.model.ModelVoiceAsset
import com.ketabkhan.app.data.model.ModelsIndexSnapshot
import com.ketabkhan.app.data.model.TtsModelRepository
import com.ketabkhan.app.data.pdf.BookRepository
import com.ketabkhan.app.data.pdf.ImportOutcome
import com.ketabkhan.app.data.reading.ReadingSettingsRepository
import com.ketabkhan.app.domain.tts.UnavailableTtsEngine
import com.ketabkhan.app.ui.screens.BookScreen
import com.ketabkhan.app.ui.screens.BookUiState
import com.ketabkhan.app.ui.screens.BookViewModel
import com.ketabkhan.app.ui.screens.LibraryScreen
import com.ketabkhan.app.ui.screens.LibraryViewModel
import com.ketabkhan.app.ui.theme.KetabkhanTheme
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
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
class ModelsUiRobolectricTest {

  @get:Rule
  val composeTestRule = createComposeRule()

  @get:Rule
  val tempFolder = TemporaryFolder()

  private val context: Context
    get() = ApplicationProvider.getApplicationContext()

  @Test
  fun `LibraryScreen shows models button and offline guide card when no model imported, hides guide when imported`() {
    val modelsRoot = tempFolder.newFolder("ui_lib_models")
    val importer = ModelImporter(
      context = context,
      validator = ModelPackageValidator(minWeightsSizeBytes = 128L),
      availableSpaceProvider = { 1_000_000_000L },
    )
    val modelRepo = TtsModelRepository(context, importer, modelsRoot)
    val bookRepo = BookRepository(context)
    val viewModel = LibraryViewModel(bookRepo, modelRepo)

    var openedModels = false
    composeTestRule.setContent {
      KetabkhanTheme {
        LibraryScreen(
          viewModel = viewModel,
          onOpenBook = {},
          onOpenModels = { openedModels = true },
        )
      }
    }
    composeTestRule.waitForIdle()

    composeTestRule.onNodeWithTag("open_models_button").assertIsDisplayed()
    composeTestRule.onNodeWithTag("no_model_guide_card").assertIsDisplayed()
    composeTestRule.onNodeWithText("هیچ مدلی دانلود نمی‌کند", substring = true).assertIsDisplayed()

    composeTestRule.onNodeWithTag("open_models_button").performClick()
    assertTrue(openedModels)

    // Import a model and ensure guide card disappears
    runBlocking {
      modelRepo.acceptLicense()
      val zipBytes = buildMinimalModelZip("cilla_ui_alpha", listOf("speaker_1.wav"))
      modelRepo.importFromZipStream(
        zipStreamProvider = { ByteArrayInputStream(zipBytes) },
        zipDisplayName = "cilla_ui_alpha.zip",
        zipFileSizeBytes = zipBytes.size.toLong(),
      )
    }
    ShadowLooper.idleMainLooper()
    composeTestRule.waitForIdle()

    composeTestRule.onNodeWithTag("open_models_button").assertIsDisplayed()
    composeTestRule.onNodeWithTag("no_model_guide_card").assertDoesNotExist()
  }

  @Test
  fun `ModelsScreen gates first import with license sheet, shows model card with Persian metadata, and deletes via sheet`() {
    val modelsRoot = tempFolder.newFolder("ui_models_screen")
    val importer = ModelImporter(
      context = context,
      validator = ModelPackageValidator(minWeightsSizeBytes = 128L),
      availableSpaceProvider = { 1_000_000_000L },
    )
    val modelRepo = TtsModelRepository(context, importer, modelsRoot)
    val viewModel = ModelsViewModel(modelRepo)

    composeTestRule.setContent {
      KetabkhanTheme {
        ModelsScreen(viewModel = viewModel, onNavigateBack = {})
      }
    }
    composeTestRule.waitForIdle()

    // Empty state -> click import -> License Sheet appears first
    composeTestRule.onNodeWithTag("empty_models_state").assertIsDisplayed()
    composeTestRule.onNodeWithTag("import_model_empty_button").performClick()
    composeTestRule.waitForIdle()

    composeTestRule.onNodeWithTag("model_license_sheet").assertIsDisplayed()
    composeTestRule.onNodeWithText("شرایط مجوز مدل صوتی فارسی").assertIsDisplayed()
    composeTestRule.onNodeWithText("خانوادهٔ cilla / Pocket-TTS • مجوز CC BY-NC 4.0").assertIsDisplayed()

    // Accept license -> Import method sheet appears with Folder and ZIP options
    composeTestRule.onNodeWithTag("license_accept_button").performClick()
    ShadowLooper.idleMainLooper()
    composeTestRule.waitUntil(timeoutMillis = 5_000) {
      ShadowLooper.idleMainLooper()
      composeTestRule.onAllNodesWithTag("model_import_sheet").fetchSemanticsNodes().isNotEmpty()
    }
    composeTestRule.waitForIdle()

    composeTestRule.onNodeWithTag("model_import_sheet").assertIsDisplayed()
    composeTestRule.onNodeWithTag("import_from_folder_option").assertIsDisplayed()
    composeTestRule.onNodeWithTag("import_from_zip_option").assertIsDisplayed()
    composeTestRule.onNodeWithTag("cancel_import_sheet_button").performClick()
    composeTestRule.waitForIdle()

    // Import two models via repository to inspect list, active switch, and delete confirmation sheet
    val firstId = runBlocking {
      val zipA = buildMinimalModelZip("cilla_a", listOf("mina.wav", "parsa.wav"))
      (modelRepo.importFromZipStream({ ByteArrayInputStream(zipA) }, "cilla_a.zip", zipA.size.toLong()) as com.ketabkhan.app.data.model.ModelRepositoryImportOutcome.Success).manifest.id
    }
    val secondId = runBlocking {
      val zipB = buildMinimalModelZip("cilla_b", listOf("reza.wav"))
      (modelRepo.importFromZipStream({ ByteArrayInputStream(zipB) }, "cilla_b.zip", zipB.size.toLong()) as com.ketabkhan.app.data.model.ModelRepositoryImportOutcome.Success).manifest.id
    }
    ShadowLooper.idleMainLooper()
    composeTestRule.waitForIdle()

    composeTestRule.onNodeWithTag("model_card_$firstId").assertIsDisplayed()
    composeTestRule.onNodeWithTag("active_model_badge_$firstId").assertIsDisplayed()
    composeTestRule.onNodeWithTag("model_voices_$firstId").assertTextContains("mina", substring = true)
    composeTestRule.onNodeWithText("۲ صدا", substring = true).assertIsDisplayed()

    // Select second model as active
    composeTestRule.onNodeWithTag("models_list").performScrollToNode(androidx.compose.ui.test.hasTestTag("select_model_$secondId"))
    composeTestRule.onNodeWithTag("select_model_$secondId").performClick()
    ShadowLooper.idleMainLooper()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("models_list").performScrollToNode(androidx.compose.ui.test.hasTestTag("active_model_badge_$secondId"))
    composeTestRule.onNodeWithTag("active_model_badge_$secondId").assertIsDisplayed()

    // Delete first model through confirmation bottom sheet
    composeTestRule.onNodeWithTag("models_list").performScrollToNode(androidx.compose.ui.test.hasTestTag("delete_model_$firstId"))
    composeTestRule.onNodeWithTag("delete_model_$firstId").performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("confirm_delete_model_button").assertIsDisplayed().performClick()
    ShadowLooper.idleMainLooper()
    composeTestRule.waitForIdle()

    composeTestRule.onNodeWithTag("model_card_$firstId").assertDoesNotExist()
    assertTrue(modelRepo.models.value.none { it.id == firstId })
  }

  @Test
  fun `BookScreen footer keeps audio buttons disabled and updates unavailability reason when model is imported`() {
    val modelsRoot = tempFolder.newFolder("ui_book_tts_models")
    val importer = ModelImporter(
      context = context,
      validator = ModelPackageValidator(minWeightsSizeBytes = 128L),
      availableSpaceProvider = { 1_000_000_000L },
    )
    val modelRepo = TtsModelRepository(context, importer, modelsRoot)
    val ttsEngine = UnavailableTtsEngine(modelRepository = modelRepo)
    val bookRepo = BookRepository(context)
    val settingsRepo = ReadingSettingsRepository(context)

    val pdfFile = buildSinglePagePdf(tempFolder.newFile("tts_status_test.pdf"))
    val bookId = runBlocking {
      (bookRepo.importAndExtractBook(Uri.fromFile(pdfFile)) {} as ImportOutcome.Success).book.id
    }

    val viewModel = BookViewModel(
      bookId = bookId,
      repository = bookRepo,
      readingSettingsRepository = settingsRepo,
      ttsEngine = ttsEngine,
    )

    composeTestRule.setContent {
      KetabkhanTheme {
        BookScreen(
          viewModel = viewModel,
          onNavigateBack = {},
          onOpenModels = {},
        )
      }
    }

    composeTestRule.waitUntil(timeoutMillis = 15_000) {
      ShadowLooper.idleMainLooper()
      viewModel.uiState.value is BookUiState.Loaded
    }
    ShadowLooper.idleMainLooper()
    composeTestRule.waitForIdle()

    // Empty model repo -> buttons disabled, reason guides to Models screen, action button visible
    composeTestRule.onNodeWithTag("read_aloud_button").assertIsNotEnabled()
    composeTestRule.onNodeWithTag("export_mp3_button").assertIsNotEnabled()
    composeTestRule.onNodeWithTag("tts_unavailable_reason").assertTextContains("مدل‌های صوتی", substring = true)
    composeTestRule.onNodeWithTag("tts_footer_open_models_button").assertIsDisplayed()

    // Now import a model and refresh TTS availability -> buttons still disabled, reason reports model ready
    runBlocking {
      modelRepo.acceptLicense()
      val zip = buildMinimalModelZip("cilla_ready_book", listOf("voice.wav"))
      modelRepo.importFromZipStream({ ByteArrayInputStream(zip) }, "cilla_ready_book.zip", zip.size.toLong())
    }
    viewModel.refreshTtsAvailability()
    ShadowLooper.idleMainLooper()
    composeTestRule.waitForIdle()

    composeTestRule.onNodeWithTag("read_aloud_button").assertIsNotEnabled()
    composeTestRule.onNodeWithTag("export_mp3_button").assertIsNotEnabled()
    composeTestRule.onNodeWithTag("tts_unavailable_reason").assertTextContains("آماده", substring = true)
    composeTestRule.onNodeWithTag("tts_unavailable_reason").assertTextContains("مرحلهٔ بعد", substring = true)
    composeTestRule.onNodeWithTag("tts_footer_open_models_button").assertDoesNotExist()
  }

  @Test
  fun `importing valid ZIP without Phonon checkpoint populates validationMessage and shows amber chip on card`() {
    val modelsRoot = tempFolder.newFolder("ui_incompat_zip_models")
    val importer = ModelImporter(
      context = context,
      validator = ModelPackageValidator(minWeightsSizeBytes = 128L),
      availableSpaceProvider = { 1_000_000_000L },
    )
    val modelRepo = TtsModelRepository(context, importer, modelsRoot)
    val outcome = runBlocking {
      modelRepo.acceptLicense()
      val zip = buildMinimalModelZip("cilla_lite_zip", listOf("mina.wav"))
      modelRepo.importFromZipStream({ ByteArrayInputStream(zip) }, "cilla_lite_zip.zip", zip.size.toLong())
    }
    assertTrue(outcome is ModelRepositoryImportOutcome.Success)
    val manifest = (outcome as ModelRepositoryImportOutcome.Success).manifest
    assertEquals(ModelValidationStatus.VALID, manifest.validationStatus)
    assertNull(manifest.checkpointRelativePath)
    assertEquals(ModelImporter.PHONON_CHECKPOINT_INCOMPATIBLE_MESSAGE, manifest.validationMessage)

    val viewModel = ModelsViewModel(modelRepo)
    composeTestRule.setContent {
      KetabkhanTheme {
        ModelsScreen(viewModel = viewModel, onNavigateBack = {})
      }
    }
    ShadowLooper.idleMainLooper()
    composeTestRule.waitForIdle()

    composeTestRule.onNodeWithTag("model_card_${manifest.id}").assertIsDisplayed()
    composeTestRule.onNodeWithTag("model_phonon_incompat_chip_${manifest.id}")
      .assertIsDisplayed()
      .assertTextContains("ناسازگار با موتور Phonon")
    composeTestRule.onNodeWithTag("model_phonon_incompat_message_${manifest.id}")
      .assertIsDisplayed()
      .assertTextContains("چک‌پوینت Phonon", substring = true)
  }

  @Test
  fun `loadModels migrates legacy incompatible manifest with blank validationMessage without redownload`() {
    val modelsRoot = tempFolder.newFolder("ui_legacy_migration")
    val legacyId = "legacy-cilla-lite-1"
    val modelDir = File(modelsRoot, legacyId)
    val packageDir = File(modelDir, "package").apply { mkdirs() }
    val headerJson = """{"layer":{"dtype":"F32","shape":[1],"data_offsets":[0,4]}}""".toByteArray(Charsets.UTF_8)
    val weights = ByteArray(256).apply {
      val lenBytes = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(headerJson.size.toLong()).array()
      System.arraycopy(lenBytes, 0, this, 0, 8)
      System.arraycopy(headerJson, 0, this, 8, headerJson.size)
    }
    File(packageDir, "model.safetensors").writeBytes(weights)
    File(packageDir, "tokenizer.model").writeBytes(byteArrayOf(1, 2, 3))
    File(packageDir, "config.yaml").writeText("sample_rate: 24000\n")
    File(packageDir, "prompts").apply { mkdirs() }
    File(packageDir, "prompts/sara.wav").writeBytes(
      ByteArray(44).apply {
        this[0] = 'R'.code.toByte()
        this[1] = 'I'.code.toByte()
        this[2] = 'F'.code.toByte()
        this[3] = 'F'.code.toByte()
      }
    )

    val legacyManifest = ModelManifest(
      id = legacyId,
      displayName = "cilla-lite",
      rootDirPath = modelDir.absolutePath,
      weightsRelativePath = "model.safetensors",
      tokenizerRelativePath = "tokenizer.model",
      configRelativePath = "config.yaml",
      phononRelativePath = null,
      checkpointRelativePath = null,
      totalSizeBytes = 300L,
      voices = listOf(ModelVoiceAsset("sara", "sara", "prompts/sara.wav", 44L)),
      importedAtMillis = 123_456_789L,
      validationStatus = ModelValidationStatus.VALID,
      validationMessage = null,
    )
    File(modelDir, "manifest.json").writeText(ModelManifestJson.toJson(legacyManifest).toString(2))
    File(modelsRoot, "models_index.json").writeText(
      ModelManifestJson.indexToJson(
        ModelsIndexSnapshot(
          activeModelId = legacyId,
          licenseAccepted = true,
          licenseAcceptedAtMillis = 123_456_700L,
          models = listOf(legacyManifest),
        )
      ).toString(2)
    )

    val importer = ModelImporter(
      context = context,
      validator = ModelPackageValidator(minWeightsSizeBytes = 128L),
      availableSpaceProvider = { 1_000_000_000L },
    )
    val repo = TtsModelRepository(context, importer, modelsRoot)
    runBlocking { repo.loadModels() }

    val migrated = repo.models.value.firstOrNull { it.id == legacyId }
    assertTrue(migrated != null)
    assertNull(migrated!!.checkpointRelativePath)
    assertEquals(ModelImporter.PHONON_CHECKPOINT_INCOMPATIBLE_MESSAGE, migrated.validationMessage)

    val persistedManifest = ModelManifestJson.fromJson(JSONObject(File(modelDir, "manifest.json").readText()))
    assertEquals(ModelImporter.PHONON_CHECKPOINT_INCOMPATIBLE_MESSAGE, persistedManifest.validationMessage)

    val viewModel = ModelsViewModel(repo)
    composeTestRule.setContent {
      KetabkhanTheme {
        ModelsScreen(viewModel = viewModel, onNavigateBack = {})
      }
    }
    ShadowLooper.idleMainLooper()
    composeTestRule.waitForIdle()

    composeTestRule.onNodeWithTag("model_phonon_incompat_chip_$legacyId").assertIsDisplayed()
    composeTestRule.onNodeWithTag("model_phonon_incompat_message_$legacyId").assertIsDisplayed()
  }

  private fun buildMinimalModelZip(folderName: String, voiceFiles: List<String>): ByteArray {
    val headerJson = """{"layer":{"dtype":"F32","shape":[1],"data_offsets":[0,4]}}""".toByteArray(Charsets.UTF_8)
    val weights = ByteArray(256).apply {
      val lenBytes = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(headerJson.size.toLong()).array()
      System.arraycopy(lenBytes, 0, this, 0, 8)
      System.arraycopy(headerJson, 0, this, 8, headerJson.size)
    }
    val wav = ByteArray(44).apply {
      this[0] = 'R'.code.toByte()
      this[1] = 'I'.code.toByte()
      this[2] = 'F'.code.toByte()
      this[3] = 'F'.code.toByte()
    }
    val baos = ByteArrayOutputStream()
    ZipOutputStream(baos).use { zos ->
      zos.putNextEntry(ZipEntry("$folderName/weights.safetensors")); zos.write(weights); zos.closeEntry()
      zos.putNextEntry(ZipEntry("$folderName/tokenizer.model")); zos.write(byteArrayOf(1, 2, 3)); zos.closeEntry()
      zos.putNextEntry(ZipEntry("$folderName/config.yaml")); zos.write("sample_rate: 24000\n".toByteArray()); zos.closeEntry()
      for (v in voiceFiles) {
        zos.putNextEntry(ZipEntry("$folderName/voices/$v")); zos.write(wav); zos.closeEntry()
      }
    }
    return baos.toByteArray()
  }

  private fun buildSinglePagePdf(target: File): File {
    val contentStream = "BT /F1 12 Tf 100 700 Tm (Test Persian PDF Page) Tj ET\n"
    val bodies = listOf(
      "<< /Type /Catalog /Pages 2 0 R >>",
      "<< /Type /Pages /Kids [3 0 R] /Count 1 >>",
      "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 595 842] /Resources << /Font << /F1 4 0 R >> >> /Contents 5 0 R >>",
      "<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>",
      "<< /Length ${contentStream.toByteArray(Charsets.US_ASCII).size} >>\nstream\n${contentStream}endstream",
    )
    val sb = StringBuilder("%PDF-1.4\n")
    val offsets = mutableListOf<Int>()
    bodies.forEachIndexed { idx, body ->
      offsets += sb.toString().toByteArray(Charsets.US_ASCII).size
      sb.append("${idx + 1} 0 obj\n$body\nendobj\n")
    }
    val xrefOffset = sb.toString().toByteArray(Charsets.US_ASCII).size
    sb.append("xref\n0 ${bodies.size + 1}\n0000000000 65535 f \n")
    offsets.forEach { sb.append(String.format("%010d 00000 n \n", it)) }
    sb.append("trailer\n<< /Size ${bodies.size + 1} /Root 1 0 R >>\nstartxref\n$xrefOffset\n%%EOF\n")
    target.writeBytes(sb.toString().toByteArray(Charsets.US_ASCII))
    return target
  }
}
