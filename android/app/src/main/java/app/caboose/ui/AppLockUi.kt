package app.caboose.ui

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.os.Handler
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.caboose.data.AppLock
import app.caboose.data.Conversation
import app.caboose.folders.Folder
import app.caboose.folders.HealthChats
import app.caboose.folders.HealthWords
import kotlinx.coroutines.delay

/** Asks the phone's own screen lock: a fingerprint or the device code / pattern. Never a code of Caboose's own. */
object AppLockUi {
    private fun Context.activity(): Activity? {
        var c: Context? = this
        while (c is ContextWrapper) {
            if (c is Activity) return c
            c = c.baseContext
        }
        return null
    }

    fun ask(ctx: Context, reason: String = HealthWords.LOCK_REASON, how: String = HealthWords.LOCK_STAYS, onDone: (Boolean) -> Unit) {
        val act = ctx.activity() ?: run { onDone(false); return }
        try {
            prompt(act, reason, how, onDone)
        } catch (e: Exception) {
            // A second tap before the code screen covers the button. The first one is still to be answered there.
            if (CodeScreen.up?.asks(act) == true) { onDone(false); return }
            // A phone whose biometric prompt cannot open falls back to the keyguard confirmation screen.
            val km = act.getSystemService(android.app.KeyguardManager::class.java)
            val i = runCatching { km?.createConfirmDeviceCredentialIntent(reason, how) }.getOrNull()
            if (i != null && act is ComponentActivity) CodeScreen(act, onDone).open(i) else onDone(false)
        }
    }

    /** The prompt of the system. It throws when it cannot start. */
    internal var prompt: (Activity, String, String, (Boolean) -> Unit) -> Unit = ::systemPrompt
    internal fun systemPrompt(act: Activity, reason: String, how: String, onDone: (Boolean) -> Unit) {
        val main = Handler(Looper.getMainLooper())
        val builder = BiometricPrompt.Builder(act)
            .setTitle(reason)
            .setSubtitle(how)
        if (Build.VERSION.SDK_INT >= 30) {
            builder.setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG or BiometricManager.Authenticators.DEVICE_CREDENTIAL)
        } else {
            @Suppress("DEPRECATION")
            builder.setDeviceCredentialAllowed(true)
        }
        builder.build().authenticate(CancellationSignal(), java.util.concurrent.Executor { r -> main.post(r) }, object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult?) = onDone(true)
            override fun onAuthenticationError(errorCode: Int, errString: CharSequence?) = onDone(false)
            override fun onAuthenticationFailed() {}
        })
    }

    /**
     * The code screen of the phone. Only its result counts: a right code is yes, Back and all else is no. The answer comes once. An activity
     * that is made anew while the code screen is up takes the question over. Each question has a key of its own, so a result that comes
     * after the app was ended answers no later one, and the lock stays shut.
     */
    private class CodeScreen(first: ComponentActivity, private var done: ((Boolean) -> Unit)?) : Application.ActivityLifecycleCallbacks {
        private val key = "lock:" + java.util.UUID.randomUUID()
        private val app = first.application
        private var on: Activity = first
        private var launcher: ActivityResultLauncher<Intent>? = null

        companion object { var up: CodeScreen? = null }
        fun asks(act: Activity) = done != null && on === act

        fun open(i: Intent) {
            up = this
            app.registerActivityLifecycleCallbacks(this)
            listen(on as ComponentActivity)
            runCatching { launcher?.launch(i) }.onFailure { answer(false) }
        }
        private fun listen(act: ComponentActivity) {
            on = act
            launcher = act.activityResultRegistry.register(key, ActivityResultContracts.StartActivityForResult()) { answer(it.resultCode == Activity.RESULT_OK) }
            if (done == null) launcher?.unregister()
        }
        private fun answer(ok: Boolean) {
            val d = done ?: return
            done = null; if (up === this) up = null
            app.unregisterActivityLifecycleCallbacks(this); launcher?.unregister()
            d(ok)
        }
        override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {
            if (savedInstanceState != null && activity is ComponentActivity && activity !== on && activity.javaClass == on.javaClass) listen(activity)
        }
        override fun onActivityDestroyed(activity: Activity) { if (activity === on && activity.isFinishing) answer(false) }
        override fun onActivityStarted(activity: Activity) {}
        override fun onActivityResumed(activity: Activity) {}
        override fun onActivityPaused(activity: Activity) {}
        override fun onActivityStopped(activity: Activity) {}
        override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
    }

    /** Does [open] at once, or after the phone's lock when what it shows is [covered] and the lock is shut. */
    fun unlocked(ctx: Context, covered: Boolean, reason: String = HealthWords.LOCK_REASON, open: () -> Unit) {
        if (!covered || !AppLock.applies(ctx) || !AppLock.shut(ctx)) open()
        else ask(ctx, reason) { ok -> if (ok) { AppLock.unlock(ctx); open() } }
    }

    /**
     * The one way to show something of a health folder over a page: a paper, a mail, a letter, a sheet. While it is [covered] it counts as a
     * screen under the lock, stays out of the app switcher, and is not drawn once the lock has shut, in the app or on the way back to it.
     * [onShut] closes it for good. Without that it is there again after the unlock, with everything typed in a `rememberSaveable`.
     * `UnderLockTest` fails for a viewer of such pages that stands outside.
     */
    @Composable
    fun UnderLock(covered: Boolean, onShut: () -> Unit = {}, content: @Composable () -> Unit) {
        val ctx = LocalContext.current
        val applies = covered && AppLock.revision.let { AppLock.applies(ctx) }
        ProtectRecents(applies)
        LifecycleResumeEffect(applies) {
            if (applies) AppLock.enterScreen(ctx)
            onPauseOrDispose { if (applies) AppLock.leaveScreen(ctx) }
        }
        val keep = rememberSaveableStateHolder()
        if (applies && AppLock.shut(ctx)) LaunchedEffect(Unit) { onShut() }
        else keep.SaveableStateProvider("open") { content() }
    }

    /**
     * [UnderLock] for a document, a picture or a file of a chat on a health folder that is open over a page. [folder] is null for one of any
     * other chat. While the lock is shut the page of the locked folder stands in its place, with Unlock, and after that it is there again
     * where it was. [onBack] closes it.
     */
    @Composable
    fun OpenUnderLock(folder: Folder?, onBack: () -> Unit, content: @Composable () -> Unit) {
        val ctx = LocalContext.current
        if (folder != null && AppLock.revision.let { AppLock.applies(ctx) } && AppLock.shut(ctx)) FullScreenDialog(C.bg, onBack) { LockedFolderScreen(folder, onBack = onBack, backLabel = "Back") }
        UnderLock(folder != null, content = content)
    }

    /** The health folder of the chat in it, null in it for none. Null until it is known. */
    class Behind(val folder: Folder?)
    @Composable
    fun behind(chat: String?): Behind? {
        val ctx = LocalContext.current
        val id = remember(chat) { HealthChats.folderId(ctx, chat) }
        var known by remember(id) { mutableStateOf(if (id <= 0L) Behind(null) else null) }
        LaunchedEffect(id) { if (id > 0L) known = Behind(HealthChats.healthFolder(ctx, chat)) }
        return known
    }

    /** Looks again when the five minutes end, for a page that is [open]. They can also have ended since the page looked. */
    @Composable
    private fun LooksAtTheEnd(open: Boolean) {
        val ctx = LocalContext.current; val turn = AppLock.revision
        LaunchedEffect(open, turn) {
            if (!open) return@LaunchedEffect
            val left = AppLock.left()
            if (left != null) delay(left)
            if (left != null || AppLock.shut(ctx)) AppLock.look()
        }
    }

    /**
     * True while the lock is shut, for what is [covered] and has a row on an open page, such as a paper of a medical bill. The row then shows no
     * picture and no words of it. While it does show them the page stays out of the app switcher.
     */
    @Composable
    fun hides(covered: Boolean): Boolean {
        val ctx = LocalContext.current
        val applies = AppLock.revision.let { covered && AppLock.applies(ctx) }; val shut = applies && AppLock.shut(ctx)
        ProtectRecents(applies && !shut)
        LooksAtTheEnd(applies && !shut)
        return shut
    }

    /** Of [chats], those behind the shut lock, also once it shuts while the page is open. [folders]: looks again when they change. */
    @Composable
    fun hiddenChats(chats: List<Conversation>, folders: Any? = null): Set<String> {
        val ctx = LocalContext.current
        val applies = AppLock.revision.let { AppLock.applies(ctx) }; val shut = applies && AppLock.shut(ctx)
        LooksAtTheEnd(applies && !shut)
        val about = remember(chats, shut) { if (shut) chats.map { it.id }.filter { HealthChats.folderId(ctx, it) > 0L }.toSet() else emptySet() }
        var health by remember(about) { mutableStateOf<Set<String>?>(null) }
        LaunchedEffect(about, shut, folders) { health = if (shut) HealthChats.shut(ctx, about) else null }
        // Until the kind of their folder is known, none of them is shown.
        return if (shut) health ?: about else emptySet()
    }

    /** How many screens under the lock each activity shows, such as the pages of a letter over their chat. */
    private val covered = java.util.WeakHashMap<Activity, Int>()

    /** Hides this screen from the app switcher while it is under the lock, on Android 13 and later. Screenshots by the person stay allowed. */
    @Composable
    fun ProtectRecents(active: Boolean) {
        if (!active) return
        val ctx = LocalContext.current
        DisposableEffect(active) {
            val act = ctx.activity().takeIf { AppLock.recentsHidden(Build.VERSION.SDK_INT, true) }
            fun count(by: Int) {
                if (act == null || Build.VERSION.SDK_INT < 33) return
                val now = (covered[act] ?: 0) + by; covered[act] = now
                act.setRecentsScreenshotEnabled(now == 0)
            }
            count(1)
            onDispose { count(-1) }
        }
    }
}
