/*
 * This file is part of MonadBox - A customized edition of YumeBox.
 *
 * MonadBox is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as
 * published by the Free Software Foundation, either version 3 of the
 * License.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU Affero General Public License for more details.
 *
 * You should have received a copy of the GNU Affero General Public License
 * along with this program. If not, see <https://www.gnu.org/licenses/>.
 *
 * Copyright (c) YumeLira 2025 - 2026
 * Copyright (c) MonadBox Contributors 2026 - Present
 *
 */

package com.github.nomadboxlab.monadbox.feature.profiles

import android.Manifest
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.github.nomadboxlab.monadbox.common.util.toast
import com.github.nomadboxlab.monadbox.presentation.component.AppActionBottomSheet
import com.github.nomadboxlab.monadbox.presentation.component.AppBottomSheetCloseAction
import com.github.nomadboxlab.monadbox.presentation.component.AppBottomSheetConfirmAction
import com.github.nomadboxlab.monadbox.presentation.component.appClickable
import com.github.nomadboxlab.monadbox.presentation.component.miuixTextFieldDrawGuard
import com.github.nomadboxlab.monadbox.presentation.icon.MonadIcons
import com.github.nomadboxlab.monadbox.presentation.icon.monad.`Package-check`
import com.github.nomadboxlab.monadbox.presentation.theme.AppTheme
import com.github.nomadboxlab.monadbox.presentation.theme.LocalPageMetrics
import com.github.nomadboxlab.monadbox.service.runtime.entity.Profile
import dev.oom_wg.purejoy.mlang.MLang
import java.util.*
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.*
import top.yukonga.miuix.kmp.extra.WindowSpinner
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun AddProfileSheet(
    onAddProfile:
        (
            name: String,
            source: String,
            type: Profile.Type,
            interval: Long,
            fileUri: android.net.Uri?,
        ) -> Unit,
    onCreateBlankProfile: (name: String) -> Unit,
    onUpdateProfile: (uuid: UUID, name: String, source: String, interval: Long) -> Unit,
    onDownloadComplete: () -> Unit,
    profilesViewModel: ProfilesViewModel,
) {
    val spacing = AppTheme.spacing
    val radii = AppTheme.radii
    val pageMetrics = LocalPageMetrics.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val keyboardController = LocalSoftwareKeyboardController.current

    val sheetState by profilesViewModel.addProfileSheetState.collectAsStateWithLifecycle()
    val downloadProgress by profilesViewModel.downloadProgress.collectAsStateWithLifecycle()
    val isCreatingProfile by profilesViewModel.isCreatingProfile.collectAsStateWithLifecycle()
    val uiState by profilesViewModel.uiState.collectAsStateWithLifecycle()

    val isVisible = sheetState != null
    val selectedTypeIndex = sheetState?.selectedTypeIndex ?: 0
    val name = sheetState?.name.orEmpty()
    val url = sheetState?.url.orEmpty()
    val filePath = sheetState?.filePath.orEmpty()
    val fileName = sheetState?.fileName.orEmpty()
    val error = sheetState?.error.orEmpty()
    val editingProfileUuid = sheetState?.editingProfileUuid
    val editingProfileSource = sheetState?.editingProfileSource.orEmpty()
    val editingProfileInterval = sheetState?.editingProfileInterval ?: 0L
    val isEditing = editingProfileUuid != null
    val isSubmitting = sheetState?.isSubmitting == true
    val isDownloading = isSubmitting || isCreatingProfile
    var hasShownCompleteAnimation by remember { mutableStateOf(false) }

    LaunchedEffect(isVisible) {
        if (!isVisible) {
            hasShownCompleteAnimation = false
        }
    }

    var hasCameraPermission by rememberSaveable {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
        )
    }

    val cameraPermissionLauncher =
        rememberLauncherForActivityResult(contract = ActivityResultContracts.RequestPermission()) {
            isGranted ->
            hasCameraPermission = isGranted
            if (!isGranted) {
                context.toast(MLang.ProfilesPage.QrScanner.NeedCamera, Toast.LENGTH_LONG)
                profilesViewModel.updateAddProfileSheet { it.copy(selectedTypeIndex = 0) }
            }
        }

    LaunchedEffect(selectedTypeIndex, isVisible) {
        if (isVisible && selectedTypeIndex == 2 && !hasCameraPermission) {
            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    LaunchedEffect(uiState.error) {
        val errorMessage = uiState.error ?: return@LaunchedEffect
        context.toast(errorMessage, Toast.LENGTH_LONG)
        if (isDownloading) {
            profilesViewModel.updateAddProfileSheet {
                it.copy(isSubmitting = false, error = errorMessage)
            }
        }
        profilesViewModel.clearError()
    }

    LaunchedEffect(downloadProgress?.isCompleted, isDownloading) {
        if (isDownloading && downloadProgress?.isCompleted == true && !hasShownCompleteAnimation) {
            hasShownCompleteAnimation = true
            kotlinx.coroutines.delay(520.milliseconds)
            profilesViewModel.updateAddProfileSheet { it.copy(isSubmitting = false) }
            onDownloadComplete()
        }
    }

    LaunchedEffect(uiState.message) {
        if (uiState.message != null && isDownloading && !hasShownCompleteAnimation) {
            hasShownCompleteAnimation = true
            profilesViewModel.updateAddProfileSheet { it.copy(isSubmitting = false) }
            onDownloadComplete()
        }
        if (uiState.message != null) {
            profilesViewModel.clearMessage()
        }
    }

    val launcher =
        rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
            uri?.let {
                val actualFileName =
                    context.contentResolver
                        .query(it, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                        ?.use { cursor ->
                            val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                            cursor.moveToFirst()
                            cursor.getString(nameIndex)
                        } ?: MLang.ProfilesPage.Message.UnknownFile

                val extension = actualFileName.substringAfterLast(".", "")
                if (
                    !extension.equals("yaml", ignoreCase = true) &&
                        !extension.equals("yml", ignoreCase = true)
                ) {
                    profilesViewModel.updateAddProfileSheet {
                        it.copy(error = MLang.ProfilesPage.Validation.YamlOnly)
                    }
                    return@let
                }

                val selectedUri = it.toString()
                val fileNameWithoutExt = actualFileName.substringBeforeLast(".")
                profilesViewModel.updateAddProfileSheet { state ->
                    state.copy(
                        filePath = selectedUri,
                        error = "",
                        fileName = actualFileName,
                        name =
                            if (state.name.isBlank() || state.name == actualFileName) {
                                fileNameWithoutExt.ifBlank { MLang.ProfilesPage.Input.NewProfile }
                            } else {
                                state.name
                            },
                    )
                }
            }
        }

    val qrImageLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
            uri?.let {
                scope.launch {
                    try {
                        val result = readQrFromImage(context, it)
                        if (result != null) {
                            profilesViewModel.updateAddProfileSheet {
                                it.copy(url = result, selectedTypeIndex = 0)
                            }
                            context.toast(MLang.ProfilesPage.QrScanner.RecognizeSuccess)
                        } else {
                            context.toast(MLang.ProfilesPage.QrScanner.RecognizeFailed)
                        }
                    } catch (e: Exception) {
                        context.toast(
                            MLang.ProfilesPage.QrScanner.RecognizeError.format(e.message ?: "")
                        )
                    }
                }
            }
        }

    val showCameraPreview =
        isVisible && selectedTypeIndex == 2 && !isDownloading && hasCameraPermission

    val dismissSheet = { profilesViewModel.dismissAddProfileSheet() }

    fun submitProfile() {
        val state = profilesViewModel.addProfileSheetState.value ?: return
        if (state.selectedTypeIndex == 2 || state.isSubmitting || isCreatingProfile) {
            return
        }
        if (state.selectedTypeIndex == 0 && state.url.isBlank()) {
            profilesViewModel.updateAddProfileSheet {
                it.copy(error = MLang.ProfilesPage.Validation.EnterUrl)
            }
            return
        }
        if (state.selectedTypeIndex == 1 && state.filePath.isBlank()) {
            profilesViewModel.updateAddProfileSheet {
                it.copy(error = MLang.ProfilesPage.Validation.SelectFile)
            }
            return
        }

        // Normalize before starting the download so an invalid subscription
        // link never leaves the sheet stuck in the downloading state. The same
        // normalization applies when editing an existing URL profile, so a
        // stored clash:// link or quoted URL is not persisted verbatim.
        val normalizedUrl =
            if (state.selectedTypeIndex == 0) {
                normalizeSubscriptionLink(state.url)
            } else {
                null
            }
        if (state.selectedTypeIndex == 0 && normalizedUrl == null) {
            profilesViewModel.updateAddProfileSheet {
                it.copy(error = MLang.ProfilesPage.Validation.EnterUrl)
            }
            return
        }

        keyboardController?.hide()
        profilesViewModel.clearError()

        if (state.selectedTypeIndex == 3) {
            onCreateBlankProfile(state.name.ifBlank { MLang.ProfilesPage.Input.NewProfile })
            return
        }

        hasShownCompleteAnimation = false
        profilesViewModel.updateAddProfileSheet { it.copy(isSubmitting = true) }

        if (state.selectedTypeIndex == 0) {
            val urlToUse = checkNotNull(normalizedUrl)
            if (state.editingProfileUuid != null) {
                onUpdateProfile(
                    state.editingProfileUuid,
                    state.name,
                    urlToUse,
                    state.editingProfileInterval,
                )
            } else {
                onAddProfile(
                    state.name.ifBlank { MLang.ProfilesPage.Input.NewProfile },
                    urlToUse,
                    Profile.Type.Url,
                    0L,
                    null,
                )
            }
        } else {
            if (state.editingProfileUuid != null) {
                onUpdateProfile(
                    state.editingProfileUuid,
                    state.name,
                    state.editingProfileSource,
                    state.editingProfileInterval,
                )
            } else {
                onAddProfile(
                    state.name.ifBlank { MLang.ProfilesPage.Input.NewProfile },
                    state.filePath,
                    Profile.Type.File,
                    0L,
                    state.filePath.toUri(),
                )
            }
        }
    }

    AppActionBottomSheet(
        show = isVisible,
        title =
            if (isEditing) MLang.ProfilesPage.Sheet.EditTitle
            else MLang.ProfilesPage.Sheet.AddTitle,
        startAction = {
            if (!isDownloading) {
                AppBottomSheetCloseAction(
                    contentDescription = MLang.Component.Button.Cancel,
                    onClick = dismissSheet,
                )
            }
        },
        endAction = {
            if (!isDownloading && selectedTypeIndex != 2) {
                AppBottomSheetConfirmAction(
                    contentDescription = MLang.Component.Button.Confirm,
                    onClick = { submitProfile() },
                )
            }
        },
        onDismissRequest = dismissSheet,
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val sheetViewportHeight =
                maxHeight.takeIf { it > 0.dp } ?: pageMetrics.profileAddSheetFallbackHeight
            val downloadSheetContentHeight =
                (sheetViewportHeight * 0.30f).coerceIn(
                    pageMetrics.profileAddSheetQrPreviewMinHeight,
                    pageMetrics.profileAddSheetQrPreviewMaxHeight,
                )
            val qrPreviewHeight =
                (sheetViewportHeight * pageMetrics.profileAddSheetQrPreviewHeightFraction).coerceIn(
                    pageMetrics.profileAddSheetQrPreviewMinHeight,
                    pageMetrics.profileAddSheetQrPreviewMaxHeight,
                )

            Box(
                modifier =
                    Modifier.fillMaxWidth()
                        .then(
                            if (isDownloading) {
                                Modifier.height(downloadSheetContentHeight)
                            } else {
                                Modifier.wrapContentHeight()
                            }
                        )
                        .animateContentSize(
                            animationSpec = tween(300, easing = FastOutSlowInEasing)
                        )
                        .padding(bottom = spacing.lg)
            ) {
                AnimatedVisibility(
                    modifier = Modifier.fillMaxWidth(),
                    visible = isDownloading,
                    enter = fadeIn(),
                    exit = fadeOut(),
                ) {
                    Box(
                        modifier = Modifier.fillMaxWidth().height(downloadSheetContentHeight),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement =
                                Arrangement.spacedBy(spacing.lg, Alignment.CenterVertically),
                        ) {
                            Box(
                                modifier =
                                    Modifier.size(pageMetrics.profileAddSheetProgressIconContainer),
                                contentAlignment = Alignment.Center,
                            ) {
                                AnimatedContent(
                                    targetState = downloadProgress?.isCompleted == true,
                                    modifier = Modifier.fillMaxSize(),
                                    contentAlignment = Alignment.Center,
                                    transitionSpec = {
                                        fadeIn(animationSpec = tween(300)) togetherWith
                                            fadeOut(animationSpec = tween(300))
                                    },
                                    label = "ProgressIcon",
                                ) { complete ->
                                    if (complete) {
                                        Icon(
                                            imageVector = MonadIcons.`Package-check`,
                                            contentDescription = MLang.ProfilesPage.Misc.Complete,
                                            tint = MiuixTheme.colorScheme.onPrimary,
                                            modifier =
                                                Modifier.fillMaxSize()
                                                    .clip(RoundedCornerShape(radii.xl))
                                                    .background(MiuixTheme.colorScheme.primary)
                                                    .padding(spacing.sm),
                                        )
                                    } else {
                                        InfiniteProgressIndicator(
                                            modifier =
                                                Modifier.size(
                                                    pageMetrics.profileAddSheetProgressIndicatorSize
                                                )
                                        )
                                    }
                                }
                            }

                            downloadProgress?.message?.let { message ->
                                Text(
                                    text = message,
                                    style = MiuixTheme.textStyles.body1,
                                    color = MiuixTheme.colorScheme.onSurface,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.fillMaxWidth(),
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }

                AnimatedVisibility(
                    modifier = Modifier.fillMaxWidth(),
                    visible = !isDownloading,
                    enter = fadeIn(),
                    exit = fadeOut(),
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(spacing.lg),
                    ) {
                        top.yukonga.miuix.kmp.basic.Card {
                            Box(modifier = Modifier.alpha(if (isEditing) 0.5f else 1f)) {
                                WindowSpinner(
                                    title = MLang.ProfilesPage.Type.Title,
                                    items =
                                        listOf(
                                            SpinnerEntry(
                                                title = MLang.ProfilesPage.Type.Subscription
                                            ),
                                            SpinnerEntry(title = MLang.ProfilesPage.Type.LocalFile),
                                            SpinnerEntry(title = MLang.ProfilesPage.Type.QrScan),
                                            SpinnerEntry(
                                                title = MLang.ProfilesPage.Type.BlankConfig
                                            ),
                                        ),
                                    selectedIndex = selectedTypeIndex,
                                    onSelectedIndexChange = {
                                        if (!isEditing) {
                                            profilesViewModel.selectAddProfileType(it)
                                        }
                                    },
                                )

                                if (isEditing) {
                                    Box(
                                        modifier =
                                            Modifier.matchParentSize()
                                                .clickable(
                                                    indication = null,
                                                    interactionSource =
                                                        remember { MutableInteractionSource() },
                                                    onClick = {},
                                                )
                                    )
                                }
                            }
                        }

                        AnimatedContent(
                            targetState = selectedTypeIndex,
                            transitionSpec = {
                                fadeIn(animationSpec = tween(200)) togetherWith
                                    fadeOut(animationSpec = tween(150))
                            },
                            label = "ProfileTypeContent",
                        ) { typeIndex ->
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(spacing.lg),
                            ) {
                                when (typeIndex) {
                                    2 -> {
                                        Box(
                                            modifier =
                                                Modifier.fillMaxWidth()
                                                    .height(qrPreviewHeight)
                                                    .clip(RoundedCornerShape(radii.lg))
                                                    .background(
                                                        MiuixTheme.colorScheme.surfaceVariant
                                                    ),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            if (showCameraPreview) {
                                                key("qr_scanner_stable") {
                                                    StableQrScanner(
                                                        onScanned = { scannedUrl ->
                                                            profilesViewModel
                                                                .updateAddProfileSheet {
                                                                    it.copy(
                                                                        url = scannedUrl,
                                                                        selectedTypeIndex = 0,
                                                                    )
                                                                }
                                                            context.toast(
                                                                MLang.ProfilesPage.QrScanner
                                                                    .ScanSuccess
                                                            )
                                                        }
                                                    )
                                                }
                                            } else if (!hasCameraPermission) {
                                                Column(
                                                    horizontalAlignment =
                                                        Alignment.CenterHorizontally,
                                                    verticalArrangement = Arrangement.Center,
                                                ) {
                                                    Text(
                                                        MLang.ProfilesPage.QrScanner.NeedPermission
                                                    )
                                                }
                                            } else {
                                                CircularProgressIndicator(
                                                    modifier =
                                                        Modifier.size(
                                                            pageMetrics
                                                                .profileAddSheetProgressIndicatorSize
                                                        )
                                                )
                                            }
                                        }

                                        TextButton(
                                            text = MLang.ProfilesPage.QrScanner.SelectFromAlbum,
                                            onClick = { qrImageLauncher.launch("image/*") },
                                            modifier = Modifier.fillMaxWidth(),
                                        )
                                    }

                                    3 -> {
                                        TextField(
                                            value = name,
                                            onValueChange = { newName ->
                                                profilesViewModel.updateAddProfileSheet {
                                                    it.copy(name = newName, error = "")
                                                }
                                            },
                                            label = MLang.ProfilesPage.Input.ProfileName,
                                            modifier =
                                                Modifier.fillMaxWidth().miuixTextFieldDrawGuard(),
                                        )

                                        Text(
                                            text = MLang.ProfilesPage.Input.BlankConfigHint,
                                            style = MiuixTheme.textStyles.body2,
                                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                            modifier = Modifier.fillMaxWidth(),
                                        )
                                    }

                                    else -> {
                                        TextField(
                                            value = name,
                                            onValueChange = { newName ->
                                                profilesViewModel.updateAddProfileSheet {
                                                    it.copy(name = newName, error = "")
                                                }
                                            },
                                            label = MLang.ProfilesPage.Input.ProfileName,
                                            modifier =
                                                Modifier.fillMaxWidth().miuixTextFieldDrawGuard(),
                                        )

                                        if (typeIndex == 0) {
                                            TextField(
                                                value = url,
                                                onValueChange = { newUrl ->
                                                    profilesViewModel.updateAddProfileSheet {
                                                        it.copy(url = newUrl, error = "")
                                                    }
                                                },
                                                label = MLang.ProfilesPage.Input.SubscriptionUrl,
                                                maxLines = 2,
                                                readOnly = isEditing,
                                                enabled = !isEditing,
                                                modifier =
                                                    Modifier.fillMaxWidth()
                                                        .miuixTextFieldDrawGuard(),
                                            )
                                        } else {
                                            TextField(
                                                value = fileName,
                                                onValueChange = {},
                                                label = MLang.ProfilesPage.Input.SelectFile,
                                                readOnly = true,
                                                enabled = false,
                                                modifier =
                                                    Modifier.fillMaxWidth()
                                                        .appClickable(
                                                            onClickLabel =
                                                                MLang.ProfilesPage.Input.SelectFile,
                                                            onClick = { launcher.launch("*/*") },
                                                        )
                                                        .miuixTextFieldDrawGuard(),
                                            )
                                        }

                                        if (error.isNotEmpty()) {
                                            Text(
                                                text = error,
                                                color = MiuixTheme.colorScheme.error,
                                                style = MiuixTheme.textStyles.body2,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

internal fun readClipboardSubscriptionUrl(context: Context): String? {
    return try {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        val clipData = clipboard?.primaryClip
        if (clipData != null && clipData.itemCount > 0) {
            val clipText = clipData.getItemAt(0)?.text?.toString()?.trim().orEmpty()
            if (clipText.isNotEmpty()) normalizeSubscriptionLink(clipText) else null
        } else {
            null
        }
    } catch (_: SecurityException) {
        null
    } catch (_: Exception) {
        null
    }
}

private fun normalizeSubscriptionLink(raw: String): String? {
    var text = raw.trim().trim('"', '\'')
    repeat(MAX_SUBSCRIPTION_LINK_DEPTH) {
        if (text.isEmpty()) return null

        val uri = runCatching { text.toUri() }.getOrNull() ?: return null
        when (val scheme = uri.scheme?.lowercase()) {
            "clash",
            "clashmeta" -> {
                text = uri.getQueryParameter("url") ?: return null
            }
            "http",
            "https" -> {
                return if (uri.host.isNullOrBlank()) null else text
            }
            else -> return null
        }
    }
    return null
}

private const val MAX_SUBSCRIPTION_LINK_DEPTH = 5
