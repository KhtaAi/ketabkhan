package com.ketabkhan.app.ui.models

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Gavel
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ketabkhan.app.data.model.ModelImportProgress
import com.ketabkhan.app.data.model.ModelImportSource
import com.ketabkhan.app.data.model.ModelManifest
import com.ketabkhan.app.data.model.remote.ModelDownloadProgress
import com.ketabkhan.app.domain.text.PersianDigits
import com.ketabkhan.app.ui.components.ErrorBanner
import com.ketabkhan.app.ui.components.KetabkhanPrimaryButton
import com.ketabkhan.app.ui.components.KetabkhanSecondaryButton

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModelsScreen(
  viewModel: ModelsViewModel,
  onNavigateBack: () -> Unit,
) {
  val models by viewModel.models.collectAsStateWithLifecycle()
  val activeModelId by viewModel.activeModelId.collectAsStateWithLifecycle()
  val isLicenseAccepted by viewModel.isLicenseAccepted.collectAsStateWithLifecycle()
  val uiState by viewModel.uiState.collectAsStateWithLifecycle()

  val view = LocalView.current
  DisposableEffect(view, uiState.isDownloading) {
    val previous = view.keepScreenOn
    if (uiState.isDownloading) {
      view.keepScreenOn = true
    }
    onDispose {
      view.keepScreenOn = previous
    }
  }

  val folderPickerLauncher = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.OpenDocumentTree(),
  ) { uri ->
    if (uri != null) {
      viewModel.importFromFolder(uri)
    }
  }

  val zipPickerLauncher = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.OpenDocument(),
  ) { uri ->
    if (uri != null) {
      viewModel.importFromZip(uri)
    }
  }

  Scaffold(
    topBar = {
      TopAppBar(
        title = {
          Text(
            text = "مدل‌های صوتی فارسی",
            style = MaterialTheme.typography.titleLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        },
        navigationIcon = {
          IconButton(
            onClick = onNavigateBack,
            modifier = Modifier
              .minimumInteractiveComponentSize()
              .testTag("models_back_button"),
          ) {
            Icon(
              imageVector = Icons.AutoMirrored.Filled.ArrowBack,
              contentDescription = "بازگشت به کتابخانه",
            )
          }
        },
        actions = {
          IconButton(
            onClick = { viewModel.openLicenseInfo() },
            modifier = Modifier
              .minimumInteractiveComponentSize()
              .testTag("models_license_info_button"),
          ) {
            Icon(
              imageVector = Icons.Default.Gavel,
              contentDescription = "شرایط مجوز مدل‌ها",
            )
          }
        },
        colors = TopAppBarDefaults.topAppBarColors(
          containerColor = MaterialTheme.colorScheme.background,
        ),
      )
    },
    floatingActionButton = {
      if (models.isNotEmpty() && !uiState.isImporting && !uiState.isDownloading) {
        ExtendedFloatingActionButton(
          onClick = { viewModel.onImportButtonClicked() },
          icon = { Icon(Icons.Default.Add, contentDescription = null) },
          text = {
            Text(
              text = "افزودن مدل",
              style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
            )
          },
          containerColor = MaterialTheme.colorScheme.primary,
          contentColor = MaterialTheme.colorScheme.onPrimary,
          modifier = Modifier
            .minimumInteractiveComponentSize()
            .testTag("import_model_fab"),
        )
      }
    },
  ) { innerPadding ->
    Box(
      modifier = Modifier
        .fillMaxSize()
        .padding(innerPadding),
      contentAlignment = Alignment.TopCenter,
    ) {
      Column(
        modifier = Modifier
          .fillMaxSize()
          .widthIn(max = 680.dp)
          .padding(horizontal = 16.dp),
      ) {
        AnimatedVisibility(visible = uiState.importProgress != null) {
          uiState.importProgress?.let { progress ->
            ModelImportProgressCard(
              progress = progress,
              onCancel = { viewModel.cancelImport() },
              modifier = Modifier.padding(top = 8.dp, bottom = 12.dp),
            )
          }
        }

        AnimatedVisibility(visible = uiState.downloadProgress != null) {
          uiState.downloadProgress?.let { progress ->
            ModelDownloadProgressCard(
              progress = progress,
              onCancel = { viewModel.cancelDownload() },
              modifier = Modifier.padding(top = 8.dp, bottom = 12.dp),
            )
          }
        }

        AnimatedVisibility(visible = uiState.errorMessage != null) {
          uiState.errorMessage?.let { error ->
            ErrorBanner(
              message = error,
              onDismiss = { viewModel.dismissError() },
              modifier = Modifier
                .padding(top = 8.dp, bottom = 12.dp)
                .testTag("model_error_banner"),
            )
          }
        }

        AnimatedVisibility(visible = uiState.statusMessage != null) {
          uiState.statusMessage?.let { msg ->
            StatusInfoBanner(
              message = msg,
              onDismiss = { viewModel.dismissStatusMessage() },
              modifier = Modifier
                .padding(top = 8.dp, bottom = 12.dp)
                .testTag("model_status_banner"),
            )
          }
        }

        if (models.isEmpty() && !uiState.isImporting && !uiState.isDownloading) {
          Box(
            modifier = Modifier
              .fillMaxSize()
              .verticalScroll(rememberScrollState()),
            contentAlignment = Alignment.Center,
          ) {
            EmptyModelsState(
              onImportClick = { viewModel.onImportButtonClicked() },
              onDownloadHfClick = { viewModel.onDownloadFromHuggingFaceClicked() },
            )
          }
        } else {
          LazyColumn(
            modifier = Modifier
              .fillMaxSize()
              .testTag("models_list"),
            contentPadding = PaddingValues(top = 8.dp, bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
          ) {
            item(key = "engine_phase_notice") {
              val activeModel = models.firstOrNull { it.id == activeModelId } ?: models.firstOrNull()
              EnginePhaseNoticeCard(activeModelName = activeModel?.displayName)
            }

            items(models, key = { it.id }) { model ->
              ModelManifestCard(
                model = model,
                isActive = model.id == activeModelId,
                onSelectClick = { viewModel.selectActiveModel(model.id) },
                onDeleteClick = { viewModel.requestDeleteModel(model) },
              )
            }
          }
        }
      }
    }
  }

  if (uiState.showLicenseSheet) {
    ModelLicenseSheet(
      alreadyAccepted = isLicenseAccepted,
      infoOnly = uiState.showLicenseInfoOnly,
      onAccept = { viewModel.acceptLicenseAndContinue() },
      onDismiss = { viewModel.dismissLicenseSheet() },
    )
  }

  if (uiState.showImportSheet) {
    ModelImportSheet(
      onPickFolder = {
        viewModel.dismissImportSheet()
        folderPickerLauncher.launch(null)
      },
      onPickZip = {
        viewModel.dismissImportSheet()
        zipPickerLauncher.launch(
          arrayOf(
            "application/zip",
            "application/x-zip-compressed",
            "application/octet-stream",
          )
        )
      },
      onDownloadFromHuggingFace = {
        viewModel.onDownloadFromHuggingFaceClicked()
      },
      onDismiss = { viewModel.dismissImportSheet() },
    )
  }

  if (uiState.showDownloadSheet) {
    ModelDownloadSheet(
      state = uiState.hfDownload,
      onRepoChange = { viewModel.onHfRepoInputChanged(it) },
      onRevisionChange = { viewModel.onHfRevisionInputChanged(it) },
      onTokenChange = { viewModel.onHfTokenInputChanged(it) },
      onRememberTokenChange = { viewModel.onHfRememberTokenChanged(it) },
      onClearSavedToken = { viewModel.clearSavedHfToken() },
      onSelectionChange = { viewModel.onHfSelectionChanged(it) },
      onIncompatibleAckChange = { viewModel.onHfIncompatibleAckChanged(it) },
      onFetchFileTree = { viewModel.fetchHuggingFaceFileTree() },
      onConfirmDownload = { viewModel.confirmAndStartHuggingFaceDownload() },
      onDismiss = { viewModel.dismissDownloadSheet() },
    )
  }

  uiState.modelPendingDeletion?.let { target ->
    DeleteModelConfirmSheet(
      modelName = target.displayName,
      onConfirmDelete = { viewModel.confirmDeleteModel() },
      onDismiss = { viewModel.dismissDeleteDialog() },
    )
  }
}

@Composable
private fun EmptyModelsState(
  onImportClick: () -> Unit,
  onDownloadHfClick: () -> Unit,
) {
  Column(
    modifier = Modifier
      .fillMaxWidth()
      .widthIn(max = 520.dp)
      .padding(horizontal = 16.dp, vertical = 24.dp)
      .testTag("empty_models_state"),
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.spacedBy(16.dp),
  ) {
    Surface(
      shape = RoundedCornerShape(28.dp),
      color = MaterialTheme.colorScheme.primaryContainer,
      modifier = Modifier.size(88.dp),
    ) {
      Icon(
        imageVector = Icons.Default.RecordVoiceOver,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.onPrimaryContainer,
        modifier = Modifier.padding(22.dp),
      )
    }

    Text(
      text = "هنوز مدل صوتی وارد نشده است",
      style = MaterialTheme.typography.headlineSmall,
      color = MaterialTheme.colorScheme.onSurface,
      textAlign = TextAlign.Center,
    )

    Text(
      text = "این برنامه آفلاین‌محور است. می‌توانید بستهٔ مدل فارسی (خانوادهٔ cilla / Pocket-TTS) را از حافظهٔ دستگاه (پوشه یا فایل ZIP) انتخاب کنید یا به‌درخواست خود از هاگینگ‌فیس دانلود نمایید.",
      style = MaterialTheme.typography.bodyMedium,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      textAlign = TextAlign.Center,
    )

    Card(
      shape = RoundedCornerShape(18.dp),
      colors = CardDefaults.cardColors(
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
      ),
      modifier = Modifier.fillMaxWidth(),
    ) {
      Column(
        modifier = Modifier.padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        Text(
          text = "ساختار مورد نیاز بستهٔ مدل",
          style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
          color = MaterialTheme.colorScheme.primary,
        )
        Text(
          text = "• فایل وزن‌ها با پسوند safetensors. (در ریشه یا زیرپوشهٔ model / phonon) با حجم حداقل ۵۰ مگابایت",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
          text = "• فایل توکنایزر (tokenizer.model یا tokenizer.json)",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
          text = "• فایل پیکربندی (config.yaml یا config.json)",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
          text = "• دست‌کم یک فایل صدای مرجع wav. سالم (شروع با سرآیند RIFF)",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    }

    KetabkhanPrimaryButton(
      text = "ایمپورت مدل صوتی",
      onClick = onImportClick,
      icon = Icons.Default.Add,
      modifier = Modifier
        .fillMaxWidth()
        .testTag("import_model_empty_button"),
    )

    KetabkhanSecondaryButton(
      text = "دانلود از هاگینگ‌فیس",
      onClick = onDownloadHfClick,
      icon = Icons.Default.CloudDownload,
      modifier = Modifier
        .fillMaxWidth()
        .testTag("download_hf_empty_button"),
    )
  }
}

@Composable
private fun EnginePhaseNoticeCard(activeModelName: String?) {
  Surface(
    shape = RoundedCornerShape(16.dp),
    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
    modifier = Modifier
      .fillMaxWidth()
      .testTag("models_engine_status_card"),
  ) {
    Row(
      modifier = Modifier.padding(14.dp),
      horizontalArrangement = Arrangement.spacedBy(12.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Icon(
        imageVector = Icons.Default.GraphicEq,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.primary,
        modifier = Modifier.size(24.dp),
      )
      Text(
        text = if (activeModelName != null) {
          "مدل «$activeModelName» آماده و انتخاب شده است. موتور سنتز صوتی در مرحلهٔ بعد متصل می‌شود."
        } else {
          "مدل صوتی انتخاب نشده است."
        },
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.weight(1f),
      )
    }
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ModelManifestCard(
  model: ModelManifest,
  isActive: Boolean,
  onSelectClick: () -> Unit,
  onDeleteClick: () -> Unit,
) {
  Card(
    shape = RoundedCornerShape(20.dp),
    border = if (isActive) {
      BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary)
    } else {
      null
    },
    colors = CardDefaults.cardColors(
      containerColor = if (isActive) {
        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.22f)
      } else {
        MaterialTheme.colorScheme.surfaceContainerLow
      },
    ),
    modifier = Modifier
      .fillMaxWidth()
      .testTag("model_card_${model.id}"),
  ) {
    Column(
      modifier = Modifier.padding(16.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        Surface(
          shape = RoundedCornerShape(14.dp),
          color = if (isActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondaryContainer,
          modifier = Modifier.size(48.dp),
        ) {
          Icon(
            imageVector = if (isActive) Icons.Default.CheckCircle else Icons.Default.RecordVoiceOver,
            contentDescription = null,
            tint = if (isActive) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSecondaryContainer,
            modifier = Modifier.padding(12.dp),
          )
        }

        Column(
          modifier = Modifier.weight(1f),
          verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
          Text(
            text = model.displayName,
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
          )
          Text(
            text = "${model.importSource.persianLabel} • وضعیت: ${model.validationStatus.persianLabel}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }

        IconButton(
          onClick = onDeleteClick,
          modifier = Modifier
            .minimumInteractiveComponentSize()
            .testTag("delete_model_${model.id}"),
        ) {
          Icon(
            imageVector = Icons.Default.DeleteOutline,
            contentDescription = "حذف مدل ${model.displayName}",
            tint = MaterialTheme.colorScheme.error,
          )
        }
      }

      FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        ModelMetaChip(label = PersianDigits.formatFileSize(model.totalSizeBytes))
        ModelMetaChip(label = "${PersianDigits.formatInt(model.voices.size)} صدا")
        ModelMetaChip(label = PersianDigits.formatPersianDate(model.importedAtMillis))
        if (model.phononRelativePath != null) {
          ModelMetaChip(label = "ساختار phonon")
        }
        if (model.importSource == ModelImportSource.HUGGING_FACE && !model.sourceRepoId.isNullOrBlank()) {
          val revSuffix = model.sourceRevision?.let { " ($it)" }.orEmpty()
          ModelMetaChip(label = "${model.sourceRepoId}$revSuffix")
        }
        val incompatMessage = model.validationMessage
        if (model.checkpointRelativePath.isNullOrBlank() && !incompatMessage.isNullOrBlank()) {
          Surface(
            shape = RoundedCornerShape(10.dp),
            color = MaterialTheme.colorScheme.secondaryContainer,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.secondary),
            modifier = Modifier
              .semantics(mergeDescendants = true) {}
              .testTag("model_phonon_incompat_chip_${model.id}"),
          ) {
            Text(
              text = "ناسازگار با موتور Phonon",
              style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
              color = MaterialTheme.colorScheme.onSecondaryContainer,
              modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            )
          }
        }
      }

      if (model.voices.isNotEmpty()) {
        Surface(
          shape = RoundedCornerShape(12.dp),
          color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.6f),
          modifier = Modifier.fillMaxWidth(),
        ) {
          Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
          ) {
            Text(
              text = "صداهای مرجع (${PersianDigits.formatInt(model.voices.size)}):",
              style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
              text = model.voices.joinToString(" • ") { it.displayName },
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurface,
              modifier = Modifier.testTag("model_voices_${model.id}"),
            )
          }
        }
      }

      val validationWarning = model.validationMessage
      if (model.checkpointRelativePath.isNullOrBlank() && !validationWarning.isNullOrBlank()) {
        Text(
          text = validationWarning,
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.error,
          modifier = Modifier.testTag("model_phonon_incompat_message_${model.id}"),
        )
      }

      if (isActive) {
        Surface(
          shape = RoundedCornerShape(12.dp),
          color = MaterialTheme.colorScheme.primaryContainer,
          modifier = Modifier
            .fillMaxWidth()
            .testTag("active_model_badge_${model.id}"),
        ) {
          Text(
            text = "مدل فعال فعلی",
            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
            color = MaterialTheme.colorScheme.onPrimaryContainer,
            textAlign = TextAlign.Center,
            modifier = Modifier
              .fillMaxWidth()
              .padding(vertical = 10.dp),
          )
        }
      } else {
        KetabkhanSecondaryButton(
          text = "انتخاب به‌عنوان مدل فعال",
          onClick = onSelectClick,
          modifier = Modifier
            .fillMaxWidth()
            .testTag("select_model_${model.id}"),
        )
      }
    }
  }
}

@Composable
private fun ModelMetaChip(label: String) {
  Surface(
    shape = RoundedCornerShape(10.dp),
    color = MaterialTheme.colorScheme.surfaceContainerHigh,
  ) {
    Text(
      text = label,
      style = MaterialTheme.typography.labelSmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
    )
  }
}

@Composable
private fun ModelImportProgressCard(
  progress: ModelImportProgress,
  onCancel: () -> Unit,
  modifier: Modifier = Modifier,
) {
  Card(
    modifier = modifier
      .fillMaxWidth()
      .testTag("model_import_progress_card"),
    shape = RoundedCornerShape(20.dp),
    colors = CardDefaults.cardColors(
      containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f),
    ),
  ) {
    Column(
      modifier = Modifier.padding(16.dp),
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Text(
        text = progress.phaseLabel,
        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
        color = MaterialTheme.colorScheme.onPrimaryContainer,
      )
      val fraction = progress.fraction
      if (fraction != null) {
        LinearProgressIndicator(
          progress = { fraction },
          modifier = Modifier
            .fillMaxWidth()
            .height(8.dp),
        )
      } else {
        LinearProgressIndicator(
          modifier = Modifier
            .fillMaxWidth()
            .height(8.dp),
        )
      }

      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        val detailText = buildString {
          if (!progress.currentFileName.isNullOrBlank()) {
            append(progress.currentFileName)
          }
          if (progress.copiedBytes > 0L) {
            if (isNotEmpty()) append(" • ")
            append(PersianDigits.formatFileSize(progress.copiedBytes))
          }
        }.ifBlank { "لطفاً شکیبا باشید..." }

        Text(
          text = detailText,
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onPrimaryContainer,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
          modifier = Modifier.weight(1f),
        )
        Spacer(modifier = Modifier.width(8.dp))
        OutlinedButton(
          onClick = onCancel,
          modifier = Modifier
            .minimumInteractiveComponentSize()
            .testTag("cancel_model_import_button"),
        ) {
          Text("لغو", style = MaterialTheme.typography.labelMedium)
        }
      }
    }
  }
}

@Composable
private fun ModelDownloadProgressCard(
  progress: ModelDownloadProgress,
  onCancel: () -> Unit,
  modifier: Modifier = Modifier,
) {
  Card(
    modifier = modifier
      .fillMaxWidth()
      .testTag("model_download_progress_card"),
    shape = RoundedCornerShape(20.dp),
    colors = CardDefaults.cardColors(
      containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.75f),
    ),
  ) {
    Column(
      modifier = Modifier.padding(16.dp),
      verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          text = progress.phaseLabel,
          style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
          color = MaterialTheme.colorScheme.onPrimaryContainer,
          modifier = Modifier.weight(1f),
        )
        Text(
          text = "فایل ${PersianDigits.formatInt(progress.currentFileIndex)} از ${PersianDigits.formatInt(progress.totalFiles)}",
          style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
          color = MaterialTheme.colorScheme.onPrimaryContainer,
        )
      }

      val overallFraction = progress.overallFraction
      if (overallFraction != null) {
        LinearProgressIndicator(
          progress = { overallFraction },
          modifier = Modifier
            .fillMaxWidth()
            .height(8.dp),
        )
      } else {
        LinearProgressIndicator(
          modifier = Modifier
            .fillMaxWidth()
            .height(8.dp),
        )
      }

      val fileFraction = progress.currentFileFraction
      if (fileFraction != null && progress.totalFiles > 1) {
        LinearProgressIndicator(
          progress = { fileFraction },
          modifier = Modifier
            .fillMaxWidth()
            .height(4.dp),
        )
      }

      Text(
        text = "در طول دانلود صفحه روشن می‌ماند؛ خروج از صفحه ممکن است دانلود را متوقف کند.",
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onPrimaryContainer,
      )

      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        val detail = buildString {
          if (progress.currentFilePath.isNotBlank()) {
            append(progress.currentFilePath.substringAfterLast('/'))
          }
          if (progress.totalExpectedBytes > 0L) {
            if (isNotEmpty()) append(" • ")
            append(PersianDigits.formatFileSize(progress.totalDownloadedBytes))
            append(" / ")
            append(PersianDigits.formatFileSize(progress.totalExpectedBytes))
          } else if (progress.totalDownloadedBytes > 0L) {
            if (isNotEmpty()) append(" • ")
            append(PersianDigits.formatFileSize(progress.totalDownloadedBytes))
          }
          if (progress.attempt > 1) {
            append(" (تلاش ${PersianDigits.formatInt(progress.attempt)})")
          }
        }.ifBlank { "در حال دانلود..." }

        Text(
          text = detail,
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onPrimaryContainer,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
          modifier = Modifier.weight(1f),
        )
        Spacer(modifier = Modifier.width(8.dp))
        OutlinedButton(
          onClick = onCancel,
          modifier = Modifier
            .minimumInteractiveComponentSize()
            .testTag("cancel_model_download_button"),
        ) {
          Text("لغو", style = MaterialTheme.typography.labelMedium)
        }
      }
    }
  }
}

@Composable
private fun StatusInfoBanner(
  message: String,
  onDismiss: () -> Unit,
  modifier: Modifier = Modifier,
) {
  Surface(
    modifier = modifier.fillMaxWidth(),
    shape = RoundedCornerShape(16.dp),
    color = MaterialTheme.colorScheme.secondaryContainer,
  ) {
    Row(
      modifier = Modifier.padding(14.dp),
      horizontalArrangement = Arrangement.spacedBy(12.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Text(
        text = message,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSecondaryContainer,
        modifier = Modifier.weight(1f),
      )
      OutlinedButton(
        onClick = onDismiss,
        modifier = Modifier.minimumInteractiveComponentSize(),
      ) {
        Text("بستن", style = MaterialTheme.typography.labelMedium)
      }
    }
  }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DeleteModelConfirmSheet(
  modelName: String,
  onConfirmDelete: () -> Unit,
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
        .padding(horizontal = 24.dp, vertical = 16.dp),
      verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
      Text(
        text = "حذف مدل صوتی",
        style = MaterialTheme.typography.titleLarge,
      )
      Text(
        text = "آیا مطمئن هستید که می‌خواهید مدل «$modelName» را حذف کنید؟ تمام فایل‌های کپی‌شده و مانیفست آن از حافظهٔ خصوصی برنامه پاک می‌شوند.",
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        KetabkhanSecondaryButton(
          text = "انصراف",
          onClick = onDismiss,
          modifier = Modifier
            .weight(1f)
            .testTag("cancel_delete_model_button"),
        )
        Button(
          onClick = onConfirmDelete,
          modifier = Modifier
            .weight(1f)
            .height(50.dp)
            .minimumInteractiveComponentSize()
            .testTag("confirm_delete_model_button"),
          shape = RoundedCornerShape(14.dp),
          colors = ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.error,
            contentColor = MaterialTheme.colorScheme.onError,
          ),
        ) {
          Text(
            text = "حذف مدل",
            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
          )
        }
      }
    }
  }
}
