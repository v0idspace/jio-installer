// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.v0idspace.jioinstaller.adb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigInteger
import java.security.KeyPairGenerator
import java.util.Date

class SelfSignedX509GeneratorTest {

    @Test
    fun generatesValidVerifiableSelfSignedCertificate() {
        val kpg = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }
        val kp = kpg.generateKeyPair()
        val now = System.currentTimeMillis()
        val serial = BigInteger("1234567890123456789")

        val cert = SelfSignedX509Generator.generate(
            keyPair = kp,
            commonName = "JioInstaller",
            serialNumber = serial,
            notBefore = Date(now - 60_000L),
            notAfter = Date(now + 3650L * 86_400_000L),
        )

        cert.verify(kp.public)
        cert.checkValidity(Date(now))
        assertEquals(serial, cert.serialNumber)
        assertTrue(cert.subjectX500Principal.name.contains("CN=JioInstaller"))
        assertEquals(cert.issuerX500Principal, cert.subjectX500Principal)
    }
}
