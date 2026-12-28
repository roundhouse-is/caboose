package app.caboose.place

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import app.caboose.ui.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.caboose.data.Prefs
import app.caboose.net.RhException
import app.caboose.ui.C
import app.caboose.ui.CabooseTheme
import app.caboose.ui.T
import app.caboose.ui.TextAction
import app.caboose.work.Notif
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** What can stand between a question and the position, each with its own words and its own way out. */
enum class Need(val title: String, val why: String, val blockedTitle: String, val blocked: String, val permissions: List<String>) {
    Position("See where you are?", "Caboose needs this to answer with your location, and to say when to leave for a booking. It looks while Caboose is on the screen, while it follows a trip you started, and on the way to a booking after Directions. For an answer the position goes to your server. Each message also tells it your town and country. For the time to leave it goes to Transitous, to about 100 metres. For the weather it goes to MET Norway, to about a kilometre.",
        "Turn on Location", "Android did not allow it. In the app settings open Permissions, then Location, and allow it while you use the app.",
        listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)),
    Precise("Use your exact location?", "Android gives Caboose only the approximate area now. Streets, distances on foot and following a trip need the exact position.",
        "Turn on the exact location", "Android did not change it. In the app settings open Permissions, then Location, and turn on Use precise location.",
        listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)),
    Switch("Turn on Location", "Location is switched off for the whole phone. Turn it on in Android and come back: the answer goes on.", "", "", emptyList()),
    Notices("Show the trip?", "While Caboose follows your trip, a notification shows it, with Stop, and tells you when you are close.",
        "Turn on notifications", "Android did not allow it. In the app settings open Notifications and allow them.",
        if (Build.VERSION.SDK_INT >= 33) listOf(Manifest.permission.POST_NOTIFICATIONS) else emptyList());

    fun met(ctx: Context): Boolean = when (this) {
        Position -> LocationAccess.has(ctx)
        Precise -> LocationAccess.precise(ctx)
        Switch -> app.caboose.place.Position.on(ctx)
        Notices -> Notif.canPost(ctx)
    }
}

/** Android's say on the position: the permission, how exact, and the switch for the whole phone. Asked when a call first needs it. */
object LocationAccess {
    const val MISSING = "Location not read. Allow it on the Tools tab of Caboose: Location, under Android access."
    const val SWITCHED_OFF = "Location not read. Location is switched off in Android. The user can turn it on in the quick settings and ask again."
    const val NOT_SHOWN = "Location not read. Android gives it only while Caboose is on the screen, or while it follows a trip. Open Caboose and ask again."
    const val APPROXIMATE = "Not started. Following needs the exact location and Android gives only the approximate one. The user can allow it on the Tools tab: Location, under Android access."
    const val NO_NOTICES = "Not started. Caboose may not show notifications, so it could neither show the trip nor tell the user. The user can allow them in the app settings of Android."
    /** In Live nobody may be looking at the phone. The question stays on the screen and the answer goes on without it. */
    const val ASKED = "Not done yet. A question that the user has to answer is now on the screen of the phone. Say so aloud in one sentence, and that they can ask again after it. For something about a place, also say that they can name the town instead. Answer the rest without it, and do not call this again now."
    private val one = Mutex()
    @Volatile internal var waiting: CompletableDeferred<Boolean>? = null
    /** The words of the message in whose answer the person said no. A model that asks twice in one answer must not bring the question back, and the next message may. */
    private val refused = java.util.concurrent.ConcurrentHashMap<Need, String>()
    private fun saidNo(need: Need, turn: String) = turn.isNotEmpty() && refused[need] === turn

    private fun granted(ctx: Context, p: String) = ContextCompat.checkSelfPermission(ctx, p) == PackageManager.PERMISSION_GRANTED
    fun precise(ctx: Context) = granted(ctx, Manifest.permission.ACCESS_FINE_LOCATION)
    /** The approximate one is enough for this. */
    fun has(ctx: Context) = precise(ctx) || granted(ctx, Manifest.permission.ACCESS_COARSE_LOCATION)
    fun shown() = ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)

    /** Returns when the position may be read, after asking if somebody is there. Otherwise it fails with what is in the way. */
    suspend fun ready(ctx: Context, attended: Boolean, voice: Boolean, turn: String = "") {
        if (!ensure(ctx, Need.Position, attended, voice, turn)) throw RhException(MISSING)
        if (!ensure(ctx, Need.Switch, attended, voice, turn)) throw RhException(SWITCHED_OFF)
        // Android would let the request run into the time limit without a word.
        // Only a trip that the person asked for in a chat counts. The way after Directions stays on the phone.
        if (!withContext(Dispatchers.Main) { shown() } && TripFollow.trip.value.let { it == null || it.booking != null }) throw RhException(NOT_SHOWN)
    }

    /** [turn]: the words of the message that is answered, as [app.caboose.agent.ToolEnv.userText] holds them. [voice]: the answer is spoken, so this does not wait for the person: it fails with [ASKED] while the question is on the screen. */
    suspend fun ensure(ctx: Context, need: Need, attended: Boolean, voice: Boolean, turn: String = ""): Boolean {
        if (need.met(ctx)) return true
        if (!attended) return false
        if (voice) { if (withContext(Dispatchers.Main) { raise(ctx, need, turn) }) throw RhException(ASKED) else return false }
        return one.withLock {
            if (need.met(ctx)) return@withLock true
            if (saidNo(need, turn)) return@withLock false
            val d = CompletableDeferred<Boolean>()
            try {
                val asked = withContext(Dispatchers.Main) { shown().also { if (it) { waiting = d; show(ctx, need) } } }
                asked && d.await().also { if (!it) refused[need] = turn }
            } finally { d.complete(false); waiting = null }
        }
    }

    /** Whether the question is on the screen now, put there if it was not and there was no refusal just now. */
    private fun raise(ctx: Context, need: Need, turn: String): Boolean {
        if (waiting?.isActive == true) return true
        if (!shown() || saidNo(need, turn)) return false
        val d = CompletableDeferred<Boolean>()
        d.invokeOnCompletion { if (waiting === d) waiting = null; if (it != null || !d.getCompleted()) refused[need] = turn }
        waiting = d; show(ctx, need)
        return true
    }

    /** The question by itself, for a tap on Allow. */
    fun show(ctx: Context, need: Need) = ctx.startActivity(Intent(ctx, LocationAccessActivity::class.java).putExtra(LocationAccessActivity.NEED, need.name).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

/** Says why, then lets Android ask. Once Android no longer asks, it leads to the settings instead. */
class LocationAccessActivity : ComponentActivity() {
    private var waiting: CompletableDeferred<Boolean>? = null
    private lateinit var need: Need

    private fun end(ok: Boolean) { waiting?.complete(ok); finish() }
    private fun mayExplain() = need.permissions.any { shouldShowRequestPermissionRationale(it) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        need = Need.entries.firstOrNull { it.name == intent.getStringExtra(NEED) } ?: Need.Position
        waiting = LocationAccess.waiting
        setContent {
            val s by Prefs.get(this).flow.collectAsStateWithLifecycle()
            var blocked by rememberSaveable { mutableStateOf(false) }
            var before by rememberSaveable { mutableStateOf(false) }
            val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
                val ok = need.met(this)
                // Android says nothing when it did not ask at all. Then there was no refusal on record before and there is none after.
                if (!ok && !before && !mayExplain()) blocked = true else end(ok)
            }
            // The answer was stopped, so the question goes too.
            LaunchedEffect(Unit) { waiting?.let { it.await(); finish() } }
            CabooseTheme(s.theme) {
                AlertDialog(onDismissRequest = { end(false) }, containerColor = C.surface,
                    title = { Text(if (blocked) need.blockedTitle else need.title, style = T.bold, color = C.text) },
                    text = { Text(if (blocked) need.blocked else need.why, style = T.body, color = C.text) },
                    confirmButton = {
                        if (blocked) TextAction("Open settings") { startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))) }
                        else if (need == Need.Switch) TextAction("Open settings") { startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)) }
                        else TextAction("Continue") {
                            Prefs.get(this@LocationAccessActivity).update { it.copy(askedPerms = it.askedPerms + need.permissions) }
                            before = mayExplain(); ask.launch(need.permissions.toTypedArray())
                        }
                    },
                    dismissButton = { TextAction("Not now", C.text2) { end(false) } })
            }
        }
    }

    /** Back from the settings with what was missing. */
    override fun onResume() { super.onResume(); if (need.met(this)) end(true) }
    override fun onDestroy() { if (isFinishing) waiting?.complete(false); super.onDestroy() }

    companion object { const val NEED = "need" }
}
