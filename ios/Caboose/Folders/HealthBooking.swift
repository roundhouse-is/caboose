import Foundation

/// Round 2e: fixed words for Book, by region and insurance, and the appointment helpers. Pure.
nonisolated enum HealthBooking {
    static let defaultNameValue = "[your name]"

    private static let templates: [String: String] = [
        "de_public": "Guten Tag, mein Name ist {name}. Ich bin gesetzlich versichert und habe eine Überweisung zur {kind}. Haben Sie einen Termin für neue Patienten?",
        "de_private": "Guten Tag, mein Name ist {name}. Ich bin privat versichert und habe eine Überweisung zur {kind}. Haben Sie einen Termin für neue Patienten?",
        "de_self_pay": "Guten Tag, mein Name ist {name}. Ich zahle selbst und habe eine Überweisung zur {kind}. Haben Sie einen Termin für neue Patienten?",
        "en_public": "Hello, my name is {name}. I have public insurance and a referral from my GP for {kind}. Do you have an appointment for new patients?",
        "en_nhs": "Hello, my name is {name}. I have NHS cover and a referral from my GP for {kind}. Do you have an appointment for new patients?",
        "en_private": "Hello, my name is {name}. I have private insurance and a referral from my GP for {kind}. Do you have an appointment for new patients?",
        "en_self_pay": "Hello, my name is {name}. I am self-paying and have a referral from my GP for {kind}. Do you have an appointment for new patients?",
        "en_none": "Hello, my name is {name}. I have a referral from my GP for {kind}. Do you have an appointment for new patients?",
        "online": "New patient, referral from my GP{insurance}",
        "online_public": ", public insurance",
        "online_nhs": ", NHS",
        "online_private": ", private insurance",
        "online_self_pay": ", self-pay",
        "reason_de": "Grund: {reason}",
        "reason_en": "Reason for referral: {reason}",
        "mail_subject": "Appointment request",
        "mail_subject_de": "Terminanfrage",
    ]

    private static let deKinds: [String: String] = [
        "gp": "Hausarzt", "dermatologist": "Dermatologie", "eye_doctor": "Augenheilkunde", "dentist": "Zahnmedizin",
        "gynaecologist": "Gynäkologie", "psychotherapist": "Psychotherapie", "cardiologist": "Kardiologie",
        "orthopaedist": "Orthopädie", "ent_doctor": "HNO-Heilkunde", "paediatrician": "Kinderheilkunde",
    ]
    private static let enKinds: [String: String] = [
        "gp": "a GP", "dermatologist": "a dermatologist", "eye_doctor": "an eye doctor", "dentist": "a dentist",
        "gynaecologist": "a gynaecologist", "psychotherapist": "a psychotherapist", "cardiologist": "a cardiologist",
        "orthopaedist": "an orthopaedist", "ent_doctor": "an ENT doctor", "paediatrician": "a paediatrician",
    ]

    static func template(_ key: String) -> String { templates[key] ?? "" }

    static func defaultName(_ name: String) -> String {
        let clean = name.trimmingCharacters(in: .whitespacesAndNewlines)
        return clean.isEmpty ? defaultNameValue : clean
    }

    static func hasPlaceholder(_ text: String) -> Bool { text.contains(defaultNameValue) }

    static func kindWord(_ lang: String, _ kind: String, _ custom: String) -> String {
        let key = kind.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        let own = custom.trimmingCharacters(in: .whitespacesAndNewlines)
        if key == "other" { return own }
        let map = lang == "de" ? deKinds : enKinds
        if let v = map[key] { return v }
        return own.isEmpty ? kind.trimmingCharacters(in: .whitespacesAndNewlines) : own
    }

    struct Words: Equatable, Sendable {
        var primary: String, secondary: String?, online: String, mailSubject: String
        var lines: [String] { [primary, secondary].compactMap(\.self) }
        var copyText: String { lines.joined(separator: "\n\n") }
    }

    struct MailDraft: Equatable, Sendable {
        var to: String, subject: String, body: String
    }

    private static func fill(_ key: String, _ name: String, _ kind: String, _ reason: String?, _ lang: String) -> String {
        var out = template(key).replacingOccurrences(of: "{name}", with: name).replacingOccurrences(of: "{kind}", with: kind)
        if let reason, !reason.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
            let line = lang == "de" ? template("reason_de") : template("reason_en")
            out += "\n\n" + line.replacingOccurrences(of: "{reason}", with: reason.trimmingCharacters(in: .whitespacesAndNewlines))
        }
        return out
    }

    static func words(region: String, insurance: String, kind: String, custom: String, name: String, reason: String, addReason: Bool) -> Words {
        let reg = region.trimmingCharacters(in: .whitespacesAndNewlines).uppercased()
        let ins = insurance.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        let de = reg == "DE"
        let shownName = defaultName(name)
        let trimmedReason = reason.trimmingCharacters(in: .whitespacesAndNewlines)
        let reasonText: String? = addReason && !trimmedReason.isEmpty ? trimmedReason : nil
        let deKind = kindWord("de", kind, custom)
        let enKind = kindWord("en", kind, custom)
        let enKey: String = {
            if reg == "GB" && ins == "nhs" { return "en_nhs" }
            let k = "en_\(ins)"
            return templates[k] != nil ? k : "en_none"
        }()
        let primary: String
        if de {
            let k = "de_\(ins)"
            primary = fill(templates[k] != nil ? k : "de_public", shownName, deKind, reasonText, "de")
        } else {
            primary = fill(enKey, shownName, enKind, reasonText, "en")
        }
        let secondary = de ? fill(enKey, shownName, enKind, reasonText, "en") : nil
        let online = template("online").replacingOccurrences(of: "{insurance}", with: template("online_\(ins)"))
        let subject = de ? template("mail_subject_de") : template("mail_subject")
        return Words(primary: primary, secondary: secondary, online: online, mailSubject: subject)
    }

    static func mailSubjectLine(_ words: Words) -> String {
        words.secondary != nil ? "\(words.mailSubject) (\(template("mail_subject")))" : words.mailSubject
    }

    static func mailDraft(to: String, words: Words) -> MailDraft {
        MailDraft(to: to.trimmingCharacters(in: .whitespacesAndNewlines), subject: words.mailSubject, body: words.primary)
    }

    static func groupCode(_ code: String) -> String {
        let c = code.trimmingCharacters(in: .whitespacesAndNewlines)
        guard c.count == 12, c.allSatisfy(\.isNumber) else { return c }
        let chars = Array(c)
        return (0..<3).map { String(chars[($0 * 4)..<($0 * 4 + 4)]) }.joined(separator: " ")
    }

    static func can116117(_ region: String, _ insurance: String, _ code: String) -> Bool {
        let c = code.trimmingCharacters(in: .whitespacesAndNewlines)
        return region.trimmingCharacters(in: .whitespacesAndNewlines).uppercased() == "DE"
            && insurance.trimmingCharacters(in: .whitespacesAndNewlines).lowercased() == "public"
            && c.count == 12 && c.allSatisfy(\.isNumber)
    }

    static func appointmentValue(day: Day, time: String) -> String {
        let t = time.trimmingCharacters(in: .whitespacesAndNewlines)
        return t.isEmpty ? day.iso : "\(day.iso)T\(t)"
    }
}
