package com.ketabkhan.app.data.model.remote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelDownloadPlanTest {

  @Test
  fun `parseRepoId accepts direct slug and full Hugging Face URLs and rejects other domains`() {
    assertEquals("mehdi-hf/cilla-mini", HuggingFaceClient.parseRepoId("mehdi-hf/cilla-mini"))
    assertEquals("mehdi-hf/cilla-mini", HuggingFaceClient.parseRepoId("  https://huggingface.co/mehdi-hf/cilla-mini  "))
    assertEquals("mehdi-hf/cilla-mini", HuggingFaceClient.parseRepoId("https://huggingface.co/mehdi-hf/cilla-mini/tree/main"))
    assertEquals("mehdi-hf/cilla-mini", HuggingFaceClient.parseRepoId("huggingface.co/models/mehdi-hf/cilla-mini"))

    val wrongHostEx = assertThrows(HuggingFaceClientException::class.java) {
      HuggingFaceClient.parseRepoId("https://example.com/mehdi-hf/cilla-mini")
    }
    assertEquals(HuggingFaceClientException.Kind.INVALID_INPUT, wrongHostEx.kind)

    val missingOwnerEx = assertThrows(HuggingFaceClientException::class.java) {
      HuggingFaceClient.parseRepoId("cilla-mini")
    }
    assertEquals(HuggingFaceClientException.Kind.INVALID_INPUT, missingOwnerEx.kind)
  }

  @Test
  fun `buildTreeApiUrl and buildFileDownloadUrl construct clean revision and file URLs`() {
    val client = HuggingFaceClient()

    assertEquals(
      "https://huggingface.co/api/models/mehdi-hf/cilla-mini/tree/main?recursive=1",
      client.buildTreeApiUrl("mehdi-hf/cilla-mini", "main"),
    )

    val pinnedSha = "0123456789abcdef0123456789abcdef01234567"
    assertEquals(
      "https://huggingface.co/mehdi-hf/cilla-mini/resolve/$pinnedSha/phonon/model/weights.safetensors",
      client.buildFileDownloadUrl("https://huggingface.co/mehdi-hf/cilla-mini", pinnedSha, "phonon/model/weights.safetensors"),
    )
  }

  @Test
  fun `isSafeRelativePath rejects traversal, absolute paths, and null bytes`() {
    assertTrue(HuggingFaceClient.isSafeRelativePath("phonon/weights.safetensors"))
    assertTrue(HuggingFaceClient.isSafeRelativePath("prompts/voice_fa.wav"))
    assertFalse(HuggingFaceClient.isSafeRelativePath("../secret.txt"))
    assertFalse(HuggingFaceClient.isSafeRelativePath("phonon/../evil.wav"))
    assertFalse(HuggingFaceClient.isSafeRelativePath("/etc/passwd"))
    assertFalse(HuggingFaceClient.isSafeRelativePath("C:\\windows\\win.ini"))
    assertFalse(HuggingFaceClient.isSafeRelativePath("phonon/file\u0000.wav"))
  }

  @Test
  fun `default selection includes root tokenizer and config alongside phonon weights and prompts wav while excluding samples and python`() {
    // Reproduces real mehdi-hf/cilla-mini structure: tokenizer.model and config.yaml at repo root,
    // weights inside phonon/model/, voices inside prompts/, plus samples/ & *.py & README.md
    val entries = listOf(
      HuggingFaceTreeEntry("tokenizer.model", 45_000L, sha256 = "b".repeat(64)),
      HuggingFaceTreeEntry("config.yaml", 2_000L),
      HuggingFaceTreeEntry("tokenizer_config.json", 1_500L),
      HuggingFaceTreeEntry("phonon/model/tts_b6369a24.safetensors", 120_000_000L, sha256 = "a".repeat(64)),
      HuggingFaceTreeEntry("prompts/sara.wav", 500_000L, sha256 = "c".repeat(64)),
      HuggingFaceTreeEntry("prompts/README.txt", 1_000L),
      HuggingFaceTreeEntry("samples/demo1.wav", 800_000L),
      HuggingFaceTreeEntry("samples/demo2.wav", 900_000L),
      HuggingFaceTreeEntry("infer.py", 12_000L),
      HuggingFaceTreeEntry("README.md", 5_000L),
      HuggingFaceTreeEntry("requirements.txt", 300L),
      HuggingFaceTreeEntry(".gitattributes", 400L),
    )

    val plan = ModelDownloadPlanner.buildPlan(
      repoId = "mehdi-hf/cilla-mini",
      revision = "main",
      entries = entries,
      selection = ModelDownloadSelection(),
    )

    assertEquals(
      listOf(
        "config.yaml",
        "phonon/model/tts_b6369a24.safetensors",
        "prompts/sara.wav",
        "tokenizer.model",
        "tokenizer_config.json",
      ),
      plan.selectedFiles.map { it.remotePath },
    )
    assertEquals(120_548_500L, plan.totalSelectedBytes)
    assertFalse(plan.fallbackRootWeightsApplied)
    assertTrue(plan.hasWeightsFile)
    assertTrue(plan.hasTokenizerFile)
    assertTrue(plan.hasConfigFile)
    assertTrue(plan.hasReferenceWavFile)
    assertFalse(plan.selectedFiles.any { it.remotePath.startsWith("samples/") })
    assertFalse(plan.selectedFiles.any { it.remotePath.endsWith(".py") })
    assertFalse(plan.selectedFiles.any { it.remotePath == "README.md" })
    assertEquals(7, plan.excludedFiles.size)
  }

  @Test
  fun `root safetensors weight file is automatically added when phonon has no weights`() {
    val entries = listOf(
      HuggingFaceTreeEntry("tts_root_model.safetensors", 95_000_000L, sha256 = "d".repeat(64)),
      HuggingFaceTreeEntry("tokenizer.json", 32_000L),
      HuggingFaceTreeEntry("config.json", 1_800L),
      HuggingFaceTreeEntry("phonon/phonemizer.yaml", 4_000L),
      HuggingFaceTreeEntry("prompts/ali.wav", 320_000L),
      HuggingFaceTreeEntry("samples/test.wav", 200_000L),
      HuggingFaceTreeEntry("export.py", 3_000L),
    )

    val plan = ModelDownloadPlanner.buildPlan(
      repoId = "mehdi-hf/cilla-mini",
      revision = "main",
      entries = entries,
      selection = ModelDownloadSelection(),
    )

    assertTrue(plan.fallbackRootWeightsApplied)
    assertEquals(
      listOf(
        "config.json",
        "phonon/phonemizer.yaml",
        "prompts/ali.wav",
        "tokenizer.json",
        "tts_root_model.safetensors",
      ),
      plan.selectedFiles.map { it.remotePath },
    )
    assertTrue(plan.hasWeightsFile)
    assertFalse(plan.selectedFiles.any { it.remotePath.startsWith("samples/") })
    assertFalse(plan.selectedFiles.any { it.remotePath.endsWith(".py") })
  }

  @Test
  fun `toggling optional component filters updates selected files and totals`() {
    val entries = listOf(
      HuggingFaceTreeEntry("phonon/weights.safetensors", 1_000L),
      HuggingFaceTreeEntry("tokenizer.model", 100L),
      HuggingFaceTreeEntry("config.yaml", 50L),
      HuggingFaceTreeEntry("prompts/voice.wav", 200L),
      HuggingFaceTreeEntry("samples/demo.wav", 300L),
      HuggingFaceTreeEntry("run.py", 50L),
    )

    val withSamples = ModelDownloadPlanner.buildPlan(
      repoId = "mehdi-hf/cilla-mini",
      revision = "main",
      entries = entries,
      selection = ModelDownloadSelection(includeSamples = true),
    )
    assertEquals(5, withSamples.selectedFiles.size)
    assertEquals(1_650L, withSamples.totalSelectedBytes)
    assertTrue(withSamples.selectedFiles.any { it.remotePath == "samples/demo.wav" })
    assertFalse(withSamples.selectedFiles.any { it.remotePath == "run.py" })
  }

  @Test
  fun `isHuggingFaceHost accepts huggingface and hf subdomains and rejects external hosts`() {
    assertTrue(HuggingFaceClient.isHuggingFaceHost("huggingface.co"))
    assertTrue(HuggingFaceClient.isHuggingFaceHost("cdn-lfs.huggingface.co"))
    assertTrue(HuggingFaceClient.isHuggingFaceHost("hf.co"))
    assertFalse(HuggingFaceClient.isHuggingFaceHost("s3.amazonaws.com"))
    assertFalse(HuggingFaceClient.isHuggingFaceHost("evil-huggingface.co"))
    assertFalse(HuggingFaceClient.isHuggingFaceHost("huggingface.co.attacker.net"))
  }

  @Test
  fun `official cilla-mini layout with phonon model json pair and voices safetensors is marked Phonon compatible`() {
    val entries = listOf(
      HuggingFaceTreeEntry("config.yaml", 1_500L),
      HuggingFaceTreeEntry("tokenizer.model", 45_000L),
      HuggingFaceTreeEntry("model.safetensors", 120_000_000L),
      HuggingFaceTreeEntry("prompts/sara.wav", 400_000L),
      HuggingFaceTreeEntry("phonon/model/config.json", 2_000L),
      HuggingFaceTreeEntry("phonon/model/tokenizer.json", 32_000L),
      HuggingFaceTreeEntry("phonon/model/model.safetensors", 110_000_000L),
      HuggingFaceTreeEntry("phonon/model/voices/mina.safetensors", 256_000L),
      HuggingFaceTreeEntry("infer.py", 4_000L),
    )

    val plan = ModelDownloadPlanner.buildPlan("mehdi-hf/cilla-mini", "main", entries)
    assertTrue(plan.hasPhononCompatibleCheckpoint)
  }

  @Test
  fun `official cilla-lite layout without json config and tokenizer pair is marked Phonon incompatible`() {
    val entries = listOf(
      HuggingFaceTreeEntry("model.safetensors", 430_000_000L),
      HuggingFaceTreeEntry("config.yaml", 2_000L),
      HuggingFaceTreeEntry("tokenizer.model", 48_000L),
      HuggingFaceTreeEntry("prompts/mina_fa.wav", 512_000L),
      HuggingFaceTreeEntry("samples/sample1.wav", 200_000L),
      HuggingFaceTreeEntry("README.md", 3_000L),
    )

    val plan = ModelDownloadPlanner.buildPlan("mehdi-hf/cilla-lite", "main", entries)
    assertFalse(plan.hasPhononCompatibleCheckpoint)
  }

  @Test
  fun `flat root layout with json pair, safetensors weights, and voices subfolder is marked Phonon compatible`() {
    val entries = listOf(
      HuggingFaceTreeEntry("config.json", 1_800L),
      HuggingFaceTreeEntry("tokenizer.json", 28_000L),
      HuggingFaceTreeEntry("model.safetensors", 95_000_000L),
      HuggingFaceTreeEntry("voices/speaker_01.wav", 320_000L),
    )

    val plan = ModelDownloadPlanner.buildPlan("custom/flat-phonon", "main", entries)
    assertTrue(plan.hasPhononCompatibleCheckpoint)
  }
}
