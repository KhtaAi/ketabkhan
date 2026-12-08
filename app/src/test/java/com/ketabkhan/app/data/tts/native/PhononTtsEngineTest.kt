package com.ketabkhan.app.data.tts.`native`

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.ketabkhan.app.data.model.ModelImporter
import com.ketabkhan.app.data.model.ModelManifest
import com.ketabkhan.app.data.model.ModelPackageValidator
import com.ketabkhan.app.data.model.ModelRepositoryImportOutcome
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
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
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
  ) : PhononNativeInterface {
    val dummyHandle: Pointer = Pointer.createConstant(0x1337L)
    val pttsNewCalls = mutableListOf<Triple<String, Int, String>>()
    val pttsFreeCalls = AtomicInteger(0)
    val setVoiceCalls = mutableListOf<String>()
    val setLanguageCalls = mutableListOf<String>()
    var pttsLastErrorMsg: String = "Language not in table"

    override fun pttsNew(dir: String, unit: Int, lang: String): Pointer? {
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
      val chunk1 = FloatArray(240) { 0.5f }
      val continue1 = onAudio(chunk1)
      if (!continue1) {
        return PhononSynthesisResult(frames = 1, samples = 240, ttfaMs = 15.0, totalMs = 20.0)
      }
      val chunk2 = FloatArray(240) { -0.5f }
      onAudio(chunk2)
      return PhononSynthesisResult(frames = 2, samples = 480, ttfaMs = 15.0, totalMs = 40.0)
    }

    override fun pttsVoices(handle: Pointer): List<String> = listOf("parisa", "cilla")

    override fun pttsSetVoice(handle: Pointer, name: String): Boolean {
      setVoiceCalls.add(name)
      return true
    }

    override fun pttsSetLanguage(handle: Pointer, lang: String): Boolean {
      setLanguageCalls.add(lang)
      return true
    }

    override fun pttsLanguages(handle: Pointer): List<String> = listOf("en", "none")

    override fun pttsSetTemperature(handle: Pointer, temperature: Float): Boolean = true

    override fun pttsSetSeed(handle: Pointer, seed: Long) {}

    override fun pttsLastError(handle: Pointer?): String? = pttsLastErrorMsg

    override fun pttsFree(handle: Pointer) {
      pttsFreeCalls.incrementAndGet()
    }
  }

  private fun buildValidModelZipBytes(): ByteArray {
    val entries = linkedMapOf<String, ByteArray>()
    val headerJson = """{"proj":{"dtype":"F16","shape":[2,2],"data_offsets":[0,8]}}"""
    entries["cilla_test_model/phonon/model/tts.safetensors"] = buildSafetensorsBytes(128, headerJson)
    entries["cilla_test_model/tokenizer.model"] = byteArrayOf(1, 2, 3, 4)
    entries["cilla_test_model/config.yaml"] = "model_type: phonon\n".toByteArray(Charsets.UTF_8)
    entries["cilla_test_model/voices/parisa.wav"] = buildRiffWavBytes()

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
  fun `ensureModelLoaded negotiates fa first and falls back to none gracefully`() = runBlocking {
    val modelsRoot = tempFolder.newFolder("models_root")
    val zipBytes = buildValidModelZipBytes()

    val importer = ModelImporter(
      context = context,
      validator = ModelPackageValidator(minWeightsSizeBytes = 64L),
      availableSpaceProvider = { 2_000_000_000L },
    )
    val repo = TtsModelRepository(context, importer, modelsRoot)
    repo.acceptLicense()
    val outcome = repo.importFromZipStream(
      zipStreamProvider = { ByteArrayInputStream(zipBytes) },
      zipDisplayName = "cilla.zip",
      zipFileSizeBytes = zipBytes.size.toLong(),
    )
    assertTrue("Import failed: $outcome", outcome is ModelRepositoryImportOutcome.Success)

    val fakeBinding = FakePhononNativeInterface(supportFaLanguage = false)
    PhononLibraryLocator.setTestBinding(fakeBinding)
    val engine = PhononTtsEngine(context, repo, bindingProvider = { fakeBinding })

    engine.setThreadCount(4)
    assertEquals(4, engine.configuredThreads)

    val events = engine.synthesizeSentence("سلام کتابخوان عزیز").toList()

    assertEquals(2, fakeBinding.pttsNewCalls.size)
    assertEquals("fa", fakeBinding.pttsNewCalls[0].third)
    assertEquals("none", fakeBinding.pttsNewCalls[1].third)

    assertEquals("none", engine.acceptedLanguageCode)
    assertTrue(engine.languageResolutionReason.orEmpty().contains("fa"))
    assertTrue(engine.languageResolutionReason.orEmpty().contains("none"))

    assertEquals(TtsAvailability.Ready, engine.engineState.value)

    val chunks = events.filterIsInstance<TtsSynthesisEvent.AudioChunk>()
    assertTrue(chunks.isNotEmpty())
    assertEquals(TTS_SAMPLE_RATE_HZ, chunks[0].chunk.sampleRateHz)
    assertTrue(chunks[0].chunk.pcm16Mono[0] > 10000)

    val completed = events.filterIsInstance<TtsSynthesisEvent.Completed>()
    assertEquals(1, completed.size)

    engine.release()
    assertEquals(1, fakeBinding.pttsFreeCalls.get())
  }

  @Test
  fun `ensureModelLoaded accepts fa directly when supported by upstream`() = runBlocking {
    val modelsRoot = tempFolder.newFolder("models_root_fa")
    val zipBytes = buildValidModelZipBytes()

    val importer = ModelImporter(
      context = context,
      validator = ModelPackageValidator(minWeightsSizeBytes = 64L),
      availableSpaceProvider = { 2_000_000_000L },
    )
    val repo = TtsModelRepository(context, importer, modelsRoot)
    repo.acceptLicense()
    val outcome = repo.importFromZipStream(
      zipStreamProvider = { ByteArrayInputStream(zipBytes) },
      zipDisplayName = "cilla.zip",
      zipFileSizeBytes = zipBytes.size.toLong(),
    )
    assertTrue("Import failed: $outcome", outcome is ModelRepositoryImportOutcome.Success)

    val fakeBinding = FakePhononNativeInterface(supportFaLanguage = true)
    PhononLibraryLocator.setTestBinding(fakeBinding)
    val engine = PhononTtsEngine(context, repo, bindingProvider = { fakeBinding })

    val events = engine.synthesizeSentence("سلام").toList()

    assertEquals(1, fakeBinding.pttsNewCalls.size)
    assertEquals("fa", fakeBinding.pttsNewCalls[0].third)
    assertEquals("fa", engine.acceptedLanguageCode)
    assertTrue(events.any { it is TtsSynthesisEvent.Completed })
  }

  @Test
  fun `ensureModelLoaded handles failure of both fa and none gracefully`() = runBlocking {
    val modelsRoot = tempFolder.newFolder("models_root_fail")
    val zipBytes = buildValidModelZipBytes()

    val importer = ModelImporter(
      context = context,
      validator = ModelPackageValidator(minWeightsSizeBytes = 64L),
      availableSpaceProvider = { 2_000_000_000L },
    )
    val repo = TtsModelRepository(context, importer, modelsRoot)
    repo.acceptLicense()
    val outcome = repo.importFromZipStream(
      zipStreamProvider = { ByteArrayInputStream(zipBytes) },
      zipDisplayName = "cilla.zip",
      zipFileSizeBytes = zipBytes.size.toLong(),
    )
    assertTrue("Import failed: $outcome", outcome is ModelRepositoryImportOutcome.Success)

    val fakeBinding = FakePhononNativeInterface(failAllLanguages = true)
    fakeBinding.pttsLastErrorMsg = "Corrupt checkpoint weights"
    PhononLibraryLocator.setTestBinding(fakeBinding)
    val engine = PhononTtsEngine(context, repo, bindingProvider = { fakeBinding })

    val events = engine.synthesizeSentence("سلام").toList()

    val failed = events.filterIsInstance<TtsSynthesisEvent.Failed>()
    assertEquals(1, failed.size)
    assertTrue(failed[0].message.contains("Corrupt checkpoint weights") || failed[0].message.contains("Phonon"))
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
  fun `voice selection sets active voice in native runtime`() = runBlocking {
    val modelsRoot = tempFolder.newFolder("models_root_voice")
    val zipBytes = buildValidModelZipBytes()

    val importer = ModelImporter(
      context = context,
      validator = ModelPackageValidator(minWeightsSizeBytes = 64L),
      availableSpaceProvider = { 2_000_000_000L },
    )
    val repo = TtsModelRepository(context, importer, modelsRoot)
    repo.acceptLicense()
    val outcome = repo.importFromZipStream(
      zipStreamProvider = { ByteArrayInputStream(zipBytes) },
      zipDisplayName = "cilla.zip",
      zipFileSizeBytes = zipBytes.size.toLong(),
    )
    assertTrue("Import failed: $outcome", outcome is ModelRepositoryImportOutcome.Success)

    val fakeBinding = FakePhononNativeInterface()
    PhononLibraryLocator.setTestBinding(fakeBinding)
    val engine = PhononTtsEngine(context, repo, bindingProvider = { fakeBinding })

    engine.synthesizeSentence("سلام").toList()

    val voices = engine.listAvailableVoices()
    assertTrue(voices.isNotEmpty())

    val parisa = voices.firstOrNull { it.id == "parisa" }
    assertNotNull(parisa)
    val selected = engine.selectVoice(parisa!!.id)
    assertTrue(selected)
    assertEquals(parisa, engine.selectedVoice.value)
    assertTrue(fakeBinding.setVoiceCalls.contains("parisa"))
  }
}
