// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.v0idspace.jioinstaller.apk

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets

data class ManifestInfo(
    val packageName: String?,
    val splitName: String?,
    val configForSplit: String?,
    val isFeatureSplit: Boolean,
    val isSplitRequired: Boolean,
    val versionCode: Long,
    val versionName: String?,
)

/**
 * Lightweight parser for compiled Android binary XML (AXML) manifests.
 * Reads top-level <manifest> attributes directly from in-memory bytes.
 */
object AxmlManifestParser {

    private const val CHUNK_AXML_FILE = 0x0003
    private const val CHUNK_STRING_POOL = 0x0001
    private const val CHUNK_XML_START_ELEMENT = 0x0102
    private const val FLAG_UTF8 = 1 shl 8

    private const val TYPE_STRING = 0x03
    private const val TYPE_INT_DEC = 0x10
    private const val TYPE_INT_HEX = 0x11
    private const val TYPE_INT_BOOLEAN = 0x12

    fun parse(bytes: ByteArray): ManifestInfo {
        if (bytes.size < 8) {
            throw IllegalArgumentException("Invalid AXML buffer size: ${bytes.size}")
        }
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val fileType = buf.short.toInt() and 0xFFFF
        val fileHeaderSize = buf.short.toInt() and 0xFFFF
        val fileSize = buf.int
        if (fileType != CHUNK_AXML_FILE || fileSize <= 0) {
            throw IllegalArgumentException("Not a compiled Android XML file")
        }

        buf.position(fileHeaderSize)
        var strings: List<String> = emptyList()

        while (buf.remaining() >= 8) {
            val chunkStart = buf.position()
            val chunkType = buf.short.toInt() and 0xFFFF
            val headerSize = buf.short.toInt() and 0xFFFF
            val chunkSize = buf.int
            if (chunkSize < 8 || chunkStart + chunkSize > buf.limit()) break

            when (chunkType) {
                CHUNK_STRING_POOL -> {
                    strings = parseStringPool(buf, chunkStart, headerSize, chunkSize)
                }
                CHUNK_XML_START_ELEMENT -> {
                    val elem = parseStartElement(buf, chunkStart, headerSize, strings)
                    if (elem != null) return elem
                }
            }
            buf.position(chunkStart + chunkSize)
        }

        throw IllegalArgumentException("No <manifest> element found in AndroidManifest.xml")
    }

    private fun parseStringPool(
        buf: ByteBuffer,
        chunkStart: Int,
        headerSize: Int,
        chunkSize: Int,
    ): List<String> {
        val stringCount = buf.int
        val styleCount = buf.int
        val flags = buf.int
        val stringsStart = buf.int
        buf.int // stylesStart

        val isUtf8 = (flags and FLAG_UTF8) != 0
        val offsetsStart = chunkStart + headerSize
        val poolDataStart = chunkStart + stringsStart
        val chunkEnd = chunkStart + chunkSize
        val result = ArrayList<String>(stringCount)

        for (i in 0 until stringCount) {
            buf.position(offsetsStart + i * 4)
            val relOffset = buf.int
            val strPos = poolDataStart + relOffset
            if (strPos < 0 || strPos >= chunkEnd) {
                result.add("")
                continue
            }
            buf.position(strPos)
            result.add(if (isUtf8) readUtf8String(buf) else readUtf16String(buf))
        }
        return result
    }

    private fun readUtf8String(buf: ByteBuffer): String {
        readLength8(buf) // utf-16 char count
        val byteLen = readLength8(buf)
        if (byteLen <= 0 || byteLen > buf.remaining()) return ""
        val bytes = ByteArray(byteLen)
        buf.get(bytes)
        return String(bytes, StandardCharsets.UTF_8)
    }

    private fun readUtf16String(buf: ByteBuffer): String {
        val charLen = readLength16(buf)
        val byteLen = charLen * 2
        if (byteLen <= 0 || byteLen > buf.remaining()) return ""
        val bytes = ByteArray(byteLen)
        buf.get(bytes)
        return String(bytes, StandardCharsets.UTF_16LE)
    }

    private fun readLength8(buf: ByteBuffer): Int {
        val first = buf.get().toInt() and 0xFF
        return if ((first and 0x80) != 0) {
            val second = buf.get().toInt() and 0xFF
            ((first and 0x7F) shl 8) or second
        } else {
            first
        }
    }

    private fun readLength16(buf: ByteBuffer): Int {
        val first = buf.short.toInt() and 0xFFFF
        return if ((first and 0x8000) != 0) {
            val second = buf.short.toInt() and 0xFFFF
            ((first and 0x7FFF) shl 16) or second
        } else {
            first
        }
    }

    private fun parseStartElement(
        buf: ByteBuffer,
        chunkStart: Int,
        headerSize: Int,
        strings: List<String>,
    ): ManifestInfo? {
        buf.position(chunkStart + headerSize)
        if (buf.remaining() < 20) return null
        buf.int // namespaceUri
        val nameIdx = buf.int
        val elemName = strings.getOrNull(nameIdx) ?: return null
        if (elemName != "manifest") return null

        val attrStart = buf.short.toInt() and 0xFFFF
        val attrSize = buf.short.toInt() and 0xFFFF
        val attrCount = buf.short.toInt() and 0xFFFF
        buf.short; buf.short; buf.short // idIndex, classIndex, styleIndex

        var packageName: String? = null
        var splitName: String? = null
        var configForSplit: String? = null
        var isFeatureSplit = false
        var isSplitRequired = false
        var versionCodeLow = 0L
        var versionCodeMajor = 0L
        var versionName: String? = null

        val attrsBase = chunkStart + headerSize + attrStart
        for (i in 0 until attrCount) {
            val pos = attrsBase + i * attrSize
            if (pos + 20 > buf.limit()) break
            buf.position(pos)
            buf.int // ns
            val attrNameIdx = buf.int
            val rawValueIdx = buf.int
            buf.short // typedValue.size
            buf.get() // res0
            val valueType = buf.get().toInt() and 0xFF
            val valueData = buf.int

            val attrName = strings.getOrNull(attrNameIdx) ?: continue
            val strVal = when {
                valueType == TYPE_STRING -> strings.getOrNull(valueData)
                rawValueIdx >= 0 -> strings.getOrNull(rawValueIdx)
                else -> null
            }
            val intVal = valueData.toLong() and 0xFFFFFFFFL
            val boolVal = valueType == TYPE_INT_BOOLEAN && valueData != 0

            when (attrName) {
                "package" -> packageName = strVal
                "split" -> splitName = strVal
                "configForSplit" -> configForSplit = strVal?.takeIf { it.isNotEmpty() }
                "isFeatureSplit" -> isFeatureSplit = boolVal
                "isSplitRequired" -> isSplitRequired = boolVal
                "versionCode" -> if (valueType == TYPE_INT_DEC || valueType == TYPE_INT_HEX) {
                    versionCodeLow = intVal
                }
                "versionCodeMajor" -> if (valueType == TYPE_INT_DEC || valueType == TYPE_INT_HEX) {
                    versionCodeMajor = intVal
                }
                "versionName" -> versionName = strVal
            }
        }

        val fullVersionCode = (versionCodeMajor shl 32) or versionCodeLow
        return ManifestInfo(
            packageName = packageName,
            splitName = splitName,
            configForSplit = configForSplit,
            isFeatureSplit = isFeatureSplit,
            isSplitRequired = isSplitRequired,
            versionCode = fullVersionCode,
            versionName = versionName,
        )
    }
}
