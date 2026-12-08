package com.ketabkhan.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.ketabkhan.app.ui.components.KetabkhanPrimaryButton

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BookDisplaySettingsSheet(
  viewMode: BookViewMode,
  displayFormat: BookDisplayFormat,
  textSource: BookTextSource,
  onViewModeChange: (BookViewMode) -> Unit,
  onDisplayFormatChange: (BookDisplayFormat) -> Unit,
  onTextSourceChange: (BookTextSource) -> Unit,
  onOpenRangePicker: () -> Unit,
  onDismiss: () -> Unit,
) {
  val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

  ModalBottomSheet(
    onDismissRequest = onDismiss,
    sheetState = sheetState,
    shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
    modifier = Modifier.testTag("book_display_settings_sheet"),
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .verticalScroll(rememberScrollState())
        .navigationBarsPadding()
        .padding(vertical = 16.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
      ) {
        Text(
          text = "نمایش و بازهٔ کتاب",
          style = MaterialTheme.typography.headlineSmall,
        )
        Text(
          text = "حالت نمایش، قالب متن و منبع صفحات بلافاصله روی همین کتاب اعمال می‌شود.",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }

      BookTopControlsBar(
        viewMode = viewMode,
        displayFormat = displayFormat,
        textSource = textSource,
        onViewModeChange = onViewModeChange,
        onDisplayFormatChange = onDisplayFormatChange,
        onTextSourceChange = onTextSourceChange,
        onOpenRangePicker = onOpenRangePicker,
      )

      KetabkhanPrimaryButton(
        text = "بستن",
        onClick = onDismiss,
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = 16.dp)
          .testTag("display_settings_done_button"),
      )
    }
  }
}
