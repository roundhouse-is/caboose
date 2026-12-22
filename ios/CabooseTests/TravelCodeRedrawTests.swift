import CoreGraphics
import CoreImage
import CoreImage.CIFilterBuiltins
import Foundation
import Testing
import UIKit
@testable import Caboose

/// Raw-byte redraw rules: redraw only from bytes the reader gives, never from decoded text, and only when read back equal.
struct TravelCodeRedrawTests {
    private func codeImage(data: Data, format: String) -> CGImage? {
        let ci: CIImage?
        switch format {
        case TravelCodeFormat.aztec:
            let f = CIFilter.aztecCodeGenerator()
            f.message = data
            ci = f.outputImage
        case TravelCodeFormat.qr:
            let f = CIFilter.qrCodeGenerator()
            f.message = data
            f.correctionLevel = "M"
            ci = f.outputImage
        case TravelCodeFormat.pdf417:
            let f = CIFilter.pdf417BarcodeGenerator()
            f.message = data
            ci = f.outputImage
        default:
            ci = nil
        }
        guard let ci else { return nil }
        return CIContext().createCGImage(ci, from: ci.extent)
    }

    private func page(data: Data, format: String) -> CGImage? {
        guard let code = codeImage(data: data, format: format) else { return nil }
        let side: CGFloat = 900
        let formatObj = UIGraphicsImageRendererFormat()
        formatObj.scale = 1
        let page = UIGraphicsImageRenderer(size: CGSize(width: side, height: side), format: formatObj).image { r in
            let ctx = r.cgContext
            UIColor.white.setFill()
            ctx.fill(CGRect(x: 0, y: 0, width: side, height: side))
            let box = CGRect(x: 180, y: 180, width: 540, height: 540)
            ctx.interpolationQuality = .none
            ctx.draw(code, in: box)
        }
        return page.cgImage
    }

    private func page(cg: CGImage, side: CGFloat = 900) -> CGImage? {
        let formatObj = UIGraphicsImageRendererFormat()
        formatObj.scale = 1
        let img = UIGraphicsImageRenderer(size: CGSize(width: side, height: side), format: formatObj).image { r in
            let ctx = r.cgContext
            UIColor.white.setFill()
            ctx.fill(CGRect(x: 0, y: 0, width: side, height: side))
            let box = CGRect(x: 180, y: 180, width: 540, height: 540)
            ctx.interpolationQuality = .none
            ctx.draw(cg, in: box)
        }
        return img.cgImage
    }

    private func allBytes() -> Data { Data((0..<256).map { UInt8($0) }) }

    private func cropContaining(_ color: UIColor) -> String {
        let formatObj = UIGraphicsImageRendererFormat()
        formatObj.scale = 1
        let img = UIGraphicsImageRenderer(size: CGSize(width: 30, height: 30), format: formatObj).image { r in
            color.setFill()
            r.fill(CGRect(x: 0, y: 0, width: 30, height: 30))
        }
        let url = FileManager.default.temporaryDirectory.appending(path: "cutout-\(UUID().uuidString).png")
        try? img.pngData()?.write(to: url)
        return url.path
    }

    private func pixel(_ image: UIImage) -> (r: UInt8, g: UInt8, b: UInt8, a: UInt8) {
        var px = [UInt8](repeating: 0, count: 4)
        let ctx = CGContext(
            data: &px, width: 1, height: 1, bitsPerComponent: 8, bytesPerRow: 4,
            space: CGColorSpaceCreateDeviceRGB(),
            bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue
        )!
        if let cg = image.cgImage {
            ctx.draw(cg, in: CGRect(x: 0, y: 0, width: 1, height: 1))
        }
        return (px[0], px[1], px[2], px[3])
    }

    private func item(cropPath: String, raw: Data, value: String = "NR-R41-SLV-KMK-20261226-MIA-42",
                      format: String = TravelCodeFormat.qr) -> BoardingPassItem {
        BoardingPassItem(
            id: "1:0:0", paperId: 1, fileName: "", page: 0, kindLabel: "Ticket",
            title: "", whenLine: "", placeLine: "", who: "", seat: "",
            format: format, value: value, cropPath: cropPath, blurry: true,
            isPass: false, alt: "", raw: raw, day: nil, endDay: nil
        )
    }

    @Test func sharpAllBytesAztecRedrawsAndReadsBackEqual() throws {
        let raw = allBytes()
        let img = try #require(page(data: raw, format: TravelCodeFormat.aztec))
        let hits = TravelCodeScanner.scan(image: img)
        #expect(hits.count == 1)
        let hit = try #require(hits.first)
        #expect(hit.format == TravelCodeFormat.aztec)
        #expect(hit.raw == raw)
        #expect(!hit.blurry)
        let redrawn = try #require(TravelCodeScanner.redraw(raw: hit.raw, format: hit.format))
        let cg = try #require(redrawn.cgImage)
        let back = TravelCodeScanner.scan(image: cg)
        #expect(back.count == 1)
        #expect(back.first?.raw == raw)
    }

    @Test func binaryQrAllBytesRedrawsAndReadsBackEqual() throws {
        let raw = allBytes()
        let img = try #require(page(data: raw, format: TravelCodeFormat.qr))
        let hit = try #require(TravelCodeScanner.scan(image: img).first)
        #expect(hit.format == TravelCodeFormat.qr)
        #expect(hit.raw == raw)
        #expect(!hit.blurry)
        let redrawn = try #require(TravelCodeScanner.redraw(raw: hit.raw, format: hit.format))
        let cg = try #require(redrawn.cgImage)
        let back = try #require(TravelCodeScanner.scan(image: cg).first)
        #expect(back.format == TravelCodeFormat.qr)
        #expect(back.raw == raw)
    }

    private func qrPage(_ payload: Data, side: Int, scale: CGFloat) -> CGImage? {
        let f = CIFilter.qrCodeGenerator()
        f.message = payload
        f.correctionLevel = "M"
        guard let ci = f.outputImage, let cg = CIContext().createCGImage(ci, from: ci.extent) else { return nil }
        let formatObj = UIGraphicsImageRendererFormat()
        formatObj.scale = 1
        let s = CGFloat(side)
        let img = UIGraphicsImageRenderer(size: CGSize(width: s, height: s), format: formatObj).image { r in
            let ctx = r.cgContext
            UIColor.white.setFill()
            ctx.fill(CGRect(x: 0, y: 0, width: s, height: s))
            let target = CGFloat(cg.width) * scale
            let box = CGRect(x: (s - target) / 2, y: (s - target) / 2, width: target, height: target)
            ctx.interpolationQuality = .none
            ctx.draw(cg, in: box)
        }
        return img.cgImage
    }

    private func blurred(_ image: CGImage, sigma: Double) -> CGImage? {
        let ci = CIImage(cgImage: image)
        let blurred = ci.clampedToExtent().applyingGaussianBlur(sigma: sigma).cropped(to: ci.extent)
        return CIContext().createCGImage(blurred, from: ci.extent)
    }

    private func cropFile(_ image: CGImage, box: TravelCodeScanner.Box) -> String? {
        guard let cropped = TravelCodeScanner.crop(image: image, box: box) else { return nil }
        let formatObj = UIGraphicsImageRendererFormat()
        formatObj.scale = 1
        let side = CGSize(width: cropped.width, height: cropped.height)
        let img = UIGraphicsImageRenderer(size: side, format: formatObj).image { r in
            r.cgContext.interpolationQuality = .none
            r.cgContext.draw(cropped, in: CGRect(origin: .zero, size: side))
        }
        let url = FileManager.default.temporaryDirectory.appending(path: "cutout-\(UUID().uuidString).png")
        try? img.pngData()?.write(to: url)
        return url.path
    }

    @Test func blurredQrScansBlurryAndRedrawsOrShowsCutOut() async throws {
        let expected = Data([0x54, 0x49, 0x43, 0x4B, 0x45, 0x54, 0x2D, 0xE4])
        let sharp = try #require(qrPage(expected, side: 320, scale: 8))
        let blurred = try #require(blurred(sharp, sigma: 3))
        let hits = TravelCodeScanner.scan(image: blurred)
        #expect(hits.count == 1)
        let hit = try #require(hits.first)
        #expect(hit.format == TravelCodeFormat.qr)
        #expect(hit.raw == expected)
        #expect(hit.blurry)
        let crop = try #require(cropFile(blurred, box: hit.box))
        defer { try? FileManager.default.removeItem(atPath: crop) }
        let blurry = item(cropPath: crop, raw: hit.raw, value: hit.value, format: hit.format)
        let loaded = await BoardingPassImage.load(blurry, folderURL: FileManager.default.temporaryDirectory)
        if loaded.redrawn {
            let image = try #require(loaded.image)
            let cg = try #require(image.cgImage)
            let back = TravelCodeScanner.scan(image: cg)
            #expect(back.count == 1)
            #expect(back.first?.format == TravelCodeFormat.qr)
            #expect(back.first?.raw == expected)
        } else {
            let image = try #require(loaded.image)
            #expect(image.size == CGSize(width: hit.box.width, height: hit.box.height))
        }
    }

    @Test func plainTextQrRedrawsAsBefore() throws {
        let text = "NR-R41-SLV-KMK-20261226-MIA-42"
        let raw = Data(text.utf8)
        let img = try #require(page(data: raw, format: TravelCodeFormat.qr))
        let hit = try #require(TravelCodeScanner.scan(image: img).first)
        #expect(hit.format == TravelCodeFormat.qr)
        #expect(hit.raw == raw)
        let redrawn = try #require(TravelCodeScanner.redraw(raw: hit.raw, format: hit.format))
        let cg = try #require(redrawn.cgImage)
        let back = try #require(TravelCodeScanner.scan(image: cg).first)
        #expect(back.format == TravelCodeFormat.qr)
        #expect(back.raw == raw)
    }

    @Test func codeWithoutRawBytesShowsOriginalCutOut() async throws {
        let green = UIColor(red: 0, green: 0.63, blue: 0, alpha: 1)
        let crop = cropContaining(green)
        defer { try? FileManager.default.removeItem(atPath: crop) }
        let loaded = await BoardingPassImage.load(item(cropPath: crop, raw: Data()), folderURL: FileManager.default.temporaryDirectory)
        #expect(!loaded.redrawn)
        let p = pixel(try #require(loaded.image))
        #expect(p.g > 120 && p.r < 40 && p.b < 40)
    }

    private func passRaw(_ json: String) throws -> Data {
        let pass = try #require(Pass.parse(Data(json.utf8)))
        let image = try #require(pass.code())
        let cg = try #require(image.cgImage)
        let img = try #require(page(cg: cg))
        let hit = try #require(TravelCodeScanner.scan(image: img).first)
        return hit.raw
    }

    @Test func passCodeEncodesLatin1MessageAsLatin1Bytes() throws {
        let message = "Ticket \u{00E4}\u{00E9}"
        let json = #"{"barcodes":[{"format":"PKBarcodeFormatQR","message":"\#(message)","messageEncoding":"iso-8859-1"}]}"#
        let raw = try passRaw(json)
        #expect(raw == message.data(using: .isoLatin1))
    }

    @Test func passCodeDefaultsToLatin1WithoutMessageEncoding() throws {
        let message = "Ticket \u{00E4}\u{00E9}"
        let json = #"{"barcodes":[{"format":"PKBarcodeFormatQR","message":"\#(message)"}]}"#
        let raw = try passRaw(json)
        #expect(raw == message.data(using: .isoLatin1))
    }

    @Test func passCodeEncodesUtf8MessageAsUtf8Bytes() throws {
        let message = "Ticket \u{00E4}\u{20AC}"
        let json = #"{"barcodes":[{"format":"PKBarcodeFormatQR","message":"\#(message)","messageEncoding":"utf-8"}]}"#
        let raw = try passRaw(json)
        #expect(raw == Data(message.utf8))
    }

    private func packBits(_ fields: [(Int, Int)]) -> Data {
        var bits: [UInt8] = []
        for (value, length) in fields {
            for i in stride(from: length - 1, through: 0, by: -1) { bits.append(UInt8((value >> i) & 1)) }
        }
        var out = Data(repeating: 0, count: (bits.count + 7) / 8)
        for (i, b) in bits.enumerated() where b == 1 {
            out[i / 8] |= UInt8(1 << (7 - i % 8))
        }
        return out
    }

    private func bitArray(_ fields: [(Int, Int)]) -> [Bool] {
        var bits: [Bool] = []
        for (value, length) in fields {
            for i in stride(from: length - 1, through: 0, by: -1) { bits.append(((value >> i) & 1) != 0) }
        }
        return bits
    }

    @Test func qrStructuredAppendMarkerReturnsNoRawBytes() {
        let raw = packBits([(3, 4), (0, 4), (0, 4), (0, 8), (4, 4), (1, 8), (0x41, 8), (0, 4)])
        #expect(TravelCodeScanner.qrPayload(raw, version: 1).isEmpty)
    }

    @Test func qrFnc1FirstPositionMarkerReturnsNoRawBytes() {
        let raw = packBits([(5, 4), (4, 4), (1, 8), (0x41, 8), (0, 4)])
        #expect(TravelCodeScanner.qrPayload(raw, version: 1).isEmpty)
    }

    @Test func qrFnc1SecondPositionMarkerReturnsNoRawBytes() {
        let raw = packBits([(9, 4), (0x40, 8), (4, 4), (0x41, 8), (0x41, 8), (0x41, 8), (0x41, 8), (0, 4)])
        #expect(TravelCodeScanner.qrPayload(raw, version: 1).isEmpty)
    }

    @Test func qrEciMarkerReturnsNoRawBytes() {
        let raw = packBits([(7, 4), (26, 8), (4, 4), (1, 8), (0x41, 8), (0, 4)])
        #expect(TravelCodeScanner.qrPayload(raw, version: 1).isEmpty)
    }

    @Test func qrKanjiModeReturnsNoRawBytes() {
        let raw = packBits([(8, 4), (1, 8), (0x0D9F, 13), (0, 4)])
        #expect(TravelCodeScanner.qrPayload(raw, version: 1).isEmpty)
    }

    @Test func aztecFlgFnc1MarkerReturnsNoRawBytes() {
        let bits = bitArray([(0, 5), (0, 5), (0, 3)])
        #expect(TravelCodeScanner.aztecPayload(bits: bits, end: bits.count).isEmpty)
    }

    @Test func aztecFlgEciMarkerReturnsNoRawBytes() {
        let bits = bitArray([(0, 5), (0, 5), (1, 3), (2, 4), (2, 5)])
        #expect(TravelCodeScanner.aztecPayload(bits: bits, end: bits.count).isEmpty)
    }

    @Test func aztecStructuredAppendReturnsNoRawBytes() {
        let bits = bitArray([(29, 5), (29, 5), (2, 5), (3, 5)])
        #expect(TravelCodeScanner.aztecPayload(bits: bits, end: bits.count).isEmpty)
    }

    @Test func reloadKeyCoversBytesAfterEighty() {
        var raw = Data(repeating: 0x41, count: 120)
        let first = item(cropPath: "a.png", raw: raw)
        raw[100] = 0x42
        let second = item(cropPath: "a.png", raw: raw)
        #expect(BoardingPassImage.reloadKey(for: first) != BoardingPassImage.reloadKey(for: second))
    }

    @Test func unlinkedCodesOnOnePageHaveDistinctIds() throws {
        let at = When.date("2026-12-10T10:00:00Z") ?? .now
        let paper = FolderMail(id: 1, box: 0, uid: 0, sender: "", subject: "Ticket", at: at, text: "", place: .inside, read: true, readAt: at, paper: .shared, filed: at)
        let state = FolderState([paper], [], zone: TimeZone(identifier: "Europe/Oslo")!)
        let day = try #require(Day("2026-12-22"))
        let frame = TripFrame.of(
            TripData(stops: [TripStated(place: "Selvhaven", from: "2026-12-23", to: "2026-12-26")], from: "2026-12-23", to: "2026-12-26"),
            [], line: "", calendar: [], today: day
        )
        let codes = [
            DetectedCode(page: 0, format: TravelCodeFormat.qr, value: "ONE", cropPath: "", blurry: false),
            DetectedCode(page: 0, format: TravelCodeFormat.qr, value: "TWO", cropPath: "", blurry: false),
        ]
        let deck = BoardingPasses.of(trip: nil, frame: frame, state: state, codesByPaper: [1: codes], today: day)
        #expect(deck.passes.count == 2)
        #expect(Set(deck.passes.map(\.id)).count == 2)
    }

    @Test func linkedCodesOnOnePageHaveDistinctIds() throws {
        let at = When.date("2026-12-10T10:00:00Z") ?? .now
        let paper = FolderMail(id: 1, box: 0, uid: 0, sender: "", subject: "Ticket", at: at, text: "", place: .inside, read: true, readAt: at, paper: .shared, filed: at)
        let out = Leg(
            type: Leg.flight, number: "NV 210",
            from: TripSpot(name: "Berlin", code: "BER", zone: "Europe/Berlin"),
            to: TripSpot(name: "Selvhaven", code: "SLV", zone: "Europe/Oslo"),
            end: "2026-12-23T10:00"
        )
        let back = Leg(
            type: Leg.flight, number: "NV 211",
            from: TripSpot(name: "Selvhaven", code: "SLV", zone: "Europe/Oslo"),
            to: TripSpot(name: "Berlin", code: "BER", zone: "Europe/Berlin"),
            end: "2026-12-26T10:00"
        )
        let entries = [
            FolderEntry(id: 2, kind: .plan, words: "Outbound flight", value: "2026-12-23T09:00", quote: "Outbound flight", mail: 1, at: at, plan: out.text),
            FolderEntry(id: 3, kind: .plan, words: "Return flight", value: "2026-12-26T09:00", quote: "Return flight", mail: 1, at: at, plan: back.text),
        ]
        let zone = TimeZone(identifier: "Europe/Oslo")!
        let state = FolderState([paper], entries, zone: zone)
        let trip = try #require(state.dayTrip)
        let day = try #require(Day("2026-12-22"))
        let frame = state.frame(TripData(), line: "", today: day)
        let codes = [
            DetectedCode(page: 0, format: TravelCodeFormat.qr, value: "OUT", cropPath: "", blurry: false),
            DetectedCode(page: 0, format: TravelCodeFormat.qr, value: "RET", cropPath: "", blurry: false),
        ]
        let deck = BoardingPasses.of(trip: trip, frame: frame, state: state, codesByPaper: [1: codes], today: day)
        #expect(deck.passes.count == 2)
        #expect(Set(deck.passes.map(\.id)).count == 2)
    }

    @Test func cachedRedrawFromOldRuleIsNotShownAsIs() async throws {
        let oldManifest = #"[{"page":0,"format":"QR","value":"NR-R41-SLV-KMK-20261226-MIA-42","cropPath":"/tmp/x.png","blurry":true,"isPass":false,"pkpassBoarding":false,"alt":""}]"#
        let decoded = try? JSONDecoder().decode([DetectedCode].self, from: Data(oldManifest.utf8))
        #expect(decoded == nil)
        let green = UIColor(red: 0, green: 0.63, blue: 0, alpha: 1)
        let crop = cropContaining(green)
        defer { try? FileManager.default.removeItem(atPath: crop) }
        let loaded = await BoardingPassImage.load(item(cropPath: crop, raw: Data()), folderURL: FileManager.default.temporaryDirectory)
        #expect(!loaded.redrawn)
        let p = pixel(try #require(loaded.image))
        #expect(p.g > 120 && p.r < 40 && p.b < 40)
    }
}
