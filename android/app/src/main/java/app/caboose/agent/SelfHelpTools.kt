package app.caboose.agent

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

/** The two tools. Their descriptions are fixed text: no state of the app is ever in the tool block. */
object SelfHelpTools {
    private fun JsonObject.text(k: String) = this[k]?.jsonPrimitive?.contentOrNull.orEmpty()

    val status = ToolDef(
        SelfHelp.STATUS_NAME, "app.status", SelfHelp.STATUS_DESCRIPTION, SelfHelp.statusSchema, "read", "auto", "Built in",
    ) { a, env ->
        val part = a.text("part").trim().lowercase()
        val st = SelfHelpApp.status(env.ctx, part) ?: return@ToolDef "Error: There is no part \"${part.take(30)}\". Parts: ${SelfHelp.PARTS.joinToString(", ")}."
        env.show(AgentEvent.SelfHelp(SelfHelp.encodeState(st)))
        SelfHelp.lines(st).joinToString("\n")
    }

    val change = ToolDef(
        SelfHelp.CHANGE_NAME, "app.change", SelfHelp.CHANGE_DESCRIPTION, SelfHelp.changeSchema, "local", "ask", "Built in",
    ) { a, env -> SelfHelpApp.change(env.ctx, a, env) }
}
