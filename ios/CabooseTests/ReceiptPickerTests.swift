import Foundation
import Testing
@testable import Caboose

/// The picker rows, running total and receipt details in receipt-picker.json, which the Android app reads too.
struct ReceiptPickerTests {
    private let doc: JSON
    private let rows: [JSON]
    init() throws {
        doc = try vectors("receipt-picker")
        rows = try #require(doc["rows"]?.items)
    }
    private func s(_ j: JSON?, _ k: String) -> String { j?[k]?.word ?? "" }
    private func offer(_ row: JSON, _ idx: Int) -> ReceiptOffer {
        ReceiptOffer(box: 1, uid: idx + 1, messageId: "<\(s(row, "id"))@receipt-picker.example>", subject: s(row, "subject"),
                     sender: s(row, "sender"), senderName: s(row, "senderName"), at: ISO8601DateFormatter().date(from: s(row, "at"))!,
                     amount: s(row, "amount"), ticked: row["counted"]?.flag ?? true)
    }
    private func info(_ row: JSON) -> ReceiptInfo { ReceiptPicker.read(s(row, "text")) }

    @Test func theInstructionIsTheSameOnBothPhones() {
        #expect(s(doc, "instruction") == "Tick the receipts that belong to this trip.")
        #expect(ReceiptPicker.instruction == s(doc, "instruction"))
        #expect(ReceiptPicker.openMail == "Open the mail")
        #expect(ReceiptPicker.choice == "Counts for this trip")
    }

    @Test func eachRowShowsItsTitleLineSpokenLabelAndCheckbox() throws {
        #expect(rows.count >= 11)
        for (idx, row) in rows.enumerated() {
            let id = s(row, "id"), o = offer(row, idx), zone = try #require(TimeZone(identifier: s(row, "zone"))), counted = row["counted"]?.flag ?? false
            let got = info(row)
            #expect(ReceiptPicker.title(o) == s(row, "title"), "\(id) title")
            #expect(ReceiptPicker.line(o, zone: zone, info: got) == s(row, "line"), "\(id) line")
            #expect(ReceiptPicker.spoken(o, zone: zone, info: got) == s(row, "spoken"), "\(id) spoken")
            #expect(ReceiptPicker.checkbox(counted) == s(row, "check"), "\(id) check")
            #expect(!ReceiptPicker.line(o, zone: zone, info: got).contains("@"), "\(id) line shows an address")
            #expect(!ReceiptPicker.line(o, zone: zone, info: got).localizedCaseInsensitiveContains("[via "), "\(id) line shows a relay")
            if !ReceiptPicker.merchant(o).isEmpty {
                let titleWords = Set(ReceiptPicker.title(o).lowercased().split { !$0.isLetter && !$0.isNumber }.map(String.init))
                let whatWords = Set(ReceiptPicker.what(o).lowercased().split { !$0.isLetter && !$0.isNumber }.map(String.init))
                #expect(titleWords.isDisjoint(with: whatWords), "\(id) repeats a word on both lines")
                #expect(ReceiptPicker.title(o) != s(row, "subject"), "\(id) title shows the full subject")
            } else {
                #expect(ReceiptPicker.title(o) != "Unknown sender", "\(id) title uses a placeholder")
            }
        }
    }

    @Test func rowsAreOrderedOldestFirstByWhenEachHappened() throws {
        let byId = Dictionary(uniqueKeysWithValues: rows.enumerated().map { (s($0.element, "id"), (offer($0.element, $0.offset), info($0.element))) })
        let cases = try #require(doc["order"]?.items)
        #expect(!cases.isEmpty)
        for c in cases {
            let zone = try #require(TimeZone(identifier: s(c, "zone")))
            let ids = (c["rows"]?.items ?? []).compactMap(\.word)
            let input = try ids.map { try #require(byId[$0]).0 }
            let infos = try Dictionary(uniqueKeysWithValues: ids.map { id in let pair = try #require(byId[id]); return (pair.0.id, pair.1) })
            let got = ReceiptPicker.sorted(input, zone: zone, infos: infos).map {
                String($0.messageId.dropFirst().prefix { $0 != "@" })
            }
            let expected = (c["expect"]?.items ?? []).compactMap(\.word)
            #expect(got == expected, "\(s(c, "id"))")
        }
    }

    @Test func defaultSelectionSkipsUntickedOffersAndOldJsonDefaultsTicked() throws {
        let offers = rows.enumerated().map { offer($0.element, $0.offset) }
        let expected = Set((doc["defaultSelected"]?.items ?? []).compactMap { $0.word.map { "<\($0)@receipt-picker.example>" } })
        #expect(ReceiptPicker.defaultIds(offers) == expected)
        let legacy = #"{"box":1,"uid":7,"messageId":"<old@trip.example>","subject":"Your ride receipt","sender":"r@t.example","senderName":"Taxis Lisboa","at":800000000,"amount":"14.20 EUR"}"#
        let decoded = try JSONDecoder().decode(ReceiptOffer.self, from: Data(legacy.utf8))
        #expect(decoded.ticked)
    }

    @Test func theRunningTotalCountsOnlyTickedReceipts() throws {
        let offers = Dictionary(uniqueKeysWithValues: rows.enumerated().map { (s($0.element, "id"), offer($0.element, $0.offset)) })
        for c in doc["totals"]?.items ?? [] {
            let ticked = (c["ticked"]?.items ?? []).compactMap { offers[$0.word ?? ""] }
            #expect(ReceiptPicker.total(ticked) == s(c, "expect"), "\(s(c, "id"))")
        }
    }

    @Test func detailsShowTheReceiptAndTheSafeSender() throws {
        let byId = Dictionary(uniqueKeysWithValues: rows.enumerated().map { (s($0.element, "id"), ($0.element, $0.offset)) })
        for c in doc["details"]?.items ?? [] {
            let row = try #require(byId[s(c, "row")]?.0), idx = try #require(byId[s(c, "row")]?.1)
            let e = try #require(c["expect"]), o = offer(row, idx), zone = try #require(TimeZone(identifier: s(row, "zone")))
            let d = ReceiptPicker.details(o, zone: zone, info: info(row))
            #expect(d.merchant == s(e, "merchant"), "\(s(c, "id")) merchant")
            #expect(d.whenText == s(e, "when"), "\(s(c, "id")) when")
            #expect(d.amount == s(e, "amount"), "\(s(c, "id")) amount")
            #expect(d.place == s(e, "place"), "\(s(c, "id")) place")
            #expect(d.subject == s(e, "subject"), "\(s(c, "id")) subject")
            #expect(d.sender == s(e, "sender"), "\(s(c, "id")) sender")
            #expect(d.text == s(e, "text"), "\(s(c, "id")) text")
            #expect(!d.sender.contains("@"), "\(s(c, "id")) sender is an address")
            #expect(ReceiptPicker.openMail == s(e, "open"))
            #expect(ReceiptPicker.choice == s(e, "choice"))
        }
    }
}
