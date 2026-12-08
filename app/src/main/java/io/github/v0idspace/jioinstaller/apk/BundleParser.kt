// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.v0idspace.jioinstaller.apk

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.LocaleList
import io.github.v0idspace.jioinstaller.adb.LocalAdbManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream

class BundleParseException(message: String, cause: Throwable? = null) : Exception(message, cause)

object BundleParser {

    private const val SESSION_PREFIX = "jio_parse_"

    suspend fun parse(context: Context, uri: Uri): ParsedBundle = withContext(Dispatchers.IO) {
        cleanupStaleSessions(context.cacheDir)
        val sessionDir = File(context.cacheDir, "$SESSION_PREFIX${UUID.randomUUID()}").apply { mkdirs() }
        var zipFile: ZipFile? = null
        try {
            val sourceFile = copyUriToCache(context, uri, sessionDir)
            if (!isZipFile(sourceFile)) {
                throw BundleParseException(
                    "Unsupported file format (encrypted legacy .apkm or non-ZIP file). " +
                        "Use a standard .apk, .apks, .xapk, or ZIP-based .apkm."
                )
            }

            zipFile = ZipFile(sourceFile)
            val apkZipEntries = ArrayList<ZipEntry>()
            val obbEntries = ArrayList<ObbEntry>()
            var hasRootManifest = false

            val entriesEnum = zipFile.entries()
            while (entriesEnum.hasMoreElements()) {
                val entry = entriesEnum.nextElement()
                if (entry.isDirectory) continue
                val name = entry.name
                val simpleName = name.substringAfterLast('/')
                when {
                    name == "AndroidManifest.xml" -> hasRootManifest = true
                    simpleName.endsWith(".apk", ignoreCase = true) -> apkZipEntries.add(entry)
                    simpleName.endsWith(".obb", ignoreCase = true) -> {
                        obbEntries.add(
                            ObbEntry(
                                fileName = simpleName,
                                zipEntryName = name,
                                sizeBytes = entry.size,
                            )
                        )
                    }
                }
            }

            val isSingleApk = hasRootManifest && apkZipEntries.isEmpty()
            val rawEntries = ArrayList<ApkEntry>()
            val baseDiskFile: File
            val baseManifest: ManifestInfo

            if (isSingleApk) {
                val manifestEntry = zipFile.getEntry("AndroidManifest.xml")
                    ?: throw BundleParseException("Missing AndroidManifest.xml in APK.")
                val manifestBytes = zipFile.getInputStream(manifestEntry).use { it.readBytes() }
                baseManifest = AxmlManifestParser.parse(manifestBytes)
                zipFile.close()
                zipFile = null

                val renamedApk = File(sessionDir, "base.apk")
                if (!sourceFile.renameTo(renamedApk)) {
                    sourceFile.copyTo(renamedApk, overwrite = true)
                    sourceFile.delete()
                }
                baseDiskFile = renamedApk
                rawEntries.add(
                    SplitSelector.classifyEntry(
                        id = "base",
                        fileName = "base.apk",
                        manifest = baseManifest,
                        sizeBytes = baseDiskFile.length(),
                        diskFile = baseDiskFile,
                    )
                )
            } else {
                if (apkZipEntries.isEmpty()) {
                    throw BundleParseException("No APK files found inside bundle.")
                }
                var foundBaseEntry: ZipEntry? = null
                var foundBaseManifest: ManifestInfo? = null

                for (apkEntry in apkZipEntries) {
                    val manifestBytes = extractManifestFromNestedApk(zipFile.getInputStream(apkEntry))
                        ?: continue
                    val info = AxmlManifestParser.parse(manifestBytes)
                    val simpleName = apkEntry.name.substringAfterLast('/')
                    if (info.splitName == null) {
                        if (foundBaseEntry != null) {
                            throw BundleParseException("Multiple base APKs found inside bundle.")
                        }
                        foundBaseEntry = apkEntry
                        foundBaseManifest = info
                    }
                    rawEntries.add(
                        SplitSelector.classifyEntry(
                            id = apkEntry.name,
                            fileName = simpleName,
                            manifest = info,
                            sizeBytes = apkEntry.size,
                            zipEntryName = apkEntry.name,
                        )
                    )
                }

                val baseZipEntry = foundBaseEntry
                    ?: throw BundleParseException("No base APK found inside bundle.")
                baseManifest = foundBaseManifest!!
                baseDiskFile = File(sessionDir, "base.apk")
                zipFile.getInputStream(baseZipEntry).use { input ->
                    FileOutputStream(baseDiskFile).use { output -> input.copyTo(output) }
                }
            }

            val pkgName = baseManifest.packageName
                ?: throw BundleParseException("APK manifest does not declare a package name.")

            val pm = context.packageManager
            val archiveInfo = readPackageArchiveInfo(pm, baseDiskFile.absolutePath)
            val appInfo = archiveInfo?.applicationInfo?.apply {
                sourceDir = baseDiskFile.absolutePath
                publicSourceDir = baseDiskFile.absolutePath
            }
            val appLabel = appInfo?.loadLabel(pm)?.toString()?.takeIf { it.isNotBlank() } ?: pkgName
            val appIcon = runCatching { appInfo?.loadIcon(pm) }.getOrNull()
            val versionName = archiveInfo?.versionName ?: baseManifest.versionName ?: "1.0"
            val versionCode = archiveInfo?.let { longVersionCodeCompat(it) }
                ?: baseManifest.versionCode

            val installedState = inspectInstalledPackage(pm, pkgName, archiveInfo)
            val action = when {
                installedState == null -> InstallAction.INSTALL
                installedState.versionCode < versionCode -> InstallAction.UPDATE
                installedState.versionCode == versionCode -> InstallAction.REINSTALL
                else -> InstallAction.DOWNGRADE
            }

            val profile = currentDeviceProfile(context)
            val splitResult = SplitSelector.selectBestSplits(rawEntries, profile)

            ParsedBundle(
                packageName = pkgName,
                appLabel = appLabel,
                appIcon = appIcon,
                versionName = versionName,
                versionCode = versionCode,
                action = action,
                installedState = installedState,
                entries = splitResult.entries,
                obbEntries = obbEntries,
                isSplitBundle = rawEntries.size > 1,
                hasIncompatibleAbiOnly = splitResult.hasIncompatibleAbiOnly,
                incompatibleAbiReason = splitResult.incompatibleReason,
                zipFile = zipFile,
                sessionDir = sessionDir,
            )
        } catch (t: Throwable) {
            runCatching { zipFile?.close() }
            runCatching { sessionDir.deleteRecursively() }
            if (t is BundleParseException) throw t
            throw BundleParseException(t.message ?: "Failed to read package", t)
        }
    }

    private suspend fun copyUriToCache(context: Context, uri: Uri, sessionDir: File): File {
        val target = File(sessionDir, "source.bin")
        if ("file".equals(uri.scheme, ignoreCase = true)) {
            val path = uri.path ?: throw BundleParseException("Invalid file URI.")
            val src = File(path)
            if (src.canRead()) {
                src.inputStream().use { input ->
                    FileOutputStream(target).use { output -> input.copyTo(output) }
                }
                return target
            }
            val resolverReadOk = runCatching {
                val input = context.contentResolver.openInputStream(uri) ?: return@runCatching false
                input.use { stream ->
                    FileOutputStream(target).use { output -> stream.copyTo(output) }
                }
                true
            }.getOrDefault(false)
            if (resolverReadOk) {
                return target
            }
            // Fallback: Android 11+ Scoped Storage blocks direct file:// reads under /sdcard;
            // stream via local ADB shell which holds storage access.
            LocalAdbManager.getInstance(context).pullFile(path, target)
            return target
        }
        val input = context.contentResolver.openInputStream(uri)
            ?: throw BundleParseException("Cannot open URI: $uri")
        input.use { stream ->
            FileOutputStream(target).use { output -> stream.copyTo(output) }
        }
        return target
    }

    private fun isZipFile(file: File): Boolean {
        if (!file.exists() || file.length() < 4) return false
        val magic = ByteArray(4)
        FileInputStream(file).use { input ->
            if (input.read(magic) < 4) return false
        }
        return magic[0] == 0x50.toByte() && magic[1] == 0x4B.toByte() &&
            magic[2] == 0x03.toByte() && magic[3] == 0x04.toByte()
    }

    private fun extractManifestFromNestedApk(apkInputStream: InputStream): ByteArray? {
        ZipInputStream(apkInputStream).use { zis ->
            while (true) {
                val entry = zis.nextEntry ?: break
                if (!entry.isDirectory && entry.name == "AndroidManifest.xml") {
                    val out = ByteArrayOutputStream()
                    zis.copyTo(out)
                    return out.toByteArray()
                }
            }
        }
        return null
    }

    @Suppress("DEPRECATION")
    private fun readPackageArchiveInfo(pm: PackageManager, apkPath: String): PackageInfo? {
        val flags = PackageManager.GET_SIGNING_CERTIFICATES or PackageManager.GET_SIGNATURES
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getPackageArchiveInfo(apkPath, PackageManager.PackageInfoFlags.of(flags.toLong()))
        } else {
            pm.getPackageArchiveInfo(apkPath, flags)
        }
    }

    @Suppress("DEPRECATION")
    private fun inspectInstalledPackage(
        pm: PackageManager,
        packageName: String,
        newInfo: PackageInfo?,
    ): InstalledPackageState? {
        val flags = PackageManager.GET_SIGNING_CERTIFICATES or PackageManager.GET_SIGNATURES
        val existing = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(flags.toLong()))
            } else {
                pm.getPackageInfo(packageName, flags)
            }
        } catch (_: PackageManager.NameNotFoundException) {
            return null
        }

        val isSystem = existing.applicationInfo?.let {
            (it.flags and ApplicationInfo.FLAG_SYSTEM) != 0 ||
                (it.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0
        } ?: false

        val newSigs = signatureDigests(newInfo)
        val oldSigs = signatureDigests(existing)
        val mismatch = newSigs.isNotEmpty() && oldSigs.isNotEmpty() && newSigs != oldSigs

        return InstalledPackageState(
            versionName = existing.versionName,
            versionCode = longVersionCodeCompat(existing),
            isSystemApp = isSystem,
            signatureMismatch = mismatch,
        )
    }

    @Suppress("DEPRECATION")
    private fun longVersionCodeCompat(info: PackageInfo): Long {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.longVersionCode
        } else {
            info.versionCode.toLong()
        }
    }

    @Suppress("DEPRECATION")
    private fun signatureDigests(info: PackageInfo?): Set<String> {
        if (info == null) return emptySet()
        val sigs = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val signingInfo = info.signingInfo
            if (signingInfo != null) {
                if (signingInfo.hasMultipleSigners()) signingInfo.apkContentsSigners
                else signingInfo.signingCertificateHistory
            } else {
                info.signatures
            }
        } else {
            info.signatures
        } ?: return emptySet()

        val md = MessageDigest.getInstance("SHA-256")
        return sigs.map { sig ->
            md.digest(sig.toByteArray()).joinToString("") { "%02x".format(it) }
        }.toSet()
    }

    private fun currentDeviceProfile(context: Context): DeviceSplitProfile {
        val locales = LocaleList.getDefault()
        val langs = (0 until locales.size()).map { locales[it].toLanguageTag() }
        return DeviceSplitProfile(
            supportedAbis = Build.SUPPORTED_ABIS.toList(),
            densityDpi = context.resources.displayMetrics.densityDpi,
            languageTags = langs,
        )
    }

    private fun cleanupStaleSessions(cacheDir: File) {
        val cutoff = System.currentTimeMillis() - 3600_000L
        cacheDir.listFiles { file ->
            file.isDirectory && file.name.startsWith(SESSION_PREFIX) && file.lastModified() < cutoff
        }?.forEach { runCatching { it.deleteRecursively() } }
    }
}
