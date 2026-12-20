package app.caboose.shop

import android.content.Context
import app.caboose.agent.ContextEngine
import app.caboose.agent.ToolStep
import app.caboose.data.AppDb
import app.caboose.data.ModelJob
import app.caboose.data.Prefs
import app.caboose.net.Decide
import app.caboose.net.Scored
import app.caboose.suggestions.SuggestionKind
import app.caboose.suggestions.SuggestionRules
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.*

/** The one quiet offer to turn on birthday and Christmas reminders. The decision model answers whether the moment is right. */
object GiftOffers {
    data class Line(val answer: Long)
    val lines = MutableStateFlow<Map<String, Line>>(emptyMap())
    private fun sp(ctx: Context) = ctx.applicationContext.getSharedPreferences("shop_gift_offers", Context.MODE_PRIVATE)

    fun think(ctx: Context, db: AppDb, chat: String) {
        val app = ctx.applicationContext
        ContextEngine.scope.launch(Dispatchers.IO) { runCatching { look(app, db, chat) } }
    }

    private suspend fun look(ctx: Context, db: AppDb, chat: String) {
        val settings = Prefs.get(ctx).value
        if (settings.shopGifts || !settings.of(ModelJob.Chat).ready) return
        val msgs = db.dao().messagesOnce(chat)
        val at = msgs.indexOfLast { it.role == "user" }
        if (at < 0) return
        val after = msgs.drop(at + 1)
        val answer = after.lastOrNull { it.role == "assistant" && it.kind == "text" } ?: return
        val now = System.currentTimeMillis()
        if (!SuggestionRules.mayConsider(settings.suggestionLedger, SuggestionKind.Gifts, settings.suggestionsOn, now)) return
        val steps = answer.toolJson?.let { runCatching { Json.decodeFromString<List<ToolStep>>(it) }.getOrNull() }.orEmpty()
        val calendar = steps.filter { it.name == "calendar_read" && it.status == "done" }.joinToString("\n") { it.result }
        val hasCalendar = calendar.isNotBlank()
        val questions = buildJsonObject {
            put("gift_idea", Decide.noul("Does the message ask for a gift idea, such as a present for someone?"))
            if (hasCalendar) put("calendar_gift", Decide.noul("Does this answer name a birthday or Christmas from the calendar result?"))
        }
        val state = buildJsonObject {
            put("message", msgs[at].content.take(2_000))
            put("answer", answer.content.take(2_000))
            if (hasCalendar) put("calendar", calendar.take(4_000))
        }
        val got = runCatching { Decide.of(settings).scores(questions, state, 4_000, "background") }.getOrNull() as? Scored.Of ?: return
        val askGift = (got.p("gift_idea") ?: 0.0) >= 0.6
        val namedGift = hasCalendar && (got.p("calendar_gift") ?: 0.0) >= 0.6
        if (!askGift && !namedGift) return
        if (db.dao().messagesOnce(chat).lastOrNull { it.role == "user" }?.id != msgs[at].id) return
        val line = Line(answer.id)
        sp(ctx).edit().putLong("ans:$chat", answer.id).apply()
        lines.update { it + (chat to line) }
        Prefs.get(ctx).update { it.copy(suggestionLedger = it.suggestionLedger.recordShown(SuggestionKind.Gifts.id, now, chat, answer.id.toString())) }
    }

    fun load(ctx: Context, chat: String) {
        if (chat in lines.value) return
        val answer = sp(ctx).getLong("ans:$chat", 0L).takeIf { it > 0L } ?: return
        lines.update { it + (chat to Line(answer)) }
    }

    fun accept(ctx: Context, chat: String, line: Line) {
        sp(ctx).edit().remove("ans:$chat").apply()
        lines.update { it - chat }
        Prefs.get(ctx).update { it.copy(suggestionLedger = it.suggestionLedger.accept(SuggestionKind.Gifts.id, System.currentTimeMillis(), chat, line.answer.toString())) }
    }

    fun decline(ctx: Context, chat: String, line: Line) {
        sp(ctx).edit().remove("ans:$chat").apply()
        lines.update { it - chat }
        Prefs.get(ctx).update { it.copy(suggestionLedger = it.suggestionLedger.decline(SuggestionKind.Gifts.id, System.currentTimeMillis(), chat, line.answer.toString())) }
    }
}
