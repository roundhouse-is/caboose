import Foundation
import Testing
@testable import Caboose

private final class ReadPicturesHere {}

@MainActor @Suite struct ReadPicturesTests {
    private let all: JSON = try! vectors("read-pictures")

    private func picture(_ o: JSON) -> Web.Picture {
        Web.Picture(address: o["address"]?.text ?? "", alt: o["alt"]?.text ?? "", caption: o["caption"]?.text ?? "", figure: o["figure"]?.flag ?? false)
    }

    @Test func picturesArePickedAndDroppedByMarkupOnly() throws {
        for c in all["pages"]?.items ?? [] {
            let d = Web.text(html: c["html"]?.text ?? "", at: nil)
            #expect(d.title == c["title"]?.text, "\(c["name"]?.text ?? "") title")
            #expect(d.text == c["text"]?.text, "\(c["name"]?.text ?? "") text")
            #expect(d.pictures == (c["pictures"]?.items ?? []).map(picture), "\(c["name"]?.text ?? "") pictures")
        }
    }

    @Test func looksSayAndShowTheSameLines() throws {
        for c in all["looks"]?.items ?? [] {
            let look = PictureLook(kind: c["kind"]?.text ?? "", say: c["say"]?.text ?? "", detail: c["detail"]?.text ?? "")
            let p = picture(try #require(c["picture"]))
            #expect(PageReading.toolLine(1, p, look) == c["tool"]?.text, "\(c["name"]?.text ?? "")")
            let speech = PagePictures.speech(p, look)
            #expect(speech == c["speech"]?.text, "\(c["name"]?.text ?? "")")
            #expect((speech.isEmpty ? "" : Speakable.of(speech)) == (c["speech"]?.text ?? ""), "\(c["name"]?.text ?? "") speak")
        }
    }

    @Test func captionsAreSpokenOncePlainly() throws {
        for c in all["speech"]?.items ?? [] {
            let said = PagePictures.speech(picture(try #require(c["picture"])), nil)
            #expect(said == c["said"]?.text)
            #expect((said.isEmpty ? "" : Speakable.of(said)) == c["said"]?.text)
        }
        #expect(PageReading.parseLook(#"{"kind":"skip"}"#)?.skip == true)
        #expect(PageReading.parseLook("not json") == nil)
    }

    @Test func theCardSaysWhatItDidOnce() throws {
        for c in all["cards"]?.items ?? [] {
            let avail: VisionAvail = switch c["avail"]?.text ?? "" { case "yes": .yes; case "no": .no; default: .unknown }
            let kinds = (c["kinds"]?.items ?? []).compactMap(\.text)
            #expect(PageReading.cardLine(kinds, c["total"]?.count ?? 0, avail, c["looked"]?.count ?? 0) == c["line"]?.text)
        }
        let eight = (1...8).map { Web.Picture(address: "https://example.com/\($0).png", alt: "P\($0)", caption: "", figure: false) }
        #expect(PageReading.chosen(eight, "", nil).count == 6)
        let figs = [Web.Picture(address: "a", alt: "A", caption: "", figure: false), Web.Picture(address: "b", alt: "", caption: "Cap", figure: true), Web.Picture(address: "c", alt: "C", caption: "Caption", figure: false)]
        #expect(PageReading.chosen(figs, "", nil).map(\.address) == ["b", "c", "a"])
    }

    @MainActor private final class FakeHost: PageReadingHost {
        let settings: Settings
        var now = Date(timeIntervalSince1970: 1_000)
        let publicURL: Bool, kagi: Bool, phoneMode: String
        let browserText: String?
        let free: [String: String]
        var calls: [String] = []
        var saved: [[String: SearchRest]] = []
        var looks: [String] = []
        var active = 0, maxActive = 0
        var refuseOne = false
        var answer = #"{"kind":"chart","say":"A chart shows Nano ahead of four others.","detail":"Bars compare Nano and four others."}"#
        let page: Web.Page

        init(_ s: Settings, publicURL: Bool = true, kagi: Bool = false, phone: String = "refuse", browser: String? = nil, free: [String: String] = [:], page: Web.Page = Web.Page(url: "https://example.com/a", text: "")) {
            settings = s; self.publicURL = publicURL; self.kagi = kagi; phoneMode = phone; browserText = browser; self.free = free; self.page = page
        }
        func saveRests(_ rests: [String: SearchRest], _ last: [String: Date]) { saved.append(rests) }
        func caps() -> Caps { Caps(vision: capsVision, visionKnown: capsKnown) }
        var capsVision = true, capsKnown = true
        func looker() -> String { "looker" }
        func look(_ model: String, _ system: String, _ user: String, _ jpeg: Data) async throws -> String {
            active += 1; maxActive = max(maxActive, active)
            defer { active -= 1 }
            try await Task.sleep(for: .milliseconds(15))
            looks.append(user)
            if refuseOne, user.contains("Chart 2") { throw ServerError.refused(400, "The model does not support images") }
            return answer
        }
        func refusedPhoto(_ model: String) {}
        func image(_ url: String) async -> Data? { Data([1, 2, 3]) }
        func prepareImage(_ data: Data) async -> Data? { data }
        func kagiSignedIn() -> Bool { kagi }
        func kagiRead(_ url: String) async -> String? { calls.append("kagi"); return "# Kagi page\n\nWords from Kagi." }
        func freeRead(_ kind: SearchKind, _ url: String) async -> String? {
            calls.append(kind.id)
            switch free[kind.id] {
            case "ok": return "# \(kind.label) page\n\nWords from \(kind.label)."
            case "fault": return nil
            default: return nil
            }
        }
        func phone(_ url: String) async throws -> Web.Page {
            if phoneMode == "refuse" { throw PageAnswered(status: 403, page: nil) }
            if phoneMode == "empty" { return Web.Page(url: url, text: "") }
            if !page.text.isEmpty { return page }
            return Web.Page(url: url, title: "Phone", text: "Words from phone.")
        }
        func browser(_ url: String) async throws -> Web.Page? { browserText.map { Web.Page(url: url, title: "Drawn", text: $0) } }
        func isPublic(_ url: String) -> Bool { publicURL }
    }

    @Test func publicRefusalsFollowTheChainWithItsRestsAndOffSwitches() async throws {
        let now = Date(timeIntervalSince1970: 1_000)
        for c in all["fallback"]?.items ?? [] {
            let name = c["name"]?.text ?? ""
            let off = Set((c["off"]?.items ?? []).compactMap(\.text))
            var rests: [String: SearchRest] = [:]
            for f in c["rests"]?.fields ?? [] { rests[f.key] = SearchRest(until: now.addingTimeInterval(Double(f.value.count ?? 0)), reason: "fault") }
            var free: [String: String] = [:]
            for f in c["free"]?.fields ?? [] { free[f.key] = f.value.text }
            var st = Settings(); st.searchOff = off; st.searchRests = rests
            let host = FakeHost(st, publicURL: name != "privateRefusal", kagi: c["kagi"]?.flag ?? false, phone: c["phone"]?.text ?? "", browser: c["browser"]?.flag == true ? "Words drawn by the browser." : nil, free: free)
            do {
                let p = try await PageReading.read(c["url"]?.text ?? "", host)
                #expect(p.readBy == c["readBy"]?.text, "\(name) readBy")
                #expect(PageReading.sourceLine(p.readBy) == c["source"]?.text, "\(name) source")
                if name == "allFail" { Issue.record("allFail should throw") }
                if !(c["readBy"]?.text ?? "").isEmpty { #expect(!p.text.isEmpty) }
            } catch is PageUnread {
                #expect(name == "allFail")
            } catch let e as PageAnswered {
                #expect(name == "privateRefusal" && e.status == 403)
            }
            #expect(host.calls == (c["called"]?.items ?? []).compactMap(\.text), "\(name) calls")
        }
    }

    @Test func addressesAndTheKagiHook() {
        #expect(PageReading.isPublic("https://example.com/a"))
        #expect(!PageReading.isPublic("http://192.168.1.20/page") && !PageReading.isPublic("http://localhost/page") && !PageReading.isPublic("http://printer.local/page") && !PageReading.isPublic("https://user:pass@example.com/page"))
        #expect(PageReading.hasLongToken("https://example.com/a?token=12345678901234567890123456789012") && !PageReading.hasLongToken("https://example.com/a?id=7"))
        #expect(PageReading.withoutQuery("https://example.com/a?token=12345678901234567890123456789012") == "https://example.com/a")
        #expect(!PageReading.KagiExtract.signedIn(Settings()))
        #expect(PageReading.sourceLine("Kagi") == "Read through Kagi · about 0.4 cents")
    }

    private func paged(_ n: Int) -> Web.Page {
        let body = (1...n).map { i in i == 1 ? "![Solar over time](https://example.com/1.png)" : "![Chart \(i)](https://example.com/\(i).png)" }.joined(separator: "\n\n")
        let pics = [Web.Picture(address: "https://example.com/1.png", alt: "", caption: "Solar over time", figure: true)] + (2...max(2, n)).prefix(n - 1).map { Web.Picture(address: "https://example.com/\($0).png", alt: "Chart \($0)", caption: "", figure: false) }
        return Web.Page(url: "https://example.com/a", title: "Solar", text: "Words before.\n\n\(body)\n\nWords after.", pictures: pics)
    }

    @Test func sixAtMostThreeAtOnceAndMoreIsOffered() async throws {
        let p = paged(8)
        let host = FakeHost(Settings(), phone: "ok", page: p)
        PageReading.host = host
        defer { PageReading.host = nil; PageReading.forgetPictures() }
        let out = try await WebPages.read("https://example.com/a", search: "", parts: "", room: 8_000, host: host)
        #expect(host.looks.count == 6 && host.maxActive <= 3)
        #expect(out.contains("[Picture 1, a chart, described by your server: Bars compare Nano and four others. Caption on the page: Solar over time. Address: https://example.com/1.png]"))
        #expect(out.contains("Ask to see more of the pictures"))
        #expect(PageReading.picture("https://example.com/1.png") != nil)
    }

    @Test func noVisionModelUsesCaptionsOnceAndMakesNoLook() async throws {
        let p = Web.Page(url: "https://example.com/a", title: "Solar", text: "Words.\n\n![Solar by year](https://example.com/a.png)\n\n![Other](https://example.com/b.png)\n\n![Third](https://example.com/c.png)", pictures: [
            Web.Picture(address: "https://example.com/a.png", alt: "Solar by year", caption: "", figure: false),
            Web.Picture(address: "https://example.com/b.png", alt: "Other", caption: "", figure: false),
            Web.Picture(address: "https://example.com/c.png", alt: "Third", caption: "", figure: false),
        ])
        let host = FakeHost(Settings(), phone: "ok", page: p); host.capsVision = false; host.capsKnown = true
        PageReading.host = host
        defer { PageReading.host = nil; PageReading.forgetPictures() }
        let out = try await WebPages.read("https://example.com/a", search: "", parts: "", room: 8_000, host: host)
        #expect(host.looks.isEmpty && out.contains("This page has 3 pictures. No model on this server looks at pictures, so only their captions are given.") && out.contains("Solar by year"))
    }

    @Test func anUnknownListTriesAndARefusalKeepsItsCaption() async throws {
        let p = paged(3)
        let host = FakeHost(Settings(), phone: "ok", page: p); host.capsVision = true; host.capsKnown = false; host.refuseOne = true
        PageReading.host = host
        defer { PageReading.host = nil; PageReading.forgetPictures() }
        let out = try await WebPages.read("https://example.com/a", search: "", parts: "", room: 8_000, host: host)
        #expect(host.looks.count == 3 && out.contains("Chart 2") && out.contains("Bars compare Nano"))
    }
}
