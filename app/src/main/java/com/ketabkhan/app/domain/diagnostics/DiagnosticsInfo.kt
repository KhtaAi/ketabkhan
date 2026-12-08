package com.ketabkhan.app.domain.diagnostics

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.pm.PackageInfoCompat
import androidx.core.content.res.ResourcesCompat
import com.ketabkhan.app.BuildConfig
import com.ketabkhan.app.R
import com.ketabkhan.app.data.model.ModelCheckpointResolver
import com.ketabkhan.app.data.model.ModelManifest
import com.ketabkhan.app.data.pdf.CURRENT_EXTRACTION_SCHEMA_VERSION
import com.ketabkhan.app.data.tts.`native`.PhononTtsEngine
import com.ketabkhan.app.data.tts.`native`.TtsEngineProvider
import com.ketabkhan.app.domain.text.PersianDigits
import java.io.File

enum class InstallStatusKind(val persianLabel: String) {
  FRESH_INSTALL("نصب تازه"),
  UPDATED_OVER_PREVIOUS("به‌روزرسانی روی نصب قبلی"),
  UNKNOWN("نامشخص"),
}

data class FontWeightDiagnostics(
  val weightLabel: String,
  val isLoaded: Boolean,
  val statusLabel: String,
)

data class NativeEngineDiagnostics(
  val isLibraryAvailable: Boolean,
  val libraryStatusText: String,
  val pinnedTag: String,
  val pinnedCommitSha: String,
  val isModelReady: Boolean,
  val activeModelName: String?,
  val resolvedCheckpointRelativePath: String? = null,
  val identifiedVoicesCount: Int = 0,
  val declaredLanguages: List<String> = emptyList(),
  val acceptedLanguageCode: String?,
  val languageResolutionReason: String?,
  val configuredThreads: Int,
  val lastLoadTimeMs: Long? = null,
  val lastTtfaMs: Double? = null,
  val lastRtf: Double? = null,
  val lastSpeedMultiplier: Double? = null,
)

data class DiagnosticsSnapshot(
  val appName: String,
  val versionName: String,
  val versionCode: Long,
  val packageId: String,
  val deviceManufacturer: String,
  val deviceModel: String,
  val androidVersionRelease: String,
  val apiLevel: Int,
  val supportedAbis: List<String>,
  val primaryAbi: String,
  val firstInstallTimeMillis: Long,
  val lastUpdateTimeMillis: Long,
  val installStatus: InstallStatusKind,
  val fontWeights: List<FontWeightDiagnostics>,
  val importedModelsCount: Int,
  val activeModelName: String?,
  val extractionCacheSchemaVersion: Int,
  val nativeEngine: NativeEngineDiagnostics = NativeEngineDiagnostics(
    isLibraryAvailable = false,
    libraryStatusText = "غایب",
    pinnedTag = "v0.8.1",
    pinnedCommitSha = "c59d579471b6fb5d90bff307ed109b55b6e2c294",
    isModelReady = false,
    activeModelName = null,
    acceptedLanguageCode = null,
    languageResolutionReason = null,
    configuredThreads = 2,
  ),
)

object DiagnosticsCollector {

  private val TOKEN_PATTERN = Regex("hf_[A-Za-z0-9_\\-]{4,}")
  private val PRIVATE_PATH_PATTERN = Regex("(/data/[^\\s]+|/storage/[^\\s]+|/sdcard/[^\\s]+|/tmp/[^\\s]+|/var/folders/[^\\s]+|tts_models/[^\\s]+|[A-Za-z]:\\\\[^\\s]+)")

  fun collect(
    context: Context,
    models: List<ModelManifest>,
    activeModel: ModelManifest?,
    phononEngine: PhononTtsEngine? = TtsEngineProvider.currentPhononEngine(),
  ): DiagnosticsSnapshot {
    val pkgInfo = readPackageInfo(context)
    val versionName = pkgInfo?.versionName?.takeIf { it.isNotBlank() } ?: BuildConfig.VERSION_NAME
    val versionCode = pkgInfo?.let { PackageInfoCompat.getLongVersionCode(it) }
      ?: BuildConfig.VERSION_CODE.toLong()
    val firstInstall = pkgInfo?.firstInstallTime ?: 0L
    val lastUpdate = pkgInfo?.lastUpdateTime ?: 0L
    val installStatus = determineInstallStatus(firstInstall, lastUpdate)

    val abis = Build.SUPPORTED_ABIS.orEmpty().toList().filter { it.isNotBlank() }
    val primaryAbi = abis.firstOrNull().orEmpty()

    val fontWeights = listOf(
      inspectFontWeight(context, R.font.vazirmatn_regular, "وزیرمتن معمولی (Regular)"),
      inspectFontWeight(context, R.font.vazirmatn_medium, "وزیرمتن متوسط (Medium)"),
      inspectFontWeight(context, R.font.vazirmatn_bold, "وزیرمتن ضخیم (Bold)"),
    )

    val safeActiveName = activeModel?.displayName?.let { sanitizeSensitiveValue(it) }?.takeIf { it.isNotBlank() }

    val libStatus = com.ketabkhan.app.data.tts.`native`.PhononLibraryLocator.checkStatus()
    val engineDiag = phononEngine?.runtimeDiagnostics?.value
    val resolvedCheckpointRel = (
      engineDiag?.resolvedCheckpointRelativePath
        ?: activeModel?.checkpointRelativePath
        ?: activeModel?.let { manifest ->
          val root = File(manifest.rootDirPath)
          if (root.exists()) {
            val packageRoot = ModelCheckpointResolver.resolvePackageRoot(root)
            (ModelCheckpointResolver.resolve(packageRoot) as? ModelCheckpointResolver.ResolutionResult.Found)?.relativePath
          } else {
            null
          }
        }
      )?.let { sanitizeSensitiveValue(it) }?.takeIf { it.isNotBlank() }

    val identifiedVoicesCount = when {
      engineDiag != null && engineDiag.identifiedVoicesCount > 0 -> engineDiag.identifiedVoicesCount
      activeModel != null -> activeModel.voices.size
      else -> 0
    }
    val declaredLanguages = engineDiag?.declaredLanguages
      .orEmpty()
      .map { sanitizeSensitiveValue(it).trim() }
      .filter { it.isNotBlank() }
      .distinct()

    val benchmark = engineDiag?.lastBenchmarkResult?.takeIf { it.samples > 0L }
    val realSpeedMultiplier = benchmark?.speedMultiplier?.takeIf { it > 0.0 }
    val realRtf = benchmark?.realTimeFactor?.takeIf { it > 0.0 }
    val realTtfaMs = benchmark?.ttfaMs

    val isModelReady = activeModel != null
    val nativeDiag = NativeEngineDiagnostics(
      isLibraryAvailable = libStatus.isAvailable,
      libraryStatusText = if (libStatus.isAvailable) "حاضر (libptts_ffi.so)" else "غایب (طبیعی در بیلد دیباگ و وب)",
      pinnedTag = libStatus.pinnedTag,
      pinnedCommitSha = libStatus.pinnedCommitSha,
      isModelReady = isModelReady,
      activeModelName = safeActiveName,
      resolvedCheckpointRelativePath = resolvedCheckpointRel,
      identifiedVoicesCount = identifiedVoicesCount,
      declaredLanguages = declaredLanguages,
      acceptedLanguageCode = engineDiag?.acceptedLanguageCode?.let { sanitizeSensitiveValue(it) },
      languageResolutionReason = engineDiag?.languageResolutionReason?.let { sanitizeSensitiveValue(it) },
      configuredThreads = engineDiag?.configuredThreads ?: 2,
      lastLoadTimeMs = engineDiag?.modelLoadTimeMs,
      lastTtfaMs = realTtfaMs,
      lastRtf = realRtf,
      lastSpeedMultiplier = realSpeedMultiplier,
    )

    return DiagnosticsSnapshot(
      appName = context.getString(R.string.app_name),
      versionName = versionName,
      versionCode = versionCode,
      packageId = context.packageName.ifBlank { BuildConfig.APPLICATION_ID },
      deviceManufacturer = Build.MANUFACTURER.orEmpty().ifBlank { "نامشخص" },
      deviceModel = Build.MODEL.orEmpty().ifBlank { "نامشخص" },
      androidVersionRelease = Build.VERSION.RELEASE.orEmpty().ifBlank { "نامشخص" },
      apiLevel = Build.VERSION.SDK_INT,
      supportedAbis = abis,
      primaryAbi = primaryAbi,
      firstInstallTimeMillis = firstInstall,
      lastUpdateTimeMillis = lastUpdate,
      installStatus = installStatus,
      fontWeights = fontWeights,
      importedModelsCount = models.size,
      activeModelName = safeActiveName,
      extractionCacheSchemaVersion = CURRENT_EXTRACTION_SCHEMA_VERSION,
      nativeEngine = nativeDiag,
    )
  }

  fun determineInstallStatus(
    firstInstallTimeMillis: Long,
    lastUpdateTimeMillis: Long,
  ): InstallStatusKind {
    if (firstInstallTimeMillis <= 0L || lastUpdateTimeMillis <= 0L) {
      return InstallStatusKind.UNKNOWN
    }
    return if (lastUpdateTimeMillis > firstInstallTimeMillis) {
      InstallStatusKind.UPDATED_OVER_PREVIOUS
    } else {
      InstallStatusKind.FRESH_INSTALL
    }
  }

  fun formatSupportedAbisLine(supportedAbis: List<String>, primaryAbi: String): String {
    if (supportedAbis.isEmpty()) return "نامشخص"
    return supportedAbis.joinToString("، ") { abi ->
      if (abi == primaryAbi) "$abi (اصلی)" else abi
    }
  }

  fun formatCheckpointRelativePathLabel(relativePath: String?): String {
    val safe = relativePath?.let { sanitizeSensitiveValue(it) }?.trim()
    return when {
      safe.isNullOrEmpty() -> "حل‌نشده"
      safe == ModelCheckpointResolver.ROOT_RELATIVE_PATH -> "ریشهٔ بسته (.)"
      else -> safe
    }
  }

  fun formatClipboardReport(snapshot: DiagnosticsSnapshot): String {
    val installDate = if (snapshot.firstInstallTimeMillis > 0L) {
      PersianDigits.formatPersianDate(snapshot.firstInstallTimeMillis)
    } else {
      "نامشخص"
    }
    val updateDate = if (snapshot.lastUpdateTimeMillis > 0L) {
      PersianDigits.formatPersianDate(snapshot.lastUpdateTimeMillis)
    } else {
      "نامشخص"
    }
    val activeModelLabel = snapshot.activeModelName?.let { sanitizeSensitiveValue(it) }?.takeIf { it.isNotBlank() }
      ?: "انتخاب نشده"
    val languagesText = if (snapshot.nativeEngine.declaredLanguages.isEmpty()) {
      "هنوز بارگذاری نشده"
    } else {
      snapshot.nativeEngine.declaredLanguages.joinToString("، ")
    }

    val rawReport = buildString {
      appendLine("گزارش تشخیص ${snapshot.appName}")
      appendLine("نسخهٔ برنامه: ${PersianDigits.toPersianDigits(snapshot.versionName)} (کد نسخه: ${PersianDigits.formatLong(snapshot.versionCode)})")
      appendLine("شناسهٔ بسته: ${snapshot.packageId}")
      appendLine("دستگاه: ${snapshot.deviceManufacturer} ${snapshot.deviceModel}")
      appendLine("اندروید: ${PersianDigits.toPersianDigits(snapshot.androidVersionRelease)} (سطح API: ${PersianDigits.formatInt(snapshot.apiLevel)})")
      appendLine("معماری‌ها (ABI): ${formatSupportedAbisLine(snapshot.supportedAbis, snapshot.primaryAbi)}")
      appendLine("وضعیت نصب: ${snapshot.installStatus.persianLabel}")
      appendLine("زمان نصب اولیه: $installDate")
      appendLine("زمان آخرین به‌روزرسانی: $updateDate")
      appendLine("وضعیت فونت وزیرمتن:")
      snapshot.fontWeights.forEach { font ->
        appendLine("  - ${font.weightLabel}: ${font.statusLabel}")
      }
      appendLine("تعداد مدل‌های صوتی: ${PersianDigits.formatInt(snapshot.importedModelsCount)}")
      appendLine("مدل فعال: $activeModelLabel")
      appendLine("موتور صوتی نیتیو (Phonon):")
      appendLine("  - وضعیت کتابخانه: ${snapshot.nativeEngine.libraryStatusText}")
      appendLine("  - تگ و commit پین‌شده: ${snapshot.nativeEngine.pinnedTag} (${snapshot.nativeEngine.pinnedCommitSha.take(7)})")
      appendLine("  - آمادگی مدل: ${if (snapshot.nativeEngine.isModelReady) "آماده" else "عدم آمادگی"}")
      appendLine("  - مسیر نسبی چک‌پوینت: ${formatCheckpointRelativePathLabel(snapshot.nativeEngine.resolvedCheckpointRelativePath)}")
      appendLine("  - تعداد صداهای شناسایی‌شده: ${PersianDigits.formatInt(snapshot.nativeEngine.identifiedVoicesCount)}")
      appendLine("  - زبان‌های اعلام‌شدهٔ موتور: $languagesText")
      appendLine("  - کد زبان پذیرفته‌شده: ${snapshot.nativeEngine.acceptedLanguageCode ?: "هنوز بارگذاری نشده (پیش‌فرض fa -> none)"}")
      if (!snapshot.nativeEngine.languageResolutionReason.isNullOrBlank()) {
        appendLine("  - توضیح کد زبان: ${snapshot.nativeEngine.languageResolutionReason}")
      }
      appendLine("  - رشته‌های پردازشی: ${PersianDigits.formatInt(snapshot.nativeEngine.configuredThreads)} رشته")
      if (snapshot.nativeEngine.lastLoadTimeMs != null) {
        appendLine("  - زمان بارگذاری مدل: ${PersianDigits.formatLong(snapshot.nativeEngine.lastLoadTimeMs)} میلی‌ثانیه")
      }
      if (snapshot.nativeEngine.lastTtfaMs != null) {
        appendLine("  - تأخیر نخستین صدا (TTFA): ${PersianDigits.formatFloat(snapshot.nativeEngine.lastTtfaMs.toFloat(), 1)} میلی‌ثانیه")
      }
      if (snapshot.nativeEngine.lastSpeedMultiplier != null) {
        appendLine("  - ضریب سرعت نسبت به زمان واقعی: ${PersianDigits.formatFloat(snapshot.nativeEngine.lastSpeedMultiplier.toFloat(), 2)} برابر")
      }
      append("نسخهٔ schema کش استخراج: ${PersianDigits.formatInt(snapshot.extractionCacheSchemaVersion)}")
    }
    return sanitizeSensitiveValue(rawReport)
  }

  fun sanitizeSensitiveValue(input: String): String {
    if (input.isEmpty()) return input
    return input
      .replace(TOKEN_PATTERN, "[محرمانه]")
      .replace(PRIVATE_PATH_PATTERN, "[مسیر پنهان‌شده]")
  }

  private fun inspectFontWeight(
    context: Context,
    fontResId: Int,
    label: String,
  ): FontWeightDiagnostics {
    val rawValid = runCatching {
      context.resources.openRawResource(fontResId).use { stream ->
        val header = ByteArray(4)
        val read = stream.read(header)
        read == 4 && isValidSfntHeader(header)
      }
    }.getOrDefault(false)

    val typefaceLoaded = runCatching {
      ResourcesCompat.getFont(context, fontResId) != null
    }.getOrDefault(false)

    val isRobolectric = Build.FINGERPRINT.contains("robolectric", ignoreCase = true)
    val loaded = if (isRobolectric) rawValid else (rawValid && typefaceLoaded)

    return FontWeightDiagnostics(
      weightLabel = label,
      isLoaded = loaded,
      statusLabel = if (loaded) "بارگذاری‌شده" else "خطا در بارگذاری",
    )
  }

  private fun isValidSfntHeader(header: ByteArray): Boolean {
    if (header.size < 4) return false
    val b0 = header[0].toInt() and 0xFF
    val b1 = header[1].toInt() and 0xFF
    val b2 = header[2].toInt() and 0xFF
    val b3 = header[3].toInt() and 0xFF
    val ascii = String(header, 0, 4, Charsets.US_ASCII)
    return (b0 == 0x00 && b1 == 0x01 && b2 == 0x00 && b3 == 0x00) ||
      ascii == "OTTO" ||
      ascii == "true" ||
      ascii == "ttcf"
  }

  @Suppress("DEPRECATION")
  private fun readPackageInfo(context: Context): PackageInfo? {
    return runCatching {
      val pm = context.packageManager
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        pm.getPackageInfo(context.packageName, PackageManager.PackageInfoFlags.of(0L))
      } else {
        pm.getPackageInfo(context.packageName, 0)
      }
    }.getOrNull()
  }
}
