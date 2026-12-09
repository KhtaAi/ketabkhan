package com.ketabkhan.app.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.ImageNotSupported
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.ketabkhan.app.data.pdf.BlockLanguage
import com.ketabkhan.app.data.pdf.DocumentBlockType
import com.ketabkhan.app.data.pdf.ExtractedPage
import com.ketabkhan.app.domain.reading.ReadingItem
import com.ketabkhan.app.domain.reading.SkippedReadingBlock
import com.ketabkhan.app.domain.text.BidiDirectionIsolator
import com.ketabkhan.app.domain.text.PersianDigits
import com.ketabkhan.app.domain.tts.TtsAvailability
import com.ketabkhan.app.ui.components.ErrorBanner
import com.ketabkhan.app.ui.components.ExtractionProgressCard
import com.ketabkhan.app.ui.components.KetabkhanCompactOutlinedActionButton
import com.ketabkhan.app.ui.components.KetabkhanPrimaryButton
import com.ketabkhan.app.ui.components.KetabkhanSecondaryButton
import com.ketabkhan.app.ui.components.KetabkhanSegmentOption
import com.ketabkhan.app.ui.components.KetabkhanTwoOptionSegmentedRow
import com.ketabkhan.app.ui.components.OutdatedCacheBanner
import com.ketabkhan.app.ui.components.WarningBanner

@Composable
internal fun BookTopControlsBar(
  viewMode: BookViewMode,
  displayFormat: BookDisplayFormat,
  textSource: BookTextSource,
  onViewModeChange: (BookViewMode) -> Unit,
  onDisplayFormatChange: (BookDisplayFormat) -> Unit,
  onTextSourceChange: (BookTextSource) -> Unit,
  onOpenRangePicker: () -> Unit,
  modifier: Modifier = Modifier,
  onLabelLayoutResult: ((tag: String, TextLayoutResult) -> Unit)? = null,
) {
  Surface(
    tonalElevation = 1.dp,
    color = MaterialTheme.colorScheme.surface,
    modifier = modifier
      .fillMaxWidth()
      .testTag("book_top_controls_bar"),
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = 16.dp, vertical = 10.dp),
      verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      KetabkhanTwoOptionSegmentedRow(
        first = KetabkhanSegmentOption(
          label = "کل کتاب",
          selected = viewMode == BookViewMode.FULL_PAGES,
          onClick = { onViewModeChange(BookViewMode.FULL_PAGES) },
          testTag = "full_pages_tab",
          onTextLayout = { onLabelLayoutResult?.invoke("full_pages_tab", it) },
        ),
        second = KetabkhanSegmentOption(
          label = "بازه انتخابی",
          selected = viewMode == BookViewMode.SELECTED_RANGE,
          onClick = { onViewModeChange(BookViewMode.SELECTED_RANGE) },
          testTag = "selected_range_tab",
          onTextLayout = { onLabelLayoutResult?.invoke("selected_range_tab", it) },
        ),
        modifier = Modifier.testTag("view_mode_segmented_row"),
      )

      Row(
        modifier = Modifier
          .fillMaxWidth()
          .testTag("range_picker_action_row"),
        horizontalArrangement = Arrangement.End,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        KetabkhanCompactOutlinedActionButton(
          text = "انتخاب بازه",
          icon = Icons.Default.DateRange,
          onClick = onOpenRangePicker,
          modifier = Modifier.testTag("open_range_picker_button"),
          onTextLayout = { onLabelLayoutResult?.invoke("open_range_picker_button", it) },
        )
      }

      KetabkhanTwoOptionSegmentedRow(
        first = KetabkhanSegmentOption(
          label = "ساختاردار",
          selected = displayFormat == BookDisplayFormat.STRUCTURED,
          onClick = { onDisplayFormatChange(BookDisplayFormat.STRUCTURED) },
          testTag = "structured_view_tab",
          onTextLayout = { onLabelLayoutResult?.invoke("structured_view_tab", it) },
        ),
        second = KetabkhanSegmentOption(
          label = "ساده",
          selected = displayFormat == BookDisplayFormat.PLAIN,
          onClick = { onDisplayFormatChange(BookDisplayFormat.PLAIN) },
          testTag = "plain_view_tab",
          onTextLayout = { onLabelLayoutResult?.invoke("plain_view_tab", it) },
        ),
        modifier = Modifier.testTag("display_format_segmented_row"),
      )

      KetabkhanTwoOptionSegmentedRow(
        first = KetabkhanSegmentOption(
          label = "پاکسازی‌شده",
          selected = textSource == BookTextSource.CLEANED,
          onClick = { onTextSourceChange(BookTextSource.CLEANED) },
          testTag = "cleaned_text_tab",
          onTextLayout = { onLabelLayoutResult?.invoke("cleaned_text_tab", it) },
        ),
        second = KetabkhanSegmentOption(
          label = "خام",
          selected = textSource == BookTextSource.RAW,
          onClick = { onTextSourceChange(BookTextSource.RAW) },
          testTag = "raw_text_tab",
          onTextLayout = { onLabelLayoutResult?.invoke("raw_text_tab", it) },
        ),
        modifier = Modifier.testTag("text_source_segmented_row"),
      )
    }
  }
}

@Composable
internal fun PageTextCard(
  page: ExtractedPage,
  textSource: BookTextSource,
  displayFormat: BookDisplayFormat = BookDisplayFormat.STRUCTURED,
  canStartPlayback: Boolean = false,
  onStartFromBlock: ((String, Int) -> Unit)? = null,
  activeBlockId: String? = null,
  followActive: Boolean = false,
) {
  var isSpacingExpanded by rememberSaveable(page.pageNumber) { mutableStateOf(false) }
  val displayedText = when (textSource) {
    BookTextSource.CLEANED -> page.cleanedText
    BookTextSource.RAW -> page.rawText
  }
  val isLegacyMissingRaw = textSource == BookTextSource.RAW && page.rawText.isBlank() && !page.isEmpty
  val showStructured = textSource == BookTextSource.CLEANED &&
    displayFormat == BookDisplayFormat.STRUCTURED &&
    page.blocks.isNotEmpty()
  val effectiveCharCount = when {
    page.isEmpty -> 0
    textSource == BookTextSource.CLEANED -> page.charCount
    else -> displayedText.length
  }

  Card(
    shape = RoundedCornerShape(18.dp),
    colors = CardDefaults.cardColors(
      containerColor = if (page.isEmpty) {
        MaterialTheme.colorScheme.surfaceContainer
      } else {
        MaterialTheme.colorScheme.surfaceContainerLow
      },
    ),
    modifier = Modifier
      .fillMaxWidth()
      .testTag("page_card_${page.pageNumber}"),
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
        Surface(
          shape = RoundedCornerShape(10.dp),
          color = if (textSource == BookTextSource.RAW) {
            MaterialTheme.colorScheme.secondaryContainer
          } else {
            MaterialTheme.colorScheme.primaryContainer
          },
        ) {
          val badgeLabel = when {
            textSource == BookTextSource.RAW -> "صفحهٔ ${PersianDigits.formatInt(page.pageNumber)} • خام"
            showStructured -> "صفحهٔ ${PersianDigits.formatInt(page.pageNumber)} • ساختاردار"
            else -> "صفحهٔ ${PersianDigits.formatInt(page.pageNumber)} • ساده"
          }
          Text(
            text = badgeLabel,
            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
            color = if (textSource == BookTextSource.RAW) {
              MaterialTheme.colorScheme.onSecondaryContainer
            } else {
              MaterialTheme.colorScheme.onPrimaryContainer
            },
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
          )
        }

        if (!page.isEmpty && !isLegacyMissingRaw) {
          Text(
            text = "${PersianDigits.formatInt(effectiveCharCount)} نویسه",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }

      when {
        page.isEmpty -> {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            Icon(
              imageVector = Icons.Default.ImageNotSupported,
              contentDescription = null,
              tint = MaterialTheme.colorScheme.onSurfaceVariant,
              modifier = Modifier.size(18.dp),
            )
            Text(
              text = "صفحهٔ بدون متن",
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }

        isLegacyMissingRaw -> {
          Text(
            text = "متن خام برای این صفحه در نسخهٔ قدیمی ذخیره نشده است. برای مشاهده و مقایسهٔ متن خام، «استخراج دوباره» را بزنید.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }

        showStructured -> {
          StructuredPageBlocksColumn(
            page = page,
            canStartPlayback = canStartPlayback && showStructured,
            onStartFromBlock = onStartFromBlock,
            activeBlockId = if (followActive && showStructured) activeBlockId else null,
            followActive = followActive && showStructured,
          )
        }

        else -> {
          val pageLang = remember(displayedText) { BidiDirectionIsolator.classifyBlockLanguage(displayedText) }
          val isLatinPage = pageLang == BlockLanguage.LATIN
          val formattedText = remember(displayedText, pageLang) {
            if (isLatinPage) displayedText else BidiDirectionIsolator.formatMultilineForDisplay(displayedText)
          }
          CompositionLocalProvider(
            LocalLayoutDirection provides if (isLatinPage) LayoutDirection.Ltr else LayoutDirection.Rtl
          ) {
            Text(
              text = formattedText,
              style = MaterialTheme.typography.bodyLarge.copy(
                textDirection = if (isLatinPage) TextDirection.Ltr else TextDirection.Rtl,
              ),
              color = MaterialTheme.colorScheme.onSurface,
              textAlign = TextAlign.Justify,
              modifier = Modifier
                .fillMaxWidth()
                .testTag("page_text_${page.pageNumber}"),
            )
          }
        }
      }

      val metrics = page.spacingMetrics
      if (metrics != null) {
        Column(
          modifier = Modifier
            .fillMaxWidth()
            .padding(top = 4.dp),
          verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .clip(RoundedCornerShape(8.dp))
              .clickable { isSpacingExpanded = !isSpacingExpanded }
              .testTag("page_spacing_toggle_${page.pageNumber}")
              .padding(vertical = 4.dp, horizontal = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
              Icon(
                imageVector = Icons.Default.Tune,
                contentDescription = null,
                modifier = Modifier.size(16.dp),
                tint = MaterialTheme.colorScheme.primary,
              )
              Text(
                text = "گزارش فاصله‌گذاری صفحه",
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                color = MaterialTheme.colorScheme.primary,
              )
            }
            Icon(
              imageVector = if (isSpacingExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
              contentDescription = if (isSpacingExpanded) "بستن گزارش" else "مشاهدهٔ گزارش",
              modifier = Modifier.size(20.dp),
              tint = MaterialTheme.colorScheme.primary,
            )
          }

          if (isSpacingExpanded) {
            Surface(
              shape = RoundedCornerShape(12.dp),
              color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.55f),
              modifier = Modifier
                .fillMaxWidth()
                .testTag("page_spacing_panel_${page.pageNumber}"),
            ) {
              Column(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
              ) {
                SpacingMetricRow("عرض مرجع فاصله:", "${PersianDigits.formatFloat(metrics.referenceSpaceWidthPt, 1)} پوینت")
                SpacingMetricRow("منبع عرض مرجع:", metrics.referenceSource.persianLabel)
                SpacingMetricRow("میانهٔ شکاف‌های سطر:", "${PersianDigits.formatFloat(metrics.medianGapPt, 1)} پوینت")
                SpacingMetricRow("تعداد فاصله‌های کامل:", PersianDigits.formatInt(metrics.fullSpaceCount))
                SpacingMetricRow("تعداد نیم‌فاصله‌ها:", PersianDigits.formatInt(metrics.zwnjCount))
                SpacingMetricRow("تعداد پیوستگی‌های نانویسه:", PersianDigits.formatInt(metrics.gluedJoinCount))
              }
            }
          }
        }
      }
    }
  }
}

@Composable
private fun SpacingMetricRow(label: String, value: String) {
  Row(
    modifier = Modifier.fillMaxWidth(),
    horizontalArrangement = Arrangement.SpaceBetween,
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Text(
      text = label,
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Text(
      text = value,
      style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
      color = MaterialTheme.colorScheme.onSurface,
    )
  }
}

@Composable
internal fun RangePreviewContent(
  state: BookUiState.Loaded,
  onReextractClick: () -> Unit,
  onDismissError: () -> Unit,
  modifier: Modifier = Modifier,
  onStartFromItem: ((Int) -> Unit)? = null,
  activeItemOrder: Int? = null,
  followActive: Boolean = false,
) {
  val summary = state.rangeSummary
  val textSource = state.textSource
  val plan = summary.readingPlan
  val rangeListState = rememberLazyListState()

  val headerItemCount =
    (if (state.isReextracting && state.reextractionProgress != null) 1 else 0) +
      (if (state.reextractionError != null) 1 else 0) +
      (if (state.content.isCacheOutdated) 1 else 0) +
      (if (summary.emptyPageCount > 0) 1 else 0) +
      1 + // range_summary_card
      1   // reading_plan_header

  LaunchedEffect(activeItemOrder, followActive, textSource, plan.items.size) {
    if (!followActive || textSource != BookTextSource.CLEANED) return@LaunchedEffect
    val order = activeItemOrder ?: return@LaunchedEffect
    val idx = plan.items.indexOfFirst { it.order == order }
    if (idx >= 0) {
      rangeListState.animateScrollToItem(headerItemCount + idx)
    }
  }

  LazyColumn(
    state = rangeListState,
    modifier = modifier.testTag("range_preview_list"),
    contentPadding = PaddingValues(bottom = 16.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    if (state.isReextracting && state.reextractionProgress != null) {
      item(key = "range_reextract_progress") {
        ExtractionProgressCard(progress = state.reextractionProgress)
      }
    }

    if (state.reextractionError != null) {
      item(key = "range_reextract_error") {
        ErrorBanner(
          message = state.reextractionError,
          onDismiss = onDismissError,
        )
      }
    }

    if (state.content.isCacheOutdated) {
      item(key = "range_outdated_cache_banner") {
        OutdatedCacheBanner(
          onReextractClick = onReextractClick,
          isReextracting = state.isReextracting,
        )
      }
    }

    if (summary.emptyPageCount > 0) {
      item(key = "empty_pages_warning") {
        WarningBanner(
          title = "صفحه‌های بدون متن در بازه",
          message = "از ${PersianDigits.formatInt(summary.selectedPageCount)} صفحهٔ انتخاب‌شده، ${PersianDigits.formatInt(summary.emptyPageCount)} صفحه بدون متن است و به موتور صوتی ارسال نمی‌شود.",
        )
      }
    }

    item(key = "range_summary_card") {
      Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(
          containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
        ),
        modifier = Modifier.fillMaxWidth(),
      ) {
        Column(
          modifier = Modifier.padding(16.dp),
          verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          val sourceLabel = if (textSource == BookTextSource.RAW) "متن خام" else "متن پاکسازیشده"
          Text(
            text = "پیشنمایش $sourceLabel بازهٔ ${PersianDigits.formatInt(summary.startPage)} تا ${PersianDigits.formatInt(summary.endPage)}",
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface,
          )
          if (summary.previewText.isBlank()) {
            Text(
              text = "متنی در این بازه یافت نشد.",
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              modifier = Modifier.testTag("range_preview_body"),
            )
          } else {
            val previewLang = remember(summary.previewText) {
              BidiDirectionIsolator.classifyBlockLanguage(summary.previewText)
            }
            val isLatinPreview = previewLang == BlockLanguage.LATIN
            val formattedPreview = remember(summary.previewText, previewLang) {
              if (isLatinPreview) summary.previewText else BidiDirectionIsolator.formatMultilineForDisplay(summary.previewText)
            }
            CompositionLocalProvider(
              LocalLayoutDirection provides if (isLatinPreview) LayoutDirection.Ltr else LayoutDirection.Rtl
            ) {
              Text(
                text = formattedPreview,
                style = MaterialTheme.typography.bodyMedium.copy(
                  textDirection = if (isLatinPreview) TextDirection.Ltr else TextDirection.Rtl,
                ),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                  .fillMaxWidth()
                  .testTag("range_preview_body"),
              )
            }
          }
        }
      }
    }

    if (textSource == BookTextSource.CLEANED) {
      if (plan.items.isNotEmpty()) {
        item(key = "reading_plan_header") {
          Text(
            text = "برنامهٔ خواندن ساختاردار (${PersianDigits.formatInt(plan.items.size)} بخش • مکث تیتر: ${state.readingSettings.titlePauseDuration.persianLabel})",
            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier
              .padding(top = 4.dp)
              .testTag("reading_plan_header"),
          )
        }

        items(plan.items, key = { "ri_${it.order}_${it.sourceBlockId}" }) { item ->
          ReadingPlanItemCard(
            item = item,
            onStartFromItem = onStartFromItem,
            isActive = followActive && activeItemOrder != null && item.order == activeItemOrder,
          )
        }
      }

      if (plan.skippedBlocks.isNotEmpty()) {
        item(key = "skipped_blocks_header") {
          Text(
            text = "بخش‌های ردشده طبق تنظیمات (${PersianDigits.formatInt(plan.skippedBlocks.size)} مورد)",
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
              .padding(top = 6.dp)
              .testTag("skipped_blocks_header"),
          )
        }

        itemsIndexed(plan.skippedBlocks, key = { idx, blk -> "skip_${idx}_${blk.block.id}" }) { idx, skipped ->
          SkippedBlockCard(skipped = skipped, index = idx)
        }
      }
    } else if (summary.sentences.isNotEmpty()) {
      item(key = "raw_sentences_header") {
        Text(
          text = "بندهای متن خام (${PersianDigits.formatInt(summary.sentences.size)} مورد)",
          style = MaterialTheme.typography.titleSmall,
          color = MaterialTheme.colorScheme.primary,
          modifier = Modifier.padding(top = 4.dp),
        )
      }

      itemsIndexed(summary.sentences) { index, sentence ->
        Card(
          shape = RoundedCornerShape(14.dp),
          colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
          ),
          modifier = Modifier.fillMaxWidth(),
        ) {
          Row(
            modifier = Modifier.padding(14.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.Top,
          ) {
            Surface(
              shape = RoundedCornerShape(8.dp),
              color = MaterialTheme.colorScheme.secondaryContainer,
            ) {
              Text(
                text = PersianDigits.formatInt(index + 1),
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
              )
            }
            val sentenceLang = remember(sentence) { BidiDirectionIsolator.classifyBlockLanguage(sentence) }
            DirectionalBlockText(
              text = sentence,
              language = sentenceLang,
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.onSurface,
              modifier = Modifier.weight(1f),
            )
          }
        }
      }
    }
  }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ReadingPlanItemCard(
  item: ReadingItem,
  onStartFromItem: ((Int) -> Unit)? = null,
  isActive: Boolean = false,
) {
  val bringIntoViewRequester = remember { BringIntoViewRequester() }
  LaunchedEffect(isActive) {
    if (isActive) {
      bringIntoViewRequester.bringIntoView()
    }
  }

  Card(
    shape = RoundedCornerShape(14.dp),
    colors = CardDefaults.cardColors(
      containerColor = when {
        isActive -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
        item.role == DocumentBlockType.PAGE_TITLE || item.role == DocumentBlockType.SUBTITLE ->
          MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.28f)
        else -> MaterialTheme.colorScheme.surfaceContainerLow
      },
    ),
    border = if (isActive) {
      BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.50f))
    } else {
      null
    },
    modifier = Modifier
      .fillMaxWidth()
      .bringIntoViewRequester(bringIntoViewRequester)
      .semantics(mergeDescendants = true) {}
      .testTag("reading_item_${item.order}"),
  ) {
    Column(
      modifier = Modifier.padding(12.dp),
      verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Row(
          horizontalArrangement = Arrangement.spacedBy(6.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Surface(
            shape = RoundedCornerShape(8.dp),
            color = MaterialTheme.colorScheme.secondaryContainer,
          ) {
            Text(
              text = PersianDigits.formatInt(item.order),
              style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
              color = MaterialTheme.colorScheme.onSecondaryContainer,
              modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
            )
          }
          BlockRoleBadge(type = item.role)
          if (isActive) {
            Surface(
              shape = RoundedCornerShape(6.dp),
              color = MaterialTheme.colorScheme.primary,
              modifier = Modifier
                .semantics(mergeDescendants = true) {}
                .testTag("active_reading_item_badge"),
            ) {
              Text(
                text = "در حال خواندن",
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
              )
            }
          }
        }

        val pauseSec = PersianDigits.toPersianDigits(
          String.format(java.util.Locale.US, "%.1f", item.pauseAfterMillis / 1000f).replace('.', '٫')
        )
        Row(
          horizontalArrangement = Arrangement.spacedBy(4.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Text(
            text = "ص ${PersianDigits.formatInt(item.pageNumber)} • مکث ${pauseSec}ث",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          if (onStartFromItem != null) {
            IconButton(
              onClick = { onStartFromItem((item.order - 1).coerceAtLeast(0)) },
              modifier = Modifier
                .minimumInteractiveComponentSize()
                .testTag("start_from_item_${item.order}"),
            ) {
              Icon(
                imageVector = Icons.Default.PlayArrow,
                contentDescription = "شروع خواندن از اینجا",
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(18.dp),
              )
            }
          }
        }
      }

      DirectionalBlockText(
        text = item.spokenText,
        language = item.language,
        style = when {
          item.role == DocumentBlockType.PAGE_TITLE ->
            MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold)
          isActive ->
            MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold)
          else ->
            MaterialTheme.typography.bodyMedium
        },
        color = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.fillMaxWidth(),
      )
    }
  }
}

@Composable
private fun SkippedBlockCard(
  skipped: SkippedReadingBlock,
  index: Int,
) {
  Card(
    shape = RoundedCornerShape(12.dp),
    colors = CardDefaults.cardColors(
      containerColor = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.45f),
    ),
    modifier = Modifier
      .fillMaxWidth()
      .semantics(mergeDescendants = true) {}
      .testTag("skipped_block_$index"),
  ) {
    Column(
      modifier = Modifier.padding(10.dp),
      verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        BlockRoleBadge(type = skipped.block.type)
        Text(
          text = "ص ${PersianDigits.formatInt(skipped.pageNumber)} • ${skipped.reason}",
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
      DirectionalBlockText(
        text = skipped.block.text,
        language = skipped.block.language,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.fillMaxWidth(),
      )
    }
  }
}

@Composable
internal fun TtsActionFooter(
  ttsAvailability: TtsAvailability,
  onReadAloudClick: () -> Unit = {},
  onOpenModels: (() -> Unit)? = null,
) {
  val isReady = ttsAvailability is TtsAvailability.Ready
  val disabledReason = when (ttsAvailability) {
    is TtsAvailability.Ready -> null
    is TtsAvailability.Loading -> ttsAvailability.message
    is TtsAvailability.Unavailable -> ttsAvailability.reason
  }
  val unavailable = ttsAvailability as? TtsAvailability.Unavailable

  Surface(
    tonalElevation = 3.dp,
    shadowElevation = 6.dp,
    color = MaterialTheme.colorScheme.surfaceContainerLow,
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .navigationBarsPadding()
        .padding(horizontal = 16.dp, vertical = 12.dp),
      verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        KetabkhanPrimaryButton(
          text = "خواندن صوتی",
          onClick = onReadAloudClick,
          enabled = isReady,
          icon = Icons.Default.GraphicEq,
          modifier = Modifier
            .weight(1f)
            .testTag("read_aloud_button"),
        )
        KetabkhanSecondaryButton(
          text = "خروجی MP3",
          onClick = {},
          enabled = false,
          icon = Icons.Default.AudioFile,
          modifier = Modifier
            .weight(1f)
            .testTag("export_mp3_button"),
        )
      }

      if (disabledReason != null) {
        Text(
          text = disabledReason,
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.testTag("tts_unavailable_reason"),
        )
      }

      Text(
        text = "خروجی MP3 در مرحلهٔ بعد فعال می‌شود.",
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.testTag("export_mp3_hint"),
      )

      if (unavailable != null && unavailable.missingModel && onOpenModels != null) {
        OutlinedButton(
          onClick = onOpenModels,
          shape = RoundedCornerShape(12.dp),
          modifier = Modifier
            .align(Alignment.End)
            .minimumInteractiveComponentSize()
            .testTag("tts_footer_open_models_button"),
        ) {
          Text(
            text = "ورود مدل صوتی",
            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
          )
        }
      }
    }
  }
}
