package com.ketabkhan.app.data.model

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ModelCheckpointResolverTest {

  @get:Rule
  val tempFolder = TemporaryFolder()

  private fun populateCompleteCheckpoint(dir: File, voiceNames: List<String> = listOf("parisa.wav")) {
    dir.mkdirs()
    File(dir, "config.json").writeText("""{"model_type":"phonon"}""", Charsets.UTF_8)
    File(dir, "tokenizer.json").writeText("""{"version":"1.0"}""", Charsets.UTF_8)
    File(dir, "tts.safetensors").writeBytes(byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8))
    val voicesDir = File(dir, "voices").apply { mkdirs() }
    voiceNames.forEach { name ->
      File(voicesDir, name).writeBytes(byteArrayOf(82, 73, 70, 70, 0, 0, 0, 0))
    }
  }

  @Test
  fun `resolves checkpoint inside phonon_model subfolder`() {
    val modelRoot = tempFolder.newFolder("cilla_mini")
    File(modelRoot, "README.md").writeText("model card", Charsets.UTF_8)
    val checkpointDir = File(modelRoot, "phonon/model")
    populateCompleteCheckpoint(checkpointDir, listOf("parisa.wav", "voice1.wav", "voice2.wav"))

    val result = ModelCheckpointResolver.resolve(modelRoot)
    assertTrue("Expected Found result but got $result", result is ModelCheckpointResolver.ResolutionResult.Found)
    val found = result as ModelCheckpointResolver.ResolutionResult.Found
    assertEquals("phonon/model", found.relativePath)
    assertEquals(checkpointDir.canonicalPath, found.checkpointDir.canonicalPath)
    assertEquals(3, found.voiceFiles.size)
  }

  @Test
  fun `resolves checkpoint at model root when all four artifacts exist in root`() {
    val modelRoot = tempFolder.newFolder("flat_checkpoint")
    populateCompleteCheckpoint(modelRoot, listOf("parisa.wav"))

    val result = ModelCheckpointResolver.resolve(modelRoot)
    assertTrue(result is ModelCheckpointResolver.ResolutionResult.Found)
    val found = result as ModelCheckpointResolver.ResolutionResult.Found
    assertEquals(ModelCheckpointResolver.ROOT_RELATIVE_PATH, found.relativePath)
    assertEquals(modelRoot.canonicalPath, found.checkpointDir.canonicalPath)
  }

  @Test
  fun `returns actionable Persian error detailing found and missing items without leaking temp absolute paths`() {
    val modelRoot = tempFolder.newFolder("broken_model")
    // Root has only config.json
    File(modelRoot, "config.json").writeText("""{"ok":true}""", Charsets.UTF_8)
    // phonon/model has weights + empty voices/ folder (missing audio & tokenizer)
    val phononModel = File(modelRoot, "phonon/model").apply { mkdirs() }
    File(phononModel, "tts.safetensors").writeBytes(byteArrayOf(1, 2, 3, 4))
    File(phononModel, "voices").mkdirs()

    val result = ModelCheckpointResolver.resolve(modelRoot)
    assertTrue(result is ModelCheckpointResolver.ResolutionResult.NotFound)
    val notFound = result as ModelCheckpointResolver.ResolutionResult.NotFound

    assertTrue(notFound.errorMessage.contains("ریشهٔ بسته (.)"))
    assertTrue(notFound.errorMessage.contains("phonon/model"))
    assertTrue(notFound.errorMessage.contains("config.json"))
    assertTrue(notFound.errorMessage.contains("safetensors"))
    assertTrue(notFound.errorMessage.contains("tokenizer.json"))
    assertTrue(notFound.errorMessage.contains("زیرپوشهٔ صداها"))
    assertFalse(
      "Error message must never expose temp/private absolute path",
      notFound.errorMessage.contains(tempFolder.root.absolutePath),
    )
  }

  @Test
  fun `prefers search order root then phonon_model then phonon then model then BFS depth 3`() {
    // 1. Both root and phonon/model valid -> root wins
    val rootWinsDir = tempFolder.newFolder("priority_root")
    populateCompleteCheckpoint(rootWinsDir)
    populateCompleteCheckpoint(File(rootWinsDir, "phonon/model"))
    assertEquals(
      ModelCheckpointResolver.ROOT_RELATIVE_PATH,
      (ModelCheckpointResolver.resolve(rootWinsDir) as ModelCheckpointResolver.ResolutionResult.Found).relativePath,
    )

    // 2. Both phonon/model and model valid -> phonon/model wins
    val phononModelWinsDir = tempFolder.newFolder("priority_phonon_model")
    populateCompleteCheckpoint(File(phononModelWinsDir, "model"))
    populateCompleteCheckpoint(File(phononModelWinsDir, "phonon"))
    populateCompleteCheckpoint(File(phononModelWinsDir, "phonon/model"))
    assertEquals(
      "phonon/model",
      (ModelCheckpointResolver.resolve(phononModelWinsDir) as ModelCheckpointResolver.ResolutionResult.Found).relativePath,
    )

    // 3. Both phonon and model valid -> phonon wins
    val phononWinsDir = tempFolder.newFolder("priority_phonon")
    populateCompleteCheckpoint(File(phononWinsDir, "model"))
    populateCompleteCheckpoint(File(phononWinsDir, "phonon"))
    assertEquals(
      "phonon",
      (ModelCheckpointResolver.resolve(phononWinsDir) as ModelCheckpointResolver.ResolutionResult.Found).relativePath,
    )

    // 4. Both model and custom/sub valid -> model wins
    val modelWinsDir = tempFolder.newFolder("priority_model")
    populateCompleteCheckpoint(File(modelWinsDir, "custom/sub"))
    populateCompleteCheckpoint(File(modelWinsDir, "model"))
    assertEquals(
      "model",
      (ModelCheckpointResolver.resolve(modelWinsDir) as ModelCheckpointResolver.ResolutionResult.Found).relativePath,
    )

    // 5. BFS up to depth 3 finds nested checkpoint when standard names don't exist
    val depth3Dir = tempFolder.newFolder("priority_depth3")
    populateCompleteCheckpoint(File(depth3Dir, "a/b/c"))
    assertEquals(
      "a/b/c",
      (ModelCheckpointResolver.resolve(depth3Dir) as ModelCheckpointResolver.ResolutionResult.Found).relativePath,
    )

    // 6. Depth 4 is beyond limit -> NotFound
    val depth4Dir = tempFolder.newFolder("beyond_depth3")
    populateCompleteCheckpoint(File(depth4Dir, "a/b/c/d"))
    assertTrue(ModelCheckpointResolver.resolve(depth4Dir) is ModelCheckpointResolver.ResolutionResult.NotFound)
  }
}
