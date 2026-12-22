import Foundation
import Testing
@testable import Caboose

private final class PageHere {}

/// `read-pages.json` and `read-page-framework.html` are the cases that the Android app runs too.
struct ReadPagesTests {
    @Test func pagesAreReadAsOnAndroid() throws {
        let all = try vectors("read-pages"), cases = try #require(all["cases"]?.items)
        #expect(cases.count == 9)
        for c in cases {
            let name = c["name"]?.text ?? "", url = c["url"]?.text ?? "https://example.org/page"
            let html: String
            if let file = c["file"]?.text {
                let at = try #require(Bundle(for: PageHere.self).url(forResource: file, withExtension: nil))
                html = try String(contentsOf: at, encoding: .utf8)
            } else { html = c["html"]?.text ?? "" }
            let d = Web.text(html: html, at: URL(string: url))
            let words = ((d.title.isEmpty ? "" : "# \(d.title)\n\n") + d.text).trimmingCharacters(in: .whitespacesAndNewlines)
            let speaks = Speakable.of(words, nil)
            #expect(d.title == c["title"]?.text, "\(name) title")
            #expect(d.text == c["text"]?.text, "\(name) text")
            #expect(speaks == c["speaks"]?.text, "\(name) speaks")
            let links = (c["links"]?.items ?? []).map { Web.Link(label: $0["label"]?.text ?? "", url: $0["url"]?.text ?? "") }
            #expect(d.links == links, "\(name) links")
            if name == "fixture" {
                let leaks = ["div:last-child", "Copy url to clipboard", "Download PNG", "Back to Blog", "0%",
                    "window.", "application/json", "do not read", "json html leak", "script leak", "style leak",
                    "SVG title leak", "SVG text leak", "Template leak", "NAV leak", "Footer leak", "lantern-"]
                for leak in leaks {
                    #expect(!d.text.contains(leak), "text: \(leak)")
                    #expect(!speaks.contains(leak), "speaks: \(leak)")
                }
                #expect(d.text.contains("Lantern Loop keeps a whole week on one small board"))
                #expect(d.text.contains("Why we built Lantern Loop"))
                #expect(d.text.contains("| Network | 12 | 9 EUR |"))
                #expect(d.text.contains("```\nboard = plan.week(\"north\")\nprint(board.closures)\n```"))
                #expect(d.text.contains("Quiet hours"))
                #expect(speaks.contains("A code example is shown on the page."))
            }
        }
    }

    @Test func addressesKeepTheirBracketsAndMatchAndroid() throws {
        let all = try vectors("read-pages"), cases = try #require(all["addresses"]?.items)
        #expect(cases.count == 8)
        for c in cases {
            let text = c["text"]?.text ?? "", want = c["url"]?.text ?? ""
            #expect(PageReading.address(text) == want, "\(text)")
        }
    }
}
