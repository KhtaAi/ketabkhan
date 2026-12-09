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
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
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
import org.junit.Assert.assertNotNull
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
    assertNull(modelsRoot.listFiles()?.firstOrNull { it.isDirectory && it.name != ModelDownloadManager.RESUME_CACHE_ROOT_DIR })
  }

  @Test
  fun `openFileDownloadStream validates Content-Range start, rejects 200 on Range, and extracts totalExpectedBytes from Content-Range`() {
    val requestMode = AtomicReference("mismatch_start")
    val observedRange = AtomicReference<String?>(null)

    val server = startLocalServer { exchange ->
      observedRange.set(exchange.requestHeaders.getFirst("Range"))
      when (requestMode.get()) {
        "mismatch_start" -> {
          val payload = ByteArray(1000) { 1 }
          exchange.responseHeaders.add("Content-Range", "bytes 0-999/5000")
          exchange.sendResponseHeaders(206, payload.size.toLong())
          exchange.responseBody.use { it.write(payload) }
        }
        "http_200_on_range" -> {
          val payload = ByteArray(5000) { 2 }
          exchange.sendResponseHeaders(200, payload.size.toLong())
          exchange.responseBody.use { it.write(payload) }
        }
        else -> {
          val payload = ByteArray(1000) { 3 }
          exchange.responseHeaders.add("Content-Range", "bytes 1000-1999/5000")
          exchange.sendResponseHeaders(206, payload.size.toLong())
          exchange.responseBody.use { it.write(payload) }
        }
      }
    }

    val client = HuggingFaceClient("http://127.0.0.1:${server.address.port}", allowLoopbackForTests = true)

    val mismatchEx = try {
      client.openFileDownloadStream("mehdi-hf/cilla-lite", "main", "phonon/weights.safetensors", null, resumeFromByte = 1000L)
      null
    } catch (e: HuggingFaceClientException) {
      e
    }
    assertNotNull("Expected HuggingFaceClientException on mismatched Content-Range start", mismatchEx)
    assertEquals("bytes=1000-", observedRange.get())
    assertEquals(HuggingFaceClientException.Kind.SERVER, mismatchEx!!.kind)
    assertEquals(206, mismatchEx.httpCode)
    assertEquals(HuggingFaceClient.CONTENT_RANGE_MISMATCH_MESSAGE, mismatchEx.message)
    assertTrue(HuggingFaceClient.isContentRangeMismatch(mismatchEx))

    requestMode.set("http_200_on_range")
    val okOnRangeEx = try {
      client.openFileDownloadStream("mehdi-hf/cilla-lite", "main", "phonon/weights.safetensors", null, resumeFromByte = 1000L)
      null
    } catch (e: HuggingFaceClientException) {
      e
    }
    assertNotNull("Expected HuggingFaceClientException when server ignores Range with 200 OK", okOnRangeEx)
    assertEquals(HuggingFaceClientException.Kind.SERVER, okOnRangeEx!!.kind)
    assertEquals(206, okOnRangeEx.httpCode)
    assertEquals(HuggingFaceClient.CONTENT_RANGE_MISMATCH_MESSAGE, okOnRangeEx.message)

    requestMode.set("valid_partial")
    client.openFileDownloadStream("mehdi-hf/cilla-lite", "main", "phonon/weights.safetensors", null, resumeFromByte = 1000L).use { stream ->
      assertEquals(206, stream.statusCode)
      assertEquals(1000L, stream.contentLength)
      assertEquals(5000L, stream.totalExpectedBytes)
    }
  }

  @Test
  fun `download resets partFile and retries from zero without delay or retry-budget loss when Content-Range mismatches`() = runBlocking {
    val weightsBytes = buildSafetensorsBytes(
      totalSize = 512,
      headerJson = """{"proj":{"dtype":"F16","shape":[2,2],"data_offsets":[0,8]}}""",
    )
    val tokenizerBytes = byteArrayOf(11, 22, 33, 44)
    val configBytes = "sample_rate: 24000\n".toByteArray(Charsets.UTF_8)
    val wavBytes = buildRiffWavBytes()

    val files = mapOf(
      "phonon/weights.safetensors" to weightsBytes,
      "phonon/tokenizer.model" to tokenizerBytes,
      "phonon/config.yaml" to configBytes,
      "prompts/mina_fa.wav" to wavBytes,
    )
    val weightsAttempts = AtomicInteger(0)
    val observedRanges = CopyOnWriteArrayList<String?>()
    val delayInvocations = AtomicInteger(0)

    val server = startLocalServer { exchange ->
      val rel = exchange.requestURI.path.removePrefix("/mehdi-hf/cilla-lite/resolve/main/")
      val data = files[rel]
      if (data == null) {
        exchange.sendResponseHeaders(404, 0)
        exchange.close()
        return@startLocalServer
      }
      if (rel == "phonon/weights.safetensors") {
        val attempt = weightsAttempts.incrementAndGet()
        observedRanges.add(exchange.requestHeaders.getFirst("Range"))
        when (attempt) {
          1 -> {
            // Attempt 1: closes mid-stream after 128 bytes
            exchange.sendResponseHeaders(200, data.size.toLong())
            exchange.responseBody.use { out ->
              out.write(data, 0, 128)
              out.flush()
            }
          }
          2 -> {
            // Attempt 2: transient 503
            exchange.sendResponseHeaders(503, 0)
            exchange.close()
          }
          3 -> {
            // Attempt 3 (last transient attempt budget): returns mismatched Content-Range start 0 instead of 128
            exchange.responseHeaders.add("Content-Range", "bytes 0-${data.size - 1}/${data.size}")
            exchange.sendResponseHeaders(206, data.size.toLong())
            exchange.responseBody.use { it.write(data) }
          }
          else -> {
            // Attempt 4: fallback from byte 0 (NO Range header) succeeds
            exchange.responseHeaders.add("X-Linked-ETag", "\"${sha256Hex(data)}\"")
            exchange.sendResponseHeaders(200, data.size.toLong())
            exchange.responseBody.use { it.write(data) }
          }
        }
        return@startLocalServer
      }
      exchange.responseHeaders.add("X-Linked-ETag", "\"${sha256Hex(data)}\"")
      exchange.sendResponseHeaders(200, data.size.toLong())
      exchange.responseBody.use { it.write(data) }
    }

    val modelsRoot = tempFolder.newFolder("hf_range_mismatch_reset")
    val client = HuggingFaceClient("http://127.0.0.1:${server.address.port}", allowLoopbackForTests = true)
    val importer = ModelImporter(context, ModelPackageValidator(minWeightsSizeBytes = 256L), availableSpaceProvider = { 1_000_000_000L })
    val manager = ModelDownloadManager(
      client = client,
      importer = importer,
      availableSpaceProvider = { 1_000_000_000L },
      retryDelayMillisProvider = {
        delayInvocations.incrementAndGet()
        0L
      },
    )

    val entries = files.map { (p, b) -> HuggingFaceTreeEntry(p, b.size.toLong(), sha256 = sha256Hex(b)) }
    val plan = ModelDownloadPlanner.buildPlan("mehdi-hf/cilla-lite", "main", entries)
    val progressList = mutableListOf<ModelDownloadProgress>()

    val result = manager.downloadAndValidate(plan, null, modelsRoot) { progressList += it }
    assertTrue("Expected Success after Content-Range mismatch fallback from 0, got $result", result is ModelDownloadResult.Success)
    assertEquals(4, weightsAttempts.get())
    assertEquals(null, observedRanges[0])
    assertEquals("bytes=128-", observedRanges[1])
    assertEquals("bytes=128-", observedRanges[2])
    assertEquals("Fallback attempt after Content-Range mismatch must NOT send Range header", null, observedRanges[3])
    // Delay provider called only for the 2 transient errors (attempt 1 IOException & attempt 2 503), NOT for Content-Range mismatch reset
    assertEquals(2, delayInvocations.get())
    val weightsProgress = progressList.filter { it.currentFilePath == "phonon/weights.safetensors" }
    assertTrue("Expected attempt 4 reported on fallback download", weightsProgress.any { it.attempt == 4 })
  }

  @Test
  fun `download reuses verified files cache after failure at later file and reaches attempt 3 on Range resume`() = runBlocking {
    val weightsBytes = buildSafetensorsBytes(
      totalSize = 512,
      headerJson = """{"proj":{"dtype":"F16","shape":[2,2],"data_offsets":[0,8]}}""",
    )
    val tokenizerBytes = byteArrayOf(10, 20, 30, 40, 50, 60)
    val configBytes = "sample_rate: 24000\n".toByteArray(Charsets.UTF_8)
    val wavBytes = buildRiffWavBytes()

    val files = mapOf(
      "phonon/tokenizer.model" to tokenizerBytes,
      "phonon/config.yaml" to configBytes,
      "prompts/mina_fa.wav" to wavBytes,
      "phonon/weights.safetensors" to weightsBytes,
    )

    val requestCounts = ConcurrentHashMap<String, AtomicInteger>()
    val failWeightsPhase = AtomicBoolean(true)
    val weightsResumePhaseAttempt = AtomicInteger(0)

    val server = startLocalServer { exchange ->
      val rel = exchange.requestURI.path.removePrefix("/mehdi-hf/cilla-lite/resolve/main/")
      val data = files[rel]
      if (data == null) {
        exchange.sendResponseHeaders(404, 0)
        exchange.close()
        return@startLocalServer
      }
      requestCounts.computeIfAbsent(rel) { AtomicInteger(0) }.incrementAndGet()

      if (rel == "phonon/weights.safetensors") {
        if (failWeightsPhase.get()) {
          exchange.sendResponseHeaders(500, 0)
          exchange.close()
          return@startLocalServer
        }
        val attempt = weightsResumePhaseAttempt.incrementAndGet()
        when (attempt) {
          1 -> {
            // Mid-stream disconnect after 128 bytes
            exchange.sendResponseHeaders(200, data.size.toLong())
            exchange.responseBody.use { out ->
              out.write(data, 0, 128)
              out.flush()
            }
          }
          2 -> {
            // Transient 503
            exchange.sendResponseHeaders(503, 0)
            exchange.close()
          }
          else -> {
            // Valid Range resume on attempt 3
            val range = exchange.requestHeaders.getFirst("Range")
            val start = range?.removePrefix("bytes=")?.substringBefore('-')?.toIntOrNull() ?: 0
            val slice = data.copyOfRange(start, data.size)
            exchange.responseHeaders.add("Content-Range", "bytes $start-${data.size - 1}/${data.size}")
            exchange.responseHeaders.add("X-Linked-ETag", "\"${sha256Hex(data)}\"")
            exchange.sendResponseHeaders(206, slice.size.toLong())
            exchange.responseBody.use { it.write(slice) }
          }
        }
        return@startLocalServer
      }

      exchange.responseHeaders.add("X-Linked-ETag", "\"${sha256Hex(data)}\"")
      exchange.sendResponseHeaders(200, data.size.toLong())
      exchange.responseBody.use { it.write(data) }
    }

    val modelsRoot = tempFolder.newFolder("hf_verified_cache_retry")
    val client = HuggingFaceClient("http://127.0.0.1:${server.address.port}", allowLoopbackForTests = true)
    val importer = ModelImporter(context, ModelPackageValidator(minWeightsSizeBytes = 256L), availableSpaceProvider = { 1_000_000_000L })
    val manager = ModelDownloadManager(client, importer, { 1_000_000_000L }, { 0L })

    val orderedFiles = listOf(
      "phonon/tokenizer.model",
      "phonon/config.yaml",
      "prompts/mina_fa.wav",
      "phonon/weights.safetensors",
    ).map { path ->
      val bytes = files.getValue(path)
      PlannedDownloadFile(path, bytes.size.toLong(), sha256Hex(bytes), null, DownloadFileCategory.PHONON)
    }
    val plan = ModelDownloadPlan("mehdi-hf/cilla-lite", "main", orderedFiles, emptyList(), ModelDownloadSelection())

    // Run 1: First 3 files succeed & cache; 4th file fails after 3x 500
    val firstOutcome = manager.downloadAndValidate(plan, null, modelsRoot)
    assertTrue(firstOutcome is ModelDownloadResult.Failure)
    assertTrue("Staging dir must be cleaned on failure", modelsRoot.listFiles().orEmpty().none { it.name.startsWith(".staging_") })
    assertEquals(1, requestCounts["phonon/tokenizer.model"]?.get())
    assertEquals(1, requestCounts["phonon/config.yaml"]?.get())
    assertEquals(1, requestCounts["prompts/mina_fa.wav"]?.get())

    // Run 2: Retry download -> first 3 files hit verified cache (ZERO HTTP hits), 4th file succeeds on attempt = 3 via Range
    failWeightsPhase.set(false)
    val progressRun2 = mutableListOf<ModelDownloadProgress>()
    val secondOutcome = manager.downloadAndValidate(plan, null, modelsRoot) { progressRun2 += it }
    assertTrue("Expected Success on retry, got $secondOutcome", secondOutcome is ModelDownloadResult.Success)
    assertEquals(1, requestCounts["phonon/tokenizer.model"]?.get())
    assertEquals(1, requestCounts["phonon/config.yaml"]?.get())
    assertEquals(1, requestCounts["prompts/mina_fa.wav"]?.get())
    assertEquals(3, weightsResumePhaseAttempt.get())

    val cacheHitEvents = progressRun2.filter { it.phaseLabel == ModelDownloadManager.VERIFIED_CACHE_HIT_PHASE_LABEL }
    assertEquals(3, cacheHitEvents.size)
    assertTrue(
      "Expected attempt = 3 reported on Range resume",
      progressRun2.any { it.currentFilePath == "phonon/weights.safetensors" && it.attempt == 3 }
    )
    assertTrue(
      modelsRoot.listFiles().orEmpty().none {
        it.name.startsWith(".staging_") ||
          it.name.startsWith(".hf_verified_cache") ||
          it.name == ModelDownloadManager.RESUME_CACHE_ROOT_DIR
      }
    )
  }

  @Test
  fun `cancelling after verified files skips re-downloading verified files on restart and isolates cache per model`() = runBlocking {
    val weightsBytes = buildSafetensorsBytes(
      totalSize = 512,
      headerJson = """{"proj":{"dtype":"F16","shape":[2,2],"data_offsets":[0,8]}}""",
    )
    val tokenizerBytes = byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8)
    val configBytes = "sample_rate: 24000\nvoice: fa\n".toByteArray(Charsets.UTF_8)
    val wavBytes = buildRiffWavBytes()

    val files = mapOf(
      "phonon/tokenizer.model" to tokenizerBytes,
      "phonon/config.yaml" to configBytes,
      "prompts/mina_fa.wav" to wavBytes,
      "phonon/weights.safetensors" to weightsBytes,
    )
    val requestCountsByModel = ConcurrentHashMap<String, AtomicInteger>()
    val holdWeightsInRun1 = AtomicBoolean(true)
    val startedWeightsStream = CompletableDeferred<Unit>()

    val server = startLocalServer { exchange ->
      val fullPath = exchange.requestURI.path
      val parts = fullPath.trimStart('/').split('/')
      // /<owner>/<repo>/resolve/<rev>/<rel...>
      val modelPrefix = "${parts[0]}/${parts[1]}"
      val rel = parts.drop(4).joinToString("/")
      val data = files[rel]
      if (data == null) {
        exchange.sendResponseHeaders(404, 0)
        exchange.close()
        return@startLocalServer
      }
      requestCountsByModel.computeIfAbsent("$modelPrefix::$rel") { AtomicInteger(0) }.incrementAndGet()

      if (rel == "phonon/weights.safetensors" && holdWeightsInRun1.get()) {
        exchange.sendResponseHeaders(200, data.size.toLong())
        exchange.responseBody.use { out ->
          out.write(data, 0, 16)
          out.flush()
          startedWeightsStream.complete(Unit)
          runCatching { Thread.sleep(2_000) }
        }
        return@startLocalServer
      }

      val range = exchange.requestHeaders.getFirst("Range")
      val start = range?.removePrefix("bytes=")?.substringBefore('-')?.toIntOrNull() ?: 0
      val slice = if (start > 0) data.copyOfRange(start, data.size) else data
      if (start > 0) {
        exchange.responseHeaders.add("Content-Range", "bytes $start-${data.size - 1}/${data.size}")
      }
      exchange.responseHeaders.add("X-Linked-ETag", "\"${sha256Hex(data)}\"")
      exchange.sendResponseHeaders(if (start > 0) 206 else 200, slice.size.toLong())
      exchange.responseBody.use { it.write(slice) }
    }

    val modelsRoot = tempFolder.newFolder("hf_cancel_verified_cache")
    val client = HuggingFaceClient("http://127.0.0.1:${server.address.port}", allowLoopbackForTests = true)
    val importer = ModelImporter(context, ModelPackageValidator(minWeightsSizeBytes = 256L), availableSpaceProvider = { 1_000_000_000L })
    val manager = ModelDownloadManager(client, importer, { 1_000_000_000L }, { 0L })

    val orderedFiles = listOf(
      "phonon/tokenizer.model",
      "phonon/config.yaml",
      "prompts/mina_fa.wav",
      "phonon/weights.safetensors",
    ).map { path ->
      val bytes = files.getValue(path)
      PlannedDownloadFile(path, bytes.size.toLong(), sha256Hex(bytes), null, DownloadFileCategory.PHONON)
    }
    val cillaPlan = ModelDownloadPlan("mehdi-hf/cilla-lite", "main", orderedFiles, emptyList(), ModelDownloadSelection())

    // Run 1: First 3 files complete & verify, then user cancels mid-stream during weights.safetensors
    var caughtCancel = false
    val job = launch {
      try {
        manager.downloadAndValidate(cillaPlan, null, modelsRoot)
      } catch (_: CancellationException) {
        caughtCancel = true
      }
    }
    startedWeightsStream.await()
    job.cancel()
    job.join()

    assertTrue(caughtCancel)
    assertTrue("Staging dirs must be deleted on cancel", modelsRoot.listFiles().orEmpty().none { it.name.startsWith(".staging_") })
    assertEquals(1, requestCountsByModel["mehdi-hf/cilla-lite::phonon/tokenizer.model"]?.get())
    assertEquals(1, requestCountsByModel["mehdi-hf/cilla-lite::phonon/config.yaml"]?.get())
    assertEquals(1, requestCountsByModel["mehdi-hf/cilla-lite::prompts/mina_fa.wav"]?.get())
    assertEquals(1, requestCountsByModel["mehdi-hf/cilla-lite::phonon/weights.safetensors"]?.get())

    // Run 2 for cilla-lite: previously verified 3 files are NOT re-downloaded; only weights.safetensors downloads
    holdWeightsInRun1.set(false)
    val restartProgress = mutableListOf<ModelDownloadProgress>()
    val restartResult = manager.downloadAndValidate(cillaPlan, null, modelsRoot) { restartProgress += it }
    assertTrue("Expected Success on restart, got $restartResult", restartResult is ModelDownloadResult.Success)
    assertEquals(1, requestCountsByModel["mehdi-hf/cilla-lite::phonon/tokenizer.model"]?.get())
    assertEquals(1, requestCountsByModel["mehdi-hf/cilla-lite::phonon/config.yaml"]?.get())
    assertEquals(1, requestCountsByModel["mehdi-hf/cilla-lite::prompts/mina_fa.wav"]?.get())
    assertEquals(2, requestCountsByModel["mehdi-hf/cilla-lite::phonon/weights.safetensors"]?.get())
    assertEquals(
      3,
      restartProgress.count { it.phaseLabel == ModelDownloadManager.VERIFIED_CACHE_HIT_PHASE_LABEL }
    )

    // Cross-model isolation + single-active-cache pruning: cancel cilla-lite again, then start other-org/other-tts
    holdWeightsInRun1.set(true)
    val secondStartedWeights = CompletableDeferred<Unit>()
    val server2 = startLocalServer { exchange ->
      val fullPath = exchange.requestURI.path
      val parts = fullPath.trimStart('/').split('/')
      val modelPrefix = "${parts[0]}/${parts[1]}"
      val rel = parts.drop(4).joinToString("/")
      val data = files[rel]
      if (data == null) {
        exchange.sendResponseHeaders(404, 0)
        exchange.close()
        return@startLocalServer
      }
      requestCountsByModel.computeIfAbsent("iso::$modelPrefix::$rel") { AtomicInteger(0) }.incrementAndGet()
      if (modelPrefix == "mehdi-hf/cilla-lite" && rel == "phonon/weights.safetensors" && holdWeightsInRun1.get()) {
        exchange.sendResponseHeaders(200, data.size.toLong())
        exchange.responseBody.use { out ->
          out.write(data, 0, 16)
          out.flush()
          secondStartedWeights.complete(Unit)
          runCatching { Thread.sleep(2_000) }
        }
        return@startLocalServer
      }
      exchange.responseHeaders.add("X-Linked-ETag", "\"${sha256Hex(data)}\"")
      exchange.sendResponseHeaders(200, data.size.toLong())
      exchange.responseBody.use { it.write(data) }
    }
    val client2 = HuggingFaceClient("http://127.0.0.1:${server2.address.port}", allowLoopbackForTests = true)
    val manager2 = ModelDownloadManager(client2, importer, { 1_000_000_000L }, { 0L })
    val job2 = launch {
      runCatching { manager2.downloadAndValidate(cillaPlan, null, modelsRoot) }
    }
    secondStartedWeights.await()
    job2.cancel()
    job2.join()

    val cillaCacheDir = ModelDownloadManager.resumeCacheDirFor(modelsRoot, "mehdi-hf/cilla-lite", "main")
    assertTrue("Expected cilla-lite resume cache to exist before switching model", cillaCacheDir.isDirectory)

    holdWeightsInRun1.set(false)
    val otherModelPlan = ModelDownloadPlan("other-org/other-tts", "main", orderedFiles, emptyList(), ModelDownloadSelection())
    val otherResult = manager2.downloadAndValidate(otherModelPlan, null, modelsRoot)
    assertTrue(otherResult is ModelDownloadResult.Success)
    assertFalse("Starting other-org/other-tts must prune cilla-lite resume cache", cillaCacheDir.exists())
    assertEquals(1, requestCountsByModel["iso::other-org/other-tts::phonon/tokenizer.model"]?.get())
    assertEquals(1, requestCountsByModel["iso::other-org/other-tts::phonon/config.yaml"]?.get())
    assertEquals(1, requestCountsByModel["iso::other-org/other-tts::prompts/mina_fa.wav"]?.get())
  }

  @Test
  fun `cancel salvages verified small files and partial large file to resume_cache and restarts via Range across sessions`() = runBlocking {
    val weightsBytes = buildSafetensorsBytes(
      totalSize = 2048,
      headerJson = """{"proj":{"dtype":"F16","shape":[2,2],"data_offsets":[0,8]}}""",
    )
    for (i in 200 until weightsBytes.size) {
      weightsBytes[i] = ((i * 31) and 0xFF).toByte()
    }
    val configBytes = "sample_rate: 24000\nvoice: mina\n".toByteArray(Charsets.UTF_8)
    val tokenizerBytes = byteArrayOf(11, 22, 33, 44, 55, 66)
    val wavBytes = buildRiffWavBytes()

    val files = mapOf(
      "phonon/config.yaml" to configBytes,
      "phonon/tokenizer.model" to tokenizerBytes,
      "prompts/mina_fa.wav" to wavBytes,
      "phonon/weights.safetensors" to weightsBytes,
    )

    val requestCounts = ConcurrentHashMap<String, AtomicInteger>()
    val observedRanges = CopyOnWriteArrayList<String?>()
    val holdWeightsInSession1 = AtomicBoolean(true)
    val streamedFirstChunk = CompletableDeferred<Unit>()
    val partialPrefixLen = 512

    val server = startLocalServer { exchange ->
      val rel = exchange.requestURI.path.removePrefix("/mehdi-hf/cilla-lite/resolve/rev-1/")
      val data = files[rel]
      if (data == null) {
        exchange.sendResponseHeaders(404, 0)
        exchange.close()
        return@startLocalServer
      }
      requestCounts.computeIfAbsent(rel) { AtomicInteger(0) }.incrementAndGet()

      if (rel == "phonon/weights.safetensors") {
        val range = exchange.requestHeaders.getFirst("Range")
        observedRanges.add(range)
        if (holdWeightsInSession1.get()) {
          exchange.sendResponseHeaders(200, data.size.toLong())
          exchange.responseBody.use { out ->
            out.write(data, 0, partialPrefixLen)
            out.flush()
            streamedFirstChunk.complete(Unit)
            runCatching { Thread.sleep(2_000) }
          }
          return@startLocalServer
        }
        val start = range?.removePrefix("bytes=")?.substringBefore('-')?.toIntOrNull() ?: 0
        val slice = data.copyOfRange(start, data.size)
        exchange.responseHeaders.add("Content-Range", "bytes $start-${data.size - 1}/${data.size}")
        exchange.responseHeaders.add("X-Linked-ETag", "\"${sha256Hex(data)}\"")
        exchange.sendResponseHeaders(if (start > 0) 206 else 200, slice.size.toLong())
        exchange.responseBody.use { it.write(slice) }
        return@startLocalServer
      }

      exchange.responseHeaders.add("X-Linked-ETag", "\"${sha256Hex(data)}\"")
      exchange.sendResponseHeaders(200, data.size.toLong())
      exchange.responseBody.use { it.write(data) }
    }

    val modelsRoot = tempFolder.newFolder("hf_cross_session_resume")
    val client = HuggingFaceClient("http://127.0.0.1:${server.address.port}", allowLoopbackForTests = true)
    val importer = ModelImporter(context, ModelPackageValidator(minWeightsSizeBytes = 256L), availableSpaceProvider = { 1_000_000_000L })
    val managerSession1 = ModelDownloadManager(client, importer, { 1_000_000_000L }, { 0L })

    val orderedFiles = listOf(
      "phonon/config.yaml",
      "phonon/tokenizer.model",
      "prompts/mina_fa.wav",
      "phonon/weights.safetensors",
    ).map { path ->
      val bytes = files.getValue(path)
      PlannedDownloadFile(path, bytes.size.toLong(), sha256Hex(bytes), null, DownloadFileCategory.PHONON)
    }
    val plan = ModelDownloadPlan("mehdi-hf/cilla-lite", "rev-1", orderedFiles, emptyList(), ModelDownloadSelection())

    // Session 1: Verified small files complete; large file streams 512 bytes then user cancels
    var cancelled = false
    val job = launch {
      try {
        managerSession1.downloadAndValidate(plan, "hf_secret_tok", modelsRoot)
      } catch (_: CancellationException) {
        cancelled = true
      }
    }
    streamedFirstChunk.await()
    job.cancel()
    job.join()

    assertTrue("Expected CancellationException", cancelled)
    assertTrue("Staging dir must be deleted after cancel", modelsRoot.listFiles().orEmpty().none { it.name.startsWith(".staging_") })

    val resumeDir = ModelDownloadManager.resumeCacheDirFor(modelsRoot, "mehdi-hf/cilla-lite", "rev-1")
    val manifestFile = File(resumeDir, ModelDownloadManager.RESUME_MANIFEST_FILE_NAME)
    assertTrue("Expected resume_manifest.json in .resume_cache", manifestFile.isFile)

    val manifestJson = org.json.JSONObject(manifestFile.readText(Charsets.UTF_8))
    assertEquals("mehdi-hf/cilla-lite", manifestJson.getString("repoId"))
    assertEquals("rev-1", manifestJson.getString("revision"))
    val entriesArray = manifestJson.getJSONArray("entries")
    val entryMap = (0 until entriesArray.length()).associate { idx ->
      val obj = entriesArray.getJSONObject(idx)
      obj.getString("relativePath") to obj
    }

    val configEntry = entryMap["phonon/config.yaml"]
    assertNotNull(configEntry)
    assertTrue(configEntry!!.getBoolean("verified"))
    assertEquals(configBytes.size.toLong(), configEntry.getLong("sizeBytes"))
    assertEquals(sha256Hex(configBytes), configEntry.getString("sha256"))
    assertTrue(File(resumeDir, "phonon/config.yaml").isFile)
    assertTrue(File(resumeDir, "prompts/mina_fa.wav").isFile)

    val weightsEntry = entryMap["phonon/weights.safetensors"]
    assertNotNull(weightsEntry)
    assertFalse("Partial weights must be recorded with verified = false", weightsEntry!!.getBoolean("verified"))
    val savedPartSize = weightsEntry.getLong("sizeBytes")
    assertTrue("Expected saved partial byte length in (0, 2048), got $savedPartSize", savedPartSize in partialPrefixLen.toLong() until weightsBytes.size.toLong())
    val cachedPartFile = File(resumeDir, "phonon/weights.safetensors.part")
    assertTrue("Expected .part file in .resume_cache", cachedPartFile.isFile)
    assertEquals(savedPartSize, cachedPartFile.length())

    // Session 2: New ModelDownloadManager instance restarts same plan -> 0 HTTP hits for small verified files, Range resume for weights
    holdWeightsInSession1.set(false)
    val managerSession2 = ModelDownloadManager(client, importer, { 1_000_000_000L }, { 0L })
    val session2Progress = mutableListOf<ModelDownloadProgress>()
    val result = managerSession2.downloadAndValidate(plan, "hf_secret_tok", modelsRoot) { session2Progress += it }

    assertTrue("Expected Success on cross-session resume, got $result", result is ModelDownloadResult.Success)
    assertEquals(1, requestCounts["phonon/config.yaml"]?.get())
    assertEquals(1, requestCounts["phonon/tokenizer.model"]?.get())
    assertEquals(1, requestCounts["prompts/mina_fa.wav"]?.get())
    assertEquals(2, requestCounts["phonon/weights.safetensors"]?.get())
    assertEquals("bytes=$savedPartSize-", observedRanges.last())
    assertEquals(3, session2Progress.count { it.phaseLabel == ModelDownloadManager.VERIFIED_CACHE_HIT_PHASE_LABEL })
    assertFalse("Resume cache directory must be removed after commit", resumeDir.exists())
    assertFalse("Root .resume_cache should be cleaned when empty", File(modelsRoot, ModelDownloadManager.RESUME_CACHE_ROOT_DIR).exists())
  }

  @Test
  fun `sha256 failure salvages only prior verified files, deletes failed part and staging, and preserves resume_cache on installed model delete`() = runBlocking {
    val configBytes = "sample_rate: 24000\n".toByteArray(Charsets.UTF_8)
    val wavBytes = buildRiffWavBytes()
    val weightsBytes = buildSafetensorsBytes(
      totalSize = 512,
      headerJson = """{"proj":{"dtype":"F16","shape":[2,2],"data_offsets":[0,8]}}""",
    )
    val wrongWeightsSha = "f".repeat(64)

    val files = mapOf(
      "phonon/config.yaml" to configBytes,
      "prompts/mina_fa.wav" to wavBytes,
      "phonon/weights.safetensors" to weightsBytes,
    )

    val server = startLocalServer { exchange ->
      val rel = exchange.requestURI.path.removePrefix("/mehdi-hf/cilla-lite/resolve/main/")
      val data = files[rel]
      if (data == null) {
        exchange.sendResponseHeaders(404, 0)
        exchange.close()
        return@startLocalServer
      }
      exchange.sendResponseHeaders(200, data.size.toLong())
      exchange.responseBody.use { it.write(data) }
    }

    val modelsRoot = tempFolder.newFolder("hf_sha_salvage_verified_only")
    val client = HuggingFaceClient("http://127.0.0.1:${server.address.port}", allowLoopbackForTests = true)
    val importer = ModelImporter(context, ModelPackageValidator(minWeightsSizeBytes = 128L), availableSpaceProvider = { 1_000_000_000L })
    val manager = ModelDownloadManager(client, importer, { 1_000_000_000L }, { 0L })

    val plan = ModelDownloadPlan(
      repoId = "mehdi-hf/cilla-lite",
      revision = "main",
      selectedFiles = listOf(
        PlannedDownloadFile("phonon/config.yaml", configBytes.size.toLong(), sha256Hex(configBytes), null, DownloadFileCategory.PHONON),
        PlannedDownloadFile("prompts/mina_fa.wav", wavBytes.size.toLong(), sha256Hex(wavBytes), null, DownloadFileCategory.PROMPTS_AUDIO),
        PlannedDownloadFile("phonon/weights.safetensors", weightsBytes.size.toLong(), wrongWeightsSha, null, DownloadFileCategory.PHONON),
      ),
      excludedFiles = emptyList(),
      selection = ModelDownloadSelection(),
    )

    val outcome = manager.downloadAndValidate(plan, null, modelsRoot)
    assertTrue("Expected Failure on SHA-256 mismatch, got $outcome", outcome is ModelDownloadResult.Failure)
    assertTrue((outcome as ModelDownloadResult.Failure).message.contains("SHA-256"))
    assertTrue("Staging dirs must be deleted", modelsRoot.listFiles().orEmpty().none { it.name.startsWith(".staging_") })

    val resumeDir = ModelDownloadManager.resumeCacheDirFor(modelsRoot, "mehdi-hf/cilla-lite", "main")
    val manifestFile = File(resumeDir, ModelDownloadManager.RESUME_MANIFEST_FILE_NAME)
    assertTrue("Prior verified files must be salvaged into resume_manifest.json", manifestFile.isFile)
    val manifestJson = org.json.JSONObject(manifestFile.readText(Charsets.UTF_8))
    val arr = manifestJson.getJSONArray("entries")
    assertEquals(2, arr.length())
    val paths = (0 until arr.length()).map { arr.getJSONObject(it).getString("relativePath") }.toSet()
    assertEquals(setOf("phonon/config.yaml", "prompts/mina_fa.wav"), paths)
    assertTrue(File(resumeDir, "phonon/config.yaml").isFile)
    assertTrue(File(resumeDir, "prompts/mina_fa.wav").isFile)
    assertFalse("Failed file must NOT be in resume cache", File(resumeDir, "phonon/weights.safetensors").exists())
    assertFalse("Failed .part must be deleted", File(resumeDir, "phonon/weights.safetensors.part").exists())

    // Deleting another installed model via TtsModelRepository must NOT touch .resume_cache
    val dummyInstalledDir = File(modelsRoot, "installed_dummy_id").apply { mkdirs() }
    File(dummyInstalledDir, "manifest.json").writeText("{}")
    val repo = TtsModelRepository(context, importer, modelsRoot) { 1_000_000_000L }
    repo.deleteModel("installed_dummy_id")
    assertTrue("Deleting an installed model must not touch .resume_cache", manifestFile.isFile)
  }

  @Test
  fun `starting download for another repo prunes previous repo resume cache`() = runBlocking {
    val modelsRoot = tempFolder.newFolder("hf_prune_other_repo_cache")
    val staleCacheDir = ModelDownloadManager.resumeCacheDirFor(modelsRoot, "repo-a/model-a", "main")
    staleCacheDir.mkdirs()
    File(staleCacheDir, ModelDownloadManager.RESUME_MANIFEST_FILE_NAME).writeText("""{"repoId":"repo-a/model-a","revision":"main","entries":[]}""")
    File(staleCacheDir, "phonon/weights.safetensors.part").apply {
      parentFile?.mkdirs()
      writeBytes(byteArrayOf(1, 2, 3, 4))
    }

    val server = startLocalServer { exchange ->
      exchange.sendResponseHeaders(404, 0)
      exchange.close()
    }
    val client = HuggingFaceClient("http://127.0.0.1:${server.address.port}", allowLoopbackForTests = true)
    val importer = ModelImporter(context, ModelPackageValidator(minWeightsSizeBytes = 128L), availableSpaceProvider = { 1_000_000_000L })
    val manager = ModelDownloadManager(client, importer, { 1_000_000_000L }, { 0L })

    val otherPlan = ModelDownloadPlan(
      repoId = "repo-b/model-b",
      revision = "v2",
      selectedFiles = listOf(
        PlannedDownloadFile("phonon/config.yaml", 10L, null, null, DownloadFileCategory.PHONON)
      ),
      excludedFiles = emptyList(),
      selection = ModelDownloadSelection(),
    )

    val outcome = manager.downloadAndValidate(otherPlan, null, modelsRoot)
    assertTrue(outcome is ModelDownloadResult.Failure)
    assertFalse("Previous repo resume cache must be pruned immediately when new repo download starts", staleCacheDir.exists())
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
