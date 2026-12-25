package app.caboose.agent

import app.caboose.ui.Block
import app.caboose.ui.parseBlocks
import app.caboose.ui.parseInline
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The forms of `link-forms.json`, which the iPhone reads too: every way to write an address in a source with every way in an answer. */
class LinkFormsTest {
    private val v = Json.parseToJsonElement(javaClass.getResource("/link-forms.json")!!.readText()).jsonObject
    private val long = "x1y2".repeat(v.getValue("long").jsonPrimitive.int / 4)
    private fun list(k: String) = v.getValue(k).jsonArray.map { it.jsonPrimitive.content }
    private val addresses = v.getValue("addresses").jsonArray.map { it.jsonObject }.map { a -> (listOf(a.getValue("url")) + a["same"]?.jsonArray.orEmpty()).map { it.jsonPrimitive.content.replace("{long}", long) } }

    private fun form(f: String, url: String) = f.replace("{json}", url.replace("/", "\\/").replace("&", "\\u0026")).replace("{html}", url.replace("&amp;", "&").replace("&", "&amp;"))
        .replace("{bare}", url.substringAfter("://")).replace("{}", url)
    /** What the screen makes a link. */
    private fun links(text: String): List<String> = parseBlocks(text).flatMap { b -> when (b) {
        is Block.Para -> listOf(b.text); is Block.Bullet -> listOf(b.text); is Block.Quote -> listOf(b.text); is Block.Table -> b.cols + b.rows.flatten()
        is Block.Picture -> listOf("[${b.alt}](${b.src})"); else -> emptyList()
    } }.flatMap { parseInline(it) }.mapNotNull { it.url }.distinct()
    private fun known(text: String, from: FoundLinks.From) = FoundLinks.Known(FoundLinks.said(text, from))

    /** The answer [form] with each spelling of an address, by a source that has its first one. */
    private fun wrong(known: FoundLinks.Known, all: List<String>, form: String): List<String> = runBlocking { all.mapNotNull { url ->
        val got = links(AnswerLinks.of(form(form, url)) { known })
        if (got.isNotEmpty() && got.all { FoundLinks.key(it) == FoundLinks.key(all[0]) }) null else "$form, ${url.take(80)}: ${got.map { it.take(80) }}"
    } }

    @Test fun whatASourceGaveCountsInEveryForm() {
        val wrong = addresses.flatMap { all -> list("sources").flatMap { f -> all.flatMap { said -> val k = known(form(f, said), FoundLinks.From.PAGE); list("answers").flatMap { wrong(k, all, it) }.map { "source $f, $it" } } } }
        assertEquals("${wrong.size} of them", "", wrong.take(40).joinToString("\n"))
    }

    @Test fun whatAPersonWritesWithoutItsSchemeCountsToo() {
        val wrong = addresses.filter { "[" !in it[0].take(9) }.flatMap { all -> list("bare").flatMap { f -> val k = known(form(f, all[0]), FoundLinks.From.PERSON); list("answers").flatMap { wrong(k, all, it) }.map { "person $f, $it" } } }
        assertEquals("${wrong.size} of them", "", wrong.take(40).joinToString("\n"))
    }

    /** An answer that leaves the scheme out still means the address of a source. */
    @Test fun anAnswerWithoutTheSchemeIsALinkToo() {
        val wrong = addresses.filter { "[" !in it[0].take(9) }.flatMap { all -> val k = known("See ${all[0]}.", FoundLinks.From.PAGE); list("short").flatMap { wrong(k, all, it) } }
        assertEquals("${wrong.size} of them", "", wrong.take(40).joinToString("\n"))
        val k = known(addresses.joinToString("\n") { it[0] }, FoundLinks.From.PAGE)
        for (f in list("short")) for (url in list("invented")) runBlocking { assertEquals("$f, $url", emptyList<String>(), links(AnswerLinks.of(form(f, url)) { k })) }
    }

    @Test fun whatNothingGaveIsNoLinkInAnyForm() = runBlocking {
        val k = FoundLinks.Known(addresses.flatMap { FoundLinks.said("See ${it[0]}.", FoundLinks.From.PERSON) })
        val wrong = list("invented").flatMap { url -> list("answers").mapNotNull { f -> val t = AnswerLinks.of(form(f, url)) { k }; links(t).takeIf { it.isNotEmpty() }?.let { "$f, $url: $t" } } }
        assertEquals("", wrong.joinToString("\n"))
    }

    /** In pieces as a server sends them, and nothing that is out is taken back. */
    @Test fun writtenPieceByPieceItIsTheSame() = runBlocking {
        for (all in addresses) { val k = known("See ${all[0]}.", FoundLinks.From.PAGE); for (f in list("answers") + list("short")) for (url in all + "https://teehaus.example/invented") {
            val text = form(f, url) + " Then more."; val whole = AnswerLinks.of(text) { k }
            for (n in if (url.length > 500) listOf(97, 700) else listOf(1, 3, 11)) { val l = AnswerLinks { k }; assertEquals("$f, $n at a time", whole, text.chunked(n).map { l.add(it) }.joinToString("") + l.end()) }
        } }
    }

    @Test fun anAdvertisementIsNoSource() {
        for (u in list("ads")) { assertTrue(u, PageKinds.isAd(u)); assertNull(u, known("See $u", FoundLinks.From.PAGE).pick(u)) }
        for (a in addresses) assertTrue(a[0], !PageKinds.isAd(a[0]))
    }
}
