import Foundation

/// Number words from the language data of iOS. What it has no interface for, years, ordinals and the percent sign, is built here from its
/// numbers for English and German. In another language a year is a number like any other and the sign stays.
nonisolated final class LocalNumbers: NumberWords {
    let locale: Locale
    private let language: String
    private let usual = NumberFormatter(), measures = MeasurementFormatter()

    /// Nil when iOS has no words for the language. It then answers in those of another one.
    init?(_ locale: Locale) {
        self.locale = locale; language = locale.language.languageCode?.identifier ?? ""
        usual.locale = locale; usual.numberStyle = .spellOut
        measures.locale = locale; measures.unitStyle = .long; measures.unitOptions = .providedUnit
        let here = say(1_234)
        guard !here.contains(where: \.isNumber) else { return nil }
        for other in ["en", Locale.current.language.languageCode?.identifier ?? "en"] where other != language {
            let f = NumberFormatter()
            f.locale = Locale(identifier: other); f.numberStyle = .spellOut
            if f.string(from: 1_234)?.replacing("\u{AD}", with: "") == here { return nil }
        }
    }
    /// `language` is what the text is in. The region decides how numbers are written, and that of the iPhone is the best guess for its own.
    static func of(_ language: String?, own: [String]) -> LocalNumbers? {
        language.flatMap { l in LocalNumbers(Locale(identifier: own.first { PhoneVoices.language($0) == l } ?? l)) }
    }

    private func say(_ n: Decimal) -> String { (usual.string(from: n as NSDecimalNumber) ?? "").replacing("\u{AD}", with: "") }
    private func say(_ n: Int) -> String { say(Decimal(n)) }

    func cardinal(_ n: Amount) -> String {
        if n.part.isEmpty { return say(n.value) }
        // The formatter drops the zeros at the end, and 1.50 has one.
        let zeros = n.part.reversed().prefix { $0 == "0" }.count
        return say(n.value) + (zeros == n.part.count ? " " + point : "") + String(repeating: " " + say(0), count: zeros)
    }
    /// From the way 1.5 is said.
    private(set) lazy var point: String = {
        var s = say(Decimal(15) / 10)
        if s.hasPrefix(say(1)) { s.removeFirst(say(1).count) }
        if s.hasSuffix(say(5)) { s.removeLast(say(5).count) }
        return s.trimmingCharacters(in: .whitespaces)
    }()

    func year(_ n: Int) -> String {
        let (century, rest) = n.quotientAndRemainder(dividingBy: 100)
        switch language {
        case "en" where n % 1_000 >= 10 || !n.isMultiple(of: 1_000) && n < 2_000:
            return say(century) + (rest == 0 ? " hundred" : rest < 10 ? " oh " + say(rest) : " " + say(rest))
        case "de" where (1_100..<2_000).contains(n): return say(century) + "hundert" + (rest == 0 ? "" : say(rest))
        default: return say(n)
        }
    }

    private static let odd = ["one": "first", "two": "second", "three": "third", "five": "fifth", "eight": "eighth", "nine": "ninth", "twelve": "twelfth"]
    func ordinal(_ n: Int) -> String? {
        if language == "de" { return german(n).map { $0 + "e" } }
        guard language == "en" else { return nil }
        let s = say(n), last = String(s.split { " -".contains($0) }.last ?? ""), head = s.dropLast(last.count)
        return head + (Self.odd[last] ?? (last.hasSuffix("y") ? last.dropLast() + "ieth" : last + "th"))
    }
    /// The stem of a day, 1 to 31.
    private func german(_ n: Int) -> String? {
        guard (1...31).contains(n) else { return nil }
        return switch n { case 1: "erst"; case 3: "dritt"; case 7: "siebt"; case 8: "acht"; default: say(n) + (n < 20 ? "t" : "st") }
    }
    /// The German words that are followed by "fünften" and not by "fünfter".
    private static let to: Set = ["am", "vom", "zum", "beim", "dem", "den", "des", "ab", "bis", "seit", "von", "nach", "vor"]
    func day(_ n: Int, before: String) -> String? {
        guard language == "de", !["der", "die", "das"].contains(before.lowercased()) else { return ordinal(n) }
        return german(n).map { $0 + (Self.to.contains(before.lowercased()) ? "en" : "er") }
    }

    var to: String? { switch language { case "en": "to"; case "de": "bis"; default: nil } }
    private(set) lazy var large: [String] = [1_000, 1_000_000, 1_000_000_000, 1_000_000_000_000].compactMap { say($0).split(separator: " ").last.map(String.init) }

    /// The word that two currencies with one sign share: a "$" need not be a US one.
    func currency(_ sign: String, _ n: Amount) -> String? {
        func name(_ code: String) -> [String] {
            Self.bare(n.value.formatted(.currency(code: code).presentation(.fullName).precision(.fractionLength(0)).locale(locale))).split { " -".contains($0) }.map(String.init)
        }
        let two: (String, String)
        switch sign {
        case "$": two = ("USD", "CAD")
        case "\u{A3}": two = ("GBP", "EGP")
        case "\u{20B9}": two = ("INR", "PKR")
        case "\u{20AC}": return name("EUR").joined(separator: " ")
        default: return nil
        }
        let other = name(two.1)
        return name(two.0).first(where: other.contains)
    }

    func unit(_ symbol: String, _ n: Amount) -> String? {
        if symbol == "%" { return switch language { case "en": "percent"; case "de": "Prozent"; default: nil } }
        guard let u = Self.units[symbol] else { return nil }
        let name = Self.bare(measures.string(from: Measurement(value: NSDecimalNumber(decimal: n.value).doubleValue, unit: u)))
        return name.isEmpty ? nil : name
    }
    /// The name is what is left of "5 kilometers" without its number.
    private static func bare(_ s: String) -> String { number.replacing(s, with: "").trimmingCharacters(in: .whitespaces) }
    private static let number = Pattern(#"[-−]?[0-9.,\s  ’]*[0-9][0-9.,]*"#)

    private static let units: [String: Dimension] = [
        "\u{B0}C": UnitTemperature.celsius, "\u{B0}F": UnitTemperature.fahrenheit,
        "km": UnitLength.kilometers, "cm": UnitLength.centimeters, "mm": UnitLength.millimeters, "km\u{B2}": UnitArea.squareKilometers, "m\u{B2}": UnitArea.squareMeters, "m\u{B3}": UnitVolume.cubicMeters,
        "kg": UnitMass.kilograms, "mg": UnitMass.milligrams, "ml": UnitVolume.milliliters, "km/h": UnitSpeed.kilometersPerHour, "mph": UnitSpeed.milesPerHour,
        "h": UnitDuration.hours, "min": UnitDuration.minutes, "s": UnitDuration.seconds,
        "KB": UnitInformationStorage.kilobytes, "MB": UnitInformationStorage.megabytes, "GB": UnitInformationStorage.gigabytes, "TB": UnitInformationStorage.terabytes,
        "kW": UnitPower.kilowatts, "MW": UnitPower.megawatts, "GW": UnitPower.gigawatts, "kWh": UnitEnergy.kilowattHours, "kHz": UnitFrequency.kilohertz, "MHz": UnitFrequency.megahertz, "GHz": UnitFrequency.gigahertz,
    ]
}
