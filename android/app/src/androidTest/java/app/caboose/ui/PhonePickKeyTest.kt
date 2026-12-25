package app.caboose.ui

import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.computer.PickUnlock
import app.caboose.data.AppLock
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

/** The key in the real Android Keystore, on a phone that gets a PIN for the test. */
class PhonePickKeyTest {
    private val run = InstrumentationRegistry.getInstrumentation(); private val ctx = run.targetContext; private val key = PhonePickKey(ctx)
    private fun shell(command: String) = run.uiAutomation.executeShellCommand(command).use { java.io.FileInputStream(it.fileDescriptor).readBytes().decodeToString() }
    private fun lock() { shell("locksettings set-pin 1379"); assumeTrue("this phone took no screen lock", AppLock.hasScreenLock(ctx)) }
    @After fun after() { shell("locksettings clear --old 1379"); PhonePickKey.keepOnly(emptySet()) }

    @Test fun eachComputerHasItsOwnUntilItGoes() = runBlocking {
        PhonePickKey.keepOnly(emptySet()); assertNull("without a screen lock", key.public("c-1"))
        lock()
        val one = key.public("c-1"); val two = key.public("c-2"); assertNotNull(one); assertNotNull(two); assertNotEquals(one, two)
        assertEquals(one, key.public("c-1"))
        PhonePickKey.keepOnly(setOf("c-2")); assertEquals(two, key.public("c-2")); assertNotEquals("it went with its computer", one, key.public("c-1"))
    }

    /** The computer takes each signature once, so the same file again needs other bytes. */
    @Test fun oneUnlockSignsManyTimesAndNeverTheSame() = runBlocking {
        lock(); var asked = 0
        val key = PhonePickKey(ctx, { asked++; shell("locksettings verify --old 1379"); true }, PickUnlock { android.os.SystemClock.elapsedRealtime() })
        assertNotNull(key.public("c-1")); assertNotNull(key.public("c-2")); val reads = app.caboose.computer.ComputerPageWords.noLock
        val all = List(20) { key.sign("the same", if (it % 2 == 0) "c-1" else "c-2", reads) }
        assertEquals(1, asked); assertFalse(all.contains(null)); assertEquals(20, all.toSet().size)
    }

    /** The screen lock takes the key along, and a new one makes a new key in place of a dead one. */
    @Test fun aKeyFromBeforeAnotherScreenLockIsMadeAnew() = runBlocking {
        lock(); val before = key.public("c-1"); assertNotNull(before)
        shell("locksettings clear --old 1379"); assertNull(key.public("c-1"))
        lock(); val now = key.public("c-1"); assertNotNull(now); assertNotEquals(before, now)
    }
}
