package app.caboose.contacts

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
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.caboose.agent.ToolStep
import app.caboose.data.Prefs
import app.caboose.ui.AlertDialog
import app.caboose.ui.C
import app.caboose.ui.CabooseTheme
import app.caboose.ui.T
import app.caboose.ui.TextAction
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Permission state shared across tests and UI. */
data class ContactsPermState(
    val offered: Boolean,
    val allowed: Boolean,
    val askFirst: Boolean,
    val limited: Boolean,
)

/** Android's permission to read contacts, asked the first time contacts_read needs it. */
object ContactsAccess {
    const val MISSING = "Contacts are off for Caboose. Turn on Contacts in the phone settings under Caboose, Permissions, or on the Tools tab under This phone."
    const val WHY = "Caboose needs this to look up people you ask about. It reads contacts on this phone only when you ask, and sends only the matching entries to your server for the answer. It changes nothing."
    const val BLOCKED = "Android did not allow it. In the app settings open Permissions, then Contacts, and allow it."
    /** A model that asks twice in one answer must not bring the question back right after a no. */
    private const val QUIET_MS = 30_000L
    private val one = Mutex()
    @Volatile internal var waiting: CompletableDeferred<Boolean>? = null
    @Volatile private var refused = -QUIET_MS

    fun has(ctx: Context): Boolean = ContextCompat.checkSelfPermission(ctx, Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED

    /** Pure permission state matching contacts.json on both phones. */
    fun state(granted: Boolean, askedBefore: Boolean, canAskAgain: Boolean, limited: Boolean = false): ContactsPermState = when {
        granted -> ContactsPermState(offered = true, allowed = true, askFirst = false, limited = limited)
        !askedBefore -> ContactsPermState(offered = true, allowed = false, askFirst = true, limited = false)
        canAskAgain -> ContactsPermState(offered = false, allowed = false, askFirst = true, limited = false)
        else -> ContactsPermState(offered = false, allowed = false, askFirst = false, limited = false)
    }

    /** Whether contacts may be read, after asking if somebody is there. */
    suspend fun ensure(ctx: Context, attended: Boolean): Boolean {
        if (has(ctx)) return true
        if (!attended) return false
        return one.withLock {
            if (has(ctx)) return@withLock true
            if (SystemClock.elapsedRealtime() - refused < QUIET_MS) return@withLock false
            val d = CompletableDeferred<Boolean>()
            try {
                val asked = withContext(Dispatchers.Main) {
                    ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED).also {
                        if (it) { waiting = d; show(ctx) }
                    }
                }
                asked && d.await().also { if (!it) refused = SystemClock.elapsedRealtime() }
            } finally {
                d.complete(false)
                waiting = null
            }
        }
    }

    /** The question by itself, for a tap on Allow. */
    fun show(ctx: Context) = ctx.startActivity(Intent(ctx, ContactsAccessActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))

    /** What a run without a screen reports: missing permission comes first, whatever the model wrote. */
    fun report(text: String, steps: List<ToolStep>): String = if (steps.none { it.result == MISSING }) text else "$MISSING\n\n$text".trim()
}

/** Says why, then lets Android ask. Once Android no longer asks, it leads to the app's settings instead. */
class ContactsAccessActivity : ComponentActivity() {
    private var waiting: CompletableDeferred<Boolean>? = null

    private fun end(ok: Boolean) { waiting?.complete(ok); finish() }
    private fun mayExplain() = shouldShowRequestPermissionRationale(Manifest.permission.READ_CONTACTS)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        waiting = ContactsAccess.waiting
        setContent {
            val s by Prefs.get(this).flow.collectAsStateWithLifecycle()
            var blocked by rememberSaveable { mutableStateOf(false) }
            var before by rememberSaveable { mutableStateOf(false) }
            val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
                // Android says nothing when it did not ask at all: no rationale before and none after.
                if (!ok && !before && !mayExplain()) blocked = true else end(ok)
            }
            LaunchedEffect(Unit) { waiting?.let { it.await(); finish() } }
            CabooseTheme(s.theme) {
                AlertDialog(
                    onDismissRequest = { end(false) },
                    containerColor = C.surface,
                    title = { Text(if (blocked) "Turn on Contacts" else "Read your contacts?", style = T.bold, color = C.text) },
                    text = { Text(if (blocked) ContactsAccess.BLOCKED else ContactsAccess.WHY, style = T.body, color = C.text) },
                    confirmButton = {
                        if (blocked) TextAction("Open settings") {
                            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
                        } else TextAction("Continue") {
                            Prefs.get(this@ContactsAccessActivity).update { it.copy(askedPerms = it.askedPerms + Manifest.permission.READ_CONTACTS) }
                            before = mayExplain()
                            ask.launch(Manifest.permission.READ_CONTACTS)
                        }
                    },
                    dismissButton = { TextAction("Not now", C.text2) { end(false) } },
                )
            }
        }
    }

    override fun onResume() { super.onResume(); if (ContactsAccess.has(this)) end(true) }
    override fun onDestroy() { if (isFinishing) waiting?.complete(false); super.onDestroy() }
}
