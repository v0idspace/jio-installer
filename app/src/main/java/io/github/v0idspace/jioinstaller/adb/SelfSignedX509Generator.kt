// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.v0idspace.jioinstaller.adb

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.nio.charset.StandardCharsets
import java.security.KeyPair
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Minimal pure-JDK DER X.509 v3 self-signed certificate generator for ADB RSA keys,
 * avoiding heavy bcpkix / BouncyCastleProvider dependencies.
 */
internal object SelfSignedX509Generator {

    // 1.2.840.113549.1.1.11 (sha256WithRSAEncryption) + NULL parameters
    private val SHA256_WITH_RSA_ALG_ID = byteArrayOf(
        0x30, 0x0D,
        0x06, 0x09, 0x2A, 0x86.toByte(), 0x48, 0x86.toByte(), 0xF7.toByte(), 0x0D, 0x01, 0x01, 0x0B,
        0x05, 0x00,
    )

    // 2.5.4.3 (id-at-commonName)
    private val OID_COMMON_NAME = byteArrayOf(0x06, 0x03, 0x55, 0x04, 0x03)

    fun generate(
        keyPair: KeyPair,
        commonName: String,
        serialNumber: BigInteger,
        notBefore: Date,
        notAfter: Date,
    ): X509Certificate {
        val positiveSerial = serialNumber.abs().max(BigInteger.ONE).toByteArray()
        val nameDer = encodeCommonName(commonName)
        val validityDer = derSequence(encodeAsn1Time(notBefore), encodeAsn1Time(notAfter))
        val versionDer = derExplicit(0, derInteger(byteArrayOf(0x02))) // v3 = 2

        val tbsCertificate = derSequence(
            versionDer,
            derInteger(positiveSerial),
            SHA256_WITH_RSA_ALG_ID,
            nameDer,
            validityDer,
            nameDer,
            keyPair.public.encoded,
        )

        val signatureBytes = Signature.getInstance("SHA256withRSA").run {
            initSign(keyPair.private)
            update(tbsCertificate)
            sign()
        }

        val bitStringSig = ByteArray(signatureBytes.size + 1).apply {
            this[0] = 0x00 // 0 unused bits
            System.arraycopy(signatureBytes, 0, this, 1, signatureBytes.size)
        }

        val certDer = derSequence(
            tbsCertificate,
            SHA256_WITH_RSA_ALG_ID,
            derTag(0x03, bitStringSig),
        )

        val factory = CertificateFactory.getInstance("X.509")
        return factory.generateCertificate(ByteArrayInputStream(certDer)) as X509Certificate
    }

    private fun encodeCommonName(cn: String): ByteArray {
        val rdn = derSequence(OID_COMMON_NAME, derTag(0x0C, cn.toByteArray(StandardCharsets.UTF_8)))
        return derSequence(derTag(0x31, rdn))
    }

    private fun encodeAsn1Time(date: Date): ByteArray {
        val utc = TimeZone.getTimeZone("UTC")
        val cal = Calendar.getInstance(utc, Locale.US).apply { time = date }
        val year = cal.get(Calendar.YEAR)
        return if (year in 1950..2049) {
            val fmt = SimpleDateFormat("yyMMddHHmmss'Z'", Locale.US).apply { timeZone = utc }
            derTag(0x17, fmt.format(date).toByteArray(StandardCharsets.US_ASCII))
        } else {
            val fmt = SimpleDateFormat("yyyyMMddHHmmss'Z'", Locale.US).apply { timeZone = utc }
            derTag(0x18, fmt.format(date).toByteArray(StandardCharsets.US_ASCII))
        }
    }

    private fun derInteger(bytes: ByteArray): ByteArray {
        val needsZeroPrefix = bytes.isEmpty() || (bytes[0].toInt() and 0x80) != 0
        val payload = if (needsZeroPrefix) byteArrayOf(0x00) + bytes else bytes
        return derTag(0x02, payload)
    }

    private fun derExplicit(tagNumber: Int, inner: ByteArray): ByteArray =
        derTag(0xA0 or tagNumber, inner)

    private fun derSequence(vararg elements: ByteArray): ByteArray {
        val total = elements.sumOf { it.size }
        val out = ByteArrayOutputStream(total)
        for (el in elements) out.write(el)
        return derTag(0x30, out.toByteArray())
    }

    private fun derTag(tag: Int, content: ByteArray): ByteArray {
        val len = content.size
        val lenBytes = when {
            len < 128 -> byteArrayOf(len.toByte())
            len <= 0xFF -> byteArrayOf(0x81.toByte(), len.toByte())
            len <= 0xFFFF -> byteArrayOf(0x82.toByte(), (len shr 8).toByte(), len.toByte())
            else -> byteArrayOf(
                0x83.toByte(),
                (len shr 16).toByte(),
                (len shr 8).toByte(),
                len.toByte(),
            )
        }
        return ByteArray(1 + lenBytes.size + len).apply {
            this[0] = tag.toByte()
            System.arraycopy(lenBytes, 0, this, 1, lenBytes.size)
            System.arraycopy(content, 0, this, 1 + lenBytes.size, len)
        }
    }
}
