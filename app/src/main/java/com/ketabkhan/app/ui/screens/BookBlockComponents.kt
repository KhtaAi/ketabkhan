package com.ketabkhan.app.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.ketabkhan.app.data.pdf.BlockLanguage
import com.ketabkhan.app.data.pdf.DocumentBlock
import com.ketabkhan.app.data.pdf.DocumentBlockType
import com.ketabkhan.app.data.pdf.ExtractedPage
import com.ketabkhan.app.domain.text.BidiDirectionIsolator
import com.ketabkhan.app.domain.text.PersianDigits

@Composable
internal fun StructuredPageBlocksColumn(
  page: ExtractedPage,
  modifier: Modifier = Modifier,
  canStartPlayback: Boolean = false,
  onStartFromBlock: ((String, Int) -> Unit)? = null,
  activeBlockId: String? = null,
  followActive: Boolean = false,
) {
  val combinedReadableText = remember(page.blocks, page.cleanedText) {
    page.blocks
      .filter { it.type != DocumentBlockType.EMPTY && it.text.isNotBlank() }
      .joinToString("\n") { it.text }
      .ifBlank { page.cleanedText }
  }

  Column(
    modifier = modifier
      .fillMaxWidth()
      .semantics { text = AnnotatedString(combinedReadableText) }
      .testTag("page_text_${page.pageNumber}"),
    verticalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    page.blocks.forEach { block ->
      if (block.type != DocumentBlockType.EMPTY) {
        DocumentBlockItem(
          block = block,
          canStartPlayback = canStartPlayback,
          onStartFromBlock = if (onStartFromBlock != null) {
            { blockId -> onStartFromBlock(blockId, page.pageNumber) }
          } else {
            null
          },
          activeBlockId = activeBlockId,
          followActive = followActive,
        )
      }
    }
  }
}

@Composable
internal fun DirectionalBlockText(
  text: String,
  language: BlockLanguage,
  style: TextStyle,
  color: androidx.compose.ui.graphics.Color,
  modifier: Modifier = Modifier,
  textAlign: TextAlign? = null,
) {
  val isLatin = language == BlockLanguage.LATIN
  val displayText = remember(text, language) {
    BidiDirectionIsolator.formatForDisplay(text, language)
  }
  val targetDirection = if (isLatin) LayoutDirection.Ltr else LayoutDirection.Rtl
  val targetTextDirection = if (isLatin) TextDirection.Ltr else TextDirection.Rtl

  CompositionLocalProvider(LocalLayoutDirection provides targetDirection) {
    Text(
      text = displayText,
      style = style.copy(textDirection = targetTextDirection),
      color = color,
      textAlign = textAlign,
      modifier = modifier,
    )
  }
}

private fun DocumentBlockType.isReadablePlaybackBlock(): Boolean {
  return when (this) {
    DocumentBlockType.PAGE_TITLE,
    DocumentBlockType.SUBTITLE,
    DocumentBlockType.BODY_PARAGRAPH,
    DocumentBlockType.CENTERED_SHORT_LINE,
    DocumentBlockType.TOC_ENTRY,
    DocumentBlockType.FOOTNOTE -> true
    DocumentBlockType.HEADER,
    DocumentBlockType.FOOTER,
    DocumentBlockType.PAGE_NUMBER,
    DocumentBlockType.REFERENCE_MARK,
    DocumentBlockType.EMPTY -> false
  }
}

@Composable
private fun BlockStartPlayButton(
  blockId: String,
  onClick: () -> Unit,
) {
  IconButton(
    onClick = onClick,
    modifier = Modifier
      .minimumInteractiveComponentSize()
      .testTag("start_from_block_$blockId"),
  ) {
    Icon(
      imageVector = Icons.Default.PlayArrow,
      contentDescription = "شروع خواندن از اینجا",
      tint = MaterialTheme.colorScheme.primary,
      modifier = Modifier.size(18.dp),
    )
  }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun DocumentBlockItem(
  block: DocumentBlock,
  canStartPlayback: Boolean = false,
  onStartFromBlock: ((String) -> Unit)? = null,
  activeBlockId: String? = null,
  followActive: Boolean = false,
) {
  val showStartPlay = canStartPlayback &&
    onStartFromBlock != null &&
    block.type.isReadablePlaybackBlock() &&
    block.text.isNotBlank()
  val isActiveReading = followActive && activeBlockId != null && block.id == activeBlockId
  val bringIntoViewRequester = remember { BringIntoViewRequester() }

  LaunchedEffect(isActiveReading) {
    if (isActiveReading) {
      bringIntoViewRequester.bringIntoView()
    }
  }

  if (isActiveReading) {
    Surface(
      shape = RoundedCornerShape(14.dp),
      color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.30f),
      border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.50f)),
      modifier = Modifier
        .fillMaxWidth()
        .bringIntoViewRequester(bringIntoViewRequester)
        .semantics { text = AnnotatedString(block.text) }
        .testTag("active_reading_block"),
    ) {
      Box(modifier = Modifier.padding(8.dp)) {
        DocumentBlockContent(
          block = block,
          isActiveReading = true,
          showStartPlay = showStartPlay,
          onStartFromBlock = onStartFromBlock,
        )
      }
    }
  } else {
    DocumentBlockContent(
      block = block,
      isActiveReading = false,
      showStartPlay = showStartPlay,
      onStartFromBlock = onStartFromBlock,
    )
  }
}

@Composable
private fun DocumentBlockContent(
  block: DocumentBlock,
  isActiveReading: Boolean,
  showStartPlay: Boolean,
  onStartFromBlock: ((String) -> Unit)?,
) {
  val triggerStart: () -> Unit = {
    if (onStartFromBlock != null) {
      onStartFromBlock(block.id)
    }
  }

  when (block.type) {
    DocumentBlockType.PAGE_TITLE -> {
      Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.4f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.25f)),
        modifier = Modifier
          .fillMaxWidth()
          .testTag("block_${block.id}"),
      ) {
        Column(
          modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
          verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
          ) {
            BlockRoleBadge(type = block.type)
            if (showStartPlay) {
              BlockStartPlayButton(
                blockId = block.id,
                onClick = triggerStart,
              )
            }
          }
          DirectionalBlockText(
            text = block.text,
            language = block.language,
            style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.fillMaxWidth(),
          )
        }
      }
    }

    DocumentBlockType.SUBTITLE -> {
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .testTag("block_${block.id}"),
        verticalArrangement = Arrangement.spacedBy(4.dp),
      ) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          BlockRoleBadge(type = block.type)
          if (showStartPlay) {
            BlockStartPlayButton(
              blockId = block.id,
              onClick = triggerStart,
            )
          }
        }
        DirectionalBlockText(
          text = block.text,
          language = block.language,
          style = MaterialTheme.typography.titleMedium.copy(
            fontWeight = if (isActiveReading) FontWeight.Bold else FontWeight.SemiBold,
          ),
          color = MaterialTheme.colorScheme.onSurface,
          modifier = Modifier.fillMaxWidth(),
        )
      }
    }

    DocumentBlockType.TOC_ENTRY -> {
      val entryTitle = block.title ?: block.text
      val refPage = block.referencePageNumber
      Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier
          .fillMaxWidth()
          .testTag("block_${block.id}"),
      ) {
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 8.dp),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Row(
            modifier = Modifier.weight(1f),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            BlockRoleBadge(type = DocumentBlockType.TOC_ENTRY)
            DirectionalBlockText(
              text = entryTitle,
              language = block.language,
              style = MaterialTheme.typography.bodyMedium.copy(
                fontWeight = if (isActiveReading) FontWeight.Bold else FontWeight.Medium,
              ),
              color = MaterialTheme.colorScheme.onSurface,
              modifier = Modifier.weight(1f),
            )
          }
          Row(
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            if (refPage != null) {
              Surface(
                shape = RoundedCornerShape(8.dp),
                color = MaterialTheme.colorScheme.secondaryContainer,
              ) {
                Text(
                  text = "صفحهٔ ${PersianDigits.formatInt(refPage)}",
                  style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                  color = MaterialTheme.colorScheme.onSecondaryContainer,
                  modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                )
              }
            }
            if (showStartPlay) {
              BlockStartPlayButton(
                blockId = block.id,
                onClick = triggerStart,
              )
            }
          }
        }
      }
    }

    DocumentBlockType.CENTERED_SHORT_LINE -> {
      Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier
          .fillMaxWidth()
          .testTag("block_${block.id}"),
      ) {
        Column(
          modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 8.dp),
          horizontalAlignment = Alignment.CenterHorizontally,
          verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = if (showStartPlay) Arrangement.SpaceBetween else Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
          ) {
            BlockRoleBadge(type = block.type)
            if (showStartPlay) {
              BlockStartPlayButton(
                blockId = block.id,
                onClick = triggerStart,
              )
            }
          }
          DirectionalBlockText(
            text = block.text,
            language = block.language,
            style = MaterialTheme.typography.bodyLarge.copy(
              fontWeight = if (isActiveReading) FontWeight.Bold else FontWeight.Medium,
            ),
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Justify,
            modifier = Modifier.fillMaxWidth(),
          )
        }
      }
    }

    DocumentBlockType.BODY_PARAGRAPH -> {
      val bodyStyle = if (isActiveReading) {
        MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Bold)
      } else {
        MaterialTheme.typography.bodyLarge
      }
      if (showStartPlay) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(4.dp),
          verticalAlignment = Alignment.Top,
        ) {
          DirectionalBlockText(
            text = block.text,
            language = block.language,
            style = bodyStyle,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Justify,
            modifier = Modifier
              .weight(1f)
              .testTag("block_${block.id}"),
          )
          BlockStartPlayButton(
            blockId = block.id,
            onClick = triggerStart,
          )
        }
      } else {
        DirectionalBlockText(
          text = block.text,
          language = block.language,
          style = bodyStyle,
          color = MaterialTheme.colorScheme.onSurface,
          textAlign = TextAlign.Justify,
          modifier = Modifier
            .fillMaxWidth()
            .testTag("block_${block.id}"),
        )
      }
    }

    DocumentBlockType.FOOTNOTE -> {
      val footnoteStyle = if (isActiveReading) {
        MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Bold)
      } else {
        MaterialTheme.typography.bodySmall
      }
      Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.55f),
        modifier = Modifier
          .fillMaxWidth()
          .testTag("block_${block.id}"),
      ) {
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp, vertical = 7.dp),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          BlockRoleBadge(type = block.type)
          DirectionalBlockText(
            text = block.text,
            language = block.language,
            style = footnoteStyle,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Justify,
            modifier = Modifier.weight(1f),
          )
          if (showStartPlay) {
            BlockStartPlayButton(
              blockId = block.id,
              onClick = triggerStart,
            )
          }
        }
      }
    }

    DocumentBlockType.HEADER,
    DocumentBlockType.FOOTER,
    DocumentBlockType.PAGE_NUMBER,
    DocumentBlockType.REFERENCE_MARK -> {
      Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.55f),
        modifier = Modifier
          .fillMaxWidth()
          .testTag("block_${block.id}"),
      ) {
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp, vertical = 7.dp),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
          verticalAlignment = Alignment.Top,
        ) {
          BlockRoleBadge(type = block.type)
          DirectionalBlockText(
            text = block.text,
            language = block.language,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
          )
        }
      }
    }

    DocumentBlockType.EMPTY -> Unit
  }
}

@Composable
internal fun BlockRoleBadge(
  type: DocumentBlockType,
  modifier: Modifier = Modifier,
) {
  val (containerColor, contentColor) = when (type) {
    DocumentBlockType.PAGE_TITLE ->
      MaterialTheme.colorScheme.primary to MaterialTheme.colorScheme.onPrimary
    DocumentBlockType.SUBTITLE ->
      MaterialTheme.colorScheme.primaryContainer to MaterialTheme.colorScheme.onPrimaryContainer
    DocumentBlockType.TOC_ENTRY ->
      MaterialTheme.colorScheme.tertiaryContainer to MaterialTheme.colorScheme.onTertiaryContainer
    DocumentBlockType.CENTERED_SHORT_LINE ->
      MaterialTheme.colorScheme.secondaryContainer to MaterialTheme.colorScheme.onSecondaryContainer
    DocumentBlockType.BODY_PARAGRAPH ->
      MaterialTheme.colorScheme.surfaceVariant to MaterialTheme.colorScheme.onSurfaceVariant
    DocumentBlockType.HEADER,
    DocumentBlockType.FOOTER,
    DocumentBlockType.PAGE_NUMBER,
    DocumentBlockType.FOOTNOTE,
    DocumentBlockType.REFERENCE_MARK,
    DocumentBlockType.EMPTY ->
      MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f) to MaterialTheme.colorScheme.onSurfaceVariant
  }

  Surface(
    shape = RoundedCornerShape(6.dp),
    color = containerColor,
    modifier = modifier,
  ) {
    Text(
      text = type.persianLabel,
      style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
      color = contentColor,
      modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
    )
  }
}
