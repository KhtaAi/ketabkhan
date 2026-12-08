package com.ketabkhan.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ketabkhan.app.domain.reading.PlaybackState
import com.ketabkhan.app.domain.reading.ReadingItem
import com.ketabkhan.app.domain.reading.ReadingPlan
import com.ketabkhan.app.domain.text.PersianDigits

private val TRAILING_SENTENCE_OR_FOOTNOTE_REGEX = Regex("(?:_s\\d+|_fn\\d+)$")

internal fun resolveActiveBlockId(sourceBlockId: String): String {
  if (sourceBlockId.endsWith("_toc_announce")) {
    return sourceBlockId.removeSuffix("_toc_announce")
  }
  return sourceBlockId.replace(TRAILING_SENTENCE_OR_FOOTNOTE_REGEX, "")
}

internal data class FollowAlongUiState(
  val followActive: Boolean = false,
  val activeBlockId: String? = null,
  val activePageNumber: Int? = null,
  val activeItemOrder: Int? = null,
)

internal fun deriveFollowAlongUiState(
  playbackState: PlaybackState,
  activePlaybackPlan: ReadingPlan?,
): FollowAlongUiState {
  if (activePlaybackPlan == null) return FollowAlongUiState()
  val currentItem: ReadingItem = when (playbackState) {
    is PlaybackState.Synthesizing -> playbackState.currentItem
    is PlaybackState.Playing -> playbackState.currentItem
    is PlaybackState.Paused -> playbackState.currentItem
    is PlaybackState.Idle,
    is PlaybackState.LoadingModel,
    is PlaybackState.Completed,
    is PlaybackState.Error -> return FollowAlongUiState()
  }
  if (currentItem.sourceBlockId == "sample_test") {
    return FollowAlongUiState()
  }
  return FollowAlongUiState(
    followActive = true,
    activeBlockId = resolveActiveBlockId(currentItem.sourceBlockId),
    activePageNumber = currentItem.pageNumber,
    activeItemOrder = currentItem.order,
  )
}

@Composable
internal fun PlaybackMiniBar(
  playbackState: PlaybackState,
  fallbackTotalItems: Int,
  onPause: () -> Unit,
  onResume: () -> Unit,
  onStop: () -> Unit,
  onExpand: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val isPlayingOrSynthesizing =
    playbackState is PlaybackState.Playing || playbackState is PlaybackState.Synthesizing
  val isPaused = playbackState is PlaybackState.Paused
  val isCompleted = playbackState is PlaybackState.Completed

  val progressFraction = when (playbackState) {
    is PlaybackState.Synthesizing -> playbackState.progressFraction
    is PlaybackState.Playing -> playbackState.progressFraction
    is PlaybackState.Paused -> playbackState.progressFraction
    is PlaybackState.Completed -> 1f
    is PlaybackState.LoadingModel,
    is PlaybackState.Error,
    is PlaybackState.Idle -> 0f
  }

  val statusLabel = when (playbackState) {
    is PlaybackState.LoadingModel -> "در حال بارگذاری"
    is PlaybackState.Synthesizing -> "در حال سنتز"
    is PlaybackState.Playing -> "در حال پخش"
    is PlaybackState.Paused -> "مکث"
    is PlaybackState.Completed -> "پایان پخش"
    is PlaybackState.Error -> "خطا در پخش"
    is PlaybackState.Idle -> ""
  }

  val detailLabel = when (playbackState) {
    is PlaybackState.Synthesizing -> formatMiniProgress(
      itemIndex = playbackState.itemIndex,
      totalItems = playbackState.totalItems,
      pageNumber = playbackState.pageNumber,
    )
    is PlaybackState.Playing -> formatMiniProgress(
      itemIndex = playbackState.itemIndex,
      totalItems = playbackState.totalItems,
      pageNumber = playbackState.pageNumber,
    )
    is PlaybackState.Paused -> formatMiniProgress(
      itemIndex = playbackState.itemIndex,
      totalItems = playbackState.totalItems,
      pageNumber = playbackState.pageNumber,
    )
    is PlaybackState.Completed -> {
      val total = maxOf(playbackState.totalItemsPlayed, fallbackTotalItems)
      if (total > 0) {
        "قلم ${PersianDigits.formatInt(playbackState.totalItemsPlayed)} از ${PersianDigits.formatInt(total)}"
      } else {
        "پخش به پایان رسید"
      }
    }
    is PlaybackState.LoadingModel -> playbackState.message
    is PlaybackState.Error -> playbackState.message
    is PlaybackState.Idle -> ""
  }

  Surface(
    tonalElevation = 4.dp,
    shadowElevation = 8.dp,
    color = MaterialTheme.colorScheme.surfaceContainerLow,
    modifier = modifier
      .fillMaxWidth()
      .testTag("playback_mini_bar"),
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .navigationBarsPadding(),
    ) {
      LinearProgressIndicator(
        progress = { progressFraction.coerceIn(0f, 1f) },
        modifier = Modifier
          .fillMaxWidth()
          .height(3.dp)
          .testTag("mini_progress_bar"),
      )

      Row(
        modifier = Modifier
          .fillMaxWidth()
          .heightIn(min = 74.dp)
          .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        if (!isCompleted) {
          val buttonEnabled = isPlayingOrSynthesizing || isPaused
          IconButton(
            onClick = {
              when {
                isPlayingOrSynthesizing -> onPause()
                isPaused -> onResume()
              }
            },
            enabled = buttonEnabled,
            modifier = Modifier
              .minimumInteractiveComponentSize()
              .testTag("mini_play_pause_button"),
          ) {
            Icon(
              imageVector = if (isPlayingOrSynthesizing) Icons.Default.Pause else Icons.Default.PlayArrow,
              contentDescription = when {
                isPlayingOrSynthesizing -> "مکث"
                isPaused -> "ادامه"
                else -> "پخش"
              },
              tint = if (buttonEnabled) {
                MaterialTheme.colorScheme.primary
              } else {
                MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
              },
              modifier = Modifier.size(24.dp),
            )
          }
        }

        Column(
          modifier = Modifier
            .weight(1f)
            .semantics(mergeDescendants = true) {}
            .testTag("mini_progress_text"),
          verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
          Text(
            text = statusLabel,
            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
            color = if (playbackState is PlaybackState.Error) {
              MaterialTheme.colorScheme.error
            } else {
              MaterialTheme.colorScheme.onSurface
            },
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
          if (detailLabel.isNotBlank()) {
            Text(
              text = detailLabel,
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
          }
        }

        IconButton(
          onClick = onStop,
          enabled = true,
          modifier = Modifier
            .minimumInteractiveComponentSize()
            .testTag("mini_stop_button"),
        ) {
          Icon(
            imageVector = if (isCompleted) Icons.Default.Close else Icons.Default.Stop,
            contentDescription = if (isCompleted) "بستن" else "توقف",
            tint = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.size(22.dp),
          )
        }

        IconButton(
          onClick = onExpand,
          enabled = true,
          modifier = Modifier
            .minimumInteractiveComponentSize()
            .testTag("mini_expand_button"),
        ) {
          Icon(
            imageVector = Icons.Default.KeyboardArrowUp,
            contentDescription = "بازکردن پنجرهٔ پخش",
            tint = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.size(24.dp),
          )
        }
      }
    }
  }
}

private fun formatMiniProgress(
  itemIndex: Int,
  totalItems: Int,
  pageNumber: Int,
): String {
  return "قلم ${PersianDigits.formatInt(itemIndex)} از ${PersianDigits.formatInt(totalItems)} • صفحهٔ ${PersianDigits.formatInt(pageNumber)}"
}
