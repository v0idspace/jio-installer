// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.v0idspace.jioinstaller

import io.github.v0idspace.jioinstaller.apk.DeviceSplitProfile
import io.github.v0idspace.jioinstaller.apk.ManifestInfo
import io.github.v0idspace.jioinstaller.apk.SplitSelector
import io.github.v0idspace.jioinstaller.apk.SplitType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SplitSelectorTest {

    private fun manifest(split: String? = null, feature: Boolean = false) = ManifestInfo(
        packageName = "com.example.tv",
        splitName = split,
        configForSplit = null,
        isFeatureSplit = feature,
        isSplitRequired = false,
        versionCode = 100L,
        versionName = "1.0.0",
    )

    @Test
    fun selectBestSplits_picksCompatibleAbiClosestDpiAndLocale() {
        val entries = listOf(
            SplitSelector.classifyEntry("base", "base.apk", manifest(null), 10_000L),
            SplitSelector.classifyEntry("arm64", "split_config.arm64_v8a.apk", manifest("config.arm64_v8a"), 5_000L),
            SplitSelector.classifyEntry("arm32", "split_config.armeabi_v7a.apk", manifest("config.armeabi_v7a"), 4_000L),
            SplitSelector.classifyEntry("xhdpi", "split_config.xhdpi.apk", manifest("config.xhdpi"), 500L),
            SplitSelector.classifyEntry("xxxhdpi", "split_config.xxxhdpi.apk", manifest("config.xxxhdpi"), 900L),
            SplitSelector.classifyEntry("en", "split_config.en.apk", manifest("config.en"), 100L),
            SplitSelector.classifyEntry("fr", "split_config.fr.apk", manifest("config.fr"), 100L),
        )

        val jioProfile = DeviceSplitProfile(
            supportedAbis = listOf("armeabi-v7a", "armeabi"),
            densityDpi = 320,
            languageTags = listOf("en-IN"),
        )
        val result = SplitSelector.selectBestSplits(entries, jioProfile)
        assertFalse(result.hasIncompatibleAbiOnly)

        val selectedIds = result.entries.filter { it.selectedByDefault }.map { it.id }.toSet()
        assertEquals(setOf("base", "arm32", "xhdpi", "en"), selectedIds)
    }

    @Test
    fun selectBestSplits_flagsIncompatibleArm64OnlyBundle() {
        val entries = listOf(
            SplitSelector.classifyEntry("base", "base.apk", manifest(null), 10_000L),
            SplitSelector.classifyEntry("arm64", "split_config.arm64_v8a.apk", manifest("config.arm64_v8a"), 5_000L),
        )
        val jioProfile = DeviceSplitProfile(
            supportedAbis = listOf("armeabi-v7a", "armeabi"),
            densityDpi = 320,
            languageTags = listOf("en-US"),
        )
        val result = SplitSelector.selectBestSplits(entries, jioProfile)
        assertTrue(result.hasIncompatibleAbiOnly)
        assertEquals(SplitType.BASE, result.entries.first { it.selectedByDefault }.type)
    }
}
