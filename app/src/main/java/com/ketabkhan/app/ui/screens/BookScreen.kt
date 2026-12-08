package com.ketabkhan.app.ui.screens

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.view.WindowManager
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
import androidx.compose.material.icons.filled.DashboardCustomize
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
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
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
import com.ketabkhan.app.domain.reading.PlaybackState
import com.ketabkhan.app.domain.text.BidiDirectionIsolator
import com.ketabkhan.app.domain.text.PersianDigits
import com.ketabkhan.app.domain.text.SearchResult
import com.ketabkhan.app.domain.tts.TtsAvailability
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
  onOpenModels: (() -> Unit)? = null,
) {
  val uiState by viewModel.uiState.collectAsStateWithLifecycle()
  val isSearchActive by viewModel.isSearchActive.collectAsStateWithLifecycle()
  val searchResults by viewModel.searchResults.collectAsStateWithLifecycle()
  val scrollToPageEvent by viewModel.scrollToPageEvent.collectAsStateWithLifecycle()
  val playbackState by viewModel.playbackState.collectAsStateWithLifecycle()
  val activePlaybackPlan by viewModel.activePlaybackPlan.collectAsStateWithLifecycle()

  val followAlong = remember(playbackState, activePlaybackPlan) {
    deriveFollowAlongUiState(playbackState, activePlaybackPlan)
  }
  val isAudioActive = playbackState is PlaybackState.Playing || playbackState is PlaybackState.Synthesizing
  KeepScreenOn(enabled = isAudioActive)

  LaunchedEffect(viewModel) {
    viewModel.refreshTtsAvailability()
  }

  var showDisplaySettings by rememberSaveable { mutableStateOf(false) }
  var showRangePicker by rememberSaveable { mutableStateOf(false) }
  var showReadingSettings by rememberSaveable { mutableStateOf(false) }
  var showSearchSheet by rememberSaveable { mutableStateOf(false) }
  var showPlaybackSheet by rememberSaveable { mutableStateOf(false) }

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
              onClick = { showDisplaySettings = true },
              modifier = Modifier
                .minimumInteractiveComponentSize()
                .testTag("book_display_settings_button"),
            ) {
              Icon(
                imageVector = Icons.Default.DashboardCustomize,
                contentDescription = "تنظیمات نمایش و بازه",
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
        if (playbackState != PlaybackState.Idle) {
          val miniTotalItems = (activePlaybackPlan ?: loadedState.rangeSummary.readingPlan).items.size
          PlaybackMiniBar(
            playbackState = playbackState,
            fallbackTotalItems = miniTotalItems,
            onPause = { viewModel.pauseReadingPlayback() },
            onResume = { viewModel.resumeReadingPlayback() },
            onStop = { viewModel.stopReadingPlayback() },
            onExpand = { showPlaybackSheet = true },
          )
        } else {
          TtsActionFooter(
            ttsAvailability = loadedState.ttsAvailability,
            onReadAloudClick = { showPlaybackSheet = true },
            onOpenModels = onOpenModels,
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
              onReextractClick = { viewModel.reextractBook() },
              onDismissError = { viewModel.dismissReextractionError() },
              onStartPlaybackFromItem = { startIndex ->
                viewModel.startReadingPlayback(startIndex = startIndex)
              },
              onStartPlaybackFromBlock = { blockId, pageNumber ->
                viewModel.startPlaybackFromBlock(blockId = blockId, pageNumber = pageNumber)
              },
              activeBlockId = followAlong.activeBlockId,
              activePageNumber = followAlong.activePageNumber,
              activeItemOrder = followAlong.activeItemOrder,
              followActive = followAlong.followActive,
            )
          }

          if (showDisplaySettings) {
            BookDisplaySettingsSheet(
              viewMode = state.viewMode,
              displayFormat = state.displayFormat,
              textSource = state.textSource,
              onViewModeChange = { viewModel.setViewMode(it) },
              onDisplayFormatChange = { viewModel.setDisplayFormat(it) },
              onTextSourceChange = { viewModel.setTextSource(it) },
              onOpenRangePicker = {
                showDisplaySettings = false
                showRangePicker = true
              },
              onDismiss = { showDisplaySettings = false },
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

          if (showPlaybackSheet) {
            ReadingPlaybackSheet(
              viewModel = viewModel,
              onDismiss = { showPlaybackSheet = false },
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
  onReextractClick: () -> Unit,
  onDismissError: () -> Unit,
  onStartPlaybackFromItem: ((Int) -> Unit)? = null,
  onStartPlaybackFromBlock: ((String, Int) -> Unit)? = null,
  activeBlockId: String? = null,
  activePageNumber: Int? = null,
  activeItemOrder: Int? = null,
  followActive: Boolean = false,
  modifier: Modifier = Modifier,
) {
  val listState = rememberLazyListState()
  val quality = state.content.meta.qualityReport
  val qualityWarningMessage = quality.warningMessage?.takeIf { quality.status != PdfQualityStatus.OK }
  val hasQualityWarning = qualityWarningMessage != null
  val canStartPlayback = state.ttsAvailability is TtsAvailability.Ready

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

  LaunchedEffect(activePageNumber, followActive, state.viewMode) {
    if (!followActive || state.viewMode != BookViewMode.FULL_PAGES) return@LaunchedEffect
    val targetPageNumber = activePageNumber ?: return@LaunchedEffect
    val pageIndex = state.content.pages.indexOfFirst { it.pageNumber == targetPageNumber }
    if (pageIndex >= 0) {
      val headerOffset = (if (state.content.isCacheOutdated) 1 else 0) + (if (hasQualityWarning) 1 else 0)
      listState.animateScrollToItem(headerOffset + pageIndex)
    }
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
          if (qualityWarningMessage != null) {
            item(key = "quality_warning_banner") {
              val title = if (quality.status == PdfQualityStatus.LIKELY_SCANNED_IMAGE) {
                "هشدار PDF تصویری (OCR)"
              } else {
                "هشدار خرابی نگاشت فونت"
              }
              WarningBanner(
                title = title,
                message = qualityWarningMessage,
              )
            }
          }
          items(state.content.pages, key = { it.pageNumber }) { page ->
            PageTextCard(
              page = page,
              textSource = state.textSource,
              displayFormat = state.displayFormat,
              canStartPlayback = canStartPlayback,
              onStartFromBlock = onStartPlaybackFromBlock,
              activeBlockId = activeBlockId,
              followActive = followActive,
            )
          }
        }
      }

      BookViewMode.SELECTED_RANGE -> {
        RangePreviewContent(
          state = state,
          onReextractClick = onReextractClick,
          onDismissError = onDismissError,
          onStartFromItem = if (canStartPlayback) onStartPlaybackFromItem else null,
          activeItemOrder = activeItemOrder,
          followActive = followActive,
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
