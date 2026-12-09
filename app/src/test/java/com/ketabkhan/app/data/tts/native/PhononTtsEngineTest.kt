package com.ketabkhan.app.data.tts.`native`

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.ketabkhan.app.data.model.ModelImporter
import com.ketabkhan.app.data.model.ModelManifest
import com.ketabkhan.app.data.model.ModelManifestJson
import com.ketabkhan.app.data.model.ModelPackageValidator
import com.ketabkhan.app.data.model.ModelRepositoryImportOutcome
import com.ketabkhan.app.data.model.ModelVoiceAsset
import com.ketabkhan.app.data.model.TtsModelRepository
import com.ketabkhan.app.domain.tts.TTS_SAMPLE_RATE_HZ
import com.ketabkhan.app.domain.tts.TtsAvailability
import com.ketabkhan.app.domain.tts.TtsSynthesisEvent
import com.sun.jna.Pointer
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PhononTtsEngineTest {

  @get:Rule
  val tempFolder = TemporaryFolder()

  private val context: Context
    get() = ApplicationProvider.getApplicationContext()

  @Before
  fun setUp() {
    PhononLibraryLocator.reset()
  }

  @After
  fun tearDown() {
    PhononLibraryLocator.reset()
  }

  class FakePhononNativeInterface(
    var supportFaLanguage: Boolean = false,
    var failAllLanguages: Boolean = false,
    var failSynthesis: Boolean = false,
    var reportedVoices: List<String> = listOf("parisa", "voice1", "voice2"),
    var reportedLanguages: List<String> = listOf("en", "none"),
  ) : PhononNativeInterface {
    val dummyHandle: Pointer = Pointer.createConstant(0x1337L)
    val pttsNewCalls = mutableListOf<Triple<String, Int, String>>()
    val speakTextCalls = mutableListOf<String>()
    val pttsFreeCalls = AtomicInteger(0)
    val setVoiceCalls = mutableListOf<String>()
    val setLanguageCalls = mutableListOf<String>()
    var faErrorMsg: String = "fa unsupported by runtime"
    var noneErrorMsg: String = "Corrupt checkpoint weights"
    private var lastAttemptedLang: String = ""

    override fun pttsNew(dir: String, unit: Int, lang: String): Pointer? {
      lastAttemptedLang = lang
      pttsNewCalls.add(Triple(dir, unit, lang))
      if (failAllLanguages) return null
      if (lang == "fa" && !supportFaLanguage) {
        return null
      }
      return dummyHandle
    }

    override fun pttsSpeak(
      handle: Pointer,
      text: String,
      onAudio: (FloatArray) -> Boolean,
    ): PhononSynthesisResult {
      speakTextCalls.add(text)
      if (failSynthesis) {
        throw IllegalStateException("Synthesis kernel failed")
      }
      val chunk1 = FloatArray(240) { 0.5f }
      val continue1 = onAudio(chunk1)
      if (!continue1) {
        return PhononSynthesisResult(frames = 1, samples = 240, ttfaMs = 15.0, totalMs = 20.0)
      }
      val chunk2 = FloatArray(240) { -0.5f }
      onAudio(chunk2)
      return PhononSynthesisResult(frames = 2, samples = 480, ttfaMs = 15.0, totalMs = 40.0)
    }

    override fun pttsVoices(handle: Pointer): List<String> = reportedVoices

    override fun pttsSetVoice(handle: Pointer, name: String): Boolean {
      setVoiceCalls.add(name)
      return true
    }

    override fun pttsSetLanguage(handle: Pointer, lang: String): Boolean {
      setLanguageCalls.add(lang)
      return true
    }

    override fun pttsLanguages(handle: Pointer): List<String> = reportedLanguages

    override fun pttsSetTemperature(handle: Pointer, temperature: Float): Boolean = true

    override fun pttsSetSeed(handle: Pointer, seed: Long) {}

    override fun pttsLastError(handle: Pointer?): String? {
      return when (lastAttemptedLang) {
        "fa" -> faErrorMsg
        "none" -> noneErrorMsg
        else -> noneErrorMsg
      }
    }

    override fun pttsFree(handle: Pointer) {
      pttsFreeCalls.incrementAndGet()
    }
  }

  private fun buildValidPhononZipBytes(): ByteArray {
    val entries = linkedMapOf<String, ByteArray>()
    val headerJson = """{"proj":{"dtype":"F16","shape":[2,2],"data_offsets":[0,8]}}"""
    entries["cilla-mini/README.md"] = "# cilla-mini\n".toByteArray(Charsets.UTF_8)
    entries["cilla-mini/config.yaml"] = "model_type: cilla\n".toByteArray(Charsets.UTF_8)
    entries["cilla-mini/tokenizer.model"] = byteArrayOf(1, 2, 3, 4)
    entries["cilla-mini/phonon/model/config.json"] = """{"model_type":"phonon"}""".toByteArray(Charsets.UTF_8)
    entries["cilla-mini/phonon/model/tokenizer.json"] = """{"version":"1.0"}""".toByteArray(Charsets.UTF_8)
    entries["cilla-mini/phonon/model/tts.safetensors"] = buildSafetensorsBytes(128, headerJson)
    entries["cilla-mini/phonon/model/voices/parisa.wav"] = buildRiffWavBytes()
    entries["cilla-mini/phonon/model/voices/voice1.wav"] = buildRiffWavBytes()
    entries["cilla-mini/phonon/model/voices/voice2.wav"] = buildRiffWavBytes()

    val baos = ByteArrayOutputStream()
    ZipOutputStream(baos).use { zos ->
      for ((name, bytes) in entries) {
        zos.putNextEntry(ZipEntry(name))
        zos.write(bytes)
        zos.closeEntry()
      }
    }
    return baos.toByteArray()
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

  @Test
  fun `ensureModelLoaded passes resolved phonon_model directory not model root to pttsNew and negotiates fa to none cleanly`() = runBlocking {
    val modelsRoot = tempFolder.newFolder("models_root")
    val zipBytes = buildValidPhononZipBytes()

    val importer = ModelImporter(
      context = context,
      validator = ModelPackageValidator(minWeightsSizeBytes = 64L),
      availableSpaceProvider = { 2_000_000_000L },
    )
    val repo = TtsModelRepository(context, importer, modelsRoot)
    repo.acceptLicense()
    val outcome = repo.importFromZipStream(
      zipStreamProvider = { ByteArrayInputStream(zipBytes) },
      zipDisplayName = "cilla-mini.zip",
      zipFileSizeBytes = zipBytes.size.toLong(),
    )
    assertTrue("Import failed: $outcome", outcome is ModelRepositoryImportOutcome.Success)
    val manifest = (outcome as ModelRepositoryImportOutcome.Success).manifest
    assertEquals("phonon/model", manifest.checkpointRelativePath)

    val expectedCheckpointDir = File(manifest.rootDirPath, "package/phonon/model")
    val fakeBinding = FakePhononNativeInterface(supportFaLanguage = false)
    PhononLibraryLocator.setTestBinding(fakeBinding)
    val engine = PhononTtsEngine(context, repo, bindingProvider = { fakeBinding })

    engine.setThreadCount(4)
    assertEquals(4, engine.configuredThreads)

    val events = engine.synthesizeSentence("سلام کتابخوان عزیز").toList()

    assertEquals(2, fakeBinding.pttsNewCalls.size)
    assertEquals(expectedCheckpointDir.absolutePath, fakeBinding.pttsNewCalls[0].first)
    assertEquals(expectedCheckpointDir.absolutePath, fakeBinding.pttsNewCalls[1].first)
    assertEquals("fa", fakeBinding.pttsNewCalls[0].third)
    assertEquals("none", fakeBinding.pttsNewCalls[1].third)

    assertEquals("none", engine.acceptedLanguageCode)
    assertEquals("phonon/model", engine.resolvedCheckpointRelativePath)
    assertEquals(listOf("en", "none"), engine.declaredLanguages)
    assertTrue(engine.languageResolutionReason.orEmpty().contains("fa"))
    assertTrue(engine.languageResolutionReason.orEmpty().contains("none"))
    assertEquals(TtsAvailability.Ready, engine.engineState.value)

    val chunks = events.filterIsInstance<TtsSynthesisEvent.AudioChunk>()
    assertTrue(chunks.isNotEmpty())
    assertEquals(TTS_SAMPLE_RATE_HZ, chunks[0].chunk.sampleRateHz)
    assertNotNull(engine.modelLoadTimeMs)
    assertNotNull(engine.lastBenchmarkResult)

    engine.release()
    assertEquals(1, fakeBinding.pttsFreeCalls.get())
    assertNull(engine.lastBenchmarkResult)
    assertNull(engine.modelLoadTimeMs)
  }

  @Test
  fun `legacy manifest missing checkpointRelativePath resolves phonon_model and persists without re-download`() = runBlocking {
    val modelsRoot = tempFolder.newFolder("models_root_legacy")
    val modelDir = File(modelsRoot, "legacy-id").apply { mkdirs() }
    val packageDir = File(modelDir, "package").apply { mkdirs() }
    val checkpointDir = File(packageDir, "phonon/model").apply { mkdirs() }
    File(checkpointDir, "config.json").writeText("""{"model_type":"phonon"}""", Charsets.UTF_8)
    File(checkpointDir, "tokenizer.json").writeText("""{"version":"1.0"}""", Charsets.UTF_8)
    File(checkpointDir, "tts.safetensors").writeBytes(
      buildSafetensorsBytes(128, """{"proj":{"dtype":"F16","shape":[2,2],"data_offsets":[0,8]}}""")
    )
    val voicesDir = File(checkpointDir, "voices").apply { mkdirs() }
    File(voicesDir, "parisa.wav").writeBytes(buildRiffWavBytes())
    File(voicesDir, "voice1.wav").writeBytes(buildRiffWavBytes())

    val legacyManifest = ModelManifest(
      id = "legacy-id",
      displayName = "cilla-mini",
      rootDirPath = modelDir.absolutePath,
      weightsRelativePath = "phonon/model/tts.safetensors",
      tokenizerRelativePath = "phonon/model/tokenizer.json",
      configRelativePath = "phonon/model/config.json",
      phononRelativePath = "phonon",
      checkpointRelativePath = null, // pre-Phase-13 manifest
      totalSizeBytes = 1024L,
      voices = listOf(
        ModelVoiceAsset("voice_1", "voice_1", "phonon/model/voices/parisa.wav", 44L),
        ModelVoiceAsset("voice_2", "voice_2", "phonon/model/voices/voice1.wav", 44L),
      ),
      importedAtMillis = 1_700_000_000_000L,
    )
    File(modelDir, "manifest.json").writeText(ModelManifestJson.toJson(legacyManifest).toString(2), Charsets.UTF_8)
    File(modelsRoot, "models_index.json").writeText(
      """{"activeModelId":"legacy-id","licenseAccepted":true,"models":[${ModelManifestJson.toJson(legacyManifest)}]}""",
      Charsets.UTF_8,
    )

    val repo = TtsModelRepository(context, ModelImporter(context), modelsRoot)
    val fakeBinding = FakePhononNativeInterface(supportFaLanguage = false, reportedVoices = listOf("parisa", "voice1"))
    PhononLibraryLocator.setTestBinding(fakeBinding)
    val engine = PhononTtsEngine(context, repo, bindingProvider = { fakeBinding })

    val events = engine.synthesizeSentence("سلام").toList()
    assertTrue(events.any { it is TtsSynthesisEvent.Completed })
    assertEquals(checkpointDir.absolutePath, fakeBinding.pttsNewCalls[0].first)
    assertEquals("phonon/model", repo.activeModel.value?.checkpointRelativePath)
    assertEquals(listOf("parisa", "voice1"), engine.listAvailableVoices().map { it.id })
  }

  @Test
  fun `ensureModelLoaded accepts fa directly when supported by upstream`() = runBlocking {
    val modelsRoot = tempFolder.newFolder("models_root_fa")
    val zipBytes = buildValidPhononZipBytes()

    val importer = ModelImporter(
      context = context,
      validator = ModelPackageValidator(minWeightsSizeBytes = 64L),
      availableSpaceProvider = { 2_000_000_000L },
    )
    val repo = TtsModelRepository(context, importer, modelsRoot)
    repo.acceptLicense()
    val outcome = repo.importFromZipStream(
      zipStreamProvider = { ByteArrayInputStream(zipBytes) },
      zipDisplayName = "cilla-mini.zip",
      zipFileSizeBytes = zipBytes.size.toLong(),
    )
    assertTrue("Import failed: $outcome", outcome is ModelRepositoryImportOutcome.Success)

    val fakeBinding = FakePhononNativeInterface(supportFaLanguage = true, reportedLanguages = listOf("fa", "en", "none"))
    PhononLibraryLocator.setTestBinding(fakeBinding)
    val engine = PhononTtsEngine(context, repo, bindingProvider = { fakeBinding })

    val events = engine.synthesizeSentence("سلام").toList()

    assertEquals(1, fakeBinding.pttsNewCalls.size)
    assertEquals("fa", fakeBinding.pttsNewCalls[0].third)
    assertEquals("fa", engine.acceptedLanguageCode)
    assertEquals(listOf("fa", "en", "none"), engine.declaredLanguages)
    assertTrue(events.any { it is TtsSynthesisEvent.Completed })
  }

  @Test
  fun `failure of both fa and none surfaces only none error, relative checkpoint path, guidance, and no private paths`() = runBlocking {
    val modelsRoot = tempFolder.newFolder("models_root_fail")
    val zipBytes = buildValidPhononZipBytes()

    val importer = ModelImporter(
      context = context,
      validator = ModelPackageValidator(minWeightsSizeBytes = 64L),
      availableSpaceProvider = { 2_000_000_000L },
    )
    val repo = TtsModelRepository(context, importer, modelsRoot)
    repo.acceptLicense()
    val outcome = repo.importFromZipStream(
      zipStreamProvider = { ByteArrayInputStream(zipBytes) },
      zipDisplayName = "cilla-mini.zip",
      zipFileSizeBytes = zipBytes.size.toLong(),
    )
    assertTrue("Import failed: $outcome", outcome is ModelRepositoryImportOutcome.Success)

    val fakeBinding = FakePhononNativeInterface(failAllLanguages = true).apply {
      faErrorMsg = "FA_ATTEMPT_INTERNAL_ERROR"
      noneErrorMsg = "Corrupt weights at ${tempFolder.root.absolutePath}/phonon/model/tts.safetensors"
    }
    PhononLibraryLocator.setTestBinding(fakeBinding)
    val engine = PhononTtsEngine(context, repo, bindingProvider = { fakeBinding })

    val events = engine.synthesizeSentence("سلام").toList()

    val failed = events.filterIsInstance<TtsSynthesisEvent.Failed>()
    assertEquals(1, failed.size)
    val msg = failed[0].message
    assertFalse("Must never leak fa first-attempt error", msg.contains("FA_ATTEMPT_INTERNAL_ERROR"))
    assertTrue("Must contain native error from none attempt", msg.contains("Corrupt weights"))
    assertTrue("Must contain relative checkpoint path", msg.contains("phonon/model"))
    assertTrue("Must include actionable guidance", msg.contains("ساختار بسته") || msg.contains("دوباره وارد"))
    assertFalse("Must never expose temp absolute path", msg.contains(tempFolder.root.absolutePath))
    assertNull(engine.lastBenchmarkResult)
    assertNull(engine.modelLoadTimeMs)
  }

  @Test
  fun `voices use exact native IDs from pttsVoices with no synthetic voice_1 names and default to first real voice`() = runBlocking {
    val modelsRoot = tempFolder.newFolder("models_root_voice")
    val zipBytes = buildValidPhononZipBytes()

    val importer = ModelImporter(
      context = context,
      validator = ModelPackageValidator(minWeightsSizeBytes = 64L),
      availableSpaceProvider = { 2_000_000_000L },
    )
    val repo = TtsModelRepository(context, importer, modelsRoot)
    repo.acceptLicense()
    val outcome = repo.importFromZipStream(
      zipStreamProvider = { ByteArrayInputStream(zipBytes) },
      zipDisplayName = "cilla-mini.zip",
      zipFileSizeBytes = zipBytes.size.toLong(),
    )
    assertTrue("Import failed: $outcome", outcome is ModelRepositoryImportOutcome.Success)

    val fakeBinding = FakePhononNativeInterface(reportedVoices = listOf("parisa", "voice1", "voice2"))
    PhononLibraryLocator.setTestBinding(fakeBinding)
    val engine = PhononTtsEngine(context, repo, bindingProvider = { fakeBinding })

    engine.synthesizeSentence("سلام").toList()

    val voices = engine.listAvailableVoices()
    assertEquals(listOf("parisa", "voice1", "voice2"), voices.map { it.id })
    assertFalse(voices.any { it.id.startsWith("voice_") })
    assertEquals("parisa", engine.selectedVoice.value?.id)

    assertTrue(engine.selectVoice("voice1"))
    assertEquals("voice1", engine.selectedVoice.value?.id)
    assertTrue(fakeBinding.setVoiceCalls.contains("voice1"))
  }

  @Test
  fun `failed synthesis leaves lastBenchmarkResult null`() = runBlocking {
    val modelsRoot = tempFolder.newFolder("models_root_synth_fail")
    val zipBytes = buildValidPhononZipBytes()

    val importer = ModelImporter(
      context = context,
      validator = ModelPackageValidator(minWeightsSizeBytes = 64L),
      availableSpaceProvider = { 2_000_000_000L },
    )
    val repo = TtsModelRepository(context, importer, modelsRoot)
    repo.acceptLicense()
    repo.importFromZipStream(
      zipStreamProvider = { ByteArrayInputStream(zipBytes) },
      zipDisplayName = "cilla-mini.zip",
      zipFileSizeBytes = zipBytes.size.toLong(),
    )

    val fakeBinding = FakePhononNativeInterface(failSynthesis = true)
    PhononLibraryLocator.setTestBinding(fakeBinding)
    val engine = PhononTtsEngine(context, repo, bindingProvider = { fakeBinding })

    val events = engine.synthesizeSentence("سلام").toList()
    assertTrue(events.any { it is TtsSynthesisEvent.Failed })
    assertNull(engine.lastBenchmarkResult)
  }

  @Test
  fun `synthesizeSentence handles empty sentence immediately without native call`() = runBlocking {
    val modelsRoot = tempFolder.newFolder("models_root_empty")
    val importer = ModelImporter(
      context = context,
      validator = ModelPackageValidator(minWeightsSizeBytes = 64L),
      availableSpaceProvider = { 2_000_000_000L },
    )
    val repo = TtsModelRepository(context, importer, modelsRoot)

    val fakeBinding = FakePhononNativeInterface()
    PhononLibraryLocator.setTestBinding(fakeBinding)
    val engine = PhononTtsEngine(context, repo, bindingProvider = { fakeBinding })

    val events = engine.synthesizeSentence("   ").toList()
    assertEquals(1, events.size)
    assertTrue(events[0] is TtsSynthesisEvent.Completed)
    assertEquals(0, fakeBinding.pttsNewCalls.size)
  }

  @Test
  fun `official cilla-mini zip with safetensors-only voices imports, preloads exact voice IDs, passes package_phonon_model to pttsNew, and migrates legacy manifest`() = runBlocking {
    val modelsRoot = tempFolder.newFolder("models_root_cilla_official")
    val headerJson = """{"proj":{"dtype":"F16","shape":[2,2],"data_offsets":[0,8]}}"""
    val entries = linkedMapOf<String, ByteArray>()
    // Official HuggingFace root entries
    entries["cilla-mini/config.yaml"] = "model_type: cilla\n".toByteArray(Charsets.UTF_8)
    entries["cilla-mini/tokenizer.model"] = byteArrayOf(1, 2, 3, 4)
    entries["cilla-mini/model.safetensors"] = buildSafetensorsBytes(128, headerJson)
    entries["cilla-mini/prompts/parisa.wav"] = buildRiffWavBytes()
    entries["cilla-mini/samples/sample.wav"] = buildRiffWavBytes()
    entries["cilla-mini/infer.py"] = "print('ok')\n".toByteArray(Charsets.UTF_8)
    // Official phonon/model checkpoint with voices/*.safetensors ONLY (no wav inside phonon/model)
    entries["cilla-mini/phonon/model/config.json"] = """{"model_type":"phonon"}""".toByteArray(Charsets.UTF_8)
    entries["cilla-mini/phonon/model/model.safetensors"] = buildSafetensorsBytes(128, headerJson)
    entries["cilla-mini/phonon/model/tokenizer.json"] = """{"version":"1.0"}""".toByteArray(Charsets.UTF_8)
    entries["cilla-mini/phonon/model/voices/parisa.safetensors"] = byteArrayOf(10, 11, 12, 13)
    entries["cilla-mini/phonon/model/voices/voice1.safetensors"] = byteArrayOf(14, 15, 16, 17)
    entries["cilla-mini/phonon/model/voices/voice2.safetensors"] = byteArrayOf(18, 19, 20, 21)

    val zipBytes = ByteArrayOutputStream().apply {
      ZipOutputStream(this).use { zos ->
        for ((name, bytes) in entries) {
          zos.putNextEntry(ZipEntry(name))
          zos.write(bytes)
          zos.closeEntry()
        }
      }
    }.toByteArray()

    val importer = ModelImporter(
      context = context,
      validator = ModelPackageValidator(minWeightsSizeBytes = 64L),
      availableSpaceProvider = { 2_000_000_000L },
    )
    val repo = TtsModelRepository(context, importer, modelsRoot)
    repo.acceptLicense()
    val outcome = repo.importFromZipStream(
      zipStreamProvider = { ByteArrayInputStream(zipBytes) },
      zipDisplayName = "cilla-mini.zip",
      zipFileSizeBytes = zipBytes.size.toLong(),
    )
    assertTrue("Import failed: $outcome", outcome is ModelRepositoryImportOutcome.Success)
    val manifest = (outcome as ModelRepositoryImportOutcome.Success).manifest
    assertEquals("phonon/model", manifest.checkpointRelativePath)

    val expectedCheckpointDir = File(manifest.rootDirPath, "package/phonon/model")
    val fakeBinding = FakePhononNativeInterface(
      supportFaLanguage = false,
      reportedVoices = listOf("parisa", "voice1", "voice2"),
    )
    PhononLibraryLocator.setTestBinding(fakeBinding)
    val engine = PhononTtsEngine(context, repo, bindingProvider = { fakeBinding })

    // Preload voice listing (before synthesizeSentence creates a native handle)
    val preloadedVoices = engine.listAvailableVoices()
    assertEquals(listOf("parisa", "voice1", "voice2"), preloadedVoices.map { it.id })
    assertFalse(preloadedVoices.any { it.id.startsWith("voice_") })

    val events = engine.synthesizeSentence("سلام دنیا").toList()
    assertTrue(events.any { it is TtsSynthesisEvent.Completed })
    assertEquals(expectedCheckpointDir.absolutePath, fakeBinding.pttsNewCalls[0].first)
    engine.release()

    // Verify legacy manifest missing checkpointRelativePath migrates to "phonon/model" on load without re-download
    val legacyManifest = manifest.copy(checkpointRelativePath = null)
    val perModelManifestFile = File(manifest.rootDirPath, "manifest.json")
    perModelManifestFile.writeText(ModelManifestJson.toJson(legacyManifest).toString(2), Charsets.UTF_8)
    File(modelsRoot, "models_index.json").writeText(
      """{"activeModelId":"${legacyManifest.id}","licenseAccepted":true,"models":[${ModelManifestJson.toJson(legacyManifest)}]}""",
      Charsets.UTF_8,
    )

    val migratedRepo = TtsModelRepository(context, importer, modelsRoot)
    val legacyBinding = FakePhononNativeInterface(supportFaLanguage = false)
    val migratedEngine = PhononTtsEngine(context, migratedRepo, bindingProvider = { legacyBinding })

    val legacyEvents = migratedEngine.synthesizeSentence("سلام").toList()
    assertTrue(legacyEvents.any { it is TtsSynthesisEvent.Completed })
    assertEquals(expectedCheckpointDir.absolutePath, legacyBinding.pttsNewCalls[0].first)
    assertEquals("phonon/model", migratedRepo.activeModel.value?.checkpointRelativePath)
    val persistedJson = JSONObject(perModelManifestFile.readText(Charsets.UTF_8))
    assertEquals("phonon/model", persistedJson.optString("checkpointRelativePath"))
  }

  @Test
  fun `synthesizeSentence normalizes digits, punctuation, hamza, and ZWNJ at native boundary only without touching manifest or invoking native on punctuation-only input`() = runBlocking {
    val modelsRoot = tempFolder.newFolder("models_root_speech_norm")
    val zipBytes = buildValidPhononZipBytes()

    val importer = ModelImporter(
      context = context,
      validator = ModelPackageValidator(minWeightsSizeBytes = 64L),
      availableSpaceProvider = { 2_000_000_000L },
    )
    val repo = TtsModelRepository(context, importer, modelsRoot)
    repo.acceptLicense()
    val outcome = repo.importFromZipStream(
      zipStreamProvider = { ByteArrayInputStream(zipBytes) },
      zipDisplayName = "cilla-mini.zip",
      zipFileSizeBytes = zipBytes.size.toLong(),
    )
    assertTrue("Import failed: $outcome", outcome is ModelRepositoryImportOutcome.Success)
    val originalManifest = (outcome as ModelRepositoryImportOutcome.Success).manifest

    val fakeBinding = FakePhononNativeInterface(supportFaLanguage = false)
    PhononLibraryLocator.setTestBinding(fakeBinding)
    val engine = PhononTtsEngine(context, repo, bindingProvider = { fakeBinding })

    // Punctuation-only sentence must emit Completed with zero native calls
    val punctOnlyEvents = engine.synthesizeSentence("«...،؛()!»").toList()
    assertEquals(1, punctOnlyEvents.size)
    assertTrue(punctOnlyEvents[0] is TtsSynthesisEvent.Completed)
    assertEquals(0, fakeBinding.pttsNewCalls.size)
    assertEquals(0, fakeBinding.speakTextCalls.size)

    // Realistic Persian sentence with digits, punctuation, percent, hamza, and ZWNJ
    val rawDisplaySentence = "در سال ۱۲۹۹، رضاخان (۶۰٪) به «تهران» رفت؛ صفحهٔ ۱۵‌مین..."
    val events = engine.synthesizeSentence(rawDisplaySentence).toList()
    assertTrue(events.any { it is TtsSynthesisEvent.Completed })

    assertEquals(
      listOf(
        "در سال هزار و دویست و نود و نه",
        "رضاخان شصت درصد به تهران رفت",
        "صفحهی پانزدهمین",
      ),
      fakeBinding.speakTextCalls,
    )
    val audioChunks = events.filterIsInstance<TtsSynthesisEvent.AudioChunk>().map { it.chunk }
    val expectedSilenceSamples = (150L * TTS_SAMPLE_RATE_HZ / 1000L).toInt()
    val silenceChunks = audioChunks.filter { chunk ->
      chunk.pcm16Mono.size == expectedSilenceSamples && chunk.pcm16Mono.all { it == 0.toShort() }
    }
    assertEquals(2, silenceChunks.size)

    val combinedSpoken = fakeBinding.speakTextCalls.joinToString(" ")
    assertFalse(combinedSpoken.any { it in '0'..'9' || it in '۰'..'۹' || it in '٠'..'٩' })
    assertFalse(combinedSpoken.contains('\u200C'))
    assertFalse(combinedSpoken.contains('،'))
    assertFalse(combinedSpoken.contains('«'))
    assertFalse(combinedSpoken.contains('٪'))

    // Manifest metadata stays completely untouched
    assertEquals(originalManifest.displayName, repo.activeModel.value?.displayName)
    assertEquals(originalManifest.checkpointRelativePath, repo.activeModel.value?.checkpointRelativePath)
  }

  @Test
  fun `synthesizeSentence splits pauses into separate pttsSpeak calls, inserts exact silence chunks, strips mirrored refs, and aggregates real benchmarks`() = runBlocking {
    val modelsRoot = tempFolder.newFolder("models_root_phase18_segments")
    val zipBytes = buildValidPhononZipBytes()

    val importer = ModelImporter(
      context = context,
      validator = ModelPackageValidator(minWeightsSizeBytes = 64L),
      availableSpaceProvider = { 2_000_000_000L },
    )
    val repo = TtsModelRepository(context, importer, modelsRoot)
    repo.acceptLicense()
    val outcome = repo.importFromZipStream(
      zipStreamProvider = { ByteArrayInputStream(zipBytes) },
      zipDisplayName = "cilla-mini.zip",
      zipFileSizeBytes = zipBytes.size.toLong(),
    )
    assertTrue("Import failed: $outcome", outcome is ModelRepositoryImportOutcome.Success)

    val fakeBinding = FakePhononNativeInterface(supportFaLanguage = false)
    PhononLibraryLocator.setTestBinding(fakeBinding)
    val engine = PhononTtsEngine(context, repo, bindingProvider = { fakeBinding })

    val sample = "در بسیاری از داستان های اساطیری و تاریخی، قهرمانان - موسی و عیسی تا کوروش و گیلگمش- حکایت و روایتی از [11[ تجربه نزدیگ به مرگ"
    val events = engine.synthesizeSentence(sample).toList()
    assertTrue(events.any { it is TtsSynthesisEvent.Completed })

    // Verify 4 pttsSpeak calls with clean spoken Persian text and no "یازده" or brackets
    assertEquals(
      listOf(
        "در بسیاری از داستان های اساطیری و تاریخی",
        "قهرمانان",
        "موسی و عیسی تا کوروش و گیلگمش",
        "حکایت و روایتی از تجربه نزدیگ به مرگ",
      ),
      fakeBinding.speakTextCalls,
    )
    assertFalse(fakeBinding.speakTextCalls.joinToString(" ").contains("یازده"))

    // Verify exact ordering: [speech1 (2 chunks), silence 150ms, speech2 (2 chunks), silence 250ms, speech3 (2 chunks), silence 250ms, speech4 (2 chunks)]
    val chunks = events.filterIsInstance<TtsSynthesisEvent.AudioChunk>().map { it.chunk }
    assertEquals(11, chunks.size)
    val silence150Samples = (150L * TTS_SAMPLE_RATE_HZ / 1000L).toInt()
    val silence250Samples = (250L * TTS_SAMPLE_RATE_HZ / 1000L).toInt()
    assertEquals(silence150Samples, chunks[2].pcm16Mono.size)
    assertTrue(chunks[2].pcm16Mono.all { it == 0.toShort() })
    assertEquals(silence250Samples, chunks[5].pcm16Mono.size)
    assertTrue(chunks[5].pcm16Mono.all { it == 0.toShort() })
    assertEquals(silence250Samples, chunks[8].pcm16Mono.size)
    assertTrue(chunks[8].pcm16Mono.all { it == 0.toShort() })

    // Verify authentic benchmark aggregation across the 4 native calls
    val bench = engine.lastBenchmarkResult
    assertNotNull(bench)
    assertEquals(8, bench!!.frames)
    assertEquals(1920L, bench.samples)
    assertEquals(15.0, bench.ttfaMs, 0.01)
    assertEquals(160.0, bench.totalMs, 0.01)

    // Verify punctuation/reference-only input produces Completed with zero native calls
    fakeBinding.speakTextCalls.clear()
    val refOnlyEvents = engine.synthesizeSentence("[11[ ... — ،").toList()
    assertEquals(1, refOnlyEvents.size)
    assertTrue(refOnlyEvents[0] is TtsSynthesisEvent.Completed)
    assertEquals(0, fakeBinding.speakTextCalls.size)
  }
}
