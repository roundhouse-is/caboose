package app.caboose.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The iPhone app has the same test. */
class LineLicencesTest {
    @Test fun theListIsReadInParts() {
        val text = "What it\nis.\n\nMore.\n\n==========\n\nMIT License\n\none 1.0.0, https://one.example\ntwo 2.0.0\n\n   Anybody may\n   use it.\n\nNo warranty.\n\n==========\n\nISC License\n\nthree 3.0.0\n\nUse it.\n"
        val all = LineLicences.read(text)
        assertEquals(listOf("What it is.", "More."), all.about)
        assertEquals(listOf(
            LineLicences.Part("MIT License", listOf("one 1.0.0, https://one.example", "two 2.0.0"), listOf("Anybody may use it.", "No warranty.")),
            LineLicences.Part("ISC License", listOf("three 3.0.0"), listOf("Use it.")),
        ), all.parts)
    }

    @Test fun theFileInTheAppNamesWhatTheLineIsMadeOf() {
        val all = LineLicences.read(File("../../line/LICENCES.txt").readText())
        val packages = all.parts.flatMap { it.packages }
        for (name in listOf("tendril-core", "tendril-runtime", "yamux", "ring", "uniffi", "hyper", "tokio")) assertTrue(name, packages.any { it.startsWith("$name ") })
        assertTrue(all.about.any { "jna" in it } && all.parts.all { it.licence.isNotEmpty() && it.packages.isNotEmpty() && it.text.isNotEmpty() })
        assertTrue(packages.filterNot { Regex("[A-Za-z0-9_-]+ [0-9]+\\.[0-9]+\\S*(, https?://\\S+)?").matches(it) }.toString(), packages.all { Regex("[A-Za-z0-9_-]+ [0-9]+\\.[0-9]+\\S*(, https?://\\S+)?").matches(it) })
    }
}
