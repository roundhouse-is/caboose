package app.caboose.agent

import android.content.Context
import app.caboose.data.AppDb
import app.caboose.data.Memory
import app.caboose.data.Prefs
import app.caboose.data.Settings
import app.caboose.mem.MemHub
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/** One-page summary of ordinary-chat memory shown behind Privacy and Settings (#484). */
data class MemorySummary(
    val aboutEnabled: Boolean,
    val aboutStateLabel: String,
    val aboutFactCount: Int,
    val aboutActiveCount: Int,
    val aboutTurnedDownCount: Int,
    val memEnabled: Boolean,
    val memSyncEnabled: Boolean,
    val memStateLabel: String,
    val pastChatsEnabled: Boolean,
    val pastChatsStateLabel: String,
    val tempChatIsolationNote: String = MemorySummaryDesk.TEMP_ISOLATION_NOTE,
    val resetScopeNote: String = MemorySummaryDesk.RESET_SCOPE_NOTE,
    val providerLimitNote: String = MemorySummaryDesk.PROVIDER_LIMIT_NOTE,
)

/** Outcome returned by the single Reset memory action for UI feedback. */
data class MemoryResetResult(
    val deletedCount: Int,
    val activeDeletedCount: Int,
    val turnedDownDeletedCount: Int,
    val aboutSetToNothing: Boolean,
    val memUntouched: Boolean,
    val chatsUntouched: Boolean,
    val providerLimitNote: String,
    val summary: MemorySummary,
)

/**
 * Computes the ordinary-chat memory summary and performs the single Reset memory action
 * (About me set to Nothing + delete all stored facts via [AboutDesk]).
 * Always operates on the saved database, never a temporary chat's in-memory database.
 */
class MemorySummaryDesk(
    private val savedDb: AppDb,
    private val prefs: Prefs,
    private val about: AboutDesk = AboutDesk(savedDb, { prefs.value }, save = { prefs.update(it) }),
) {
    constructor(ctx: Context) : this(AppDb.get(ctx), Prefs.get(ctx))

    suspend fun summary(): MemorySummary = compute(prefs.value, savedDb.dao().memoriesOnce())

    /**
     * Switches About me to Nothing and deletes all saved facts on this phone together.
     * Does not touch temporary chat data, ordinary chats in Chats, or external Nowledge Mem servers.
     */
    suspend fun reset(): MemoryResetResult = withContext(NonCancellable) {
        val all = savedDb.dao().memoriesOnce()
        val active = all.count { !it.never }
        val turnedDown = all.count { it.never }
        prefs.update { it.copy(aboutOff = true, aboutCount = false) }
        if (all.isNotEmpty()) about.delete(all)
        val after = compute(prefs.value, savedDb.dao().memoriesOnce())
        MemoryResetResult(
            deletedCount = all.size,
            activeDeletedCount = active,
            turnedDownDeletedCount = turnedDown,
            aboutSetToNothing = true,
            memUntouched = after.memEnabled,
            chatsUntouched = true,
            providerLimitNote = PROVIDER_LIMIT_NOTE,
            summary = after,
        )
    }

    companion object {
        const val TEMP_ISOLATION_NOTE = "Temporary chats ignore all items below."
        const val RESET_SCOPE_NOTE = "This does not delete chats in Chats or Nowledge Mem."
        const val PROVIDER_LIMIT_NOTE = "Resetting here clears this phone only. Earlier ordinary chats sent to your AI provider may still exist there."

        fun resetDetailLine(factCount: Int): String =
            "Sets About me to Nothing and deletes all $factCount saved ${if (factCount == 1) "fact" else "facts"} on this phone. $RESET_SCOPE_NOTE"

        fun compute(settings: Settings, memories: List<Memory>): MemorySummary {
            val activeCount = memories.count { !it.never }
            val turnedDownCount = memories.count { it.never }
            val aboutEnabled = !settings.aboutOff
            val aboutState = when {
                settings.aboutOff -> "Off"
                settings.aboutCount -> "Chats, trips and bills"
                else -> "Only what comes up in chats"
            }
            val memActive = MemHub.active(settings)
            val memSync = memActive && settings.memSync
            val memState = when {
                memActive && memSync -> "Reads & writes in ordinary chats only"
                memActive -> "Reads in ordinary chats only"
                else -> "Off"
            }
            val pastChatsEnabled = ToolLevels.level(settings, PastChats.NAME) != "off"
            val pastChatsState = if (pastChatsEnabled) "Finds ordinary chats only" else "Off"
            return MemorySummary(
                aboutEnabled = aboutEnabled,
                aboutStateLabel = aboutState,
                aboutFactCount = memories.size,
                aboutActiveCount = activeCount,
                aboutTurnedDownCount = turnedDownCount,
                memEnabled = memActive,
                memSyncEnabled = memSync,
                memStateLabel = memState,
                pastChatsEnabled = pastChatsEnabled,
                pastChatsStateLabel = pastChatsState,
            )
        }
    }
}
