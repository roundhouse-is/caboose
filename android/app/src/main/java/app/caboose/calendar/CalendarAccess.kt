package app.caboose.calendar

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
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
import app.caboose.agent.ToolStep
import app.caboose.data.Prefs
import app.caboose.ui.C
import app.caboose.ui.CabooseTheme
import app.caboose.ui.T
import app.caboose.ui.TextAction
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Android's permission to read the calendar, and the one to add to it: each asked when the first call needs it, over whatever screen that is. */
object CalendarAccess {
    const val MISSING = "Calendar not read. Allow it on the Tools tab of Caboose: Calendar, under Android access."
    /** A model that asks twice in one answer must not bring the question back right after a no. */
    private const val QUIET_MS = 30_000L
    private val one = Mutex()
    @Volatile internal var waiting: CompletableDeferred<Boolean>? = null
    @Volatile private var refused = -QUIET_MS
    /** A no to adding events holds until the app starts again: the calendar app does it then, and the Tools tab still has the switch. */
    @Volatile private var refusedWrite = false

    internal val both = arrayOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR)
    /** Adding needs reading too, or nothing could be said about clashes. */
    fun has(ctx: Context, write: Boolean = false) = both.take(if (write) 2 else 1).all { ContextCompat.checkSelfPermission(ctx, it) == PackageManager.PERMISSION_GRANTED }

    /** Whether the calendar may be read, or with [write] added to, after asking if somebody is there. Not [attended], or with nothing on the screen, it only looks. */
    suspend fun ensure(ctx: Context, attended: Boolean, write: Boolean = false): Boolean {
        if (has(ctx, write)) return true
        if (!attended) return false
        return one.withLock {
            if (has(ctx, write)) return@withLock true
            if (if (write) refusedWrite else SystemClock.elapsedRealtime() - refused < QUIET_MS) return@withLock false
            val d = CompletableDeferred<Boolean>()
            try {
                val asked = withContext(Dispatchers.Main) {
                    ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED).also { if (it) { waiting = d; show(ctx, write) } }
                }
                asked && d.await().also { if (!it) { if (write) refusedWrite = true else refused = SystemClock.elapsedRealtime() } }
            } finally { d.complete(false); waiting = null }
        }
    }

    /** The question by itself, for a tap on Allow. */
    fun show(ctx: Context, write: Boolean = false) = ctx.startActivity(Intent(ctx, CalendarAccessActivity::class.java).putExtra(WRITE, write).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    internal const val WRITE = "write"

    /** What a run without a screen reports: that the calendar is missing comes first, whatever the model wrote. */
    fun report(text: String, steps: List<ToolStep>): String = if (steps.none { it.result == MISSING }) text else "$MISSING\n\n$text".trim()
}

/** Says why, then lets Android ask. Once Android no longer asks, it leads to the app's settings instead. */
class CalendarAccessActivity : ComponentActivity() {
    private var waiting: CompletableDeferred<Boolean>? = null

    private fun end(ok: Boolean) { waiting?.complete(ok); finish() }
    private val write get() = intent.getBooleanExtra(CalendarAccess.WRITE, false)
    private fun mayExplain() = shouldShowRequestPermissionRationale(if (write) Manifest.permission.WRITE_CALENDAR else Manifest.permission.READ_CALENDAR)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        waiting = CalendarAccess.waiting
        setContent {
            val s by Prefs.get(this).flow.collectAsStateWithLifecycle()
            var blocked by rememberSaveable { mutableStateOf(false) }
            var before by rememberSaveable { mutableStateOf(false) }
            val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { got ->
                val ok = got.isNotEmpty() && got.values.all { it }
                // Android says nothing when it did not ask at all. Then there was no refusal on record before and there is none after.
                if (!ok && !before && !mayExplain()) blocked = true else end(ok)
            }
            // The answer was stopped, so the question goes too.
            LaunchedEffect(Unit) { waiting?.let { it.await(); finish() } }
            CabooseTheme(s.theme) {
                AlertDialog(onDismissRequest = { end(false) }, containerColor = C.surface,
                    title = { Text(if (blocked) "Turn on Calendar" else if (write) "Let Caboose add events?" else "Read your calendar?", style = T.bold, color = C.text) },
                    text = { Text(if (blocked) "Android did not allow it. In the app settings open Permissions, then Calendar, and allow it."
                        else if (write) "Then Caboose saves events itself after you say yes to them, and shows what is at the same time. It changes and deletes nothing that it did not add. Without this, your calendar app opens for each event."
                        else "Caboose needs this to see your events. It reads them only when you or a scheduled run ask, and sends them to your server for the answer. It changes nothing.", style = T.body, color = C.text) },
                    confirmButton = {
                        if (blocked) TextAction("Open settings") { startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))) }
                        else TextAction("Continue") {
                            val ps = if (write) CalendarAccess.both else arrayOf(Manifest.permission.READ_CALENDAR)
                            Prefs.get(this@CalendarAccessActivity).update { it.copy(askedPerms = it.askedPerms + ps) }
                            before = mayExplain(); ask.launch(ps)
                        }
                    },
                    dismissButton = { TextAction("Not now", C.text2) { end(false) } })
            }
        }
    }

    /** Back from the app's settings with the permission. */
    override fun onResume() { super.onResume(); if (CalendarAccess.has(this, write)) end(true) }
    override fun onDestroy() { if (isFinishing) waiting?.complete(false); super.onDestroy() }
}
