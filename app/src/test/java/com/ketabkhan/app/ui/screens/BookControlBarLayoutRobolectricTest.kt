package com.ketabkhan.app.ui.screens

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.ketabkhan.app.ui.theme.KetabkhanTheme
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class BookControlBarLayoutRobolectricTest {

  @get:Rule
  val composeTestRule = createComposeRule()

  @Test
  fun `top control bar renders single-line non-overlapping segments and clickable options at 320dp`() {
    assertTopControlBarLayoutAtWidth(320.dp)
  }

  @Test
  fun `top control bar renders single-line non-overlapping segments and clickable options at 400dp`() {
    assertTopControlBarLayoutAtWidth(400.dp)
  }

  private fun assertTopControlBarLayoutAtWidth(containerWidth: Dp) {
    var viewMode by mutableStateOf(BookViewMode.FULL_PAGES)
    var displayFormat by mutableStateOf(BookDisplayFormat.STRUCTURED)
    var textSource by mutableStateOf(BookTextSource.CLEANED)
    var rangePickerClickCount by mutableIntStateOf(0)
    val labelLayouts = mutableMapOf<String, TextLayoutResult>()
    var minTouchPx = 0f
    var expectedRangeWidthPx = 0f

    composeTestRule.setContent {
      val density = LocalDensity.current
      minTouchPx = with(density) { 48.dp.toPx() }
      expectedRangeWidthPx = with(density) { 152.dp.toPx() }

      KetabkhanTheme {
        Box(modifier = Modifier.width(containerWidth)) {
          BookTopControlsBar(
            viewMode = viewMode,
            displayFormat = displayFormat,
            textSource = textSource,
            onViewModeChange = { viewMode = it },
            onDisplayFormatChange = { displayFormat = it },
            onTextSourceChange = { textSource = it },
            onOpenRangePicker = { rangePickerClickCount += 1 },
            onLabelLayoutResult = { tag, result ->
              labelLayouts[tag] = result
            },
          )
        }
      }
    }

    composeTestRule.waitForIdle()

    val requiredTags = listOf(
      "book_top_controls_bar",
      "view_mode_segmented_row",
      "range_picker_action_row",
      "display_format_segmented_row",
      "text_source_segmented_row",
      "full_pages_tab",
      "selected_range_tab",
      "open_range_picker_button",
      "structured_view_tab",
      "plain_view_tab",
      "cleaned_text_tab",
      "raw_text_tab",
    )
    requiredTags.forEach { tag ->
      composeTestRule.onNodeWithTag(tag).assertIsDisplayed()
    }

    val labelTags = listOf(
      "full_pages_tab",
      "selected_range_tab",
      "open_range_picker_button",
      "structured_view_tab",
      "plain_view_tab",
      "cleaned_text_tab",
      "raw_text_tab",
    )
    labelTags.forEach { tag ->
      val layout = labelLayouts[tag]
      assertTrue("Expected text layout result for $tag at $containerWidth", layout != null)
      assertEquals("Expected single line for $tag at $containerWidth", 1, layout!!.lineCount)
    }

    assertSegmentPairNoOverlapAndEqualSizing(
      firstTag = "full_pages_tab",
      secondTag = "selected_range_tab",
      minHeightPx = minTouchPx,
      widthLabel = containerWidth,
    )
    assertSegmentPairNoOverlapAndEqualSizing(
      firstTag = "structured_view_tab",
      secondTag = "plain_view_tab",
      minHeightPx = minTouchPx,
      widthLabel = containerWidth,
    )
    assertSegmentPairNoOverlapAndEqualSizing(
      firstTag = "cleaned_text_tab",
      secondTag = "raw_text_tab",
      minHeightPx = minTouchPx,
      widthLabel = containerWidth,
    )

    val row1Bounds = boundsOf("view_mode_segmented_row")
    val actionRowBounds = boundsOf("range_picker_action_row")
    val rangeButtonBounds = boundsOf("open_range_picker_button")
    val row2Bounds = boundsOf("display_format_segmented_row")
    val row3Bounds = boundsOf("text_source_segmented_row")

    assertTrue("Expected range button height >= 48dp", rangeButtonBounds.height >= minTouchPx - 1f)
    assertTrue(
      "Expected fixed independent width for range button at $containerWidth",
      abs(rangeButtonBounds.width - expectedRangeWidthPx) <= 2f,
    )
    assertNoVerticalOverlap(row1Bounds, actionRowBounds, "row1 -> actionRow")
    assertNoVerticalOverlap(actionRowBounds, row2Bounds, "actionRow -> row2")
    assertNoVerticalOverlap(row2Bounds, row3Bounds, "row2 -> row3")

    listOf(
      "full_pages_tab",
      "selected_range_tab",
      "open_range_picker_button",
      "structured_view_tab",
      "plain_view_tab",
      "cleaned_text_tab",
      "raw_text_tab",
    ).forEach { tag ->
      composeTestRule.onNodeWithTag(tag).assertHasClickAction()
    }

    composeTestRule.onNodeWithTag("selected_range_tab").performClick()
    composeTestRule.waitForIdle()
    assertEquals(BookViewMode.SELECTED_RANGE, viewMode)

    composeTestRule.onNodeWithTag("full_pages_tab").performClick()
    composeTestRule.waitForIdle()
    assertEquals(BookViewMode.FULL_PAGES, viewMode)

    composeTestRule.onNodeWithTag("plain_view_tab").performClick()
    composeTestRule.waitForIdle()
    assertEquals(BookDisplayFormat.PLAIN, displayFormat)

    composeTestRule.onNodeWithTag("structured_view_tab").performClick()
    composeTestRule.waitForIdle()
    assertEquals(BookDisplayFormat.STRUCTURED, displayFormat)

    composeTestRule.onNodeWithTag("raw_text_tab").performClick()
    composeTestRule.waitForIdle()
    assertEquals(BookTextSource.RAW, textSource)

    composeTestRule.onNodeWithTag("cleaned_text_tab").performClick()
    composeTestRule.waitForIdle()
    assertEquals(BookTextSource.CLEANED, textSource)

    composeTestRule.onNodeWithTag("open_range_picker_button").performClick()
    composeTestRule.waitForIdle()
    assertEquals(1, rangePickerClickCount)
  }

  private fun assertSegmentPairNoOverlapAndEqualSizing(
    firstTag: String,
    secondTag: String,
    minHeightPx: Float,
    widthLabel: Dp,
  ) {
    val firstBounds = boundsOf(firstTag)
    val secondBounds = boundsOf(secondTag)

    assertTrue("$firstTag height >= 48dp at $widthLabel", firstBounds.height >= minHeightPx - 1f)
    assertTrue("$secondTag height >= 48dp at $widthLabel", secondBounds.height >= minHeightPx - 1f)
    assertTrue(
      "Equal heights expected for $firstTag and $secondTag at $widthLabel",
      abs(firstBounds.height - secondBounds.height) <= 1.5f,
    )
    assertTrue(
      "Equal weights/widths expected for $firstTag and $secondTag at $widthLabel",
      abs(firstBounds.width - secondBounds.width) <= 2f,
    )
    val horizontalOverlap = minOf(firstBounds.right, secondBounds.right) - maxOf(firstBounds.left, secondBounds.left)
    assertTrue(
      "Segments $firstTag and $secondTag must not overlap horizontally at $widthLabel (overlap=$horizontalOverlap)",
      horizontalOverlap <= 1f,
    )
  }

  private fun assertNoVerticalOverlap(upper: Rect, lower: Rect, pairName: String) {
    assertTrue(
      "Expected $pairName without overlap (upper.bottom=${upper.bottom}, lower.top=${lower.top})",
      upper.bottom <= lower.top + 0.5f,
    )
  }

  private fun boundsOf(tag: String): Rect {
    return composeTestRule.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot
  }
}
