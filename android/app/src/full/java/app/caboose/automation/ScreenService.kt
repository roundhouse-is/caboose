package app.caboose.automation

import android.accessibilityservice.AccessibilityService
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import app.caboose.MainActivity
import app.caboose.browser.ControlJudge
import app.caboose.data.Prefs
import app.caboose.surfaces.Links
import app.caboose.surfaces.Place
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext

/**
 * The service the user switches on in Android. It asks for no events at all, so it is told nothing about what happens on
 * the phone: the screen is read only when the engine takes a step in an app the user allowed.
 */
class ScreenService : AccessibilityService() {
    var overlay: ScreenOverlay? = null
        private set

    override fun onServiceConnected() { overlay = ScreenOverlay(this, ScreenHub.engine(this), ScreenStore.get(this)); ScreenHub.live.value = this }
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}
    override fun onUnbind(intent: Intent?): Boolean { gone(); return super.onUnbind(intent) }
    override fun onDestroy() { gone(); super.onDestroy() }

    private fun gone() {
        if (ScreenHub.live.value !== this) return
        ScreenHub.live.value = null
        ScreenHub.engine(this).revoked()
        overlay?.hide(); overlay?.dropEnd(); overlay = null
    }
}

/** The one engine of the process and the service it drives through, which may come and go. */
object ScreenHub {
    val live = MutableStateFlow<ScreenService?>(null)
    @Volatile private var inst: ScreenEngine? = null

    /** The engine if a task has ever needed it. */
    fun running(): ScreenEngine? = inst

    fun engine(ctx: Context): ScreenEngine = inst ?: synchronized(this) {
        inst ?: ctx.applicationContext.let { app -> ScreenEngine(ServiceDevice(app), ScreenStore.get(app), { Prefs.get(app).value.autoMode }, { e, s, enter -> ScreenControl.act(ControlJudge.get(app), e, s, enter) }) }.also { inst = it }
    }
}

/** Reads and presses other apps through the accessibility service. Actions go to a node of the app in front, never to a point on the glass, so they cannot land on the overlay. */
class ServiceDevice(private val ctx: Context) : ScreenDevice {
    private val service get() = ScreenHub.live.value
    @Volatile private var nodes: List<AccessibilityNodeInfo> = emptyList()

    override val ownPkg: String get() = ctx.packageName
    override fun connected() = service != null
    override fun locked() = ctx.getSystemService(KeyguardManager::class.java).isKeyguardLocked

    override fun apps(): List<Pair<String, String>> = installed(ctx)

    override suspend fun showStop(): Boolean = withContext(Dispatchers.Main) { service?.overlay?.show() == true }.also { if (it) ScreenNotice.ongoing(ctx) }
    override fun hideStop() { service?.overlay?.hide(); ScreenNotice.clear(ctx) }

    override suspend fun capture(): Front? = withContext(Dispatchers.Default) {
        val s = service ?: return@withContext null
        // With no events to follow, the node cache could answer with a screen that has gone.
        if (Build.VERSION.SDK_INT >= 33) s.clearCache()
        val apps = s.windows.filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
        val front = apps.firstOrNull { it.isActive } ?: apps.firstOrNull { it.isFocused } ?: apps.firstOrNull() ?: return@withContext null
        val root = front.root?.also { it.refresh() } ?: return@withContext null
        val pkg = root.packageName?.toString() ?: return@withContext null
        // Suggestion lists and menus are windows of their own above the one that has focus.
        val roots = apps.filter { it.layer > front.layer }.mapNotNull { it.root }.filter { it.packageName?.toString() == pkg } + root
        val out = ArrayList<AccessibilityNodeInfo>()
        val kids = roots.mapNotNull { copy(it, out, 0) }
        nodes = out
        Front(pkg, label(pkg), front.title?.toString().orEmpty(), kids.singleOrNull() ?: ScreenNode(kids = kids))
    }

    private fun copy(n: AccessibilityNodeInfo, out: MutableList<AccessibilityNodeInfo>, depth: Int): ScreenNode? {
        if (!n.isVisibleToUser || depth > MAX_DEPTH || out.size >= MAX_NODES) return null
        val key = out.size; out += n
        val secret = n.isPassword || shownPassword(n)
        val r = Rect().also { n.getBoundsInScreen(it) }
        return ScreenNode(
            key = key, cls = n.className?.toString().orEmpty(),
            // A password never leaves Android's tree, not even into this copy.
            text = if (secret || n.isShowingHintText) "" else n.text?.toString().orEmpty(),
            desc = n.contentDescription?.toString().orEmpty(),
            hint = (n.hintText ?: n.labeledBy?.text)?.toString().orEmpty().ifEmpty { if (n.isShowingHintText) n.text?.toString().orEmpty() else "" },
            id = n.viewIdResourceName.orEmpty(), click = n.isClickable, edit = n.isEditable, scroll = n.isScrollable, check = n.isCheckable, checked = @Suppress("DEPRECATION") n.isChecked,
            password = secret, enabled = n.isEnabled, maxLen = n.maxTextLength, area = r.width().toLong() * r.height(),
            kids = if (secret) emptyList() else (0 until n.childCount).mapNotNull { i -> n.getChild(i)?.let { copy(it, out, depth + 1) } },
        )
    }

    /** A password made visible with the eye button is no longer flagged by Android, but its field still says what it is. */
    private fun shownPassword(n: AccessibilityNodeInfo) = n.isEditable &&
        n.inputType and (InputType.TYPE_MASK_CLASS or InputType.TYPE_MASK_VARIATION) == (InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD)

    private fun label(pkg: String) = runCatching { ctx.packageManager.run { getApplicationLabel(getApplicationInfo(pkg, 0)).toString() } }.getOrDefault("another app")

    override fun launch(pkg: String): Boolean {
        val i = ctx.packageManager.getLaunchIntentForPackage(pkg) ?: return false
        return start(i)
    }

    override fun resolve(req: DirectRequest): List<ResolvedHandler> {
        val pm = ctx.packageManager
        val intent = ScreenIntents.probeIntent(req)
        val defPkg = pm.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)
            ?.activityInfo?.packageName
            ?.takeUnless { it == "android" || it == "com.android.intentresolver" }
        return pm.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY)
            .filter { it.activityInfo.exported }
            .distinctBy { it.activityInfo.packageName }
            .map { info ->
                val pkg = info.activityInfo.packageName
                val appLabel = info.loadLabel(pm).toString().ifBlank { label(pkg) }
                ResolvedHandler(pkg, appLabel, pkg == defPkg)
            }
    }

    override fun startDirect(req: DirectRequest, pkg: String): Boolean =
        start(ScreenIntents.buildIntent(req, pkg))

    override fun ended(e: Ending) { service?.overlay?.end(e) }
    override fun inFront() = ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)

    override fun toApp(chat: String) { if (chat.isNotBlank()) Links.wanted.value = Place.Chat(chat); start(Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)) }

    /** Started from the service, because Android lets an accessibility service open an app from the background. */
    private fun start(i: Intent) = runCatching { (service ?: ctx).startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess

    override fun tap(key: Int): Boolean {
        var n = nodes.getOrNull(key)
        for (i in 0..3) { if (n == null) return false; if (n.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true; n = n.parent }
        return false
    }

    override fun type(key: Int, text: String): Boolean {
        val n = nodes.getOrNull(key) ?: return false
        // The last check is on the live node: the copy this came from is a moment old.
        if (n.isPassword || shownPassword(n)) return false
        n.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        return n.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text) })
    }

    override fun enter(key: Int): Boolean {
        val n = nodes.getOrNull(key) ?: return false
        n.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        return Build.VERSION.SDK_INT >= 30 && n.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
    }

    override fun scroll(key: Int, down: Boolean): Boolean =
        nodes.getOrNull(key)?.performAction(if (down) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD) == true

    override fun back() = service?.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK) == true

    override fun tell(title: String, text: String) = ScreenNotice.tell(ctx, title, text)

    companion object {
        private const val MAX_DEPTH = 60
        private const val MAX_NODES = 1_500

        fun installed(ctx: Context): List<Pair<String, String>> {
            val pm = ctx.packageManager
            return pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
                .map { it.activityInfo.packageName to it.loadLabel(pm).toString() }.distinctBy { it.first }.sortedBy { it.second.lowercase() }
        }
    }
}
