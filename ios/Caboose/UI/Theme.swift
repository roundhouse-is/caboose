import CoreText
import SwiftUI
import UIKit

/// Coal and paper, with the values of design/tokens.json. Text has 4.5 to 1 on every ground of the app, and what marks something to tap 3 to 1.
/// With Increase Contrast text has 7 to 1, and every line can be seen. `InkTests` measures all of it.
/// Not bound to the main actor: SwiftUI asks for a colour on its own render thread too.
nonisolated enum Ink {
    static let ground = pair(0x141412, 0xF6F3EA), surface = pair(0x1C1C19, 0xFFFBF2), raised = pair(0x272723, 0xECE8DB), line = pair(0x36362F, 0xDEDACB, 0x8B8B7F, 0x7A7A6E)
    /// Round what can be tapped: a button, a chip, a field. `line` only divides.
    static let edge = pair(0x7C7C71, 0x7F7F73, 0x9A9A8D, 0x5F5F55)
    static let text = pair(0xF6F3EA, 0x141412), soft = pair(0xD6D3C4, 0x57574E, 0xE8E5D8, 0x3A3A33), faint = pair(0x9C9C90, 0x606056, 0xB9B7A9, 0x45453D)
    /// `red` is the colour of the mark and of lamps. What carries words or a sign is filled with `button`.
    static let red = pair(0xE23A22, 0xE23A22), button = pair(0xD6341D, 0xD6341D, 0x9A2010, 0x9A2010), redText = pair(0xFF6A54, 0xB82914, 0xFF9583, 0x8A1C0A), onRed = pair(0xFFFBF2, 0xFFFBF2)
    static let amber = pair(0xF5B21B, 0xA66C00), amberFill = pair(0x382D13, 0xF6E9C9), amberText = pair(0xF5B21B, 0x805300, 0xF5B21B, 0x583900), green = pair(0x3DBE7F, 0x166E47, 0x5FD69A, 0x0D4A2E), greenFill = pair(0x1A2C21, 0xD7E1D4)
    static let blue = pair(0x5CA8FF, 0x1B5E9E, 0x8CC2FF, 0x12416E), blueFill = pair(0x16263A, 0xDCE8F5), blueText = pair(0x5CA8FF, 0x18538C, 0x8CC2FF, 0x0F3861)
    static let redFill = pair(0x311914, 0xF3D9CE)
    static let coal = pair(0x0C0C0A, 0x0C0C0A)

    /// The last two are for Increase Contrast.
    private static func pair(_ dark: UInt32, _ light: UInt32, _ darkMore: UInt32? = nil, _ lightMore: UInt32? = nil) -> Color {
        Color(UIColor { t in
            let more = t.accessibilityContrast == .high
            return t.userInterfaceStyle == .dark ? tone(more ? darkMore ?? dark : dark) : tone(more ? lightMore ?? light : light)
        })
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
    private static var made: [String: CTFont] = [:]
    private static func axis(_ tag: String) -> NSNumber { NSNumber(value: tag.utf8.reduce(UInt32(0)) { $0 << 8 | UInt32($1) }) }

    static func text(_ size: CGFloat, _ weight: Int = 400, width: Int = 100, slant: Bool = false) -> Font {
        make("a", archivo, size, [axis("wght"): weight, axis("wdth"): width], slant).map { Font($0) } ?? .system(size: size, weight: weight > 500 ? .bold : .regular)
    }
    static func mono(_ size: CGFloat, _ weight: Int = 400) -> Font {
        make("m", mono, size, [axis("wght"): weight], false).map { Font($0) } ?? .system(size: size, design: .monospaced)
    }
    /// The plain voice for a text view of the system.
    static func words(_ size: CGFloat) -> UIFont {
        make("a", archivo, size, [axis("wght"): 400, axis("wdth"): 100], false) ?? .systemFont(ofSize: size)
    }
    /// Words to measure, in the letters of `text` or `mono`.
    static func ruled(_ words: String, _ size: CGFloat, _ weight: Int = 400, slant: Bool = false, mono m: Bool = false) -> NSAttributedString {
        let f = m ? make("m", mono, size, [axis("wght"): 400], false) : make("a", archivo, size, [axis("wght"): weight, axis("wdth"): 100], slant)
        return NSAttributedString(string: words, attributes: [.font: f as UIFont? ?? .systemFont(ofSize: size, weight: weight > 500 ? .bold : .regular)])
    }
    /// Cap height of Archivo at the given point size and weight.
    static func capHeight(_ size: CGFloat, _ weight: Int = 700) -> CGFloat {
        make("a", archivo, size, [axis("wght"): weight, axis("wdth"): 100], false).map { CTFontGetCapHeight($0) }
            ?? UIFont.systemFont(ofSize: size, weight: weight > 500 ? .bold : .regular).capHeight
    }
    private static func make(_ kind: String, _ base: CTFontDescriptor?, _ size: CGFloat, _ axes: [NSNumber: Int], _ slant: Bool) -> CTFont? {
        guard let base else { return nil }
        let id = "\(kind)\(size)\(axes.values.sorted())\(slant)"
        if let f = made[id] { return f }
        let d = CTFontDescriptorCreateCopyWithAttributes(base, [kCTFontVariationAttribute: axes] as CFDictionary)
        // Archivo comes without an italic, so it is leaned over.
        var lean = CGAffineTransform(a: 1, b: 0, c: slant ? 0.2 : 0, d: 1, tx: 0, ty: 0)
        let f = CTFontCreateWithFontDescriptor(d, size, &lean)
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

extension View {
    /// A screen on paper or coal whose bars are just as solid, down to what is behind the keyboard. Nothing that scrolls shows through behind a title.
    /// Over a `box` at the foot there is no ground here: the box brings its own, see `boxGround`.
    func grounded(over box: Bool = false) -> some View { ground(under: .all, shows: !box) }
    /// The same, but the ground under the keyboard does not cover the strip of the home indicator, so what scrolls runs to the bottom of the screen.
    func groundedFlush() -> some View { ground(under: .keyboard) }
    /// A plain list of rows on the surface colour: where the rows end the page goes on in the same colour, with no band under them.
    func surfaced() -> some View { ground(under: .keyboard, color: Ink.surface) }
    private func ground(under region: SafeAreaRegions, color: Color = Ink.ground, shows: Bool = true) -> some View {
        safeAreaInset(edge: .bottom, spacing: 0) { Color.clear.frame(height: 0).background { if shows { color.ignoresSafeArea(region, edges: .bottom) } } }
            .background(color).toolbarBackground(Ink.ground, for: .navigationBar, .bottomBar).toolbarBackgroundVisibility(.visible, for: .navigationBar)
    }
}

/// What stands in an empty field. The system makes it smaller until it fits into one line, so in large text it is a shorter word.
func prompt(_ long: String, _ short: String, _ type: DynamicTypeSize) -> Text { Text(type.isAccessibilitySize ? short : long).foregroundStyle(Ink.soft) }

/// Solid grounds for the navigation bars, so scrolled text never shows through behind them.
enum AppChrome {
    static func solidBars() {
        let ground = UIColor(Ink.ground)
        let bar = UINavigationBarAppearance()
        bar.configureWithOpaqueBackground()
        bar.backgroundColor = ground
        bar.shadowColor = .clear
        UINavigationBar.appearance().standardAppearance = bar
        UINavigationBar.appearance().compactAppearance = bar
        UINavigationBar.appearance().scrollEdgeAppearance = bar
        UINavigationBar.appearance().compactScrollEdgeAppearance = bar
        UINavigationBar.appearance().isTranslucent = false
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

/// Section header for a plain list on a solid ground so scrolled rows never show through.
struct PlainSectionHeader: View {
    let title: String
    init(_ title: String) { self.title = title }
    var body: some View {
        Stencil(title)
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(.horizontal, 16)
            .padding(.top, 12)
            .padding(.bottom, 6)
            .background(Ink.ground)
            .listRowInsets(EdgeInsets())
            .listRowBackground(Ink.ground)
            .accessibilityAddTraits(.isHeader)
    }
}
