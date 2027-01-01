package app.caboose.agent

import android.app.Activity
import android.os.Build
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.File
import java.util.WeakHashMap

/**
 * Coordinates `Activity.setRecentsScreenshotEnabled` (API 33+) across health locks and temporary chats.
 * Never sets `FLAG_SECURE`, so user screenshots keep working.
 */
object RecentsGuard {
    private val owners = WeakHashMap<Activity, MutableSet<String>>()

    /** Marks [owner] active or inactive for [activity] and updates recents screenshot capture. */
    @Synchronized
    fun set(activity: Activity, owner: String, active: Boolean, api: Int = Build.VERSION.SDK_INT) {
        if (api < 33) return
        val set = if (active) owners.getOrPut(activity) { mutableSetOf() } else owners[activity] ?: return
        val changed = if (active) set.add(owner) else set.remove(owner)
        if (!changed) return
        if (set.isEmpty()) owners.remove(activity)
        apply(activity, set.isNotEmpty(), api)
    }

    /** Clears all tracked owners for [activity] when it is destroyed. */
    @Synchronized
    fun clear(activity: Activity) {
        owners.remove(activity)
    }

    /** True when at least one owner currently hides [activity] from the app switcher. */
    @Synchronized
    fun isProtected(activity: Activity): Boolean = owners[activity]?.isNotEmpty() == true

    /** Counter-based acquire for composable scopes that hold anonymous lock layers. */
    @Synchronized
    fun acquire(activity: Activity, api: Int = Build.VERSION.SDK_INT): Int {
        val token = "lock:${++seq}"
        set(activity, token, active = true, api = api)
        return seq
    }

    /** Releases a layer previously acquired by [acquire]. */
    @Synchronized
    fun release(activity: Activity, token: Int, api: Int = Build.VERSION.SDK_INT) {
        set(activity, "lock:$token", active = false, api = api)
    }

    @Synchronized
    private fun apply(activity: Activity, hidden: Boolean, api: Int) {
        if (api >= 33 && Build.VERSION.SDK_INT >= 33) activity.setRecentsScreenshotEnabled(!hidden)
    }

    private var seq = 0
}

/**
 * Local and system residue controls for temporary chats (#482):
 * pause-only app-switcher overlay state (never `FLAG_SECURE`), recents snapshot protection,
 * immediate cache cleanup on background/exit, and copy/share warning state for wave-2 UI.
 */
object TempResidue {
    const val TEMP_ROOT = "temp"
    const val OUT_DIR = "out"
    const val OVERLAY_LABEL = "Temporary chat hidden"
    const val USES_FLAG_SECURE = false
    const val SCREENSHOTS_ALLOWED = true

    /** Plain STE-100 statements of OS-level limits for UI panels and docs handoff. */
    object Limits {
        const val CRASH_AND_ANALYTICS = "OS crash logs follow platform rules, not Caboose."
        const val RECENTS_SNAPSHOT =
            "On Android 10 to 12, the system can capture a task snapshot if killed before pause finishes. " +
                "Android 13 and newer hide recents screenshots while keeping user screenshots working."
        const val CLIPBOARD_AND_SHARE =
            "Anything you copy, share, save, or screenshot leaves temporary chat and stays outside Caboose."
        const val HARD_KILL =
            "A hard kill can leave temporary cache files until the next app start sweeps them."
        const val PDF_METADATA =
            "In-place PDF scrubbing clears Info dictionaries and XMP streams. " +
                "Metadata inside compressed object streams (PDF 1.5+ ObjStm) is not rewritten in place."
        const val FORM_OCR =
            "Locked form fields are masked before sending when phone OCR finds their label. " +
                "Handwriting or missed OCR labels may still appear in extracted text or page images."
        const val HEIF_METADATA =
            "HEIC and HEIF files are re-encoded upright without metadata when saved or shared, " +
                "and refused if the phone cannot decode them."
    }

    enum class ExportKind { COPY, SHARE, SAVE }

    data class CopyShareWarning(
        val id: Long,
        val kind: ExportKind,
        val title: String,
        val body: String,
        val actionLabel: String = "Continue",
        val cancelLabel: String = "Cancel",
        val onConfirm: (() -> Unit)? = null,
    )

    data class State(
        val temporaryActive: Boolean = false,
        val appPaused: Boolean = false,
        val overlayVisible: Boolean = false,
        val recentsHidden: Boolean = false,
        val shareHandoffActive: Boolean = false,
        val lastCacheWipeAt: Long = 0L,
        val copyShareWarning: CopyShareWarning? = null,
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    @Volatile
    internal var activeTempDir: File? = null
        private set

    internal var clock: () -> Long = System::currentTimeMillis
    private var warningSeq = 0L

    /** Owner choice 5: never set `WindowManager.LayoutParams.FLAG_SECURE` for temporary chats. */
    fun flagSecureAllowed(): Boolean = false

    /** Pause-only overlay shows strictly when a temporary chat is open and the activity is paused. */
    fun shouldShowOverlay(temporaryActive: Boolean, appPaused: Boolean): Boolean =
        temporaryActive && appPaused

    /** Android 13+ hides app-switcher snapshots without blocking user screenshots. */
    fun recentsScreenshotHidden(api: Int, temporaryActive: Boolean): Boolean =
        api >= 33 && temporaryActive

    /** Builds the short STE-100 warning shown when content leaves a temporary chat. */
    fun warningFor(id: Long, kind: ExportKind, onConfirm: (() -> Unit)? = null): CopyShareWarning =
        when (kind) {
            ExportKind.COPY -> CopyShareWarning(
                id = id,
                kind = kind,
                title = "Copy outside chat?",
                body = "Other apps can read the clipboard. It stays after this chat closes.",
                onConfirm = onConfirm,
            )
            ExportKind.SHARE -> CopyShareWarning(
                id = id,
                kind = kind,
                title = "Share outside chat?",
                body = "The app you pick gets its own copy. Caboose cannot delete it later.",
                onConfirm = onConfirm,
            )
            ExportKind.SAVE -> CopyShareWarning(
                id = id,
                kind = kind,
                title = "Save outside chat?",
                body = "Saved files stay on this phone after this chat closes.",
                onConfirm = onConfirm,
            )
        }

    /** Records that a temporary chat session started with cache folder [dir]. */
    fun onTemporaryStarted(dir: File) {
        activeTempDir = dir
        _state.update {
            it.copy(
                temporaryActive = true,
                overlayVisible = shouldShowOverlay(temporaryActive = true, appPaused = it.appPaused),
                recentsHidden = true,
                shareHandoffActive = false,
            )
        }
    }

    /** Clears state and wipes [dir] plus any inactive sibling temp directories. */
    fun onTemporaryEnded(cacheDir: File, dir: File? = activeTempDir): Int {
        if (dir == null || samePath(dir, activeTempDir)) activeTempDir = null
        dir?.deleteRecursively()
        val removed = wipeTempCache(cacheDir, activeDir = activeTempDir, keepOutFiles = false)
        PageReading.forgetPictures()
        val now = clock()
        _state.update {
            val active = activeTempDir != null
            it.copy(
                temporaryActive = active,
                overlayVisible = shouldShowOverlay(active, it.appPaused),
                recentsHidden = active,
                shareHandoffActive = false,
                lastCacheWipeAt = now,
                copyShareWarning = if (active) it.copyShareWarning else null,
            )
        }
        return removed
    }

    /**
     * Marks the activity paused or leaving so the pause-only overlay covers the screen before
     * the system captures an app-switcher thumbnail. Never sets `FLAG_SECURE`.
     */
    fun onPause() {
        _state.update {
            it.copy(
                appPaused = true,
                overlayVisible = shouldShowOverlay(it.temporaryActive, appPaused = true),
            )
        }
    }

    /** Clears the pause-only overlay and any finished external share handoff flag on resume. */
    fun onResume() {
        _state.update {
            it.copy(
                appPaused = false,
                overlayVisible = false,
                shareHandoffActive = false,
            )
        }
    }

    /**
     * Called on backgrounding (`onStop` when not rotating, or `onTrimMemory` under background pressure).
     * Wipes inactive temp chat folders immediately and removes temporary `out/` share copies unless
     * an external share handoff is actively open. The active session folder stays intact so transient
     * `TakePicture`, document picker, and scanner returns do not lose in-flight attachments.
     */
    fun onBackground(cacheDir: File, keepOutFiles: Boolean = _state.value.shareHandoffActive): Int {
        val removed = wipeTempCache(cacheDir, activeDir = activeTempDir, keepOutFiles = keepOutFiles)
        val now = clock()
        _state.update {
            it.copy(
                appPaused = true,
                overlayVisible = shouldShowOverlay(it.temporaryActive, appPaused = true),
                lastCacheWipeAt = now,
            )
        }
        return removed
    }

    /** Wipes all temporary cache folders unconditionally on activity finish or ViewModel clear. */
    fun onTerminate(cacheDir: File): Int {
        activeTempDir = null
        val removed = wipeAllTempCache(cacheDir)
        PageReading.forgetPictures()
        val now = clock()
        _state.update {
            State(
                temporaryActive = false,
                appPaused = it.appPaused,
                overlayVisible = false,
                recentsHidden = false,
                shareHandoffActive = false,
                lastCacheWipeAt = now,
                copyShareWarning = null,
            )
        }
        return removed
    }

    /** Marks that a temporary chat share sheet is launching so `onStop` preserves `out/` for that handoff. */
    fun markShareHandoff(active: Boolean) {
        _state.update { it.copy(shareHandoffActive = active) }
    }

    /**
     * Applies platform recents screenshot hiding (API 33+) through [RecentsGuard].
     * Never enables `FLAG_SECURE` and never calls `finishAndRemoveTask()`.
     */
    fun syncRecentsProtection(activity: Activity, active: Boolean, api: Int = Build.VERSION.SDK_INT) {
        RecentsGuard.set(activity, "temp-chat", active, api)
    }

    /**
     * Requests a wave-2 confirmation warning before exporting content from a temporary chat.
     * In ordinary chats runs [onConfirm] immediately and returns false.
     */
    fun requestCopyShareWarning(
        kind: ExportKind,
        temporary: Boolean,
        onConfirm: () -> Unit,
    ): Boolean {
        if (!temporary) {
            onConfirm()
            return false
        }
        val warning = warningFor(++warningSeq, kind, onConfirm)
        _state.update { it.copy(copyShareWarning = warning) }
        return true
    }

    /** Confirms the pending warning, marks share handoff when sharing, and runs its action once. */
    fun confirmCopyShareWarning() {
        val current = _state.value.copyShareWarning ?: return
        _state.update {
            it.copy(
                copyShareWarning = null,
                shareHandoffActive = if (current.kind == ExportKind.SHARE) true else it.shareHandoffActive,
            )
        }
        current.onConfirm?.invoke()
    }

    /** Dismisses the pending warning without copying, sharing, or saving. */
    fun dismissCopyShareWarning() {
        _state.update { it.copy(copyShareWarning = null) }
    }

    /** Non-blocking notice state hook for wave-2 UI when a temporary copy/share occurs. */
    fun recordExport(kind: ExportKind, temporary: Boolean) {
        if (!temporary) return
        if (kind == ExportKind.SHARE) markShareHandoff(true)
        val warning = warningFor(++warningSeq, kind, onConfirm = null)
        _state.update { it.copy(copyShareWarning = warning) }
    }

    /** Deletes inactive temporary session folders under `cacheDir/temp`, and `activeDir/out` unless [keepOutFiles]. */
    fun wipeTempCache(cacheDir: File, activeDir: File? = null, keepOutFiles: Boolean = false): Int {
        val root = File(cacheDir, TEMP_ROOT)
        if (!root.exists()) return 0
        var removed = 0
        if (activeDir == null) {
            root.listFiles().orEmpty().forEach { entry ->
                if (entry.deleteRecursively()) removed++
            }
            if (root.delete()) removed++
            return removed
        }
        root.listFiles().orEmpty().forEach { entry ->
            if (!samePath(entry, activeDir)) {
                if (entry.deleteRecursively()) removed++
            } else if (!keepOutFiles) {
                val out = File(entry, OUT_DIR)
                if (out.exists() && out.deleteRecursively()) removed++
            }
        }
        return removed
    }

    /** Deletes the entire `cacheDir/temp` directory tree immediately. */
    fun wipeAllTempCache(cacheDir: File): Int {
        val root = File(cacheDir, TEMP_ROOT)
        if (!root.exists()) return 0
        var removed = 0
        root.listFiles().orEmpty().forEach { if (it.deleteRecursively()) removed++ }
        if (root.deleteRecursively()) removed++
        return removed
    }

    /** Resets in-memory state for unit tests. */
    internal fun resetForTest() {
        activeTempDir = null
        clock = System::currentTimeMillis
        warningSeq = 0L
        _state.value = State()
    }

    private fun samePath(a: File, b: File?): Boolean {
        if (b == null) return false
        return runCatching { a.canonicalPath == b.canonicalPath }.getOrElse { a.absolutePath == b.absolutePath }
    }
}
