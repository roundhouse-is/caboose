import Foundation
import Testing
@testable import Caboose

/// `read-articles.json`: pages whose article stands behind a form, a broken element or a menu. The Android app runs the same cases.
struct ReadArticlesTests {
    @Test func theArticleIsFoundAsOnAndroid() throws {
        let cases = try #require(try vectors("read-articles")["cases"]?.items)
        #expect(cases.count == 21)
        for c in cases {
            let name = c["name"]?.text ?? ""
            var html = c["html"]?.text ?? ""
            for f in c["repeat"]?.fields ?? [] {
                html = html.replacingOccurrences(of: f.key, with: String(repeating: f.value["text"]?.text ?? "", count: Int(f.value["times"]?.double ?? 0)))
            }
            let text = Web.text(html: html, at: URL(string: "https://example.org/page")).text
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
}
