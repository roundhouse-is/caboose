package app.caboose.actions

import android.content.Context
import android.content.Intent
import app.caboose.agent.AgentEvent
import app.caboose.agent.Gates
import app.caboose.agent.OpenGate
import app.caboose.agent.ToolStep
import app.caboose.data.AppDb
import app.caboose.data.Automation
import app.caboose.data.AutomationRun
import app.caboose.data.Conversation
import app.caboose.data.Prefs
import app.caboose.folders.Folder
import app.caboose.folders.FolderEntry
import app.caboose.letters.Letter
import app.caboose.letters.LetterItem
import app.caboose.letters.LetterNote
import app.caboose.remind.PlainReminder
import app.caboose.widget.WidgetSync
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import java.time.LocalDate
import java.time.ZoneId

/** Debug builds only: seeds invented Your turn items from launch extra `seed_actions` (`demo` or `empty`). */
object ActionsBuild {
    private val seedChats = listOf("seed-laptop", "seed-run-morning", "seed-water")
    private val seedFolders = setOf("Car claim", "Flat on Elm Street", "Laptop repair")
    private val seedAutos = setOf("Morning mail", "Week ahead")

    fun read(ctx: Context, intent: Intent) {
        val mode = intent.getStringExtra("seed_actions")?.trim()?.lowercase() ?: return
        if (mode != "demo" && mode != "empty") return
        runBlocking(Dispatchers.IO) {
            clear(ctx)
            if (mode == "demo") seedDemo(ctx)
            ActionsStore.bump()
            runCatching { WidgetSync.render(ctx) }
        }
    }

    private suspend fun clear(ctx: Context) {
        val db = AppDb.get(ctx)
        val dao = db.dao()
        Gates.drop("seed-gate")
        LaterStore.clear(ctx)
        seedChats.forEach { id -> dao.deleteMessages(id); dao.deleteConversation(id) }
        db.folders().allOnce().filter { it.name in seedFolders }.forEach { db.folders().drop(it.id) }
        dao.automationsOnce().filter { it.name in seedAutos }.forEach { dao.deleteAutomation(it.id) }
        db.reminders().allOnce().filter { it.text == "Call the dentist" }.forEach { db.reminders().delete(it.id) }
    }

    private suspend fun seedDemo(ctx: Context) {
        Prefs.get(ctx).update { it.copy(onboarded = true) }
        val db = AppDb.get(ctx)
        val dao = db.dao()
        val now = System.currentTimeMillis()
        val zone = ZoneId.systemDefault()
        val today = LocalDate.now()

        dao.upsert(Conversation("seed-laptop", "Laptop repair", now, now))
        dao.upsert(Conversation("seed-run-morning", "Morning mail", now - 3_600_000L, now - 3_600_000L))
        dao.upsert(Conversation("seed-water", "Elm Water", now - 86_400_000L, now - 86_400_000L))

        val gateStep = ToolStep(id = "seed-step", name = "email_send", args = "{}", status = "waiting", risk = "phone")
        Gates.put(
            OpenGate(
                id = "seed-gate",
                chatId = "seed-laptop",
                chatTitle = "Laptop repair",
                isRun = false,
                temporary = false,
                at = now - 120_000L,
                gate = AgentEvent.Gate(
                    step = gateStep,
                    summary = "Send a mail to Kestrel Laptops?\nTo service@kestrel.example\nPlease collect the laptop on Monday 21 December.",
                    decide = CompletableDeferred(),
                    tool = "email_send",
                ),
            ),
        )

        val morningId = dao.insert(
            Automation(
                name = "Morning mail",
                prompt = "Summarize my morning mail",
                kind = "weekdays",
                hour = 7,
                minute = 30,
                enabled = true,
                lastRun = now - 3_600_000L,
                lastStatus = "open",
                lastResult = "Waiting for your OK",
            ),
        )
        db.runs().record(
            AutomationRun(
                automationId = morningId,
                at = now - 3_600_000L,
                status = "open",
                text = "Stopped for your OK",
                conversationId = "seed-run-morning",
            ),
        )
        dao.insert(
            Automation(
                name = "Week ahead",
                prompt = "Brief me on the week ahead",
                kind = "weekly:7",
                hour = 18,
                minute = 0,
                enabled = true,
            ),
        )

        val letter = Letter(
            sender = "Elm Water",
            date = "${today.minusDays(10)}",
            country = "DE",
            says = "Water bill due",
            items = listOf(
                LetterItem(
                    kind = LetterItem.DO,
                    words = "Pay the water bill, 64.20 EUR",
                    value = "${today.minusDays(2)}",
                    quote = "Please pay 64.20 EUR.",
                    label = "pay",
                ),
            ),
        )
        dao.insert(LetterNote(letter = letter, here = true).row("seed-water", now - 172_800_000L, null))

        val dentistAt = today.atTime(9, 0).atZone(zone).toInstant().toEpochMilli()
        db.reminders().insert(PlainReminder(text = "Call the dentist", at = dentistAt))

        val claimId = db.folders().insert(Folder(name = "Car claim", state = Folder.KEPT, createdAt = now - 86_400_000L))
        db.folders().insertEntries(
            listOf(
                FolderEntry(
                    folderId = claimId,
                    kind = "step",
                    words = "Send proof of income to Harbour Insurance",
                    who = "person",
                    due = "${today.plusDays(1)}",
                    quote = "Send proof of income.",
                    source = FolderEntry.SAID,
                    sourceId = -1L,
                    at = now - 86_400_000L,
                    fix = FolderEntry.MINE,
                    fixedAt = now - 86_400_000L,
                ),
            ),
        )

        val flatId = db.folders().insert(Folder(name = "Flat on Elm Street", state = Folder.KEPT, createdAt = now - 172_800_000L))
        db.folders().insertEntries(
            listOf(
                FolderEntry(
                    folderId = flatId,
                    kind = "step",
                    words = "E-sign the flat contract",
                    who = "person",
                    due = "${today.plusDays(14)}",
                    quote = "Please sign the contract.",
                    source = FolderEntry.SAID,
                    sourceId = -2L,
                    at = now - 172_800_000L,
                    fix = FolderEntry.MINE,
                    fixedAt = now - 172_800_000L,
                ),
            ),
        )

        val laptopId = db.folders().insert(Folder(name = "Laptop repair", state = Folder.KEPT, createdAt = now - 259_200_000L))
        db.folders().insertEntries(
            listOf(
                FolderEntry(
                    folderId = laptopId,
                    kind = "money",
                    words = "The workshop estimate",
                    value = "79.00 EUR",
                    quote = "79 EUR",
                    source = FolderEntry.SAID,
                    sourceId = -3L,
                    at = now - 259_200_000L,
                    fix = FolderEntry.MINE,
                    fixedAt = now - 259_200_000L,
                    was = "79.00 EUR",
                ),
                FolderEntry(
                    folderId = laptopId,
                    kind = "money",
                    words = "Repair quote",
                    value = "89.00 EUR",
                    quote = "The workshop says 89 EUR.",
                    source = FolderEntry.SAID,
                    sourceId = -4L,
                    at = now - 10_000L,
                    doubt = FolderEntry.ASKS,
                ),
            ),
        )
    }
}
