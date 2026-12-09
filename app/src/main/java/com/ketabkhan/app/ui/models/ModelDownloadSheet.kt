package com.ketabkhan.app.ui.models

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.FolderSpecial
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.ketabkhan.app.data.model.remote.ModelDownloadPlan
import com.ketabkhan.app.data.model.remote.ModelDownloadSelection
import com.ketabkhan.app.domain.text.PersianDigits
import com.ketabkhan.app.ui.components.ErrorBanner
import com.ketabkhan.app.ui.components.KetabkhanPrimaryButton
import com.ketabkhan.app.ui.components.KetabkhanSecondaryButton

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModelDownloadSheet(
  state: HfDownloadSheetState,
  onRepoChange: (String) -> Unit,
  onRevisionChange: (String) -> Unit,
  onTokenChange: (String) -> Unit,
  onRememberTokenChange: (Boolean) -> Unit,
  onClearSavedToken: () -> Unit,
  onSelectionChange: (ModelDownloadSelection) -> Unit,
  onIncompatibleAckChange: (Boolean) -> Unit = {},
  onFetchFileTree: () -> Unit,
  onConfirmDownload: () -> Unit,
  onDismiss: () -> Unit,
) {
  val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
  var showToken by rememberSaveable { mutableStateOf(false) }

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
        .padding(horizontal = 24.dp, vertical = 16.dp)
        .testTag("model_download_sheet"),
      verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        Surface(
          shape = RoundedCornerShape(14.dp),
          color = MaterialTheme.colorScheme.primaryContainer,
          modifier = Modifier.size(48.dp),
        ) {
          Icon(
            imageVector = Icons.Default.CloudDownload,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onPrimaryContainer,
            modifier = Modifier.padding(12.dp),
          )
        }
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
          Text(
            text = "دانلود مدل از هاگینگ‌فیس",
            style = MaterialTheme.typography.titleLarge,
          )
          Text(
            text = "دریافت مستقیم فقط به‌درخواست شما از huggingface.co",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }

      AnimatedVisibility(visible = state.errorMessage != null) {
        state.errorMessage?.let { error ->
          ErrorBanner(
            message = error,
            modifier = Modifier.testTag("hf_sheet_error_banner"),
          )
        }
      }

      AnimatedVisibility(visible = state.statusMessage != null) {
        state.statusMessage?.let { msg ->
          Surface(
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.secondaryContainer,
            modifier = Modifier
              .fillMaxWidth()
              .testTag("hf_sheet_status_banner"),
          ) {
            Text(
              text = msg,
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSecondaryContainer,
              modifier = Modifier.padding(12.dp),
            )
          }
        }
      }

      // Repo ID / URL input
      CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        OutlinedTextField(
          value = state.repoInput,
          onValueChange = onRepoChange,
          label = { Text("شناسه یا لینک مخزن هاگینگ‌فیس") },
          placeholder = { Text("mehdi-hf/cilla-mini") },
          singleLine = true,
          textStyle = MaterialTheme.typography.bodyMedium.copy(textDirection = TextDirection.Ltr),
          modifier = Modifier
            .fillMaxWidth()
            .testTag("hf_repo_input"),
        )
      }

      // Optional revision / commit SHA input
      CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        OutlinedTextField(
          value = state.revisionInput,
          onValueChange = onRevisionChange,
          label = { Text("نسخه / revision (اختیاری، پیش‌فرض main یا commit sha)") },
          placeholder = { Text("main") },
          singleLine = true,
          textStyle = MaterialTheme.typography.bodyMedium.copy(textDirection = TextDirection.Ltr),
          modifier = Modifier
            .fillMaxWidth()
            .testTag("hf_revision_input"),
        )
      }

      // Gated repository guidance
      Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth(),
      ) {
        Row(
          modifier = Modifier.padding(12.dp),
          horizontalArrangement = Arrangement.spacedBy(10.dp),
          verticalAlignment = Alignment.Top,
        ) {
          Icon(
            imageVector = Icons.Default.Security,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(20.dp),
          )
          Text(
            text = "این مخزن محدود (gated) است. پیش از دریافت فایل‌ها، شرایط دسترسی را با حساب خود در صفحهٔ مدل در سایت هاگینگ‌فیس بپذیرید و توکن خواندن (Read Token) خود را وارد کنید.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
          )
        }
      }

      // Masked Hugging Face Token input + show/hide toggle
      CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        OutlinedTextField(
          value = state.tokenInput,
          onValueChange = onTokenChange,
          label = { Text("توکن شخصی هاگینگ‌فیس (hf_...)") },
          singleLine = true,
          visualTransformation = if (showToken) VisualTransformation.None else PasswordVisualTransformation(),
          keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
          trailingIcon = {
            IconButton(
              onClick = { showToken = !showToken },
              modifier = Modifier
                .minimumInteractiveComponentSize()
                .testTag("hf_token_visibility_toggle"),
            ) {
              Icon(
                imageVector = if (showToken) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                contentDescription = if (showToken) "پنهان کردن توکن" else "نمایش توکن",
              )
            }
          },
          textStyle = MaterialTheme.typography.bodyMedium.copy(textDirection = TextDirection.Ltr),
          modifier = Modifier
            .fillMaxWidth()
            .testTag("hf_token_input"),
        )
      }

      // Remember token switch (default OFF) + security warning + clear saved token button
      Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
          containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ),
        modifier = Modifier.fillMaxWidth(),
      ) {
        Column(
          modifier = Modifier.padding(12.dp),
          verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            Column(modifier = Modifier.weight(1f)) {
              Text(
                text = "به‌خاطر سپردن توکن روی این دستگاه",
                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
              )
              Text(
                text = "هشدار امنیتی: در صورت خاموش بودن (پیش‌فرض)، توکن فقط در حافظهٔ همین نشست نگه داشته می‌شود. با روشن کردن، توکن فقط رمزگذاری‌شده در حافظهٔ خصوصی این اپ ذخیره می‌شود.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
            Spacer(modifier = Modifier.width(8.dp))
            Switch(
              checked = state.rememberToken,
              onCheckedChange = onRememberTokenChange,
              modifier = Modifier
                .minimumInteractiveComponentSize()
                .testTag("hf_remember_token_switch"),
            )
          }

          TextButton(
            onClick = onClearSavedToken,
            modifier = Modifier
              .align(Alignment.End)
              .minimumInteractiveComponentSize()
              .testTag("hf_clear_saved_token_button"),
          ) {
            Icon(
              imageVector = Icons.Default.DeleteSweep,
              contentDescription = null,
              modifier = Modifier.size(18.dp),
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text("پاک کردن توکن ذخیره‌شده")
          }
        }
      }

      // Component filter toggles
      Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
          containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ),
        modifier = Modifier.fillMaxWidth(),
      ) {
        Column(
          modifier = Modifier.padding(12.dp),
          verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
          Text(
            text = "انتخاب اجزای دانلود",
            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
            color = MaterialTheme.colorScheme.primary,
          )
          FilterCheckboxRow(
            label = "پوشهٔ phonon (مدل و وزن‌ها)",
            checked = state.selection.includePhonon,
            onCheckedChange = { onSelectionChange(state.selection.copy(includePhonon = it)) },
            testTag = "hf_filter_phonon",
          )
          FilterCheckboxRow(
            label = "فرادادهٔ ریشه (tokenizer.model / config.yaml)",
            checked = state.selection.includeRootMetadata,
            onCheckedChange = { onSelectionChange(state.selection.copy(includeRootMetadata = it)) },
            testTag = "hf_filter_root_metadata",
          )
          FilterCheckboxRow(
            label = "فایل‌های صوتی پوشهٔ prompts (صداهای مرجع)",
            checked = state.selection.includePromptsAudio,
            onCheckedChange = { onSelectionChange(state.selection.copy(includePromptsAudio = it)) },
            testTag = "hf_filter_prompts",
          )
          FilterCheckboxRow(
            label = "پوشهٔ samples (نمونه‌های آزمایشی — پیش‌فرض حذف)",
            checked = state.selection.includeSamples,
            onCheckedChange = { onSelectionChange(state.selection.copy(includeSamples = it)) },
            testTag = "hf_filter_samples",
          )
          FilterCheckboxRow(
            label = "فایل‌های پایتون (py.) و README — پیش‌فرض حذف",
            checked = state.selection.includeScriptsAndDocs,
            onCheckedChange = { onSelectionChange(state.selection.copy(includeScriptsAndDocs = it)) },
            testTag = "hf_filter_scripts_docs",
          )
        }
      }

      // Fetch file tree button
      OutlinedButton(
        onClick = onFetchFileTree,
        enabled = !state.isFetchingTree,
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier
          .fillMaxWidth()
          .height(50.dp)
          .minimumInteractiveComponentSize()
          .testTag("hf_fetch_files_button"),
      ) {
        if (state.isFetchingTree) {
          CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
          Spacer(modifier = Modifier.width(8.dp))
          Text("در حال دریافت فهرست فایل‌ها...")
        } else {
          Icon(
            imageVector = Icons.Default.FolderSpecial,
            contentDescription = null,
            modifier = Modifier.size(18.dp),
          )
          Spacer(modifier = Modifier.width(8.dp))
          Text("بررسی مخزن و نمایش فهرست فایل‌ها")
        }
      }

      // Download plan confirmation section
      state.downloadPlan?.let { plan ->
        DownloadPlanPreviewCard(
          plan = plan,
          availableSpaceBytes = state.availableSpaceBytes,
          requiredSpaceBytes = state.requiredSpaceBytes,
          hasEnoughSpace = state.hasEnoughSpace,
          incompatibleAcknowledged = state.incompatibleCheckpointAcknowledged,
          onIncompatibleAckChange = onIncompatibleAckChange,
        )
      }

      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        KetabkhanSecondaryButton(
          text = "انصراف",
          onClick = onDismiss,
          modifier = Modifier
            .weight(1f)
            .testTag("hf_cancel_download_sheet_button"),
        )

        val needsIncompatibleAck =
          state.downloadPlan != null &&
            state.downloadPlan.selectedFiles.isNotEmpty() &&
            !state.downloadPlan.hasPhononCompatibleCheckpoint

        val canConfirmDownload =
          state.downloadPlan != null &&
            state.downloadPlan.selectedFiles.isNotEmpty() &&
            state.hasEnoughSpace &&
            !state.isFetchingTree &&
            (!needsIncompatibleAck || state.incompatibleCheckpointAcknowledged)

        Button(
          onClick = onConfirmDownload,
          enabled = canConfirmDownload,
          shape = RoundedCornerShape(14.dp),
          modifier = Modifier
            .weight(1f)
            .height(50.dp)
            .minimumInteractiveComponentSize()
            .testTag("hf_confirm_download_button"),
        ) {
          Text(
            text = "تأیید و شروع دانلود",
            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }
      }
      Spacer(modifier = Modifier.height(6.dp))
    }
  }
}

@Composable
private fun FilterCheckboxRow(
  label: String,
  checked: Boolean,
  onCheckedChange: (Boolean) -> Unit,
  testTag: String,
) {
  Row(
    modifier = Modifier.fillMaxWidth(),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Checkbox(
      checked = checked,
      onCheckedChange = onCheckedChange,
      modifier = Modifier
        .minimumInteractiveComponentSize()
        .testTag(testTag),
    )
    Text(
      text = label,
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.onSurface,
      modifier = Modifier.weight(1f),
    )
  }
}

@Composable
private fun DownloadPlanPreviewCard(
  plan: ModelDownloadPlan,
  availableSpaceBytes: Long,
  requiredSpaceBytes: Long,
  hasEnoughSpace: Boolean,
  incompatibleAcknowledged: Boolean,
  onIncompatibleAckChange: (Boolean) -> Unit,
) {
  Card(
    shape = RoundedCornerShape(18.dp),
    colors = CardDefaults.cardColors(
      containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f),
    ),
    modifier = Modifier
      .fillMaxWidth()
      .testTag("hf_download_plan_card"),
  ) {
    Column(
      modifier = Modifier.padding(14.dp),
      verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Text(
        text = "برنامهٔ دانلود (${plan.repoId} • ${plan.revision})",
        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
        color = MaterialTheme.colorScheme.primary,
      )
      Text(
        text = "${PersianDigits.formatInt(plan.selectedFiles.size)} فایل منتخب • مجموع حجم: ${PersianDigits.formatFileSize(plan.totalSelectedBytes)} (${PersianDigits.formatInt(plan.excludedFiles.size)} فایل اضافی حذف شد)",
        style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Bold),
        color = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.testTag("hf_plan_summary_text"),
      )
      Text(
        text = "فضای آزاد حافظه: ${PersianDigits.formatFileSize(availableSpaceBytes)} (حداقل مورد نیاز: ${PersianDigits.formatFileSize(requiredSpaceBytes)})",
        style = MaterialTheme.typography.bodySmall,
        color = if (hasEnoughSpace) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
      )

      if (plan.selectedFiles.isEmpty()) {
        Text(
          text = "هیچ فایلی مطابق فیلترهای فعلی در این مخزن یافت نشد.",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.error,
        )
      } else {
        HorizontalDivider()
        for (file in plan.selectedFiles) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Text(
              text = file.remotePath,
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.onSurface,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
              modifier = Modifier.weight(1f),
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
              text = PersianDigits.formatFileSize(file.sizeBytes),
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }
      }

      if (plan.fallbackRootWeightsApplied) {
        Text(
          text = "چون پوشهٔ phonon فاقد فایل وزن safetensors. بود، فایل وزن ریشهٔ مخزن به‌صورت خودکار به فهرست دانلود اضافه شد.",
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.primary,
        )
      }

      val missingRequiredLabels = buildList {
        if (!plan.hasWeightsFile) add("وزن‌های safetensors.")
        if (!plan.hasTokenizerFile) add("توکنایزر (tokenizer.model / tokenizer.json)")
        if (!plan.hasConfigFile) add("پیکربندی (config.yaml / config.json)")
        if (!plan.hasReferenceWavFile) add("فایل صدای مرجع wav.")
      }
      if (missingRequiredLabels.isNotEmpty() && plan.selectedFiles.isNotEmpty()) {
        Text(
          text = "هشدار: این اقلام در فهرست منتخب فعلی نیستند و ممکن است اعتبارسنجی مدل را رد کند: ${missingRequiredLabels.joinToString("، ")}.",
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.error,
          modifier = Modifier.testTag("hf_plan_missing_warning"),
        )
      }

      if (plan.selectedFiles.isNotEmpty() && !plan.hasPhononCompatibleCheckpoint) {
        Surface(
          shape = RoundedCornerShape(12.dp),
          color = MaterialTheme.colorScheme.secondaryContainer,
          border = BorderStroke(1.dp, MaterialTheme.colorScheme.secondary),
          modifier = Modifier
            .fillMaxWidth()
            .semantics(mergeDescendants = true) {}
            .testTag("hf_phonon_incompat_warning"),
        ) {
          Row(
            modifier = Modifier.padding(10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.Top,
          ) {
            Icon(
              imageVector = Icons.Default.WarningAmber,
              contentDescription = null,
              tint = MaterialTheme.colorScheme.secondary,
              modifier = Modifier.size(18.dp),
            )
            Text(
              text = "این مخزن ساختار سازگار با Phonon (config.json + tokenizer.json + وزن‌ها + صداها در یک پوشه) ندارد؛ دانلود و ثبت مدل انجام می‌شود ولی موتور صوتی نیتیو نمی‌تواند آن را برای خواندن صوتی استفاده کند.",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSecondaryContainer,
              modifier = Modifier.weight(1f),
            )
          }
        }

        Row(
          modifier = Modifier.fillMaxWidth(),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Checkbox(
            checked = incompatibleAcknowledged,
            onCheckedChange = onIncompatibleAckChange,
            modifier = Modifier
              .minimumInteractiveComponentSize()
              .testTag("hf_phonon_incompat_ack_checkbox"),
          )
          Text(
            text = "می‌پذیرم که این مدل برای خواندن صوتی قابل استفاده نخواهد بود",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
          )
        }
      }

      if (!hasEnoughSpace) {
        Surface(
          shape = RoundedCornerShape(12.dp),
          color = MaterialTheme.colorScheme.errorContainer,
          modifier = Modifier
            .fillMaxWidth()
            .testTag("hf_insufficient_space_banner"),
        ) {
          Row(
            modifier = Modifier.padding(10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Icon(
              imageVector = Icons.Default.WarningAmber,
              contentDescription = null,
              tint = MaterialTheme.colorScheme.onErrorContainer,
              modifier = Modifier.size(18.dp),
            )
            Text(
              text = "فضای خالی دستگاه برای دانلود و اعتبارسنجی مدل کافی نیست.",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onErrorContainer,
            )
          }
        }
      } else if (plan.selectedFiles.isNotEmpty()) {
        Surface(
          shape = RoundedCornerShape(12.dp),
          color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f),
          modifier = Modifier.fillMaxWidth(),
        ) {
          Row(
            modifier = Modifier.padding(10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.Top,
          ) {
            Icon(
              imageVector = Icons.Default.Wifi,
              contentDescription = null,
              tint = MaterialTheme.colorScheme.onSecondaryContainer,
              modifier = Modifier.size(18.dp),
            )
            Text(
              text = "پیشنهاد می‌شود برای جلوگیری از مصرف حجم سیم‌کارت از Wi-Fi استفاده کنید. در زمان دانلود صفحه روشن می‌ماند؛ خروج از صفحه ممکن است دانلود را متوقف کند.",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSecondaryContainer,
            )
          }
        }
      }
    }
  }
}
