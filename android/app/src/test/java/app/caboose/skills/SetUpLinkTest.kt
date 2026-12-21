package app.caboose.skills

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The rules of `set-up-from-link.json`, which the iPhone runs too. */
class SetUpLinkTest {
    private val v = Json.parseToJsonElement(javaClass.getResource("/set-up-from-link.json")!!.readText()).jsonObject
    private fun JsonObject.s(k: String) = this[k]!!.jsonPrimitive.content
    private fun JsonObject.n(k: String) = (this[k] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull
    private fun list(k: String) = v[k]!!.jsonArray.map { it.jsonObject }

    private fun offer(o: JsonObject) = SetupOffer(
        page = "https://korbwerk.example/skill.md", name = o.s("name"), newer = o["newer"]!!.jsonPrimitive.boolean,
        skill = (o["skill"] as? JsonObject)?.let { SetupSkill(it.s("name"), it.s("description")) },
        service = (o["service"] as? JsonObject)?.let { SetupService(it.s("name"), it.s("url"), it.s("about"), it["tools"]!!.jsonPrimitive.int, it["signIn"]!!.jsonPrimitive.boolean) },
    )

    @Test fun aSkillPageIsFoundByItsFrontmatter() = list("skills").forEach { c -> assertEquals(c.s("case"), c.n("name"), SetUpLink.skillName(c.s("text"))) }

    @Test fun filesInTheFolderAndServiceLinks() = list("pages").forEach { c ->
        val files = c["files"]!!.jsonArray.map { it.jsonObject.let { f -> LinkedFile(f.s("path"), f.s("url")) } }
        assertEquals(c.s("case"), files, SetUpLink.files(c.s("page"), c.s("text")))
        assertEquals(c.s("case"), c["links"]!!.jsonArray.map { it.jsonPrimitive.content }, SetUpLink.links(c.s("page"), c.s("text")))
    }

    @Test fun aServiceIsNamed() = list("names").forEach { c -> assertEquals(c.toString(), c.s("expect"), SetUpLink.nameOf(c.s("title"), c.s("name"), c.s("url"))) }

    @Test fun aServiceGetsOneLine() = list("abouts").forEach { c -> assertEquals(c.toString(), c.s("expect"), SetUpLink.about(c.s("description"), c.s("instructions"))) }

    @Test fun theCardSaysWhatThePageOffers() = list("cards").forEach { c ->
        val o = offer(c["offer"]!!.jsonObject); val k = c.s("case")
        assertEquals(k, c.s("title"), SetUpLink.title(o))
        assertEquals(k, c.s("note"), SetUpLink.note(o))
        assertEquals(k, c.s("button"), SetUpLink.button(o))
        assertEquals(k, c.n("serviceLine"), o.service?.let(SetUpLink::serviceLine))
        assertEquals(k, c.n("skillLine"), o.skill?.let { SetUpLink.skillLine(it) })
        assertEquals(k, c.n("skillLineLarge"), o.skill?.let { SetUpLink.skillLine(it, large = true) })
        assertEquals(k, c.n("serviceDone"), o.service?.let(SetUpLink::serviceDone))
        assertEquals(k, c.n("serviceDoneLine"), o.service?.let { SetUpLink.serviceDoneLine(it, auto = false) })
        assertEquals(k, c.n("serviceDoneLineAuto"), o.service?.let { SetUpLink.serviceDoneLine(it, auto = true) })
        assertEquals(k, c.n("skillDone"), o.skill?.let { SetUpLink.skillDone(it) })
        assertEquals(k, c.n("skillDoneLine"), o.skill?.let { SetUpLink.SKILL_DONE_LINE })
        assertEquals(k, c.s("result"), SetUpLink.result(o))
        assertEquals(k, c.s("resultAuto"), SetUpLink.resultAuto(o))
    }

    @Test fun nothingToSetUpSaysWhy() = list("nothing").forEach { c ->
        assertEquals(c.s("case"), c.s("result"), SetUpLink.nothing(c["newer"]!!.jsonPrimitive.boolean, c["already"]!!.jsonArray.map { it.jsonPrimitive.content }))
    }

    @Test fun theCardStateComesFromWhatIsStored() = list("states").forEach { c ->
        fun b(k: String) = c[k]!!.jsonPrimitive.boolean
        assertEquals(c.s("case"), c.s("expect"), SetUpLink.state(b("service"), b("skill"), b("serviceAdded"), b("skillSaved"), b("dismissed")).name.lowercase())
    }

    @Test fun thePageLineIsFixed() = assertEquals(v.s("pageLine"), SetUpLink.PAGE_LINE)

    @Test fun aPageOutsideTheWebHasNoLinks() { assertEquals(emptyList<LinkedFile>(), SetUpLink.files("file:///x/SKILL.md", "[a](b.md)")); assertNull(SetUpLink.skillName("")) }
}
