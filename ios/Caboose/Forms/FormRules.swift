import CryptoKit
import Foundation

/// Pure code-enforced rules for locked fields, signatures, language tags, and normalization.
/// Never delegates locked/signature decisions to the model alone.
nonisolated enum FormRules {
    static func normalized(_ s: String) -> String {
        s.folding(options: [.caseInsensitive, .diacriticInsensitive], locale: Locale(identifier: "en_US_POSIX"))
            .replacingOccurrences(of: #"[^a-z0-9]+"#, with: " ", options: .regularExpression)
            .trimmingCharacters(in: .whitespaces)
    }

    /// Stable bbox/occurrence field identifier (`p1-c2-f14`), avoiding collisions on repeated labels.
    static func makeFieldId(page: Int, column: Int, index: Int) -> String {
        String(format: "p%d-c%d-f%02d", max(1, page), max(0, column), max(1, index))
    }

    /// Normalized cache key for a target or source language (ISO 639-1 when recognized, else normalized name).
    static func languageKey(_ language: String) -> String {
        if let code = FormOnDeviceLanguage.code(for: language) { return code }
        return normalized(language)
    }

    /// Content hash over source kind and non-failed page lines (zero form text stored in logs or traces).
    static func sourceHash(pages: [FormPaperPage], sourceKind: FormCard.SourceKind) -> String {
        var parts = [sourceKind.rawValue]
        for page in pages.sorted(by: { $0.number < $1.number }) where !page.failed {
            parts.append("p\(page.number)")
            parts.append(page.lines.map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }.joined(separator: "\n"))
        }
        let digest = SHA256.hash(data: Data(parts.joined(separator: "\u{1e}").utf8))
        return digest.map { String(format: "%02x", $0) }.joined()
    }

    /// Fixed code list for locked field kinds. Checked against both translated label and printed original.
    static func lockedKind(label: String, original: String = "") -> LockedKind? {
        let combined = " \(normalized(label)) \(normalized(original)) "
        let rules: [(LockedKind, [String])] = [
            (.password, [
                "password", "passwort", "passcode", "kennwort", "geheimzahl", "zugangscode", "login code", " pin ", "pin number", "pin code",
            ]),
            (.passport, [
                "passport", "reisepass", "passnummer", "pass nr", "passport number", "passport no",
            ]),
            (.socialSecurity, [
                "social security", " ssn ", "sozialversicherungsnummer", "sozialversicherung",
                "rentenversicherungsnummer", "national insurance", "ahv nr", "ahv nummer", "versicherung nummer",
            ]),
            (.tax, [
                "tax number", "tax id", " tax no ", " tin ", "steuernummer", "steuer id",
                "steueridentifikationsnummer", "identifikationsnummer", "ust id", "vat number", "vat id",
            ]),
            (.bankAccount, [
                "bank account", " iban ", " bic ", "swift", "kontonummer", "bankverbindung",
                "routing number", "sort code", "account number", " blz ", "bankleitzahl", "kreditkarte", "credit card", "card number",
            ]),
            (.health, [
                "health", "diagnosis", "diagnose", "krankheit", "krankenversicherung", "krankenkasse",
                "versichertennummer", "medikation", "medication", "allergy", "allergie", "allergien",
                "blutgruppe", "blood type", "behinderung", "disability", "medical", "gesundheit",
                "befund", "impfung", "vaccination", "physician", "hausarzt",
            ]),
            (.idNumber, [
                "id number", "id document", "id card", "identity card", "identity number", "national id",
                "ausweisnummer", "personalausweis", "ausweis nr", "dokumentennummer", "id nr", "id no",
                "ausweis", "fahrerlaubnis", "driver s license", "drivers license", "licence number",
            ]),
        ]
        for (kind, needles) in rules {
            for needle in needles {
                let padded = needle.hasPrefix(" ") || needle.hasSuffix(" ") ? needle : " \(needle) "
                if combined.contains(padded) || combined.contains(needle.trimmingCharacters(in: .whitespaces)) && needle.count >= 8 {
                    return kind
                }
            }
        }
        return nil
    }

    /// Fixed code list for signature boxes. Signatures are never read, copied, generated or placed.
    static func isSignature(label: String, original: String = "") -> Bool {
        let combined = " \(normalized(label)) \(normalized(original)) "
        let needles = [
            "signature", "unterschrift", "sign here", "signatur", "handzeichen",
            "signed by", "sign below", "datum und unterschrift", "ort datum unterschrift",
            "place date signature", "unterschrift des", "unterschrift der",
        ]
        return needles.contains { combined.contains(" \($0) ") || combined.contains($0) && $0.count >= 8 }
    }

    /// Determines semantic `FieldKind` from label/original/model hint. Locked and signature always win.
    static func fieldKind(label: String, original: String = "", hint: String = "") -> FieldKind {
        if lockedKind(label: label, original: original) != nil { return .locked }
        if isSignature(label: label, original: original) { return .signature }
        let normHint = normalized(hint)
        switch normHint {
        case "locked", "id number", "passport", "tax", "social security", "bank account", "health", "password": return .locked
        case "signature": return .signature
        case "child name": return .childName
        case "child birth date", "child dob": return .childBirthDate
        case "birth date", "dob", "date of birth": return .birthDate
        case "full name", "name": return .fullName
        case "first name": return .firstName
        case "last name", "surname": return .lastName
        case "address", "home address": return .address
        case "phone", "telephone", "mobile": return .phone
        case "email", "e mail": return .email
        case "person name": return .personName
        case "choice", "option", "checkbox": return .choice
        case "experience": return .experience
        case "notes": return .notes
        default: break
        }
        let c = " \(normalized(label)) \(normalized(original)) "
        let isChild = c.contains(" child ") || c.contains(" childs ") || c.contains(" kind ") || c.contains(" kindes ") || c.contains(" tochter ") || c.contains(" sohn ") || c.contains(" daughter ") || c.contains(" son ") || c.contains(" pupil ") || c.contains(" schuler ")
        if c.contains(" birth ") || c.contains(" geburtsdatum ") || c.contains(" geboren ") || c.contains(" dob ") {
            return isChild ? .childBirthDate : .birthDate
        }
        if isChild && (c.contains(" name ") || c.contains(" vorname ") || c.contains(" nachname ")) {
            return .childName
        }
        if c.contains(" e mail ") || c.contains(" email ") || c.contains(" mailadresse ") { return .email }
        if c.contains(" phone ") || c.contains(" telefon ") || c.contains(" mobil ") || c.contains(" handy ") || c.contains(" tel ") { return .phone }
        if c.contains(" address ") || c.contains(" anschrift ") || c.contains(" adresse ") || c.contains(" strasse ") || c.contains(" street ") || c.contains(" wohnort ") || c.contains(" postleitzahl ") { return .address }
        if c.contains(" first name ") || c.contains(" vorname ") { return .firstName }
        if c.contains(" last name ") || c.contains(" nachname ") || c.contains(" familienname ") || c.contains(" surname ") { return .lastName }
        if c.contains(" full name ") || c.contains(" name ") || c.contains(" applicant ") || c.contains(" antragsteller ") { return .fullName }
        if c.contains(" erfahrung ") || c.contains(" experience ") { return .experience }
        if c.contains(" bemerkung ") || c.contains(" bemerkungen ") || c.contains(" notes ") || c.contains(" anmerkung ") || c.contains(" comment ") { return .notes }
        return .text
    }

    /// Lightweight offline language cue for display tags only (never overrides the server model).
    static func guessLanguage(_ text: String) -> String {
        let lower = " \(normalized(text)) "
        let german = [" und ", " des ", " der ", " die ", " das ", " bitte ", " kindes ", " geburtsdatum ", " anschrift ", " telefon ", " unterschrift ", " ausweisnummer ", " wunschinstrument ", " bisherige ", " erfahrung ", " bemerkungen ", " schule ", " musikschule ", " anmeldung ", " ort ", " datum ", " strasse ", " wohnort ", " erziehungsberechtigte "]
        let french = [" nom ", " prenom ", " adresse ", " naissance ", " signature ", " telephone ", " date de ", " enfant "]
        let gHits = german.count { lower.contains($0) }
        let fHits = french.count { lower.contains($0) }
        let hasUmlaut = text.contains { "äöüßÄÖÜ".contains($0) }
        if gHits > 0 || hasUmlaut { return "German" }
        if fHits >= 2 { return "French" }
        let english = [" name ", " optional ", " email ", " e mail ", " phone ", " address ", " date of birth ", " signature ", " notes ", " previous ", " experience ", " child ", " preferred "]
        if english.contains(where: { lower.contains($0) }) { return "English" }
        return ""
    }

    /// Action-word guard used by tests to ensure no form action offers submit, send, upload, file, auto-fill or sign.
    static let forbiddenActionWords: [String] = [
        "submit", "send", "upload", "file", "auto-fill", "autofill", "sign",
    ]

    static func forbiddenHit(in actionLabel: String) -> String? {
        let tokens = normalized(actionLabel).split(separator: " ").map(String.init)
        let compact = normalized(actionLabel).replacingOccurrences(of: " ", with: "")
        for word in forbiddenActionWords {
            let normWord = normalized(word)
            if normWord.contains(" ") {
                if normalized(actionLabel).contains(normWord) { return word }
            } else if word == "autofill" {
                if compact.contains("autofill") { return word }
            } else if tokens.contains(word) || tokens.contains(word + "s") || tokens.contains(word + "ed") || tokens.contains(word + "ing") {
                return word
            }
        }
        return nil
    }
}
