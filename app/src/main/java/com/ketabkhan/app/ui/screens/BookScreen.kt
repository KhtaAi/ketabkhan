package com.ketabkhan.app.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ketabkhan.app.data.pdf.BlockLanguage
import com.ketabkhan.app.data.pdf.PdfQualityStatus
import com.ketabkhan.app.domain.text.BidiDirectionIsolator
import com.ketabkhan.app.domain.text.PersianDigits
import com.ketabkhan.app.domain.text.SearchResult
import com.ketabkhan.app.ui.components.ErrorBanner
import com.ketabkhan.app.ui.components.ExtractionProgressCard
import com.ketabkhan.app.ui.components.OutdatedCacheBanner
import com.ketabkhan.app.ui.components.PdfPasswordSheet
import com.ketabkhan.app.ui.components.WarningBanner

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BookScreen(
  viewModel: BookViewModel,
  onNavigateBack: () -> Unit,
) {
  val uiState by viewModel.uiState.collectAsStateWithLifecycle()
  val isSearchActive by viewModel.isSearchActive.collectAsStateWithLifecycle()
  val searchResults by viewModel.searchResults.collectAsStateWithLifecycle()
  val scrollToPageEvent by viewModel.scrollToPageEvent.collectAsStateWithLifecycle()

  var showRangePicker by rememberSaveable { mutableStateOf(false) }
  var showReadingSettings by rememberSaveable { mutableStateOf(false) }
  var showSearchSheet by rememberSaveable { mutableStateOf(false) }

  BackHandler(enabled = isSearchActive) {
    viewModel.clearSearch()
  }

  val loadedState = uiState as? BookUiState.Loaded
  val topTitle = loadedState?.content?.meta?.title ?: "کتاب"

  Scaffold(
    topBar = {
      TopAppBar(
        title = {
          Text(
            text = topTitle,
            style = MaterialTheme.typography.titleLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        },
        navigationIcon = {
          IconButton(
            onClick = {
              if (isSearchActive) {
                viewModel.clearSearch()
              } else {
                onNavigateBack()
              }
            },
            modifier = Modifier
              .minimumInteractiveComponentSize()
              .testTag("book_back_button"),
          ) {
            Icon(
              imageVector = Icons.AutoMirrored.Filled.ArrowBack,
              contentDescription = "بازگشت به کتابخانه",
            )
          }
        },
        actions = {
          if (loadedState != null) {
            IconButton(
              onClick = { showSearchSheet = true },
              modifier = Modifier
                .minimumInteractiveComponentSize()
                .testTag("book_search_button"),
            ) {
              Icon(
                imageVector = Icons.Default.Search,
                contentDescription = "جستجو در کتاب",
              )
            }
            IconButton(
              onClick = { showReadingSettings = true },
              modifier = Modifier
                .minimumInteractiveComponentSize()
                .testTag("reading_settings_button"),
            ) {
              Icon(
                imageVector = Icons.Default.Tune,
                contentDescription = "تنظیمات خواندن",
              )
            }
            IconButton(
              onClick = { viewModel.reextractBook() },
              enabled = !loadedState.isReextracting,
              modifier = Modifier
                .minimumInteractiveComponentSize()
                .testTag("reextract_book_button"),
            ) {
              Icon(
                imageVector = Icons.Default.Refresh,
                contentDescription = "استخراج دوباره",
              )
            }
          }
        },
        colors = TopAppBarDefaults.topAppBarColors(
          containerColor = MaterialTheme.colorScheme.background,
        ),
      )
    },
    bottomBar = {
      if (loadedState != null) {
        TtsActionFooter(ttsAvailability = loadedState.ttsAvailability)
      }
    },
  ) { innerPadding ->
    Box(
      modifier = Modifier
        .fillMaxSize()
        .padding(innerPadding),
      contentAlignment = Alignment.TopCenter,
    ) {
      when (val state = uiState) {
        is BookUiState.Loading -> {
          Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center,
          ) {
            CircularProgressIndicator()
          }
        }

        is BookUiState.Error -> {
          Column(
            modifier = Modifier
              .fillMaxWidth()
              .widthIn(max = 640.dp)
              .padding(24.dp),
          ) {
            ErrorBanner(message = state.message)
          }
        }

        is BookUiState.Loaded -> {
          if (isSearchActive) {
            BookSearchResultsView(
              searchResults = searchResults,
              onResultClick = { pageNum ->
                viewModel.jumpToPage(pageNum)
                viewModel.clearSearch()
              },
              onCloseSearch = { viewModel.clearSearch() },
            )
          } else {
            BookLoadedContent(
              state = state,
              scrollToPageEvent = scrollToPageEvent,
              onScrollConsumed = { viewModel.consumeScrollToPage() },
              onViewModeChange = { viewModel.setViewMode(it) },
              onTextSourceChange = { viewModel.setTextSource(it) },
              onDisplayFormatChange = { viewModel.setDisplayFormat(it) },
              onOpenRangePicker = { showRangePicker = true },
              onReextractClick = { viewModel.reextractBook() },
              onDismissError = { viewModel.dismissReextractionError() },
            )
          }

          if (showSearchSheet) {
            BookSearchSheet(
              onSearch = { query ->
                viewModel.performSearch(query)
                showSearchSheet = false
              },
              onDismiss = { showSearchSheet = false },
            )
          }

          if (showRangePicker) {
            RangePickerSheet(
              pages = state.content.pages,
              initialStartPage = state.rangeStart,
              initialEndPage = state.rangeEnd,
              textSource = state.textSource,
              readingSettings = state.readingSettings,
              onComputePreview = { pages, s, e ->
                viewModel.previewRange(pages, s, e, state.textSource, state.readingSettings)
              },
              onConfirmRange = { start, end ->
                viewModel.applyPageRange(start, end)
                showRangePicker = false
              },
              onDismiss = { showRangePicker = false },
            )
          }

          if (showReadingSettings) {
            ReadingSettingsSheet(
              initialSettings = state.readingSettings,
              onSaveSettings = { updated ->
                viewModel.updateReadingSettings(updated)
                showReadingSettings = false
              },
              onDismiss = { showReadingSettings = false },
            )
          }

          state.passwordPrompt?.let { prompt ->
            PdfPasswordSheet(
              bookTitle = prompt.bookTitle,
              errorMessage = prompt.errorMessage,
              onSubmitPassword = { viewModel.submitPassword(it) },
              onDismiss = { viewModel.cancelPasswordPrompt() },
            )
          }
        }
      }
    }
  }
}

@Composable
internal fun BookLoadedContent(
  state: BookUiState.Loaded,
  scrollToPageEvent: Pair<Int, Long>?,
  onScrollConsumed: () -> Unit,
  onViewModeChange: (BookViewMode) -> Unit,
  onTextSourceChange: (BookTextSource) -> Unit,
  onDisplayFormatChange: (BookDisplayFormat) -> Unit,
  onOpenRangePicker: () -> Unit,
  onReextractClick: () -> Unit,
  onDismissError: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val listState = rememberLazyListState()
  val quality = state.content.meta.qualityReport
  val hasQualityWarning = quality.status != PdfQualityStatus.OK && quality.warningMessage != null

  LaunchedEffect(scrollToPageEvent, state.viewMode) {
    val event = scrollToPageEvent ?: return@LaunchedEffect
    if (state.viewMode != BookViewMode.FULL_PAGES) return@LaunchedEffect
    val targetPageNumber = event.first
    val pageIndex = state.content.pages.indexOfFirst { it.pageNumber == targetPageNumber }
    if (pageIndex >= 0) {
      val headerOffset = (if (state.content.isCacheOutdated) 1 else 0) + (if (hasQualityWarning) 1 else 0)
      listState.animateScrollToItem(headerOffset + pageIndex)
    }
    onScrollConsumed()
  }

  Column(
    modifier = modifier
      .fillMaxSize()
      .widthIn(max = 760.dp),
    verticalArrangement = Arrangement.spacedBy(0.dp),
  ) {
    if (state.reextractionError != null) {
      ErrorBanner(
        message = state.reextractionError,
        onDismiss = onDismissError,
        modifier = Modifier.padding(16.dp),
      )
    }

    if (state.isReextracting && state.reextractionProgress != null) {
      ExtractionProgressCard(
        progress = state.reextractionProgress,
        modifier = Modifier.padding(16.dp),
      )
    }

    Surface(
      tonalElevation = 1.dp,
      color = MaterialTheme.colorScheme.surface,
      modifier = Modifier.fillMaxWidth(),
    ) {
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          SingleChoiceSegmentedButtonRow {
            SegmentedButton(
              selected = state.viewMode == BookViewMode.FULL_PAGES,
              onClick = { onViewModeChange(BookViewMode.FULL_PAGES) },
              shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
              modifier = Modifier.testTag("full_pages_tab"),
            ) {
              Text("کل کتاب")
            }
            SegmentedButton(
              selected = state.viewMode == BookViewMode.SELECTED_RANGE,
              onClick = { onViewModeChange(BookViewMode.SELECTED_RANGE) },
              shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
              modifier = Modifier.testTag("selected_range_tab"),
            ) {
              Text("بازه انتخابی")
            }
          }

          OutlinedButton(
            onClick = onOpenRangePicker,
            modifier = Modifier
              .minimumInteractiveComponentSize()
              .testTag("open_range_picker_button"),
          ) {
            Icon(
              imageVector = Icons.Default.DateRange,
              contentDescription = null,
              modifier = Modifier.size(16.dp),
            )
            Spacer(modifier = Modifier.size(6.dp))
            Text("انتخاب بازه")
          }
        }

        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          SingleChoiceSegmentedButtonRow {
            SegmentedButton(
              selected = state.textSource == BookTextSource.CLEANED,
              onClick = { onTextSourceChange(BookTextSource.CLEANED) },
              shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
              modifier = Modifier.testTag("cleaned_text_tab"),
            ) {
              Text("متن پاکسازی‌شده")
            }
            SegmentedButton(
              selected = state.textSource == BookTextSource.RAW,
              onClick = { onTextSourceChange(BookTextSource.RAW) },
              shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
              modifier = Modifier.testTag("raw_text_tab"),
            ) {
              Text("متن خام")
            }
          }

          if (state.textSource == BookTextSource.CLEANED) {
            SingleChoiceSegmentedButtonRow {
              SegmentedButton(
                selected = state.displayFormat == BookDisplayFormat.STRUCTURED,
                onClick = { onDisplayFormatChange(BookDisplayFormat.STRUCTURED) },
                shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
                modifier = Modifier.testTag("structured_view_tab"),
              ) {
                Text("ساختاردار")
              }
              SegmentedButton(
                selected = state.displayFormat == BookDisplayFormat.PLAIN,
                onClick = { onDisplayFormatChange(BookDisplayFormat.PLAIN) },
                shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
                modifier = Modifier.testTag("plain_view_tab"),
              ) {
                Text("ساده")
              }
            }
          }
        }
      }
    }

    when (state.viewMode) {
      BookViewMode.FULL_PAGES -> {
        LazyColumn(
          state = listState,
          modifier = Modifier
            .weight(1f)
            .fillMaxWidth()
            .testTag("full_pages_list"),
          contentPadding = PaddingValues(16.dp),
          verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
          if (state.content.isCacheOutdated) {
            item(key = "outdated_cache_banner") {
              OutdatedCacheBanner(
                onReextractClick = onReextractClick,
                isReextracting = state.isReextracting,
              )
            }
          }
          if (hasQualityWarning) {
            val warningMessage = quality.warningMessage
            if (warningMessage != null) {
              item(key = "quality_warning_banner") {
                val title = if (quality.status == PdfQualityStatus.LIKELY_SCANNED_IMAGE) {
                  "هشدار PDF تصویری (OCR)"
                } else {
                  "هشدار خرابی نگاشت فونت"
                }
                WarningBanner(
                  title = title,
                  message = warningMessage,
                )
              }
            }
          }
          items(state.content.pages, key = { it.pageNumber }) { page ->
            PageTextCard(
              page = page,
              textSource = state.textSource,
              displayFormat = state.displayFormat,
            )
          }
        }
      }

      BookViewMode.SELECTED_RANGE -> {
        RangePreviewContent(
          state = state,
          onReextractClick = onReextractClick,
          onDismissError = onDismissError,
          modifier = Modifier
            .weight(1f)
            .fillMaxWidth(),
        )
      }
    }
  }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BookSearchSheet(
  onSearch: (String) -> Unit,
  onDismiss: () -> Unit,
) {
  var query by rememberSaveable { mutableStateOf("") }
  val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

  ModalBottomSheet(
    onDismissRequest = onDismiss,
    sheetState = sheetState,
    shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .verticalScroll(rememberScrollState())
        .imePadding()
        .navigationBarsPadding()
        .padding(horizontal = 24.dp, vertical = 16.dp),
      verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
      Text(
        text = "جستجو در متن کتاب",
        style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
      )

      OutlinedTextField(
        value = query,
        onValueChange = { query = it },
        label = { Text("جستجو در کتاب") },
        singleLine = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(
          onSearch = {
            onSearch(query)
          },
        ),
        modifier = Modifier
          .fillMaxWidth()
          .testTag("search_query_input"),
      )

      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        OutlinedButton(
          onClick = onDismiss,
          modifier = Modifier
            .weight(1f)
            .height(50.dp)
            .minimumInteractiveComponentSize()
            .testTag("search_cancel_button"),
        ) {
          Text("انصراف")
        }

        Button(
          onClick = {
            onSearch(query)
          },
          modifier = Modifier
            .weight(1f)
            .height(50.dp)
            .minimumInteractiveComponentSize()
            .testTag("search_submit_button"),
        ) {
          Text("جستجو")
        }
      }
      Spacer(modifier = Modifier.height(8.dp))
    }
  }
}

@Composable
internal fun BookSearchResultsView(
  searchResults: List<SearchResult>?,
  onResultClick: (Int) -> Unit,
  onCloseSearch: () -> Unit,
) {
  Column(
    modifier = Modifier
      .fillMaxSize()
      .widthIn(max = 760.dp)
      .padding(16.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Text(
        text = if (searchResults == null) {
          "در حال جستجو..."
        } else {
          "نتایج جستجو (${PersianDigits.formatInt(searchResults.size)})"
        },
        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
      )
      Button(
        onClick = onCloseSearch,
        modifier = Modifier
          .minimumInteractiveComponentSize()
          .testTag("close_search_results_button"),
      ) {
        Text("بستن نتایج")
      }
    }

    if (searchResults == null) {
      Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
      ) {
        CircularProgressIndicator()
      }
    } else if (searchResults.isEmpty()) {
      Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
      ) {
        Text(
          text = "نتیجه‌ای یافت نشد",
          style = MaterialTheme.typography.bodyLarge,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.testTag("search_empty_message"),
        )
      }
    } else {
      LazyColumn(
        modifier = Modifier
          .fillMaxSize()
          .testTag("search_results_list"),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        contentPadding = PaddingValues(bottom = 24.dp),
      ) {
        itemsIndexed(searchResults) { index, result ->
          SearchResultCard(
            result = result,
            index = index,
            onClick = { onResultClick(result.pageNumber) },
          )
        }
      }
    }
  }
}

@Composable
internal fun SearchResultCard(
  result: SearchResult,
  index: Int,
  onClick: () -> Unit,
) {
  Surface(
    onClick = onClick,
    shape = RoundedCornerShape(12.dp),
    color = MaterialTheme.colorScheme.surfaceContainerLow,
    modifier = Modifier
      .fillMaxWidth()
      .minimumInteractiveComponentSize()
      .testTag("search_result_item_${result.pageNumber}_$index"),
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .padding(12.dp),
      verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      Surface(
        shape = RoundedCornerShape(6.dp),
        color = MaterialTheme.colorScheme.secondaryContainer,
      ) {
        Text(
          text = "صفحهٔ ${PersianDigits.formatInt(result.pageNumber)}",
          style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
          color = MaterialTheme.colorScheme.onSecondaryContainer,
          modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
        )
      }

      HighlightedSearchResultText(
        matchedText = result.matchedText,
        matchIndex = result.matchIndex,
        length = result.length,
        style = MaterialTheme.typography.bodyMedium,
        textColor = MaterialTheme.colorScheme.onSurface,
        highlightColor = MaterialTheme.colorScheme.primaryContainer,
      )
    }
  }
}

@Composable
internal fun HighlightedSearchResultText(
  matchedText: String,
  matchIndex: Int,
  length: Int,
  style: TextStyle,
  textColor: Color,
  highlightColor: Color,
) {
  val highlightTextColor = MaterialTheme.colorScheme.onPrimaryContainer
  val isLatin = remember(matchedText) {
    BidiDirectionIsolator.classifyBlockLanguage(matchedText) == BlockLanguage.LATIN
  }
  val annotatedString = remember(matchedText, matchIndex, length, highlightColor, highlightTextColor) {
    buildAnnotatedString {
      if (matchIndex in matchedText.indices && length > 0 && matchIndex + length <= matchedText.length) {
        append(matchedText.substring(0, matchIndex))
        withStyle(
          SpanStyle(
            background = highlightColor,
            fontWeight = FontWeight.Bold,
            color = highlightTextColor,
          ),
        ) {
          append(matchedText.substring(matchIndex, matchIndex + length))
        }
        append(matchedText.substring(matchIndex + length))
      } else {
        append(matchedText)
      }
    }
  }
  Text(
    text = annotatedString,
    style = style.copy(
      textDirection = if (isLatin) TextDirection.Ltr else TextDirection.Rtl,
    ),
    color = textColor,
  )
}
