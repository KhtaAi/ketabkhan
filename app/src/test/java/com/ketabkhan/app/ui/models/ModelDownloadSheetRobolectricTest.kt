package com.ketabkhan.app.ui.models

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import com.ketabkhan.app.data.model.ModelImportSource
import com.ketabkhan.app.data.model.ModelImporter
import com.ketabkhan.app.data.model.ModelPackageValidator
import com.ketabkhan.app.data.model.TtsModelRepository
import com.ketabkhan.app.data.model.remote.HfTokenStore
import com.ketabkhan.app.data.model.remote.HuggingFaceClient
import com.ketabkhan.app.data.model.remote.ModelDownloadManager
import com.ketabkhan.app.ui.theme.KetabkhanTheme
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicReference
import org.junit.After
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
class ModelDownloadSheetRobolectricTest {

  @get:Rule
  val composeTestRule = createComposeRule()

  @get:Rule
  val tempFolder = TemporaryFolder()

  private val servers = mutableListOf<HttpServer>()

  private val context: Context
    get() = ApplicationProvider.getApplicationContext()

  @After
  fun tearDown() {
    servers.forEach { runCatching { it.stop(0) } }
    servers.clear()
  }

  @Test
  fun `ModelsScreen shows SAF and HF options after license accept, previews download plan, and completes HF download`() {
    val secretToken = "hf_ui_flow_secret_token"
    val observedAuth = AtomicReference<String?>(null)

    val weightsBytes = buildSafetensorsBytes(320, """{"proj":{"dtype":"F16","shape":[1],"data_offsets":[0,2]}}""")
    val tokenizerBytes = """{"version":"1.0"}""".toByteArray(Charsets.UTF_8)
    val configBytes = """{"model_type":"phonon"}""".toByteArray(Charsets.UTF_8)
    val wavBytes = buildRiffWavBytes()
    val files = mapOf(
      "phonon/model.safetensors" to weightsBytes,
      "phonon/tokenizer.json" to tokenizerBytes,
      "phonon/config.json" to configBytes,
      "phonon/voices/sara.wav" to wavBytes,
      "samples/extra.wav" to wavBytes,
      "infer.py" to "print(1)\n".toByteArray(),
    )
    val treeJson = buildTreeJsonFromFiles(files)

    val server = startLocalServer { exchange ->
      observedAuth.set(exchange.requestHeaders.getFirst("Authorization"))
      val path = exchange.requestURI.path
      when {
        path == "/api/models/mehdi-hf/cilla-mini/tree/main" -> {
          val payload = treeJson.toByteArray(Charsets.UTF_8)
          exchange.sendResponseHeaders(200, payload.size.toLong())
          exchange.responseBody.use { it.write(payload) }
        }
        path.startsWith("/mehdi-hf/cilla-mini/resolve/main/") -> {
          val rel = path.removePrefix("/mehdi-hf/cilla-mini/resolve/main/")
          val data = files[rel]
          if (data == null) {
            exchange.sendResponseHeaders(404, 0)
            exchange.close()
          } else {
            exchange.sendResponseHeaders(200, data.size.toLong())
            exchange.responseBody.use { it.write(data) }
          }
        }
        else -> {
          exchange.sendResponseHeaders(404, 0)
          exchange.close()
        }
      }
    }

    val modelsRoot = tempFolder.newFolder("ui_hf_models")
    val client = HuggingFaceClient("http://127.0.0.1:${server.address.port}", allowLoopbackForTests = true)
    val importer = ModelImporter(context, ModelPackageValidator(minWeightsSizeBytes = 128L), availableSpaceProvider = { 1_000_000_000L })
    val modelRepo = TtsModelRepository(context, importer, modelsRoot) { 1_000_000_000L }
    val tokenStore = HfTokenStore(context).also { it.clearSavedToken() }
    val downloadManager = ModelDownloadManager(client, importer, { 1_000_000_000L }, { 0L })

    val viewModel = ModelsViewModel(
      modelRepository = modelRepo,
      hfClient = client,
      tokenStore = tokenStore,
      downloadManagerOverride = downloadManager,
    )

    composeTestRule.setContent {
      KetabkhanTheme {
        ModelsScreen(viewModel = viewModel, onNavigateBack = {})
      }
    }
    composeTestRule.waitForIdle()

    // Open import sheet -> license sheet appears first -> accept
    composeTestRule.onNodeWithTag("import_model_empty_button").performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("license_accept_button").performClick()
    ShadowLooper.idleMainLooper()
    composeTestRule.waitUntil(timeoutMillis = 5_000) {
      ShadowLooper.idleMainLooper()
      composeTestRule.onAllNodesWithTag("import_from_folder_option").fetchSemanticsNodes().isNotEmpty()
    }
    composeTestRule.waitForIdle()

    // Both SAF options and HF option are displayed in ModelImportSheet
    composeTestRule.onNodeWithTag("import_from_folder_option").assertIsDisplayed()
    composeTestRule.onNodeWithTag("import_from_zip_option").assertIsDisplayed()
    composeTestRule.onNodeWithTag("import_from_hf_option").assertIsDisplayed().performClick()
    composeTestRule.waitUntil(timeoutMillis = 5_000) {
      ShadowLooper.idleMainLooper()
      composeTestRule.onAllNodesWithTag("model_download_sheet").fetchSemanticsNodes().isNotEmpty()
    }
    composeTestRule.waitForIdle()

    // ModelDownloadSheet opens with defaults & remember switch OFF
    composeTestRule.onNodeWithTag("model_download_sheet").assertIsDisplayed()
    composeTestRule.onNodeWithTag("hf_repo_input").assertTextContains("mehdi-hf/cilla-mini")
    composeTestRule.onNodeWithTag("hf_revision_input").assertTextContains("main")
    composeTestRule.onNodeWithTag("hf_remember_token_switch").performScrollTo().assertIsOff()
    composeTestRule.onNodeWithTag("hf_filter_phonon").performScrollTo().assertIsOn()
    composeTestRule.onNodeWithTag("hf_filter_root_metadata").performScrollTo().assertIsOn()
    composeTestRule.onNodeWithTag("hf_filter_prompts").performScrollTo().assertIsOn()
    composeTestRule.onNodeWithTag("hf_filter_samples").performScrollTo().assertIsOff()
    composeTestRule.onNodeWithTag("hf_filter_scripts_docs").performScrollTo().assertIsOff()

    // Toggling remember switch on when Keystore is unavailable refuses persistent storage and shows session-only notice
    composeTestRule.onNodeWithTag("hf_remember_token_switch").performScrollTo().performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("hf_remember_token_switch").assertIsOff()
    composeTestRule.onNodeWithTag("hf_sheet_status_banner").performScrollTo().assertIsDisplayed()

    // Enter token in masked field and verify saved store stays null
    composeTestRule.onNodeWithTag("hf_token_input").performScrollTo().performTextInput(secretToken)
    composeTestRule.onNodeWithTag("hf_fetch_files_button").performScrollTo().performClick()

    composeTestRule.waitUntil(timeoutMillis = 5_000) {
      ShadowLooper.idleMainLooper()
      viewModel.uiState.value.hfDownload.downloadPlan != null
    }
    composeTestRule.waitForIdle()

    composeTestRule.onNodeWithTag("hf_download_plan_card").performScrollTo().assertIsDisplayed()
    composeTestRule.onNodeWithTag("hf_plan_summary_text").assertTextContains("۴ فایل منتخب", substring = true)
    composeTestRule.onNodeWithTag("hf_phonon_incompat_warning").assertDoesNotExist()
    composeTestRule.onNodeWithTag("hf_phonon_incompat_ack_checkbox").assertDoesNotExist()
    assertNull("Remember switch was OFF so token must not be persisted", tokenStore.loadSavedToken())
    assertEquals("Bearer $secretToken", observedAuth.get())

    // Confirm download and verify registered model card appears with HF badge
    composeTestRule.onNodeWithTag("hf_confirm_download_button").performScrollTo().performClick()

    composeTestRule.waitUntil(timeoutMillis = 5_000) {
      ShadowLooper.idleMainLooper()
      modelRepo.models.value.isNotEmpty() && !viewModel.uiState.value.isDownloading
    }
    composeTestRule.waitForIdle()

    val registered = modelRepo.models.value.first()
    assertEquals(ModelImportSource.HUGGING_FACE, registered.importSource)
    assertEquals("mehdi-hf/cilla-mini", registered.sourceRepoId)
    composeTestRule.onNodeWithTag("model_card_${registered.id}").assertIsDisplayed()
    composeTestRule.onNodeWithText("هاگینگ‌فیس", substring = true).assertIsDisplayed()
    composeTestRule.onNodeWithText("mehdi-hf/cilla-mini (main)").assertIsDisplayed()
  }

  @Test
  fun `ModelDownloadSheet disables confirm button and shows banner when device free space is insufficient`() {
    val weightsBytes = buildSafetensorsBytes(320, """{"proj":{"dtype":"F16","shape":[1],"data_offsets":[0,2]}}""")
    val files = mapOf(
      "phonon/model.safetensors" to weightsBytes,
      "phonon/tokenizer.json" to """{"version":"1.0"}""".toByteArray(),
      "phonon/config.json" to """{"model_type":"phonon"}""".toByteArray(),
      "phonon/voices/sara.wav" to buildRiffWavBytes(),
    )
    val treeJson = buildTreeJsonFromFiles(files)

    val server = startLocalServer { exchange ->
      val payload = treeJson.toByteArray(Charsets.UTF_8)
      exchange.sendResponseHeaders(200, payload.size.toLong())
      exchange.responseBody.use { it.write(payload) }
    }

    val modelsRoot = tempFolder.newFolder("ui_hf_low_space")
    val client = HuggingFaceClient("http://127.0.0.1:${server.address.port}", allowLoopbackForTests = true)
    val importer = ModelImporter(context, ModelPackageValidator(minWeightsSizeBytes = 128L), availableSpaceProvider = { 100L })
    val modelRepo = TtsModelRepository(context, importer, modelsRoot) { 100L }
    kotlinx.coroutines.runBlocking { modelRepo.acceptLicense() }

    val tokenStore = HfTokenStore(context).also { it.clearSavedToken() }
    val viewModel = ModelsViewModel(modelRepo, client, tokenStore)

    composeTestRule.setContent {
      KetabkhanTheme {
        ModelsScreen(viewModel = viewModel, onNavigateBack = {})
      }
    }
    composeTestRule.waitForIdle()

    composeTestRule.onNodeWithTag("download_hf_empty_button").performClick()
    composeTestRule.waitForIdle()

    composeTestRule.onNodeWithTag("hf_fetch_files_button").performScrollTo().performClick()
    composeTestRule.waitUntil(timeoutMillis = 5_000) {
      ShadowLooper.idleMainLooper()
      viewModel.uiState.value.hfDownload.downloadPlan != null
    }
    composeTestRule.waitForIdle()

    composeTestRule.onNodeWithTag("hf_insufficient_space_banner").performScrollTo().assertIsDisplayed()
    composeTestRule.onNodeWithTag("hf_confirm_download_button").performScrollTo().assertIsNotEnabled()
    assertTrue(modelRepo.models.value.isEmpty())
  }

  @Test
  fun `ModelDownloadSheet shows incompatibility warning banner and gates confirm button until checkbox toggled`() {
    val weightsBytes = buildSafetensorsBytes(320, """{"proj":{"dtype":"F16","shape":[1],"data_offsets":[0,2]}}""")
    val cillaLiteFiles = mapOf(
      "model.safetensors" to weightsBytes,
      "tokenizer.model" to byteArrayOf(1, 2, 3, 4),
      "config.yaml" to "sample_rate: 24000\n".toByteArray(Charsets.UTF_8),
      "prompts/mina.wav" to buildRiffWavBytes(),
    )
    val treeJson = buildTreeJsonFromFiles(cillaLiteFiles)

    val server = startLocalServer { exchange ->
      val payload = treeJson.toByteArray(Charsets.UTF_8)
      exchange.sendResponseHeaders(200, payload.size.toLong())
      exchange.responseBody.use { it.write(payload) }
    }

    val modelsRoot = tempFolder.newFolder("ui_hf_incompat_gate")
    val client = HuggingFaceClient("http://127.0.0.1:${server.address.port}", allowLoopbackForTests = true)
    val importer = ModelImporter(context, ModelPackageValidator(minWeightsSizeBytes = 128L), availableSpaceProvider = { 1_000_000_000L })
    val modelRepo = TtsModelRepository(context, importer, modelsRoot) { 1_000_000_000L }
    kotlinx.coroutines.runBlocking { modelRepo.acceptLicense() }

    val tokenStore = HfTokenStore(context).also { it.clearSavedToken() }
    val viewModel = ModelsViewModel(modelRepo, client, tokenStore)

    composeTestRule.setContent {
      KetabkhanTheme {
        ModelsScreen(viewModel = viewModel, onNavigateBack = {})
      }
    }
    composeTestRule.waitForIdle()

    composeTestRule.onNodeWithTag("download_hf_empty_button").performClick()
    composeTestRule.waitForIdle()

    composeTestRule.onNodeWithTag("hf_fetch_files_button").performScrollTo().performClick()
    composeTestRule.waitUntil(timeoutMillis = 5_000) {
      ShadowLooper.idleMainLooper()
      viewModel.uiState.value.hfDownload.downloadPlan != null
    }
    composeTestRule.waitForIdle()

    composeTestRule.onNodeWithTag("hf_phonon_incompat_warning")
      .performScrollTo()
      .assertIsDisplayed()
      .assertTextContains("موتور صوتی نیتیو نمی‌تواند آن را برای خواندن صوتی استفاده کند", substring = true)

    composeTestRule.onNodeWithTag("hf_phonon_incompat_ack_checkbox")
      .performScrollTo()
      .assertIsDisplayed()
      .assertIsOff()

    composeTestRule.onNodeWithTag("hf_confirm_download_button")
      .performScrollTo()
      .assertIsNotEnabled()

    composeTestRule.onNodeWithTag("hf_phonon_incompat_ack_checkbox")
      .performScrollTo()
      .performClick()
    composeTestRule.waitForIdle()

    composeTestRule.onNodeWithTag("hf_phonon_incompat_ack_checkbox").assertIsOn()
    composeTestRule.onNodeWithTag("hf_confirm_download_button")
      .performScrollTo()
      .assertIsEnabled()
  }

  @Test
  fun `ModelDownloadSheet hides incompatibility warning banner and ack checkbox for compatible cilla-mini repo`() {
    val weightsBytes = buildSafetensorsBytes(320, """{"proj":{"dtype":"F16","shape":[1],"data_offsets":[0,2]}}""")
    val cillaMiniFiles = mapOf(
      "config.yaml" to "sample_rate: 24000\n".toByteArray(Charsets.UTF_8),
      "tokenizer.model" to byteArrayOf(1, 2, 3),
      "phonon/model/config.json" to """{"model_type":"phonon"}""".toByteArray(Charsets.UTF_8),
      "phonon/model/tokenizer.json" to """{"version":"1.0"}""".toByteArray(Charsets.UTF_8),
      "phonon/model/model.safetensors" to weightsBytes,
      "phonon/model/voices/mina.safetensors" to weightsBytes,
    )
    val treeJson = buildTreeJsonFromFiles(cillaMiniFiles)

    val server = startLocalServer { exchange ->
      val payload = treeJson.toByteArray(Charsets.UTF_8)
      exchange.sendResponseHeaders(200, payload.size.toLong())
      exchange.responseBody.use { it.write(payload) }
    }

    val modelsRoot = tempFolder.newFolder("ui_hf_compatible_no_warning")
    val client = HuggingFaceClient("http://127.0.0.1:${server.address.port}", allowLoopbackForTests = true)
    val importer = ModelImporter(context, ModelPackageValidator(minWeightsSizeBytes = 128L), availableSpaceProvider = { 1_000_000_000L })
    val modelRepo = TtsModelRepository(context, importer, modelsRoot) { 1_000_000_000L }
    kotlinx.coroutines.runBlocking { modelRepo.acceptLicense() }

    val tokenStore = HfTokenStore(context).also { it.clearSavedToken() }
    val viewModel = ModelsViewModel(modelRepo, client, tokenStore)

    composeTestRule.setContent {
      KetabkhanTheme {
        ModelsScreen(viewModel = viewModel, onNavigateBack = {})
      }
    }
    composeTestRule.waitForIdle()

    composeTestRule.onNodeWithTag("download_hf_empty_button").performClick()
    composeTestRule.waitForIdle()

    composeTestRule.onNodeWithTag("hf_fetch_files_button").performScrollTo().performClick()
    composeTestRule.waitUntil(timeoutMillis = 5_000) {
      ShadowLooper.idleMainLooper()
      viewModel.uiState.value.hfDownload.downloadPlan != null
    }
    composeTestRule.waitForIdle()

    composeTestRule.onNodeWithTag("hf_download_plan_card").performScrollTo().assertIsDisplayed()
    composeTestRule.onNodeWithTag("hf_phonon_incompat_warning").assertDoesNotExist()
    composeTestRule.onNodeWithTag("hf_phonon_incompat_ack_checkbox").assertDoesNotExist()
    composeTestRule.onNodeWithTag("hf_confirm_download_button").performScrollTo().assertIsEnabled()
  }

  private fun startLocalServer(handler: (com.sun.net.httpserver.HttpExchange) -> Unit): HttpServer {
    val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    server.createContext("/") { exchange -> handler(exchange) }
    server.start()
    servers += server
    return server
  }

  private fun buildTreeJsonFromFiles(files: Map<String, ByteArray>): String {
    val items = files.entries.joinToString(",") { (path, bytes) ->
      val sha = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
      """{"type":"file","path":"$path","size":${bytes.size},"lfs":{"oid":"$sha","size":${bytes.size}}}"""
    }
    return "[$items]"
  }

  private fun buildSafetensorsBytes(totalSize: Int, headerJson: String): ByteArray {
    val headerBytes = headerJson.toByteArray(Charsets.UTF_8)
    val result = ByteArray(maxOf(totalSize, 8 + headerBytes.size))
    val lenBytes = ByteBuffer.allocate(8)
      .order(ByteOrder.LITTLE_ENDIAN)
      .putLong(headerBytes.size.toLong())
      .array()
    System.arraycopy(lenBytes, 0, result, 0, 8)
    System.arraycopy(headerBytes, 0, result, 8, headerBytes.size)
    return result
  }

  private fun buildRiffWavBytes(): ByteArray {
    val bytes = ByteArray(44)
    bytes[0] = 'R'.code.toByte()
    bytes[1] = 'I'.code.toByte()
    bytes[2] = 'F'.code.toByte()
    bytes[3] = 'F'.code.toByte()
    bytes[8] = 'W'.code.toByte()
    bytes[9] = 'A'.code.toByte()
    bytes[10] = 'V'.code.toByte()
    bytes[11] = 'E'.code.toByte()
    return bytes
  }
}
