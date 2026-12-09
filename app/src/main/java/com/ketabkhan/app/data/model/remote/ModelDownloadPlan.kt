package com.ketabkhan.app.data.model.remote

enum class DownloadFileCategory(val persianLabel: String) {
  PHONON("پوشهٔ phonon (مدل و پیکربندی)"),
  ROOT_METADATA("فرادادهٔ ریشه (توکنایزر و پیکربندی)"),
  ROOT_WEIGHTS("وزن مدل در ریشهٔ مخزن"),
  PROMPTS_AUDIO("صداهای مرجع (prompts)"),
  SAMPLES("نمونه‌های آزمایشی (samples)"),
  SCRIPTS_AND_DOCS("فایل‌های پایتون و مستندات"),
  OTHER("سایر فایل‌های مخزن"),
}

data class ModelDownloadSelection(
  val includePhonon: Boolean = true,
  val includeRootMetadata: Boolean = true,
  val includePromptsAudio: Boolean = true,
  val includeSamples: Boolean = false,
  val includeScriptsAndDocs: Boolean = false,
  val includeOtherFiles: Boolean = false,
)

data class PlannedDownloadFile(
  val remotePath: String,
  val sizeBytes: Long,
  val sha256: String?,
  val xetHash: String?,
  val category: DownloadFileCategory,
)

data class ModelDownloadPlan(
  val repoId: String,
  val revision: String,
  val selectedFiles: List<PlannedDownloadFile>,
  val excludedFiles: List<PlannedDownloadFile>,
  val selection: ModelDownloadSelection,
  val fallbackRootWeightsApplied: Boolean = false,
  val hasPhononCompatibleCheckpoint: Boolean = false,
) {
  val totalSelectedBytes: Long
    get() = selectedFiles.sumOf { it.sizeBytes.coerceAtLeast(0L) }

  val totalExcludedBytes: Long
    get() = excludedFiles.sumOf { it.sizeBytes.coerceAtLeast(0L) }

  val hasWeightsFile: Boolean
    get() = selectedFiles.any { it.remotePath.endsWith(".safetensors", ignoreCase = true) }

  val hasTokenizerFile: Boolean
    get() = selectedFiles.any { file ->
      val name = file.remotePath.substringAfterLast('/').lowercase()
      name == "tokenizer.model" || name == "tokenizer.json"
    }

  val hasConfigFile: Boolean
    get() = selectedFiles.any { file ->
      val name = file.remotePath.substringAfterLast('/').lowercase()
      name == "config.yaml" || name == "config.json"
    }

  val hasReferenceWavFile: Boolean
    get() = selectedFiles.any { it.remotePath.endsWith(".wav", ignoreCase = true) }
}

/**
 * Classifies Hugging Face repository tree files and builds a filtered download plan.
 * Defaults keep:
 * - All files inside `phonon/` (including `phonon/model/`)
 * - Root repository tokenizer/config metadata (`tokenizer.model`/`tokenizer.json`, `config.yaml`/`config.json`, etc.)
 * - Reference `.wav` files inside `prompts/`
 * - Fallback `.safetensors` weights in root (or `model/`) automatically if `phonon/` has no `.safetensors`
 * While excluding `samples/`, Python files, README/docs, and VCS metadata.
 */
object ModelDownloadPlanner {

  fun buildPlan(
    repoId: String,
    revision: String,
    entries: List<HuggingFaceTreeEntry>,
    selection: ModelDownloadSelection = ModelDownloadSelection(),
  ): ModelDownloadPlan {
    val classified = entries.mapNotNull { entry ->
      if (!HuggingFaceClient.isSafeRelativePath(entry.path)) return@mapNotNull null
      val category = classifyPath(entry.path)
      entry to category
    }

    val hasWeightsInPhonon = classified.any { (entry, category) ->
      category == DownloadFileCategory.PHONON &&
        entry.path.endsWith(".safetensors", ignoreCase = true)
    }
    val hasRootLevelWeights = classified.any { (entry, category) ->
      category == DownloadFileCategory.ROOT_WEIGHTS &&
        !entry.path.contains('/')
    }

    val selected = mutableListOf<PlannedDownloadFile>()
    val excluded = mutableListOf<PlannedDownloadFile>()
    var usedRootWeightsFallback = false

    for ((entry, category) in classified) {
      val planned = PlannedDownloadFile(
        remotePath = entry.path,
        sizeBytes = entry.sizeBytes.coerceAtLeast(0L),
        sha256 = entry.sha256,
        xetHash = entry.xetHash,
        category = category,
      )
      val includeFallbackWeight =
        category == DownloadFileCategory.ROOT_WEIGHTS &&
          selection.includePhonon &&
          !hasWeightsInPhonon &&
          (!hasRootLevelWeights || !entry.path.contains('/'))

      if (includeFallbackWeight) {
        usedRootWeightsFallback = true
      }

      if (shouldInclude(category, entry.path, selection, includeFallbackWeight)) {
        selected += planned
      } else {
        excluded += planned
      }
    }

    val phononCompatible = hasPhononCompatibleCheckpoint(entries)

    return ModelDownloadPlan(
      repoId = repoId,
      revision = revision,
      selectedFiles = selected.sortedBy { it.remotePath },
      excludedFiles = excluded.sortedBy { it.remotePath },
      selection = selection,
      fallbackRootWeightsApplied = usedRootWeightsFallback,
      hasPhononCompatibleCheckpoint = phononCompatible,
    )
  }

  private data class TreeFileInfo(
    val dirSegments: List<String>,
    val fileName: String,
  )

  private val VOICE_SUBDIR_NAMES = setOf(
    "voices",
    "voice",
    "prompts",
    "prompt",
    "audio",
    "wav",
    "wavs",
  )

  private val VOICE_ASSET_EXTENSIONS = setOf(
    "wav",
    "mp3",
    "flac",
    "ogg",
    "m4a",
    "opus",
    "safetensors",
  )

  /**
   * Pure tree-level reproduction of [com.ketabkhan.app.data.model.ModelCheckpointResolver]
   * without touching the filesystem: checks root, `phonon/model`, `phonon`, `model`, and any
   * folder up to depth 3 for direct `.safetensors` weights + config JSON + tokenizer JSON +
   * a voices subfolder (up to depth 2) with at least one audio or `.safetensors` voice asset.
   */
  fun hasPhononCompatibleCheckpoint(entries: List<HuggingFaceTreeEntry>): Boolean {
    val parsedFiles = entries.mapNotNull { entry ->
      if (!HuggingFaceClient.isSafeRelativePath(entry.path)) return@mapNotNull null
      val rawSegments = entry.path.trimStart('/').split('/').filter { it.isNotEmpty() }
      if (rawSegments.isEmpty()) return@mapNotNull null
      if (rawSegments.any { it.startsWith(".") || it == "__MACOSX" }) return@mapNotNull null
      val lowerSegments = rawSegments.map { it.lowercase() }
      TreeFileInfo(
        dirSegments = lowerSegments.dropLast(1),
        fileName = lowerSegments.last(),
      )
    }
    if (parsedFiles.isEmpty()) return false

    val filesByDir = parsedFiles.groupBy { it.dirSegments }
    val candidateDirs = linkedSetOf<List<String>>()
    candidateDirs.add(emptyList())
    candidateDirs.add(listOf("phonon", "model"))
    candidateDirs.add(listOf("phonon"))
    candidateDirs.add(listOf("model"))
    for (file in parsedFiles) {
      if (file.dirSegments.size <= 3) {
        candidateDirs.add(file.dirSegments)
      }
    }

    return candidateDirs.any { candidateDir ->
      val directFiles = filesByDir[candidateDir].orEmpty()
      if (directFiles.isEmpty()) return@any false
      val hasWeights = directFiles.any { it.fileName.endsWith(".safetensors") }
      if (!hasWeights) return@any false
      val hasConfigJson = directFiles.any { file ->
        file.fileName == "config.json" ||
          (file.fileName.endsWith(".json") && file.fileName.contains("config") && !file.fileName.contains("tokenizer"))
      }
      if (!hasConfigJson) return@any false
      val hasTokenizerJson = directFiles.any { file ->
        file.fileName == "tokenizer.json" ||
          (file.fileName.endsWith(".json") && file.fileName.contains("tokenizer") && !file.fileName.contains("config"))
      }
      if (!hasTokenizerJson) return@any false

      parsedFiles.any { entry ->
        val depthDiff = entry.dirSegments.size - candidateDir.size
        depthDiff in 1..3 &&
          entry.dirSegments.subList(0, candidateDir.size) == candidateDir &&
          entry.dirSegments[candidateDir.size] in VOICE_SUBDIR_NAMES &&
          entry.fileName.substringAfterLast('.', "") in VOICE_ASSET_EXTENSIONS
      }
    }
  }

  fun classifyPath(path: String): DownloadFileCategory {
    val segments = path.trimStart('/').split('/').filter { it.isNotEmpty() }
    if (segments.isEmpty()) return DownloadFileCategory.OTHER
    val lowerSegments = segments.map { it.lowercase() }
    val fileName = lowerSegments.last()
    val folderSegments = if (lowerSegments.size > 1) lowerSegments.dropLast(1) else emptyList()

    if (folderSegments.any { it == "samples" || it == "sample" }) {
      return DownloadFileCategory.SAMPLES
    }

    if (isScriptOrDocFile(fileName, folderSegments)) {
      return DownloadFileCategory.SCRIPTS_AND_DOCS
    }

    if (folderSegments.any { it == "prompts" || it == "prompt" }) {
      return if (fileName.endsWith(".wav")) {
        DownloadFileCategory.PROMPTS_AUDIO
      } else {
        DownloadFileCategory.OTHER
      }
    }

    if (folderSegments.any { it == "phonon" }) {
      return DownloadFileCategory.PHONON
    }

    val isAtRootOrModel = folderSegments.isEmpty() || folderSegments == listOf("model")
    if (isAtRootOrModel && isRootMetadataFile(fileName)) {
      return DownloadFileCategory.ROOT_METADATA
    }

    if (isAtRootOrModel && fileName.endsWith(".safetensors")) {
      return DownloadFileCategory.ROOT_WEIGHTS
    }

    return DownloadFileCategory.OTHER
  }

  private fun shouldInclude(
    category: DownloadFileCategory,
    path: String,
    selection: ModelDownloadSelection,
    includeFallbackWeight: Boolean,
  ): Boolean {
    val fileName = path.substringAfterLast('/')
    if (fileName.equals(".DS_Store", ignoreCase = true)) return false

    return when (category) {
      DownloadFileCategory.PHONON -> selection.includePhonon
      DownloadFileCategory.ROOT_METADATA -> selection.includeRootMetadata
      DownloadFileCategory.ROOT_WEIGHTS -> includeFallbackWeight || selection.includeOtherFiles
      DownloadFileCategory.PROMPTS_AUDIO -> selection.includePromptsAudio
      DownloadFileCategory.SAMPLES -> selection.includeSamples
      DownloadFileCategory.SCRIPTS_AND_DOCS -> selection.includeScriptsAndDocs
      DownloadFileCategory.OTHER -> selection.includeOtherFiles
    }
  }

  private fun isRootMetadataFile(fileName: String): Boolean {
    if (fileName == "tokenizer.model" || fileName == "tokenizer.json") return true
    if (fileName == "config.yaml" || fileName == "config.json" || fileName == "config.yml") return true
    if (fileName.contains("tokenizer") &&
      (fileName.endsWith(".model") || fileName.endsWith(".json"))
    ) {
      return true
    }
    if (fileName.contains("config") &&
      (fileName.endsWith(".yaml") || fileName.endsWith(".yml") || fileName.endsWith(".json"))
    ) {
      return true
    }
    return false
  }

  private fun isScriptOrDocFile(fileName: String, folderSegments: List<String>): Boolean {
    if (folderSegments.any { it == "__pycache__" || it == ".git" || it == ".github" }) {
      return true
    }
    if (fileName.endsWith(".py") || fileName.endsWith(".pyc") || fileName.endsWith(".ipynb")) {
      return true
    }
    if (fileName.startsWith("readme") || fileName.endsWith(".md") || fileName.endsWith(".rst")) {
      return true
    }
    if (
      fileName == ".gitattributes" ||
      fileName == ".gitignore" ||
      fileName.startsWith("requirements") ||
      fileName.startsWith("license")
    ) {
      return true
    }
    return false
  }
}
