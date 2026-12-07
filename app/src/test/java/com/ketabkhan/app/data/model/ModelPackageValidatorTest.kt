package com.ketabkhan.app.data.model

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ModelPackageValidatorTest {

  @get:Rule
  val tempFolder = TemporaryFolder()

  private val validator = ModelPackageValidator()

  @Test
  fun `rejects package without safetensors weights file and names missing extension`() {
    val dir = tempFolder.newFolder("no_weights")
    File(dir, "tokenizer.model").writeBytes(byteArrayOf(1, 2, 3))
    File(dir, "config.yaml").writeText("sample_rate: 24000\n")
    writeValidWav(File(dir, "speaker_fa.wav"))

    val result = validator.validateDirectory(dir)
    assertTrue(result is ModelPackageValidator.ValidationResult.Invalid)
    val invalid = result as ModelPackageValidator.ValidationResult.Invalid
    assertTrue(invalid.errorMessage.contains("safetensors", ignoreCase = true))
  }

  @Test
  fun `rejects safetensors weights smaller than 50 MB and names file`() {
    val dir = tempFolder.newFolder("small_weights")
    writeSafetensorsFile(
      target = File(dir, "tiny_weights.safetensors"),
      totalSizeBytes = ModelPackageValidator.DEFAULT_MIN_WEIGHTS_BYTES - 1L,
      headerJson = """{"weight":{"dtype":"F32","shape":[1],"data_offsets":[0,4]}}""",
    )
    File(dir, "tokenizer.model").writeBytes(byteArrayOf(1, 2, 3))
    File(dir, "config.yaml").writeText("sample_rate: 24000\n")
    writeValidWav(File(dir, "voice1.wav"))

    val result = validator.validateDirectory(dir)
    assertTrue(result is ModelPackageValidator.ValidationResult.Invalid)
    val invalid = result as ModelPackageValidator.ValidationResult.Invalid
    assertEquals("tiny_weights.safetensors", invalid.failingFileName)
    assertTrue(invalid.errorMessage.contains("tiny_weights.safetensors"))
    assertTrue(invalid.errorMessage.contains("۵۰"))
  }

  @Test
  fun `rejects safetensors with unreasonable or mismatched header length`() {
    val dir = tempFolder.newFolder("bad_header_len")
    val target = File(dir, "corrupt_len.safetensors")
    RandomAccessFile(target, "rw").use { raf ->
      raf.setLength(ModelPackageValidator.DEFAULT_MIN_WEIGHTS_BYTES)
      raf.seek(0L)
      val lenBytes = ByteBuffer.allocate(8)
        .order(ByteOrder.LITTLE_ENDIAN)
        .putLong(ModelPackageValidator.DEFAULT_MIN_WEIGHTS_BYTES + 4096L)
        .array()
      raf.write(lenBytes)
    }
    File(dir, "tokenizer.model").writeBytes(byteArrayOf(1, 2, 3))
    File(dir, "config.yaml").writeText("sample_rate: 24000\n")
    writeValidWav(File(dir, "voice1.wav"))

    val result = validator.validateDirectory(dir)
    assertTrue(result is ModelPackageValidator.ValidationResult.Invalid)
    val invalid = result as ModelPackageValidator.ValidationResult.Invalid
    assertEquals("corrupt_len.safetensors", invalid.failingFileName)
    assertTrue(invalid.errorMessage.contains("corrupt_len.safetensors"))
  }

  @Test
  fun `rejects safetensors with non-json header bytes`() {
    val dir = tempFolder.newFolder("bad_header_json")
    writeSafetensorsFile(
      target = File(dir, "broken_json.safetensors"),
      totalSizeBytes = ModelPackageValidator.DEFAULT_MIN_WEIGHTS_BYTES,
      headerJson = "{not_valid_json: [1, 2, }",
    )
    File(dir, "tokenizer.model").writeBytes(byteArrayOf(1, 2, 3))
    File(dir, "config.yaml").writeText("sample_rate: 24000\n")
    writeValidWav(File(dir, "voice1.wav"))

    val result = validator.validateDirectory(dir)
    assertTrue(result is ModelPackageValidator.ValidationResult.Invalid)
    val invalid = result as ModelPackageValidator.ValidationResult.Invalid
    assertEquals("broken_json.safetensors", invalid.failingFileName)
    assertTrue(invalid.errorMessage.contains("JSON"))
  }

  @Test
  fun `rejects package missing tokenizer and names tokenizer files`() {
    val dir = tempFolder.newFolder("no_tokenizer")
    writeSafetensorsFile(
      target = File(dir, "model.safetensors"),
      totalSizeBytes = ModelPackageValidator.DEFAULT_MIN_WEIGHTS_BYTES,
      headerJson = """{"emb":{"dtype":"F32","shape":[1],"data_offsets":[0,4]}}""",
    )
    File(dir, "config.yaml").writeText("sample_rate: 24000\n")
    writeValidWav(File(dir, "voice1.wav"))

    val result = validator.validateDirectory(dir)
    assertTrue(result is ModelPackageValidator.ValidationResult.Invalid)
    val invalid = result as ModelPackageValidator.ValidationResult.Invalid
    assertTrue(invalid.errorMessage.contains("tokenizer.model"))
    assertTrue(invalid.errorMessage.contains("tokenizer.json"))
  }

  @Test
  fun `rejects package missing config and names config files`() {
    val dir = tempFolder.newFolder("no_config")
    writeSafetensorsFile(
      target = File(dir, "model.safetensors"),
      totalSizeBytes = ModelPackageValidator.DEFAULT_MIN_WEIGHTS_BYTES,
      headerJson = """{"emb":{"dtype":"F32","shape":[1],"data_offsets":[0,4]}}""",
    )
    File(dir, "tokenizer.json").writeText("""{"version":"1.0"}""")
    writeValidWav(File(dir, "voice1.wav"))

    val result = validator.validateDirectory(dir)
    assertTrue(result is ModelPackageValidator.ValidationResult.Invalid)
    val invalid = result as ModelPackageValidator.ValidationResult.Invalid
    assertTrue(invalid.errorMessage.contains("config.yaml"))
    assertTrue(invalid.errorMessage.contains("config.json"))
  }

  @Test
  fun `rejects package missing wav voice file`() {
    val dir = tempFolder.newFolder("no_wav")
    writeSafetensorsFile(
      target = File(dir, "model.safetensors"),
      totalSizeBytes = ModelPackageValidator.DEFAULT_MIN_WEIGHTS_BYTES,
      headerJson = """{"emb":{"dtype":"F32","shape":[1],"data_offsets":[0,4]}}""",
    )
    File(dir, "tokenizer.model").writeBytes(byteArrayOf(5, 6, 7))
    File(dir, "config.yaml").writeText("sample_rate: 24000\n")

    val result = validator.validateDirectory(dir)
    assertTrue(result is ModelPackageValidator.ValidationResult.Invalid)
    val invalid = result as ModelPackageValidator.ValidationResult.Invalid
    assertTrue(invalid.errorMessage.contains("wav"))
  }

  @Test
  fun `rejects wav file without RIFF header signature and names wav file`() {
    val dir = tempFolder.newFolder("bad_wav_sig")
    writeSafetensorsFile(
      target = File(dir, "model.safetensors"),
      totalSizeBytes = ModelPackageValidator.DEFAULT_MIN_WEIGHTS_BYTES,
      headerJson = """{"emb":{"dtype":"F32","shape":[1],"data_offsets":[0,4]}}""",
    )
    File(dir, "tokenizer.model").writeBytes(byteArrayOf(5, 6, 7))
    File(dir, "config.yaml").writeText("sample_rate: 24000\n")
    File(dir, "bad_speaker.wav").writeBytes("FAKE_NOT_RIFF_0000".toByteArray(Charsets.US_ASCII))

    val result = validator.validateDirectory(dir)
    assertTrue(result is ModelPackageValidator.ValidationResult.Invalid)
    val invalid = result as ModelPackageValidator.ValidationResult.Invalid
    assertEquals("bad_speaker.wav", invalid.failingFileName)
    assertTrue(invalid.errorMessage.contains("bad_speaker.wav"))
    assertTrue(invalid.errorMessage.contains("RIFF"))
  }

  @Test
  fun `accepts valid package with model subdirectory and multiple RIFF voices`() {
    val dir = tempFolder.newFolder("valid_pkg")
    val modelDir = File(dir, "model").apply { mkdirs() }
    val voicesDir = File(dir, "voices").apply { mkdirs() }

    writeSafetensorsFile(
      target = File(modelDir, "cilla_persian.safetensors"),
      totalSizeBytes = ModelPackageValidator.DEFAULT_MIN_WEIGHTS_BYTES + 1024L,
      headerJson = """{"__metadata__":{"format":"pt"},"decoder.weight":{"dtype":"F16","shape":[2,2],"data_offsets":[0,8]}}""",
    )
    File(dir, "tokenizer.model").writeBytes(byteArrayOf(10, 20, 30, 40))
    File(dir, "config.yaml").writeText("sample_rate: 24000\nlanguage: fa\n")
    writeValidWav(File(voicesDir, "sara_neutral.wav"))
    writeValidWav(File(voicesDir, "ali_story.wav"))

    val result = validator.validateDirectory(dir)
    assertTrue(result is ModelPackageValidator.ValidationResult.Valid)
    val valid = result as ModelPackageValidator.ValidationResult.Valid
    assertEquals("model/cilla_persian.safetensors", valid.weightsRelativePath)
    assertEquals("tokenizer.model", valid.tokenizerRelativePath)
    assertEquals("config.yaml", valid.configRelativePath)
    assertEquals(2, valid.voiceFiles.size)
    assertTrue(valid.totalSizeBytes >= ModelPackageValidator.DEFAULT_MIN_WEIGHTS_BYTES)
  }

  @Test
  fun `accepts valid package containing phonon directory structure and resolves paths`() {
    val root = tempFolder.newFolder("valid_phonon_pkg")
    val phononDir = File(root, "phonon").apply { mkdirs() }
    val phononModelDir = File(phononDir, "model").apply { mkdirs() }
    val phononVoicesDir = File(phononDir, "voices").apply { mkdirs() }

    writeSafetensorsFile(
      target = File(phononModelDir, "pocket_tts.safetensors"),
      totalSizeBytes = ModelPackageValidator.DEFAULT_MIN_WEIGHTS_BYTES + 4096L,
      headerJson = """{"proj":{"dtype":"BF16","shape":[4,4],"data_offsets":[0,32]}}""",
    )
    File(phononDir, "tokenizer.json").writeText("""{"version":"1.0","model":{"type":"BPE"}}""")
    File(phononDir, "config.json").writeText("""{"sample_rate":24000,"family":"cilla"}""")
    writeValidWav(File(phononVoicesDir, "persian_f1.wav"))

    val result = validator.validateDirectory(root)
    assertTrue(result is ModelPackageValidator.ValidationResult.Valid)
    val valid = result as ModelPackageValidator.ValidationResult.Valid
    assertNotNull(valid.phononRelativePath)
    assertEquals("phonon", valid.phononRelativePath)
    assertEquals("model/pocket_tts.safetensors", valid.weightsRelativePath)
    assertEquals("tokenizer.json", valid.tokenizerRelativePath)
    assertEquals("config.json", valid.configRelativePath)
    assertEquals(listOf("voices/persian_f1.wav"), valid.voiceFiles.map { it.relativePath })
  }

  @Test
  fun `reports all missing and invalid package components together in one pass`() {
    val dir = tempFolder.newFolder("multi_defect_pkg")
    // Create only a broken wav (missing RIFF) and omit weights, tokenizer, and config
    File(dir, "broken_speaker.wav").writeBytes("BAD_HEADER_123456".toByteArray(Charsets.US_ASCII))

    val result = validator.validateDirectory(dir)
    assertTrue(result is ModelPackageValidator.ValidationResult.Invalid)
    val invalid = result as ModelPackageValidator.ValidationResult.Invalid

    assertEquals(4, invalid.issues.size)
    assertTrue(invalid.errorMessage.contains("safetensors"))
    assertTrue(invalid.errorMessage.contains("tokenizer.model"))
    assertTrue(invalid.errorMessage.contains("config.yaml"))
    assertTrue(invalid.errorMessage.contains("broken_speaker.wav"))
    assertTrue(invalid.errorMessage.contains("RIFF"))
  }

  @Test
  fun `accepts cilla-mini layout with root tokenizer and config, phonon model weights, and prompts wav`() {
    val dir = tempFolder.newFolder("cilla_mini_real_layout")
    val phononModel = File(dir, "phonon/model").apply { mkdirs() }
    val prompts = File(dir, "prompts").apply { mkdirs() }

    writeSafetensorsFile(
      target = File(phononModel, "tts_b6369a24.safetensors"),
      totalSizeBytes = ModelPackageValidator.DEFAULT_MIN_WEIGHTS_BYTES + 2048L,
      headerJson = """{"proj":{"dtype":"F16","shape":[2,2],"data_offsets":[0,8]}}""",
    )
    File(dir, "tokenizer.model").writeBytes(byteArrayOf(1, 2, 3, 4))
    File(dir, "config.yaml").writeText("sample_rate: 24000\n")
    writeValidWav(File(prompts, "persian_voice.wav"))

    val result = validator.validateDirectory(dir)
    assertTrue(result is ModelPackageValidator.ValidationResult.Valid)
    val valid = result as ModelPackageValidator.ValidationResult.Valid
    assertEquals("phonon", valid.phononRelativePath)
    assertEquals("phonon/model/tts_b6369a24.safetensors", valid.weightsRelativePath)
    assertEquals("tokenizer.model", valid.tokenizerRelativePath)
    assertEquals("config.yaml", valid.configRelativePath)
    assertEquals(listOf("prompts/persian_voice.wav"), valid.voiceFiles.map { it.relativePath })
  }

  @Test
  fun `accepts tokenizer and config inside model subdirectory and records exact relative paths`() {
    val dir = tempFolder.newFolder("model_subdir_metadata")
    val modelDir = File(dir, "model").apply { mkdirs() }
    val prompts = File(dir, "prompts").apply { mkdirs() }

    writeSafetensorsFile(
      target = File(modelDir, "weights.safetensors"),
      totalSizeBytes = ModelPackageValidator.DEFAULT_MIN_WEIGHTS_BYTES + 512L,
      headerJson = """{"w":{"dtype":"F16","shape":[1],"data_offsets":[0,2]}}""",
    )
    File(modelDir, "tokenizer.model").writeBytes(byteArrayOf(7, 8, 9))
    File(modelDir, "config.yaml").writeText("sample_rate: 24000\n")
    writeValidWav(File(prompts, "v1.wav"))

    val result = validator.validateDirectory(dir)
    assertTrue(result is ModelPackageValidator.ValidationResult.Valid)
    val valid = result as ModelPackageValidator.ValidationResult.Valid
    assertEquals("model/weights.safetensors", valid.weightsRelativePath)
    assertEquals("model/tokenizer.model", valid.tokenizerRelativePath)
    assertEquals("model/config.yaml", valid.configRelativePath)
  }

  companion object {
    fun writeSafetensorsFile(
      target: File,
      totalSizeBytes: Long,
      headerJson: String,
    ) {
      val headerBytes = headerJson.toByteArray(Charsets.UTF_8)
      RandomAccessFile(target, "rw").use { raf ->
        raf.setLength(totalSizeBytes)
        raf.seek(0L)
        val lenBytes = ByteBuffer.allocate(8)
          .order(ByteOrder.LITTLE_ENDIAN)
          .putLong(headerBytes.size.toLong())
          .array()
        raf.write(lenBytes)
        raf.write(headerBytes)
      }
    }

    fun writeValidWav(target: File) {
      val header = ByteArray(44)
      header[0] = 'R'.code.toByte()
      header[1] = 'I'.code.toByte()
      header[2] = 'F'.code.toByte()
      header[3] = 'F'.code.toByte()
      header[8] = 'W'.code.toByte()
      header[9] = 'A'.code.toByte()
      header[10] = 'V'.code.toByte()
      header[11] = 'E'.code.toByte()
      target.writeBytes(header)
    }
  }
}
