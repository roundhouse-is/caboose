import CoreGraphics
import Foundation
import Testing
import UIKit
@testable import Caboose

/// A sideways page is turned upright before it is read, and a poor read gives no words. The pages are drawn here with invented words of a
/// receipt. Vision's lines are checked by confidence and not by a word list.
@MainActor struct PaperTurnTests {
    private static let lines = [
        "Paketdienst Beispiel GmbH", "Kundenbeleg Nummer 4711", "Absender Muster Handel", "Empfaenger Erika Beispiel",
        "Gewicht 2,4 kg", "Versandart Standard", "Zustellung Donnerstag 14 Uhr", "Entgelt Paket 5,90 EUR",
        "Summe 5,90 EUR", "Vielen Dank fuer Ihren Auftrag", "Abholung am Schalter moeglich",
    ]

    /// The page upright, 1600 by 2200.
    private func page() -> CGImage {
        let f = UIGraphicsImageRendererFormat(); f.scale = 1
        return UIGraphicsImageRenderer(size: CGSize(width: 1600, height: 2200), format: f).image { c in
            UIColor.white.setFill(); c.fill(CGRect(x: 0, y: 0, width: 1600, height: 2200))
            for (i, l) in Self.lines.enumerated() { (l as NSString).draw(at: CGPoint(x: 120, y: 160 + CGFloat(i) * 140), withAttributes: [.font: UIFont.systemFont(ofSize: 56), .foregroundColor: UIColor.black]) }
        }.cgImage!
    }
    /// The page as a camera would hold it: `quarters` to the right, drawn with UIKit so that nothing of `PageTurn` is in it.
    private func lying(_ quarters: Int) -> CGImage {
        let p = UIImage(cgImage: page()), sideways = quarters % 2 == 1
        let size = sideways ? CGSize(width: 2200, height: 1600) : CGSize(width: 1600, height: 2200), f = UIGraphicsImageRendererFormat(); f.scale = 1
        return UIGraphicsImageRenderer(size: size, format: f).image { c in
            UIColor.white.setFill(); c.fill(CGRect(origin: .zero, size: size))
            c.cgContext.translateBy(x: size.width / 2, y: size.height / 2)
            c.cgContext.rotate(by: CGFloat(quarters) * .pi / 2)
            p.draw(in: CGRect(x: -800, y: -1100, width: 1600, height: 2200))
        }.cgImage!
    }

    @Test func aPageOnItsSideIsFoundAndTurnedBack() async {
        for q in 0..<4 {
            let l = lying(q), (turn, quality) = await PageTurn.of(l)
            print("MEAS lying \(q) turn \(turn) mean \(quality.mean) sure \(quality.sure)")
            #expect(turn == (4 - q) % 4, "lying \(q)")
            #expect(!quality.poor, "lying \(q): \(quality)")
        }
    }

    @Test func theUprightPageReadsWell() async {
        let q = await PageTurn.quality(PageTurn.shrunk(page()))
        print("MEAS upright mean \(q.mean) sure \(q.sure)")
        #expect(!q.poor, "\(q)")
    }

    @Test func noiseAndAPhotoWithoutWordsArePoor() async {
        let f = UIGraphicsImageRendererFormat(); f.scale = 1
        var g = SystemRandomNumberGenerator()
        let noise = UIGraphicsImageRenderer(size: CGSize(width: 1600, height: 2200), format: f).image { c in
            for y in stride(from: 0, to: 2200, by: 4) { for x in stride(from: 0, to: 1600, by: 4) { (Bool.random(using: &g) ? UIColor.black : UIColor.white).setFill(); c.fill(CGRect(x: x, y: y, width: 4, height: 4)) } }
        }.cgImage!
        let blobs = UIGraphicsImageRenderer(size: CGSize(width: 1600, height: 2200), format: f).image { c in
            UIColor(red: 0.8, green: 0.75, blue: 0.67, alpha: 1).setFill(); c.fill(CGRect(x: 0, y: 0, width: 1600, height: 2200))
            for i in 0..<60 { UIColor(hue: CGFloat(i) / 60, saturation: 0.7, brightness: 0.8, alpha: 1).setFill(); c.cgContext.fillEllipse(in: CGRect(x: i * 25 % 1500, y: i * 83 % 2100, width: 120, height: 120)) }
        }.cgImage!
        for (name, p) in [("noise", noise), ("blobs", blobs)] {
            let q = await PageTurn.quality(PageTurn.shrunk(p))
            print("MEAS \(name) mean \(q.mean) sure \(q.sure)")
            #expect(q.poor, "\(name): \(q)")
        }
    }

    @Test func aPageIsLookedAtUprightAndTheServerGetsThatPicture() async throws {
        // A page of a PDF that lies on its side is drawn and turned before anyone reads it.
        let d = PDFDocumentBox.make(lying(1))
        let first = try #require(d.page(at: 0))
        let look = try #require(await PageEye.look(first))
        #expect(look.turn == 3 && !look.quality.poor)
        #expect(look.picture.height > look.picture.width)
        #expect(try await PageEye.read(look).text.lowercased().contains("kundenbeleg"))
    }
}

import PDFKit
private enum PDFDocumentBox {
    static func make(_ image: CGImage) -> PDFDocument { let d = PDFDocument(); d.insert(PDFPage(image: UIImage(cgImage: image))!, at: 0); return d }
}
