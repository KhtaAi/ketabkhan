package com.ketabkhan.app.ui.diagnostics

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.SystemUpdateAlt
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ketabkhan.app.domain.diagnostics.DiagnosticsCollector
import com.ketabkhan.app.domain.diagnostics.DiagnosticsSnapshot
import com.ketabkhan.app.domain.diagnostics.InstallStatusKind
import com.ketabkhan.app.domain.text.PersianDigits
import com.ketabkhan.app.ui.components.KetabkhanPrimaryButton

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DiagnosticsScreen(
  viewModel: DiagnosticsViewModel,
  onNavigateBack: () -> Unit,
) {
  val snapshot by viewModel.snapshot.collectAsStateWithLifecycle()
  val context = LocalContext.current
  var copiedMessage by remember { mutableStateOf<String?>(null) }

  val copyReport: () -> Unit = {
    val report = viewModel.buildClipboardReport()
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
    clipboard?.setPrimaryClip(ClipData.newPlainText("گزارش تشخیص کتابخوان", report))
    copiedMessage = "گزارش تشخیص با موفقیت در کلیپ‌بورد کپی شد."
  }

  Scaffold(
    topBar = {
      TopAppBar(
        title = {
          Text(
            text = "درباره و تشخیص",
            style = MaterialTheme.typography.titleLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        },
        navigationIcon = {
          IconButton(
            onClick = onNavigateBack,
            modifier = Modifier
              .minimumInteractiveComponentSize()
              .testTag("diagnostics_back_button"),
          ) {
            Icon(
              imageVector = Icons.AutoMirrored.Filled.ArrowBack,
              contentDescription = "بازگشت",
            )
          }
        },
        colors = TopAppBarDefaults.topAppBarColors(
          containerColor = MaterialTheme.colorScheme.background,
        ),
      )
    },
    bottomBar = {
      Surface(
        tonalElevation = 3.dp,
        color = MaterialTheme.colorScheme.surface,
      ) {
        Box(
          modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 16.dp, vertical = 12.dp),
          contentAlignment = Alignment.Center,
        ) {
          KetabkhanPrimaryButton(
            text = "کپی گزارش تشخیص",
            onClick = copyReport,
            icon = Icons.Default.ContentCopy,
            modifier = Modifier
              .fillMaxWidth()
              .widthIn(max = 640.dp)
              .testTag("copy_diagnostics_button"),
          )
        }
      }
    },
  ) { innerPadding ->
    Box(
      modifier = Modifier
        .fillMaxSize()
        .padding(innerPadding),
      contentAlignment = Alignment.TopCenter,
    ) {
      LazyColumn(
        modifier = Modifier
          .fillMaxSize()
          .widthIn(max = 680.dp)
          .testTag("diagnostics_list"),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        item(key = "copied_feedback") {
          AnimatedVisibility(visible = copiedMessage != null) {
            copiedMessage?.let { msg ->
              Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.primaryContainer,
                modifier = Modifier
                  .fillMaxWidth()
                  .testTag("diagnostics_copied_banner"),
              ) {
                Row(
                  modifier = Modifier.padding(14.dp),
                  horizontalArrangement = Arrangement.spacedBy(10.dp),
                  verticalAlignment = Alignment.CenterVertically,
                ) {
                  Icon(
                    imageVector = Icons.Default.CheckCircle,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(20.dp),
                  )
                  Text(
                    text = msg,
                    style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                  )
                }
              }
            }
          }
        }

        item(key = "app_identity_card") {
          DiagnosticsSectionCard(
            title = "مشخصات برنامه",
            icon = Icons.Default.Info,
          ) {
            DiagnosticsRow(
              label = "نام برنامه",
              value = snapshot.appName,
            )
            DiagnosticsRow(
              label = "نسخهٔ در حال اجرا",
              value = "${PersianDigits.toPersianDigits(snapshot.versionName)} (کد ${PersianDigits.formatLong(snapshot.versionCode)})",
            )
            DiagnosticsRow(
              label = "شناسهٔ بسته",
              value = snapshot.packageId,
            )
            DiagnosticsRow(
              label = "نسخهٔ schema کش استخراج",
              value = PersianDigits.formatInt(snapshot.extractionCacheSchemaVersion),
            )
          }
        }

        item(key = "install_status_card") {
          InstallHistoryCard(snapshot = snapshot)
        }

        item(key = "device_abi_card") {
          DeviceAndAbiCard(snapshot = snapshot)
        }

        item(key = "font_status_card") {
          DiagnosticsSectionCard(
            title = "وضعیت فونت وزیرمتن",
            icon = Icons.Default.TextFields,
          ) {
            snapshot.fontWeights.forEachIndexed { index, item ->
              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
              ) {
                Text(
                  text = item.weightLabel,
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onSurface,
                  modifier = Modifier.weight(1f),
                )
                Row(
                  verticalAlignment = Alignment.CenterVertically,
                  horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                  Icon(
                    imageVector = if (item.isLoaded) Icons.Default.CheckCircle else Icons.Default.ErrorOutline,
                    contentDescription = null,
                    tint = if (item.isLoaded) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(16.dp),
                  )
                  Text(
                    text = item.statusLabel,
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                    color = if (item.isLoaded) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                  )
                }
              }
              if (index < snapshot.fontWeights.lastIndex) {
                HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
              }
            }
          }
        }

        item(key = "models_status_card") {
          DiagnosticsSectionCard(
            title = "مدل‌های صوتی فارسی",
            icon = Icons.Default.RecordVoiceOver,
            modifier = Modifier.testTag("diagnostics_models_card"),
          ) {
            DiagnosticsRow(
              label = "تعداد مدل‌های ایمپورت‌شده",
              value = PersianDigits.formatInt(snapshot.importedModelsCount),
            )
            DiagnosticsRow(
              label = "نام مدل فعال",
              value = snapshot.activeModelName ?: "مدلی انتخاب نشده است",
            )
          }
        }

        item(key = "native_engine_card") {
          DiagnosticsSectionCard(
            title = "موتور صوتی نیتیو (Phonon)",
            icon = Icons.Default.GraphicEq,
            modifier = Modifier.testTag("diagnostics_native_engine_card"),
          ) {
            val engine = snapshot.nativeEngine
            DiagnosticsRow(
              label = "وضعیت کتابخانهٔ نیتیو",
              value = engine.libraryStatusText,
            )
            DiagnosticsRow(
              label = "تگ و commit بالادستی پین‌شده",
              value = "${engine.pinnedTag} (${engine.pinnedCommitSha.take(7)})",
            )
            DiagnosticsRow(
              label = "وضعیت آمادگی مدل فعال",
              value = if (engine.isModelReady) "آماده (${engine.activeModelName ?: "انتخاب‌شده"})" else "مدلی آماده نیست",
            )
            DiagnosticsRow(
              label = "مسیر نسبی چک‌پوینت",
              value = DiagnosticsCollector.formatCheckpointRelativePathLabel(engine.resolvedCheckpointRelativePath),
              modifier = Modifier.testTag("diagnostics_checkpoint_relative_path"),
            )
            DiagnosticsRow(
              label = "تعداد صداهای شناسایی‌شده",
              value = PersianDigits.formatInt(engine.identifiedVoicesCount),
              modifier = Modifier.testTag("diagnostics_identified_voices_count"),
            )
            DiagnosticsRow(
              label = "زبان‌های اعلام‌شدهٔ موتور",
              value = if (engine.declaredLanguages.isEmpty()) {
                "هنوز بارگذاری نشده"
              } else {
                engine.declaredLanguages.joinToString("، ")
              },
              modifier = Modifier.testTag("diagnostics_declared_languages"),
            )
            DiagnosticsRow(
              label = "کد زبان پذیرفته‌شده",
              value = engine.acceptedLanguageCode ?: "هنوز بارگذاری نشده (پیش‌فرض fa -> none)",
            )
            if (engine.languageResolutionReason != null) {
              DiagnosticsRow(
                label = "توضیح کد زبان",
                value = engine.languageResolutionReason,
              )
            }
            DiagnosticsRow(
              label = "تعداد رشته‌های پردازشی",
              value = "${PersianDigits.formatInt(engine.configuredThreads)} رشته (RAYON_NUM_THREADS)",
            )
            if (engine.lastLoadTimeMs != null) {
              DiagnosticsRow(
                label = "زمان آخرین بارگذاری مدل",
                value = "${PersianDigits.formatLong(engine.lastLoadTimeMs)} میلی‌ثانیه",
              )
            }
            if (engine.lastTtfaMs != null) {
              DiagnosticsRow(
                label = "تأخیر تا نخستین صدا (TTFA)",
                value = "${PersianDigits.formatFloat(engine.lastTtfaMs.toFloat(), 1)} میلی‌ثانیه",
              )
            }
            if (engine.lastSpeedMultiplier != null) {
              DiagnosticsRow(
                label = "ضریب سرعت نسبت به زمان واقعی",
                value = "${PersianDigits.formatFloat(engine.lastSpeedMultiplier.toFloat(), 2)} برابر سرعت واقعی",
              )
            }
          }
        }

        item(key = "privacy_note") {
          Text(
            text = "این صفحه هیچ دادهٔ حساس، توکن شخصی یا مسیر فایل‌های خصوصی دستگاه را نمایش یا ذخیره نمی‌کند.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
          )
        }
      }
    }
  }
}

@Composable
private fun InstallHistoryCard(snapshot: DiagnosticsSnapshot) {
  DiagnosticsSectionCard(
    title = "وضعیت نصب و به‌روزرسانی",
    icon = Icons.Default.SystemUpdateAlt,
  ) {
    val badgeColor = when (snapshot.installStatus) {
      InstallStatusKind.UPDATED_OVER_PREVIOUS -> MaterialTheme.colorScheme.primaryContainer
      InstallStatusKind.FRESH_INSTALL -> MaterialTheme.colorScheme.secondaryContainer
      InstallStatusKind.UNKNOWN -> MaterialTheme.colorScheme.surfaceContainerHigh
    }
    val badgeTextColor = when (snapshot.installStatus) {
      InstallStatusKind.UPDATED_OVER_PREVIOUS -> MaterialTheme.colorScheme.onPrimaryContainer
      InstallStatusKind.FRESH_INSTALL -> MaterialTheme.colorScheme.onSecondaryContainer
      InstallStatusKind.UNKNOWN -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    Surface(
      shape = RoundedCornerShape(12.dp),
      color = badgeColor,
      modifier = Modifier.testTag("diagnostics_install_status_badge"),
    ) {
      Text(
        text = snapshot.installStatus.persianLabel,
        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
        color = badgeTextColor,
        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
      )
    }

    Spacer(modifier = Modifier.height(4.dp))
    DiagnosticsRow(
      label = "زمان نصب اولیه",
      value = if (snapshot.firstInstallTimeMillis > 0L) {
        PersianDigits.formatPersianDate(snapshot.firstInstallTimeMillis)
      } else {
        "نامشخص"
      },
    )
    DiagnosticsRow(
      label = "زمان آخرین به‌روزرسانی",
      value = if (snapshot.lastUpdateTimeMillis > 0L) {
        PersianDigits.formatPersianDate(snapshot.lastUpdateTimeMillis)
      } else {
        "نامشخص"
      },
    )
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DeviceAndAbiCard(snapshot: DiagnosticsSnapshot) {
  DiagnosticsSectionCard(
    title = "دستگاه و معماری (ABI)",
    icon = Icons.Default.Memory,
  ) {
    DiagnosticsRow(
      label = "سازنده و مدل",
      value = "${snapshot.deviceManufacturer} ${snapshot.deviceModel}",
    )
    DiagnosticsRow(
      label = "اندروید و سطح API",
      value = "اندروید ${PersianDigits.toPersianDigits(snapshot.androidVersionRelease)} • API ${PersianDigits.formatInt(snapshot.apiLevel)}",
    )
    Text(
      text = "ABIهای پشتیبانی‌شده:",
      style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    if (snapshot.supportedAbis.isEmpty()) {
      Text(
        text = "نامشخص",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    } else {
      FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.testTag("diagnostics_abis_row"),
      ) {
        snapshot.supportedAbis.forEach { abi ->
          val isPrimary = abi == snapshot.primaryAbi
          Surface(
            shape = RoundedCornerShape(10.dp),
            color = if (isPrimary) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
          ) {
            Text(
              text = if (isPrimary) "$abi (ABI اصلی)" else abi,
              style = MaterialTheme.typography.labelSmall.copy(
                fontWeight = if (isPrimary) FontWeight.Bold else FontWeight.Medium,
              ),
              color = if (isPrimary) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
              modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            )
          }
        }
      }
    }
  }
}

@Composable
private fun DiagnosticsSectionCard(
  title: String,
  icon: ImageVector,
  modifier: Modifier = Modifier,
  content: @Composable () -> Unit,
) {
  Card(
    shape = RoundedCornerShape(20.dp),
    colors = CardDefaults.cardColors(
      containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    ),
    modifier = modifier.fillMaxWidth(),
  ) {
    Column(
      modifier = Modifier.padding(16.dp),
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Icon(
          imageVector = icon,
          contentDescription = null,
          tint = MaterialTheme.colorScheme.primary,
          modifier = Modifier.size(20.dp),
        )
        Text(
          text = title,
          style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
          color = MaterialTheme.colorScheme.primary,
        )
      }
      content()
    }
  }
}

@Composable
private fun DiagnosticsRow(
  label: String,
  value: String,
  modifier: Modifier = Modifier,
) {
  Row(
    modifier = modifier.fillMaxWidth(),
    horizontalArrangement = Arrangement.SpaceBetween,
    verticalAlignment = Alignment.Top,
  ) {
    Text(
      text = label,
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      modifier = Modifier.weight(0.45f),
    )
    Text(
      text = value,
      style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
      color = MaterialTheme.colorScheme.onSurface,
      modifier = Modifier.weight(0.55f),
    )
  }
}
