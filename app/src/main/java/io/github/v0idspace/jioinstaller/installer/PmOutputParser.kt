// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.v0idspace.jioinstaller.installer

data class PmInstallOutcome(
    val success: Boolean,
    val title: String,
    val rawOutput: String,
)

object PmOutputParser {

    private val sessionRegex = Regex("""\[(\d+)]""")
    private val failureCodeRegex = Regex("""Failure\s+\[([A-Z0-9_]+)(?::\s*([^\]]*))?]""")

    fun parseSessionId(output: String): Int? {
        val trimmed = output.trim()
        if (trimmed.isEmpty()) return null
        sessionRegex.find(trimmed)?.groupValues?.getOrNull(1)?.toIntOrNull()?.let { return it }
        return trimmed.toIntOrNull()
    }

    fun parseInstallResult(output: String): PmInstallOutcome {
        val trimmed = output.trim()
        if (trimmed.lineSequence().any { it.trim().equals("Success", ignoreCase = true) }) {
            return PmInstallOutcome(
                success = true,
                title = "Installed successfully",
                rawOutput = trimmed,
            )
        }
        val match = failureCodeRegex.find(trimmed)
        val code = match?.groupValues?.getOrNull(1)
        val detail = match?.groupValues?.getOrNull(2)?.trim()?.takeIf { it.isNotEmpty() }
        val friendly = when (code) {
            "INSTALL_FAILED_NO_MATCHING_ABIS" ->
                "Incompatible CPU architecture (this box requires armeabi-v7a / 32-bit)."
            "INSTALL_FAILED_UPDATE_INCOMPATIBLE" ->
                "Signature mismatch with the currently installed app."
            "INSTALL_FAILED_VERSION_DOWNGRADE" ->
                "Newer version is already installed."
            "INSTALL_FAILED_INSUFFICIENT_STORAGE" ->
                "Not enough free storage on the device."
            "INSTALL_FAILED_INVALID_APK" ->
                "The APK or split bundle is invalid or corrupted."
            "INSTALL_FAILED_MISSING_SPLIT" ->
                "Missing a required split APK for this device."
            "INSTALL_FAILED_OLDER_SDK" ->
                "This app requires a newer Android version."
            "INSTALL_FAILED_TEST_ONLY" ->
                "Test-only APK (requires -t flag)."
            "INSTALL_FAILED_USER_RESTRICTED", "INSTALL_FAILED_ABORTED" ->
                "Installation was blocked or aborted."
            else -> code ?: "Installation failed"
        }
        val message = if (detail != null) "$friendly ($detail)" else friendly
        return PmInstallOutcome(
            success = false,
            title = message,
            rawOutput = trimmed,
        )
    }
}
