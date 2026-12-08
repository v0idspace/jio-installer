// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.v0idspace.jioinstaller.ui

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.text.format.Formatter
import androidx.compose.runtime.Immutable
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.v0idspace.jioinstaller.adb.LocalAdbManager
import io.github.v0idspace.jioinstaller.apk.ApkEntry
import io.github.v0idspace.jioinstaller.apk.BundleParseException
import io.github.v0idspace.jioinstaller.apk.BundleParser
import io.github.v0idspace.jioinstaller.apk.InstallAction
import io.github.v0idspace.jioinstaller.apk.ParsedBundle
import io.github.v0idspace.jioinstaller.installer.AdbSessionInstaller
import io.github.v0idspace.jioinstaller.installer.PmInstallOutcome
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

@Immutable
sealed interface InstallerUiState {
    data class Parsing(val message: String = "Reading package…") : InstallerUiState

    data class ParseError(val message: String) : InstallerUiState

    data class Ready(
        val bundle: ParsedBundle,
        val selectedEntryIds: Set<String>,
        val showSplits: Boolean = false,
    ) : InstallerUiState

    data class Installing(
        val bundle: ParsedBundle,
        val phase: String,
        val progressFraction: Float?,
        val progressText: String,
    ) : InstallerUiState

    data class Finished(
        val bundle: ParsedBundle,
        val outcome: PmInstallOutcome,
        val canUninstallAndReinstall: Boolean,
        val hasNextInQueue: Boolean,
    ) : InstallerUiState
}

class InstallerViewModel(application: Application) : AndroidViewModel(application) {

    private val adbManager = LocalAdbManager.getInstance(application)
    private val sessionInstaller = AdbSessionInstaller(adbManager)
    private val pendingQueue = ArrayDeque<Uri>()

    private var activeBundle: ParsedBundle? = null
    private var lastSelectedIds: Set<String> = emptySet()

    private val _uiState = MutableStateFlow<InstallerUiState>(InstallerUiState.Parsing())
    val uiState: StateFlow<InstallerUiState> = _uiState.asStateFlow()

    fun enqueueFromIntent(intent: Intent?, finishWhenEmpty: () -> Unit) {
        if (intent == null) {
            if (activeBundle == null && pendingQueue.isEmpty()) finishWhenEmpty()
            return
        }
        val uris = extractUris(intent)
        if (uris.isEmpty()) {
            if (activeBundle == null && pendingQueue.isEmpty()) {
                _uiState.value = InstallerUiState.ParseError("No APK or bundle URI provided.")
            }
            return
        }
        uris.forEach { pendingQueue.addLast(it) }
        if (activeBundle == null && _uiState.value !is InstallerUiState.Installing) {
            loadNext(finishWhenEmpty)
        }
    }

    fun toggleSplitsExpanded() {
        val current = _uiState.value as? InstallerUiState.Ready ?: return
        _uiState.value = current.copy(showSplits = !current.showSplits)
    }

    fun toggleSplitSelection(entry: ApkEntry) {
        val current = _uiState.value as? InstallerUiState.Ready ?: return
        if (entry.type == io.github.v0idspace.jioinstaller.apk.SplitType.BASE) return
        val updated = current.selectedEntryIds.toMutableSet()
        if (!updated.add(entry.id)) {
            updated.remove(entry.id)
        }
        lastSelectedIds = updated
        _uiState.value = current.copy(selectedEntryIds = updated)
    }

    fun startInstall(uninstallFirst: Boolean = false) {
        val bundle = activeBundle ?: return
        val selectedIds = (_uiState.value as? InstallerUiState.Ready)?.selectedEntryIds ?: lastSelectedIds
        lastSelectedIds = selectedIds
        val selectedEntries = bundle.entries.filter { it.id in selectedIds }
        val allowDowngrade = bundle.action == InstallAction.DOWNGRADE

        _uiState.value = InstallerUiState.Installing(
            bundle = bundle,
            phase = "Connecting to local ADB…",
            progressFraction = null,
            progressText = "If an ADB prompt appears on TV, select Always allow & OK.",
        )

        viewModelScope.launch {
            val outcome = sessionInstaller.install(
                bundle = bundle,
                selectedEntries = selectedEntries,
                allowDowngrade = allowDowngrade,
                uninstallFirst = uninstallFirst,
            ) { progress ->
                val frac = if (progress.totalBytes > 0) {
                    (progress.bytesWritten.toFloat() / progress.totalBytes.toFloat()).coerceIn(0f, 1f)
                } else {
                    null
                }
                val ctx = getApplication<Application>()
                val detail = if (progress.totalBytes > 0) {
                    val doneStr = Formatter.formatShortFileSize(ctx, progress.bytesWritten)
                    val totStr = Formatter.formatShortFileSize(ctx, progress.totalBytes)
                    "$doneStr / $totStr"
                } else {
                    ""
                }
                _uiState.value = InstallerUiState.Installing(
                    bundle = bundle,
                    phase = progress.phase,
                    progressFraction = frac,
                    progressText = detail,
                )
            }
            val sigMismatch = !outcome.success &&
                (bundle.installedState?.signatureMismatch == true ||
                    outcome.rawOutput.contains("INSTALL_FAILED_UPDATE_INCOMPATIBLE") ||
                    outcome.rawOutput.contains("INSTALL_FAILED_VERSION_DOWNGRADE")) &&
                bundle.installedState?.isSystemApp != true

            _uiState.value = InstallerUiState.Finished(
                bundle = bundle,
                outcome = outcome,
                canUninstallAndReinstall = sigMismatch,
                hasNextInQueue = pendingQueue.isNotEmpty(),
            )
        }
    }

    fun advanceOrFinish(onDone: () -> Unit) {
        closeActiveBundle()
        if (pendingQueue.isNotEmpty()) {
            loadNext(onDone)
        } else {
            onDone()
        }
    }

    private fun loadNext(onQueueEmpty: () -> Unit) {
        val nextUri = pendingQueue.removeFirstOrNull()
        if (nextUri == null) {
            onQueueEmpty()
            return
        }
        closeActiveBundle()
        _uiState.value = InstallerUiState.Parsing()
        viewModelScope.launch {
            try {
                val parsed = BundleParser.parse(getApplication(), nextUri)
                activeBundle = parsed
                lastSelectedIds = parsed.entries.filter { it.selectedByDefault }.map { it.id }.toSet()
                _uiState.value = InstallerUiState.Ready(
                    bundle = parsed,
                    selectedEntryIds = lastSelectedIds,
                )
            } catch (e: BundleParseException) {
                _uiState.value = InstallerUiState.ParseError(e.message ?: "Failed to read package.")
            } catch (t: Throwable) {
                _uiState.value = InstallerUiState.ParseError(t.message ?: "Unexpected error reading package.")
            }
        }
    }

    private fun closeActiveBundle() {
        runCatching { activeBundle?.close() }
        activeBundle = null
    }

    override fun onCleared() {
        closeActiveBundle()
        super.onCleared()
    }

    @Suppress("DEPRECATION")
    private fun extractUris(intent: Intent): List<Uri> {
        val out = mutableListOf<Uri>()
        intent.data?.let { out.add(it) }
        val streamUri: Uri? = intent.getParcelableExtra(Intent.EXTRA_STREAM)
        if (streamUri != null) out.add(streamUri)
        val multi: ArrayList<Uri>? = intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM)
        if (multi != null) out.addAll(multi)
        return out.distinct()
    }
}
