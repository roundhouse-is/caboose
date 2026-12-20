package app.caboose.scan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScanPlanTest {
    @Test fun settingOffAlwaysUsesPlainCameraAndSkipsWarmUp() {
        assertEquals(ScanPath.PlainCamera, ScanPlan.choose(settingOn = false, playServicesReady = true, moduleAvailable = true))
        assertEquals(ScanPath.PlainCamera, ScanPlan.choose(settingOn = false, playServicesReady = true, moduleAvailable = null))
        assertFalse(ScanPlan.shouldWarmUp(settingOn = false, playServicesReady = true, started = false))
        assertFalse(ScanPlan.shouldCheckPlayServices(settingOn = false))
    }

    @Test fun missingPlayServicesOrModuleFallsBack() {
        assertEquals(ScanPath.PlainCamera, ScanPlan.choose(settingOn = true, playServicesReady = false, moduleAvailable = true))
        assertEquals(ScanPath.PlainCamera, ScanPlan.choose(settingOn = true, playServicesReady = true, moduleAvailable = false))
        assertFalse(ScanPlan.shouldWarmUp(settingOn = true, playServicesReady = false, started = false))
    }

    @Test fun launchFailureFallsBackEvenWhenReady() {
        assertEquals(ScanPath.PlainCamera, ScanPlan.choose(settingOn = true, playServicesReady = true, moduleAvailable = true, launchFailed = true))
        assertEquals(ScanPath.PlainCamera, ScanPlan.choose(settingOn = true, playServicesReady = true, moduleAvailable = null, launchFailed = true))
    }

    @Test fun readySettingUsesGoogleScannerWhenAvailableOrUnchecked() {
        assertTrue(ScanPlan.shouldCheckPlayServices(settingOn = true))
        assertEquals(ScanPath.GoogleScanner, ScanPlan.choose(settingOn = true, playServicesReady = true, moduleAvailable = true))
        assertEquals(ScanPath.GoogleScanner, ScanPlan.choose(settingOn = true, playServicesReady = true, moduleAvailable = null))
    }

    @Test fun warmUpRunsOnceWhenEnabledAndReady() {
        assertTrue(ScanPlan.shouldWarmUp(settingOn = true, playServicesReady = true, started = false))
        assertFalse(ScanPlan.shouldWarmUp(settingOn = true, playServicesReady = true, started = true))
    }

    @Test fun outcomesDistinguishCancelFromFailure() {
        assertEquals(ScanOutcome.Cancelled, ScanPlan.outcome(LaunchResult.Cancelled, pageCount = 0, hasPdf = false))
        assertEquals(ScanOutcome.Fallback, ScanPlan.outcome(LaunchResult.Error, pageCount = 0, hasPdf = false))
        assertEquals(ScanOutcome.Fallback, ScanPlan.outcome(LaunchResult.Ok, pageCount = 0, hasPdf = false))
        assertEquals(ScanOutcome.Delivered, ScanPlan.outcome(LaunchResult.Ok, pageCount = 1, hasPdf = false))
        assertEquals(ScanOutcome.Delivered, ScanPlan.outcome(LaunchResult.Ok, pageCount = 0, hasPdf = true))
    }

    @Test fun requestsMatchFlowLimitsAndFormats() {
        assertEquals(ScanRequest(pageLimit = 4, wantPdf = false), ScanPlan.requestForChat(remainingSlots = 4))
        assertEquals(ScanRequest(pageLimit = 1, wantPdf = false), ScanPlan.requestForChat(remainingSlots = 0))
        assertEquals(ScanRequest(pageLimit = 20, wantPdf = true), ScanPlan.requestForBill(maxPages = 20))
        assertEquals(ScanRequest(pageLimit = 20, wantPdf = true), ScanPlan.requestForPaper(maxPages = 20))
        assertEquals(ScanRequest(pageLimit = 20, wantPdf = true), ScanPlan.requestForReceipt(maxPages = 20))
        assertEquals(ScanRequest(pageLimit = 1, wantPdf = true), ScanPlan.requestForPaper(maxPages = 0))
    }

    @Test fun paperInputsPreferPdfAndClampJpegFallback() {
        assertEquals(listOf("content://scan/doc.pdf"), ScanPlan.paperInputs("content://scan/doc.pdf", listOf("content://scan/1.jpg", "content://scan/2.jpg"), pageLimit = 20))
        assertEquals(listOf("content://scan/1.jpg", "content://scan/2.jpg"), ScanPlan.paperInputs(null, listOf("content://scan/1.jpg", "content://scan/2.jpg", "content://scan/3.jpg"), pageLimit = 2))
    }

    @Test fun transparencyCopyCoversGoogleTelemetryAndNoDashes() {
        val all = listOf(ScanWords.SECTION, ScanWords.TITLE, ScanWords.DETAIL, ScanWords.ABOUT_SECTION, ScanWords.ABOUT_BODY)
        for (text in all) {
            assertFalse("no em-dash in $text", text.contains('\u2014'))
            assertFalse("no en-dash in $text", text.contains('\u2013'))
        }
        assertTrue(ScanWords.DETAIL.contains("Pictures stay on this phone"))
        assertTrue(ScanWords.DETAIL.contains("device model"))
        assertTrue(ScanWords.DETAIL.contains("app version"))
        assertTrue(ScanWords.DETAIL.contains("installation ID"))
        assertTrue(ScanWords.DETAIL.contains("timings"))
        assertTrue(ScanWords.DETAIL.contains("errors"))
    }
}
