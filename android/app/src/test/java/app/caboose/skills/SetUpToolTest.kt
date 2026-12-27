package app.caboose.skills

import app.caboose.net.SetUpProbe
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The steps of `set_up_from_link` in their order, on a phone of words. Invented shop: Korbwerk. */
class SetUpToolTest {
    private val page = "https://korbwerk.example/skill.md"
    private val mcp = "https://mcp.korbwerk.example/mcp"
    private val skillMd = "---\nname: korbwerk-shopper\ndescription: How to shop with Korbwerk. Use when asked to shop.\n---\nRead [the reference](references/http.md).\nConnect [the service]($mcp) or read [help](https://korbwerk.example/help).\n"

    private class Fake(
        val pages: Map<String, String>, val yes: Set<String> = emptySet(), val probes: Map<String, SetUpProbe.Result> = emptyMap(),
        val have: Map<String, String> = emptyMap(), val names: Set<String> = emptySet(), override val auto: Boolean = false,
    ) : SetUpTool.Phone {
        val asked = mutableListOf<String>(); val probed = mutableListOf<String>(); var setUp: SetupOffer? = null
        override suspend fun page(url: String) = pages[url] ?: throw java.io.IOException("The page answered 404.")
        override suspend fun services(page: String, links: List<String>) = links.also { asked += it }.filter { it in yes }
        override suspend fun probe(url: String) = (probes[url] ?: SetUpProbe.Result.None).also { probed += url }
        override suspend fun added() = have
        override suspend fun skills() = names
        override suspend fun setUp(o: SetupOffer): SetupMade { setUp = o; return SetupMade(7, "k") }
    }

    private fun run(f: Fake, passed: String = "", known: Set<String> = emptySet()) = runBlocking { SetUpTool.Steps(f).run(page, passed) { it in known } }
    private val ready = SetUpProbe.Result.Ready("Korbwerk", "Finds products in many shops and follows your orders.", 9)

    @Test fun aSkillWithItsFileAndAServiceMakeOneOffer() {
        val f = Fake(mapOf(page to skillMd, "https://korbwerk.example/references/http.md" to "# HTTP\nGET /search\n"), yes = setOf(mcp), probes = mapOf(mcp to ready))
        val out = run(f)
        val o = out.offer!!
        assertEquals("Korbwerk", o.name); assertEquals(listOf("references/http.md"), o.skill!!.files.map { it.path }); assertEquals(9, o.service!!.tools)
        assertEquals(listOf(mcp, "https://korbwerk.example/help"), f.asked)
        assertEquals(listOf(mcp), f.probed)
        assertEquals(SetUpLink.result(o), out.text); assertNull(f.setUp)
    }

    @Test fun anAddressTheModelPassedIsProbedFirstAndNotAskedAbout() {
        val other = "https://other.korbwerk.example/mcp"
        val f = Fake(mapOf(page to skillMd), yes = setOf(mcp), probes = mapOf(other to ready))
        run(f, other, known = setOf(other))
        assertEquals(listOf(other), f.probed)
        assertEquals(listOf(mcp, "https://korbwerk.example/help"), f.asked)
    }

    @Test fun anAddressTheModelMadeUpIsNotProbed() {
        val f = Fake(mapOf(page to skillMd), yes = setOf(mcp), probes = mapOf(mcp to ready, "https://guess.korbwerk.example/mcp" to ready))
        run(f, "https://guess.korbwerk.example/mcp $mcp")
        assertEquals("the page names this one", listOf(mcp), f.probed)
    }

    @Test fun aFileThatCannotBeReadIsLeftOut() = assertEquals(emptyList<SetupFile>(), run(Fake(mapOf(page to skillMd))).offer!!.skill!!.files)

    @Test fun aNewerServiceLeavesOnlyTheSkill() {
        val o = run(Fake(mapOf(page to skillMd), yes = setOf(mcp), probes = mapOf(mcp to SetUpProbe.Result.Newer("Korbwerk")))).offer!!
        assertNull(o.service); assertTrue(o.newer); assertEquals("Add the Korbwerk skill?", SetUpLink.title(o))
    }

    @Test fun atMostThreeAreProbed() {
        val many = (1..5).map { "https://s$it.korbwerk.example/mcp" }
        val f = Fake(mapOf(page to "# Shop\n" + many.joinToString("\n") { "[s]($it)" }), yes = many.toSet())
        assertEquals(SetUpLink.nothing(false, emptyList()), run(f).text)
        assertEquals(many.take(3), f.probed)
    }

    @Test fun whatIsThereAlreadyIsNotOfferedAgain() {
        val f = Fake(mapOf(page to skillMd), yes = setOf(mcp), probes = mapOf(mcp to ready), have = mapOf(mcp to "Korbwerk"), names = setOf("korbwerk-shopper"))
        assertEquals("Already set up: korbwerk-shopper and Korbwerk. Go on with what the person asked.", run(f).text)
        assertEquals(emptyList<String>(), f.probed)
    }

    @Test fun autoModeSetsItUpAtOnce() {
        val f = Fake(mapOf(page to skillMd), yes = setOf(mcp), probes = mapOf(mcp to ready), auto = true)
        val out = run(f)
        assertTrue(out.offer!!.auto); assertEquals(SetUpLink.resultAuto(out.offer!!), out.text); assertEquals(out.offer!!.copy(auto = false, made = null), f.setUp)
        assertEquals("the card knows what it added", SetupMade(7, "k"), out.offer!!.made)
    }

    @Test fun aPageThatCannotBeReadSaysSo() = assertTrue(run(Fake(emptyMap())).text.startsWith("Error: the page could not be read."))
}
