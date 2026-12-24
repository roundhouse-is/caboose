package app.caboose.connections

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import app.caboose.data.keyWords
import app.caboose.data.searchWords
import app.caboose.data.memWords
import app.caboose.agent.Caps
import app.caboose.agent.SavedList
import app.caboose.agent.SearchKind
import app.caboose.agent.SearchStatus
import app.caboose.calendar.CalendarAccess
import app.caboose.data.McpServer
import app.caboose.data.ModelJob
import app.caboose.data.Settings
import app.caboose.mail.MailCore
import app.caboose.mail.MailState
import app.caboose.mem.MemStatus
import app.caboose.net.McpState
import app.caboose.net.ServerStatus
import app.caboose.place.LocationAccess
import app.caboose.place.Need
import app.caboose.ui.Link
import app.caboose.ui.LinkNote
import app.caboose.ui.MailLogic

/** Computes the current Connections rows from real app state. Used by both Tools and Settings. */
object ConnSnapshot {
    fun rows(
        ctx: Context,
        activity: Activity?,
        s: Settings,
        caps: Caps,
        lists: Map<String, SavedList>,
        links: Map<String, LinkNote>,
        network: Boolean,
        searchStatus: SearchStatus,
        memStatus: MemStatus,
        memLastStatus: MemStatus,
        memCheckedAt: Long,
        mailAccounts: List<MailCore>,
        mcpServers: List<McpServer>,
        mcpStatuses: Map<Long, ServerStatus>,
        mcpToolCounts: Map<Long, Int?>,
    ): List<ConnRow> {
        val list = lists[s.of(ModelJob.Chat).id]
        val listLoaded = list != null && list.models.isNotEmpty()
        val groups = ConnRules.visibleGroups("android", listLoaded, caps.tools)
        val out = mutableListOf<ConnRow>()

        if (ConnGroup.Server in groups) {
            val servers = s.servers.ifEmpty { listOf(s.main) }.filter { it.id.isNotEmpty() || s.servers.isEmpty() }
            servers.forEach { sv ->
                val note = links[sv.id]
                val svList = lists[sv.id]
                val hasList = svList != null && svList.state != app.caboose.agent.ListState.None
                val name = sv.name.ifBlank { s.label(sv) }.ifBlank { "Server" }
                out += ConnRules.serverRow(
                    id = "server:${sv.id}",
                    name = name,
                    link = note?.link ?: Link.Unknown,
                    lastLink = note?.lastKnown ?: Link.Unknown,
                    modelCount = svList?.models?.size ?: 0,
                    hasList = hasList,
                    needsKey = sv.needsKey,
                    shutLine = sv.keyWords("").orEmpty(),
                    oauth = sv.login.isNotEmpty() || sv.service == app.caboose.net.Service.OpenRouter,
                    network = network,
                    checkedAtText = ConnRules.formatTime(note?.checkedAt ?: 0L),
                )
            }
        }

        if (ConnGroup.WebSearch in groups) {
            val kind = s.searchKind
            val hasKey = !kind.needsKey || s.searchLogin(kind).key.isNotEmpty() || (kind == SearchKind.Kagi && app.caboose.net.KagiSignIn.isSignedIn())
            val kagiShut = if (kind == SearchKind.Kagi) app.caboose.net.KagiSignIn.shut() else null
            out += ConnRules.searchRow(
                kind = kind,
                hasKey = hasKey,
                status = searchStatus.state,
                lastStatus = searchStatus.lastState,
                network = network,
                checkedAtText = ConnRules.formatTime(searchStatus.checkedAt),
                shut = s.searchShut ?: kagiShut, shutLine = s.searchWords() ?: app.caboose.net.KagiController.words(kagiShut).orEmpty(),
            )
        }

        if (ConnGroup.Memory in groups) {
            out += ConnRules.memoryRow(
                hasUrl = s.memUrl.isNotBlank(),
                memOn = s.memOn,
                status = memStatus,
                lastStatus = memLastStatus,
                spaceName = s.memSpaceName,
                network = network,
                checkedAtText = ConnRules.formatTime(memCheckedAt),
                shut = s.memShut, shutLine = s.memWords().orEmpty(), why = app.caboose.mem.MemHub.why,
            )
        }

        if (ConnGroup.Mail in groups) {
            if (mailAccounts.isEmpty()) {
                out += ConnRules.mailEmptyRow()
            } else {
                mailAccounts.forEach { core ->
                    val prefs = core.store.value
                    val st = core.state() ?: MailState.NeedsSignIn
                    val who = core.auth.who()
                    val v = MailLogic.rowView(core, System.currentTimeMillis())
                    val detail = when (st) {
                        MailState.Connected -> when {
                            prefs.caldavCalendars.isNotEmpty() && prefs.rules.isNotEmpty() -> "Mail and ${prefs.caldavCalendars.size} ${if (prefs.caldavCalendars.size == 1) "calendar" else "calendars"} · ${prefs.rules.size} ${if (prefs.rules.size == 1) "rule" else "rules"}"
                            prefs.caldavCalendars.isNotEmpty() -> "Mail and ${if (prefs.caldavCalendars.size == 1) "calendar" else "${prefs.caldavCalendars.size} calendars"}"
                            prefs.rules.isNotEmpty() -> "Reads · ${prefs.rules.size} ${if (prefs.rules.size == 1) "rule" else "rules"}"
                            else -> v.line
                        }
                        else -> v.line
                    }
                    out += ConnRules.mailRow(
                        id = "mail:${core.id}",
                        address = who?.address.orEmpty().ifBlank { "Mail account" },
                        state = st,
                        lastState = MailState.Connected,
                        detail = detail,
                        network = network,
                        checkedAtText = ConnRules.formatTime(prefs.checkedAt),
                        // A mailbox that is off reads no calendars, so nothing waits there.
                        asks = st != MailState.Disabled && who != null && app.caboose.calendar.CalendarHub.ask(who, prefs) != null,
                    )
                }
            }
        }

        if (ConnGroup.OtherServices in groups) {
            mcpServers.forEach { sv ->
                val st = mcpStatuses[sv.id] ?: ServerStatus(McpState.Added)
                out += ConnRules.serviceRow(
                    id = "svc:${sv.id}",
                    name = sv.name,
                    state = st.state,
                    lastState = st.lastState,
                    detail = st.detail,
                    toolCount = mcpToolCounts[sv.id],
                    network = network,
                    checkedAtText = ConnRules.formatTime(st.checkedAt),
                )
            }
        }

        if (ConnGroup.ThisPhone in groups) {
            out += phoneRows(ctx, activity, s)
        }

        return out
    }

    fun phoneRows(ctx: Context, activity: Activity?, s: Settings): List<ConnRow> {
        fun permRow(
            id: String,
            name: String,
            perm: String,
            granted: Boolean,
            switchOff: Boolean = false,
            allowedLine: String,
            notAskedLine: String,
            refusedLine: String,
        ): ConnRow {
            val asked = perm in s.askedPerms
            val canAsk = if (activity != null && asked) ActivityCompat.shouldShowRequestPermissionRationale(activity, perm) else !asked
            return ConnRules.phonePermissionRow(
                id = id,
                name = name,
                granted = granted,
                askedBefore = asked,
                canAskAgain = canAsk,
                switchOff = switchOff,
                allowedLine = allowedLine,
                notAskedLine = notAskedLine,
                refusedLine = refusedLine,
            )
        }

        val micGranted = ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        val notifGranted = Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        val calRead = CalendarAccess.has(ctx)
        val calWrite = CalendarAccess.has(ctx, write = true)
        val contactsGranted = app.caboose.contacts.ContactsAccess.has(ctx)
        val locGranted = LocationAccess.has(ctx)
        val locSwitchOff = locGranted && !Need.Switch.met(ctx)

        return listOf(
            permRow(
                id = "phone:mic",
                name = "Microphone",
                perm = Manifest.permission.RECORD_AUDIO,
                granted = micGranted,
                allowedLine = "Allowed, for dictation and Live",
                notAskedLine = "Asked the first time you dictate",
                refusedLine = "Blocked in phone settings",
            ),
            permRow(
                id = "phone:notif",
                name = "Notifications",
                perm = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.POST_NOTIFICATIONS else Manifest.permission.RECORD_AUDIO,
                granted = notifGranted,
                allowedLine = "Allowed, for timetable results",
                notAskedLine = "Asked when you add a run",
                refusedLine = "Blocked in phone settings",
            ),
            permRow(
                id = "phone:calendar",
                name = "Calendar",
                perm = Manifest.permission.READ_CALENDAR,
                granted = calRead,
                allowedLine = if (calWrite) "Allowed, to read your events and add new ones" else "Allowed, to read your events",
                notAskedLine = "Asked the first time Caboose needs your\u00A0calendar",
                refusedLine = "Blocked in phone settings",
            ),
            permRow(
                id = "phone:contacts",
                name = "Contacts",
                perm = Manifest.permission.READ_CONTACTS,
                granted = contactsGranted,
                allowedLine = "Allowed, to look up contacts you ask about",
                notAskedLine = "Asked the first time Caboose needs your\u00A0contacts",
                refusedLine = "Blocked in phone settings",
            ),
            permRow(
                id = "phone:location",
                name = "Location",
                perm = Manifest.permission.ACCESS_COARSE_LOCATION,
                granted = locGranted,
                switchOff = locSwitchOff,
                allowedLine = if (LocationAccess.precise(ctx)) "Allowed, to see where you are" else "Allowed, approximate only",
                notAskedLine = "Asked the first time Caboose needs it",
                refusedLine = if (locSwitchOff) "Location is off in Android" else "Blocked in phone settings",
            ),
        )
    }
}
