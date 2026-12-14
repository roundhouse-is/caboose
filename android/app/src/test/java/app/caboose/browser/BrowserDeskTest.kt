package app.caboose.browser

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class BrowserDeskTest {
    private val desk = BrowserDesk<String> { 2 }
    private val told = ArrayList<String>()
    private suspend fun claim(who: String, site: String) = desk.claim(who, site) { told += "$who ${if (it is Wait.Site) it.site else "room"}" }

    @Test fun tasksOnDifferentSitesRunSideBySide() = runTest { claim("a", "x"); claim("b", "y"); assertEquals(emptyList<String>(), told) }

    @Test fun theSecondTaskOnASiteWaitsForTheFirstToEnd() = runTest(UnconfinedTestDispatcher()) {
        claim("a", "x"); val b = launch { claim("b", "x") }
        assertTrue(b.isActive); assertEquals(listOf("b x"), told)
        claim("a", "z"); assertTrue("a site is kept after the task has gone on from it", b.isActive)
        desk.leave("a"); assertTrue(b.isCompleted)
    }
    @Test fun oneTooManyWaitsForRoomInTheOrderTheyCame() = runTest(UnconfinedTestDispatcher()) {
        claim("a", "x"); claim("b", "y")
        val c = launch { claim("c", "v") }; val d = launch { claim("d", "w") }
        desk.leave("b"); assertTrue(c.isCompleted); assertTrue(d.isActive)
        desk.leave("a"); assertTrue(d.isCompleted)
    }
    @Test fun aTaskThatCannotGoYetHoldsNobodyUp() = runTest(UnconfinedTestDispatcher()) {
        claim("a", "x"); claim("b", "y")
        val c = launch { claim("c", "x") }; val d = launch { claim("d", "w") }
        desk.leave("b"); assertTrue(d.isCompleted); assertTrue(c.isActive)
        c.cancel()
    }
    @Test fun aWaitThatWouldNeverEndIsRefused() = runTest(UnconfinedTestDispatcher()) {
        claim("a", "x"); claim("b", "y"); val a = launch { claim("a", "y") }
        assertEquals("x", runCatching { claim("b", "x") }.exceptionOrNull().let { (it as Stuck).site })
        desk.leave("b"); assertTrue(a.isCompleted)
    }
    @Test fun oneThatWasStoppedNoLongerWaits() = runTest(UnconfinedTestDispatcher()) {
        claim("a", "x"); val b = launch { claim("b", "x") }; val c = async { claim("c", "x") }
        b.cancel(); b.join(); desk.leave("a"); assertTrue(c.isCompleted)
    }
    @Test fun aLinkNeverTakesASiteFromAnotherTask() = runTest {
        claim("a", "x"); claim("b", "y")
        assertFalse(desk.take("a", "y")); assertTrue(desk.take("a", "z")); assertTrue(desk.take("a", "x"))
        assertFalse("only a task at work goes anywhere", desk.take("c", "q"))
    }
    @Test fun hostsThatShareACartAreOneSite() {
        // The list of shared endings is part of OkHttp and needs Android.
        val top = { h: String -> if (h.endsWith(".shop.com")) "shop.com" else null }
        assertEquals("shop.com", BrowserDesk.site("www.shop.com", top)); assertEquals("shop.com", BrowserDesk.site("Pay.Shop.com.", top))
        assertEquals("10.0.2.2", BrowserDesk.site("10.0.2.2", top)); assertEquals("box", BrowserDesk.site("box", top))
    }
}
