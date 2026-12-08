// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.v0idspace.jioinstaller.apk

import java.io.File
import java.util.Locale

data class DeviceSplitProfile(
    val supportedAbis: List<String>,
    val densityDpi: Int,
    val languageTags: List<String>,
)

data class SplitClassificationResult(
    val entries: List<ApkEntry>,
    val hasIncompatibleAbiOnly: Boolean,
    val incompatibleReason: String?,
)

object SplitSelector {

    private val abiAliases = mapOf(
        "armeabi" to "armeabi",
        "armeabi_v7a" to "armeabi-v7a",
        "armeabi-v7a" to "armeabi-v7a",
        "arm64_v8a" to "arm64-v8a",
        "arm64-v8a" to "arm64-v8a",
        "x86" to "x86",
        "x86_64" to "x86_64",
    )

    private val densityAliases = mapOf(
        "ldpi" to 120,
        "mdpi" to 160,
        "tvdpi" to 213,
        "hdpi" to 240,
        "xhdpi" to 320,
        "xxhdpi" to 480,
        "xxxhdpi" to 640,
    )

    fun classifyEntry(
        id: String,
        fileName: String,
        manifest: ManifestInfo,
        sizeBytes: Long,
        diskFile: File? = null,
        zipEntryName: String? = null,
    ): ApkEntry {
        val split = manifest.splitName
        if (split == null) {
            return ApkEntry(
                id = id,
                fileName = fileName,
                splitName = "base",
                configForSplit = null,
                type = SplitType.BASE,
                sizeBytes = sizeBytes,
                diskFile = diskFile,
                zipEntryName = zipEntryName,
                selectedByDefault = true,
            )
        }

        if (manifest.isFeatureSplit) {
            return ApkEntry(
                id = id,
                fileName = fileName,
                splitName = split,
                configForSplit = manifest.configForSplit,
                type = SplitType.FEATURE,
                sizeBytes = sizeBytes,
                diskFile = diskFile,
                zipEntryName = zipEntryName,
                selectedByDefault = true,
            )
        }

        val suffix = extractConfigSuffix(split)
        if (suffix != null) {
            val normalizedAbi = abiAliases[suffix.lowercase(Locale.ROOT)]
            if (normalizedAbi != null) {
                return ApkEntry(
                    id = id,
                    fileName = fileName,
                    splitName = split,
                    configForSplit = manifest.configForSplit,
                    type = SplitType.ABI,
                    abiName = normalizedAbi,
                    sizeBytes = sizeBytes,
                    diskFile = diskFile,
                    zipEntryName = zipEntryName,
                )
            }
            val dpi = densityAliases[suffix.lowercase(Locale.ROOT)]
            if (dpi != null) {
                return ApkEntry(
                    id = id,
                    fileName = fileName,
                    splitName = split,
                    configForSplit = manifest.configForSplit,
                    type = SplitType.DENSITY,
                    densityDpi = dpi,
                    sizeBytes = sizeBytes,
                    diskFile = diskFile,
                    zipEntryName = zipEntryName,
                )
            }
            if (isLikelyLocaleCode(suffix)) {
                return ApkEntry(
                    id = id,
                    fileName = fileName,
                    splitName = split,
                    configForSplit = manifest.configForSplit,
                    type = SplitType.LOCALE,
                    localeCode = suffix.lowercase(Locale.ROOT),
                    sizeBytes = sizeBytes,
                    diskFile = diskFile,
                    zipEntryName = zipEntryName,
                )
            }
        }

        return ApkEntry(
            id = id,
            fileName = fileName,
            splitName = split,
            configForSplit = manifest.configForSplit,
            type = SplitType.UNKNOWN,
            sizeBytes = sizeBytes,
            diskFile = diskFile,
            zipEntryName = zipEntryName,
        )
    }

    fun selectBestSplits(
        rawEntries: List<ApkEntry>,
        profile: DeviceSplitProfile,
    ): SplitClassificationResult {
        val selectedIds = HashSet<String>()

        // Always select Base and Feature splits
        rawEntries.filter { it.type == SplitType.BASE || it.type == SplitType.FEATURE }
            .forEach { selectedIds.add(it.id) }

        // Group ABI / Density splits by configForSplit (usually null for base)
        var incompatibleAbi = false
        var incompatibleReason: String? = null

        val abiGroups = rawEntries.filter { it.type == SplitType.ABI }.groupBy { it.configForSplit }
        for ((feature, group) in abiGroups) {
            val bestAbi = group
                .mapNotNull { entry ->
                    val idx = profile.supportedAbis.indexOf(entry.abiName)
                    if (idx >= 0) idx to entry else null
                }
                .minByOrNull { it.first }
                ?.second

            if (bestAbi != null) {
                selectedIds.add(bestAbi.id)
            } else if (feature == null) {
                incompatibleAbi = true
                val available = group.mapNotNull { it.abiName }.distinct().joinToString(", ")
                val supported = profile.supportedAbis.joinToString(", ")
                incompatibleReason = "No compatible ABI split (bundle has: $available; device supports: $supported)"
            }
        }

        val densityGroups = rawEntries.filter { it.type == SplitType.DENSITY }.groupBy { it.configForSplit }
        for ((_, group) in densityGroups) {
            val bestDensity = group.minByOrNull { entry ->
                kotlin.math.abs((entry.densityDpi ?: 0) - profile.densityDpi)
            }
            if (bestDensity != null) {
                selectedIds.add(bestDensity.id)
            }
        }

        val localeEntries = rawEntries.filter { it.type == SplitType.LOCALE }
        if (localeEntries.isNotEmpty()) {
            val preferredLangs = profile.languageTags.map {
                it.substringBefore('-').lowercase(Locale.ROOT)
            }.distinct()
            val matchedLocales = localeEntries.filter { entry ->
                val code = entry.localeCode?.substringBefore('-')?.substringBefore('_')
                code != null && (code in preferredLangs || code == "en")
            }
            if (matchedLocales.isNotEmpty()) {
                matchedLocales.forEach { selectedIds.add(it.id) }
            } else {
                selectedIds.add(localeEntries.first().id)
            }
        }

        val sorted = rawEntries
            .map { it.copy(selectedByDefault = it.id in selectedIds) }
            .sortedWith(compareBy<ApkEntry> { it.type.ordinal }.thenBy { it.fileName })

        return SplitClassificationResult(
            entries = sorted,
            hasIncompatibleAbiOnly = incompatibleAbi,
            incompatibleReason = incompatibleReason,
        )
    }

    private fun extractConfigSuffix(splitName: String): String? {
        val marker = "config."
        val idx = splitName.lastIndexOf(marker)
        if (idx == -1) return null
        if (idx != 0 && splitName[idx - 1] != '.') return null
        return splitName.substring(idx + marker.length).takeIf { it.isNotEmpty() }
    }

    private fun isLikelyLocaleCode(code: String): Boolean {
        val clean = code.lowercase(Locale.ROOT)
        return Regex("^[a-z]{2,3}([_-][a-z]{2,4})?$").matches(clean)
    }
}
