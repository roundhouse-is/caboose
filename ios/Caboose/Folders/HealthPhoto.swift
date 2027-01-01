import Foundation

/// Medicines read from a paper of a health folder, as entries that wait for the person. A number read from a picture counts only when the
/// phone's own reading of the same picture holds it too; else its field stays empty and is marked to check. Pure.
nonisolated enum HealthPhoto {
    static let strength = "strength"
    static let perDay = "per_day"
    static let pack = "pack"

    private static func numbers(_ s: String) -> [String] {
        s.matches(of: /\d+(?:[.,]\d+)?|[½¼¾⅓⅔]/).map { String($0.output).replacingOccurrences(of: ",", with: ".") }
    }

    /// Whether every number of `value` stands in `phone` as a number of its own, a decimal comma equal to a point.
    static func agrees(_ value: String, _ phone: String) -> Bool {
        let have = Set(numbers(phone))
        return numbers(value).allSatisfy(have.contains)
    }

    static func shown(_ d: Double) -> String { d == d.rounded() ? String(Int(d)) : String(d) }

    /// The medicine entries of `read`, from the paper `mail`. `phone` is the phone's own reading of the picture the words came from: nil when
    /// the words are the paper's own and need no second reading, empty when the phone read nothing. `next` numbers each entry.
    static func medicines(_ read: HealthCheck.Result, mail: Int, at: Date, phone: String?, next: () -> Int,
                          links: (HealthCheck.CheckedMedicine) -> [MedicineLink] = { _ in [] }) -> [FolderEntry] {
        read.medicines.map { med in
            var unsure: [String: String] = [:]
            func kept(_ field: String, _ value: String, _ said: String) -> Bool {
                guard let phone, !value.isEmpty, !agrees(said, phone) else { return true }
                unsure[field] = said
                return false
            }
            let day = med.perDay.map(shown) ?? "", units = med.pack.map(String.init) ?? ""
            var info = MedicineInfo()
            info.asNeeded = med.asNeeded
            info.perDay = kept(Self.perDay, day, med.doseWords.isEmpty ? day : med.doseWords) ? med.perDay : nil
            info.pack = kept(Self.pack, units, units) ? med.pack : nil
            let strength = kept(Self.strength, med.strength, med.strength) ? med.strength : ""
            info.links = links(med)
            info.prescriber = read.prescriber
            info.written = read.date?.iso ?? ""
            info.unsure = unsure
            info.course = med.course.isEmpty ? (med.asNeeded ? HealthOrders.courseAsNeeded : HealthOrders.courseShortTerm) : med.course
            info.durationDays = med.durationDays
            info.endDate = med.endDate?.iso ?? ""
            info.durationQuote = med.durationQuote
            return FolderEntry(id: next(), kind: .medicine, words: strength, value: med.name, quote: med.quote, mail: mail, at: at,
                               doubt: .awaits, confirmed: false, plan: HealthOrders.encode(info))
        }
    }
}
