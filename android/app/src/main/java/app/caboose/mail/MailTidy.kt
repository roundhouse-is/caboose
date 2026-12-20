package app.caboose.mail

import app.caboose.folders.FolderDates

/**
 * The tidy reading of a kept mail's text, for mails kept before their structure was saved: lines of the form "Label: value"
 * become rows, and the small-print tail after the last row, date or amount folds away. Purely from [text], so it never
 * reaches a mailbox or a server, and its output is strings only.
 */
object MailTidy {
    sealed interface Part {
        data class Row(val label: String, val value: String) : Part
        data class Para(val text: String) : Part
    }

    data class Tidy(val body: List<Part>, val smallPrint: List<String>)

    internal val row = Regex("^([^:\\n]{1,30}):[ \\t]+(.+)$")
    internal val copyright = Regex("(?i)(?:\\(c\\)|\u00a9)\\s*\\d{4}")
    internal val amount = Regex("(?i)(?:\\d[\\d.,]*\\s*(?:eur|usd|gbp|chf|dkk|sek|nok|pln|czk)|\\d[\\d.,]*\\s*[\u20ac\$\u00a3]|[\u20ac\$\u00a3]\\s*\\d[\\d.,]*)")

    // The short shared list of small-print words, the same on both phones and in the same 13 languages as FolderDates.
    internal val smallPrintWords = listOf(
        "unsubscribe", "privacy policy", "privacy statement", "view in browser", "view this mail in your browser",
        "manage your preferences", "email preferences", "terms and conditions", "terms of service", "all rights reserved", "imprint", "legal notice",
        "abmelden", "abbestellen", "datenschutz", "datenschutzerklärung", "impressum", "im browser ansehen", "allgemeine geschäftsbedingungen", "agb", "rechtliche hinweise",
        "se désabonner", "désabonnement", "désabonner", "politique de confidentialité", "mentions légales", "voir dans le navigateur", "conditions générales",
        "darse de baja", "cancelar suscripción", "política de privacidad", "aviso legal", "ver en el navegador", "términos y condiciones",
        "disiscriviti", "cancellati", "informativa sulla privacy", "note legali", "visualizza nel browser",
        "afmelden", "uitschrijven", "privacybeleid", "privacyverklaring", "in de browser bekijken", "algemene voorwaarden",
        "cancelar inscrição", "política de privacidade", "aviso legal", "ver no navegador", "termos e condições",
        "wypisz się", "polityka prywatności", "nota prawna", "wyświetl w przeglądarce", "regulamin",
        "avregistrera", "avprenumerera", "integritetspolicy", "juridisk information", "visa i webbläsaren",
        "afmeld", "frameld", "fortrolighedspolitik", "juridiske oplysninger", "se i browseren",
        "meld av", "avslutte abonnement", "personvern", "juridisk informasjon", "vis i nettleseren",
        "peruuta tilaus", "lopeta tilaus", "tietosuojakäytäntö", "oikeudelliset tiedot", "näytä selaimessa",
        "odhlásit", "odhlásit odběr", "zásady ochrany osobních údajů", "právní informace", "zobrazit v prohlížeči",
    )

    // Words of cancelling, refund or deadline. A block that names one of these and holds a date or an amount never folds.
    internal val deadlineWords = listOf(
        "cancel", "cancellation", "cancelled", "canceled", "cancelling", "refund", "refundable", "deadline",
        "stornieren", "stornierung", "erstattung", "frist", "stornierbar",
        "annuler", "annulation", "remboursement", "délai",
        "cancelar", "cancelación", "reembolso", "plazo",
        "annullare", "annullamento", "rimborso", "scadenza",
        "annuleren", "annulering", "terugbetaling",
        "cancelar", "cancelamento", "reembolso", "prazo",
        "anulować", "anulowanie", "zwrot", "termin",
        "avboka", "avbokning", "återbetalning", "tidsfrist",
        "annullere", "annullering", "tilbagebetaling", "frist",
        "avbestille", "avbestilling", "refusjon", "frist",
        "peruuttaa", "peruutus", "hyvitys", "määräaika",
        "zrušit", "zrušení", "vrácení", "lhůta",
    )

    internal fun wordPattern(w: String) = Regex("(?i)(?<!\\p{L}\\p{N})" + Regex.escape(w) + "(?!\\p{L}\\p{N})")
    internal val smallPrintPatterns = smallPrintWords.map { wordPattern(it) }
    internal val deadlinePatterns = deadlineWords.map { wordPattern(it) }

    internal fun anyWord(s: String, patterns: List<Regex>) = patterns.any { it.containsMatchIn(s) }

    internal fun smallPrint(block: String) = copyright.containsMatchIn(block) || anyWord(block, smallPrintPatterns)

    internal fun deadline(block: String) =
        anyWord(block, deadlinePatterns) && (FolderDates.find(block).isNotEmpty() || amount.containsMatchIn(block))

    /** A block is one paragraph: lines with no blank between them. Each line is trimmed, so leading and trailing blanks never reach the page. */
    private fun blocks(text: String): List<String> {
        val out = ArrayList<String>()
        val cur = ArrayList<String>()
        for (line in text.trim().lines()) {
            val t = line.trim()
            if (t.isEmpty()) { if (cur.isNotEmpty()) { out += cur.joinToString("\n"); cur.clear() } } else cur += t
        }
        if (cur.isNotEmpty()) out += cur.joinToString("\n")
        return out
    }

    /** A paragraph whose lines are all "Label: value" is a run of rows; anything else stays one paragraph. */
    private fun parts(block: String): List<Part> {
        val lines = block.lines().map { it.trim() }
        val rows = lines.map { line -> row.find(line)?.let { Part.Row(it.groupValues[1].trim(), it.groupValues[2].trim()) } }
        return if (rows.all { it != null }) rows.filterNotNull() else listOf(Part.Para(lines.joinToString("\n")))
    }

    private fun isRowBlock(block: String) = parts(block).all { it is Part.Row }

    private fun holdsFact(block: String) =
        isRowBlock(block) || FolderDates.find(block).isNotEmpty() || amount.containsMatchIn(block)

    fun of(text: String): Tidy {
        val blocks = blocks(text)
        val lastFact = blocks.indexOfLast { holdsFact(it) && !deadline(it) }
        val foldStart = blocks.indices.firstOrNull { it > lastFact && smallPrint(blocks[it]) && !deadline(blocks[it]) } ?: -1
        val body = ArrayList<Part>()
        val small = ArrayList<String>()
        for ((i, b) in blocks.withIndex()) {
            if (foldStart >= 0 && i >= foldStart && !deadline(b) && !holdsFact(b)) small += b.lines() else body += parts(b)
        }
        return Tidy(body, small)
    }

    /** [t] in the shape of a [MailLook.Look], so one view shows both a kept look and the tidy text of an older mail. */
    fun look(t: Tidy) = MailLook.Look(t.body.map { when (it) { is Part.Row -> MailLook.Block.Row(it.label, it.value); is Part.Para -> MailLook.Block.Para(it.text) } }, t.smallPrint)
}
