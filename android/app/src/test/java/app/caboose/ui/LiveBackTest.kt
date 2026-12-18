package app.caboose.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class LiveBackTest {
    @Test fun anOpenSheetClosesFirst() {
        assertEquals(LiveBack.Sheet, liveBackAction(sheetOpen = true, questionWaiting = false))
        assertEquals(LiveBack.Sheet, liveBackAction(sheetOpen = true, questionWaiting = true))
    }

    @Test fun aWaitingQuestionIsNeverAnsweredByBack() {
        assertEquals(LiveBack.Question, liveBackAction(sheetOpen = false, questionWaiting = true))
    }

    @Test fun otherwiseBackEndsTheTalk() {
        assertEquals(LiveBack.End, liveBackAction(sheetOpen = false, questionWaiting = false))
    }
}
