package app.caboose.shop

import android.content.Context
import app.caboose.ui.ChatVm

/** Release builds have no shopping seed. */
object ShopBuild {
    suspend fun apply(ctx: Context, mode: String, theme: String?, chat: ChatVm): String = ""
    fun giftCalendars(ctx: Context): List<GiftCalendarInfo>? = null
    fun giftEvents(ctx: Context): List<GiftDays.Event>? = null
    fun giftSeed(calendars: List<GiftCalendarInfo>, events: List<GiftDays.Event>) {}
}
