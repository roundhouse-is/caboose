package app.caboose.computer

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import androidx.test.core.app.ApplicationProvider
import app.caboose.DoorBuild
import kotlinx.serialization.json.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File

/** The unit tests run on debug builds, so what a release build leaves out is checked in its sources. */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class ComputerBuildTest {
    private val ctx get() = ApplicationProvider.getApplicationContext<Context>()
    private fun given(door: String?) = ComputerBuild.given(ctx, door)
    @After fun off() = ComputerBuild.given(ctx, "", "")

    @Test fun itIsOffUntilAnAddressIsGivenAndThenKept() {
        given(null); assertFalse(ComputerSwitch.on)
        given(" http://127.0.0.1:5185/ ")
        assertTrue(ComputerSwitch.on); assertEquals("http://127.0.0.1:5185", ComputerBuild.door)
        given(null); ComputerBuild.attach(ctx); assertTrue(ComputerSwitch.on)
        given(" "); ComputerBuild.attach(ctx); assertFalse(ComputerSwitch.on)
    }

    @Test fun onlyTheWordLineOpensLinesToRealComputers() {
        for (other in listOf("", "http://127.0.0.1:5185", "pretend")) { given(other); assertNull(other, ComputerBuild.real) }
        given("line"); val lines = ComputerBuild.real
        assertNotNull(lines); assertSame(lines, ComputerBuild.meeting); assertNull(ComputerBuild.standIn)
        given(null); assertSame("the lines of before", lines, ComputerBuild.real)
    }

    /** Android allows an app a hundred of them, and one stays until the app ends. */
    @Test fun theNetworkIsFollowedOnceHoweverOftenTheDoorIsNamed() {
        val net = shadowOf(ctx.getSystemService(ConnectivityManager::class.java))
        given("line"); val once = net.networkCallbacks.size
        given("line"); given(""); given("line"); ComputerBuild.attach(ctx)
        assertEquals(once, net.networkCallbacks.size)
    }

    /** Any app and any link can start the main page, but only adb the one that takes a door. */
    @Test fun onlyAdbNamesADoorOrACode() {
        fun started(name: String?) = Intent().apply { name?.let { setClassName(ctx, it) }; putExtra("computer_door", "http://192.0.2.9:80"); putExtra("computer_code", "a square") }
        for (other in listOf(null, "app.caboose.MainActivity", "app.caboose.DebugDoorX")) { DoorBuild.read(ctx, started(other)); assertFalse("$other", ComputerSwitch.on) }
        given("line"); DoorBuild.read(ctx, started("app.caboose.MainActivity")); assertEquals("line", ComputerBuild.door); assertNull(ComputerBuild.standIn)
        DoorBuild.read(ctx, started(DoorBuild.DOOR)); assertEquals("http://192.0.2.9:80", ComputerBuild.door)
    }

    /** The key of a real computer goes nowhere without its lock, whatever stands in the door. */
    @Test fun aPlainDoorNeverGetsTheKeyOfARealComputer() {
        val keys = Json.parseToJsonElement(javaClass.getResource("/computer/line.json")!!.readText()).jsonObject.getValue("plainKeys").jsonArray.map { it.jsonObject }
        given("http://127.0.0.1:5185")
        for (k in keys) assertEquals("$k", k.getValue("plain").jsonPrimitive.boolean, ComputerBuild.line("dev-1", k.getValue("key").jsonPrimitive.content) != null)
    }

    @Test fun aReleaseBuildUsesTheRealLineOnly() {
        fun kotlin(set: String) = File("src/$set").walk().filter { it.extension == "kt" }.toList()
        val release = File("src/release/java/app/caboose/computer/ComputerBuild.kt").readText()
        for (line in listOf(
            "const val TYPED_CODES = false",
            "val door: String? get() = \"line\"",
            "private val lines by lazy { RealLines(LineRules.model(Build.MANUFACTURER, Build.MODEL)) }",
            "val meeting: ComputerMeeting? get() = lines",
            "val real: RealLines? get() = lines",
            "val standIn: ComputerStandIn? get() = null",
            "val mobile: Boolean? get() = null",
            "val free: Long? get() = null",
            "val pickKey: PickKey? get() = null",
            "fun line(id: ComputerId, key: String): ComputerLine? = lines.line(id, key)",
            "fun attach(ctx: Context) { lines.follow(ctx) }",
            "fun read(ctx: Context, intent: Intent) {}",
        )) assertTrue(line, line in release)
        assertTrue(File("src/debug/java/app/caboose/computer/PlainLine.kt").isFile)
        val shipped = listOf("main", "release", "full", "play", "fullRelease").flatMap(::kotlin)
        assertTrue(shipped.size > 100)
        for (f in shipped) for (word in listOf("computer_door", "PlainLine", "plain/connect", "127.0.0.1:5185", "PretendComputers"))
            assertFalse("${f.path} names $word", word in f.readText())
        // Only release ComputerBuild makes RealLines, and only RealLines imports the Rust bindings directly.
        assertEquals(listOf("ComputerBuild.kt"), shipped.filter { "RealLines(" in it.readText().replace("class RealLines(", "") }.map { it.name })
        assertEquals(listOf("RealLines.kt"), shipped.filter { f -> f.readText().let { "import app.caboose.computer.line.PhoneLine" in it || "import app.caboose.computer.line.pair" in it } }.map { it.name })
        // Release carries JNA, all four line ABIs and the licence file.
        val build = File("build.gradle.kts").readLines().map { it.trim() }
        assertEquals(listOf("""implementation("net.java.dev.jna:jna:5.19.1@aar")"""), build.filter { "net.java.dev.jna" in it })
        assertEquals(2, build.count { "BuildLine::out" in it })
        assertTrue(build.any { it.startsWith("""val lineRelease = buildLine("lineRelease",""") && listOf("arm64-v8a", "armeabi-v7a", "x86", "x86_64").all { abi -> "\"$abi\"" in it } })
        assertTrue(build.any { it.startsWith("""androidComponents { onVariants(selector().withBuildType("release"))""") && "lineRelease" in it && "BuildLine::out" in it })
        assertTrue(build.any { it.startsWith("""androidComponents { onVariants(selector().withBuildType("debug"))""") && "lineDebug" in it && "BuildLine::out" in it })
        assertTrue(build.any { it.startsWith("""androidComponents { onVariants {""") && "copyLicences" in it && "CopyNews::out" in it })
        // The switch is the one place that asks for the address.
        assertEquals(listOf("ComputerSwitch.kt"), shipped.filter { "ComputerBuild.door" in it.readText() }.map { it.name })
    }
}
