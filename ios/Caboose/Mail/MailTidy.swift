import Foundation

/// The tidy reading of a kept mail's text, for mails kept before their structure was saved: lines of the form "Label: value"
/// become rows, and the small-print tail after the last row, date or amount folds away. Purely from `text`, so it never
/// reaches a mailbox or a server, and its output is strings only. The rules and tests are those of the Android app, see
/// docs/design/mail-view.md.
nonisolated enum MailTidy {
    enum Part: Equatable, Sendable {
        case row(String, String)
        case para(String)
    }

    struct Tidy: Equatable, Sendable {
        var body: [Part] = []
        var smallPrint: [String] = []
    }

    static let row = Finder(#"^([^:\n]{1,30}):[ \t]+(.+)$"#)
    static let copyright = Finder(#"(?i)(?:\(c\)|©)\s*\d{4}"#)
    static let amount = Finder(#"(?i)(?:\d[\d.,]*\s*(?:eur|usd|gbp|chf|dkk|sek|nok|pln|czk)|\d[\d.,]*\s*[€$£]|[€$£]\s*\d[\d.,]*)"#)

    // The short shared list of small-print words, the same on both phones and in the same 13 languages as FolderDates.
    static let smallPrintWords = [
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
    ]

    // Words of cancelling, refund or deadline. A block that names one of these and holds a date or an amount never folds.
    static let deadlineWords = [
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
    ]

    static func wordPattern(_ w: String) -> Finder {
        Finder("(?i)(?<!\\p{L}\\p{N})" + NSRegularExpression.escapedPattern(for: w) + "(?!\\p{L}\\p{N})")
    }

    static let smallPrintPatterns = smallPrintWords.map { wordPattern($0) }
    static let deadlinePatterns = deadlineWords.map { wordPattern($0) }

    static func anyWord(_ s: String, _ patterns: [Finder]) -> Bool {
        patterns.contains { $0.hit(s) }
    }

    static func smallPrint(_ block: String) -> Bool {
        copyright.hit(block) || anyWord(block, smallPrintPatterns)
    }

    static func deadline(_ block: String) -> Bool {
        anyWord(block, deadlinePatterns) && (!FolderDates.find(block).isEmpty || amount.hit(block))
    }

    /// A block is one paragraph: lines with no blank between them. Each line is trimmed, so leading and trailing blanks never reach the page.
    private static func blocks(_ text: String) -> [String] {
        var out: [String] = [], cur: [String] = []
        func flush() { if !cur.isEmpty { out.append(cur.joined(separator: "\n")); cur = [] } }
        for line in text.trimmingCharacters(in: .whitespacesAndNewlines).components(separatedBy: "\n") {
            let t = line.trimmingCharacters(in: .whitespaces)
            if t.isEmpty { flush() } else { cur.append(t) }
        }
        flush()
        return out
    }

    /// A paragraph whose lines are all "Label: value" is a run of rows; anything else stays one paragraph.
    private static func parts(_ block: String) -> [Part] {
        let lines = block.components(separatedBy: "\n")
        let rows = lines.map { line -> Part? in
            guard let m = row.groups(line).first, let l = m[1], let v = m[2] else { return nil }
            return .row(l.trimmingCharacters(in: .whitespaces), v.trimmingCharacters(in: .whitespaces))
        }
        if rows.allSatisfy({ $0 != nil }) { return rows.compactMap { $0 } }
        return [.para(lines.joined(separator: "\n"))]
    }

    private static func isRowBlock(_ block: String) -> Bool {
        parts(block).allSatisfy { part in
            if case .row = part { return true }
            return false
        }
    }

    private static func holdsFact(_ block: String) -> Bool {
        isRowBlock(block) || !FolderDates.find(block).isEmpty || amount.hit(block)
    }

    static func of(_ text: String) -> Tidy {
        let all = blocks(text)
        let lastFact = all.lastIndex { holdsFact($0) && !deadline($0) } ?? -1
        let foldStart = all.indices.first { $0 > lastFact && smallPrint(all[$0]) && !deadline(all[$0]) } ?? -1
        var out = Tidy()
        for (i, b) in all.enumerated() {
            if foldStart >= 0, i >= foldStart, !deadline(b), !holdsFact(b) {
                out.smallPrint.append(contentsOf: b.components(separatedBy: "\n"))
            } else {
                out.body.append(contentsOf: parts(b))
            }
        }
        return out
    }

    /// `t` in the shape of a `MailLook.Look`, so one view shows both a kept look and the tidy text of an older mail.
    static func look(_ t: Tidy) -> MailLook.Look {
        MailLook.Look(blocks: t.body.map { p -> MailLook.Block in
            switch p { case .row(let l, let v): return .row(l, v); case .para(let s): return .para(s) }
        }, smallPrint: t.smallPrint)
    }
}
