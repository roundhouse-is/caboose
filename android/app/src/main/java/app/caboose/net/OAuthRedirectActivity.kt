package app.caboose.net

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import app.caboose.MainActivity

/** Receives `is.roundhouse.caboose:/oauth`, hands it to the Drive or mail sign-in that started it or else to [McpAuth], and returns to the app. No UI. */
class OAuthRedirectActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        intent?.dataString?.let { if (!app.caboose.drive.DriveSignIn.handle(this, it) && !app.caboose.mail.MailSignIn.handle(this, it)) McpAuth.get(this).completeInBackground(it) }
        startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
        finish()
    }
}
