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
  fun `default selection includes only phonon assets and prompts wav files while excluding samples and python scripts`() {
    val entries = listOf(
      HuggingFaceTreeEntry("phonon/tts_b6369a24.safetensors", 120_000_000L, sha256 = "a".repeat(64)),
      HuggingFaceTreeEntry("phonon/tokenizer.model", 45_000L, sha256 = "b".repeat(64)),
      HuggingFaceTreeEntry("phonon/config.yaml", 2_000L),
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
        "phonon/config.yaml",
        "phonon/tokenizer.model",
        "phonon/tts_b6369a24.safetensors",
        "prompts/sara.wav",
      ),
      plan.selectedFiles.map { it.remotePath },
    )
    assertEquals(120_547_000L, plan.totalSelectedBytes)
    assertFalse(plan.selectedFiles.any { it.remotePath.startsWith("samples/") })
    assertFalse(plan.selectedFiles.any { it.remotePath.endsWith(".py") })
    assertFalse(plan.selectedFiles.any { it.remotePath == "README.md" })
    assertEquals(7, plan.excludedFiles.size)
  }

  @Test
  fun `toggling optional component filters updates selected files and totals`() {
    val entries = listOf(
      HuggingFaceTreeEntry("phonon/weights.safetensors", 1_000L),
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
    assertEquals(3, withSamples.selectedFiles.size)
    assertEquals(1_500L, withSamples.totalSelectedBytes)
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
}
