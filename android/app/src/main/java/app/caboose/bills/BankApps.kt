package app.caboose.bills

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import app.caboose.share.Kept
import app.caboose.share.ShareFiles
import java.io.File
import java.net.URLEncoder

/** An app on this phone that can be the bank. [ways] are those that Android says it has, [Way.saved] is always one. */
data class BankApp(val id: String, val name: String, val ways: Set<Way>)

/** The bank app of the person and what is known about it. [worked] and [failed] hold an app and a way, such as "de.example.bank picture". */
@kotlinx.serialization.Serializable
data class BankPick(val id: String = "", val name: String = "", val worked: Set<String> = emptySet(), val failed: Set<String> = emptySet()) {
    private fun key(w: Way) = "$id ${w.name}"
    fun knows(w: Way) = key(w) in worked
    fun said(w: Way, took: Boolean) = if (took) copy(worked = worked + key(w), failed = failed - key(w)) else copy(failed = failed + key(w), worked = worked - key(w))

    /** What to try for a bill that can go by [can]: first what worked, last what did not. A saved picture is always left. */
    fun order(can: Set<Way>): List<Way> = Way.entries.filter { it in can }.sortedBy { if (knows(it)) 0 else if (key(it) in failed) 2 else 1 }

    /** Whether the next bill that can go by [can] starts with a way that is not known to fail. */
    fun hopes(can: Set<Way>): Boolean = order(can).firstOrNull()?.let { key(it) !in failed } == true

    /** What follows when [w] did not fill the transfer. A link that opened empty leads straight to the saved picture of the code, where the app reads it from the photos. */
    fun after(w: Way, can: Set<Way>): Way? = if (w == Way.link && Way.saved in can) Way.saved else order(can - w).firstOrNull()
}

object BankApps {
    /** Money apps that do not say so in their name. No such list is ever complete. Screen control never opens one of these. */
    val names = Regex(
        "\\b(number26|n26|dkb|george|revolut|wise|transferwise|ing|ingdiba|comdirect|postfinance|bunq|twint|trade ?republic|robinhood|monzo|starling|klarna|scalable ?capital|" +
            "smartbroker|flatex|bitpanda|swissquote|santander|hsbc|barclays|lloyds|natwest|nationwide|bbva|unicredit|bnp ?paribas|abn ?amro|boursorama|fortuneo|zkb|ubs|yuh|etoro|kraken|" +
            "paypal|venmo|cash ?app|phonepe|paytm|zelle|sofi|wells ?fargo|capital ?one|interactive ?brokers|ibkr)\\b", RegexOption.IGNORE_CASE)
    /** Only puts likely names on top of a list that the person picks from. */
    private val likely = Regex("bank|kasse|finanz|${names.pattern}", RegexOption.IGNORE_CASE)

    private fun launch(): Intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    private fun send(mime: String) = Intent(Intent.ACTION_SEND).setType(mime)
    private fun view(link: String) = Intent(Intent.ACTION_VIEW, Uri.parse(link)).addCategory(Intent.CATEGORY_BROWSABLE)
    private const val ANY = "bank://singlepaymentsepa?name=A"

    /** The app's own screen that takes [i]. A bank has one at most. */
    private fun takes(pm: PackageManager, i: Intent): Map<String, android.content.ComponentName> = pm.queryIntentActivities(i, 0).filter { it.activityInfo.exported }.associate { it.activityInfo.packageName to android.content.ComponentName(it.activityInfo.packageName, it.activityInfo.name) }

    /** Every app that could be the bank, likely ones first, then those that take a picture. */
    fun all(ctx: Context): List<BankApp> {
        val pm = ctx.packageManager
        val link = takes(pm, view(ANY)).keys; val image = takes(pm, send(ShareFiles.PNG)).keys; val pdf = takes(pm, send(ShareFiles.PDF)).keys
        return pm.queryIntentActivities(launch(), 0).distinctBy { it.activityInfo.packageName }.filter { it.activityInfo.packageName != ctx.packageName }.map { r ->
            val id = r.activityInfo.packageName
            BankApp(id, r.loadLabel(pm).toString(), setOfNotNull(Way.link.takeIf { id in link }, Way.picture.takeIf { id in image }, Way.pdf.takeIf { id in pdf }, Way.saved))
        }.sortedWith(compareBy({ !bank(it) }, { it.ways.size == 1 }, { it.name.lowercase() }))
    }
    fun bank(a: BankApp) = Way.link in a.ways || likely.containsMatchIn(a.name) || likely.containsMatchIn(a.id.replace('.', ' '))

    fun there(ctx: Context, id: String) = ctx.packageManager.getLaunchIntentForPackage(id) != null

    /** What the app [id] can take of this bill. */
    fun ways(ctx: Context, id: String, b: Bill): Set<Way> {
        val pm = ctx.packageManager; val picture = PaymentPicture.code(b) != null
        return setOfNotNull(
            Way.link.takeIf { link(b)?.let { id in takes(pm, view(it)) } == true }, Way.picture.takeIf { picture && id in takes(pm, send(ShareFiles.PNG)) },
            Way.pdf.takeIf { picture && id in takes(pm, send(ShareFiles.PDF)) }, Way.saved.takeIf { picture },
        )
    }

    /** The old German form, from the fields, for an app that says it takes it. */
    fun link(b: Bill): String? {
        fun e(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")
        if (b.currency != "EUR" || b.account == null || b.payee == null) return null
        return "bank://singlepaymentsepa?name=${e(b.payee)}&iban=${b.account}" + (b.amount?.let { "&amount=${e(it.replace('.', ','))}" }.orEmpty()) + (b.reference?.let { "&reason=${e(it)}" }.orEmpty()) + "&currency=EUR"
    }

    /** A link of the kind that any bank app may take, opened in an app and never on its website. False when no app does. */
    fun openPublic(ctx: Context, link: String): Boolean {
        if (link.startsWith("upi://", true)) {
            val i = Intent(Intent.ACTION_VIEW, Uri.parse(link)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (ctx.packageManager.queryIntentActivities(i, 0).isEmpty()) return false
            return runCatching { ctx.startActivity(Intent.createChooser(i, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess
        }
        return Build.VERSION.SDK_INT >= 30 && runCatching { ctx.startActivity(view(link).addFlags(Intent.FLAG_ACTIVITY_REQUIRE_NON_BROWSER or Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess
    }

    fun openLink(ctx: Context, id: String, b: Bill): Boolean = link(b)?.let { l -> runCatching { ctx.startActivity(view(l).setPackage(id).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess } == true

    fun open(ctx: Context, id: String): Boolean = ctx.packageManager.getLaunchIntentForPackage(id)?.let { i -> runCatching { ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess } == true

    /** Straight into the app, without a list. */
    fun send(ctx: Context, id: String, k: Kept): Boolean {
        val to = takes(ctx.packageManager, send(k.mime))[id] ?: return false
        return runCatching { ctx.startActivity(ShareFiles.send(ctx, k).setComponent(to).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess
    }

    /** The payment picture as a file, straight into the app [id]. Null when it went, else what the person reads: the picture could not be made, or could not be written or addressed. Empty when this app refused it, and the caller names the app. */
    suspend fun handPicture(ctx: Context, id: String, b: Bill, pdf: Boolean, temp: File?): String? {
        // A code too large to draw throws in the middle, and the person must read why rather than see nothing.
        val p = try { PaymentPicture.draw(b) } catch (_: Exception) { null } ?: return ShareFiles.Sent.NO_PICTURE.why
        return ShareFiles.hand(ctx, choose = false, give = { k -> send(ctx, id, k) }, make = {
            ShareFiles.pass(ctx, ShareFiles.folder(ctx, temp), "payment-${System.currentTimeMillis()}", if (pdf) ShareFiles.PDF else ShareFiles.PNG) { if (pdf) PaymentPicture.pdf(p, it) else PaymentPicture.png(p, it) }
        }).let { when (it) { ShareFiles.Sent.DONE -> null; ShareFiles.Sent.NO_APP -> ""; else -> it.why } }
    }

    /** Puts the payment picture into the photos of the phone, where a bank app can pick it. Null when that did not work. */
    fun save(ctx: Context, b: Bill): Uri? {
        val p = PaymentPicture.draw(b) ?: return null; val cr = ctx.contentResolver
        val uri = runCatching { cr.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "payment-${System.currentTimeMillis()}.png"); put(MediaStore.Images.Media.MIME_TYPE, ShareFiles.PNG); put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Caboose"); put(MediaStore.Images.Media.IS_PENDING, 1)
        }) }.getOrNull() ?: return null
        return runCatching { cr.openOutputStream(uri)!!.use { PaymentPicture.png(p, it) }; cr.update(uri, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null); uri }.getOrElse { runCatching { cr.delete(uri, null, null) }; null }
    }

    /** The app made the picture, so it may delete it without asking. */
    fun unsave(ctx: Context, uri: String) { if (uri.isNotEmpty()) runCatching { ctx.contentResolver.delete(Uri.parse(uri), null, null) } }
}
