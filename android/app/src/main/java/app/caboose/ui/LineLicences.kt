package app.caboose.ui

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.caboose.computer.ComputerSwitch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Whose work the line to a computer is made of, from `line/LICENCES.txt`, which is made from its lock file. The iPhone app reads it by the same rules. */
object LineLicences {
    const val SECTION = "Connecting to a computer"
    const val TITLE = "Packages and licences"
    private const val MADE_OF = "This part is built on Tendril, Apache 2.0, and on more open source packages."
    val words get() = if (ComputerSwitch.on) MADE_OF else "$MADE_OF This version does not use it yet."

    /** One licence text and the packages that come with it, each with its version and address. */
    data class Part(val licence: String, val packages: List<String>, val text: List<String>)
    data class All(val about: List<String>, val parts: List<Part>)

    fun read(text: String): All {
        val pieces = text.split("\n==========\n").map { p -> p.split(Regex("\n\\s*\n")).filter { it.isNotBlank() } }
        // The lines of a licence are cut for a wide page.
        fun flows(s: String) = s.trim().split(Regex("\\s+")).joinToString(" ")
        return All(pieces.first().map(::flows), pieces.drop(1).filter { it.size > 2 }.map { p -> Part(p[0].trim(), p[1].trim().lines(), p.drop(2).map(::flows)) })
    }

    fun of(ctx: Context): All = read(ctx.assets.open("LICENCES.txt").use { it.reader().readText() })
}

/** What Settings, About says about the line, and the way to all of its packages. */
@Composable
internal fun LineCredits() {
    var open by remember { mutableStateOf(false) }
    Section(LineLicences.SECTION, modifier = Modifier.padding(top = 14.dp))
    Text(LineLicences.words, style = T.small, color = C.text2)
    TextAction(LineLicences.TITLE) { open = true }
    if (open) FullScreenDialog(C.bg, { open = false }) {
        Column(Modifier.fillMaxSize().background(C.bg).safeDrawingPadding()) {
            ScreenBar(LineLicences.TITLE, calm = true, leading = { IconBtn(Ic.Back, "Back", onClick = { open = false }) })
            LineLicencesList()
        }
    }
}

@Composable
private fun LineLicencesList() {
    val ctx = LocalContext.current
    val all by produceState<LineLicences.All?>(null) { value = withContext(Dispatchers.IO) { LineLicences.of(ctx) } }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp)) {
        val here = all ?: return@LazyColumn
        items(here.about.size) { Text(here.about[it], style = T.body, color = C.text, modifier = Modifier.padding(top = 12.dp)) }
        here.parts.forEach { part ->
            item { Column(Modifier.padding(top = 20.dp)) { Rule(); Text(part.licence, style = T.bold, color = C.text, modifier = Modifier.padding(top = 16.dp).semantics { heading() }) } }
            items(part.packages.size) { Text(part.packages[it], style = T.small, color = C.text, modifier = Modifier.padding(top = 6.dp)) }
            items(part.text.size) { Text(part.text[it], style = T.small, color = C.text2, modifier = Modifier.padding(top = 12.dp)) }
        }
    }
}
