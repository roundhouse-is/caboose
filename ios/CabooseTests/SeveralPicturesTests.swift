import CoreGraphics
import Foundation
import ImageIO
import Synchronization
import Testing
import UniformTypeIdentifiers
@testable import Caboose

/// A picture that is changed with others used for it, from the message to the request. The cases are those of `SeveralPicturesTest` on Android.
struct SeveralPicturesTests {
    private nonisolated static let image = #"{"data":[{"b64_json":"iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8DwHwAFBQIAX8jx0gAAAABJRU5ErkJggg=="}]}"#
    private final class Says: Sendable { let state = Mutex((several: 200, one: 200, earlier: 0.9)) }
    private let says = Says(), s: StandIn, a: AppModel
    private let benchPng = Self.png(width: 1), face = Self.png(width: 2), hat = Self.png(width: 3)
    private static func png(width: Int) -> Data {
        let ctx = CGContext(data: nil, width: width, height: 1, bitsPerComponent: 8, bytesPerRow: 0, space: CGColorSpaceCreateDeviceRGB(), bitmapInfo: CGImageAlphaInfo.noneSkipLast.rawValue)!
        ctx.setFillColor(red: 0.2, green: 0.4, blue: 0.6, alpha: 1)
        ctx.fill(CGRect(x: 0, y: 0, width: width, height: 1))
        let out = NSMutableData()
        let dest = CGImageDestinationCreateWithData(out, UTType.png.identifier as CFString, 1, nil)!
        CGImageDestinationAddImage(dest, ctx.makeImage()!, nil)
        CGImageDestinationFinalize(dest)
        return out as Data
    }
    private static func partLabels(_ req: StandIn.Request) -> [String] {
        guard let ct = req.headers["content-type"], let markRange = ct.range(of: "boundary=") else { return [] }
        let boundary = Data(("--" + ct[markRange.upperBound...].trimmingCharacters(in: .whitespaces)).utf8)
        let sep = Data("\r\n\r\n".utf8), crlf = Data("\r\n".utf8)
        var out: [String] = []
        var cursor = req.bytes.startIndex
        while let start = req.bytes.range(of: boundary, in: cursor..<req.bytes.endIndex) {
            let partStart = start.upperBound
            guard let next = req.bytes.range(of: boundary, in: partStart..<req.bytes.endIndex) else { break }
            cursor = next.lowerBound
            guard let headEnd = req.bytes.range(of: sep, in: partStart..<next.lowerBound) else { continue }
            let head = String(decoding: req.bytes[partStart..<headEnd.lowerBound], as: UTF8.self)
            guard head.contains("filename=") else { continue }
            var payload = req.bytes[headEnd.upperBound..<next.lowerBound]
            if payload.suffix(2) == crlf { payload = payload.dropLast(2) }
            guard let src = CGImageSourceCreateWithData(Data(payload) as CFData, nil),
                  let props = CGImageSourceCopyPropertiesAtIndex(src, 0, nil) as? [CFString: Any],
                  let w = props[kCGImagePropertyPixelWidth] as? Int else { continue }
            switch w {
            case 1: out.append("BENCH")
            case 2: out.append("FACE")
            case 3: out.append("HATS")
            default: break
            }
        }
        return out
    }
    init() throws {
        s = try StandIn(); a = try fresh()
        let says = says
        s.on("/v1/systemone") { r in
            let p = says.state.withLock { $0.earlier }
            return .json(200, r.body.contains("criteria") ? #"{"answers":{"which":{"type":"choice","probabilities":{"earlier":\#(p),"photo":\#(1 - p)}}}}"# : #"{"answers":{"change":{"noul":0.9},"photo":{"noul":0.9}}}"#)
        }
        s.on("/v1/chat/completions") { _ in .words("two people on a bench") }
        s.on("/v1/images/generations") { _ in .json(200, Self.image) }
        s.on("/v1/images/edits") { r in
            let code = says.state.withLock { r.body.components(separatedBy: "filename=").count > 2 ? $0.several : $0.one }
            return .json(code, code == 200 ? Self.image : "{}")
        }
    }
    private func set(several: Int? = nil, one: Int? = nil, earlier: Double? = nil) { says.state.withLock { if let several { $0.several = several }; if let one { $0.one = one }; if let earlier { $0.earlier = earlier } } }
    private func connect(named: Bool = true, takes: Bool = true, most: Int? = nil) throws {
        var flux = ServerModel(id: "flux", kind: "image_generation", vision: takes)
        flux.pictures = most
        let more = named ? [ServerModel(id: "image-edit", kind: "image_generation", vision: true)] : []
        try a.connect(url: s.url, key: "", list: ModelList(models: [ServerModel(id: "m", tools: true, vision: true), flux] + more + [ServerModel(id: "decision", kind: "decision", decision: true)], roundhouse: true, url: s.url), chatModel: "m")
        a.choose(.images, "flux")
    }
    /// A chat with one drawn picture, whose file says BENCH.
    private func bench(named: Bool = true, takes: Bool = true, most: Int? = nil) async throws -> (ChatModel, Entry) {
        try connect(named: named, takes: takes, most: most)
        let c = ChatModel(a)
        c.submit("two people on a bench", mode: .image); await c.wait()
        let e = try #require(c.entries.last { $0.kind == .picture })
        e.file = try a.store.keep(benchPng, as: "png")
        return (c, e)
    }
    private func sent(_ path: String) -> [String] { s.requests.filter { $0.path == path }.map(\.body) }
    private var orders: [[String]] { s.requests.filter { $0.path == "/v1/images/edits" }.map(Self.partLabels) }
    private func ask(_ c: ChatModel, _ words: String, _ photos: [Data], turned: Int? = nil) async throws -> Entry {
        c.mode = .image; c.photos = photos; c.turned = turned; c.draft = words
        c.send(); await c.wait()
        return try #require(c.entries.last)
    }

    @Test func whatIsSaidUnderEachPicture() throws {
        for r in try #require(try vectors("picture-roles")["roles"]?.items) {
            let made = r["made"]?.flag == true, n = r["photos"]?.count ?? 0, most = r["most"]?.count ?? 0, id = r["id"]?.text ?? ""
            let roles = Role.of(made: made, photos: n, turned: r["turned"]?.count, most: most)
            #expect(roles.map(\.rawValue) == r["words"]?.items?.compactMap(\.text) && Role.hint(roles.count, most) == r["hint"]?.text, "\(id)")
            // The same order goes out, also when the message is asked again.
            var chat: [Entry] = [Entry(order: 0, role: .assistant, kind: .picture, text: "a bench", file: "0")]
            for i in 0..<n { chat.append(Entry(order: i + 1, role: .user, kind: .photo, text: "", file: String(i + (made ? 1 : 0)))) }
            let q = Entry(order: 9, role: .user, text: "x")
            q.draws = true; q.turned = r["turned"]?.count
            if made { q.changes = chat[0].id; q.sure = true }
            chat.append(q)
            let a = ImageMaker.asked(q, in: chat)
            let sent = ([a.source].compactMap { $0 } + a.with).prefix(most).map(\.file), want = r["sent"]?.items?.compactMap { $0.count.map(String.init) }
            #expect(sent == want && a.sure, "\(id)")
        }
    }
    @Test func theLineUnderTheResultNamesThemAll() throws {
        for r in try #require(try vectors("picture-roles")["labels"]?.items) {
            let with = r["with"]?.items?.map { Made.Used(from: UUID(), photo: $0.flag == true) }
            #expect(ImageChange.label(Made(how: .edited, photo: r["photo"]?.flag == true, with: with)) == r["label"]?.text)
        }
    }
    @Test func theTagOfABackupKeepsWhichOneWasPicked() throws {
        for r in try #require(try vectors("picture-roles")["tags"]?.items) {
            let tag = try #require(r["tag"]?.text), read = try #require(BackupWords.draws(tag))
            #expect(BackupWords.draws(r["from"]?.count, sure: true, turned: r["turned"]?.count) == tag && read.turned == r["turned"]?.count, "\(tag)")
        }
    }
    @Test func onlyAClearAnswerTurnsToTheEarlierPicture() throws {
        for r in try #require(try vectors("picture-roles")["which"]?.items) { #expect("\(ImageChange.which(r["earlier"]?.double))" == r["says"]?.text) }
    }

    @Test func theOneToChangeGoesFirstAndStaysFirst() async throws {
        let (c, made) = try await bench()
        c.mode = .image; await c.countTaken()
        #expect(c.taken == 5 && c.room == Pictures.most)
        let e = try await ask(c, "put this face on the woman", [face])
        #expect(e.model == "image-edit" && e.made?.from == made.id && ImageChange.label(e.made) == "Edited from the earlier image, with your photo")
        #expect(sent("/v1/images/edits").last?.components(separatedBy: "name=\"image[]\"").count == 3)
        let turned = try await ask(c, "sit there", [face, hat], turned: 1)
        #expect(ImageChange.label(turned.made) == "Edited from your photo, with the earlier image and another photo" && c.turned == nil && c.photos.isEmpty)
        #expect(orders[0] == ["BENCH", "FACE"] && orders[1].first == "HATS" && orders[1].last == "FACE")
        let before = orders[1]
        c.regenerate(); await c.wait()
        #expect(orders.last == before && c.entries.last?.made?.with == turned.made?.with && orders.count == 3)
        // The message leads to the same after a restart, from what is stored.
        let q = try #require(c.entries.last { $0.kind == .text })
        #expect(ImageMaker.asked(q, in: c.entries).with.count == 2 && q.turned == 1)
    }
    @Test func theModelIsToldWhichOneToChange() async throws {
        for r in try #require(try vectors("picture-roles")["orders"]?.items) { #expect(ImageChange.order(r["words"]?.text ?? "", r["pictures"]?.count ?? 0) == r["sent"]?.text) }
        let (c, _) = try await bench(), e = try await ask(c, "put this face on the woman", [face])
        #expect(e.made?.words == "put this face on the woman" && sent("/v1/images/edits").last?.contains("Image 2 is only used for it. put this face on the woman") == true)
    }
    @Test func aModelThatSaidNothingGetsOnePicture() async throws {
        let (c, _) = try await bench(named: false)
        c.mode = .image; await c.countTaken()
        #expect(c.taken == 1)
        let e = try await ask(c, "a red hat", [face])
        #expect(orders == [["BENCH"]] && e.made?.with == nil && ImageChange.label(e.made) == "Edited from the earlier image")
    }
    @Test func theNumberOfTheServerCounts() async throws {
        let (c, _) = try await bench(named: false, most: 3)
        c.mode = .image; await c.countTaken()
        #expect(c.taken == 3 && c.room == 2)
        c.dropChange()
        #expect(c.room == 3)
        set(several: 400)
        c.change(try #require(c.entries.last))
        #expect(try await ask(c, "both", [face, hat]).without == nil && orders.last == ["BENCH", "FACE", "HATS"])
        await c.countTaken()
        #expect(c.taken == 3, "a refusal says nothing about a number that was stated")
    }
    @Test(arguments: [400, 415, 422]) func aRefusalOfSeveralIsSaidAndKeptAndNothingIsDrawn(_ code: Int) async throws {
        let (c, _) = try await bench()
        let drawn = sent("/v1/images/generations").count
        set(several: code)
        let e = try await ask(c, "put this face on the woman", [face])
        #expect(e.kind == .fault && e.text == "The server did not take these pictures together. Both are kept." && e.without == "the photo" && orders.count == 1)
        #expect(c.entries.map(\.kind).suffix(2) == [.text, .fault] && c.entries.suffix(2).first?.file != nil)
        await c.countTaken()
        #expect(c.taken == 5, "it can also be about the words or the photo")
        c.regenerate(); await c.wait()
        #expect(orders.last == ["BENCH", "FACE"] && c.entries.last?.without == "the photo", "trying again sends both")
        // The other button of the card leaves the photo out, and so does Draw again after it.
        c.regenerate(alone: true); await c.wait()
        #expect(orders.last == ["BENCH"] && !c.entries.contains { $0.kind == .fault })
        c.regenerate(); await c.wait()
        #expect(orders.last == ["BENCH"] && ImageChange.label(c.entries.last?.made) == "Edited from the earlier image" && !c.entries.contains { $0.kind == .fault })
        #expect(sent("/v1/images/generations").count == drawn)
    }
    @Test(arguments: [500, 429]) func anotherFaultNeverLeavesAPictureOut(_ code: Int) async throws {
        let (c, _) = try await bench()
        set(several: code)
        let e = try await ask(c, "put this face on the woman", [face])
        #expect(e.kind == .fault && e.without == nil && orders.allSatisfy { $0.count == 2 })
        c.mode = .image; await c.countTaken()
        #expect(c.taken == 5)
    }
    @Test func aPictureThatIsGoneIsSaidAndNothingIsDrawn() async throws {
        let (c, _) = try await bench()
        _ = try await ask(c, "put this face on the woman", [face])
        let n = orders.count, drawn = sent("/v1/images/generations").count
        // As the Library deletes it.
        let q = try #require(c.entries.last { $0.kind == .text })
        q.file = nil; q.gone = true
        c.regenerate(); await c.wait()
        #expect(c.entries.last?.kind == .fault && c.entries.last?.text == ImageChange.gone && orders.count == n && sent("/v1/images/generations").count == drawn)
    }
    @Test func whereNothingCanBeChangedThePhotoIsDescribedAsBefore() async throws {
        let (c, _) = try await bench(named: false, takes: false)
        let e = try await ask(c, "as a watercolour", [face])
        #expect(e.made?.how == .described && e.made?.with == nil && orders.isEmpty && c.taken != 1)
    }
    @Test func theCrossKeepsThePickOnTheRightPhoto() throws {
        try connect()
        let c = ChatModel(a)
        c.photos = [face, hat, face]; c.turned = 1
        c.drop(photo: 0)
        #expect(c.turned == 0 && c.photos == [hat, face])
        c.drop(photo: 1); #expect(c.turned == 0)
        c.drop(photo: 0); #expect(c.turned == nil && c.photos.isEmpty)
    }

    private func meant(_ c: ChatModel) async -> PictureAsk? { await ImageMaker(app: a, store: a.store).meant("a woman with that face", c.entries) }
    private func put(_ c: ChatModel, _ e: Entry) { c.add(e) }
    @Test func theWordsDecideInAnOrdinaryChat() async throws {
        let (c, made) = try await bench()
        put(c, Entry(order: 0, role: .user, kind: .photo, text: "", file: try a.store.keep(hat, as: "jpg")))
        // Of several the last sits on the message with the words.
        put(c, Entry(order: 0, role: .user, text: "put this face on the woman", file: try a.store.keep(face, as: "jpg")))
        let photos = c.entries.suffix(2).map(\.id), ask = await meant(c)
        #expect(ask?.source?.entry == made.id && ask?.with.map(\.entry) == photos && ask?.words == "put this face on the woman" && ask?.sure == true)
        #expect(sent("/v1/systemone").last.map { $0.contains("two people on a bench") && $0.contains("put this face on the woman") && $0.contains("a woman with that face") } == true)
        set(earlier: 0.1); #expect(await meant(c).map { photos.contains($0.source?.entry ?? UUID()) } == true)
        set(earlier: 0.4); #expect(await meant(c)?.tell == ImageChange.askWhich)
        // The answer to the question back is understood, and it is asked once only.
        put(c, Entry(order: 0, role: .assistant, text: "Which one?")); put(c, Entry(order: 0, role: .user, text: "the bench picture"))
        #expect(await meant(c)?.tell == "")
        set(earlier: 0.9); let b = await meant(c)
        #expect(b?.words == "a woman with that face" && b?.source?.entry == made.id && b?.with.count == 2)
    }
    @Test func whenNobodyCanBeAskedWhichTheAnswerAsks() async throws {
        let (c, _) = try await bench()
        s.on("/v1/systemone") { _ in .json(503, "{}") }
        put(c, Entry(order: 0, role: .user, text: "add this face", file: try a.store.keep(face, as: "jpg")))
        #expect(await meant(c)?.tell == ImageChange.askWhich)
    }
    @Test func withOnePictureTheChatModelIsToldSo() async throws {
        let (c, _) = try await bench(named: false)
        put(c, Entry(order: 0, role: .user, text: "put this face on the woman", file: try a.store.keep(face, as: "jpg")))
        #expect(await meant(c)?.tell == ImageChange.oneOnly)
    }
}
