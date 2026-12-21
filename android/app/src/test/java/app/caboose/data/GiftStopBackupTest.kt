package app.caboose.data

import app.caboose.shop.GiftDays
import app.caboose.shop.ShopCopy
import app.caboose.shop.ShopGift
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** A gift occasion stopped for good stays stopped after a locked backup is restored, as the gift lists do. */
class GiftStopBackupTest {
    private val mia = GiftDays.Event("cal1", "e1", "Mia's birthday", "2020-01-16")

    private fun doc(gifts: List<ShopGift>) = BackupDoc(
        createdAt = 1_700_000_000_000,
        conversations = emptyList(), messages = emptyList(), memories = emptyList(), automations = emptyList(), servers = emptyList(),
        chatModel = "auto", imageModel = "image", sttModel = "t", ttsModel = "s", ttsVoice = "v", theme = "system", instructions = "",
        toolOn = emptyMap(), toolPerm = emptyMap(), shop = ShopCopy(gifts = gifts),
    )

    private fun rows(gifts: List<ShopGift>) = GiftDays.rows(listOf(mia), setOf("cal1"),
        gifts.map { GiftDays.State(it.eventKey, it.occasion, it.title, it.day, it.person, it.state) }, "2027-01-02")

    @Test fun aStopSurvivesALockedBackupAndHidesTheEventInEveryYear() {
        val stop = ShopGift(id = 7, folderId = 3, occasion = ShopGift.BIRTHDAY, title = "Mia's birthday", day = "", eventKey = GiftDays.key(mia),
            person = "Mia", idea = "", price = "", link = "", state = ShopGift.STOP, createdAt = 1_700_000_000_000)
        val d = doc(listOf(stop))
        val bytes = BackupFiles.pack(d, BackupCodec.headerOf(d, 0, 0, false, true), emptyList(), "a good passphrase")
        val back = BackupFiles.open(bytes, "a good passphrase").doc.shop!!.gifts
        assertEquals(listOf(stop), back)
        assertTrue(rows(back).isEmpty())
        assertEquals(listOf("A gift: Mia's birthday, Sat 16 Jan"), rows(emptyList()).map { it.label })
    }
}
