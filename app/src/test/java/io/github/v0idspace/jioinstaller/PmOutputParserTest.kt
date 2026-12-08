// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.v0idspace.jioinstaller

import io.github.v0idspace.jioinstaller.installer.PmOutputParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PmOutputParserTest {

    @Test
    fun parseSessionId_extractsBracketedId() {
        assertEquals(123456789, PmOutputParser.parseSessionId("Success: created install session [123456789]"))
        assertEquals(42, PmOutputParser.parseSessionId("42"))
        assertNull(PmOutputParser.parseSessionId("Error: failed to create session"))
    }

    @Test
    fun parseInstallResult_handlesSuccessAndFailures() {
        val ok = PmOutputParser.parseInstallResult("Success\n")
        assertTrue(ok.success)

        val abiErr = PmOutputParser.parseInstallResult(
            "Failure [INSTALL_FAILED_NO_MATCHING_ABIS: Failed to extract native libraries, res=-113]"
        )
        assertFalse(abiErr.success)
        assertTrue(abiErr.title.contains("32-bit", ignoreCase = true))

        val sigErr = PmOutputParser.parseInstallResult(
            "Failure [INSTALL_FAILED_UPDATE_INCOMPATIBLE: Package signatures do not match]"
        )
        assertFalse(sigErr.success)
        assertTrue(sigErr.title.contains("Signature mismatch", ignoreCase = true))
    }
}
