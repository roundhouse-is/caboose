import CoreGraphics
import CoreImage
import CoreImage.CIFilterBuiltins
import Foundation
import Testing
import UIKit
@testable import Caboose

/// Shared boarding pass and ticket rules from boarding-passes.json, plus real generated barcode detection and sharpness checks.
struct BoardingPassTests {
    let doc: JSON
    let zone = TimeZone(identifier: "Europe/Oslo")!
    init() throws { doc = try #require(try vectors("boarding-passes")) }

    private func s(_ j: JSON?, _ k: String) -> String { j?[k]?.word ?? "" }
    private func b(_ j: JSON?, _ k: String, _ fallback: Bool = false) -> Bool { j?[k]?.flag ?? fallback }
    private func n(_ j: JSON?, _ k: String, _ fallback: Int = 0) -> Int { j?[k]?.count ?? fallback }
    private func list(_ j: JSON?, _ k: String) -> [JSON] { j?[k]?.items ?? [] }

    private func mails(_ c: JSON) -> [FolderMail] {
        list(c, "mails").map { m in
            let at = When.date(s(m, "at")) ?? .now
            let place: FolderMail.Place = switch s(m, "place") {
            case "in": .inside
            case "waits": .waits
            default: .out
            }
            return FolderMail(
                id: n(m, "id"), box: 0, uid: 0, sender: "", subject: s(m, "subject"),
                at: at, text: s(m, "subject"), place: place, read: true, readAt: at,
                paper: FolderPaper(rawValue: s(m, "paper")), part: m["part"]?.count, filed: at
            )
        }
    }

    private func entries(_ c: JSON) -> [FolderEntry] {
        list(c, "entries").map { e in
            let at = When.date(s(e, "at")) ?? .now
            return FolderEntry(
                id: n(e, "id"), kind: FolderEntry.Kind(rawValue: s(e, "kind")) ?? .event,
                words: s(e, "words"), value: s(e, "value"), quote: s(e, "words"),
                mail: n(e, "mail"), at: at, plan: e["leg"]?.encoded ?? ""
            )
        }
    }

    private func codes(_ c: JSON) -> [Int: [DetectedCode]] {
        guard case .object(let map) = c["codes"] else { return [:] }
        var out: [Int: [DetectedCode]] = [:]
        for field in map {
            guard let id = Int(field.key) else { continue }
            out[id] = (field.value.items ?? []).map { o in
                DetectedCode(
                    page: n(o, "page"),
                    format: s(o, "format"),
                    value: s(o, "value"),
                    cropPath: s(o, "cropPath"),
                    blurry: b(o, "blurry"),
                    isPass: b(o, "isPass"),
                    pkpassBoarding: b(o, "pkpassBoarding"),
                    alt: s(o, "alt")
                )
            }
        }
        return out
    }

    @Test func paymentCodesAreFilteredOut() {
        for c in list(doc, "payment_filter") {
            #expect(TravelCodeFilter.isPaymentCode(s(c, "value")) == b(c, "payment"), "\(s(c, "id"))")
        }
    }

    @Test func papersQualifyAndExtractFactsFromLegs() throws {
        let cases = list(doc, "papers")
        #expect(cases.count >= 10)
        for c in cases {
            let id = s(c, "id")
            let today = try #require(Day(s(c, "today")))
            let state = FolderState(mails(c), entries(c), zone: zone)
            let trip = state.dayTrip
            let frame: TripFrame?
            if let fo = c["frame"], let statedJSON = fo["stated"]?.encoded,
               let stated = try? JSONDecoder().decode(TripData.self, from: Data(statedJSON.utf8)) {
                frame = TripFrame.of(stated, trip?.booked() ?? [], line: "", calendar: [], today: today)
            } else {
                frame = state.frame(TripData(), line: "", today: today)
            }
            let deck = BoardingPasses.of(trip: trip, frame: frame, state: state, codesByPaper: codes(c), today: today)
            let expect = c["expect"]
            #expect(deck.visible == b(expect, "visible"), "\(id) visible")
            let want = list(expect, "passes")
            #expect(deck.passes.count == want.count, "\(id) count")
            for (idx, wp) in want.enumerated() where idx < deck.passes.count {
                let got = deck.passes[idx]
                #expect(got.paperId == n(wp, "paperId"), "\(id)[\(idx)] paperId")
                #expect(got.kindLabel == s(wp, "kindLabel"), "\(id)[\(idx)] kindLabel")
                #expect(got.title == s(wp, "title"), "\(id)[\(idx)] title")
                #expect(got.who == s(wp, "who"), "\(id)[\(idx)] who")
                #expect(got.seat == s(wp, "seat"), "\(id)[\(idx)] seat")
                #expect(got.whenLine == s(wp, "whenLine"), "\(id)[\(idx)] whenLine")
                #expect(got.placeLine == s(wp, "placeLine"), "\(id)[\(idx)] placeLine")
            }
        }
    }

    @Test func cardShowsFromDayBeforeUntilTravelEnds() throws {
        let cases = list(doc, "window")
        #expect(cases.count >= 8)
        for c in cases {
            let id = s(c, "id")
            let today = try #require(Day(s(c, "today")))
            let start = try #require(Day(s(c, "start")))
            let end = try #require(Day(s(c, "end")))
            let monthOnly = b(c, "monthOnly")
            let hasPass = b(c, "hasPass")
            let at = When.date("2026-12-10T10:00:00Z") ?? .now
            let paper = FolderMail(id: 1, box: 0, uid: 0, sender: "", subject: "Ticket", at: at, text: "", place: .inside, read: true, readAt: at, paper: .shared, filed: at)
            let entry: [FolderEntry]
            if monthOnly {
                entry = []
            } else {
                var leg = Leg(); leg.type = Leg.flight; leg.number = "NV 1"
                leg.from = TripSpot(name: "Berlin", code: "BER", zone: "Europe/Berlin")
                leg.to = TripSpot(name: "Selvhaven", code: "SLV", zone: "Europe/Oslo")
                leg.end = "\(end.iso)T12:00"
                entry = [FolderEntry(id: 2, kind: .plan, words: "Flight", value: "\(start.iso)T09:00", quote: "Flight", mail: 1, at: at, plan: leg.text)]
            }
            let state = FolderState([paper], entry, zone: zone)
            let trip = state.dayTrip
            let frame: TripFrame
            if monthOnly {
                frame = TripFrame.of(TripData(), [], line: "Selvhaven December 2026", calendar: [], today: today)
            } else {
                let data = TripData(stops: [TripStated(place: "Selvhaven", from: start.iso, to: end.iso)], from: start.iso, to: end.iso)
                frame = TripFrame.of(data, trip?.booked() ?? [], line: "", calendar: [], today: today)
            }
            let map: [Int: [DetectedCode]] = hasPass ? [1: [DetectedCode(page: 0, format: TravelCodeFormat.aztec, value: "TEST-PASS", cropPath: "", blurry: false)]] : [:]
            let deck = BoardingPasses.of(trip: trip, frame: frame, state: state, codesByPaper: map, today: today)
            #expect(deck.visible == b(c, "visible"), "\(id)")
        }
    }

    @Test func passesOrderByTimeAndPickUpcomingInitialIndex() throws {
        let c = try #require(doc["order"])
        let state = FolderState(mails(c), entries(c), zone: zone)
        let trip = state.dayTrip
        let frame = state.frame(TripData(), line: "", today: try #require(Day("2026-12-22")))
        let codeMap = codes(c)
        let expectedOrder = (c["expectedOrder"]?.items ?? []).compactMap(\.word)
        for check in list(c, "initialIndex") {
            let today = try #require(Day(s(check, "today")))
            let deck = BoardingPasses.of(trip: trip, frame: frame, state: state, codesByPaper: codeMap, today: today)
            #expect(deck.visible, "visible on \(today.iso)")
            #expect(deck.passes.map(\.value) == expectedOrder, "order on \(today.iso)")
            #expect(deck.initialIndex == n(check, "expect"), "initialIndex on \(today.iso)")
        }
    }

    @Test func sharpnessAndVisionBoxWork() {
        #expect(TravelCodeSharpness.isBlurry(grey: [UInt8](repeating: 255, count: 60 * 60), width: 60, height: 60, format: TravelCodeFormat.qr))
        #expect(TravelCodeSharpness.isBlurry(grey: [UInt8](repeating: 255, count: 120 * 30), width: 120, height: 30, format: TravelCodeFormat.pdf417))
        #expect(TravelCodeSharpness.isBlurry(grey: [UInt8](repeating: 180, count: 200 * 200), width: 200, height: 200, format: TravelCodeFormat.qr))
        var crisp = [UInt8](repeating: 255, count: 200 * 200)
        for y in 0..<200 {
            for x in 0..<200 where ((x / 8) + (y / 8)) % 2 == 0 {
                crisp[y * 200 + x] = 0
            }
        }
        #expect(!TravelCodeSharpness.isBlurry(grey: crisp, width: 200, height: 200, format: TravelCodeFormat.qr))
        let box = TravelCodeScanner.boxFromVision(points: [(0.2, 0.2), (0.6, 0.2), (0.6, 0.6), (0.2, 0.6)], width: 1000, height: 1000, format: TravelCodeFormat.qr)
        #expect(box != nil)
        if let box {
            #expect(box.left < 200 && box.top < 400 && box.right > 600 && box.bottom > 800)
        }
    }

    private func renderPage(payload: String?, format: String, pageW: Int = 900, pageH: Int = 1200) -> CGImage? {
        let formatObj = UIGraphicsImageRendererFormat()
        formatObj.scale = 1
        let img = UIGraphicsImageRenderer(size: CGSize(width: pageW, height: pageH), format: formatObj).image { renderer in
            let ctx = renderer.cgContext
            UIColor.white.setFill()
            ctx.fill(CGRect(x: 0, y: 0, width: pageW, height: pageH))
            let s = CGFloat(pageW) / 612.0
            let hAttrs: [NSAttributedString.Key: Any] = [.font: UIFont.boldSystemFont(ofSize: 22 * s), .foregroundColor: UIColor.black]
            ("Nordvind Boarding Pass" as NSString).draw(at: CGPoint(x: 48 * s, y: 48 * s), withAttributes: hAttrs)
            let lAttrs: [NSAttributedString.Key: Any] = [.font: UIFont.systemFont(ofSize: 15 * s), .foregroundColor: UIColor.darkGray]
            for (i, line) in ["Flight NV 210 BER to SLV", "Wed 23 Dec 2026, 08:15", "Ola Berg, seat 12A"].enumerated() {
                (line as NSString).draw(at: CGPoint(x: 48 * s, y: (92 + CGFloat(i) * 24) * s), withAttributes: lAttrs)
            }
            guard let payload else { return }
            let data = Data(payload.utf8)
            let ci: CIImage?
            switch format {
            case TravelCodeFormat.qr:
                let f = CIFilter.qrCodeGenerator(); f.message = data; f.correctionLevel = "M"; ci = f.outputImage
            case TravelCodeFormat.aztec:
                let f = CIFilter.aztecCodeGenerator(); f.message = data; ci = f.outputImage
            case TravelCodeFormat.pdf417:
                let f = CIFilter.pdf417BarcodeGenerator(); f.message = data; ci = f.outputImage
            default:
                ci = nil
            }
            guard let ci, let codeCG = CIContext().createCGImage(ci, from: ci.extent) else { return }
            let targetW: CGFloat = format == TravelCodeFormat.pdf417 ? 380 * s : 260 * s
            let targetH: CGFloat = format == TravelCodeFormat.pdf417 ? 115 * s : 260 * s
            let drawX = (CGFloat(pageW) - targetW) / 2
            let drawY = 260 * s
            ctx.interpolationQuality = .none
            ctx.saveGState()
            ctx.translateBy(x: 0, y: drawY * 2 + targetH)
            ctx.scaleBy(x: 1, y: -1)
            ctx.draw(codeCG, in: CGRect(x: drawX, y: drawY, width: targetW, height: targetH))
            ctx.restoreGState()
        }
        return img.cgImage
    }

    @Test func detectsGeneratedQrAztecAndPdf417Pages() throws {
        let textOnly = try #require(renderPage(payload: nil, format: TravelCodeFormat.aztec, pageW: 1855, pageH: 2400))
        #expect(TravelCodeScanner.scan(image: textOnly).isEmpty, "text-only page should have 0 hits")

        let qr = try #require(renderPage(payload: "NR-R41-SLV-KMK-20261226-MIA-42", format: TravelCodeFormat.qr))
        let qrHits = TravelCodeScanner.scan(image: qr)
        #expect(qrHits.count == 1)
        #expect(qrHits.first?.format == TravelCodeFormat.qr)
        #expect(qrHits.first?.value == "NR-R41-SLV-KMK-20261226-MIA-42")
        #expect(qrHits.first?.blurry == false)
        let qrBox = try #require(qrHits.first?.box)
        let qrCrop = try #require(TravelCodeScanner.crop(image: qr, box: qrBox))
        #expect(TravelCodeScanner.scan(image: qrCrop).first?.value == "NR-R41-SLV-KMK-20261226-MIA-42")

        let aztecPayload = "M1BERG/OLA            EAB12CD BERSLVNV 0210 357Y012A0001 100"
        let aztec = try #require(renderPage(payload: aztecPayload, format: TravelCodeFormat.aztec))
        let aztecHits = TravelCodeScanner.scan(image: aztec)
        #expect(aztecHits.count == 1, "aztec expected 1 hit, got \(aztecHits)")
        #expect(aztecHits.first?.format == TravelCodeFormat.aztec, "aztec got \(aztecHits)")
        #expect(aztecHits.first?.value == aztecPayload)
        let aztecBox = try #require(aztecHits.first?.box)
        let aztecCrop = try #require(TravelCodeScanner.crop(image: aztec, box: aztecBox))
        #expect(TravelCodeScanner.scan(image: aztecCrop).first?.value == aztecPayload)

        // Large rendered PDF size matching makeTicketPdf (1855x2400) must also find exactly 1 hit.
        let aztecPdf = try #require(renderPage(payload: aztecPayload, format: TravelCodeFormat.aztec, pageW: 1855, pageH: 2400))
        let aztecPdfHits = TravelCodeScanner.scan(image: aztecPdf)
        #expect(aztecPdfHits.count == 1, "aztecPdf expected 1 hit, got \(aztecPdfHits)")
        #expect(aztecPdfHits.first?.format == TravelCodeFormat.aztec, "aztecPdf got \(aztecPdfHits)")
        #expect(aztecPdfHits.first?.value == aztecPayload)

        let pdf417Payload = "M1BERG/OLA EAB12CD BERSLVNV 0210"
        let pdf417 = try #require(renderPage(payload: pdf417Payload, format: TravelCodeFormat.pdf417))
        let pdf417Hits = TravelCodeScanner.scan(image: pdf417)
        #expect(pdf417Hits.count == 1, "pdf417 expected 1 hit, got \(pdf417Hits)")
        #expect(pdf417Hits.first?.format == TravelCodeFormat.pdf417, "pdf417 got \(pdf417Hits)")
        #expect(pdf417Hits.first?.value == pdf417Payload)
        let pdf417Box = try #require(pdf417Hits.first?.box)
        let pdf417Crop = try #require(TravelCodeScanner.crop(image: pdf417, box: pdf417Box))
        #expect(TravelCodeScanner.scan(image: pdf417Crop).first?.value == pdf417Payload)

        let redrawn = TravelCodeScanner.redraw(raw: Data("NR-R41-SLV-KMK-20261226-MIA-42".utf8), format: TravelCodeFormat.qr)
        #expect(redrawn != nil)
    }

    @Test func passExposesStyleForBoardingPass() throws {
        let json = Data(#"{"organizationName":"Nordvind","description":"Berlin to Selvhaven","boardingPass":{"primaryFields":[{"label":"FROM","value":"BER"}]},"barcodes":[{"format":"PKBarcodeFormatAztec","message":"M1BERG/OLA"}]}"#.utf8)
        let pass = try #require(Pass.parse(json))
        #expect(pass.style == "boardingPass")
        #expect(pass.code() != nil)
    }
}
