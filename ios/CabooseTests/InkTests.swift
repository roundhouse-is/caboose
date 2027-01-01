import SwiftUI
import Testing
import UIKit
@testable import Caboose

/// Every colour that words are written in, on every ground they stand on.
struct InkTests {
    private func light(_ c: UIColor) -> Double {
        var r: CGFloat = 0, g: CGFloat = 0, b: CGFloat = 0, a: CGFloat = 0
        c.getRed(&r, green: &g, blue: &b, alpha: &a)
        func f(_ x: Double) -> Double { x <= 0.04045 ? x / 12.92 : pow((x + 0.055) / 1.055, 2.4) }
        return 0.2126 * f(r) + 0.7152 * f(g) + 0.0722 * f(b)
    }
    /// The contrast of two colours as WCAG 2 counts it.
    private func contrast(_ a: Color, _ b: Color, _ look: UITraitCollection) -> Double {
        let x = light(UIColor(a).resolvedColor(with: look)), y = light(UIColor(b).resolvedColor(with: look))
        return (max(x, y) + 0.05) / (min(x, y) + 0.05)
    }
    /// The lamp beside a folder's status line is a mark, so it is seen beside the words on every ground.
    @Test(arguments: [UIUserInterfaceStyle.light, .dark], [UIAccessibilityContrast.normal, .high]) func theReadLampIsSeenOnEveryGround(_ style: UIUserInterfaceStyle, _ more: UIAccessibilityContrast) {
        let look = UITraitCollection { $0.userInterfaceStyle = style; $0.accessibilityContrast = more }
        for (n, lamp) in ["amber": Ink.amber, "green": Ink.green, "blue": Ink.blue] {
            for (g, ground) in ["ground": Ink.ground, "surface": Ink.surface, "raised": Ink.raised] {
                #expect(contrast(lamp, ground, look) >= 3, "\(n) on \(g)")
            }
        }
    }
    @Test(arguments: [UIUserInterfaceStyle.light, .dark], [UIAccessibilityContrast.normal, .high]) func wordsCanBeRead(_ style: UIUserInterfaceStyle, _ more: UIAccessibilityContrast) {
        let look = UITraitCollection { $0.userInterfaceStyle = style; $0.accessibilityContrast = more }, least = more == .high ? 7.0 : 4.5
        let inks = ["text": Ink.text, "soft": Ink.soft, "faint": Ink.faint, "redText": Ink.redText, "amberText": Ink.amberText, "blueText": Ink.blueText], grounds = ["ground": Ink.ground, "surface": Ink.surface, "raised": Ink.raised]
        for (n, ink) in inks { for (g, ground) in grounds {
            let c = contrast(ink, ground, look)
            #expect(c >= least, "\(n) on \(g): \(c)")
        } }
        #expect(contrast(Ink.onRed, Ink.button, look) >= least && contrast(Ink.ground, Ink.text, look) >= least)
        for (g, ground) in grounds { #expect(contrast(Ink.edge, ground, look) >= 3, "edge on \(g)") }
        #expect(contrast(Ink.amber, Ink.amberFill, look) >= 3 && contrast(Ink.amber, Ink.ground, look) >= 3 && contrast(Ink.text, Ink.amberFill, look) >= least)
        #expect(contrast(Ink.green, Ink.greenFill, look) >= 3 && contrast(Ink.text, Ink.greenFill, look) >= least)
        #expect(contrast(Ink.blue, Ink.blueFill, look) >= 3 && contrast(Ink.blue, Ink.ground, look) >= 3 && contrast(Ink.text, Ink.blueFill, look) >= least)
        // Lines that only divide have to be seen too when somebody asks for it.
        if more == .high { #expect(contrast(Ink.line, Ink.ground, look) >= 3 && contrast(Ink.line, Ink.surface, look) >= 3) }
    }
    /// A chip at rest, copied and held: its words and its outline, see docs/design/tap-to-copy.md.
    @Test(arguments: [UIUserInterfaceStyle.light, .dark], [UIAccessibilityContrast.normal, .high]) func chipsCanBeRead(_ style: UIUserInterfaceStyle, _ more: UIAccessibilityContrast) {
        let look = UITraitCollection { $0.userInterfaceStyle = style; $0.accessibilityContrast = more }, least = more == .high ? 7.0 : 4.5
        for (n, fill, edge) in [("rest", Ink.raised, Ink.edge), ("copied", Ink.greenFill, Ink.green), ("held", Ink.redFill, Ink.red)] {
            #expect(contrast(Ink.text, fill, look) >= least, "\(n) words")
            #expect(contrast(edge, fill, look) >= 3, "\(n) outline")
        }
        for (g, ground) in ["ground": Ink.ground, "surface": Ink.surface] { #expect(contrast(Ink.edge, ground, look) >= 3, "outline on \(g)") }
        #expect(contrast(Ink.ground, Ink.text, look) >= least, "the copied note")
    }
}
