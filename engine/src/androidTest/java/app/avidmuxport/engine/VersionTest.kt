// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport.engine

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VersionTest {
    @Test
    fun nativeLibrariesLoadAndReportVersion() {
        val v = Engine.version()
        println(v)
        assertTrue(v, v.startsWith("FFmpeg 9.1"))
        assertTrue(v, "GPL version 3 or later" in v)
        assertFalse(v, "MISSING" in v)
    }
}
