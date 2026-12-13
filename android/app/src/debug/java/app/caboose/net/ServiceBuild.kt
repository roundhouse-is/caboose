package app.caboose.net

import android.content.Context
import android.content.Intent

/** Debug builds can use a stand-in for all services, named by the launch extra `svc_base`. It is kept, because a server saved with that address has to stay one. */
object ServiceBuild {
    private const val FILE = "services_debug"
    @Volatile var base = ""
    /** Cleared by `svc_no_listener`, to see what happens on a phone that lets no app listen. */
    @Volatile var listens = true

    fun attach(ctx: Context) { base = ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).getString("base", "").orEmpty() }

    fun read(ctx: Context, intent: Intent) {
        intent.getStringExtra("svc_base")?.trimEnd('/')?.let { ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putString("base", it).apply(); base = it }
        if (intent.hasExtra("svc_no_listener")) listens = !intent.getBooleanExtra("svc_no_listener", false)
    }
}
