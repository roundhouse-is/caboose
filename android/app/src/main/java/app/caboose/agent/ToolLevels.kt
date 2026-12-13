package app.caboose.agent

import app.caboose.data.Settings

/** Per-tool levels for connected servers: auto | ask | off. Pure, so the rules can be tested. */
object ToolLevels {
    val levels = listOf("auto", "ask", "off")

    /** Server prefix plus tool name, within the 64 characters a tool name may have. */
    fun toolName(server: String, tool: String): String =
        "${server.lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_')}__$tool".take(64)

    /** A tool the user has not decided on asks. Auto is always the user's choice, never a default. */
    fun defaultPerm(serverPerm: String) = if (serverPerm == "off") "off" else "ask"

    fun level(s: Settings, name: String, serverPerm: String = "ask"): String =
        if (s.toolOn[name] == false) "off" else s.toolPerm[name] ?: defaultPerm(serverPerm)

    fun set(s: Settings, name: String, level: String): Settings = when (level) {
        "off" -> s.copy(toolOn = s.toolOn + (name to false))
        else -> s.copy(toolOn = s.toolOn + (name to true), toolPerm = s.toolPerm + (name to level))
    }

    fun setAll(s: Settings, names: List<String>, level: String): Settings = names.fold(s) { acc, n -> set(acc, n, level) }

    /** The level all of [names] share, or null when they differ or there are none. */
    fun uniform(s: Settings, names: List<String>, serverPerm: String = "ask"): String? =
        names.map { level(s, it, serverPerm) }.distinct().singleOrNull()

    fun next(level: String) = levels[(levels.indexOf(level) + 1) % levels.size]
}
