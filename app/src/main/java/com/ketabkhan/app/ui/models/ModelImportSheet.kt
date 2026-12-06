package com.ketabkhan.app.ui.models

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ketabkhan.app.ui.components.KetabkhanSecondaryButton

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModelImportSheet(
  onPickFolder: () -> Unit,
  onPickZip: () -> Unit,
  onDownloadFromHuggingFace: () -> Unit = {},
  onDismiss: () -> Unit,
) {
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
        .navigationBarsPadding()
        .padding(horizontal = 24.dp, vertical = 16.dp)
        .testTag("model_import_sheet"),
      verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
      Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
          text = "افزودن مدل صوتی فارسی",
          style = MaterialTheme.typography.titleLarge,
        )
        Text(
          text = "می‌توانید بستهٔ مدل را از حافظهٔ دستگاه وارد کنید یا به‌درخواست خود مستقیماً از هاگینگ‌فیس دانلود کنید.",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }

      ImportMethodCard(
        icon = Icons.Default.CloudDownload,
        title = "دانلود از هاگینگ‌فیس (مخزن + توکن)",
        subtitle = "دریافت مستقیم فایل‌های مجاز مدل از huggingface.co با لینک مخزن و توکن شخصی",
        onClick = onDownloadFromHuggingFace,
        testTag = "import_from_hf_option",
      )

      ImportMethodCard(
        icon = Icons.Default.FolderOpen,
        title = "انتخاب پوشهٔ مدل از حافظه (SAF)",
        subtitle = "انتخاب پوشهٔ استخراج‌شدهٔ مدل (شامل ریشه یا زیرپوشهٔ model / phonon)",
        onClick = onPickFolder,
        testTag = "import_from_folder_option",
      )

      ImportMethodCard(
        icon = Icons.Default.FolderZip,
        title = "انتخاب فایل فشردهٔ ZIP",
        subtitle = "انتخاب یک آرشیو zip. که در حافظهٔ خصوصی اپ استخراج و بررسی می‌شود",
        onClick = onPickZip,
        testTag = "import_from_zip_option",
      )

      Spacer(modifier = Modifier.height(2.dp))

      KetabkhanSecondaryButton(
        text = "انصراف",
        onClick = onDismiss,
        modifier = Modifier
          .fillMaxWidth()
          .testTag("cancel_import_sheet_button"),
      )
    }
  }
}

@Composable
private fun ImportMethodCard(
  icon: ImageVector,
  title: String,
  subtitle: String,
  onClick: () -> Unit,
  testTag: String,
) {
  Card(
    onClick = onClick,
    shape = RoundedCornerShape(18.dp),
    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    colors = CardDefaults.cardColors(
      containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    ),
    modifier = Modifier
      .fillMaxWidth()
      .minimumInteractiveComponentSize()
      .testTag(testTag),
  ) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .padding(16.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
      Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.primaryContainer,
        modifier = Modifier.size(48.dp),
      ) {
        Icon(
          imageVector = icon,
          contentDescription = null,
          tint = MaterialTheme.colorScheme.onPrimaryContainer,
          modifier = Modifier.padding(12.dp),
        )
      }

      Column(
        modifier = Modifier.weight(1f),
        verticalArrangement = Arrangement.spacedBy(4.dp),
      ) {
        Text(
          text = title,
          style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
          color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
          text = subtitle,
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    }
  }
}
