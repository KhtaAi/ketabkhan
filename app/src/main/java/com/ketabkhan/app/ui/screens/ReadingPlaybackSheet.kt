package com.ketabkhan.app.ui.screens

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.view.WindowManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Hearing
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SheetState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ketabkhan.app.data.pdf.DocumentBlockType
import com.ketabkhan.app.domain.reading.PlaybackState
import com.ketabkhan.app.domain.reading.ReadingItem
import com.ketabkhan.app.domain.reading.ReadingPlan
import com.ketabkhan.app.domain.reading.SingleSentenceTestMetrics
import com.ketabkhan.app.domain.text.PersianDigits
import com.ketabkhan.app.domain.tts.TtsVoice
import com.ketabkhan.app.ui.components.ErrorBanner
import com.ketabkhan.app.ui.components.KetabkhanPrimaryButton
import com.ketabkhan.app.ui.components.KetabkhanSecondaryButton

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReadingPlaybackSheet(
  viewModel: BookViewModel,
  onDismiss: () -> Unit,
  sheetState: SheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
) {
  val playbackState by viewModel.playbackState.collectAsStateWithLifecycle()
  val testMetrics by viewModel.playbackTestMetrics.collectAsStateWithLifecycle()
  val availableVoices by viewModel.availableVoices.collectAsStateWithLifecycle()
  val selectedVoice by viewModel.selectedVoice.collectAsStateWithLifecycle()
  val configuredThreads = viewModel.configuredThreads
  val uiState by viewModel.uiState.collectAsStateWithLifecycle()

  val loaded = uiState as? BookUiState.Loaded
  val readingPlan = loaded?.rangeSummary?.readingPlan ?: ReadingPlan(emptyList(), emptyList(), 1, 1)

  // Keep screen on during playback (no special permissions needed)
  val isAudioActive = playbackState is PlaybackState.Playing || playbackState is PlaybackState.Synthesizing
  KeepScreenOn(enabled = isAudioActive)

  ModalBottomSheet(
    onDismissRequest = onDismiss,
    sheetState = sheetState,
    shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
    containerColor = MaterialTheme.colorScheme.surface,
    modifier = Modifier.testTag("reading_playback_sheet"),
  ) {
    Box(
      modifier = Modifier
        .fillMaxWidth()
        .navigationBarsPadding(),
      contentAlignment = Alignment.TopCenter,
    ) {
      LazyColumn(
        modifier = Modifier
          .fillMaxWidth()
          .widthIn(max = 640.dp)
          .padding(horizontal = 20.dp, vertical = 8.dp),
        contentPadding = PaddingValues(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
      ) {
        item(key = "sheet_header") {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
              Icon(
                imageVector = Icons.Default.GraphicEq,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(24.dp),
              )
              Text(
                text = "پخش صوتی کتاب",
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface,
              )
            }
            IconButton(
              onClick = onDismiss,
              modifier = Modifier
                .minimumInteractiveComponentSize()
                .testTag("playback_sheet_close_button"),
            ) {
              Icon(
                imageVector = Icons.Default.Close,
                contentDescription = "بستن",
              )
            }
          }
        }

        item(key = "voice_selection") {
          VoiceSelectionSection(
            voices = availableVoices,
            selectedVoice = selectedVoice,
            onSelectVoice = { viewModel.selectVoice(it) },
          )
        }

        item(key = "threads_selection") {
          ThreadSelectionSection(
            configuredThreads = configuredThreads,
            onSelectThreads = { viewModel.setThreadCount(it) },
          )
        }

        item(key = "sample_test_action") {
          SampleSentenceTestSection(
            playbackState = playbackState,
            testMetrics = testMetrics,
            onTestClick = { viewModel.testSampleSentence() },
          )
        }

        if (playbackState is PlaybackState.Error) {
          item(key = "playback_error") {
            ErrorBanner(
              message = (playbackState as PlaybackState.Error).message,
              onDismiss = { viewModel.stopReadingPlayback() },
            )
          }
        }

        item(key = "current_progress_card") {
          CurrentItemProgressCard(
            playbackState = playbackState,
            readingPlan = readingPlan,
          )
        }

        item(key = "controls_row") {
          PlaybackControlsRow(
            playbackState = playbackState,
            readingPlan = readingPlan,
            onStart = { viewModel.startReadingPlayback() },
            onPause = { viewModel.pauseReadingPlayback() },
            onResume = { viewModel.resumeReadingPlayback() },
            onStop = { viewModel.stopReadingPlayback() },
          )
        }

        item(key = "export_mp3_row") {
          Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(4.dp),
          ) {
            KetabkhanSecondaryButton(
              text = "خروجی MP3",
              icon = Icons.Default.AudioFile,
              onClick = {},
              enabled = false,
              modifier = Modifier
                .fillMaxWidth()
                .testTag("playback_export_mp3_disabled_button"),
            )
            Text(
              text = "خروجی MP3 در مرحلهٔ بعد فعال می‌شود.",
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              modifier = Modifier.padding(horizontal = 4.dp),
            )
          }
        }
      }
    }
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun VoiceSelectionSection(
  voices: List<TtsVoice>,
  selectedVoice: TtsVoice?,
  onSelectVoice: (String) -> Unit,
) {
  Column(
    modifier = Modifier.fillMaxWidth(),
    verticalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    Row(
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      Icon(
        imageVector = Icons.Default.RecordVoiceOver,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.primary,
        modifier = Modifier.size(18.dp),
      )
      Text(
        text = "انتخاب صدای گوینده",
        style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.primary,
      )
    }

    if (voices.isEmpty()) {
      Text(
        text = "صدایی در مدل بارگذاری نشده است؛ از صدای پیش‌فرض استفاده می‌شود.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    } else {
      FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier
          .fillMaxWidth()
          .testTag("playback_voices_flow"),
      ) {
        voices.forEach { voice ->
          val isSelected = voice.id == selectedVoice?.id
          Surface(
            shape = RoundedCornerShape(12.dp),
            color = if (isSelected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier = Modifier
              .clip(RoundedCornerShape(12.dp))
              .clickable(role = Role.RadioButton) { onSelectVoice(voice.id) }
              .minimumInteractiveComponentSize()
              .testTag("voice_option_${voice.id}"),
          ) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(6.dp),
              modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
            ) {
              if (isSelected) {
                Icon(
                  imageVector = Icons.Default.CheckCircle,
                  contentDescription = null,
                  tint = MaterialTheme.colorScheme.onPrimaryContainer,
                  modifier = Modifier.size(16.dp),
                )
              }
              Text(
                text = voice.displayName,
                style = MaterialTheme.typography.bodyMedium.copy(
                  fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                ),
                color = if (isSelected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
              )
            }
          }
        }
      }
    }
  }
}

@Composable
private fun ThreadSelectionSection(
  configuredThreads: Int,
  onSelectThreads: (Int) -> Unit,
) {
  Column(
    modifier = Modifier.fillMaxWidth(),
    verticalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    Row(
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      Icon(
        imageVector = Icons.Default.Memory,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.primary,
        modifier = Modifier.size(18.dp),
      )
      Text(
        text = "تعداد رشته‌های پردازشی (Rayon)",
        style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.primary,
      )
    }

    Row(
      horizontalArrangement = Arrangement.spacedBy(8.dp),
      modifier = Modifier
        .fillMaxWidth()
        .testTag("threads_selector_row"),
    ) {
      listOf(1, 2, 4).forEach { count ->
        val isSelected = count == configuredThreads
        val label = when (count) {
          1 -> "۱ رشته"
          2 -> "۲ رشته (پیش‌فرض)"
          4 -> "۴ رشته (سریع)"
          else -> "$count رشته"
        }
        Surface(
          shape = RoundedCornerShape(12.dp),
          color = if (isSelected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
          modifier = Modifier
            .weight(1f)
            .clip(RoundedCornerShape(12.dp))
            .clickable(role = Role.RadioButton) { onSelectThreads(count) }
            .minimumInteractiveComponentSize()
            .testTag("threads_$count"),
        ) {
          Box(
            modifier = Modifier.padding(vertical = 10.dp, horizontal = 6.dp),
            contentAlignment = Alignment.Center,
          ) {
            Text(
              text = label,
              style = MaterialTheme.typography.labelMedium.copy(
                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
              ),
              color = if (isSelected) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurface,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
          }
        }
      }
    }
  }
}

@Composable
private fun SampleSentenceTestSection(
  playbackState: PlaybackState,
  testMetrics: SingleSentenceTestMetrics?,
  onTestClick: () -> Unit,
) {
  val isTesting = playbackState is PlaybackState.LoadingModel ||
    (playbackState is PlaybackState.Synthesizing && (playbackState as PlaybackState.Synthesizing).currentItem.sourceBlockId == "sample_test")

  Card(
    shape = RoundedCornerShape(20.dp),
    colors = CardDefaults.cardColors(
      containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    ),
    modifier = Modifier.fillMaxWidth(),
  ) {
    Column(
      modifier = Modifier.padding(16.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          Icon(
            imageVector = Icons.Default.Hearing,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(20.dp),
          )
          Text(
            text = "آزمایش کیفیت و سرعت",
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
            color = MaterialTheme.colorScheme.primary,
          )
        }
        if (isTesting) {
          CircularProgressIndicator(
            modifier = Modifier.size(20.dp),
            strokeWidth = 2.dp,
          )
        }
      }

      Text(
        text = "برای اطمینان از صحت بارگذاری مدل و اندازهٔ تأخیر، یک جملهٔ آزمایشی را با صدای انتخاب‌شده سنتز و پخش کنید.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )

      OutlinedButton(
        onClick = onTestClick,
        enabled = !isTesting,
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier
          .fillMaxWidth()
          .height(50.dp)
          .testTag("test_sample_sentence_button"),
      ) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          Icon(
            imageVector = Icons.Default.PlayArrow,
            contentDescription = null,
            modifier = Modifier.size(18.dp),
          )
          Text(
            text = if (isTesting) "در حال آزمایش..." else "آزمایش یک جمله",
            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
          )
        }
      }

      Surface(
        shape = RoundedCornerShape(14.dp),
        color = if (testMetrics != null) {
          MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f)
        } else {
          MaterialTheme.colorScheme.surfaceContainerHigh
        },
        modifier = Modifier
          .fillMaxWidth()
          .testTag("test_sentence_metrics_banner"),
      ) {
        if (testMetrics == null) {
          Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
          ) {
            Text(
              text = "نتایج آزمایش صوتی",
              style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
              color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
              text = "هنوز اندازه‌گیری نشده است",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              modifier = Modifier.testTag("test_sentence_metrics_empty"),
            )
          }
        } else {
          Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            Text(
              text = "نتایج آزمایش صوتی (${testMetrics.voiceName}):",
              style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
              color = MaterialTheme.colorScheme.onPrimaryContainer,
            )
            MetricRow(
              label = "زمان بارگذاری مدل:",
              value = "${PersianDigits.formatLong(testMetrics.modelLoadTimeMs)} میلی‌ثانیه",
              icon = Icons.Default.Timer,
            )
            MetricRow(
              label = "تأخیر تا نخستین صدا (TTFA):",
              value = "${PersianDigits.formatFloat(testMetrics.ttfaMs.toFloat(), 0)} میلی‌ثانیه",
              icon = Icons.Default.Speed,
            )
            MetricRow(
              label = "ضریب سرعت نسبت به زمان واقعی:",
              value = "${PersianDigits.formatFloat(testMetrics.speedMultiplier.toFloat(), 2)} برابر سرعت واقعی",
              icon = Icons.Default.GraphicEq,
            )
          }
        }
      }
    }
  }
}

@Composable
private fun MetricRow(
  label: String,
  value: String,
  icon: ImageVector,
) {
  Row(
    modifier = Modifier.fillMaxWidth(),
    horizontalArrangement = Arrangement.SpaceBetween,
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Row(
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
      Icon(
        imageVector = icon,
        contentDescription = null,
        modifier = Modifier.size(14.dp),
        tint = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f),
      )
      Text(
        text = label,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onPrimaryContainer,
      )
    }
    Text(
      text = value,
      style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Bold),
      color = MaterialTheme.colorScheme.onPrimaryContainer,
    )
  }
}

@Composable
private fun CurrentItemProgressCard(
  playbackState: PlaybackState,
  readingPlan: ReadingPlan,
) {
  val currentItem: ReadingItem? = when (playbackState) {
    is PlaybackState.Synthesizing -> playbackState.currentItem
    is PlaybackState.Playing -> playbackState.currentItem
    is PlaybackState.Paused -> playbackState.currentItem
    else -> readingPlan.items.firstOrNull()
  }

  val itemIndex = when (playbackState) {
    is PlaybackState.Synthesizing -> playbackState.itemIndex
    is PlaybackState.Playing -> playbackState.itemIndex
    is PlaybackState.Paused -> playbackState.itemIndex
    is PlaybackState.Completed -> playbackState.totalItemsPlayed
    else -> 0
  }
  val totalItems = readingPlan.items.size
  val progressFraction = when (playbackState) {
    is PlaybackState.Synthesizing -> playbackState.progressFraction
    is PlaybackState.Playing -> playbackState.progressFraction
    is PlaybackState.Paused -> playbackState.progressFraction
    is PlaybackState.Completed -> 1f
    else -> 0f
  }

  Card(
    shape = RoundedCornerShape(20.dp),
    colors = CardDefaults.cardColors(
      containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
    ),
    modifier = Modifier
      .fillMaxWidth()
      .testTag("playback_progress_card"),
  ) {
    Column(
      modifier = Modifier.padding(16.dp),
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          text = when (playbackState) {
            is PlaybackState.LoadingModel -> "در حال بارگذاری مدل..."
            is PlaybackState.Synthesizing -> "در حال سنتز جمله..."
            is PlaybackState.Playing -> "در حال پخش گفتار..."
            is PlaybackState.Paused -> "پخش موقتاً متوقف شد"
            is PlaybackState.Completed -> "پایان بازهٔ انتخابی"
            is PlaybackState.Error -> "خطا در پخش"
            is PlaybackState.Idle -> "آماده برای پخش"
          },
          style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
          color = MaterialTheme.colorScheme.onSurface,
        )

        if (totalItems > 0) {
          Text(
            text = "قلم ${PersianDigits.formatInt(itemIndex)} از ${PersianDigits.formatInt(totalItems)}",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.testTag("playback_item_counter"),
          )
        }
      }

      LinearProgressIndicator(
        progress = { progressFraction.coerceIn(0f, 1f) },
        modifier = Modifier
          .fillMaxWidth()
          .height(6.dp)
          .clip(RoundedCornerShape(3.dp))
          .testTag("playback_progress_bar"),
      )

      if (currentItem != null && (playbackState is PlaybackState.Playing || playbackState is PlaybackState.Synthesizing || playbackState is PlaybackState.Paused)) {
        HorizontalDivider(modifier = Modifier.padding(vertical = 2.dp))
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Surface(
            shape = RoundedCornerShape(6.dp),
            color = MaterialTheme.colorScheme.secondaryContainer,
          ) {
            Text(
              text = currentItem.role.persianLabel(),
              style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
              color = MaterialTheme.colorScheme.onSecondaryContainer,
              modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
            )
          }
          Text(
            text = "صفحهٔ ${PersianDigits.formatInt(currentItem.pageNumber)}",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
        Text(
          text = currentItem.spokenText,
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurface,
          maxLines = 3,
          overflow = TextOverflow.Ellipsis,
          modifier = Modifier.testTag("playback_current_text"),
        )
      }
    }
  }
}

@Composable
private fun PlaybackControlsRow(
  playbackState: PlaybackState,
  readingPlan: ReadingPlan,
  onStart: () -> Unit,
  onPause: () -> Unit,
  onResume: () -> Unit,
  onStop: () -> Unit,
) {
  val isPlaying = playbackState is PlaybackState.Playing || playbackState is PlaybackState.Synthesizing
  val isPaused = playbackState is PlaybackState.Paused
  val hasItems = readingPlan.items.isNotEmpty()

  Row(
    modifier = Modifier.fillMaxWidth(),
    horizontalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    if (isPlaying) {
      KetabkhanPrimaryButton(
        text = "مکث",
        icon = Icons.Default.Pause,
        onClick = onPause,
        modifier = Modifier
          .weight(1f)
          .testTag("playback_pause_button"),
      )
    } else if (isPaused) {
      KetabkhanPrimaryButton(
        text = "ادامه",
        icon = Icons.Default.PlayArrow,
        onClick = onResume,
        modifier = Modifier
          .weight(1f)
          .testTag("playback_resume_button"),
      )
    } else {
      KetabkhanPrimaryButton(
        text = "شروع خواندن بازه",
        icon = Icons.Default.PlayArrow,
        onClick = onStart,
        enabled = hasItems,
        modifier = Modifier
          .weight(1f)
          .testTag("playback_start_button"),
      )
    }

    KetabkhanSecondaryButton(
      text = "توقف",
      icon = Icons.Default.Stop,
      onClick = onStop,
      enabled = isPlaying || isPaused,
      modifier = Modifier
        .weight(1f)
        .testTag("playback_stop_button"),
    )
  }
}

private fun DocumentBlockType.persianLabel(): String {
  return when (this) {
    DocumentBlockType.PAGE_TITLE -> "تیتر صفحه"
    DocumentBlockType.SUBTITLE -> "زیرتیتر"
    DocumentBlockType.TOC_ENTRY -> "فهرست"
    DocumentBlockType.BODY_PARAGRAPH -> "بدنهٔ متن"
    DocumentBlockType.CENTERED_SHORT_LINE -> "سطر وسط‌چین"
    DocumentBlockType.HEADER -> "سرصفحه"
    DocumentBlockType.FOOTER -> "پاصفحه"
    DocumentBlockType.PAGE_NUMBER -> "شمارهٔ صفحه"
    DocumentBlockType.FOOTNOTE -> "پاورقی"
    DocumentBlockType.REFERENCE_MARK -> "ارجاع"
    DocumentBlockType.EMPTY -> "خالی"
  }
}

@Composable
private fun KeepScreenOn(enabled: Boolean) {
  val context = LocalContext.current
  DisposableEffect(enabled) {
    val activity = context.findActivity()
    if (enabled && activity != null) {
      activity.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }
    onDispose {
      activity?.window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }
  }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
  is Activity -> this
  is ContextWrapper -> baseContext.findActivity()
  else -> null
}
