// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.v0idspace.jioinstaller.apk

import android.graphics.drawable.Drawable
import java.io.Closeable
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

enum class SplitType {
    BASE,
    FEATURE,
    ABI,
    DENSITY,
    LOCALE,
    UNKNOWN,
}

enum class InstallAction {
    INSTALL,
    UPDATE,
    REINSTALL,
    DOWNGRADE,
}

data class ApkEntry(
    val id: String,
    val fileName: String,
    val splitName: String,
    val configForSplit: String?,
    val type: SplitType,
    val abiName: String? = null,
    val densityDpi: Int? = null,
    val localeCode: String? = null,
    val sizeBytes: Long,
    val diskFile: File? = null,
    val zipEntryName: String? = null,
    val selectedByDefault: Boolean = false,
)

data class ObbEntry(
    val fileName: String,
    val zipEntryName: String,
    val sizeBytes: Long,
)

data class InstalledPackageState(
    val versionName: String?,
    val versionCode: Long,
    val isSystemApp: Boolean,
    val signatureMismatch: Boolean,
)

data class ParsedBundle(
    val packageName: String,
    val appLabel: String,
    val appIcon: Drawable?,
    val versionName: String,
    val versionCode: Long,
    val action: InstallAction,
    val installedState: InstalledPackageState?,
    val entries: List<ApkEntry>,
    val obbEntries: List<ObbEntry>,
    val isSplitBundle: Boolean,
    val hasIncompatibleAbiOnly: Boolean,
    val incompatibleAbiReason: String?,
    private val zipFile: ZipFile?,
    private val sessionDir: File,
) : Closeable {

    val totalDefaultSizeBytes: Long
        get() = entries.filter { it.selectedByDefault }.sumOf { it.sizeBytes.coerceAtLeast(0L) } +
            obbEntries.sumOf { it.sizeBytes.coerceAtLeast(0L) }

    fun openEntryStream(entry: ApkEntry): InputStream {
        entry.diskFile?.let { return FileInputStream(it) }
        val zf = zipFile ?: error("ZipFile closed or missing for ${entry.fileName}")
        val ze: ZipEntry = zf.getEntry(entry.zipEntryName)
            ?: error("Missing zip entry ${entry.zipEntryName}")
        return zf.getInputStream(ze)
    }

    fun openObbStream(obb: ObbEntry): InputStream {
        val zf = zipFile ?: error("ZipFile closed or missing for ${obb.fileName}")
        val ze: ZipEntry = zf.getEntry(obb.zipEntryName)
            ?: error("Missing OBB entry ${obb.zipEntryName}")
        return zf.getInputStream(ze)
    }

    override fun close() {
        runCatching { zipFile?.close() }
        runCatching { sessionDir.deleteRecursively() }
    }
}
