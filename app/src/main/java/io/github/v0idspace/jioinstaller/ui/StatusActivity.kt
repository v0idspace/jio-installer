// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.v0idspace.jioinstaller.ui

import android.content.ComponentName
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.GetApp
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.v0idspace.jioinstaller.adb.AdbEndpointState
import io.github.v0idspace.jioinstaller.adb.LocalAdbManager
import kotlinx.coroutines.launch

class StatusActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val adbManager = LocalAdbManager.getInstance(this)
        val aliasComponent = ComponentName(this, "io.github.v0idspace.jioinstaller.LauncherAlias")

        setContent {
            JioInstallerTheme {
                var adbState by remember { mutableStateOf<AdbEndpointState?>(null) }
                var checking by remember { mutableStateOf(true) }
                var launcherVisible by remember {
                    mutableStateOf(isLauncherAliasEnabled(aliasComponent))
                }
                val scope = rememberCoroutineScope()
                val testButtonFocus = remember { FocusRequester() }

                fun refreshConnection(force: Boolean) {
                    scope.launch {
                        checking = true
                        adbState = adbManager.ensureConnected(forceReconnect = force)
                        checking = false
                    }
                }

                LaunchedEffect(Unit) {
                    refreshConnection(force = false)
                    testButtonFocus.requestFocus()
                }

                StatusScreen(
                    adbState = adbState,
                    checking = checking,
                    launcherVisible = launcherVisible,
                    testButtonFocus = testButtonFocus,
                    onTestClick = { refreshConnection(force = true) },
                    onToggleLauncher = { show ->
                        setLauncherAliasEnabled(aliasComponent, show)
                        launcherVisible = isLauncherAliasEnabled(aliasComponent)
                    },
                )
            }
        }
    }

    private fun isLauncherAliasEnabled(component: ComponentName): Boolean {
        val state = packageManager.getComponentEnabledSetting(component)
        return state != PackageManager.COMPONENT_ENABLED_STATE_DISABLED
    }

    private fun setLauncherAliasEnabled(component: ComponentName, enabled: Boolean) {
        val newState = if (enabled) {
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        } else {
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        }
        packageManager.setComponentEnabledSetting(component, newState, PackageManager.DONT_KILL_APP)
    }
}

@Composable
private fun StatusScreen(
    adbState: AdbEndpointState?,
    checking: Boolean,
    launcherVisible: Boolean,
    testButtonFocus: FocusRequester,
    onTestClick: () -> Unit,
    onToggleLauncher: (Boolean) -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background,
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(24.dp),
            contentAlignment = Alignment.Center,
        ) {
            Surface(
                modifier = Modifier.widthIn(min = 320.dp, max = 520.dp),
                shape = RoundedCornerShape(20.dp),
                tonalElevation = 6.dp,
                color = MaterialTheme.colorScheme.surface,
            ) {
                Column(
                    modifier = Modifier.padding(24.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(48.dp),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Filled.GetApp,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onPrimary,
                                    modifier = Modifier.size(28.dp),
                                )
                            }
                        }
                        Column {
                            Text(
                                text = "Jio Installer",
                                style = MaterialTheme.typography.headlineSmall,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                text = "Network ADB Package Installer",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }

                    HorizontalDivider()

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        when {
                            checking -> {
                                CircularProgressIndicator(modifier = Modifier.size(24.dp))
                                Text(
                                    text = "Connecting to local ADB (127.0.0.1:5555)…",
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                            }
                            adbState is AdbEndpointState.Connected -> {
                                Icon(
                                    imageVector = Icons.Filled.CheckCircle,
                                    contentDescription = "Connected",
                                    tint = MaterialTheme.colorScheme.primary,
                                )
                                Column {
                                    Text(
                                        text = "ADB Connected",
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Medium,
                                    )
                                    Text(
                                        text = "${adbState.host}:${adbState.port} • Ready to install .apk / .apks / .apkm / .xapk",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                            adbState is AdbEndpointState.Error -> {
                                Icon(
                                    imageVector = Icons.Filled.Error,
                                    contentDescription = "Disconnected",
                                    tint = MaterialTheme.colorScheme.error,
                                )
                                Column {
                                    Text(
                                        text = "ADB Not Connected",
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Medium,
                                    )
                                    Text(
                                        text = adbState.message,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }

                    Button(
                        onClick = onTestClick,
                        enabled = !checking,
                        modifier = Modifier
                            .fillMaxWidth()
                            .sizeIn(minHeight = 48.dp)
                            .focusRequester(testButtonFocus),
                    ) {
                        Text(if (checking) "Checking…" else "Test / Authorize ADB")
                    }

                    HorizontalDivider()

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .sizeIn(minHeight = 48.dp)
                            .clickable { onToggleLauncher(!launcherVisible) }
                            .semantics(mergeDescendants = true) {}
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                            Text(
                                text = "Show launcher icon",
                                style = MaterialTheme.typography.bodyLarge,
                            )
                            Text(
                                text = "When hidden, Jio Installer still opens automatically when you click an APK/APKM/APKS/XAPK.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = launcherVisible,
                            onCheckedChange = onToggleLauncher,
                        )
                    }
                }
            }
        }
    }
}
