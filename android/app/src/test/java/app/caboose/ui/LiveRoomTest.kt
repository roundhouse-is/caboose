package app.caboose.ui

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.float
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** Who gets the height in Live, by the vectors that the iPhone reads too. */
class LiveRoomTest {
    private val all = Json.parseToJsonElement(javaClass.getResource("/live-room.json")!!.readText()).jsonObject
    private fun each(name: String) = all[name]!!.jsonArray.map { it.jsonObject }
    private fun JsonObject.f(k: String) = this[k]!!.jsonPrimitive.float

    @Test fun theRoomIsGivenAsOnTheOtherPhone() {
        assertTrue(each("cases").size > 9)
        for (c in each("cases")) {
            val want = LiveRoom.Place(c["shown"]!!.jsonPrimitive.boolean, c.f("top"), c.f("words"), c.f("more"))
            assertEquals(c["name"].toString(), want, LiveRoom.place(c.f("room"), c.f("picture"), c.f("tag"), c.f("line"), c["lines"]!!.jsonPrimitive.int, c.f("asks"), c.f("rest")))
        }
        for (s in each("sizes")) { assertEquals(s.f("dial"), LiveRoom.dial(s.f("window"), s["big"]!!.jsonPrimitive.boolean), 0f); assertEquals(s["lines"]!!.jsonPrimitive.int, LiveRoom.lines(s.f("window"))) }
        for (m in each("most")) assertEquals(m.f("most"), LiveRoom.most(m.f("room"), m.f("tag"), m.f("line"), m.getValue("big").jsonPrimitive.boolean), 0.01f)
    }

    /** The words that a person reads do not get another size or place because more of them come. */
    @Test fun anAnswerThatGrowsIsTheSameAnswer() {
        val a = LiveAnswer("The first train"); val b = a.next("The first train leaves at eight.")
        assertSame(a, b); assertTrue(b.grew); assertEquals("The first train", b.first)
        val c = b.next("You change once."); assertNotSame(b, c); assertFalse(c.grew)
        assertFalse("nothing was there yet", LiveAnswer("").next("Hello").grew)
    }

    @Test fun cardTapGuardBlocksEarlyAllowOnly() {
        assertTrue(allowCardTap(false, 1_000L, 1_000L))
        assertFalse(allowCardTap(true, 1_000L, 1_000L))
        assertFalse(allowCardTap(true, 1_000L, 1_299L))
        assertTrue(allowCardTap(true, 1_000L, 1_300L))
        assertTrue(allowCardTap(true, 1_000L, 2_000L))
    }

    @Test fun tightLiveCardScalesDownAtLargeText() {
        assertEquals(1f, cardFontScale(1f, 150f, 457, short = false), 0f)
        assertEquals(2f, cardFontScale(2f, 300f, 457, short = false), 0f)
        assertEquals(1.3f, cardFontScale(2f, 220f, 457, short = false), 0f)
        assertEquals(1f, cardFontScale(2f, 163f, 457, short = false), 0f)
        assertEquals(2f, cardFontScale(2f, 220f, 609, short = false), 0f)
        assertEquals(2f, cardFontScale(2f, 220f, 360, short = true), 0f)
    }

    @Test fun singleEdgeFadeIsTallerOnTwoLineView() {
        assertEquals(20f to 0f, fadeEdges(60f, 50f, 0f, 28f))
        assertEquals(0f to 20f, fadeEdges(60f, 0f, 50f, 28f))
        assertEquals(12f to 12f, fadeEdges(60f, 50f, 50f, 28f))
        assertEquals(28f to 0f, fadeEdges(120f, 80f, 0f, 28f))
        assertEquals(0f to 0f, fadeEdges(60f, 0f, 0f, 28f))
    }

    @Test fun nonDragScrollBackHoldsFollowWords() {
        assertEquals(true to 100, followScrollStep(value = 40, lastAuto = 100, maxValue = 120, autoScrolling = false))
        assertEquals(false to 100, followScrollStep(value = 40, lastAuto = 100, maxValue = 120, autoScrolling = true))
        val (clampedAway, clampedLast) = followScrollStep(value = 40, lastAuto = 100, maxValue = 40, autoScrolling = false)
        assertFalse(clampedAway)
        assertEquals(40, clampedLast)
        assertEquals(false to 40, followScrollStep(value = 40, lastAuto = clampedLast, maxValue = 60, autoScrolling = false))
        assertEquals(false to 100, followScrollStep(value = 100, lastAuto = 100, maxValue = 120, autoScrolling = false))
    }

    @Test fun dialPlacementNeverClipsTopWhenStripIsCompressed() {
        assertEquals(0, liveDialTop(strip = 80, high = 96, dialHeight = 96))
        assertEquals(0, liveDialTop(strip = 96, high = 96, dialHeight = 120))
        assertEquals(0, liveDialTop(strip = 96, high = 96, dialHeight = 96))
        assertEquals(12, liveDialTop(strip = 120, high = 96, dialHeight = 96))
        assertEquals(6, liveDialTop(strip = 120, high = 96, dialHeight = 108))
    }

    /** Working row (56/72) and picture card (236 normal) keep word top and at least 3 lines (2 under 700). */
    @Test fun richRowsPreserveWordTopAndMinimumLines() {
        val work = LiveRoom.place(600f, 96f, 60f, 35f, 3, 0f, LiveRich.ROW)
        assertEquals(LiveRoom.Place(true, 110f, 420f, 56f), work)
        val workTwo = LiveRoom.place(600f, 96f, 60f, 35f, 3, 0f, LiveRich.ROW_TWO)
        assertEquals(LiveRoom.Place(true, 110f, 404f, 72f), workTwo)
        val pic = LiveRoom.place(600f, 96f, 60f, 35f, 3, 0f, LiveRich.PICTURE_MAX + 40f)
        assertEquals(LiveRoom.Place(true, 110f, 240f, 236f), pic)
        assertTrue(pic.words >= 3f * 35f)
        val small = LiveRoom.place(420f, 72f, 52f, 30f, 2, 0f, LiveRich.PICTURE_LOW + 40f)
        assertEquals(LiveRoom.Place(true, 86f, 140f, 180f), small)
        assertTrue(small.words >= 2f * 30f)

        // When the docs lane populates `rich` in live-room.json, assert exact parity.
        all["rich"]?.jsonObject?.let { r ->
            assertEquals(r.f("cardGap"), LiveRich.CARD_GAP, 0f)
            assertEquals(r.f("row"), LiveRich.ROW, 0f)
            assertEquals(r.f("rowTwo"), LiveRich.ROW_TWO, 0f)
            assertEquals(r.f("rowThumb"), LiveRich.ROW_THUMB, 0f)
            assertEquals(r.f("pictureMax"), LiveRich.PICTURE_MAX, 0f)
            assertEquals(r.f("pictureLow"), LiveRich.PICTURE_LOW, 0f)
            assertEquals(r.f("pictureBig"), LiveRich.PICTURE_BIG, 0f)
            assertEquals(r.f("pictureMin"), LiveRich.PICTURE_MIN, 0f)
            assertEquals(r.f("pictureBadgeInset"), LiveRich.PICTURE_BADGE_INSET, 0f)
            assertEquals(r["workWaitMs"]!!.jsonPrimitive.int.toLong(), LiveRich.WORK_WAIT_MS)
            assertEquals(r["workStillMs"]!!.jsonPrimitive.int.toLong(), LiveRich.WORK_STILL_MS)
            assertEquals(r["workLongMs"]!!.jsonPrimitive.int.toLong(), LiveRich.WORK_LONG_MS)
            assertEquals(r["stoppedShowMs"]!!.jsonPrimitive.int.toLong(), LiveRich.STOPPED_SHOW_MS)
        }
    }
}
