package app.caboose.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ThemeTest {
    @Test fun theAppLookWinsOverThePhoneLook() {
        assertTrue(appDark("dark", systemDark = false))
        assertFalse(appDark("light", systemDark = true))
        assertTrue(appDark("system", systemDark = true))
        assertFalse(appDark("system", systemDark = false))
    }
}
