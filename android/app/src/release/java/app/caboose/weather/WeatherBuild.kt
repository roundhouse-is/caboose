package app.caboose.weather

import android.content.Context
import android.content.Intent
import app.caboose.ui.ChatVm

/** Release builds ignore the weather screenshot seed. */
object WeatherBuild {
    fun prep(ctx: Context, intent: Intent): String? = null
    fun read(ctx: Context, intent: Intent, chat: ChatVm): String? = null
}
