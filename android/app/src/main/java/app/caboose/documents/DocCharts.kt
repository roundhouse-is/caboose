package app.caboose.documents

import app.caboose.agent.UiShow
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** A chart in a document is a block of code with the data of a chart card. It goes through the checks of that card. */
object DocCharts {
    /** Null when [text] is no chart: then it is shown as it is written. */
    fun of(lang: String, text: String): UiShow.Chart? {
        val named = lang.equals("chart", true)
        if (!named && (!lang.equals("json", true) || "\"series\"" !in text)) return null
        val o = (UiShow.parseArgs(text) as? UiShow.Args.Ok)?.o ?: return null
        return (UiShow.check(JsonObject(o + ("type" to JsonPrimitive("chart"))), UiShow.Trust.None) as? UiShow.Checked.Valid)?.card as? UiShow.Chart
    }
}
