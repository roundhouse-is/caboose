package app.caboose.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class LiveBackTest {
    @Test fun `back closes an open sheet first`() = assertEquals(LiveBack.Sheet, liveBackAction(sheetOpen = true))
    @Test fun `without a sheet it ends the talk, also while a card waits`() = assertEquals(LiveBack.End, liveBackAction(sheetOpen = false))
}
