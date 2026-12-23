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

/** Share for an expense claim: the receipt PDF of the mail when there is one, else one page made from the entries with the mail beside it. */
object ShopSpendShare {
    fun file(ctx: Context, f: Folder, s: ShopSpend.Shown, live: List<FolderEntry>, own: List<FolderMail>, paper: FolderFile?, files: List<FolderFile>): File {
        val name = app.caboose.share.ChatText.fileName("${s.title}-receipt") + ".pdf"
        val out = File(ShareFiles.folder(ctx, null), name)
        if (paper != null) return FolderFiles.file(ctx, paper).copyTo(out, overwrite = true)
        val number = live.firstOrNull { it.kind == "number" && it.label == "order" }?.value.orEmpty()
        val paid = live.filter { it.kind == "money" && it.label == "paid" }.maxByOrNull { it.at }
        val items = live.filter { it.kind == "item" }.sortedBy { it.id }
        val rows = buildList {
            add(listOf("Date", ShopText.stamp(s.at)))
            if (s.shop.isNotBlank()) add(listOf("From", if (s.app.isNotBlank() && s.app != s.shop) "${s.shop}, through ${s.app}" else s.shop))
            live.firstOrNull { it.kind == "route" && it.label == "from" }?.let { add(listOf("Pick-up", it.value)) }
            live.firstOrNull { it.kind == "route" && it.label == "to" }?.let { add(listOf("Drop-off", it.value)) }
            items.forEach { e -> add(listOf(e.words.ifBlank { "Item" }, ShopText.money(e.value))) }
            ShopSpend.delivery(live)?.let { add(listOf("Delivery", ShopText.money(it.value))) }
            paid?.let { add(listOf("Paid", listOf(ShopText.money(it.value), it.words).filter { w -> w.isNotBlank() }.joinToString(", "))) }
            if (number.isNotBlank()) add(listOf("Order number", number))
        }
        val pieces = buildList {
            add(Piece.Head(s.title, 1))
            add(Piece.Table(listOf("What", "Details"), rows.map { r -> r.map(MailText::header) }))
            own.lastOrNull()?.let { m ->
                add(Piece.Head("${ShopOrders.byName(m, s.shop)}'s mail, ${ShopText.stamp(m.at)}", 2))
                add(Piece.Words(m.text.take(6000), quiet = true))
            }
        }
        FolderPdf.writeSheets(ctx, s.title, pieces, emptyList(), files, out) {}
        return out
    }

    /** Hands the receipt on. What the person reads when it did not go, empty when it went. */
    suspend fun send(ctx: Context, out: File): String = ShareFiles.hand(ctx, make = { Kept(FileProvider.getUriForFile(ctx, ctx.packageName + ".files", out), out.name, ShareFiles.PDF) }).why
}
