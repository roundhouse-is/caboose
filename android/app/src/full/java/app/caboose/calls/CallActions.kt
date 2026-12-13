package app.caboose.calls

import android.app.Activity
import android.app.ActivityOptions
import android.app.PendingIntent
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.widget.Toast

/** Hands over to the user's own apps. Each ends with a draft or a filled dial pad: the user presses Send or Call there. */
object CallActions {
    const val SHEET = "app.caboose.call.SHEET"
    const val TEXT = "app.caboose.call.TEXT"
    const val BACK = "app.caboose.call.BACK"
    const val REMIND = "app.caboose.call.REMIND_ME"
    const val OPEN = "app.caboose.call.OPEN"
    const val NUMBER = "app.caboose.call.NUMBER"
    const val X_APP = "app"
    const val X_COUNT = "count"
    const val X_AT = "at"
    const val X_OPEN = "open"

    /** An activity, not a receiver: Android blocks a receiver from starting a screen after a notification tap. */
    fun pending(ctx: Context, action: String, id: String, app: CallApp, count: Int, at: Long, open: PendingIntent?): PendingIntent {
        val target = if (action == SHEET || action == REMIND) CallSheetActivity::class.java else CallActionActivity::class.java
        val i = Intent(ctx, target).setAction(action).setData(CallAlarms.personUri(id)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra(X_APP, app.name).putExtra(X_COUNT, count).putExtra(X_AT, at).putExtra(X_OPEN, open)
        return PendingIntent.getActivity(ctx, 0, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    fun whatsAppPackage(ctx: Context): String? = listOf("com.whatsapp", "com.whatsapp.w4b")
        .firstOrNull { p -> runCatching { ctx.packageManager.getPackageInfo(p, 0) }.isSuccess }

    /** Opens the draft in WhatsApp or the SMS app. Returns false when no app took it. */
    fun text(ctx: Context, p: CallPerson, text: String, viaWhatsApp: Boolean): Boolean {
        val pkg = if (viaWhatsApp) whatsAppPackage(ctx) else null
        val link = pkg?.let { CallLinks.whatsApp(p.number, text) }
        val i = if (link != null) Intent(Intent.ACTION_VIEW, Uri.parse(link)).setPackage(pkg)
            else Intent(Intent.ACTION_SENDTO, Uri.parse(CallLinks.sms(p.number))).putExtra("sms_body", text)
        val app = if (link != null) "WhatsApp" else "Messages"
        return open(ctx, i, p, if (link != null) CallEvent.ToWhatsApp else CallEvent.ToMessages, "No app took the draft.")
            .also { if (it) toast(ctx, "Draft opened in $app. You press Send.") }
    }

    fun callBack(ctx: Context, p: CallPerson): Boolean =
        open(ctx, Intent(Intent.ACTION_DIAL, Uri.parse(CallLinks.dial(p.number))), p, CallEvent.DialPad, "No phone app found.")

    private fun open(ctx: Context, i: Intent, p: CallPerson, e: CallEvent, fail: String): Boolean = try {
        ctx.startActivity(i)
        CallStore.get(ctx).add(CallLog(System.currentTimeMillis(), p.name, e)); true
    } catch (_: ActivityNotFoundException) { toast(ctx, fail); false }

    /** Fires what a tap on the phone app's own notice would have opened. */
    fun original(ctx: Context, open: PendingIntent?) {
        val opts = if (Build.VERSION.SDK_INT >= 34) ActivityOptions.makeBasic().setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED).toBundle() else null
        try { if (open == null) toast(ctx, "That notice is gone.") else open.send(ctx, 0, null, null, null, null, opts) } catch (_: PendingIntent.CanceledException) { toast(ctx, "That notice is gone.") }
    }

    fun toast(ctx: Context, s: String) = Toast.makeText(ctx, s, Toast.LENGTH_LONG).show()

    @Suppress("DEPRECATION")
    fun openOf(i: Intent): PendingIntent? = i.getParcelableExtra(X_OPEN)
    fun appOf(i: Intent) = CallApp.entries.firstOrNull { it.name == i.getStringExtra(X_APP) } ?: CallApp.Phone
}

/** Runs one card action and closes. It has no screen of its own. */
class CallActionActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val id = intent.data?.schemeSpecificPart.orEmpty()
        val p = CallStore.get(this).person(id)
        CallCards.endMissed(this, id); CallCards.endReminder(this, id)
        if (savedInstanceState == null) when {
            p == null -> CallActions.toast(this, "This person is no longer picked.")
            intent.action == CallActions.TEXT -> CallActions.text(this, p, Templates.first, CallActions.appOf(intent) == CallApp.WhatsApp)
            intent.action == CallActions.BACK -> CallActions.callBack(this, p)
            intent.action == CallActions.OPEN -> CallActions.original(this, CallActions.openOf(intent))
            intent.action == CallActions.NUMBER -> startActivity(Intent(this, CallsActivity::class.java).putExtra(CallsActivity.X_PERSON, id))
        }
        finish()
    }
}
