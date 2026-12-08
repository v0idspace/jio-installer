// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.v0idspace.jioinstaller.installer

import io.github.v0idspace.jioinstaller.adb.AdbEndpointState
import io.github.v0idspace.jioinstaller.adb.LocalAdbManager
import io.github.v0idspace.jioinstaller.apk.ApkEntry
import io.github.v0idspace.jioinstaller.apk.ObbEntry
import io.github.v0idspace.jioinstaller.apk.ParsedBundle
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.InputStream
import java.util.Locale

data class InstallProgress(
    val phase: String,
    val bytesWritten: Long,
    val totalBytes: Long,
)

class AdbSessionInstaller(
    private val adbManager: LocalAdbManager,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {

    suspend fun install(
        bundle: ParsedBundle,
        selectedEntries: List<ApkEntry>,
        allowDowngrade: Boolean,
        uninstallFirst: Boolean,
        onProgress: (InstallProgress) -> Unit,
    ): PmInstallOutcome = withContext(ioDispatcher) {
        when (val conn = adbManager.ensureConnected()) {
            is AdbEndpointState.Error -> {
                return@withContext PmInstallOutcome(
                    success = false,
                    title = conn.message,
                    rawOutput = conn.message,
                )
            }
            is AdbEndpointState.Connected -> Unit
        }

        if (selectedEntries.isEmpty()) {
            return@withContext PmInstallOutcome(
                success = false,
                title = "No APK files selected.",
                rawOutput = "Empty split selection",
            )
        }

        if (uninstallFirst) {
            onProgress(InstallProgress("Removing existing app…", 0L, 1L))
            val uninstallOut = adbManager.runShellCommand("pm uninstall ${bundle.packageName}")
            if (!uninstallOut.contains("Success", ignoreCase = true)) {
                return@withContext PmInstallOutcome(
                    success = false,
                    title = "Failed to uninstall existing app: $uninstallOut",
                    rawOutput = uninstallOut,
                )
            }
        }

        val totalBytes = selectedEntries.sumOf { it.sizeBytes.coerceAtLeast(0L) } +
            bundle.obbEntries.sumOf { it.sizeBytes.coerceAtLeast(0L) }
        val apkTotalBytes = selectedEntries.sumOf { it.sizeBytes.coerceAtLeast(0L) }

        onProgress(InstallProgress("Creating install session…", 0L, totalBytes))
        val flags = buildString {
            append("-r -t")
            if (allowDowngrade) append(" -d")
            if (apkTotalBytes > 0) append(" -S ").append(apkTotalBytes)
        }
        val createOut = adbManager.runShellCommand("pm install-create $flags")
        val sessionId = PmOutputParser.parseSessionId(createOut)
            ?: return@withContext PmInstallOutcome(
                success = false,
                title = "Failed to create install session.",
                rawOutput = createOut,
            )

        var copiedBytes = 0L
        try {
            for ((index, entry) in selectedEntries.withIndex()) {
                val safeSplitName = sanitizeSplitArg(entry.fileName, index)
                val size = entry.sizeBytes
                onProgress(
                    InstallProgress(
                        phase = "Streaming ${entry.fileName}…",
                        bytesWritten = copiedBytes,
                        totalBytes = totalBytes,
                    ),
                )
                val writeOk = streamSplitToSession(
                    sessionId = sessionId,
                    splitName = safeSplitName,
                    sizeBytes = size,
                    openStream = { bundle.openEntryStream(entry) },
                    onChunk = { delta ->
                        copiedBytes += delta
                        onProgress(
                            InstallProgress(
                                phase = "Streaming ${entry.fileName}…",
                                bytesWritten = copiedBytes,
                                totalBytes = totalBytes,
                            ),
                        )
                    },
                )
                if (!writeOk.success) {
                    runCatching { adbManager.runShellCommand("pm install-abandon $sessionId") }
                    return@withContext writeOk
                }
            }

            if (bundle.obbEntries.isNotEmpty()) {
                installObbs(bundle, bundle.obbEntries, totalBytes, copiedBytes) { phase, written ->
                    onProgress(InstallProgress(phase, written, totalBytes))
                }
            }

            onProgress(InstallProgress("Finalizing installation…", totalBytes, totalBytes))
            val commitOut = adbManager.runShellCommand("pm install-commit $sessionId")
            return@withContext PmOutputParser.parseInstallResult(commitOut)
        } catch (t: Throwable) {
            runCatching { adbManager.runShellCommand("pm install-abandon $sessionId") }
            val msg = t.message ?: t.javaClass.simpleName
            return@withContext PmInstallOutcome(
                success = false,
                title = "Installation error: $msg",
                rawOutput = msg,
            )
        }
    }

    private fun streamSplitToSession(
        sessionId: Int,
        splitName: String,
        sizeBytes: Long,
        openStream: () -> InputStream,
        onChunk: (Long) -> Unit,
    ): PmInstallOutcome {
        val sizeArg = if (sizeBytes > 0) "-S $sizeBytes " else ""
        val execCmd = "exec:pm install-write $sizeArg$sessionId $splitName -"
        val result = tryStreamExec(execCmd, openStream, onChunk)
        if (result.success) return result

        // Fallback via temp file if exec: is unsupported or rejects stdin
        val remoteDir = "/data/local/tmp/jio_inst_$sessionId"
        val remotePath = "$remoteDir/$splitName"
        adbManager.runShellCommand("mkdir -p $remoteDir")
        return try {
            val pushCmd = if (sizeBytes > 0) {
                "exec:head -c $sizeBytes > $remotePath"
            } else {
                "exec:cat > $remotePath"
            }
            val pushRes = tryStreamExec(pushCmd, openStream) { /* counted once */ }
            if (!pushRes.success) return pushRes
            val writeOut = adbManager.runShellCommand("pm install-write $sizeArg$sessionId $splitName $remotePath")
            if (writeOut.contains("Success", ignoreCase = true)) {
                PmInstallOutcome(true, "Wrote $splitName", writeOut)
            } else {
                PmInstallOutcome(false, "Failed writing $splitName", writeOut)
            }
        } finally {
            runCatching { adbManager.runShellCommand("rm -rf $remoteDir") }
        }
    }

    private fun tryStreamExec(
        destination: String,
        openStream: () -> InputStream,
        onChunk: (Long) -> Unit,
    ): PmInstallOutcome {
        adbManager.openDestinationStream(destination).use { stream ->
            openStream().use { input ->
                stream.openOutputStream().use { output ->
                    // Keep each write <= 4096 bytes (minimum ADB MAX_PAYLOAD) so AdbStream waits for OKAY per packet
                    val buf = ByteArray(4096)
                    while (true) {
                        val read = input.read(buf)
                        if (read <= 0) break
                        output.write(buf, 0, read)
                        onChunk(read.toLong())
                    }
                    output.flush()
                }
            }
            val outputText = adbManager.readStreamFully(stream)
            val ok = outputText.isEmpty() || outputText.contains("Success", ignoreCase = true)
            return if (ok) {
                PmInstallOutcome(true, "OK", outputText)
            } else {
                PmInstallOutcome(false, "Stream write failed: $outputText", outputText)
            }
        }
    }

    private fun installObbs(
        bundle: ParsedBundle,
        obbs: List<ObbEntry>,
        totalBytes: Long,
        startBytes: Long,
        onProgress: (String, Long) -> Unit,
    ) {
        val obbDir = "/sdcard/Android/obb/${bundle.packageName}"
        adbManager.runShellCommand("mkdir -p $obbDir")
        var current = startBytes
        for (obb in obbs) {
            val safeName = sanitizeSplitArg(obb.fileName, 0)
            onProgress("Copying $safeName…", current)
            val cmd = if (obb.sizeBytes > 0) {
                "exec:head -c ${obb.sizeBytes} > $obbDir/$safeName"
            } else {
                "exec:cat > $obbDir/$safeName"
            }
            tryStreamExec(cmd, { bundle.openObbStream(obb) }) { delta ->
                current += delta
                onProgress("Copying $safeName…", current)
            }
        }
    }

    private fun sanitizeSplitArg(name: String, index: Int): String {
        val cleaned = name.replace(Regex("[^A-Za-z0-9._-]"), "_")
        val base = cleaned.ifEmpty { "split_$index.apk" }
        return if (base.lowercase(Locale.ROOT).endsWith(".apk") || base.lowercase(Locale.ROOT).endsWith(".obb")) {
            base
        } else {
            "$base.apk"
        }
    }
}
