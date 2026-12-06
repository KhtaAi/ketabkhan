package com.ketabkhan.app.domain.tts

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.ketabkhan.app.data.model.ModelImporter
import com.ketabkhan.app.data.model.ModelPackageValidator
import com.ketabkhan.app.data.model.ModelRepositoryImportOutcome
import com.ketabkhan.app.data.model.TtsModelRepository
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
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
@Config(sdk = [36])
class UnavailableTtsEngineTest {

  @get:Rule
  val tempFolder = TemporaryFolder()

  private val context: Context
    get() = ApplicationProvider.getApplicationContext()

  @Test
  fun `reports missing model guidance when no model imported and model-ready message when imported`() = runBlocking {
    val modelsRoot = tempFolder.newFolder("engine_models_root")
    val importer = ModelImporter(
      context = context,
      validator = ModelPackageValidator(minWeightsSizeBytes = 128L),
      availableSpaceProvider = { 1_000_000_000L },
    )
    val repo = TtsModelRepository(
      context = context,
      importer = importer,
      modelsRootOverride = modelsRoot,
    )
    val engine = UnavailableTtsEngine(modelRepository = repo)

    // No model imported
    val beforeState = engine.checkAvailability()
    assertTrue(beforeState is TtsAvailability.Unavailable)
    val unavailableBefore = beforeState as TtsAvailability.Unavailable
    assertTrue(unavailableBefore.missingModel)
    assertTrue(unavailableBefore.reason.contains("مدل‌های صوتی"))
    assertFalse(engine.isModelPresent())
    assertTrue(engine.listAvailableVoices().isEmpty())

    // Import valid model into repository
    repo.acceptLicense()
    val zipBytes = createTestModelZip()
    val imported = repo.importFromZipStream(
      zipStreamProvider = { ByteArrayInputStream(zipBytes) },
      zipDisplayName = "cilla_persian_v1.zip",
      zipFileSizeBytes = zipBytes.size.toLong(),
    )
    assertTrue(imported is ModelRepositoryImportOutcome.Success)

    // Availability updates to model ready (still awaiting Phase 10 native runtime)
    val afterState = engine.checkAvailability()
    assertTrue(afterState is TtsAvailability.Unavailable)
    val unavailableAfter = afterState as TtsAvailability.Unavailable
    assertFalse(unavailableAfter.missingModel)
    assertEquals("cilla_persian_v1", unavailableAfter.activeModelName)
    assertEquals(2, unavailableAfter.voiceCount)
    assertTrue(unavailableAfter.reason.contains("آماده"))
    assertTrue(unavailableAfter.reason.contains("مرحلهٔ بعد"))
    assertTrue(engine.isModelPresent())

    val voices = engine.listAvailableVoices()
    assertEquals(2, voices.size)
    assertTrue(engine.selectVoice(voices[1].id))
    assertEquals(voices[1].id, engine.selectedVoice.value?.id)

    // Synthesis still fails gracefully without native engine
    val synthEvent = engine.synthesizeSentence("سلام دنیا").first()
    assertTrue(synthEvent is TtsSynthesisEvent.Failed)
  }

  private fun createTestModelZip(): ByteArray {
    val headerJson = """{"w":{"dtype":"F32","shape":[1],"data_offsets":[0,4]}}""".toByteArray(Charsets.UTF_8)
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
      zos.putNextEntry(ZipEntry("weights.safetensors")); zos.write(weights); zos.closeEntry()
      zos.putNextEntry(ZipEntry("tokenizer.model")); zos.write(byteArrayOf(1, 2, 3)); zos.closeEntry()
      zos.putNextEntry(ZipEntry("config.yaml")); zos.write("sample_rate: 24000\n".toByteArray()); zos.closeEntry()
      zos.putNextEntry(ZipEntry("voices/female_a.wav")); zos.write(wav); zos.closeEntry()
      zos.putNextEntry(ZipEntry("voices/male_b.wav")); zos.write(wav); zos.closeEntry()
    }
    return baos.toByteArray()
  }
}
