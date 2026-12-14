import PDFKit
import Testing
import UIKit
@testable import Caboose

/// Invented bills, drawn, turned and blurred a little, because a simulator has no camera.
struct BillEyeTests {
    static let epc = "BCD\n002\n1\nSCT\n\nMusterstrom GmbH\nDE71110220330123456789\nEUR84.30\n\nRF18539007547034"
    /// Like a photo of a page of A4: grey paper, a little turned and not quite sharp.
    static func photo(_ lines: [String], code: String? = nil, turned: CGFloat = 0.03, blur: Double = 1.2) throws -> Data {
        let size = CGSize(width: 2_480, height: 3_508), format = UIGraphicsImageRendererFormat()
        format.scale = 1
        let page = UIGraphicsImageRenderer(size: size, format: format).image { c in
            UIColor(white: 0.93, alpha: 1).setFill(); c.fill(CGRect(origin: .zero, size: size))
            c.cgContext.translateBy(x: size.width / 2, y: size.height / 2); c.cgContext.rotate(by: turned); c.cgContext.translateBy(x: -size.width / 2, y: -size.height / 2)
            for (i, l) in lines.enumerated() {
                // What stands after a tab is at the right edge, as amounts are.
                let p = l.components(separatedBy: "\t"), y = 300 + CGFloat(i) * 105, ink: [NSAttributedString.Key: Any] = [.font: UIFont.systemFont(ofSize: 48), .foregroundColor: UIColor(white: 0.15, alpha: 1)]
                (p[0] as NSString).draw(at: CGPoint(x: 260, y: y), withAttributes: ink)
                if p.count > 1 { let w = (p[1] as NSString).size(withAttributes: ink).width; (p[1] as NSString).draw(at: CGPoint(x: 2_100 - w, y: y), withAttributes: ink) }
            }
            if let code { PaymentPicture.square(code, side: 420)?.draw(at: CGPoint(x: 1_700, y: 2_700)) }
        }
        let i = CIImage(image: page)!, soft = i.clampedToExtent().applyingGaussianBlur(sigma: blur).cropped(to: i.extent)
        return try #require(CIContext().jpegRepresentation(of: soft, colorSpace: CGColorSpaceCreateDeviceRGB(), options: [:]))
    }
    static let craft = ["Handwerk Beispiel GmbH", "Rechnung", "Rechnungsnummer: RE-2026-0417", "Datum: 11.12.2026", "Arbeitszeit\t120,00 €", "Material\t45,50 €", "Netto\t165,50 €", "MwSt. 19 %\t31,45 €", "Gesamtbetrag\t196,95 €",
                        "Zahlbar bis zum 4. Januar 2027 ohne Abzug.", "Kontoinhaber: Handwerk Beispiel GmbH", "IBAN: DE89 3704 0044 0532 0130 00"]

    @Test func aCodeOnAPhotoIsRead() async throws {
        let pdf = try #require(await BillEye.pages([Self.photo(["Musterstrom GmbH", "Rechnungsbetrag\t84,30 €", "Zahlbar bis 28.12.2026"], code: Self.epc)]))
        let b = try await BillEye.read(pdf).bill(today: "2026-12-14")
        #expect(b.account == .init("DE71110220330123456789", .code) && b.amount.value == "84.30" && b.reference.value == "RF18539007547034" && b.due == .init("2026-12-28", .printed) && b.differs.isEmpty)
    }
    @Test func theWordsOfAPhotoAreRead() async throws {
        let pdf = try #require(await BillEye.pages([Self.photo(Self.craft)])), paper = try await BillEye.read(pdf), b = paper.bill(today: "2026-12-14"), lines = paper.lines
        #expect(b.account == .init("DE89370400440532013000", .sum) && b.amount == .init("196.95", .adds) && b.reference.value == "RE-2026-0417" && b.payee.value == "Handwerk Beispiel GmbH" && b.due.value == "2027-01-04", "\(lines)")
        let cuts = await BillEye.cuts(pdf, ["payee": "Handwerk Beispiel GmbH", "reference": "RE-2026-0417", "other": "Nobody"])
        let cut = try #require(cuts["reference"].flatMap(UIImage.init))
        #expect(cuts.count == 2 && cut.size.width > cut.size.height * 2)
    }

    private func bill(_ code: String) throws -> Bill { var b = Bill(); b.use(try #require(BillCode.read(code))); return b }
    @Test func theDrawnCodeSaysTheSameAsTheCard() async throws {
        let swiss = try #require(try vectors("bills")["codes"]?.items?.first { $0["id"]?.text == "swiss" }?["text"]?.text)
        for code in [Self.epc, swiss, "bank://singlepaymentsepa?name=M%C3%BCller%20%26%20S%C3%B6hne&iban=DE89370400440532013000&amount=5%2C99&reason=Heft%2012"] {
            var b = try bill(code)
            let data = try #require(await PaymentPicture.draw(b)), text = try #require(PaymentPicture.code(b)), image = try #require(UIImage(data: data)?.cgImage)
            #expect(await BillEye.codes(in: image) == [text])
            if b.code?.kind != .bezahlcode { #expect(text == code, "the code of the bill stays as it was") }
            b.amount = .init("1.00", .typed)
            #expect(!(await PaymentPicture.holds(data, b, text)))
        }
    }
    @Test func whatDoesNotFitIsNotDrawn() async throws {
        var b = try bill(Self.epc)
        b.differs = [.init(field: "account", code: "DE71110220330123456789", print: "DE89370400440532013000")]
        #expect(await PaymentPicture.draw(b) == nil)
        b.differs = []; b.account = .init()
        #expect(await PaymentPicture.draw(b) == nil)
        #expect(BillCode.read(Self.epc.replacingOccurrences(of: "789\nEUR", with: "788\nEUR")).flatMap(BillCode.again) == nil)
    }
}
