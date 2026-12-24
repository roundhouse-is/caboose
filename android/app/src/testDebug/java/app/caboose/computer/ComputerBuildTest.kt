package app.caboose.computer

import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** The unit tests run on debug builds, so what a release build leaves out is checked in its sources. */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class ComputerBuildTest {
    private val ctx get() = ApplicationProvider.getApplicationContext<Context>()
    private fun given(door: String?) = ComputerBuild.read(ctx, Intent().apply { door?.let { putExtra("computer_door", it) } })
    @After fun off() = given("")

    @Test fun itIsOffUntilAnAddressIsGivenAndThenKept() {
        given(null); assertFalse(ComputerSwitch.on)
        given(" http://127.0.0.1:5185/ ")
        assertTrue(ComputerSwitch.on); assertEquals("http://127.0.0.1:5185", ComputerBuild.door)
        given(null); ComputerBuild.attach(ctx); assertTrue(ComputerSwitch.on)
        given(" "); ComputerBuild.attach(ctx); assertFalse(ComputerSwitch.on)
    }

    @Test fun aReleaseBuildCannotSwitchItOn() {
        fun kotlin(set: String) = File("src/$set").walk().filter { it.extension == "kt" }.toList()
        val release = File("src/release/java/app/caboose/computer/ComputerBuild.kt").readText()
        assertTrue(release.contains("val door: String? get() = null"))
        assertTrue(File("src/debug/java/app/caboose/computer/PlainLine.kt").isFile)
        val shipped = listOf("main", "release", "full", "play", "fullRelease").flatMap(::kotlin)
        assertTrue(shipped.size > 100)
        for (f in shipped) for (word in listOf("computer_door", "PlainLine", "plain/connect", "127.0.0.1:5185"))
            assertFalse("${f.path} names $word", word in f.readText())
        // The switch is the one place that asks for the address.
        assertEquals(listOf("ComputerSwitch.kt"), shipped.filter { "ComputerBuild.door" in it.readText() }.map { it.name })
    }
}
