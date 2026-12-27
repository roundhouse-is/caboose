package app.caboose.shop

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import app.caboose.folders.FolderEntry
import app.caboose.folders.FolderMail
import app.caboose.mail.MailBuilder
import app.caboose.mail.Mime
import app.caboose.mail.ParcelNumber
import app.caboose.share.ShareFiles

/** The draft mail about an order and the order facts it is written from. Caboose sends nothing. */
object ShopOrderActions {
    fun hasMailApp(ctx: Context): Boolean = runCatching {
        ctx.packageManager.queryIntentActivities(Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:")), 0).isNotEmpty()
    }.getOrDefault(false)

    fun facts(folderName: String, page: ShopPage, createdAt: Long, mails: List<FolderMail>, entries: List<FolderEntry>, isoDate: (Long) -> String): OrderMailDraft.Facts {
        val shop = ShopOrders.shopOf(folderName).ifBlank { "The seller" }
        val live = entries.filter { !it.gone }
        val number = live.firstOrNull { it.kind == "number" && it.label == "order" }?.value?.ifBlank { null } ?: page.number
        // The shop is asked with its own number, never with a token out of a link.
        val shown = number.takeIf { ParcelNumber.showsOrder(it, mails.map { m -> m.text }) }.orEmpty()
        val ordered = live.filter { it.kind == "stage" && it.value == "ordered" }.minByOrNull { it.at }?.let { isoDate(it.at) } ?: isoDate(createdAt)
        val expected = live.filter { it.kind == "expect" }.maxByOrNull { it.at }
        val tracking = OrderParcel.numbers(live).lastOrNull()
        val delivered = live.filter { it.kind == "stage" && it.value == "delivered" }.maxByOrNull { it.at }?.let { isoDate(it.at) }.orEmpty()
        val shopMails = mails.filter { !it.isPaper && !it.own && (page.shop.isBlank() || Mime.domain(it.sender).equals(page.shop, true)) }
        val newest = shopMails.maxByOrNull { it.at } ?: mails.filter { !it.isPaper && !it.own }.maxByOrNull { it.at }
        return OrderMailDraft.Facts(
            shop = shop,
            orderNumber = shown,
            orderedDay = ordered,
            expectedFrom = expected?.value.orEmpty(),
            expectedTo = expected?.due?.ifBlank { expected.value }.orEmpty(),
            carrier = tracking?.who.orEmpty(),
            parcel = tracking?.value.orEmpty(),
            deliveredDay = delivered,
            replyTo = "",
            sender = newest?.sender.orEmpty(),
        )
    }

    fun draft(folderName: String, page: ShopPage, createdAt: Long, mails: List<FolderMail>, entries: List<FolderEntry>, kind: String, isoDate: (Long) -> String): OrderMailDraft.Result =
        OrderMailDraft.of(facts(folderName, page, createdAt, mails, entries, isoDate), kind)

    fun openDraft(ctx: Context, d: OrderMailDraft.Result): Boolean {
        val uri = MailBuilder.mailto(if (d.to.isBlank()) emptyList() else listOf(d.to), d.subject, d.body)
        return ShareFiles.start(ctx, Intent(Intent.ACTION_SENDTO, Uri.parse(uri)), false)
    }

    fun copyDraft(ctx: Context, d: OrderMailDraft.Result) {
        val text = listOf("To: ${d.to}", "Subject: ${d.subject}", "", d.body).joinToString("\n")
        ctx.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("", text))
    }
}
