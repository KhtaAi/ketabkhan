package com.ketabkhan.app.data.model

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.runBlocking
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
class ModelImporterAndRepositoryRobolectricTest {

  @get:Rule
  val tempFolder = TemporaryFolder()

  private val context: Context
    get() = ApplicationProvider.getApplicationContext()

  @Test
  fun `zip importer blocks zip-slip path traversal and cleans staging files`() = runBlocking {
    val modelsRoot = tempFolder.newFolder("models_zipslip")
    val zipBytes = buildZipBytes(
      mapOf(
        "../outside_evil.txt" to "pwned".toByteArray(),
        "config.yaml" to "sample_rate: 24000\n".toByteArray(),
      )
    )

    val validator = ModelPackageValidator(minWeightsSizeBytes = 128L)
    val importer = ModelImporter(
      context = context,
      validator = validator,
      availableSpaceProvider = { 1_000_000_000L },
    )
    val repo = TtsModelRepository(
      context = context,
      importer = importer,
      modelsRootOverride = modelsRoot,
    )
    repo.acceptLicense()

    val outcome = repo.importFromZipStream(
      zipStreamProvider = { ByteArrayInputStream(zipBytes) },
      zipDisplayName = "malicious.zip",
      zipFileSizeBytes = zipBytes.size.toLong(),
    )

    assertTrue(outcome is ModelRepositoryImportOutcome.Failure)
    val failure = outcome as ModelRepositoryImportOutcome.Failure
    assertTrue(failure.message.contains("Zip-Slip") || failure.message.contains("ناامن"))
    assertFalse(File(modelsRoot.parentFile, "outside_evil.txt").exists())
    val leftovers = modelsRoot.listFiles().orEmpty().filter { it.name.startsWith(".staging_") }
    assertTrue("Staging directories should be cleaned up", leftovers.isEmpty())
    assertTrue(repo.models.value.isEmpty())
  }

  @Test
  fun `zip importer fails cleanly when available free space is insufficient`() = runBlocking {
    val modelsRoot = tempFolder.newFolder("models_low_space")
    val zipBytes = buildValidModelZipBytes(weightsBytes = 256L)

    val importer = ModelImporter(
      context = context,
      validator = ModelPackageValidator(minWeightsSizeBytes = 128L),
      availableSpaceProvider = { 1024L },
    )
    val repo = TtsModelRepository(
      context = context,
      importer = importer,
      modelsRootOverride = modelsRoot,
    )
    repo.acceptLicense()

    val outcome = repo.importFromZipStream(
      zipStreamProvider = { ByteArrayInputStream(zipBytes) },
      zipDisplayName = "valid_model.zip",
      zipFileSizeBytes = zipBytes.size.toLong(),
    )

    assertTrue(outcome is ModelRepositoryImportOutcome.Failure)
    val failure = outcome as ModelRepositoryImportOutcome.Failure
    assertTrue(failure.message.contains("فضای خالی"))
    assertTrue(repo.models.value.isEmpty())
  }

  @Test
  fun `repository enforces license gate before import, persists manifest, switches active model, and deletes completely`() = runBlocking {
    val modelsRoot = tempFolder.newFolder("models_repo_lifecycle")
    val importer = ModelImporter(
      context = context,
      validator = ModelPackageValidator(minWeightsSizeBytes = 256L),
      availableSpaceProvider = { 2_000_000_000L },
    )
    val repo = TtsModelRepository(
      context = context,
      importer = importer,
      modelsRootOverride = modelsRoot,
    )

    val zipOne = buildValidModelZipBytes(
      rootFolder = "cilla_fa_alpha",
      voiceNames = listOf("sara.wav", "nima.wav"),
      weightsBytes = 512L,
    )
    val zipTwo = buildValidModelZipBytes(
      rootFolder = "phonon",
      voiceNames = listOf("dariush.wav"),
      weightsBytes = 640L,
    )

    // 1. Blocked until license accepted
    val blockedOutcome = repo.importFromZipStream(
      zipStreamProvider = { ByteArrayInputStream(zipOne) },
      zipDisplayName = "cilla_alpha.zip",
      zipFileSizeBytes = zipOne.size.toLong(),
    )
    assertTrue(blockedOutcome is ModelRepositoryImportOutcome.Failure)
    assertTrue((blockedOutcome as ModelRepositoryImportOutcome.Failure).message.contains("لایسنس"))

    // 2. Accept license and import both models
    repo.acceptLicense()
    assertTrue(repo.isLicenseAccepted.value)

    val outcome1 = repo.importFromZipStream(
      zipStreamProvider = { ByteArrayInputStream(zipOne) },
      zipDisplayName = "cilla_alpha.zip",
      zipFileSizeBytes = zipOne.size.toLong(),
    )
    assertTrue(outcome1 is ModelRepositoryImportOutcome.Success)
    val manifest1 = (outcome1 as ModelRepositoryImportOutcome.Success).manifest
    assertEquals("cilla_fa_alpha", manifest1.displayName)
    assertEquals(2, manifest1.voices.size)
    assertTrue(File(manifest1.rootDirPath, "manifest.json").isFile)

    val outcome2 = repo.importFromZipStream(
      zipStreamProvider = { ByteArrayInputStream(zipTwo) },
      zipDisplayName = "pocket_phonon.zip",
      zipFileSizeBytes = zipTwo.size.toLong(),
    )
    assertTrue(outcome2 is ModelRepositoryImportOutcome.Success)
    val manifest2 = (outcome2 as ModelRepositoryImportOutcome.Success).manifest
    assertEquals("pocket_phonon", manifest2.displayName)
    assertEquals("phonon", manifest2.phononRelativePath)
    assertEquals(1, manifest2.voices.size)

    // 3. Switch active model to second model and verify persistence on reload
    assertTrue(repo.selectActiveModel(manifest2.id))
    assertEquals(manifest2.id, repo.activeModelId.value)

    val reloadedRepo = TtsModelRepository(
      context = context,
      importer = importer,
      modelsRootOverride = modelsRoot,
    )
    reloadedRepo.loadModels()
    assertTrue(reloadedRepo.isLicenseAccepted.value)
    assertEquals(2, reloadedRepo.models.value.size)
    assertEquals(manifest2.id, reloadedRepo.activeModelId.value)
    assertEquals(manifest2.displayName, reloadedRepo.activeModel.value?.displayName)

    // 4. Delete active model -> directory and manifest removed completely, active falls back cleanly
    val deletedDir = File(manifest2.rootDirPath)
    assertTrue(deletedDir.exists())
    reloadedRepo.deleteModel(manifest2.id)

    assertFalse(deletedDir.exists())
    assertFalse(File(deletedDir, "manifest.json").exists())
    assertEquals(1, reloadedRepo.models.value.size)
    assertEquals(manifest1.id, reloadedRepo.activeModelId.value)

    // 5. Delete final model -> empty list and null activeModelId
    val firstDir = File(manifest1.rootDirPath)
    reloadedRepo.deleteModel(manifest1.id)
    assertFalse(firstDir.exists())
    assertTrue(reloadedRepo.models.value.isEmpty())
    assertNull(reloadedRepo.activeModelId.value)
    assertNull(reloadedRepo.activeModel.value)
    assertNotNull(reloadedRepo.isLicenseAccepted.value)
  }

  private fun buildValidModelZipBytes(
    rootFolder: String = "cilla_model",
    voiceNames: List<String> = listOf("voice_a.wav"),
    weightsBytes: Long = 512L,
  ): ByteArray {
    val entries = linkedMapOf<String, ByteArray>()
    entries["$rootFolder/model/weights.safetensors"] = buildSafetensorsBytes(
      totalSize = weightsBytes.toInt(),
      headerJson = """{"proj":{"dtype":"F16","shape":[2,2],"data_offsets":[0,8]}}""",
    )
    entries["$rootFolder/tokenizer.model"] = byteArrayOf(1, 2, 3, 4, 5)
    entries["$rootFolder/config.yaml"] = "sample_rate: 24000\n".toByteArray(Charsets.UTF_8)
    for (voice in voiceNames) {
      entries["$rootFolder/voices/$voice"] = buildRiffWavBytes()
    }
    return buildZipBytes(entries)
  }

  private fun buildZipBytes(entries: Map<String, ByteArray>): ByteArray {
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
}
