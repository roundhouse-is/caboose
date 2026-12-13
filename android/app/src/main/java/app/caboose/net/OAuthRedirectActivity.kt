package app.caboose.net

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import app.caboose.MainActivity

/** Receives `app.caboose:/oauth`, hands it to [McpAuth] and returns to the app. No UI. */
class OAuthRedirectActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        intent?.dataString?.let { McpAuth.get(this).completeInBackground(it) }
        startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
        finish()
    }
}
