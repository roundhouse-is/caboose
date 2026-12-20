package app.caboose.scan

import android.content.Context
import android.content.Intent
import app.caboose.data.Prefs
import app.caboose.folders.Folder
import app.caboose.folders.FolderDesk
import app.caboose.shop.ShopDesk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking

/**
 * Debug builds only: launch extras `seed_scanner` (`settings`, `settings_off`, `chat`, `folder`, `shop`)
 * and `scanner_theme` (`light`, `dark`). All seeded data is invented.
 */
object ScannerBuild {
    fun read(ctx: Context, intent: Intent): String? {
        val mode = intent.getStringExtra("seed_scanner")?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: return null
        val theme = intent.getStringExtra("scanner_theme")?.trim()?.lowercase()?.takeIf { it in setOf("light", "dark") }
        val prefs = Prefs.get(ctx)
        prefs.update { st ->
            val base = if (st.servers.isEmpty()) st.at("http://127.0.0.1:1/", "k").let { at ->
                at.copy(servers = at.servers.map { it.copy(name = "Roundhouse") })
            } else st
            base.copy(
                onboarded = true,
                theme = theme ?: st.theme,
                googleScanner = mode != "settings_off",
            )
        }
        return when (mode) {
            "settings", "settings_off" -> "settings"
            "chat" -> "chat"
            "folder" -> {
                val id = runBlocking(Dispatchers.IO) {
                    val now = System.currentTimeMillis()
                    FolderDesk.dao(ctx).insert(Folder(name = "Laptop repair", state = Folder.KEPT, createdAt = now, checkedAt = now))
                }
                "folder:$id"
            }
            "shop" -> {
                val id = runBlocking(Dispatchers.IO) { ShopDesk.start(ctx) }
                "folder:$id"
            }
            else -> null
        }
    }
}
