import CoreText
import SwiftUI
import UIKit

/// Coal and paper. The values are those of design/tokens.json, with the light text and lamp tones the Android app uses for contrast.
/// Not bound to the main actor: SwiftUI asks for a colour on its own render thread too.
nonisolated enum Ink {
    static let ground = pair(0x141412, 0xF6F3EA), surface = pair(0x1C1C19, 0xFFFBF2), raised = pair(0x272723, 0xECE8DB), line = pair(0x36362F, 0xDEDACB)
    static let text = pair(0xF6F3EA, 0x141412), soft = pair(0xB9B7A9, 0x57574E), faint = pair(0x8B8B7F, 0x6B6B60)
    static let red = pair(0xE23A22, 0xE23A22), redText = pair(0xFF5A42, 0xC42D17), onRed = pair(0xFFFBF2, 0xFFFBF2)
    static let amber = pair(0xF5B21B, 0xF5B21B), amberText = pair(0xF5B21B, 0x8A5A00), green = pair(0x3DBE7F, 0x17724A)
    static let coal = pair(0x0C0C0A, 0x0C0C0A)

    private static func pair(_ dark: UInt32, _ light: UInt32) -> Color {
        Color(UIColor { $0.userInterfaceStyle == .dark ? tone(dark) : tone(light) })
    }
    private static func tone(_ v: UInt32) -> UIColor {
        UIColor(red: Double(v >> 16 & 0xFF) / 255, green: Double(v >> 8 & 0xFF) / 255, blue: Double(v & 0xFF) / 255, alpha: 1)
    }
}

/// Archivo and JetBrains Mono at any weight and width, from the variable fonts in the bundle.
enum Face {
    private static func load(_ name: String) -> CTFontDescriptor? {
        guard let u = Bundle.main.url(forResource: name, withExtension: "ttf") else { return nil }
        return (CTFontManagerCreateFontDescriptorsFromURL(u as CFURL) as? [CTFontDescriptor])?.first
    }
    private static let archivo = load("archivo"), mono = load("jbmono")
    private static var made: [String: Font] = [:]
    private static func axis(_ tag: String) -> NSNumber { NSNumber(value: tag.utf8.reduce(UInt32(0)) { $0 << 8 | UInt32($1) }) }

    static func text(_ size: CGFloat, _ weight: Int = 400, width: Int = 100, slant: Bool = false) -> Font {
        make("a", archivo, size, [axis("wght"): weight, axis("wdth"): width], slant, .system(size: size, weight: weight > 500 ? .bold : .regular))
    }
    static func mono(_ size: CGFloat, _ weight: Int = 400) -> Font {
        make("m", mono, size, [axis("wght"): weight], false, .system(size: size, design: .monospaced))
    }
    private static func make(_ kind: String, _ base: CTFontDescriptor?, _ size: CGFloat, _ axes: [NSNumber: Int], _ slant: Bool, _ other: Font) -> Font {
        guard let base else { return other }
        let id = "\(kind)\(size)\(axes.values.sorted())\(slant)"
        if let f = made[id] { return f }
        let d = CTFontDescriptorCreateCopyWithAttributes(base, [kCTFontVariationAttribute: axes] as CFDictionary)
        // Archivo comes without an italic, so it is leaned over.
        var lean = CGAffineTransform(a: 1, b: 0, c: slant ? 0.2 : 0, d: 1, tx: 0, ty: 0)
        let f = Font(CTFontCreateWithFontDescriptor(d, size, &lean))
        made[id] = f
        return f
    }
}

/// The voices of the app. All of them grow with Dynamic Type.
enum Voice: Equatable {
    case display(CGFloat), lead, title, body, strong, small, smallStrong, label, mono, monoSmall
    var size: CGFloat { switch self { case .display(let s): s; case .lead, .title: 20; case .body, .strong: 17; case .small, .smallStrong: 15; case .label: 12; case .mono: 15; case .monoSmall: 12 } }
    var style: Font.TextStyle { switch self { case .display: .largeTitle; case .lead, .title: .title3; case .body, .strong: .body; case .small, .smallStrong: .subheadline; case .label, .monoSmall: .caption; case .mono: .callout } }
    func font(_ size: CGFloat) -> Font {
        switch self {
        case .display: Face.text(size, 900, width: 68)
        case .title, .strong, .smallStrong: Face.text(size, 700)
        case .lead, .body, .small: Face.text(size)
        case .label: Face.text(size, 800)
        case .mono, .monoSmall: Face.mono(size)
        }
    }
}

private struct Voiced: ViewModifier {
    let voice: Voice
    @ScaledMetric private var size: CGFloat
    init(_ v: Voice) { voice = v; _size = ScaledMetric(wrappedValue: v.size, relativeTo: v.style) }
    func body(content: Content) -> some View { content.font(voice.font(size)) }
}

extension View {
    func voice(_ v: Voice, _ color: Color = Ink.text) -> some View { modifier(Voiced(v)).foregroundStyle(color) }
    /// 44pt is the smallest thing iOS asks a finger to hit.
    func target() -> some View { frame(minWidth: 44, minHeight: 44).contentShape(.rect) }
    func card(_ edge: Color = Ink.line, fill: Color = Ink.surface) -> some View {
        background(fill, in: .rect(cornerRadius: 14)).overlay { RoundedRectangle(cornerRadius: 14).strokeBorder(edge, lineWidth: 2) }
    }
}

/// Screen titles: condensed, heavy, in capitals. VoiceOver reads the words as they were written.
struct Display: View {
    let text: String, size: CGFloat
    var color = Ink.text
    init(_ text: String, _ size: CGFloat, color: Color = Ink.text) { self.text = text; self.size = size; self.color = color }
    var body: some View { Text(text.uppercased()).voice(.display(size), color).lineSpacing(-4).accessibilityLabel(text).accessibilityAddTraits(.isHeader) }
}

struct Stencil: View {
    let text: String
    var color = Ink.faint
    init(_ text: String, _ color: Color = Ink.faint) { self.text = text; self.color = color }
    var body: some View { Text(text.uppercased()).voice(.label, color).kerning(1.2).accessibilityLabel(text) }
}
