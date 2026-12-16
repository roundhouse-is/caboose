package app.caboose.audio

import org.junit.Assert.*
import org.junit.Test
import java.io.File

/** The unit tests run on debug builds, so what a release build leaves out is checked in its sources. */
class MicBuildTest {
    private fun kotlin(set: String) = File("src/$set/java").walk().filter { it.extension == "kt" }.toList()

    @Test fun aReleaseBuildHearsOnlyTheMicrophone() {
        val release = File("src/release/java/app/caboose/audio/MicBuild.kt").readText()
        assertTrue(release.contains("fun open(rate: Int): MicIn? = null"))
        assertTrue(File("src/debug/java/app/caboose/audio/WavMic.kt").isFile)
        (kotlin("main") + kotlin("release")).forEach { f ->
            val text = f.readText()
            assertFalse("${f.path} names the recorded sound", "WavMic" in text || "mic_wav" in text || "MicClock" in text)
        }
    }
}
