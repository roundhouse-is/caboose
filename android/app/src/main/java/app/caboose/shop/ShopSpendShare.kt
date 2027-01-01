package app.caboose.shop

import android.content.Context
import androidx.core.content.FileProvider
import app.caboose.folders.Folder
import app.caboose.folders.FolderEntry
import app.caboose.folders.FolderFile
import app.caboose.folders.FolderFiles
import app.caboose.folders.FolderMail
import app.caboose.folders.FolderPdf
import app.caboose.mail.MailText
import app.caboose.share.Kept
import app.caboose.share.Piece
import app.caboose.share.ShareFiles
import java.io.File

/** Share for an expense claim: bundles all linked invoice PDFs with a VAT/route summary when multiple papers or tax invoices exist. */
object ShopSpendShare {
    fun file(
        ctx: Context,
        f: Folder,
        s: ShopSpend.Shown,
        live: List<FolderEntry>,
        own: List<FolderMail>,
        paper: FolderFile?,
        files: List<FolderFile>,
        linkedMails: List<FolderMail> = emptyList(),
    ): File {
        val name = app.caboose.share.ChatText.fileName("${s.title}-receipt") + ".pdf"
        val out = File(ShareFiles.folder(ctx, null), name)
        val taxInvoices = live.mapNotNull(RidePdf::decode)
        val chosen = linkedMails.filter { it.isPaper && it.file != 0L }
            .distinctBy { it.file }
            .mapIndexed { idx, m -> (idx + 1) to m }
        if (chosen.size <= 1 && taxInvoices.isEmpty() && paper != null) {
            app.caboose.vision.ImageMeta.stripFileTo(FolderFiles.file(ctx, paper), out)
            return out
        }
        val number = live.firstOrNull { it.kind == "number" && it.label == "order" }?.value.orEmpty()
        val tourId = live.firstOrNull { it.kind == "number" && it.label == "tour" }?.value.orEmpty()
        val paid = live.filter { it.kind == "money" && it.label == "paid" }.maxByOrNull { it.at }
        val tip = live.filter { it.kind == "money" && it.label == "tip" }.maxByOrNull { it.at }
        val fee = live.filter { it.kind == "money" && it.label == "service_fee" }.maxByOrNull { it.at }
        val items = live.filter { it.kind == "item" }.sortedBy { it.id }
        val linked = if (taxInvoices.isNotEmpty()) {
            RidePdf.link(
                taxInvoices,
                paid?.value?.let { ShopText.cents(it) },
                paid?.value?.let { app.caboose.folders.BillMail.splitMoney(it).second }.orEmpty(),
                paid?.words.orEmpty(),
            )
        } else null
        val rows = buildList {
            add(listOf("Date", ShopText.stamp(s.at)))
            if (s.shop.isNotBlank()) add(listOf("From", if (s.app.isNotBlank() && s.app != s.shop) "${s.shop}, through ${s.app}" else s.shop))
            live.firstOrNull { it.kind == "route" && it.label == "from" }?.let { add(listOf("Pick-up", it.value)) }
            live.firstOrNull { it.kind == "route" && it.label == "to" }?.let { add(listOf("Drop-off", it.value)) }
            items.forEach { e -> add(listOf(e.words.ifBlank { "Item" }, ShopText.money(e.value))) }
            tip?.let { add(listOf("Tip", ShopText.money(it.value))) }
            fee?.let { add(listOf("Service fee", ShopText.money(it.value))) }
            ShopSpend.delivery(live)?.let { add(listOf("Delivery", ShopText.money(it.value))) }
            if (linked != null && linked.vatSummary.isNotEmpty()) add(listOf("VAT split", linked.vatSummary))
            paid?.let { add(listOf("Paid", listOf(ShopText.money(it.value), linked?.paymentProof?.ifEmpty { it.words } ?: it.words).filter { w -> w.isNotBlank() }.joinToString(", "))) }
            if (tourId.isNotEmpty()) add(listOf("Tour ID", tourId))
            if (number.isNotBlank()) add(listOf("Order number", number))
            taxInvoices.forEach { inv -> add(listOf(inv.label, inv.amountText)) }
        }
        val pieces = buildList {
            add(Piece.Head(s.title, 1))
            add(Piece.Table(listOf("What", "Details"), rows.map { r -> r.map(MailText::header) }))
            own.lastOrNull()?.let { m ->
                add(Piece.Head("${ShopOrders.byName(m, s.shop)}'s mail, ${ShopText.stamp(m.at)}", 2))
                add(Piece.Words(m.text.take(6000), quiet = true))
            }
        }
        val sheets = if (chosen.isNotEmpty()) chosen else paper?.let { p ->
            val synthetic = FolderMail(folderId = f.id, account = "", box = "paper", uid = 0, sender = "", subject = p.name, at = s.at, text = "", paper = FolderMail.ATTACHED, file = p.id)
            listOf(1 to synthetic)
        }.orEmpty()
        FolderPdf.writeSheets(ctx, s.title, pieces, sheets, files, out) {}
        return out
    }

    /** Hands the receipt on. What the person reads when it did not go, empty when it went. */
    suspend fun send(ctx: Context, out: File): String = ShareFiles.hand(ctx, make = { Kept(FileProvider.getUriForFile(ctx, ctx.packageName + ".files", out), out.name, ShareFiles.PDF) }).why
}
