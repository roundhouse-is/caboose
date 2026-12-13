package app.caboose.messages

import android.app.Activity
import android.app.ActivityOptions
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.widget.Toast

/** Opens what a tap on another app's notification would have opened. False when that app has withdrawn it. */
fun openOriginal(ctx: Context, open: PendingIntent?): Boolean {
    val opts = if (Build.VERSION.SDK_INT >= 34) ActivityOptions.makeBasic().setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED).toBundle() else null
    return try { open?.send(ctx, 0, null, null, null, null, opts); open != null } catch (_: PendingIntent.CanceledException) { false }
}

/**
 * "Open chat" on a notice. It has no screen of its own. An activity, not a receiver: Android blocks a receiver from
 * starting a screen after a notification tap.
 */
class OpenChatActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        @Suppress("DEPRECATION")
        if (savedInstanceState == null && !openOriginal(this, intent.getParcelableExtra(X_OPEN))) Toast.makeText(this, "That notice is gone. Open ${intent.getStringExtra(X_APP)}.", Toast.LENGTH_LONG).show()
        finish()
    }

    companion object {
        private const val X_OPEN = "open"
        private const val X_APP = "app"

        fun pending(ctx: Context, code: Int, app: MsgApp, open: PendingIntent?): PendingIntent = PendingIntent.getActivity(ctx, code,
            Intent(ctx, OpenChatActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra(X_OPEN, open).putExtra(X_APP, if (app == MsgApp.Sms) "your messages app" else Say.app(app)),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }
}
