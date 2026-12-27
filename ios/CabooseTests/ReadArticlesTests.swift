import Foundation
import Testing
@testable import Caboose

/// `read-articles.json`: pages whose article stands behind a form, a broken element or a menu. The Android app runs the same cases.
struct ReadArticlesTests {
    @Test func theArticleIsFoundAsOnAndroid() throws {
        let cases = try #require(try vectors("read-articles")["cases"]?.items)
        #expect(cases.count == 33)
        for c in cases {
            let name = c["name"]?.text ?? ""
            var html = c["html"]?.text ?? ""
            for f in c["repeat"]?.fields ?? [] {
                html = html.replacingOccurrences(of: f.key, with: String(repeating: f.value["text"]?.text ?? "", count: Int(f.value["times"]?.double ?? 0)))
            }
            let at = URL(string: "https://example.org/page"), doc = Web.text(html: html, at: at), text = doc.text
            for w in c["contact"]?.items ?? [] { #expect(doc.contact.contains(w.text ?? "?"), "\(name) contact \(doc.contact)") }
            for w in c["beside"]?.items ?? [] { #expect(doc.beside.contains(w.text ?? "?"), "\(name) beside") }
            for w in c["facts"]?.items ?? [] { #expect(Web.facts(html: html, at: at).text.contains(w.text ?? "?"), "\(name) facts") }
            #expect(Web.isPaid(html) == (c["paid"] == .bool(true)), "\(name) paid")
            for w in c["has"]?.items ?? [] { #expect(text.contains(w.text ?? "?"), "\(name) lost") }
            for w in c["hasNot"]?.items ?? [] { #expect(!text.contains(w.text ?? "?"), "\(name) kept \(w.text ?? "")") }
            if let start = c["judgedStarts"]?.text {
                let seen = RunningText.best(text, 4_000)
                #expect(seen.hasPrefix(start), "\(name) judged \(seen.prefix(60))")
            }
            if let least = c["least"]?.double { #expect(Double(text.count) >= least, "\(name)") }
            if c["empty"] == .bool(true) { #expect(!Web.hasWords(text), "\(name)") }
            #expect(Web.hasSignIn(html, text) == (c["signIn"] == .bool(true)), "\(name) sign-in")
        }
    }

    @Test func runningTextIsCountedAsOnAndroid() throws {
        for c in try #require(try vectors("read-articles")["running"]?.items) {
            let n = Double(RunningText.of(c["text"]?.text ?? ""))
            #expect(n >= c["min"]?.double ?? -1 && n <= c["max"]?.double ?? -1, "\(c["name"]?.text ?? "") \(n)")
        }
    }

    @Test func whatStandsBesideTheMainPartIsNotLost() async {
        let talk = String(repeating: "A guest writes that the wind on the deck was strong and that the children liked the first boat of the day. ", count: 5)
        let p = Web.Page(url: "https://example.org/ferry", title: "The new ferry", text: "The ferry runs again.", beside: talk, contact: "Phone 0123 456 789", paid: true)
        let shown = await WebPages.show(p, "", "", 6_000)
        #expect(shown.contains("Also on this page:\nPhone 0123 456 789") && shown.contains(PageReading.beside) && shown.contains(PageReading.paid))
        #expect(!shown.contains("A guest writes"))
        let found = await WebPages.show(p, "guest wind", "", 6_000)
        #expect(found.contains("A guest writes") && !found.contains(PageReading.beside))
        var long = p; long.text = String(repeating: "The ferry runs again.\n\n", count: 900)
        let far = await WebPages.show(long, "guest wind", "", 6_000)
        #expect(far.contains("A guest writes") && !far.contains("Nothing found"))
        #expect(p.facts().text.hasSuffix("Phone 0123 456 789"))
    }
}
