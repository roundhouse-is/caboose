package app.caboose.calendar

import android.content.Context
import android.content.Intent
import app.caboose.agent.Catalog
import app.caboose.agent.ListState
import app.caboose.agent.SavedList
import app.caboose.net.RhModel
import app.caboose.data.AppDb
import app.caboose.data.Automation
import app.caboose.data.AutomationRun
import app.caboose.data.ModelServer
import app.caboose.data.Prefs
import app.caboose.mail.AccountKind
import app.caboose.mail.MailAccount
import app.caboose.mail.MailHub
import app.caboose.mail.MailState
import app.caboose.surfaces.RunTools
import app.caboose.ui.GatewayLink
import app.caboose.ui.Link
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking

/** Debug-only fixtures for visual inspection and screenshots of CalDAV calendars and a Proton link. */
object CalendarSeed {
    /** True while a seeded run is on screen, so a background mail check does not replace the fixture. */
    @Volatile var active = false
    @Volatile var accountId: String = ""

    fun read(ctx: Context, intent: Intent) {
        val mode = intent.getStringExtra("seed_calendars")?.trim()?.lowercase() ?: return
        if (mode !in setOf("demo", "ask", "ask-stored")) return
        active = true
        val theme = intent.getStringExtra("seed_calendar_theme")?.trim()?.lowercase()
        runBlocking(Dispatchers.IO) {
            val now = System.currentTimeMillis()
            Prefs.get(ctx).update { s ->
                val base = if (s.servers.isEmpty()) s.at("http://127.0.0.1:1/", "k") else s
                base.copy(
                    onboarded = true,
                    theme = theme ?: base.theme,
                    searchBy = "",
                    memOn = false,
                    memUrl = "",
                    memKey = "",
                    memSpaceName = "",
                )
            }
            Catalog.put(
                ModelServer.FIRST,
                SavedList(listOf(RhModel("model-1", "text", "model-1", alias = false, tools = true)), state = ListState.Full),
                keep = false,
            )
            GatewayLink.set(ModelServer.FIRST, Link.Ok, "1 model")
            val mails = MailHub.accounts(ctx)
            mails.all.toList().forEach { mails.remove(it.id) }
            val core = mails.save(
                MailAccount(
                    kind = AccountKind.imap_password,
                    address = "alex@example.com",
                    imapHost = "imap.example.com",
                    smtpHost = "smtp.example.com",
                    secret = "app-password",
                    provider = "Fastmail",
                ),
                target = "",
                now = now,
            )
            core.setState(MailState.Connected, now)
            core.store.update {
                it.copy(
                    read = true,
                    watch = false,
                    send = false,
                    inbox = 3,
                    checkedAt = now,
                    caldavCalendars = if (mode == "ask") emptyList() else listOf(
                        RemoteCalendar("work", "Work", "https://caldav.example.test/calendars/alex/work/", writable = true, account = "alex@example.com"),
                        RemoteCalendar("family", "Family", "https://caldav.example.test/calendars/alex/family/", writable = false, account = "alex@example.com"),
                    ),
                    calendarYes = if (mode == "demo") setOf("caldav.example.test") else emptySet(),
                    calendarNo = emptySet(),
                    calendarAsk = if (mode == "ask") "calendar.example.org" else "",
                    calendarState = if (mode == "ask") "ask" else "found",
                    calendarNote = "",
                )
            }
            accountId = core.id
            val links = ProtonLinks.of(ctx)
            links.all().forEach { links.remove(it.id) }
            links.add("Family", "https://calendar.proton.me/share/invented-link", now)
            val db = AppDb.get(ctx)
            val dao = db.dao()
            val old = dao.automationsOnce().filter { it.name == "What is on today?" }
            old.forEach { dao.deleteAutomation(it.id) }
            val raw = "Mon 19 Oct 2026:\n- 09:00 to 09:30: Standup, at Room 2 [Work] {id: standup@example.test}"
            val prompt = "Tell me what is on my calendar today."
            val id = dao.insert(
                Automation(
                    name = "What is on today?",
                    prompt = prompt,
                    kind = "daily",
                    hour = 7,
                    minute = 30,
                    enabled = true,
                    lastRun = now - 3_600_000L,
                    lastStatus = "ok",
                    lastResult = raw,
                ),
            )
            RunTools.get(ctx).set(id, prompt, setOf(CalendarRead.NAME))
            db.runs().insert(AutomationRun(automationId = id, at = now - 3_600_000L, status = "ok", text = raw))
        }
    }
}
