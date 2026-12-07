package com.ketabkhan.app.data.model.remote

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.ketabkhan.app.data.model.ModelImportSource
import com.ketabkhan.app.data.model.ModelImporter
import com.ketabkhan.app.data.model.ModelPackageValidator
import com.ketabkhan.app.data.model.ModelRepositoryImportOutcome
import com.ketabkhan.app.data.model.TtsModelRepository
import com.sun.net.httpserver.HttpServer
import java.io.File
import java.net.InetSocketAddress
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class HuggingFaceClientAndDownloadManagerRobolectricTest {

  @get:Rule
  val tempFolder = TemporaryFolder()

  private val activeServers = mutableListOf<HttpServer>()

  private val context: Context
    get() = ApplicationProvider.getApplicationContext()

  @After
  fun tearDownServers() {
    activeServers.forEach { runCatching { it.stop(0) } }
    activeServers.clear()
  }

  @Test
  fun `parseTreeJson extracts lfs sha256, xetHash, gitOid, and skips directory entries`() {
    val weightsSha = "1234567890abcdef".repeat(4)
    val wavSha = "fedcba0987654321".repeat(4)
    val json = """
      [
        {"type":"directory","path":"phonon","oid":"dir111"},
        {"type":"file","path":"phonon/model.safetensors","size":123,"oid":"git111","lfs":{"oid":"$weightsSha","size":2048},"xetHash":"xet-abc-123"},
        {"type":"file","path":"prompts/sara.wav","size":44,"oid":"git222","lfs":{"sha256":"$wavSha","size":44}},
        {"type":"file","path":"samples/demo.wav","size":999}
      ]
    """.trimIndent()

    val entries = HuggingFaceClient.parseTreeJson(json)
    assertEquals(3, entries.size)

    val weights = entries.first { it.path == "phonon/model.safetensors" }
    assertEquals(2048L, weights.sizeBytes)
    assertEquals(weightsSha, weights.sha256)
    assertEquals("xet-abc-123", weights.xetHash)
    assertEquals("git111", weights.gitOid)

    val wav = entries.first { it.path == "prompts/sara.wav" }
    assertEquals(44L, wav.sizeBytes)
    assertEquals(wavSha, wav.sha256)
  }

  @Test
  fun `fetchRepositoryTree sends Bearer token strictly in Authorization header and never leaks token on 401 or 403`() = runBlocking {
    val secretToken = "hf_super_secret_token_xyz_987"
    val observedAuthHeader = AtomicReference<String?>(null)
    val observedRequestUri = AtomicReference<String?>(null)
    val responseCode = AtomicInteger(403)

    val server = startLocalServer { exchange ->
      observedAuthHeader.set(exchange.requestHeaders.getFirst("Authorization"))
      observedRequestUri.set(exchange.requestURI.toString())
      val body = """{"error":"Access to gated model denied for token $secretToken"}""".toByteArray()
      exchange.sendResponseHeaders(responseCode.get(), body.size.toLong())
      exchange.responseBody.use { it.write(body) }
    }

    val client = HuggingFaceClient(
      baseUrl = "http://127.0.0.1:${server.address.port}",
      allowLoopbackForTests = true,
    )

    val forbiddenResult = client.fetchRepositoryTree(
      repoIdOrUrl = "mehdi-hf/cilla-mini",
      revision = "main",
      token = secretToken,
    )
    assertTrue(forbiddenResult.isFailure)
    val err403 = forbiddenResult.exceptionOrNull()?.message.orEmpty()
    assertTrue(err403.contains("۴۰۳") || err403.contains("gated"))
    assertFalse("Token must never appear in error message", err403.contains(secretToken))
    assertEquals("Bearer $secretToken", observedAuthHeader.get())
    assertFalse(observedRequestUri.get().orEmpty().contains(secretToken))

    responseCode.set(401)
    val unauthorizedResult = client.fetchRepositoryTree(
      repoIdOrUrl = "mehdi-hf/cilla-mini",
      revision = "main",
      token = secretToken,
    )
    val err401 = unauthorizedResult.exceptionOrNull()?.message.orEmpty()
    assertTrue(err401.contains("۴۰۱"))
    assertFalse("Token must never appear in 401 message", err401.contains(secretToken))
  }

  @Test
  fun `download succeeds with Range resume, transient 503 retry, SHA-256 verification, and registers HF model`() = runBlocking {
    val secretToken = "hf_valid_read_token_12345"
    val weightsBytes = buildSafetensorsBytes(
      totalSize = 512,
      headerJson = """{"proj":{"dtype":"F16","shape":[2,2],"data_offsets":[0,8]}}""",
    )
    val tokenizerBytes = byteArrayOf(10, 20, 30, 40, 50, 60)
    val configBytes = "sample_rate: 24000\nvoice: fa\n".toByteArray(Charsets.UTF_8)
    val wavBytes = buildRiffWavBytes()

    val files = mapOf(
      "phonon/weights.safetensors" to weightsBytes,
      "phonon/tokenizer.model" to tokenizerBytes,
      "phonon/config.yaml" to configBytes,
      "prompts/mina_fa.wav" to wavBytes,
      "samples/ignored.wav" to wavBytes,
      "train.py" to "print('ignore')\n".toByteArray(),
    )

    val weightsAttempts = AtomicInteger(0)
    val observedRangeHeader = AtomicReference<String?>(null)
    val treeJson = buildTreeJsonFromFiles(files)

    val server = startLocalServer { exchange ->
      val path = exchange.requestURI.path
      when {
        path == "/api/models/mehdi-hf/cilla-mini/tree/v1-sha" -> {
          val payload = treeJson.toByteArray(Charsets.UTF_8)
          exchange.sendResponseHeaders(200, payload.size.toLong())
          exchange.responseBody.use { it.write(payload) }
        }

        path.startsWith("/mehdi-hf/cilla-mini/resolve/v1-sha/") -> {
          val rel = path.removePrefix("/mehdi-hf/cilla-mini/resolve/v1-sha/")
          val data = files[rel]
          if (data == null) {
            exchange.sendResponseHeaders(404, 0)
            exchange.close()
            return@startLocalServer
          }
          if (rel == "phonon/weights.safetensors") {
            val attempt = weightsAttempts.incrementAndGet()
            if (attempt == 1) {
              // Attempt 1: send partial 128 bytes then close mid-stream via chunked/content-length mismatch
              exchange.responseHeaders.add("X-Linked-ETag", "\"${sha256Hex(data)}\"")
              exchange.sendResponseHeaders(200, data.size.toLong())
              exchange.responseBody.use { out ->
                out.write(data, 0, 128)
                out.flush()
              }
              return@startLocalServer
            }
            if (attempt == 2) {
              // Attempt 2: transient 503 rate/server hiccup
              exchange.sendResponseHeaders(503, 0)
              exchange.close()
              return@startLocalServer
            }
            // Attempt 3: support HTTP Range resume!
            val range = exchange.requestHeaders.getFirst("Range")
            observedRangeHeader.set(range)
            val start = range?.removePrefix("bytes=")?.substringBefore('-')?.toIntOrNull() ?: 0
            val slice = data.copyOfRange(start, data.size)
            exchange.responseHeaders.add("Content-Range", "bytes $start-${data.size - 1}/${data.size}")
            exchange.responseHeaders.add("X-Linked-ETag", "\"${sha256Hex(data)}\"")
            exchange.sendResponseHeaders(206, slice.size.toLong())
            exchange.responseBody.use { it.write(slice) }
            return@startLocalServer
          }

          exchange.responseHeaders.add("X-Linked-ETag", "\"${sha256Hex(data)}\"")
          exchange.sendResponseHeaders(200, data.size.toLong())
          exchange.responseBody.use { it.write(data) }
        }

        else -> {
          exchange.sendResponseHeaders(404, 0)
          exchange.close()
        }
      }
    }

    val modelsRoot = tempFolder.newFolder("hf_download_success")
    val client = HuggingFaceClient(
      baseUrl = "http://127.0.0.1:${server.address.port}",
      allowLoopbackForTests = true,
    )
    val importer = ModelImporter(
      context = context,
      validator = ModelPackageValidator(minWeightsSizeBytes = 256L),
      availableSpaceProvider = { 1_000_000_000L },
    )
    val repo = TtsModelRepository(
      context = context,
      importer = importer,
      modelsRootOverride = modelsRoot,
      availableSpaceProvider = { 1_000_000_000L },
    )
    repo.acceptLicense()

    val entries = client.fetchRepositoryTree("mehdi-hf/cilla-mini", "v1-sha", secretToken).getOrThrow()
    val plan = ModelDownloadPlanner.buildPlan("mehdi-hf/cilla-mini", "v1-sha", entries)

    val downloadManager = ModelDownloadManager(
      client = client,
      importer = importer,
      availableSpaceProvider = { 1_000_000_000L },
      retryDelayMillisProvider = { 0L },
    )

    val progressSnapshots = mutableListOf<ModelDownloadProgress>()
    val outcome = repo.downloadFromHuggingFace(
      plan = plan,
      token = secretToken,
      downloadManager = downloadManager,
      onProgress = { progressSnapshots += it },
    )

    assertTrue("Expected success but got $outcome", outcome is ModelRepositoryImportOutcome.Success)
    val manifest = (outcome as ModelRepositoryImportOutcome.Success).manifest
    assertEquals("cilla-mini", manifest.displayName)
    assertEquals(ModelImportSource.HUGGING_FACE, manifest.importSource)
    assertEquals("mehdi-hf/cilla-mini", manifest.sourceRepoId)
    assertEquals("v1-sha", manifest.sourceRevision)
    assertEquals(1, manifest.voices.size)
    assertEquals("mina fa", manifest.voices.first().displayName)
    assertTrue("Expected Range header on resumed attempt", observedRangeHeader.get()?.startsWith("bytes=") == true)
    assertTrue(progressSnapshots.isNotEmpty())

    // Ensure samples & py files were excluded and no staging dirs remain
    assertFalse(File(manifest.rootDirPath, "package/samples/ignored.wav").exists())
    assertFalse(File(manifest.rootDirPath, "package/train.py").exists())
    assertTrue(modelsRoot.listFiles().orEmpty().none { it.name.startsWith(".staging_") })

    // Reload from disk to verify persistence of HF fields
    val reloaded = TtsModelRepository(context, importer, modelsRoot)
    reloaded.loadModels()
    assertEquals(1, reloaded.models.value.size)
    assertEquals(ModelImportSource.HUGGING_FACE, reloaded.activeModel.value?.importSource)
    assertEquals("mehdi-hf/cilla-mini", reloaded.activeModel.value?.sourceRepoId)
    assertEquals("v1-sha", reloaded.activeModel.value?.sourceRevision)
  }

  @Test
  fun `download completes and passes validator when tokenizer and config are at repo root with phonon model weights`() = runBlocking {
    val weightsBytes = buildSafetensorsBytes(
      totalSize = 512,
      headerJson = """{"proj":{"dtype":"F16","shape":[2,2],"data_offsets":[0,8]}}""",
    )
    val files = mapOf(
      "tokenizer.model" to byteArrayOf(11, 22, 33, 44),
      "config.yaml" to "sample_rate: 24000\n".toByteArray(Charsets.UTF_8),
      "phonon/model/tts_b6369a24.safetensors" to weightsBytes,
      "prompts/sara.wav" to buildRiffWavBytes(),
      "samples/ignored.wav" to buildRiffWavBytes(),
      "infer.py" to "print('skip')\n".toByteArray(),
      "README.md" to "# Model\n".toByteArray(),
    )
    val treeJson = buildTreeJsonFromFiles(files)

    val server = startLocalServer { exchange ->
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

    val modelsRoot = tempFolder.newFolder("hf_root_metadata_cilla_mini")
    val client = HuggingFaceClient("http://127.0.0.1:${server.address.port}", allowLoopbackForTests = true)
    val importer = ModelImporter(context, ModelPackageValidator(minWeightsSizeBytes = 256L), availableSpaceProvider = { 1_000_000_000L })
    val repo = TtsModelRepository(context, importer, modelsRoot) { 1_000_000_000L }
    repo.acceptLicense()

    val entries = client.fetchRepositoryTree("mehdi-hf/cilla-mini", "main", "hf_tok").getOrThrow()
    val plan = ModelDownloadPlanner.buildPlan("mehdi-hf/cilla-mini", "main", entries)
    assertTrue(plan.selectedFiles.any { it.remotePath == "tokenizer.model" })
    assertTrue(plan.selectedFiles.any { it.remotePath == "config.yaml" })

    val manager = ModelDownloadManager(client, importer, { 1_000_000_000L }, { 0L })
    val outcome = repo.downloadFromHuggingFace(plan, "hf_tok", manager)

    assertTrue("Expected Success but got $outcome", outcome is ModelRepositoryImportOutcome.Success)
    val manifest = (outcome as ModelRepositoryImportOutcome.Success).manifest
    assertEquals("phonon/model/tts_b6369a24.safetensors", manifest.weightsRelativePath)
    assertEquals("tokenizer.model", manifest.tokenizerRelativePath)
    assertEquals("config.yaml", manifest.configRelativePath)
    assertEquals("phonon", manifest.phononRelativePath)
  }

  @Test
  fun `download rejects corrupted SHA-256 file and cleans up all staging files`() = runBlocking {
    val secretToken = "hf_secret_sha_fail"
    val validWeights = buildSafetensorsBytes(320, """{"a":{"dtype":"F16","shape":[1],"data_offsets":[0,2]}}""")
    val wrongExpectedSha = "0".repeat(64)

    val server = startLocalServer { exchange ->
      val path = exchange.requestURI.path
      if (path.endsWith("/phonon/weights.safetensors")) {
        exchange.sendResponseHeaders(200, validWeights.size.toLong())
        exchange.responseBody.use { it.write(validWeights) }
      } else {
        exchange.sendResponseHeaders(404, 0)
        exchange.close()
      }
    }

    val modelsRoot = tempFolder.newFolder("hf_sha_mismatch")
    val client = HuggingFaceClient("http://127.0.0.1:${server.address.port}", allowLoopbackForTests = true)
    val importer = ModelImporter(context, ModelPackageValidator(minWeightsSizeBytes = 128L), availableSpaceProvider = { 1_000_000_000L })
    val repo = TtsModelRepository(context, importer, modelsRoot) { 1_000_000_000L }
    repo.acceptLicense()

    val plan = ModelDownloadPlan(
      repoId = "mehdi-hf/cilla-mini",
      revision = "main",
      selectedFiles = listOf(
        PlannedDownloadFile(
          remotePath = "phonon/weights.safetensors",
          sizeBytes = validWeights.size.toLong(),
          sha256 = wrongExpectedSha,
          xetHash = null,
          category = DownloadFileCategory.PHONON,
        )
      ),
      excludedFiles = emptyList(),
      selection = ModelDownloadSelection(),
    )

    val downloadManager = ModelDownloadManager(client, importer, { 1_000_000_000L }, { 0L })
    val outcome = repo.downloadFromHuggingFace(plan, secretToken, downloadManager)

    assertTrue(outcome is ModelRepositoryImportOutcome.Failure)
    val failure = outcome as ModelRepositoryImportOutcome.Failure
    assertTrue(failure.message.contains("SHA-256"))
    assertFalse(failure.message.contains(secretToken))
    assertTrue("No staging files should remain after hash mismatch", modelsRoot.listFiles().orEmpty().none { it.name.startsWith(".staging_") })
    assertTrue(repo.models.value.isEmpty())
  }

  @Test
  fun `post-download validator failure removes staging directory and does not register model`() = runBlocking {
    val badWeights = buildSafetensorsBytes(320, """{"layer":{"dtype":"F16","shape":[1],"data_offsets":[0,2]}}""")
    val configBytes = "sample_rate: 24000\n".toByteArray()
    // Missing tokenizer & invalid RIFF wav header -> validator must reject!
    val invalidWav = "NOT_RIFF_DATA_PADDING_BYTES_01234567890123456789".toByteArray()

    val files = mapOf(
      "phonon/weights.safetensors" to badWeights,
      "phonon/config.yaml" to configBytes,
      "prompts/broken.wav" to invalidWav,
    )

    val server = startLocalServer { exchange ->
      val rel = exchange.requestURI.path.removePrefix("/mehdi-hf/cilla-mini/resolve/main/")
      val data = files[rel]
      if (data == null) {
        exchange.sendResponseHeaders(404, 0)
        exchange.close()
      } else {
        exchange.sendResponseHeaders(200, data.size.toLong())
        exchange.responseBody.use { it.write(data) }
      }
    }

    val modelsRoot = tempFolder.newFolder("hf_validator_fail")
    val client = HuggingFaceClient("http://127.0.0.1:${server.address.port}", allowLoopbackForTests = true)
    val importer = ModelImporter(context, ModelPackageValidator(minWeightsSizeBytes = 128L), availableSpaceProvider = { 1_000_000_000L })
    val repo = TtsModelRepository(context, importer, modelsRoot) { 1_000_000_000L }
    repo.acceptLicense()

    val entries = files.map { (p, b) -> HuggingFaceTreeEntry(p, b.size.toLong(), sha256 = sha256Hex(b)) }
    val plan = ModelDownloadPlanner.buildPlan("mehdi-hf/cilla-mini", "main", entries)
    val downloadManager = ModelDownloadManager(client, importer, { 1_000_000_000L }, { 0L })

    val outcome = repo.downloadFromHuggingFace(plan, "hf_tok", downloadManager)
    assertTrue(outcome is ModelRepositoryImportOutcome.Failure)
    val failure = outcome as ModelRepositoryImportOutcome.Failure
    assertTrue(failure.message.contains("توکنایزر") || failure.message.contains("tokenizer"))
    assertTrue("Staging dir must be deleted after validation failure", modelsRoot.listFiles().orEmpty().none { it.name.startsWith(".staging_") })
    assertTrue(repo.models.value.isEmpty())
  }

  @Test
  fun `download checks available free space before starting and blocks when insufficient`() = runBlocking {
    val modelsRoot = tempFolder.newFolder("hf_low_space")
    val serverCalled = AtomicBoolean(false)
    val server = startLocalServer { exchange ->
      serverCalled.set(true)
      exchange.sendResponseHeaders(500, 0)
      exchange.close()
    }

    val client = HuggingFaceClient("http://127.0.0.1:${server.address.port}", allowLoopbackForTests = true)
    val importer = ModelImporter(context, ModelPackageValidator(minWeightsSizeBytes = 128L), availableSpaceProvider = { 1_024L })
    val repo = TtsModelRepository(context, importer, modelsRoot) { 1_024L }
    repo.acceptLicense()

    val plan = ModelDownloadPlan(
      repoId = "mehdi-hf/cilla-mini",
      revision = "main",
      selectedFiles = listOf(
        PlannedDownloadFile("phonon/weights.safetensors", 10_000_000L, null, null, DownloadFileCategory.PHONON)
      ),
      excludedFiles = emptyList(),
      selection = ModelDownloadSelection(),
    )
    val downloadManager = ModelDownloadManager(client, importer, { 1_024L }, { 0L })

    val outcome = repo.downloadFromHuggingFace(plan, "hf_tok", downloadManager)
    assertTrue(outcome is ModelRepositoryImportOutcome.Failure)
    assertTrue((outcome as ModelRepositoryImportOutcome.Failure).message.contains("فضای خالی"))
    assertFalse("Should not even open network connection when disk space is insufficient", serverCalled.get())
  }

  @Test
  fun `cancelling mid-download cleans up partial staging files cleanly`() = runBlocking {
    val startedStreaming = CompletableDeferred<Unit>()
    val largeSize = 2_000_000L
    val server = startLocalServer { exchange ->
      exchange.sendResponseHeaders(200, largeSize)
      exchange.responseBody.use { out ->
        val chunk = ByteArray(16 * 1024) { 7 }
        out.write(chunk)
        out.flush()
        startedStreaming.complete(Unit)
        runCatching {
          repeat(100) {
            Thread.sleep(25)
            out.write(chunk)
            out.flush()
          }
        }
      }
    }

    val modelsRoot = tempFolder.newFolder("hf_cancel_cleanup")
    val client = HuggingFaceClient("http://127.0.0.1:${server.address.port}", allowLoopbackForTests = true)
    val importer = ModelImporter(context, ModelPackageValidator(minWeightsSizeBytes = 128L), availableSpaceProvider = { 1_000_000_000L })
    val downloadManager = ModelDownloadManager(client, importer, { 1_000_000_000L }, { 0L })

    val plan = ModelDownloadPlan(
      repoId = "mehdi-hf/cilla-mini",
      revision = "main",
      selectedFiles = listOf(
        PlannedDownloadFile("phonon/weights.safetensors", largeSize, null, null, DownloadFileCategory.PHONON)
      ),
      excludedFiles = emptyList(),
      selection = ModelDownloadSelection(),
    )

    var caughtCancel = false
    val job = launch {
      try {
        downloadManager.downloadAndValidate(plan, "hf_tok", modelsRoot)
      } catch (_: CancellationException) {
        caughtCancel = true
      }
    }

    startedStreaming.await()
    job.cancel()
    job.join()

    assertTrue(caughtCancel)
    assertTrue("Staging directories must be deleted immediately on cancel", modelsRoot.listFiles().orEmpty().none { it.name.startsWith(".staging_") })
    assertNull(modelsRoot.listFiles()?.firstOrNull { it.isDirectory })
  }

  private fun startLocalServer(handler: (com.sun.net.httpserver.HttpExchange) -> Unit): HttpServer {
    val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    server.createContext("/") { exchange -> handler(exchange) }
    server.start()
    activeServers += server
    return server
  }

  private fun buildTreeJsonFromFiles(files: Map<String, ByteArray>): String {
    val items = files.entries.joinToString(",") { (path, bytes) ->
      val sha = sha256Hex(bytes)
      """{"type":"file","path":"$path","size":${bytes.size},"lfs":{"oid":"$sha","size":${bytes.size}}}"""
    }
    return "[$items]"
  }

  private fun sha256Hex(bytes: ByteArray): String {
    return MessageDigest.getInstance("SHA-256")
      .digest(bytes)
      .joinToString("") { "%02x".format(it) }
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
