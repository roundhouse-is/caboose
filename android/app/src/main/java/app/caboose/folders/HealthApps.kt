package app.caboose.folders

import android.content.Context
import android.content.Intent
import android.net.Uri

/** Helper for listing and opening installed apps on Android without touching bills/. */
object HealthApps {
    data class App(val id: String, val name: String)

    fun launchable(ctx: Context): List<App> {
        val pm = ctx.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return pm.queryIntentActivities(intent, 0)
            .distinctBy { it.activityInfo.packageName }
            .filter { it.activityInfo.packageName != ctx.packageName }
            .map { r -> App(r.activityInfo.packageName, r.loadLabel(pm).toString()) }
            .sortedBy { it.name.lowercase() }
    }

    fun installed(ctx: Context, pkg: String): Boolean {
        if (pkg.isBlank()) return false
        return ctx.packageManager.getLaunchIntentForPackage(pkg) != null
    }

    fun label(ctx: Context, pkg: String): String {
        if (pkg.isBlank()) return ""
        return runCatching {
            val pm = ctx.packageManager
            val info = pm.getApplicationInfo(pkg, 0)
            pm.getApplicationLabel(info).toString()
        }.getOrDefault("")
    }

    fun open(ctx: Context, pkg: String): Boolean {
        if (pkg.isBlank()) return false
        val intent = ctx.packageManager.getLaunchIntentForPackage(pkg) ?: return false
        return runCatching { ctx.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess
    }

    fun openLinkInPackage(ctx: Context, pkg: String, url: String): Boolean {
        if (pkg.isBlank() || url.isBlank()) return false
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).setPackage(pkg).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching { ctx.startActivity(intent) }.isSuccess
    }
}
