import Foundation
import Testing
@testable import Caboose

/// The same shared cases as MailLookTest on Android, with the bounds a kept look must hold.
@MainActor struct MailLookTests {
    private func block(_ b: JSON) -> MailLook.Block? {
        if let s = b["heading"]?.text { return .heading(s) }
        if let s = b["para"]?.text { return .para(s) }
        if let row = b["row"]?.items { return row.count == 2 ? .row(row[0].text ?? "", row[1].text ?? "") : nil }
        if let t = b["table"] {
            guard let headers = t["headers"]?.items?.map({ $0.text ?? "" }), let rows = t["rows"]?.items?.map({ $0.items?.map { $0.text ?? "" } ?? [] }) else { return nil }
            return .table(headers: headers, rows: rows)
        }
        if let items = b["list"]?.items { return .list(items.map { $0.text ?? "" }) }
        return nil
    }

    @Test func theSharedCasesHold() throws {
        let cases = try #require(try vectors("mail-view")["look"]?["cases"]?.items)
        for c in cases {
            let blocks = try #require(c["blocks"]?.items).compactMap(block)
            let want = MailLook.Look(blocks: blocks, smallPrint: try #require(c["smallPrint"]?.items).map { $0.text ?? "" })
            let got = MailLook.of(c["html"]?.text ?? "", unsubscribe: c["unsubscribe"]?.text ?? "")
            #expect(got == want, Comment(rawValue: c["name"]?.text ?? ""))
        }
    }

    @Test func encodeAndDecodeKeepTheLook() throws {
        let cases = try #require(try vectors("mail-view")["look"]?["cases"]?.items)
        for c in cases {
            let look = MailLook.of(c["html"]?.text ?? "", unsubscribe: c["unsubscribe"]?.text ?? "")
            #expect(MailLook.decode(MailLook.encode(look)) == look, Comment(rawValue: c["name"]?.text ?? ""))
        }
    }

    @Test func neverFoldsADeadline() {
        let html = "<footer><p>Free cancellation until 6 January 2027, 18:00.</p><p>Total 312.40 EUR</p><p>Booking 4400112233</p></footer><p><a href='https://rentacar.example/unsubscribe'>Unsubscribe</a></p><p>Offer ends 6 January 2027, 18:00</p>"
        let look = MailLook.of(html)
        let body = look.blocks.compactMap { b -> String? in if case .para(let s) = b { return s }; return nil }
        #expect(body.contains("Free cancellation until 6 January 2027, 18:00."))
        #expect(body.contains("Total 312.40 EUR"))
        #expect(body.contains("Booking 4400112233"))
        #expect(body.contains("Offer ends 6 January 2027, 18:00"))
        #expect(look.smallPrint.contains("Unsubscribe (rentacar.example)"))
        #expect(!look.smallPrint.contains { $0.contains("cancellation") || $0.contains("312.40") || $0.contains("4400112233") || $0.contains("6 January") })
    }

    @Test func boundsHold() {
        let huge = "<div>" + String(repeating: "<span>a </span>", count: 200_000) + "</div>"
        #expect(MailLook.encode(MailLook.of(huge)).utf8.count <= 60_000)
        let big = "<p>" + String(repeating: "x", count: 2_100_000) + "</p>"
        #expect(MailLook.encode(MailLook.of(big)).utf8.count <= 60_000)
        let deep = String(repeating: "<div>", count: 3_000) + "Still here" + String(repeating: "</div>", count: 3_000)
        #expect(!MailLook.of(deep).blocks.isEmpty)
        let evil = "<p>&lt;script&gt;alert(1)&lt;/script&gt;</p>"
        #expect(MailLook.of(evil).blocks == [.para("<script>alert(1)</script>")])
        #expect(!MailLook.encode(MailLook.of(evil)).contains("<p>"))
        #expect(MailLook.encode(MailLook.of("<p>" + String(repeating: "&", count: 100_000) + "</p>")).utf8.count <= 60_000)
    }

    /// A mail is read beside the main thread, where iOS gives 512 KB of stack. Too deep a mail would end the app, and again at the next look.
    @Test(arguments: ["<div>", "<table><tr><td>", "<span>", "<a href=x>", "<ul><li>"]) func aDeepMailFitsTheStackOfItsThread(open: String) async {
        let words = await withCheckedContinuation { done in
            let t = Thread { done.resume(returning: MailLook.encode(MailLook.of("<p>Before</p>" + String(repeating: open, count: 1_000) + "Still here"))) }
            t.stackSize = 512 * 1_024
            t.start()
        }
        #expect(words.contains("Before") && words.contains("Still here"))
    }

    /// Text that scans slowly costs no more than its length, and the clock is asked between tags. Neither is measured in seconds, since a busy
    /// machine takes any number of them.
    @Test func hostileRunsStayWithinTheTimeCap() {
        for run in ["a-", "--"] {
            let grows = growth(of: { "<p>" + String(repeating: run, count: $0) + "</p>" }, from: 12_500) { _ = MailLook.of($0) }
            #expect(grows < 9, "\(run) takes \(grows) times the work for four times the text")
        }
        // The clock ends the reading of tags that never close, so what is left is the work for the first few.
        let open = growth(of: { String(repeating: "<a ", count: $0) }, from: 5_000) { _ = MailLook.of($0, seconds: 0) }
        #expect(open < 9, "tags that never close take \(open) times the work for four times the mail")
        let look = MailLook.of(String(repeating: "x<b></b>", count: 5_000), seconds: 0)
        #expect(MailLook.encode(look).count { $0 == "x" } <= 16, "the clock is asked every 16 tags or texts")
    }
}
