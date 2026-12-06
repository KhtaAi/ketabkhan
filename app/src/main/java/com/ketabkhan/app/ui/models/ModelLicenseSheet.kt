package com.ketabkhan.app.ui.models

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
import androidx.compose.material.icons.filled.Gavel
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ketabkhan.app.ui.components.KetabkhanPrimaryButton
import com.ketabkhan.app.ui.components.KetabkhanSecondaryButton

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModelLicenseSheet(
  alreadyAccepted: Boolean,
  infoOnly: Boolean,
  onAccept: () -> Unit,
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
        .testTag("model_license_sheet"),
      verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        Surface(
          shape = RoundedCornerShape(14.dp),
          color = MaterialTheme.colorScheme.secondaryContainer,
          modifier = Modifier.size(48.dp),
        ) {
          Icon(
            imageVector = if (alreadyAccepted) Icons.Default.VerifiedUser else Icons.Default.Gavel,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSecondaryContainer,
            modifier = Modifier.padding(12.dp),
          )
        }
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
          Text(
            text = "شرایط مجوز مدل صوتی فارسی",
            style = MaterialTheme.typography.titleLarge,
          )
          Text(
            text = "خانوادهٔ cilla / Pocket-TTS • مجوز CC BY-NC 4.0",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }

      Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(
          containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ),
        modifier = Modifier.fillMaxWidth(),
      ) {
        Column(
          modifier = Modifier.padding(16.dp),
          verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
          LicenseBullet(
            number = "۱",
            text = "مدل‌های صوتی فارسی این خانواده دارای لایسنس غیرتجاری (CC BY-NC 4.0) هستند و هرگونه استفادهٔ تجاری از آن‌ها مجاز نیست.",
          )
          LicenseBullet(
            number = "۲",
            text = "دسترسی به این مدل‌ها در مخزن منبع محدود (gated) است؛ مسئولیت دریافت مجوز دسترسی، دانلود قانونی و رعایت شرایط غیرتجاری با کاربر است.",
          )
          LicenseBullet(
            number = "۳",
            text = "اپلیکیشن «کتابخوان» هیچ مدلی را دانلود یا میزبانی نمی‌کند؛ فایل‌ها فقط از حافظهٔ دستگاه شما خوانده و در حافظهٔ خصوصی اپ نگهداری می‌شوند.",
          )
          LicenseBullet(
            number = "۴",
            text = "فایل‌های مدل هرگز در مخزن عمومی پروژه کامیت نمی‌شوند و روی همین دستگاه باقی می‌مانند.",
          )
        }
      }

      Spacer(modifier = Modifier.height(4.dp))

      if (infoOnly && alreadyAccepted) {
        KetabkhanPrimaryButton(
          text = "بستن",
          onClick = onDismiss,
          modifier = Modifier
            .fillMaxWidth()
            .testTag("license_close_button"),
        )
      } else {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
          KetabkhanSecondaryButton(
            text = "انصراف",
            onClick = onDismiss,
            modifier = Modifier
              .weight(1f)
              .testTag("license_cancel_button"),
          )
          KetabkhanPrimaryButton(
            text = "می‌پذیرم و ادامه",
            onClick = onAccept,
            modifier = Modifier
              .weight(1f)
              .testTag("license_accept_button"),
          )
        }
      }
    }
  }
}

@Composable
private fun LicenseBullet(
  number: String,
  text: String,
) {
  Row(
    verticalAlignment = Alignment.Top,
    horizontalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    Surface(
      shape = RoundedCornerShape(8.dp),
      color = MaterialTheme.colorScheme.primaryContainer,
      modifier = Modifier.size(24.dp),
    ) {
      Text(
        text = number,
        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
        color = MaterialTheme.colorScheme.onPrimaryContainer,
        modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
      )
    }
    Text(
      text = text,
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.onSurface,
      modifier = Modifier.weight(1f),
    )
  }
}
