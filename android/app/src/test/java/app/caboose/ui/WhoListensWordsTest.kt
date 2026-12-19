package app.caboose.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class WhoListensWordsTest {
    @Test fun aServerWithoutANameIsYourServer() {
        assertEquals("Your voice goes to your server.", WhoListensWords.goes(""))
        assertEquals("Your voice goes to Harbor.", WhoListensWords.goes("Harbor"))
        assertEquals("Your server does not listen.", WhoListensWords.silent(" "))
        assertEquals("Harbor does not listen.", WhoListensWords.silent("Harbor"))
    }
}
