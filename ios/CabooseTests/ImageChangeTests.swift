import CoreGraphics
import Foundation
import ImageIO
import Synchronization
import Testing
import UniformTypeIdentifiers
@testable import Caboose

/// The whole way from a request to a picture, against a local server. The cases are those of `ImageMakerTest` and `ImageEditsTest` on Android.
struct ImageChangeTests {
    private static func makeJpeg() -> Data {
        let ctx = CGContext(data: nil, width: 1, height: 1, bitsPerComponent: 8, bytesPerRow: 0, space: CGColorSpaceCreateDeviceRGB(), bitmapInfo: CGImageAlphaInfo.noneSkipLast.rawValue)!
        ctx.setFillColor(red: 0.2, green: 0.4, blue: 0.6, alpha: 1)
        ctx.fill(CGRect(x: 0, y: 0, width: 1, height: 1))
        let out = NSMutableData()
        let dest = CGImageDestinationCreateWithData(out, UTType.jpeg.identifier as CFString, 1, nil)!
        CGImageDestinationAddImage(dest, ctx.makeImage()!, nil)
        CGImageDestinationFinalize(dest)
        return out as Data
    }
    private let jpeg = Self.makeJpeg(), image = #"{"data":[{"b64_json":"iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8DwHwAFBQIAX8jx0gAAAABJRU5ErkJggg=="}]}"#
    /// What the stand-in answers: the chance that words are a change, the code of the place for edits, and the model for short jobs.
    private final class Says: Sendable {
        let state = Mutex((change: 0.9, edits: 404, reply: "a cat with a red hat"))
    }
    private let says = Says(), s: StandIn, a: AppModel
    init() throws {
        s = try StandIn(); a = try fresh()
        let says = says, image = image
        s.on("/v1/systemone") { _ in let p = says.state.withLock { $0.change }; return .json(200, #"{"answers":{"needs_tools":{"noul":0},"change":{"noul":\#(p)},"photo":{"noul":\#(p)},"picture":{"noul":0},"search":{"noul":0},"document":{"noul":0},"gift_idea":{"noul":0}}}"#) }
        s.on("/v1/chat/completions") { _ in .words(says.state.withLock { $0.reply }) }
        s.on("/v1/images/generations") { _ in .json(200, image) }
        s.on("/v1/images/edits") { _ in let code = says.state.withLock { $0.edits }; return .json(code, code == 200 ? image : "{}") }
    }
    private func set(change: Double? = nil, edits: Int? = nil, reply: String? = nil) {
        says.state.withLock { if let change { $0.change = change }; if let edits { $0.edits = edits }; if let reply { $0.reply = reply } }
    }
    private func chat(drawsTakesPictures: Bool = false, sees: Bool = true, roundhouse: Bool = true) throws -> ChatModel {
        let list = ModelList(models: [
            ServerModel(id: "m", tools: true, vision: sees), ServerModel(id: "flux", kind: "image_generation", vision: drawsTakesPictures, seed: true), ServerModel(id: "decision", kind: "decision", decision: true),
        ], roundhouse: roundhouse, url: s.url)
        try a.connect(url: s.url, key: "", list: list, chatModel: "m")
        return ChatModel(a)
    }
    /// A chat with one drawn picture.
    private func cat(drawsTakesPictures: Bool = false, sees: Bool = true) async throws -> (ChatModel, Entry) {
        let c = try chat(drawsTakesPictures: drawsTakesPictures, sees: sees)
        c.submit("a cat with a blue hat", mode: .image); await c.wait()
        return (c, try #require(c.entries.last { $0.kind == .picture }))
    }
    private func sent(_ path: String) -> [String] { s.requests.filter { $0.path == path }.map(\.body) }
    private func drawn() throws -> JSON { try #require(sent("/v1/images/generations").last.flatMap { JSON.parse($0) }) }
    private func pictures(_ c: ChatModel) -> [Entry] { c.entries.filter { $0.kind == .picture } }

    @Test func severalPicturesAreOneRequestEach() async throws {
        let c = try chat()
        c.draft = "a fox"; c.mode = .image; c.many = 3; c.send(); await c.wait()
        let all = pictures(c), seeds = Set(sent("/v1/images/generations").compactMap { JSON.parse($0)?["seed"]?.encoded })
        #expect(all.count == 3 && seeds.count == 3 && sent("/v1/images/generations").allSatisfy { $0.contains(#""n":1"#) } && c.many == 1 && c.hint == nil)
        #expect(all.allSatisfy { c.takes($0).map(\.id) == all.map(\.id) } && c.takes(c.entries[0]).count == 1)
        // As many are drawn again, and one that follows with other words stands alone.
        c.regenerate(); await c.wait()
        #expect(pictures(c).count == 3 && c.entries.count == 4 && sent("/v1/images/generations").count == 6)
        set(change: 0)
        c.submit("a boat", mode: .image); await c.wait()
        #expect(c.takes(try #require(c.entries.last)).count == 1)
        // The chat model reads one call for each request.
        c.submit("Nice"); await c.wait()
        let said = try #require(sent("/v1/chat/completions").last)
        #expect(said.components(separatedBy: #""name":"image_generate","arguments""#).count == 3)
    }
    @Test func theOnesThatCameStayWhenOthersFail() async throws {
        let c = try chat(), left = Mutex(2), image = image
        s.on("/v1/images/generations") { _ in left.withLock { $0 -= 1; return $0 >= 0 } ? .json(200, image) : .json(500, "{}") }
        c.draft = "a fox"; c.mode = .image; c.many = 4; c.send(); await c.wait()
        #expect(pictures(c).count == 2 && c.entries.last?.kind == .picture && c.hint?.hasPrefix("2 of 4 pictures came. ") == true)
        c.regenerate(); await c.wait()
        #expect(pictures(c).isEmpty && c.entries.map(\.kind) == [.text, .fault] && c.entries[0].many == 4)
    }
    @Test func theChatModelCanAskForSeveral() async throws {
        let c = try chat(), turn = Mutex(0)
        s.on("/v1/chat/completions") { _ in turn.withLock { $0 += 1; return $0 } == 1 ? .call("image_generate", #"{"prompt":"three foxes","count_n":9}"#) : .words("Here they are.") }
        set(change: 0)
        c.submit("Draw nine foxes"); await c.wait()
        #expect(pictures(c).count == 4 && c.entries.last?.text == "Here they are.")
        #expect(sent("/v1/chat/completions").last?.contains("4 of 4 images are done and shown to the user.") == true)
        #expect(ImageChange.told(Made(how: .edited), 1, of: 2) == "1 of 2 images are done and shown to the user. For each: The image was edited and shown to the user.")
    }
    /// The first keeps the seed of the picture that is changed, and the others would be the same picture with it.
    @Test func severalChangesDiffer() async throws {
        let (c, was) = try await cat()
        c.draft = "with a red hat"; c.mode = .image; c.many = 2; c.send(); await c.wait()
        let seeds = pictures(c).dropFirst().map { $0.made?.seed }
        #expect(seeds.count == 2 && seeds.contains(was.made?.seed) && Set(seeds).count == 2)
    }
    private func change(_ c: ChatModel, _ words: String) async throws -> Entry { c.submit(words, mode: .image); await c.wait(); return try #require(c.entries.last) }

    // MARK: A picture of the chat

    @Test func aChangeIsTheWholeNewPromptWithTheSameSeed() async throws {
        let (c, first) = try await cat(), seed = try #require(first.made?.seed), e = try await change(c, "make the hat red"), ask = try drawn()
        #expect(ask["prompt"]?.text == "a cat with a red hat" && ask["seed"]?.count == seed && e.text == "a cat with a red hat")
        #expect(e.made == Made(seed: seed, how: .redrawn, from: first.id, words: "make the hat red") && ImageChange.label(e.made) == "Drawn again from the new description" && c.origin(e) == first)
        let chats = sent("/v1/chat/completions")
        #expect(chats.count == 1 && chats[0].contains("a cat with a blue hat") && chats[0].contains("base64,iVBOR"), "the model that writes it sees the picture")
        #expect(first.file != nil && c.entries.map(\.kind) == [.text, .picture, .text, .picture], "the first picture stays")
    }
    @Test func withoutAModelThatSeesThePromptAloneIsRewritten() async throws {
        let (c, _) = try await cat(sees: false)
        _ = try await change(c, "make the hat red")
        let ask = try drawn()
        #expect(sent("/v1/chat/completions").last?.contains("base64") == false && ask["prompt"]?.text == "a cat with a red hat")
        set(reply: " ")
        _ = try await change(c, "and a scarf ")
        let next = try drawn()
        #expect(next["prompt"]?.text == "a cat with a red hat. and a scarf", "the change is never lost")
    }
    @Test func aNewPictureIsDrawnFromItsOwnWords() async throws {
        let (c, _) = try await cat()
        set(change: 0.1)
        let e = try await change(c, "a lighthouse"), ask = try drawn()
        #expect(ask["prompt"]?.text == "a lighthouse" && e.made?.how == .drawn && e.made?.from == nil && sent("/v1/chat/completions").isEmpty && ImageChange.label(e.made) == nil)
    }
    @Test func anUnsureAnswerIsAChangeThatOffersANewPicture() async throws {
        let (c, _) = try await cat()
        set(change: 0.4)
        let e = try await change(c, "a dog")
        #expect(e.made?.unsure == true && e.made?.how == .redrawn)
        c.newPicture(e); await c.wait()
        let new = try #require(c.entries.last), ask = try drawn()
        #expect(ask["prompt"]?.text == "a dog" && new.made?.how == .drawn && new.made?.unsure == false)
    }
    @Test func aPickedPictureIsChangedWithoutAskingAndTryAgainMeansTheSame() async throws {
        let (c, first) = try await cat()
        set(change: 0)
        _ = try await change(c, "a lighthouse")
        c.change(first)
        #expect(c.mode == .image && c.changing?.entry == first.id)
        let asked = sent("/v1/systemone").count, e = try await change(c, "a dog")
        #expect(e.made?.from == first.id && e.made?.how == .redrawn && e.made?.unsure == false && sent("/v1/systemone").count == asked && c.tapped == nil)
        c.regenerate(); await c.wait()
        #expect(c.entries.last?.made?.from == first.id && sent("/v1/systemone").count == asked)
    }
    @Test func aPicturePutAwayStaysAwayUntilANewerOne() async throws {
        let (c, _) = try await cat()
        c.dropChange()
        #expect(c.changing == nil)
        let e = try await change(c, "a dog")
        #expect(e.made?.how == .drawn && c.changing?.entry == e.id && sent("/v1/systemone").isEmpty)
    }

    // MARK: Edits

    @Test func aServerThatCanEditGetsThePicture() async throws {
        set(edits: 200)
        let (c, first) = try await cat(drawsTakesPictures: true), seed = try #require(first.made?.seed), e = try await change(c, "make the hat red")
        let form = try #require(sent("/v1/images/edits").first)
        #expect(e.made?.how == .edited && ImageChange.label(e.made) == "Edited from the earlier image" && sent("/v1/images/generations").count == 1)
        #expect(e.text == "a cat with a red hat", "the full text is kept for the next change")
        for part in ["name=\"model\"\r\n\r\nflux", "name=\"prompt\"\r\n\r\nmake the hat red", "name=\"seed\"\r\n\r\n\(seed)", "name=\"response_format\"\r\n\r\nb64_json", "name=\"image\"; filename=\"image.png\"\r\nContent-Type: image/png"] { #expect(form.contains(part), "\(part)") }
        #expect(!form.contains("name=\"size\""), "the shape is the picture's own")
    }
    /// The one chosen to draw takes pictures too, but gave a photo back as it was.
    @Test(arguments: [true, false]) func theModelThatTheServerNamesForChangesComesFirst(takes: Bool) async throws {
        set(edits: 200)
        let list = ModelList(models: [
            ServerModel(id: "m", tools: true, vision: true), ServerModel(id: "flux", kind: "image_generation", vision: true), ServerModel(id: "a-inpaint", kind: "image_generation", vision: true),
            ServerModel(id: "image-edit", kind: "image_generation", vision: takes), ServerModel(id: "decision", kind: "decision", decision: true),
        ], roundhouse: true, url: s.url)
        try a.connect(url: s.url, key: "", list: list, chatModel: "m")
        a.choose(.images, "flux")
        let c = ChatModel(a), by = takes ? "image-edit" : "flux"
        c.submit("a cat with a blue hat", mode: .image); await c.wait()
        #expect(c.entries.last?.model == "flux", "words alone still go to the chosen one")
        let e = try await change(c, "make the hat red")
        #expect(e.model == by && e.made?.how == .edited && e.foot.hasPrefix(by))
        #expect(sent("/v1/images/edits").last?.contains("name=\"model\"\r\n\r\n\(by)\r\n") == true)
    }
    /// A server with flux, which takes pictures too, and with image-edit, which answers `code` to a change.
    private func named(_ code: Int, flux takes: Bool = true) throws -> ChatModel {
        let image = image
        s.on("/v1/images/edits") { r in r.body.contains("\r\n\r\nimage-edit\r\n") ? .json(code, "{}") : .json(200, image) }
        let list = ModelList(models: [
            ServerModel(id: "m", tools: true, vision: true), ServerModel(id: "a-inpaint", kind: "image_generation", vision: takes), ServerModel(id: "flux", kind: "image_generation", vision: takes),
            ServerModel(id: "image-edit", kind: "image_generation", vision: true), ServerModel(id: "decision", kind: "decision", decision: true),
        ], roundhouse: true, url: s.url)
        try a.connect(url: s.url, key: "", list: list, chatModel: "m")
        a.choose(.images, "flux")
        return ChatModel(a)
    }
    /// It is listed and cannot after all, so the model that did it before still does. Only a missing one is remembered.
    @Test(arguments: [400, 404, 500, 503]) func whenTheNamedModelFailsTheChosenOneChangesThePicture(_ code: Int) async throws {
        let c = try named(code)
        c.photos = [jpeg]; c.mode = .image; c.draft = "riding on an aeroplane"; c.send(); await c.wait()
        let e = try #require(c.entries.last)
        #expect(e.model == "flux" && e.made?.how == .edited && ImageChange.note(e.made) == nil && sent("/v1/images/edits").count == 2)
        c.regenerate(); await c.wait()
        #expect(c.entries.last?.model == "flux" && sent("/v1/images/edits").count == (code == 404 ? 3 : 4))
    }
    @Test(arguments: [(429, true), (401, true), (500, false)]) func aLimitOrAnOnlyEditorThatFailsIsSaid(_ code: Int, _ takes: Bool) async throws {
        let c = try named(code, flux: takes)
        c.photos = [jpeg]; c.mode = .image; c.draft = "riding on an aeroplane"; c.send(); await c.wait()
        #expect(c.entries.last?.kind == .fault && sent("/v1/images/edits").count == 1 && sent("/v1/images/generations").isEmpty)
    }
    /// A picture from before, made by the model that draws, is made anew by the one for changes.
    @Test func anOldEditedPictureIsDrawnAgainByTheNamedModel() async throws {
        set(edits: 200)
        let (c, _) = try await cat(drawsTakesPictures: true), old = try await change(c, "make the hat red")
        #expect(old.model == "flux")
        let list = ModelList(models: [
            ServerModel(id: "m", tools: true, vision: true), ServerModel(id: "flux", kind: "image_generation", vision: true, seed: true),
            ServerModel(id: "image-edit", kind: "image_generation", vision: true), ServerModel(id: "decision", kind: "decision", decision: true),
        ], roundhouse: true, url: s.url)
        try a.connect(url: s.url, key: "", list: list, chatModel: "m")
        a.choose(.images, "flux")
        c.regenerate(); await c.wait()
        let e = try #require(c.entries.last)
        #expect(e.model == "image-edit" && e.made?.how == .edited && sent("/v1/images/edits").last?.contains("\r\n\r\nimage-edit\r\n") == true)
    }
    @Test func anEditTurnedDownIsDrawnAgainInsteadAndRemembered() async throws {
        let (c, _) = try await cat(drawsTakesPictures: true), e = try await change(c, "make the hat red")
        #expect(sent("/v1/images/edits").count == 1 && e.made?.how == .redrawn)
        _ = try await change(c, "and a scarf")
        #expect(sent("/v1/images/edits").count == 1, "a missing place is not asked again today")
    }
    @Test func aPhotoIsEditedInAppSizeAndOneAtATime() async throws {
        set(edits: 200)
        let c = try chat(drawsTakesPictures: true)
        c.photos = [jpeg, jpeg]; c.mode = .image; c.draft = "as a watercolour"
        await c.countTaken()
        #expect(c.taken == 1 && ImageChange.photoNote(1, edits: true, sees: true) == "Your photo is changed as you ask.")
        c.send(); await c.wait()
        let e = try #require(c.entries.last), form = sent("/v1/images/edits")
        #expect(form.count == 1 && form[0].contains("filename=\"image.jpg\"") && form[0].components(separatedBy: "filename=").count == 2)
        #expect(e.made?.how == .edited && ImageChange.label(e.made) == "Edited from your photo" && ImageChange.note(e.made) == nil && c.origin(e) == c.entries[0] && c.entries.map(\.kind) == [.photo, .text, .picture])
    }
    @Test func aServerThatListsNoEditorIsNotSentThePhoto() async throws {
        set(edits: 400, reply: "a watercolour of a man")
        let c = try chat()
        c.photos = [jpeg]; c.mode = .image; c.draft = "as a watercolour"; c.send(); await c.wait()
        let e = try #require(c.entries.last), ask = try drawn()
        #expect(e.made?.how == .described && e.made?.photo == true && ImageChange.note(e.made) == ImageChange.noEdits && sent("/v1/images/edits").isEmpty)
        #expect(ask["prompt"]?.text == "a watercolour of a man" && sent("/v1/chat/completions").first?.contains("data:image/jpeg;base64,") == true)
    }
    @Test func aPhotoNobodyCouldDescribeIsAFaultAndTryAgainDrawsIt() async throws {
        set(reply: " ")
        let c = try chat()
        c.photos = [jpeg]; c.mode = .image; c.draft = "as a watercolour"; c.send(); await c.wait()
        #expect(c.entries.last?.kind == .fault && sent("/v1/images/generations").isEmpty)
        set(reply: "a watercolour of a man")
        c.regenerate(); await c.wait()
        #expect(c.entries.last?.kind == .picture)
    }
    @Test func aPhotoNoModelCanSeeIsDrawnFromTheWordsAndSaysSo() async throws {
        let c = try chat(sees: false)
        c.photos = [jpeg]; c.mode = .image; c.draft = "a watercolour"; c.send(); await c.wait()
        let e = try #require(c.entries.last), ask = try drawn()
        #expect(ask["prompt"]?.text == "a watercolour" && ImageChange.note(e.made) == ImageChange.wordsOnly && sent("/v1/chat/completions").isEmpty)
    }

    // MARK: Whether a server can

    @Test func theQuestionHoldsNoPictureAndAYesIsKept() async throws {
        _ = try chat(roundhouse: false)
        set(edits: 400)
        let first = await a.edits(with: "flux"), again = await a.edits(with: "flux"), asked = sent("/v1/images/edits")
        #expect(first && again && asked.count == 1 && !asked[0].contains("filename") && !asked[0].contains("prompt") && asked[0].contains("flux"))
    }
    @Test(arguments: [404, 405, 501]) func aMissingPlaceIsKeptForTheDay(_ code: Int) async throws {
        _ = try chat(roundhouse: false)
        set(edits: code)
        let first = await a.edits(with: "flux"), again = await a.edits(with: "flux")
        #expect(!first && !again && sent("/v1/images/edits").count == 1)
        _ = try chat(drawsTakesPictures: true, roundhouse: false)
        let listed = await a.edits(with: "flux")
        #expect(listed, "a model that learns to edit is used at once")
    }
    @Test func aBusyServerOrAPageThatSaysYesToAnythingTeachesNothing() async throws {
        _ = try chat(roundhouse: false)
        for code in [200, 401, 403, 429, 500, 503] { set(edits: code); let can = await a.edits(with: "flux"); #expect(!can, "\(code)") }
        set(edits: 422)
        let can = await a.edits(with: "flux")
        #expect(can)
    }
    @Test func aRefusalIsAFaultOnlyFromAModelThatTakesPictures() throws {
        _ = try chat(roundhouse: false)
        #expect(a.refusedEdit("flux", 400) && !a.refusedEdit("flux", 429))
        _ = try chat(drawsTakesPictures: true)
        #expect(!a.refusedEdit("flux", 400) && a.refusedEdit("flux", 404))
    }

    // MARK: The draw tool

    @Test func theDrawToolMeansThePhotoJustSentAndElseTheNewestPicture() async throws {
        let (c, first) = try await cat(), m = ImageMaker(app: a, store: a.store)
        c.submit("make its hat red"); await c.wait()
        let newest = try #require(await m.meant("red hat", c.entries))
        #expect(newest == PictureAsk("red hat", source: PictureSource(first), said: "make its hat red"))
        c.photos = [jpeg]; c.draft = "draw me as a cartoon"; c.send(); await c.wait()
        let photo = try #require(await m.meant("a man", c.entries))
        #expect(photo.words == "draw me as a cartoon" && photo.sure && photo.source?.photo == true)
        set(change: 0.1)
        let other = try #require(await m.meant("a man", c.entries))
        #expect(other.source?.entry == first.id && !other.sure)
        set(change: 0.4); #expect(await m.meant("a man", c.entries) == nil, "when in doubt the photo is not changed")
        c.submit("now make him old"); await c.wait()
        #expect(await m.meant("an old man", c.entries)?.source?.entry == first.id, "a photo from before has to be asked for")
        set(change: 0.9); let old = try #require(await m.meant("an old man", c.entries))
        #expect(old.source == photo.source && old.words == "now make him old" && old.sure)
    }

    // MARK: Words

    @Test func wrappersAroundAPromptAreDropped() {
        #expect(ImageChange.rewritten("x", "y", "\"a red hat\"\n") == "a red hat" && ImageChange.clean("a sign that says \"Open\"") == "a sign that says \"Open\"" && ImageChange.clean("\"Hi\" and \"Bye\"") == "\"Hi\" and \"Bye\"")
        #expect(ImageChange.clean("```\na hat\n```") == "a hat" && ImageChange.rewritten("a hat.", "make it red ", " ") == "a hat. make it red")
    }
    @Test func onlyAClearAnswerSkipsTheOffer() { #expect([0.9, 0.4, 0.3, 0.2, nil].map(ImageChange.verdict) == [.yes, .unsure, .unsure, .no, .unsure]) }
    @Test func aPhotoIsNeverIgnoredInSilence() {
        #expect(ImageChange.photoNote(0, edits: false, sees: true) == nil && ImageChange.photoNote(1, edits: nil, sees: true) == nil)
        #expect(ImageChange.photoNote(1, edits: false, sees: true) == ImageChange.noEdits && ImageChange.photoNote(1, edits: false, sees: false) == ImageChange.wordsOnly)
        #expect(ImageChange.label(Made(how: .described, photo: true)) == "Show your photo" && ImageChange.label(Made()) == nil)
        for m in [Made(how: .described, photo: true), Made(photo: true)] { #expect(ImageChange.told(m).contains("cannot edit photos") && ImageChange.told(m).contains("Never say that the photo was edited")) }
    }
}
