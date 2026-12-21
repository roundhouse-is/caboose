import Foundation
import SwiftUI
import Testing
import UIKit
@testable import Caboose

/// The chips of an answer and the rows of a held one, by `tap-to-copy.json`, which the Android app runs too.
struct ChipTests {
    private func strings(_ j: JSON?) -> [String] { (j?.items ?? []).compactMap(\.text) }

    @Test func exactStringsInBackticksAreChips() throws {
        let cases = try #require(vectors("tap-to-copy")["chips"]?.items)
        #expect(cases.count == 11)
        for c in cases {
            let line = c["line"]?.text ?? ""
            #expect(Chips.of(line) == strings(c["want"]), "\(line)")
        }
    }

    @Test func theWordsSayWhichChip() throws {
        for w in try #require(vectors("tap-to-copy")["words"]?.items) {
            let chip = w["chip"]?.text ?? ""
            #expect(Chips.copied(chip) == w["copied"]?.text)
            #expect(Chips.copy(chip) == w["copy"]?.text)
            #expect(Chips.more(chip) == w["more"]?.text)
        }
    }

    @Test func eachKindHasItsNameAndRow() throws {
        let kinds = try #require(vectors("tap-to-copy")["kinds"]?.items)
        #expect(kinds.count == Chips.Kind.allCases.count)
        for k in kinds {
            let kind = try #require(Chips.Kind(rawValue: k["kind"]?.text ?? ""))
            #expect(kind.label == k["label"]?.text)
            #expect((kind.row?.label ?? "") == k["row"]?.text)
        }
        #expect(Chips.Kind(rawValue: "") == nil && Chips.Kind(rawValue: "url") == nil)
    }

    @Test func theSheetOffersOnlyWhatCanBeDone() throws {
        for c in try #require(vectors("tap-to-copy")["rows"]?.items) {
            let rows = Chips.rows(Chips.Kind(rawValue: c["kind"]?.text ?? ""), app: c["app"]?.flag ?? false, search: c["search"]?.flag ?? false, ask: c["ask"]?.flag ?? false)
            #expect(rows.map(\.label) == strings(c["want"]), "\(c.encoded)")
        }
    }

    /// The chips of a part, which its screen reader actions name.
    @Test func aPartNamesItsChips() {
        #expect(Chips.of(Block.item("•", "Train `IC 2417`, booking `KX7-QM4P`", 0)) == ["IC 2417", "KX7-QM4P"])
        #expect(Chips.of(Block.table(["Train", "Booking"], [["`RE 3310`", "`KX7-QM4P`"]], [])) == ["RE 3310", "KX7-QM4P"])
        #expect(Chips.of(Block.code("`IC 2417`")) == [])
    }

    /// A tap is a link of the app's own, and the words come back from it whole.
    @Test func aChipLinkCarriesItsWords() throws {
        for words in ["IC 2417", "Pier Street 12, Kessling", "a/b?c=d#e %"] {
            let u = try #require(Chips.link(words))
            #expect(Chips.words(u) == words)
        }
        #expect(Chips.words(URL(string: "https://example.org")!) == nil)
    }

    /// The phone's own detector names a kind only when it covers all of the chip.
    @Test func theDetectorNamesWholeChipsOnly() {
        #expect(Chips.detect("42 Harbour Road, Kessling, CA 94110")?.kind == .address)
        #expect(Chips.detect("mira@example.org")?.kind == .email)
        #expect(Chips.detect("KX7-QM4P") == nil)
        #expect(Chips.detect("Call +49 30 1234567 now") == nil)
    }

    /// One fixed sentence, the same bytes at every tier and on both phones, so the prefix stays stable.
    @Test func thePromptAsksForTheMarks() throws {
        let sentence = try #require(vectors("tap-to-copy")["sentence"]?.text)
        let now = Date(timeIntervalSince1970: 1_700_000_000)
        for tier in [Budget.Tier.minimal, .compact, .full] { for temporary in [false, true] {
            let s = Prompt.system(tier: tier, temporary: temporary, roundhouse: true, language: "English", instructions: "", memories: [], now: now)
            #expect(s.contains(sentence), "\(tier) \(temporary)")
        } }
    }
}
