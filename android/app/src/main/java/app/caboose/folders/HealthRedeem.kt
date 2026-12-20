package app.caboose.folders

import android.content.Context

/** Germany E-Rezept redeem resolution (pure logic + Android app launcher). */
object HealthRedeem {
    const val GEMATIK_PKG = "de.gematik.ti.erp.app"
    const val GEMATIK_URL = "https://erezept.gematik.de/open"

    data class AndroidAction(val pkg: String?, val button: String?, val line: String)

    fun android(savedPkg: String, savedName: String, isInstalled: (String) -> Boolean): AndroidAction {
        val pkg = savedPkg.trim()
        if (pkg.isNotEmpty() && isInstalled(pkg)) {
            val label = savedName.trim().ifEmpty { pkg }
            return AndroidAction(pkg, HealthWords.openApp(label), "")
        }
        if (isInstalled(GEMATIK_PKG)) {
            return AndroidAction(GEMATIK_PKG, HealthWords.OPEN_EREZEPT_APP, "")
        }
        return AndroidAction(null, null, HealthWords.TAKE_CARD_ONLY)
    }

    fun choiceLabel(savedPkg: String, savedName: String, isInstalled: (String) -> Boolean): String {
        val pkg = savedPkg.trim()
        if (pkg.isNotEmpty() && isInstalled(pkg)) return savedName.trim().ifEmpty { pkg }
        if (isInstalled(GEMATIK_PKG)) return HealthWords.EREZEPT_APP_NAME
        return HealthWords.WITH_YOUR_CARD
    }

    fun open(ctx: Context, pkg: String): Boolean = HealthApps.open(ctx, pkg)
}
