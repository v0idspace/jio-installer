// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.v0idspace.jioinstaller.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.text.format.Formatter
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Android
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.v0idspace.jioinstaller.apk.ApkEntry
import io.github.v0idspace.jioinstaller.apk.InstallAction
import io.github.v0idspace.jioinstaller.apk.ParsedBundle
import io.github.v0idspace.jioinstaller.apk.SplitType

@Composable
fun InstallerDialogScreen(
    uiState: InstallerUiState,
    onInstallClick: () -> Unit,
    onUninstallReinstallClick: () -> Unit,
    onToggleSplits: () -> Unit,
    onToggleSplitEntry: (ApkEntry) -> Unit,
    onOpenApp: (String) -> Unit,
    onCloseOrNext: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            modifier = Modifier.widthIn(min = 320.dp, max = 520.dp),
            shape = RoundedCornerShape(20.dp),
            tonalElevation = 8.dp,
            shadowElevation = 12.dp,
            color = MaterialTheme.colorScheme.surface,
        ) {
            Column(
                modifier = Modifier.padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                when (uiState) {
                    is InstallerUiState.Parsing -> ParsingContent(
                        message = uiState.message,
                        onCancel = onCloseOrNext,
                    )

                    is InstallerUiState.ParseError -> ParseErrorContent(
                        message = uiState.message,
                        onClose = onCloseOrNext,
                    )

                    is InstallerUiState.Ready -> ReadyContent(
                        state = uiState,
                        onInstall = onInstallClick,
                        onToggleSplits = onToggleSplits,
                        onToggleEntry = onToggleSplitEntry,
                        onCancel = onCloseOrNext,
                    )

                    is InstallerUiState.Installing -> InstallingContent(state = uiState)

                    is InstallerUiState.Finished -> FinishedContent(
                        state = uiState,
                        onOpenApp = onOpenApp,
                        onUninstallReinstall = onUninstallReinstallClick,
                        onDone = onCloseOrNext,
                    )
                }
            }
        }
    }
}

@Composable
private fun AppHeader(bundle: ParsedBundle) {
    val iconBitmap = remember(bundle.packageName, bundle.appIcon) {
        bundle.appIcon?.let { drawableToBitmap(it).asImageBitmap() }
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        if (iconBitmap != null) {
            Image(
                bitmap = iconBitmap,
                contentDescription = bundle.appLabel,
                modifier = Modifier
                    .size(56.dp)
                    .clip(RoundedCornerShape(12.dp)),
            )
        } else {
            Box(
                modifier = Modifier
                    .size(56.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Filled.Android,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(32.dp),
                )
            }
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = bundle.appLabel,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = bundle.packageName,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val versionLine = buildString {
                val installed = bundle.installedState
                if (installed != null && installed.versionCode != bundle.versionCode) {
                    append("${installed.versionName ?: installed.versionCode} → ")
                }
                append("${bundle.versionName} (${bundle.versionCode})")
            }
            Text(
                text = versionLine,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun ParsingContent(message: String, onCancel: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        CircularProgressIndicator(modifier = Modifier.size(32.dp))
        Text(text = message, style = MaterialTheme.typography.titleMedium)
    }
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
        OutlinedButton(
            onClick = onCancel,
            modifier = Modifier.sizeIn(minHeight = 48.dp),
        ) {
            Text("Cancel")
        }
    }
}

@Composable
private fun ParseErrorContent(message: String, onClose: () -> Unit) {
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) { focusRequester.requestFocus() }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(
            imageVector = Icons.Filled.Error,
            contentDescription = "Error",
            tint = MaterialTheme.colorScheme.error,
            modifier = Modifier.size(32.dp),
        )
        Text(text = "Cannot open package", style = MaterialTheme.typography.titleLarge)
    }
    Text(text = message, style = MaterialTheme.typography.bodyMedium)
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
        Button(
            onClick = onClose,
            modifier = Modifier
                .sizeIn(minHeight = 48.dp)
                .focusRequester(focusRequester),
        ) {
            Text("Close")
        }
    }
}

@Composable
private fun ColumnScope.ReadyContent(
    state: InstallerUiState.Ready,
    onInstall: () -> Unit,
    onToggleSplits: () -> Unit,
    onToggleEntry: (ApkEntry) -> Unit,
    onCancel: () -> Unit,
) {
    val context = LocalContext.current
    val bundle = state.bundle
    val primaryFocus = remember { FocusRequester() }
    LaunchedEffect(bundle.packageName) { primaryFocus.requestFocus() }

    AppHeader(bundle)

    val selectedEntries = bundle.entries.filter { it.id in state.selectedEntryIds }
    val selectedSize = selectedEntries.sumOf { it.sizeBytes.coerceAtLeast(0L) } +
        bundle.obbEntries.sumOf { it.sizeBytes.coerceAtLeast(0L) }
    val sizeText = Formatter.formatShortFileSize(context, selectedSize)

    val summaryText = if (bundle.isSplitBundle) {
        "Bundle: ${selectedEntries.size} of ${bundle.entries.size} APKs selected • $sizeText"
    } else {
        "Single APK • $sizeText"
    }
    Text(
        text = summaryText,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )

    if (bundle.hasIncompatibleAbiOnly && bundle.incompatibleAbiReason != null) {
        WarningBanner(text = bundle.incompatibleAbiReason)
    } else if (bundle.installedState?.signatureMismatch == true) {
        val msg = if (bundle.installedState.isSystemApp) {
            "Signature differs from the built-in system app; installation may fail."
        } else {
            "Signature differs from the installed version. Installing directly may fail unless uninstalled first."
        }
        WarningBanner(text = msg)
    }

    if (bundle.isSplitBundle) {
        TextButton(
            onClick = onToggleSplits,
            modifier = Modifier.sizeIn(minHeight = 48.dp),
        ) {
            Text(if (state.showSplits) "Hide splits" else "Choose splits")
            Spacer(Modifier.size(6.dp))
            Icon(
                imageVector = if (state.showSplits) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                contentDescription = null,
            )
        }
        if (state.showSplits) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .heightIn(max = 200.dp),
            ) {
                items(bundle.entries, key = { it.id }) { entry ->
                    val checked = entry.id in state.selectedEntryIds
                    val isBase = entry.type == SplitType.BASE
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .sizeIn(minHeight = 48.dp)
                            .clickable(enabled = !isBase) { onToggleEntry(entry) }
                            .semantics(mergeDescendants = true) {}
                            .padding(horizontal = 4.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(
                            checked = checked,
                            onCheckedChange = if (isBase) null else { _ -> onToggleEntry(entry) },
                            enabled = !isBase,
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = entry.fileName,
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = "${entry.type.name} • ${Formatter.formatShortFileSize(context, entry.sizeBytes.coerceAtLeast(0L))}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }

    val actionLabel = when (bundle.action) {
        InstallAction.INSTALL -> "Install"
        InstallAction.UPDATE -> "Update"
        InstallAction.REINSTALL -> "Reinstall"
        InstallAction.DOWNGRADE -> "Downgrade"
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End),
    ) {
        OutlinedButton(
            onClick = onCancel,
            modifier = Modifier.sizeIn(minHeight = 48.dp),
        ) {
            Text("Cancel")
        }
        Button(
            onClick = onInstall,
            enabled = selectedEntries.isNotEmpty(),
            modifier = Modifier
                .sizeIn(minHeight = 48.dp)
                .focusRequester(primaryFocus),
        ) {
            Text(actionLabel)
        }
    }
}

@Composable
private fun InstallingContent(state: InstallerUiState.Installing) {
    AppHeader(state.bundle)
    Text(text = state.phase, style = MaterialTheme.typography.bodyLarge)
    if (state.progressFraction != null) {
        LinearProgressIndicator(
            progress = { state.progressFraction },
            modifier = Modifier
                .fillMaxWidth()
                .height(8.dp)
                .clip(RoundedCornerShape(4.dp)),
        )
    } else {
        LinearProgressIndicator(
            modifier = Modifier
                .fillMaxWidth()
                .height(8.dp)
                .clip(RoundedCornerShape(4.dp)),
        )
    }
    if (state.progressText.isNotEmpty()) {
        Text(
            text = state.progressText,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun FinishedContent(
    state: InstallerUiState.Finished,
    onOpenApp: (String) -> Unit,
    onUninstallReinstall: () -> Unit,
    onDone: () -> Unit,
) {
    val primaryFocus = remember { FocusRequester() }
    LaunchedEffect(state.outcome.success) { primaryFocus.requestFocus() }

    AppHeader(state.bundle)

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(
            imageVector = if (state.outcome.success) Icons.Filled.CheckCircle else Icons.Filled.Error,
            contentDescription = if (state.outcome.success) "Success" else "Failed",
            tint = if (state.outcome.success) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
            modifier = Modifier.size(28.dp),
        )
        Text(
            text = state.outcome.title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Medium,
        )
    }

    if (!state.outcome.success && state.outcome.rawOutput.isNotBlank() &&
        state.outcome.rawOutput != state.outcome.title
    ) {
        Text(
            text = state.outcome.rawOutput,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End),
    ) {
        if (state.canUninstallAndReinstall) {
            OutlinedButton(
                onClick = onUninstallReinstall,
                modifier = Modifier.sizeIn(minHeight = 48.dp),
            ) {
                Text("Uninstall & Install")
            }
        }
        if (state.outcome.success) {
            OutlinedButton(
                onClick = { onOpenApp(state.bundle.packageName) },
                modifier = Modifier.sizeIn(minHeight = 48.dp),
            ) {
                Text("Open")
            }
        }
        Button(
            onClick = onDone,
            modifier = Modifier
                .sizeIn(minHeight = 48.dp)
                .focusRequester(primaryFocus),
        ) {
            Text(if (state.hasNextInQueue) "Next" else "Done")
        }
    }
}

@Composable
private fun WarningBanner(text: String) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.errorContainer,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.Filled.Warning,
                contentDescription = "Warning",
                tint = MaterialTheme.colorScheme.onErrorContainer,
            )
            Text(
                text = text,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onErrorContainer,
            )
        }
    }
}

private fun drawableToBitmap(drawable: Drawable): Bitmap {
    if (drawable is BitmapDrawable && drawable.bitmap != null) {
        return drawable.bitmap
    }
    val w = drawable.intrinsicWidth.takeIf { it > 0 } ?: 96
    val h = drawable.intrinsicHeight.takeIf { it > 0 } ?: 96
    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bmp)
    drawable.setBounds(0, 0, canvas.width, canvas.height)
    drawable.draw(canvas)
    return bmp
}
