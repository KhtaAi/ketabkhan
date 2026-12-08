package com.ketabkhan.app.data.model

import java.io.File

/**
 * Pure, testable structural resolver that locates the real Phonon checkpoint directory
 * inside a model root directory.
 *
 * A directory qualifies as a Phonon checkpoint if and only if it simultaneously contains:
 * 1. A JSON config file (e.g., `config.json`)
 * 2. A weights file ending in `.safetensors`
 * 3. A JSON tokenizer file (e.g., `tokenizer.json`)
 * 4. A voices subfolder (e.g., `voices/`, `prompts/`) containing at least one reference
 *    audio file or `.safetensors` voice embedding
 *
 * Search priority:
 * 1. Model root itself (`.`)
 * 2. `phonon/model`
 * 3. `phonon`
 * 4. `model`
 * 5. Breadth-first limited search up to depth 3 across the entire model directory tree.
 */
object ModelCheckpointResolver {

  const val ROOT_RELATIVE_PATH = "."
  const val MAX_SEARCH_DEPTH = 3
  private const val VOICE_EMBEDDING_EXTENSION = "safetensors"

  private val VOICE_SUBDIR_NAMES = listOf(
    "voices",
    "voice",
    "prompts",
    "prompt",
    "audio",
    "wav",
    "wavs",
  )

  private val AUDIO_EXTENSIONS = setOf(
    "wav",
    "mp3",
    "flac",
    "ogg",
    "m4a",
    "opus",
  )

  data class DirectoryInspection(
    val relativePath: String,
    val configFile: File?,
    val weightsFile: File?,
    val tokenizerFile: File?,
    val voicesDir: File?,
    val voiceFiles: List<File>,
  ) {
    val hasConfigJson: Boolean get() = configFile != null
    val hasSafetensors: Boolean get() = weightsFile != null
    val hasTokenizerJson: Boolean get() = tokenizerFile != null
    val hasVoicesWithAudio: Boolean get() = voicesDir != null && voiceFiles.isNotEmpty()
    val isComplete: Boolean
      get() = hasConfigJson && hasSafetensors && hasTokenizerJson && hasVoicesWithAudio

    fun foundLabels(): List<String> = buildList {
      if (hasConfigJson) add("پیکربندی JSON (${configFile!!.name})")
      if (hasSafetensors) add("وزن‌های safetensors. (${weightsFile!!.name})")
      if (hasTokenizerJson) add("توکنایزر JSON (${tokenizerFile!!.name})")
      if (hasVoicesWithAudio) add("پوشهٔ صداها (${voicesDir!!.name}/ با ${voiceFiles.size} فایل صوتی مرجع یا امبدینگ safetensors صدا)")
    }

    fun missingLabels(): List<String> = buildList {
      if (!hasConfigJson) add("فایل پیکربندی JSON (config.json)")
      if (!hasSafetensors) add("فایل وزن‌های safetensors.")
      if (!hasTokenizerJson) add("فایل توکنایزر JSON (tokenizer.json)")
      if (!hasVoicesWithAudio) add("زیرپوشهٔ صداها (voices/) با دست‌کم یک فایل صوتی مرجع یا امبدینگ safetensors صدا")
    }
  }

  sealed interface ResolutionResult {
    data class Found(
      val checkpointDir: File,
      val relativePath: String,
      val configFile: File,
      val weightsFile: File,
      val tokenizerFile: File,
      val voicesDir: File,
      val voiceFiles: List<File>,
    ) : ResolutionResult

    data class NotFound(
      val errorMessage: String,
      val inspections: List<DirectoryInspection>,
      val missingAcrossPackage: List<String>,
    ) : ResolutionResult
  }

  /**
   * Unwraps the `package/` subdirectory used by [TtsModelRepository] / [ModelImporter] when present,
   * so relative paths like `phonon/model` and `.` remain anchored to the model package root.
   */
  fun resolvePackageRoot(modelDirOrPackageRoot: File): File {
    val packageSubdir = File(modelDirOrPackageRoot, "package")
    return if (packageSubdir.exists() && packageSubdir.isDirectory) {
      packageSubdir
    } else {
      modelDirOrPackageRoot
    }
  }

  fun resolve(modelRootDir: File): ResolutionResult {
    if (!modelRootDir.exists() || !modelRootDir.isDirectory) {
      return ResolutionResult.NotFound(
        errorMessage = "پوشهٔ مدل در دستگاه یافت نشد یا قابل خواندن نیست؛ لطفاً مدل را دوباره وارد کنید.",
        inspections = emptyList(),
        missingAcrossPackage = listOf(
          "فایل پیکربندی JSON (config.json)",
          "فایل وزن‌های safetensors.",
          "فایل توکنایزر JSON (tokenizer.json)",
          "زیرپوشهٔ صداها (voices/) با دست‌کم یک فایل صوتی مرجع یا امبدینگ safetensors صدا",
        ),
      )
    }

    val candidates = buildSearchOrder(modelRootDir)
    val inspections = mutableListOf<DirectoryInspection>()

    for ((dir, relPath) in candidates) {
      val inspection = inspectDirectory(dir, relPath)
      inspections += inspection
      if (inspection.isComplete) {
        return ResolutionResult.Found(
          checkpointDir = dir,
          relativePath = relPath,
          configFile = inspection.configFile!!,
          weightsFile = inspection.weightsFile!!,
          tokenizerFile = inspection.tokenizerFile!!,
          voicesDir = inspection.voicesDir!!,
          voiceFiles = inspection.voiceFiles,
        )
      }
    }

    val foundAnyConfig = inspections.any { it.hasConfigJson }
    val foundAnyWeights = inspections.any { it.hasSafetensors }
    val foundAnyTokenizer = inspections.any { it.hasTokenizerJson }
    val foundAnyVoices = inspections.any { it.hasVoicesWithAudio }

    val missingAcross = buildList {
      if (!foundAnyConfig) add("فایل پیکربندی JSON (config.json)")
      if (!foundAnyWeights) add("فایل وزن‌های safetensors.")
      if (!foundAnyTokenizer) add("فایل توکنایزر JSON (tokenizer.json)")
      if (!foundAnyVoices) add("زیرپوشهٔ صداها (voices/) با دست‌کم یک فایل صوتی مرجع یا امبدینگ safetensors صدا")
    }

    val errorMessage = buildNotFoundErrorMessage(inspections, missingAcross)
    return ResolutionResult.NotFound(
      errorMessage = errorMessage,
      inspections = inspections,
      missingAcrossPackage = missingAcross,
    )
  }

  private fun buildSearchOrder(root: File): List<Pair<File, String>> {
    val ordered = mutableListOf<Pair<File, String>>()
    val seenCanonical = mutableSetOf<String>()

    fun addIfValid(dir: File, relPath: String) {
      if (!dir.exists() || !dir.isDirectory) return
      val canonical = runCatching { dir.canonicalPath }.getOrDefault(dir.absolutePath)
      if (seenCanonical.add(canonical)) {
        ordered += dir to relPath
      }
    }

    // Priority 1: Root itself
    addIfValid(root, ROOT_RELATIVE_PATH)
    // Priority 2: phonon/model
    addIfValid(findPathCaseInsensitive(root, listOf("phonon", "model")), "phonon/model")
    // Priority 3: phonon
    addIfValid(findPathCaseInsensitive(root, listOf("phonon")), "phonon")
    // Priority 4: model
    addIfValid(findPathCaseInsensitive(root, listOf("model")), "model")

    // Priority 5: Breadth-first search up to depth 3 across the model tree
    val queue = ArrayDeque<Pair<File, Int>>()
    queue.add(root to 0)
    while (queue.isNotEmpty()) {
      val (current, depth) = queue.removeFirst()
      if (depth >= MAX_SEARCH_DEPTH) continue

      val childDirs = current.listFiles().orEmpty()
        .filter { it.isDirectory && !isIgnoredEntry(it.name) }
        .sortedBy { it.name.lowercase() }

      for (child in childDirs) {
        val rel = child.relativeTo(root).invariantSeparatorsPath.ifEmpty { ROOT_RELATIVE_PATH }
        addIfValid(child, rel)
        queue.add(child to (depth + 1))
      }
    }

    return ordered
  }

  private fun findPathCaseInsensitive(root: File, segments: List<String>): File {
    var current = root
    for (segment in segments) {
      val match = current.listFiles().orEmpty()
        .firstOrNull { it.isDirectory && it.name.equals(segment, ignoreCase = true) }
      current = match ?: File(current, segment)
    }
    return current
  }

  private fun inspectDirectory(dir: File, relativePath: String): DirectoryInspection {
    val entries = dir.listFiles().orEmpty().filterNot { isIgnoredEntry(it.name) }
    val regularFiles = entries.filter { it.isFile && it.length() > 0L }.sortedBy { it.name.lowercase() }
    val subdirs = entries.filter { it.isDirectory }

    val configFile = regularFiles.firstOrNull { it.name.equals("config.json", ignoreCase = true) }
      ?: regularFiles.firstOrNull { file ->
        val lower = file.name.lowercase()
        lower.endsWith(".json") && lower.contains("config") && !lower.contains("tokenizer")
      }

    val weightsFile = regularFiles
      .filter { it.name.endsWith(".safetensors", ignoreCase = true) }
      .maxWithOrNull(compareBy<File> { it.length() }.thenBy { it.name.lowercase() })

    val tokenizerFile = regularFiles.firstOrNull { it.name.equals("tokenizer.json", ignoreCase = true) }
      ?: regularFiles.firstOrNull { file ->
        val lower = file.name.lowercase()
        lower.endsWith(".json") && lower.contains("tokenizer") && !lower.contains("config")
      }

    var matchedVoicesDir: File? = null
    var matchedVoiceFiles: List<File> = emptyList()
    for (preferredName in VOICE_SUBDIR_NAMES) {
      val candidateDir = subdirs.firstOrNull { it.name.equals(preferredName, ignoreCase = true) } ?: continue
      val voiceAssetFiles = collectVoiceAssets(candidateDir)
      if (voiceAssetFiles.isNotEmpty()) {
        matchedVoicesDir = candidateDir
        matchedVoiceFiles = voiceAssetFiles
        break
      }
    }

    return DirectoryInspection(
      relativePath = relativePath,
      configFile = configFile,
      weightsFile = weightsFile,
      tokenizerFile = tokenizerFile,
      voicesDir = matchedVoicesDir,
      voiceFiles = matchedVoiceFiles,
    )
  }

  private fun collectVoiceAssets(voicesDir: File): List<File> {
    val collected = mutableListOf<File>()
    fun walk(dir: File, depth: Int) {
      if (depth > 2) return
      val children = dir.listFiles().orEmpty()
        .filterNot { isIgnoredEntry(it.name) }
        .sortedBy { it.name.lowercase() }
      for (entry in children) {
        if (entry.isFile && entry.length() > 0L) {
          val ext = entry.extension.lowercase()
          if (ext in AUDIO_EXTENSIONS || ext == VOICE_EMBEDDING_EXTENSION) {
            collected += entry
          }
        } else if (entry.isDirectory) {
          walk(entry, depth + 1)
        }
      }
    }
    walk(voicesDir, 0)
    return collected
  }

  private fun buildNotFoundErrorMessage(
    inspections: List<DirectoryInspection>,
    missingAcross: List<String>,
  ): String {
    val foldersWithFindings = inspections.filter { it.foundLabels().isNotEmpty() }

    return buildString {
      append("هیچ پوشهٔ چک‌پوینت کاملی برای Phonon در بستهٔ مدل یافت نشد. ")
      if (foldersWithFindings.isEmpty()) {
        append("هیچ‌یک از چهار فایل ضروری (config.json، وزن‌های safetensors.، tokenizer.json و زیرپوشهٔ صداها با فایل صوتی مرجع یا امبدینگ safetensors صدا) پیدا نشد. ")
      } else {
        append("یافته‌ها به تفکیک پوشه: ")
        val perFolderSummary = foldersWithFindings.joinToString("؛ ") { info ->
          val folderDisplay = if (info.relativePath == ROOT_RELATIVE_PATH) {
            "ریشهٔ بسته (.)"
          } else {
            "«${info.relativePath}»"
          }
          "در $folderDisplay: ${info.foundLabels().joinToString("، ")} پیدا شد (کمبود: ${info.missingLabels().joinToString("، ")})"
        }
        append(perFolderSummary)
        append(". ")
      }

      if (missingAcross.isNotEmpty()) {
        append("اقلام مفقود در کل بسته: ${missingAcross.joinToString("، ")}. ")
      }

      append("لطفاً ساختار بستهٔ مدل را بررسی کنید یا مدل سازگار با Phonon را دوباره وارد نمایید.")
    }
  }

  private fun isIgnoredEntry(name: String): Boolean {
    return name.startsWith(".") || name == "__MACOSX"
  }
}
