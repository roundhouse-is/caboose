package app.caboose.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import app.caboose.agent.ContextEngine
import app.caboose.calendar.MomentCard
import app.caboose.data.Prefs
import app.caboose.folders.Ahead
import app.caboose.folders.AheadWatch
import app.caboose.folders.Leave
import app.caboose.folders.LeaveDesk
import app.caboose.place.Booking
import app.caboose.place.LocationAccess
import app.caboose.place.PlaceText
import app.caboose.place.Position
import app.caboose.place.Target
import app.caboose.place.Transitous
import app.caboose.place.TripFollow
import app.caboose.share.ShareFiles
import app.caboose.work.Notif
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime

/** What the card of a booking knows about the way there. [asks]: it may ask for the location, once in the life of the app. */
internal class LeaveState { var plan by mutableStateOf<Leave.Plan?>(null); var stuck by mutableStateOf<Leave.Stuck?>(null); var asks by mutableStateOf(false); var tick by mutableIntStateOf(0) }

/** Works the way to [card] out while the page is on the screen, and reads the position for it when the person allowed that. */
@Composable
internal fun rememberLeave(card: MomentCard.Card, on: Boolean): LeaveState {
    val ctx = LocalContext.current; val s = remember(card.entryId, card.role) { LeaveState() }; val life = LocalLifecycleOwner.current; val news by LeaveDesk.news.collectAsStateWithLifecycle()
    LaunchedEffect(card, on, news, s.tick) {
        if (!on) { s.plan = null; s.stuck = null; s.asks = false; return@LaunchedEffect }
        life.repeatOnLifecycle(Lifecycle.State.STARTED) {
            val now = pageTime(); suspend fun show() { s.plan = LeaveDesk.of(ctx, card, now); s.stuck = if (s.plan == null) LeaveDesk.stuck(ctx, card, now) else null }
            show(); s.asks = LeaveDesk.wants(ctx, card, now)
            if (LeaveDesk.look(ctx, card, now)) show()
            // A request that has begun is not given up with the page.
            ContextEngine.scope.launch { AheadWatch.run(ctx.applicationContext) }
        }
    }
    return s
}
private fun pageTime(): ZonedDateTime = app.caboose.agent.TripBuild.now().atZone(ZoneId.systemDefault())

/** "Leave by 10:55" and how, or the one question for the location. */
@Composable
internal fun LeaveLines(card: MomentCard.Card, s: LeaveState, now: Instant) {
    val ctx = LocalContext.current; val p = s.plan; val zone = ZoneId.systemDefault()
    if (p != null) Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        val leave = Leave.leave(p, zone); val way = Leave.way(p, zone, now)
        Text(leave.ifEmpty { way }, style = T.bold.copy(fontSize = 22.sp, lineHeight = 28.sp), color = C.text)
        if (leave.isEmpty()) return@Column
        Ways(card, p.by, way)
        Leave.counted(card).let { if (it.isNotEmpty()) Text(it, style = T.small, color = C.text) }
        if (p.answered) Credits()
    } else if (s.stuck != null) s.stuck?.let { Column(verticalArrangement = Arrangement.spacedBy(2.dp)) { Ways(card, it.by, it.words); if (it.answered) Credits() } } else if (s.asks) {
        fun over() { LeaveDesk.answered(ctx); Prefs.get(ctx).update { it.copy(askedPerms = it.askedPerms + PLACES) }; s.asks = false; s.tick++ }
        val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { over() }
        Column(Modifier.padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Tell you when to leave?", style = T.bold, color = C.text)
            Text("Caboose looks where you are when you open this page. Transitous, a travel service, gets the place to about 100 metres. After Directions, Caboose also looks whether you are there, for two hours at most.", style = T.body, color = C.text)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlineButton("Allow location") { ask.launch(PLACES.toTypedArray()) }
                TextAction("Not now", C.text) { over() }
            }
        }
    }
}

/** How the person goes, in [words]. A tap gives the other ways. */
@Composable
private fun Ways(card: MomentCard.Card, by: Leave.By, words: String) {
    val ctx = LocalContext.current; var open by remember { mutableStateOf(false) }
    Box {
        Row(Modifier.heightIn(min = 48.dp).clickable(onClickLabel = "choose how to go", role = Role.Button) { open = true }.padding(vertical = 4.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
            Text(words, style = T.body.copy(textDecoration = androidx.compose.ui.text.style.TextDecoration.Underline), color = C.text)
        }
        DropdownMenu(open, { open = false }, shape = CardShape, containerColor = C.surface, tonalElevation = 0.dp, shadowElevation = 0.dp, border = BorderStroke(2.dp, C.edge)) {
            Leave.ways(card).forEach { w ->
                Text(w.label, style = if (w == by) T.bold else T.body, color = C.text, modifier = Modifier.fillMaxWidth().clickable(role = Role.Button) { open = false; again(ctx, card, w) }
                    .semantics { if (w == by) stateDescription = "Chosen" }.heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 12.dp))
            }
        }
    }
}

@Composable
private fun Credits() = FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), itemVerticalAlignment = Alignment.CenterVertically) {
    Text("Travel time:", style = T.small, color = C.text); Credit("Transitous", Transitous.SOURCES); Credit("© OpenStreetMap", Transitous.MAP_CREDIT)
}
private val PLACES = listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)

@Composable
private fun Credit(name: String, to: String) { val ctx = LocalContext.current; TextAction(name, C.text, "$name, opens the browser") { ShareFiles.start(ctx, Intent(Intent.ACTION_VIEW, Uri.parse(to)), false) } }

/** The person taps the travel time: another way, and a new answer when the limits allow one. It goes on when the page is left. */
private fun again(ctx: Context, card: MomentCard.Card, by: Leave.By) {
    val app = ctx.applicationContext
    ContextEngine.scope.launch { val now = pageTime(); LeaveDesk.choose(app, card, by, now); LeaveDesk.ask(app, card, now, tap = true); AheadWatch.run(app) }
}

/** **Directions** also watches for the arrival, when the booking is of today and the person allowed all that it needs. It asks nothing. */
internal suspend fun followTo(ctx: Context, card: MomentCard.Card) {
    val now = pageTime(); if (!card.timed || card.day != now.toLocalDate() || card.past <= now.toInstant()) return
    if (!LocationAccess.precise(ctx) || !Position.on(ctx) || !Notif.canPost(ctx) || !LocationAccess.shown()) return
    val to = LeaveDesk.spot(ctx, card) ?: return
    if (LeaveDesk.here?.let { PlaceText.distance(it.spot, to) <= TripFollow.NEAR_M } == true) return
    TripFollow.booked(ctx, Target(to, LeaveDesk.called(ctx, card)), Booking(card.folderId, Ahead.One(card).key), java.time.Duration.between(now.toInstant(), card.at.plus(LeaveDesk.LATE)).toMillis())
}
