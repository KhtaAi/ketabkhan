package com.ketabkhan.app.data.model.remote

enum class DownloadFileCategory(val persianLabel: String) {
  PHONON("پوشهٔ phonon (مدل و پیکربندی)"),
  PROMPTS_AUDIO("صداهای مرجع (prompts)"),
  SAMPLES("نمونه‌های آزمایشی (samples)"),
  SCRIPTS_AND_DOCS("فایل‌های پایتون و مستندات"),
  OTHER("سایر فایل‌های مخزن"),
}

data class ModelDownloadSelection(
  val includePhonon: Boolean = true,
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
) {
  val totalSelectedBytes: Long
    get() = selectedFiles.sumOf { it.sizeBytes.coerceAtLeast(0L) }

  val totalExcludedBytes: Long
    get() = excludedFiles.sumOf { it.sizeBytes.coerceAtLeast(0L) }
}

/**
 * Classifies Hugging Face repository tree files and builds a filtered download plan.
 * Defaults keep only `phonon/` assets and `.wav` files under `prompts/`,
 * while excluding `samples/`, Python files, and README/docs.
 */
object ModelDownloadPlanner {

  fun buildPlan(
    repoId: String,
    revision: String,
    entries: List<HuggingFaceTreeEntry>,
    selection: ModelDownloadSelection = ModelDownloadSelection(),
  ): ModelDownloadPlan {
    val selected = mutableListOf<PlannedDownloadFile>()
    val excluded = mutableListOf<PlannedDownloadFile>()

    for (entry in entries) {
      if (!HuggingFaceClient.isSafeRelativePath(entry.path)) continue
      val category = classifyPath(entry.path)
      val planned = PlannedDownloadFile(
        remotePath = entry.path,
        sizeBytes = entry.sizeBytes.coerceAtLeast(0L),
        sha256 = entry.sha256,
        xetHash = entry.xetHash,
        category = category,
      )
      if (shouldInclude(category, entry.path, selection)) {
        selected += planned
      } else {
        excluded += planned
      }
    }

    return ModelDownloadPlan(
      repoId = repoId,
      revision = revision,
      selectedFiles = selected.sortedBy { it.remotePath },
      excludedFiles = excluded.sortedBy { it.remotePath },
      selection = selection,
    )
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

    return DownloadFileCategory.OTHER
  }

  private fun shouldInclude(
    category: DownloadFileCategory,
    path: String,
    selection: ModelDownloadSelection,
  ): Boolean {
    val fileName = path.substringAfterLast('/')
    if (fileName.equals(".DS_Store", ignoreCase = true)) return false

    return when (category) {
      DownloadFileCategory.PHONON -> selection.includePhonon
      DownloadFileCategory.PROMPTS_AUDIO -> selection.includePromptsAudio
      DownloadFileCategory.SAMPLES -> selection.includeSamples
      DownloadFileCategory.SCRIPTS_AND_DOCS -> selection.includeScriptsAndDocs
      DownloadFileCategory.OTHER -> selection.includeOtherFiles
    }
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
    if (fileName == ".gitattributes" || fileName == ".gitignore" || fileName.startsWith("requirements") || fileName.startsWith("license")) {
      return true
    }
    return false
  }
}
