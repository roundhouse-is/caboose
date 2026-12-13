import ImageIO
import Testing
import UIKit
import UniformTypeIdentifiers
@testable import Caboose

/// A camera keeps a photo on its side and notes the direction and the place beside it.
struct PictureTests {
    private enum Corner: CaseIterable { case topLeft, topRight, bottomLeft, bottomRight }
    /// How the picture is meant to be seen: 60 by 40, with a colour in each corner.
    private static let colors: [Corner: [Int]] = [.topLeft: [255, 0, 0], .topRight: [0, 255, 0], .bottomLeft: [0, 0, 255], .bottomRight: [255, 255, 0]]
    /// For each EXIF direction, the corner of the seen picture that a stored one has at its top left, top right and bottom left.
    private static let stored: [Int: (Corner, Corner, Corner)] = [
        1: (.topLeft, .topRight, .bottomLeft), 2: (.topRight, .topLeft, .bottomRight), 3: (.bottomRight, .bottomLeft, .topRight), 4: (.bottomLeft, .bottomRight, .topLeft),
        5: (.topLeft, .bottomLeft, .topRight), 6: (.topRight, .bottomRight, .topLeft), 7: (.bottomRight, .topRight, .bottomLeft), 8: (.bottomLeft, .topLeft, .bottomRight),
    ]
    private func page(_ w: Int, _ h: Int, _ into: UnsafeMutableRawPointer? = nil) throws -> CGContext {
        try #require(CGContext(data: into, width: w, height: h, bitsPerComponent: 8, bytesPerRow: w * 4, space: CGColorSpaceCreateDeviceRGB(), bitmapInfo: CGImageAlphaInfo.noneSkipLast.rawValue))
    }
    private func camera(_ direction: Int, scale: Int = 1) throws -> Data {
        let (tl, tr, bl) = try #require(Self.stored[direction]), br = try #require(Corner.allCases.first { ![tl, tr, bl].contains($0) })
        let (w, h) = direction < 5 ? (60 * scale, 40 * scale) : (40 * scale, 60 * scale)
        let c = try page(w, h)
        // This drawing starts at the bottom.
        for (at, x, y) in [(tl, 0, h / 2), (tr, w / 2, h / 2), (bl, 0, 0), (br, w / 2, 0)] {
            let rgb = try #require(Self.colors[at]).map { CGFloat($0) / 255 }
            c.setFillColor(red: rgb[0], green: rgb[1], blue: rgb[2], alpha: 1)
            c.fill(CGRect(x: x, y: y, width: w / 2, height: h / 2))
        }
        let out = NSMutableData(), to = try #require(CGImageDestinationCreateWithData(out, UTType.jpeg.identifier as CFString, 1, nil))
        let place: [CFString: Any] = [kCGImagePropertyGPSLatitude: 46.9, kCGImagePropertyGPSLatitudeRef: "N", kCGImagePropertyGPSLongitude: 7.4, kCGImagePropertyGPSLongitudeRef: "E"]
        let notes: [CFString: Any] = [kCGImagePropertyOrientation: direction, kCGImageDestinationLossyCompressionQuality: 1, kCGImagePropertyGPSDictionary: place, kCGImagePropertyTIFFDictionary: [kCGImagePropertyTIFFMake: "Maker"]]
        let image = try #require(c.makeImage())
        CGImageDestinationAddImage(to, image, notes as CFDictionary)
        try #require(CGImageDestinationFinalize(to))
        return out as Data
    }
    private func notes(_ d: Data) throws -> [CFString: Any] {
        let s = try #require(CGImageSourceCreateWithData(d as CFData, nil))
        return try #require(CGImageSourceCopyPropertiesAtIndex(s, 0, nil) as? [CFString: Any])
    }
    private func color(_ i: CGImage, _ at: Corner) throws -> [Int] {
        let c = try page(i.width, i.height)
        c.draw(i, in: CGRect(x: 0, y: 0, width: i.width, height: i.height))
        let x = [.topLeft, .bottomLeft].contains(at) ? i.width / 4 : i.width * 3 / 4, y = [.topLeft, .topRight].contains(at) ? i.height / 4 : i.height * 3 / 4
        let p = try #require(c.data).assumingMemoryBound(to: UInt8.self) + (y * i.width + x) * 4
        return [Int(p[0]), Int(p[1]), Int(p[2])]
    }

    @Test(arguments: 1...8) func aPhotoIsTurnedUpright(_ direction: Int) async throws {
        let taken = try camera(direction), sent = try #require(await Pictures.photo(taken)), i = try #require(UIImage(data: sent)?.cgImage)
        #expect(i.width == 60 && i.height == 40)
        let left = try notes(sent)[kCGImagePropertyOrientation] as? Int ?? 1
        #expect(left == 1, "nobody turns it a second time")
        for c in Corner.allCases {
            let got = try color(i, c), want = try #require(Self.colors[c])
            #expect(zip(got, want).allSatisfy { abs($0 - $1) < 60 }, "\(c) is \(got)")
        }
    }
    @Test func aPhotoIsSentWithoutItsPlaceAndCamera() async throws {
        let taken = try camera(6, scale: 60), before = try notes(taken)
        #expect(before[kCGImagePropertyGPSDictionary] != nil, "the test photo has a place")
        let sent = try #require(await Pictures.photo(taken)), after = try notes(sent)
        let tiff = after[kCGImagePropertyTIFFDictionary] as? [CFString: Any]
        #expect(after[kCGImagePropertyGPSDictionary] == nil && tiff?[kCGImagePropertyTIFFMake] == nil)
        let wide = after[kCGImagePropertyPixelWidth] as? Int, broken = await Pictures.photo(Data([1, 2, 3]))
        #expect(wide == 1536 && broken == nil)
    }

    @Test func aDeletedPictureLeavesALineAndIsNotSentAgain() async throws {
        let s = try StandIn(.words("A cat."), .words("No photo."), .words("Still none.")), (a, c) = try saved(s)
        c.photos = [try camera(1)]; c.draft = "Who is this?"; c.send(); await c.wait()
        let e = try #require(c.entries.first), file = try #require(e.file)
        #expect(s.chats[0].body.contains("image_url"))
        c.removal.start(.picture(e)); c.removal.undo()
        #expect(c.removal.thing == nil && e.file == file && !e.gone, "it was only out of sight")
        // The next message does not wait for the end of Undo.
        c.removal.start(.picture(e)); c.submit("And now?"); await c.wait()
        #expect(e.gone && e.file == nil && e.text == "Who is this?" && a.store.data(file) == nil && !s.chats[1].body.contains("image_url"))
        #expect(a.store.chat(try #require(c.chat).id.uuidString)?.ordered.first?.gone == true)
    }

    /// Each photo has a place of its own in the thread, and all go out in one message, now and later.
    @Test func severalPhotosAreOneMessage() async throws {
        let s = try StandIn(.words("A cat and a dog."), .words("The cat."), .words("Only one is left.")), (a, c) = try saved(s)
        func said(_ n: Int, _ at: Int) throws -> [JSON] { try #require(JSON.parse(s.chats[n].body)?["messages"]?.items?[at]["content"]?.items) }
        c.attach(photos: try (1...5).map { try camera($0) })
        #expect(c.photos.count == 4 && c.hint == "One message takes 4 photos. The others were left out.")
        c.photos.removeLast(); c.draft = "Who are they?"; c.send(); await c.wait()
        #expect(c.entries.map(\.kind) == [.photo, .photo, .text, .text] && c.entries.prefix(3).allSatisfy { $0.file != nil } && c.photos.isEmpty)
        let first = try said(0, 1)
        #expect(first.count == 4 && first[0]["text"]?.text?.hasPrefix("Who are they?") == true && c.hadPhoto())
        c.submit("Who is bigger?"); await c.wait()
        #expect(try said(1, 1) == first, "the front of the prompt stays as it was")
        // One can be deleted by itself.
        let gone = try #require(c.entries.first?.file)
        c.removal.start(.picture(c.entries[0])); c.submit("And now?"); await c.wait()
        #expect(try said(2, 1).count == 3 && a.store.data(gone) == nil && c.photos(at: 2).count == 2)
        #expect(ChatModel(a, chat: c.chat).entries.map(\.kind).prefix(3) == [.photo, .photo, .text])
    }
    @Test func photosWithoutWordsAskWhatTheyShow() async throws {
        let turns = [Turn(role: .user, text: "", photo: "a", leads: true), Turn(role: .user, text: "", photo: "b")]
        func words(_ sees: @escaping (String) -> String?) -> String? { let m = Prompt.replay(turns, photo: sees); return m.count == 1 ? m[0]["content"]?.items?.first?["text"]?.text ?? m[0]["content"]?.text : nil }
        #expect(words { $0 } == "What is in these images?" && words { $0 == "a" ? $0 : nil } == "What is in this image?" && words { _ in nil } == Prompt.photoPlaceholder)
    }

    /// Who listens to the screen has to find Undo first.
    @Test func undoStaysLongerWithVoiceOver() { #expect(Removal<Int>.seconds(reads: false) == 5 && Removal<Int>.seconds(reads: true) == 60) }

    /// A picture that was asked for with a photo is a new one, and says so on the screen and to the model.
    @Test func aPictureForAPhotoIsNotCalledAnEdit() async throws {
        let s = try StandIn(), a = try fresh()
        s.on("/v1/images/generations") { _ in .json(200, #"{"data":[{"b64_json":"iVBORw0KGgo="}]}"#) }
        s.on("/v1/chat/completions") { r in
            r.body.contains("No photo was edited") ? .words("New.") : r.body.contains("tool_call_id") ? .words("Done.") : .call("image_generate", #"{"prompt":"A man with a hat"}"#)
        }
        let list = ModelList(models: [ServerModel(id: "m", tools: true, vision: true), ServerModel(id: "d", kind: "image_generation")], kinds: true)
        try a.connect(url: s.url, key: "", list: list, chatModel: "m")
        let c = ChatModel(a)
        c.photos = [try camera(1)]; c.draft = "Give him a hat"; c.send(); await c.wait()
        let made = try #require(c.entries.first { $0.kind == .picture })
        #expect(c.hadPhoto(made) && c.hadPhoto() && c.entries.contains { $0.text == "New." })
        let plain = ChatModel(a)
        plain.submit("Draw a hat"); await plain.wait()
        let other = try #require(plain.entries.first { $0.kind == .picture })
        #expect(!plain.hadPhoto(other) && plain.entries.contains { $0.text == "Done." })
    }
}
