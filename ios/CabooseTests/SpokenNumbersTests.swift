import Foundation
import Testing
@testable import Caboose

/// The forms are told apart here. Marks stand in for the words: <1.6> for a number, y1962 for a year.
private struct Marks: NumberWords {
    let locale: Locale
    let point = "point", large = ["thousand", "million"]
    init(_ tag: String) { locale = Locale(identifier: tag) }
    func cardinal(_ n: Amount) -> String { "<\(n.text)>" }
    func year(_ n: Int) -> String { "y\(n)" }
    func ordinal(_ n: Int) -> String? { "nth\(n)" }
    func day(_ n: Int, before: String) -> String? { before.isEmpty ? ordinal(n) : "nth\(n)(\(before))" }
    var to: String? { locale.identifier.hasPrefix("en") ? "to" : nil }
    func currency(_ sign: String, _ n: Amount) -> String? { sign == "$" ? n.text == "1" ? "dollar" : "dollars" : "euros" }
    func unit(_ symbol: String, _ n: Amount) -> String? { "u(\(symbol))" }
}

struct SpokenNumbersTests {
    /// The cases of `spoken-numbers.json`, which the Android app runs too.
    @Test func eachFormIsReadForWhatItIsAsOnAndroid() throws {
        let rules = try #require(vectors("spoken-numbers").items)
        #expect(rules.reduce(0) { $0 + ($1["cases"]?.items?.count ?? 0) } == 39)
        for r in rules {
            for c in r["cases"]?.items ?? [] {
                let written = try #require(c.items?.first?.text), said = try #require(c.items?.last?.text)
                #expect(SpokenNumbers.of(written, r["language"]?.text.map(Marks.init)) == said, "\(r["rule"]?.text ?? "")")
            }
        }
    }
    @Test func iOSHasTheWords() throws {
        let en = try #require(LocalNumbers.of("en", own: ["en-US"])), de = try #require(LocalNumbers.of("de", own: ["de-DE"]))
        for (written, said) in [
            "It has 1.6 million people, up 12.5% since 1962.": "It has one point six million people, up twelve point five percent since nineteen sixty-two.",
            "In 1905, 1900, 2000, 2005 and 2026.": "In nineteen oh five, nineteen hundred, two thousand, two thousand five and twenty twenty-six.",
            "The 1980s, the 21st, the 12th and the 40th.": "The nineteen eighties, the twenty-first, the twelfth and the fortieth.",
            "It costs $2.50, €3 or £1.05.": "It costs two dollars fifty, three euros or 1 pound zero five.", "Go 42 km at 7:40.": "Go forty-two kilometers at seven forty.", "1.50 is more.": "one point five zero is more.",
        ] { #expect(SpokenNumbers.of(written, en) == said) }
        for (written, said) in [
            "Am 05.12.2026 um 7:40 Uhr.": "Am fünften Dezember zweitausendsechsundzwanzig um sieben Uhr vierzig.", "Der 03.05.1962 war kalt.": "Der dritte Mai neunzehnhundertzweiundsechzig war kalt.",
            "Es kostet 12,50 €, also 10-15 €.": "Es kostet zwölf Euro fünfzig, also zehn bis fünfzehn €.", "Das sind 1.600 m², 12,5 %.": "Das sind eintausendsechshundert Quadratmeter, zwölf Komma fünf Prozent.",
        ] { #expect(SpokenNumbers.of(written, de) == said) }
    }
    /// iOS answers with the words of another language when it has none, and those would be read in the wrong voice.
    @Test func aLanguageWithoutWordsKeepsItsDigits() {
        #expect(LocalNumbers.of("tlh", own: ["en-US"]) == nil && LocalNumbers.of(nil, own: ["en-US"]) == nil)
        #expect(LocalNumbers.of("en", own: ["de-DE", "en-GB"])?.locale.identifier == "en-GB", "the region of the iPhone's own")
    }
    @Test func aListKeepsItsNumbersAndATableItsRows() {
        #expect(Speakable.of("1. Go at **7:40**\n\n| Monday | 9:05 | 1962 |\n", Marks("en-US")).replacing("| ", with: "") == "1. Go at <7> <40>.\nMonday, <9> <0> <5>, y1962.")
    }
    @Test func anAnswerInPiecesKnowsItsLanguageFromAllOfItAndIsShownAsWritten() {
        var asked: [String] = [], s = Speakable.Stream(before: "How old is it?") { asked.append($0); return $0.count > 40 ? Marks("en-US") : nil }
        #expect(s.of("It is **old**. ").said == "It is old." && asked.isEmpty)
        let built = s.of("Built in 1962."), not = s.of("Not 1963.")
        #expect(built == ("Built in 1962.", "Built in y1962.") && not.said == "Not y1963.")
        #expect(asked.count == 2 && asked.last?.hasPrefix("How old is it?") == true)
        var other = Speakable.Stream(before: "Was kostet die Fahrt nach Graz am Montag?") { $0.contains("Fahrt") ? nil : Marks("en-US") }
        #expect(other.of("Built in 1962.").said == "Built in y1962.", "the answer has another language than the question")
    }
    @Test func theVoiceSpeaksTheLanguageOfTheWords() {
        let all = ["emma", "lena", "max"], tongues = ["emma": ["en-GB"], "lena": ["de"], "max": []]
        let of = [("emma", "en"), ("emma", "de"), ("emma", "fr"), ("emma", ""), ("max", "de"), ("gone", "de")].map { Speech.speaking($0, all, tongues, $1) }
        #expect(of == ["emma", "lena", "emma", "emma", "max", "gone"])
    }
    @Test func theSpeedsAreThoseOfAndroid() {
        #expect(SpeechSpeed.all.map(SpeechSpeed.name) == ["0.8x", "1x", "1.25x", "1.5x"] && SpeechSpeed.nearest(1.3) == 1.25)
    }
}
