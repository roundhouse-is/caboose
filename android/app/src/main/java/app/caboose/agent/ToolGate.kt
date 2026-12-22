package app.caboose.agent

import app.caboose.data.Settings
import app.caboose.net.ToolCall

/** The stricter setting of a tool and the one whose call the app swapped for it. */
internal object ToolGate {
    private fun level(s: Settings, d: ToolDef) = s.toolPerm[d.name] ?: d.defaultPerm

    fun asks(s: Settings, def: ToolDef, c: ToolCall, doubt: Boolean): Boolean {
        if (doubt) return true
        if (level(s, def) == "ask") return true
        val guard = c.guardTool?.let { n -> Builtins.all.firstOrNull { it.name == n } } ?: return false
        return level(s, guard) == "ask"
    }

    /** The tool whose setting made this call ask, for "Always for this tool". */
    fun asking(s: Settings, def: ToolDef, c: ToolCall): String {
        val guard = c.guardTool?.let { n -> Builtins.all.firstOrNull { it.name == n } } ?: return def.name
        return if (level(s, guard) == "ask" && level(s, def) != "ask") guard.name else def.name
    }

    /** The tools that "Always" saves for this call: each whose setting asked, else the called tool. */
    fun saves(s: Settings, def: ToolDef, c: ToolCall): List<String> {
        val guard = c.guardTool?.let { n -> Builtins.all.firstOrNull { it.name == n } }
        val out = mutableListOf<String>()
        if (level(s, def) == "ask") out += def.name
        if (guard != null && guard.name != def.name && level(s, guard) == "ask") out += guard.name
        if (out.isEmpty()) out += def.name
        return out
    }
}
