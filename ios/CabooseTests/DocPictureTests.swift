import Foundation
import Testing
import UIKit
@testable import Caboose

/// Pictures in documents. The cases are those of `DocContextTest`, `DocWebTest` and `WebPictureTest` on Android.
struct DocPictureTests {
    private static func photo(_ clear: Bool = false) -> Data {
        let f = UIGraphicsImageRendererFormat(); f.opaque = !clear; f.scale = 1
        let r = UIGraphicsImageRenderer(size: CGSize(width: 40, height: 20), format: f)
        return clear ? r.pngData { $0.cgContext.fillEllipse(in: CGRect(x: 0, y: 0, width: 20, height: 20)) } : r.jpegData(withCompressionQuality: 0.9) { UIColor.red.setFill(); $0.fill(CGRect(x: 0, y: 0, width: 40, height: 20)) }
    }
    /// A chat with two pictures.
    private func chat() throws -> (Store, Chat, [String]) {
        let s = try Store.temporary(), c = Chat(title: "a", system: "")
        s.context.insert(c)
        let files = try [s.keep(Self.photo(), as: "jpg"), s.keep(Self.photo(true), as: "png")]
        for (i, f) in files.enumerated() { let e = Entry(order: i, role: .user, text: "Look", file: f); s.context.insert(e); e.chat = c }
        return (s, c, files)
    }
    private func write(_ c: Chat, _ name: String, _ text: String, _ kind: String = "markdown") async -> DocTurn.Out {
        await DocTurn(c).handle(0, JSON.obj(("name", .string(name)), ("kind", .string(kind)), ("text", .string(text))).encoded)
    }

    @Test func aNumberBecomesTheNameOfTheFile() {
        let t = DocPictures.settle("![Pots](picture:2)\n![x](picture:9) ![y](https://a.example/picture:1)", ["a.jpg", "b.png"])
        #expect(t == "![Pots](picture:b.png)\n![x](picture:9) ![y](https://a.example/picture:1)" && DocPictures.used(t) == ["b.png", "9"])
        #expect(DocPictures.used("![a](picture:../../secret)") == ["secret"], "a name cannot lead out of the folder")
        #expect(DocPictures.hint(0) == "" && DocPictures.hint(2).contains("picture:2"))
    }
    @Test func aPictureOnItsOwnLineIsOne() {
        #expect(Markdown.blocks("Two pots\n![The pots](picture:2)\n![Far](<https://e.org/a.png> \"t\")\nSee ![x](picture:1) here") == [.paragraph("Two pots"), .picture("The pots", "picture:2"), .picture("Far", "https://e.org/a.png"), .paragraph("See ![x](picture:1) here")])
        #expect(Markdown.plain("![The pots](picture:2)\n![Far](https://e.org/a.png)") == "The pots\n\nFar (https://e.org/a.png)" && Speakable.of("![The pots](picture:2)") == "The pots.")
    }
    @Test func aWebPageShowsThePicturesOfItsChat() async throws {
        let (s, c, files) = try chat()
        let o = await write(c, "Fern", "<h1>Fern</h1><img src='picture:1'><i style=\"background:url(picture:2)\">a</i>", "html")
        #expect(o.ok && o.live.text == "<h1>Fern</h1><img src='picture:\(files[0])'><i style=\"background:url(picture:\(files[1]))\">a</i>")
        #expect(await write(c, "Ivy", "<img src='picture:7'>", "html").result.contains("There is no picture named 7."))
        s.deletePicture(c.ordered[0])
        let p = await DocPictures.page(o.live.text, "Fern", in: s.media)
        #expect(p.refusal == nil && p.pictures[files[0]]?.mime == "image/svg+xml" && p.pictures[files[1]]?.mime == "image/png")
        #expect(await DocTurn(c).handle(0, #"{"name":"Fern","change":[{"find":"Fern","put":"Ferns"}]}"#).ok, "a picture that was deleted is no fault of a change")
    }
    @Test func aPdfHasThePicture() async throws {
        let (s, c, _) = try chat(), o = await write(c, "Pots", "# Pots\n\n![Two pots](picture:1)")
        func size(_ text: String) async throws -> Int { try await DocPaper.pdf("Pots", .markdown, text) { DocPictures.read($0, in: s.media) }.count }
        #expect(try await size(o.live.text) > size("# Pots\n\n*Two pots*") + 200)
    }
    @Test func aPictureFromTheWebIsLoadedOnceAndGoesWithItsDocument() async throws {
        let (s, c, files) = try chat(), server = try StandIn()
        let photo = Self.photo()
        server.on("/a.png") { _ in .init(type: "image/png", headers: ["Set-Cookie": "who=me"], pieces: [photo]) }
        let u = server.url + "/a.png"
        let pots = await write(c, "Pots", "![A](\(u))\n[link](\(u))\n![B](picture:1)"), copy = await write(c, "Copy", "Words")
        #expect(pots.ok && copy.ok)
        let d = try #require(c.papers.first { $0.name == "Pots" })
        #expect(await s.load(u, into: d) == nil)
        let used = DocPictures.used(d.newest!.text), all = { Set((try? FileManager.default.contentsOfDirectory(atPath: s.media.path)) ?? []) }
        #expect(used.count == 2 && used[1] == files[0] && all().contains(used[0]) && d.newest!.text.contains("[link](\(u))") && d.versions.count == 1)
        _ = try await WebPicture.fetch(u)
        #expect(server.requests.filter { $0.path == "/a.png" }.allSatisfy { $0.headers["cookie"] == nil && $0.headers["Cookie"] == nil })
        s.delete(c.papers.first { $0.name == "Copy" }!)
        #expect(all().contains(used[0]), "it is still shown")
        s.delete(d)
        #expect(all() == Set(files))
    }
    @Test func whatCannotBeLoadedIsSaid() async throws {
        let (s, c, _) = try chat(), server = try StandIn()
        server.on("/no.png") { _ in .json(404, "") }
        server.on("/text") { _ in .json(200, "words") }
        _ = await write(c, "Pots", "![A](\(server.url)/text)")
        #expect(await s.load(server.url + "/no.png", into: c.papers[0]) == "There is no picture at this address.")
        #expect(await s.load(server.url + "/text", into: c.papers[0]) == "There is no picture at this address.")
        #expect(await s.load("http://127.0.0.1:1/a.png", into: c.papers[0]) == "This address cannot be reached.")
        await #expect(throws: ToolFault.self) { try await WebPicture.fetch(server.url + "/text", most: 3) }
        #expect(WebPicture.put("![A](http://a/b)\n[l](http://a/b)\n![B](http://a/b \"t\")\n![C](http://a/b2)", "http://a/b", "n.jpg") == "![A](picture:n.jpg)\n[l](http://a/b)\n![B](picture:n.jpg \"t\")\n![C](http://a/b2)")
    }
}
