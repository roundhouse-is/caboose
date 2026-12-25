package app.caboose.notforme

import android.content.Context
import app.caboose.agent.SelfHelp
import app.caboose.agent.SelfHelpUndo
import app.caboose.agent.ToolEnv
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * The person says a place is not for them, or may be suggested again. It changes only what Caboose suggests, on this phone, and is
 * undone in one tap, so it asks nothing first: a receipt with Undo stands in the chat.
 */
object NotForMeTool {
    const val NAME = "not_for_me"
    const val LABEL = "not.for.me"
    const val DESCRIPTION = "The user says a place, business or person to go to is not for them (\"not Brenner, he is too far\"), or that it may be suggested again (again: yes). " +
        "It is then left out of searches and suggestions on this phone. Give its name and what you know of its address, web site and phone; reason only when the user gave one."
    private const val UNDO = "not_for_me"

    private fun JsonObject.s(k: String) = this[k]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()

    fun place(a: JsonObject) = NotForMe.Place(a.s("name"), a.s("address"), a.s("site"), a.s("phone"), a.s("reason"))

    fun again(a: JsonObject) = a.s("again").lowercase() in setOf("yes", "true", "1")

    suspend fun run(a: JsonObject, env: ToolEnv): String {
        // A wrong site would leave out somebody else.
        val again = again(a)
        val p = place(a).let { if (again || it.host.isEmpty() || app.caboose.agent.FoundLinks.inChat(env).site(NotForMe.host(it.host))) it else it.copy(host = "") }
        if (p.name.isBlank()) return "Error: give the name of the place."
        if (again) NotSuggestedStore.remove(env.ctx, p) else NotSuggestedStore.add(env.ctx, p)
        val target = buildJsonObject { put("name", p.name); put("address", p.address); put("site", p.host); put("phone", p.phone); put("reason", p.reason) }.toString()
        env.step { it.copy(decision = "once", undo = SelfHelp.encodeUndo(SelfHelpUndo(UNDO, target, if (again) "again" else "add"))) }
        val said = if (again) "It may be suggested again." else "It is left out of searches and suggestions on this phone from now on."
        return NotForMe.receipt(p, again) + "\n\n" + "$said A receipt with Undo is on the screen. Say so in one short sentence."
    }

    /** What the receipt says: the receipt part of the result. */
    fun receipt(result: String): String = result.substringBefore("\n\n").replace("\n", ", ").replaceFirst(", ", ": ")

    /** Takes back a call from its receipt. Null when [u] is not one of this tool's. */
    suspend fun undo(ctx: Context, u: SelfHelpUndo): String? {
        if (u.action != UNDO) return null
        val o = runCatching { kotlinx.serialization.json.Json.parseToJsonElement(u.target).jsonObject }.getOrNull() ?: return null
        val p = place(o)
        return if (u.old == "again") {
            NotSuggestedStore.add(ctx, p); NotForMe.note(p.name)
        } else {
            NotSuggestedStore.remove(ctx, p); NotForMe.againNote(p.name)
        }
    }
}
