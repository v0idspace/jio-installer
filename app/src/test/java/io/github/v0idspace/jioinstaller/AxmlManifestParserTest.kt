// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.v0idspace.jioinstaller

import io.github.v0idspace.jioinstaller.apk.AxmlManifestParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets

class AxmlManifestParserTest {

    @Test
    fun parse_readsPackageVersionAndSplitAttributes() {
        val axml = buildMinimalAxml(
            strings = listOf("manifest", "package", "split", "versionCode", "versionName", "com.demo.app", "config.armeabi_v7a", "2.1.0"),
            attrs = listOf(
                AttrSpec(nameIdx = 1, rawIdx = 5, type = 0x03, data = 5), // package
                AttrSpec(nameIdx = 2, rawIdx = 6, type = 0x03, data = 6), // split
                AttrSpec(nameIdx = 3, rawIdx = -1, type = 0x10, data = 42), // versionCode
                AttrSpec(nameIdx = 4, rawIdx = 7, type = 0x03, data = 7), // versionName
            ),
        )
        val parsed = AxmlManifestParser.parse(axml)
        assertEquals("com.demo.app", parsed.packageName)
        assertEquals("config.armeabi_v7a", parsed.splitName)
        assertEquals(42L, parsed.versionCode)
        assertEquals("2.1.0", parsed.versionName)
        assertNull(parsed.configForSplit)
    }

    private data class AttrSpec(val nameIdx: Int, val rawIdx: Int, val type: Int, val data: Int)

    private fun buildMinimalAxml(strings: List<String>, attrs: List<AttrSpec>): ByteArray {
        val strPoolBody = ByteArrayOutputStream()
        val offsets = IntArray(strings.size)
        val dataBytes = ByteArrayOutputStream()
        for ((i, s) in strings.withIndex()) {
            offsets[i] = dataBytes.size()
            val utf8 = s.toByteArray(StandardCharsets.UTF_8)
            dataBytes.write(s.length)
            dataBytes.write(utf8.size)
            dataBytes.write(utf8)
            dataBytes.write(0)
        }
        while (dataBytes.size() % 4 != 0) dataBytes.write(0)

        val spHeaderSize = 28
        val stringsStart = spHeaderSize + strings.size * 4
        val spChunkSize = stringsStart + dataBytes.size()
        val spBuf = ByteBuffer.allocate(spChunkSize).order(ByteOrder.LITTLE_ENDIAN)
        spBuf.putShort(0x0001).putShort(spHeaderSize.toShort()).putInt(spChunkSize)
        spBuf.putInt(strings.size).putInt(0).putInt(1 shl 8).putInt(stringsStart).putInt(0)
        offsets.forEach { spBuf.putInt(it) }
        spBuf.put(dataBytes.toByteArray())

        val elemHeaderSize = 16
        val attrStart = 20
        val attrSize = 20
        val elemChunkSize = elemHeaderSize + attrStart + attrs.size * attrSize
        val elBuf = ByteBuffer.allocate(elemChunkSize).order(ByteOrder.LITTLE_ENDIAN)
        elBuf.putShort(0x0102).putShort(elemHeaderSize.toShort()).putInt(elemChunkSize)
        elBuf.putInt(0).putInt(0) // lineNumber, comment
        elBuf.putInt(-1).putInt(0) // ns, name="manifest" (idx 0)
        elBuf.putShort(attrStart.toShort()).putShort(attrSize.toShort())
        elBuf.putShort(attrs.size.toShort()).putShort(0).putShort(0).putShort(0)
        for (a in attrs) {
            elBuf.putInt(-1).putInt(a.nameIdx).putInt(a.rawIdx)
            elBuf.putShort(8).put(0).put(a.type.toByte()).putInt(a.data)
        }

        val totalSize = 8 + spChunkSize + elemChunkSize
        val out = ByteBuffer.allocate(totalSize).order(ByteOrder.LITTLE_ENDIAN)
        out.putShort(0x0003).putShort(8).putInt(totalSize)
        out.put(spBuf.array())
        out.put(elBuf.array())
        return out.array()
    }
}
