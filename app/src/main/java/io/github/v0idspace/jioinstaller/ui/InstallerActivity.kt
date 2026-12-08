// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.v0idspace.jioinstaller.ui

import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle

class InstallerActivity : ComponentActivity() {

    private val viewModel: InstallerViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        viewModel.enqueueFromIntent(intent) { finish() }

        setContent {
            JioInstallerTheme {
                val uiState by viewModel.uiState.collectAsStateWithLifecycle()
                InstallerDialogScreen(
                    uiState = uiState,
                    onInstallClick = { viewModel.startInstall(uninstallFirst = false) },
                    onUninstallReinstallClick = { viewModel.startInstall(uninstallFirst = true) },
                    onToggleSplits = { viewModel.toggleSplitsExpanded() },
                    onToggleSplitEntry = { entry -> viewModel.toggleSplitSelection(entry) },
                    onOpenApp = { pkg ->
                        launchInstalledApp(pkg)
                        viewModel.advanceOrFinish { finish() }
                    },
                    onCloseOrNext = {
                        viewModel.advanceOrFinish { finish() }
                    },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        viewModel.enqueueFromIntent(intent) { finish() }
    }

    private fun launchInstalledApp(packageName: String) {
        val pm = packageManager
        val launchIntent = pm.getLeanbackLaunchIntentForPackage(packageName)
            ?: pm.getLaunchIntentForPackage(packageName)
        if (launchIntent == null) {
            Toast.makeText(this, "App has no launchable activity.", Toast.LENGTH_SHORT).show()
            return
        }
        launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { startActivity(launchIntent) }
            .onFailure {
                Toast.makeText(this, it.message ?: "Failed to open app", Toast.LENGTH_SHORT).show()
            }
    }
}
