import CoreFoundation
import CoreImage
import CoreImage.CIFilterBuiltins
import Foundation
import UIKit

/// A boarding pass or ticket as a pkpass file holds it, as on Android. Nothing in it is followed or run: it is words, and the code to scan.
nonisolated struct Pass: Sendable {
    let from: String, title: String, fields: [(label: String, value: String)]
    /// The words below the code, for a person to type.
    let alt: String
    let format: String, message: String
    let style: String
    let messageEncoding: String

    static let name = "pass.json"
    private static let most = 1_000_000
    private static let formats = ["PKBarcodeFormatQR", "PKBarcodeFormatPDF417", "PKBarcodeFormatAztec", "PKBarcodeFormatCode128"]
    private static let styles = ["boardingPass", "eventTicket", "generic", "storeCard", "coupon"]

    /// Nil when the file cannot be read.
    static func of(_ d: Data, language: String = Locale.current.language.languageCode?.identifier ?? "en") -> Pass? {
        guard let zip = try? Zip(d, most: FolderPapers.most), let json = try? zip.part(name), json.count <= most else { return nil }
        let strings = [language, "en"].lazy.compactMap { try? zip.part("\($0).lproj/pass.strings") }.first
        return parse(json, words: strings.map(words) ?? [:])
    }

    /// The pairs of a `pass.strings` file, which is UTF-16 or UTF-8.
    static func words(_ d: Data) -> [String: String] {
        let utf16 = d.count > 1 && (d.first == 0xFF || d.first == 0xFE || d[d.startIndex + 1] == 0)
        guard let s = String(data: d.prefix(most), encoding: utf16 ? .utf16 : .utf8) else { return [:] }
        var out: [String: String] = [:]
        for m in s.matches(of: /"((?:[^"\\]|\\.)*)"\s*=\s*"((?:[^"\\]|\\.)*)"\s*;/) {
            out[String(m.1)] = String(m.2).replacing("\\n", with: " ").replacing("\\\"", with: "\"")
        }
        return out
    }

    static func parse(_ json: Data, words: [String: String] = [:]) -> Pass? {
        guard let o = (try? JSONSerialization.jsonObject(with: json)) as? [String: Any] else { return nil }
        func s(_ d: [String: Any]?, _ k: String) -> String {
            let v = d?[k].map { $0 as? String ?? ($0 as? NSNumber)?.stringValue ?? "" } ?? ""
            return Leg.clean(words[v] ?? v, 200)
        }
        let style = styles.first { o[$0] is [String: Any] } ?? ""
        let body = style.isEmpty ? nil : o[style] as? [String: Any]
        let fields = ["headerFields", "primaryFields", "secondaryFields", "auxiliaryFields"].flatMap { k in
            (body?[k] as? [[String: Any]] ?? []).map { (label: s($0, "label"), value: s($0, "value")) }
        }.filter { !$0.value.isEmpty }
        let codes = (o["barcodes"] as? [[String: Any]] ?? []) + [o["barcode"] as? [String: Any]].compactMap(\.self)
        let code = codes.first { formats.contains(s($0, "format")) }
        let description = s(o, "description")
        let encoding = (code?["messageEncoding"] as? String).flatMap { $0.isEmpty ? nil : $0 } ?? "iso-8859-1"
        return Pass(from: s(o, "organizationName"), title: description.isEmpty ? s(o, "logoText") : description, fields: fields, alt: code.map { s($0, "altText") } ?? "",
                    format: code.map { s($0, "format") } ?? "", message: code?["message"] as? String ?? "", style: style, messageEncoding: encoding)
    }

    /// The fields as plain text, for the terms reader when a pass comes alone or its mail left terms out.
    var text: String {
        ([from, title].filter { !$0.isBlank } + fields.map { f in [f.label, f.value].filter { !$0.isBlank }.joined(separator: ": ") }).joined(separator: "\n")
    }

    private static func charset(_ name: String) -> String.Encoding {
        let cf = CFStringConvertIANACharSetNameToEncoding(name as CFString)
        guard cf != kCFStringEncodingInvalidId else { return .isoLatin1 }
        return String.Encoding(rawValue: CFStringConvertEncodingToNSStringEncoding(cf))
    }

    /// The code that is scanned at the gate, black on white with sharp edges. Nil when the pass has none.
    func code() -> UIImage? {
        guard !message.isEmpty else { return nil }
        let bytes = message.data(using: Pass.charset(messageEncoding)) ?? message.data(using: .isoLatin1) ?? Data(message.utf8)
        let image: CIImage?
        switch format {
        case "PKBarcodeFormatQR": let f = CIFilter.qrCodeGenerator(); f.message = bytes; f.correctionLevel = "M"; image = f.outputImage
        case "PKBarcodeFormatPDF417": let f = CIFilter.pdf417BarcodeGenerator(); f.message = bytes; image = f.outputImage
        case "PKBarcodeFormatAztec": let f = CIFilter.aztecCodeGenerator(); f.message = bytes; image = f.outputImage
        case "PKBarcodeFormatCode128": let f = CIFilter.code128BarcodeGenerator(); f.message = bytes; f.quietSpace = 0; image = f.outputImage
        default: image = nil
        }
        guard let image, let cg = CIContext().createCGImage(image, from: image.extent) else { return nil }
        return UIImage(cgImage: cg)
    }
}
