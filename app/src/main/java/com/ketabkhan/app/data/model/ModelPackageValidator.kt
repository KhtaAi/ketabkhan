package com.ketabkhan.app.data.model

import com.ketabkhan.app.domain.text.PersianDigits
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Pure, testable validator for imported cilla / Pocket-TTS Persian voice model packages.
 * Never creates synthetic fallback assets; rejects any incomplete or malformed package with
 * an actionable Persian error naming the missing or broken file.
 */
class ModelPackageValidator(
  private val minWeightsSizeBytes: Long = DEFAULT_MIN_WEIGHTS_BYTES,
) {

  data class ValidatedVoiceFile(
    val file: File,
    val relativePath: String,
    val displayName: String,
    val sizeBytes: Long,
  )

  data class SafetensorsInspection(
    val headerSizeBytes: Long,
    val tensorCount: Int,
  )

  sealed interface ValidationResult {
    data class Valid(
      val packageRoot: File,
      val weightsFile: File,
      val weightsRelativePath: String,
      val tokenizerFile: File,
      val tokenizerRelativePath: String,
      val configFile: File,
      val configRelativePath: String,
      val voiceFiles: List<ValidatedVoiceFile>,
      val phononDir: File?,
      val phononRelativePath: String?,
      val totalSizeBytes: Long,
      val safetensorsHeaderSize: Long,
    ) : ValidationResult

    data class Invalid(
      val errorMessage: String,
      val failingFileName: String? = null,
    ) : ValidationResult
  }

  fun validateDirectory(rootDir: File): ValidationResult {
    if (!rootDir.exists() || !rootDir.isDirectory) {
      return ValidationResult.Invalid(
        errorMessage = "پوشهٔ مدل در مسیر مشخص‌شده یافت نشد یا قابل خواندن نیست.",
      )
    }

    val packageRoot = resolvePackageRoot(rootDir)
    val allEntries = packageRoot.listFiles().orEmpty().filterNot { isIgnoredEntry(it.name) }
    if (allEntries.isEmpty()) {
      return ValidationResult.Invalid(
        errorMessage = "پوشهٔ مدل خالی است و هیچ فایلی در آن وجود ندارد.",
      )
    }

    val phononDir = findPhononDirectory(packageRoot)
    val phononRel = phononDir?.let { relativeUnixPath(packageRoot, it) }?.takeIf { it.isNotEmpty() }
      ?: if (packageRoot.name.equals("phonon", ignoreCase = true)) "phonon" else null

    // 1. Validate weights (.safetensors in root, model/, phonon/, or phonon/model/)
    val weightsSearchDirs = buildList {
      add(packageRoot)
      findDirectSubdir(packageRoot, "model")?.let { add(it) }
      if (phononDir != null && phononDir != packageRoot) {
        add(phononDir)
        findDirectSubdir(phononDir, "model")?.let { add(it) }
      }
    }.distinct()

    val safetensorsCandidates = weightsSearchDirs
      .flatMap { dir ->
        dir.listFiles().orEmpty()
          .filter { it.isFile && it.name.endsWith(".safetensors", ignoreCase = true) }
      }
      .distinctBy { it.canonicalPath }
      .sortedWith(compareByDescending<File> { it.length() }.thenBy { it.name })

    if (safetensorsCandidates.isEmpty()) {
      return ValidationResult.Invalid(
        errorMessage = "فایل وزن‌های مدل با پسوند .safetensors در ریشهٔ بسته یا پوشهٔ model یافت نشد.",
        failingFileName = "*.safetensors",
      )
    }

    val primaryWeights = safetensorsCandidates.first()
    val weightsCheck = validateSafetensorsFile(primaryWeights)
    if (weightsCheck.isFailure) {
      return ValidationResult.Invalid(
        errorMessage = weightsCheck.exceptionOrNull()?.message
          ?: "فایل وزن‌های «${primaryWeights.name}» معتبر نیست.",
        failingFileName = primaryWeights.name,
      )
    }
    val safetensorsInfo = weightsCheck.getOrThrow()

    // 2. Validate tokenizer (tokenizer.model or tokenizer.json)
    val tokenizerSearchDirs = buildList {
      add(packageRoot)
      findDirectSubdir(packageRoot, "tokenizer")?.let { add(it) }
      if (phononDir != null && phononDir != packageRoot) {
        add(phononDir)
        findDirectSubdir(phononDir, "tokenizer")?.let { add(it) }
      }
    }.distinct()

    val tokenizerFile = findNamedFile(
      dirs = tokenizerSearchDirs,
      allowedNames = listOf("tokenizer.model", "tokenizer.json"),
    )
    if (tokenizerFile == null) {
      return ValidationResult.Invalid(
        errorMessage = "فایل توکنایزر (tokenizer.model یا tokenizer.json) در بستهٔ مدل یافت نشد.",
        failingFileName = "tokenizer.model / tokenizer.json",
      )
    }
    if (tokenizerFile.length() <= 0L) {
      return ValidationResult.Invalid(
        errorMessage = "فایل توکنایزر «${tokenizerFile.name}» خالی است.",
        failingFileName = tokenizerFile.name,
      )
    }
    if (tokenizerFile.name.equals("tokenizer.json", ignoreCase = true)) {
      val jsonError = validateJsonFile(tokenizerFile, "توکنایزر")
      if (jsonError != null) {
        return ValidationResult.Invalid(errorMessage = jsonError, failingFileName = tokenizerFile.name)
      }
    }

    // 3. Validate config (config.yaml or config.json)
    val configSearchDirs = buildList {
      add(packageRoot)
      findDirectSubdir(packageRoot, "model")?.let { add(it) }
      if (phononDir != null && phononDir != packageRoot) {
        add(phononDir)
        findDirectSubdir(phononDir, "model")?.let { add(it) }
      }
    }.distinct()

    val configFile = findNamedFile(
      dirs = configSearchDirs,
      allowedNames = listOf("config.yaml", "config.json"),
    )
    if (configFile == null) {
      return ValidationResult.Invalid(
        errorMessage = "فایل پیکربندی (config.yaml یا config.json) در بستهٔ مدل یافت نشد.",
        failingFileName = "config.yaml / config.json",
      )
    }
    if (configFile.length() <= 0L) {
      return ValidationResult.Invalid(
        errorMessage = "فایل پیکربندی «${configFile.name}» خالی است.",
        failingFileName = configFile.name,
      )
    }
    if (configFile.name.equals("config.json", ignoreCase = true)) {
      val jsonError = validateJsonFile(configFile, "پیکربندی")
      if (jsonError != null) {
        return ValidationResult.Invalid(errorMessage = jsonError, failingFileName = configFile.name)
      }
    } else if (configFile.readText(Charsets.UTF_8).isBlank()) {
      return ValidationResult.Invalid(
        errorMessage = "فایل پیکربندی «${configFile.name}» فاقد محتوای متنی معتبر است.",
        failingFileName = configFile.name,
      )
    }

    // 4. Validate reference voice WAV file(s) with RIFF header
    val wavFiles = collectWavFiles(packageRoot)
    if (wavFiles.isEmpty()) {
      return ValidationResult.Invalid(
        errorMessage = "هیچ فایل صدای مرجع با پسوند .wav در بستهٔ مدل یافت نشد.",
        failingFileName = "*.wav",
      )
    }

    val validatedVoices = mutableListOf<ValidatedVoiceFile>()
    for (wavFile in wavFiles) {
      val wavError = validateWavFile(wavFile)
      if (wavError != null) {
        return ValidationResult.Invalid(
          errorMessage = wavError,
          failingFileName = wavFile.name,
        )
      }
      val relPath = relativeUnixPath(packageRoot, wavFile)
      val voiceName = wavFile.nameWithoutExtension
        .replace('_', ' ')
        .replace('-', ' ')
        .trim()
        .ifEmpty { wavFile.name }
      validatedVoices += ValidatedVoiceFile(
        file = wavFile,
        relativePath = relPath,
        displayName = voiceName,
        sizeBytes = wavFile.length(),
      )
    }

    val totalSize = computeDirectorySize(packageRoot)

    return ValidationResult.Valid(
      packageRoot = packageRoot,
      weightsFile = primaryWeights,
      weightsRelativePath = relativeUnixPath(packageRoot, primaryWeights),
      tokenizerFile = tokenizerFile,
      tokenizerRelativePath = relativeUnixPath(packageRoot, tokenizerFile),
      configFile = configFile,
      configRelativePath = relativeUnixPath(packageRoot, configFile),
      voiceFiles = validatedVoices,
      phononDir = phononDir,
      phononRelativePath = phononRel,
      totalSizeBytes = totalSize,
      safetensorsHeaderSize = safetensorsInfo.headerSizeBytes,
    )
  }

  fun validateSafetensorsFile(file: File): Result<SafetensorsInspection> {
    if (!file.exists() || !file.isFile || !file.canRead()) {
      return Result.failure(
        IllegalArgumentException("فایل وزن‌های «${file.name}» یافت نشد یا قابل خواندن نیست.")
      )
    }

    val fileSize = file.length()
    if (fileSize < minWeightsSizeBytes) {
      val minMb = minWeightsSizeBytes / (1024L * 1024L)
      val actualLabel = PersianDigits.formatFileSize(fileSize)
      return Result.failure(
        IllegalArgumentException(
          "حجم فایل وزن‌های «${file.name}» ($actualLabel) کمتر از حداقل مجاز (${PersianDigits.formatLong(minMb)} مگابایت) است."
        )
      )
    }

    if (fileSize < 8L) {
      return Result.failure(
        IllegalArgumentException("فایل وزن‌های «${file.name}» کوچک‌تر از سرآیند ۸ بایتی safetensors است.")
      )
    }

    return try {
      RandomAccessFile(file, "r").use { raf ->
        val lenBytes = ByteArray(8)
        raf.readFully(lenBytes)
        val headerLength = ByteBuffer.wrap(lenBytes).order(ByteOrder.LITTLE_ENDIAN).long

        if (headerLength <= 0L) {
          return Result.failure(
            IllegalArgumentException(
              "طول سرآیند در فایل وزن‌های «${file.name}» نامعتبر است (مقدار صفر یا منفی)."
            )
          )
        }

        if (headerLength > MAX_SAFETENSORS_HEADER_BYTES) {
          return Result.failure(
            IllegalArgumentException(
              "طول سرآیند JSON در فایل وزن‌های «${file.name}» غیرعادی و نامعقول است."
            )
          )
        }

        val maxPossibleHeader = fileSize - 8L
        if (headerLength > maxPossibleHeader) {
          return Result.failure(
            IllegalArgumentException(
              "طول سرآیند فایل وزن‌های «${file.name}» با اندازهٔ واقعی فایل هم‌خوانی ندارد."
            )
          )
        }

        val headerBytes = ByteArray(headerLength.toInt())
        raf.readFully(headerBytes)
        val headerText = String(headerBytes, Charsets.UTF_8).trim()
        if (!headerText.startsWith("{") || !headerText.endsWith("}")) {
          return Result.failure(
            IllegalArgumentException(
              "بایت‌های سرآیند فایل وزن‌های «${file.name}» یک JSON معتبر safetensors نیستند."
            )
          )
        }

        val keyCount = parseJsonObjectKeyCount(headerText)
          ?: return Result.failure(
            IllegalArgumentException(
              "بایت‌های سرآیند فایل وزن‌های «${file.name}» یک JSON معتبر safetensors نیستند."
            )
          )
        Result.success(
          SafetensorsInspection(
            headerSizeBytes = headerLength,
            tensorCount = keyCount,
          )
        )
      }
    } catch (t: Throwable) {
      Result.failure(
        IllegalArgumentException(
          "سرآیند JSON در فایل وزن‌های «${file.name}» معتبر نیست یا فایل آسیب دیده است.",
          t,
        )
      )
    }
  }

  fun validateWavFile(file: File): String? {
    if (!file.exists() || !file.isFile || !file.canRead()) {
      return "فایل صدای مرجع «${file.name}» قابل خواندن نیست."
    }
    if (file.length() < 4L) {
      return "فایل صدای مرجع «${file.name}» خالی یا ناقص است و امضای RIFF ندارد."
    }
    val prefix = ByteArray(4)
    val read = file.inputStream().use { it.read(prefix) }
    if (read < 4 || !isRiffHeader(prefix)) {
      return "فایل صدای مرجع «${file.name}» فاقد امضای چهاربایتی RIFF است و یک فایل WAV معتبر نیست."
    }
    return null
  }

  private fun isRiffHeader(bytes: ByteArray): Boolean {
    return bytes.size >= 4 &&
      bytes[0] == 'R'.code.toByte() &&
      bytes[1] == 'I'.code.toByte() &&
      bytes[2] == 'F'.code.toByte() &&
      bytes[3] == 'F'.code.toByte()
  }

  private fun validateJsonFile(file: File, roleLabel: String): String? {
    return try {
      val content = file.readText(Charsets.UTF_8).trim()
      if (parseJsonObjectKeyCount(content) == null) {
        return "فایل $roleLabel «${file.name}» ساختار JSON معتبر ندارد."
      }
      null
    } catch (_: Throwable) {
      "فایل $roleLabel «${file.name}» ساختار JSON معتبر ندارد."
    }
  }

  private fun resolvePackageRoot(rootDir: File): File {
    var current = rootDir
    repeat(2) {
      if (hasModelMarkers(current)) return current
      val children = current.listFiles().orEmpty()
        .filter { it.isDirectory && !isIgnoredEntry(it.name) }
      val phononSub = children.firstOrNull { it.name.equals("phonon", ignoreCase = true) }
      if (phononSub != null && hasModelMarkers(phononSub)) {
        return phononSub
      }
      if (children.size == 1) {
        current = children.first()
      } else {
        return current
      }
    }
    return current
  }

  private fun hasModelMarkers(dir: File): Boolean {
    val entries = dir.listFiles().orEmpty().filterNot { isIgnoredEntry(it.name) }
    return entries.any { entry ->
      if (entry.isFile) {
        val lower = entry.name.lowercase()
        lower.endsWith(".safetensors") ||
          lower == "tokenizer.model" ||
          lower == "tokenizer.json" ||
          lower == "config.yaml" ||
          lower == "config.json" ||
          lower.endsWith(".wav")
      } else {
        entry.isDirectory && entry.name.lowercase() in setOf(
          "model",
          "tokenizer",
          "voices",
          "voice",
          "prompts",
          "prompt",
          "audio",
          "wav",
          "wavs",
          "samples",
        )
      }
    }
  }

  private fun findPhononDirectory(packageRoot: File): File? {
    if (packageRoot.name.equals("phonon", ignoreCase = true)) return packageRoot
    return findDirectSubdir(packageRoot, "phonon")
  }

  private fun findDirectSubdir(parent: File, targetName: String): File? {
    return parent.listFiles().orEmpty().firstOrNull {
      it.isDirectory && it.name.equals(targetName, ignoreCase = true)
    }
  }

  private fun findNamedFile(dirs: List<File>, allowedNames: List<String>): File? {
    for (dir in dirs) {
      val files = dir.listFiles().orEmpty().filter { it.isFile }
      for (name in allowedNames) {
        val match = files.firstOrNull { it.name.equals(name, ignoreCase = true) }
        if (match != null) return match
      }
    }
    return null
  }

  private fun collectWavFiles(packageRoot: File): List<File> {
    val result = mutableListOf<File>()
    fun walk(dir: File, depth: Int) {
      if (depth > 4) return
      val entries = dir.listFiles().orEmpty()
        .filterNot { isIgnoredEntry(it.name) }
        .sortedBy { it.name }
      for (entry in entries) {
        if (entry.isFile && entry.name.endsWith(".wav", ignoreCase = true)) {
          result += entry
        } else if (entry.isDirectory) {
          walk(entry, depth + 1)
        }
      }
    }
    walk(packageRoot, 0)
    return result
  }

  private fun computeDirectorySize(dir: File): Long {
    var total = 0L
    val stack = ArrayDeque<File>()
    stack.add(dir)
    while (stack.isNotEmpty()) {
      val current = stack.removeLast()
      for (child in current.listFiles().orEmpty()) {
        if (isIgnoredEntry(child.name)) continue
        if (child.isFile) {
          total += child.length()
        } else if (child.isDirectory) {
          stack.add(child)
        }
      }
    }
    return total
  }

  private fun relativeUnixPath(baseDir: File, target: File): String {
    return target.relativeTo(baseDir).invariantSeparatorsPath
  }

  private fun isIgnoredEntry(name: String): Boolean {
    return name.startsWith(".") || name == "__MACOSX"
  }

  private fun parseJsonObjectKeyCount(raw: String): Int? {
    val parser = PureJsonObjectParser(raw)
    val count = parser.parseTopLevelObject() ?: return null
    parser.skipWhitespace()
    return if (parser.isAtEnd()) count else null
  }

  private class PureJsonObjectParser(private val text: String) {
    private var pos = 0

    fun isAtEnd(): Boolean = pos >= text.length

    fun skipWhitespace() {
      while (pos < text.length && text[pos] in charArrayOf(' ', '\t', '\r', '\n')) {
        pos++
      }
    }

    fun parseTopLevelObject(): Int? {
      skipWhitespace()
      if (pos >= text.length || text[pos] != '{') return null
      pos++
      skipWhitespace()
      if (pos < text.length && text[pos] == '}') {
        pos++
        return 0
      }
      var count = 0
      while (true) {
        skipWhitespace()
        if (!parseString()) return null
        skipWhitespace()
        if (pos >= text.length || text[pos] != ':') return null
        pos++
        if (!parseValue(depth = 1)) return null
        count++
        skipWhitespace()
        if (pos >= text.length) return null
        when (text[pos]) {
          ',' -> pos++
          '}' -> {
            pos++
            return count
          }
          else -> return null
        }
      }
    }

    private fun parseValue(depth: Int): Boolean {
      if (depth > 64) return false
      skipWhitespace()
      if (pos >= text.length) return false
      return when (text[pos]) {
        '{' -> parseNestedObject(depth + 1)
        '[' -> parseArray(depth + 1)
        '"' -> parseString()
        't' -> consumeLiteral("true")
        'f' -> consumeLiteral("false")
        'n' -> consumeLiteral("null")
        '-', in '0'..'9' -> parseNumber()
        else -> false
      }
    }

    private fun parseNestedObject(depth: Int): Boolean {
      if (pos >= text.length || text[pos] != '{') return false
      pos++
      skipWhitespace()
      if (pos < text.length && text[pos] == '}') {
        pos++
        return true
      }
      while (true) {
        skipWhitespace()
        if (!parseString()) return false
        skipWhitespace()
        if (pos >= text.length || text[pos] != ':') return false
        pos++
        if (!parseValue(depth + 1)) return false
        skipWhitespace()
        if (pos >= text.length) return false
        when (text[pos]) {
          ',' -> pos++
          '}' -> {
            pos++
            return true
          }
          else -> return false
        }
      }
    }

    private fun parseArray(depth: Int): Boolean {
      if (pos >= text.length || text[pos] != '[') return false
      pos++
      skipWhitespace()
      if (pos < text.length && text[pos] == ']') {
        pos++
        return true
      }
      while (true) {
        if (!parseValue(depth + 1)) return false
        skipWhitespace()
        if (pos >= text.length) return false
        when (text[pos]) {
          ',' -> pos++
          ']' -> {
            pos++
            return true
          }
          else -> return false
        }
      }
    }

    private fun parseString(): Boolean {
      if (pos >= text.length || text[pos] != '"') return false
      pos++
      while (pos < text.length) {
        val ch = text[pos++]
        when {
          ch == '"' -> return true
          ch == '\\' -> {
            if (pos >= text.length) return false
            val esc = text[pos++]
            when (esc) {
              '"', '\\', '/', 'b', 'f', 'n', 'r', 't' -> Unit
              'u' -> {
                if (pos + 4 > text.length) return false
                repeat(4) {
                  val hex = text[pos++]
                  if (hex !in '0'..'9' && hex !in 'a'..'f' && hex !in 'A'..'F') return false
                }
              }
              else -> return false
            }
          }
          ch.code < 0x20 -> return false
        }
      }
      return false
    }

    private fun consumeLiteral(lit: String): Boolean {
      if (!text.startsWith(lit, pos)) return false
      pos += lit.length
      return true
    }

    private fun parseNumber(): Boolean {
      val start = pos
      if (text[pos] == '-') pos++
      if (pos >= text.length) return false
      if (text[pos] == '0') {
        pos++
      } else if (text[pos] in '1'..'9') {
        while (pos < text.length && text[pos] in '0'..'9') pos++
      } else {
        return false
      }
      if (pos < text.length && text[pos] == '.') {
        pos++
        if (pos >= text.length || text[pos] !in '0'..'9') return false
        while (pos < text.length && text[pos] in '0'..'9') pos++
      }
      if (pos < text.length && (text[pos] == 'e' || text[pos] == 'E')) {
        pos++
        if (pos < text.length && (text[pos] == '+' || text[pos] == '-')) pos++
        if (pos >= text.length || text[pos] !in '0'..'9') return false
        while (pos < text.length && text[pos] in '0'..'9') pos++
      }
      return pos > start
    }
  }

  companion object {
    const val DEFAULT_MIN_WEIGHTS_BYTES: Long = 50L * 1024L * 1024L
    const val MAX_SAFETENSORS_HEADER_BYTES: Long = 100L * 1024L * 1024L
  }
}
