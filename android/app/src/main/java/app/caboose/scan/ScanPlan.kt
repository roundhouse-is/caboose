package app.caboose.scan

data class ScanRequest(val pageLimit: Int, val wantPdf: Boolean)

enum class ScanPath { GoogleScanner, PlainCamera }

enum class LaunchResult { Ok, Cancelled, Error }

enum class ScanOutcome { Delivered, Cancelled, Fallback }

object ScanWords {
    const val SECTION = "Scanning"
    const val TITLE = "Scan papers with Google's scanner"
    const val DETAIL = "Pictures stay on this phone. Google gets your device model, app version, an installation ID, timings and errors. Off uses the plain camera."
    const val ABOUT_SECTION = "Scanning papers on this phone"
    const val ABOUT_BODY = "Google ML Kit Document Scanner is proprietary software from Google. When it is on, Google gets your device model, app version, an installation ID, timings and errors. Pictures stay on this phone."
    const val TERMS_LABEL = "ML Kit terms"
    const val TERMS_URL = "https://developers.google.com/ml-kit/terms"
}

/** Pure rules for choosing the document scanner path, pre-installing, and mapping scan results. */
object ScanPlan {
    /** When the setting is off, do not touch Play services or ML Kit at all. */
    fun shouldCheckPlayServices(settingOn: Boolean): Boolean = settingOn

    fun shouldWarmUp(settingOn: Boolean, playServicesReady: Boolean, started: Boolean): Boolean =
        settingOn && playServicesReady && !started

    fun choose(
        settingOn: Boolean,
        playServicesReady: Boolean,
        moduleAvailable: Boolean?,
        launchFailed: Boolean = false,
    ): ScanPath = when {
        !settingOn || !playServicesReady || launchFailed -> ScanPath.PlainCamera
        moduleAvailable == false -> ScanPath.PlainCamera
        else -> ScanPath.GoogleScanner
    }

    fun outcome(result: LaunchResult, pageCount: Int, hasPdf: Boolean): ScanOutcome = when (result) {
        LaunchResult.Cancelled -> ScanOutcome.Cancelled
        LaunchResult.Error -> ScanOutcome.Fallback
        LaunchResult.Ok -> if (pageCount > 0 || hasPdf) ScanOutcome.Delivered else ScanOutcome.Fallback
    }

    fun requestForChat(remainingSlots: Int): ScanRequest =
        ScanRequest(pageLimit = remainingSlots.coerceAtLeast(1), wantPdf = false)

    fun requestForBill(maxPages: Int): ScanRequest =
        ScanRequest(pageLimit = maxPages.coerceAtLeast(1), wantPdf = true)

    fun requestForPaper(maxPages: Int): ScanRequest =
        ScanRequest(pageLimit = maxPages.coerceAtLeast(1), wantPdf = true)

    fun requestForReceipt(maxPages: Int): ScanRequest =
        ScanRequest(pageLimit = maxPages.coerceAtLeast(1), wantPdf = true)

    fun <T> paperInputs(pdf: T?, pages: List<T>, pageLimit: Int): List<T> =
        if (pdf != null) listOf(pdf) else pages.take(pageLimit.coerceAtLeast(1))
}
