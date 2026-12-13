import SwiftUI

/// The arch of the headhouse: the mark of the app and the way into Live.
nonisolated struct Arch: Shape {
    func path(in r: CGRect) -> Path {
        let foot = r.width * 0.06, round = r.width / 2
        var p = Path()
        p.move(to: CGPoint(x: r.minX + foot, y: r.maxY))
        p.addQuadCurve(to: CGPoint(x: r.minX, y: r.maxY - foot), control: CGPoint(x: r.minX, y: r.maxY))
        p.addLine(to: CGPoint(x: r.minX, y: r.minY + round))
        p.addArc(center: CGPoint(x: r.midX, y: r.minY + round), radius: round, startAngle: .degrees(180), endAngle: .degrees(0), clockwise: false)
        p.addLine(to: CGPoint(x: r.maxX, y: r.maxY - foot))
        p.addQuadCurve(to: CGPoint(x: r.maxX - foot, y: r.maxY), control: CGPoint(x: r.maxX, y: r.maxY))
        p.closeSubpath()
        return p
    }
}

struct ArchMark: View {
    let width: CGFloat
    var body: some View {
        Arch().fill(Ink.red).frame(width: width, height: width * 1.19)
            .overlay(alignment: .bottom) {
                VStack(spacing: width * 0.09) { ForEach(0..<2, id: \.self) { _ in Rectangle().fill(Ink.onRed).frame(width: width * 0.31, height: width * 0.09) } }.padding(.bottom, width * 0.2)
            }
            .accessibilityHidden(true)
    }
}

struct Lamp: View {
    let color: Color
    var pulse = false
    var size: CGFloat = 9
    @Environment(\.accessibilityReduceMotion) private var still
    var body: some View {
        // Driven by the clock and not by an animation that repeats, which outlives the view and keeps the app from being idle.
        TimelineView(.animation(minimumInterval: 1 / 20, paused: !pulse || still)) { t in
            Circle().fill(color).frame(width: size, height: size).opacity(pulse && !still ? 0.68 + 0.32 * cos(t.date.timeIntervalSinceReferenceDate * .pi / 0.7) : 1)
        }
        .accessibilityHidden(true)
    }
}

struct Rule: View {
    var heavy = false
    var body: some View { Rectangle().fill(heavy ? Ink.text : Ink.line).frame(height: heavy ? 2 : 1).accessibilityHidden(true) }
}

struct MainButton: ButtonStyle {
    @Environment(\.isEnabled) private var on
    func makeBody(configuration: Configuration) -> some View {
        configuration.label.voice(.strong, on ? Ink.onRed : Ink.faint).multilineTextAlignment(.center).padding(.horizontal, 20).padding(.vertical, 12)
            .frame(maxWidth: .infinity, minHeight: 50).background(on ? Ink.red : Ink.raised, in: .rect(cornerRadius: 25, style: .circular)).opacity(configuration.isPressed ? 0.8 : 1)
    }
}
struct OutlineButton: ButtonStyle {
    func makeBody(configuration: Configuration) -> some View {
        configuration.label.voice(.strong).multilineTextAlignment(.center).padding(.horizontal, 20).padding(.vertical, 12)
            .frame(maxWidth: .infinity, minHeight: 50).overlay { RoundedRectangle(cornerRadius: 25, style: .circular).strokeBorder(Ink.text, lineWidth: 2) }
            .contentShape(.rect(cornerRadius: 25, style: .circular)).opacity(configuration.isPressed ? 0.6 : 1)
    }
}
/// A quiet action in words.
struct WordButton: ButtonStyle {
    var color = Ink.redText
    func makeBody(configuration: Configuration) -> some View {
        configuration.label.voice(.smallStrong, color).target().opacity(configuration.isPressed ? 0.6 : 1)
    }
}

struct Chip: View {
    let text: String
    var icon: String?
    var lamp: Color?
    let on: Bool
    let action: () -> Void
    var body: some View {
        Button(action: action) {
            HStack(spacing: 6) {
                if let lamp { Lamp(color: lamp) }
                if let icon { Image(systemName: icon).imageScale(.small) }
                Text(text).multilineTextAlignment(.leading)
            }
            .voice(.smallStrong, on ? Ink.ground : Ink.text).padding(.horizontal, 14).padding(.vertical, 6).frame(minHeight: 36)
            .background(on ? Ink.text : .clear, in: .rect(cornerRadius: 18, style: .circular)).overlay { RoundedRectangle(cornerRadius: 18, style: .circular).strokeBorder(on ? Ink.text : Ink.line, lineWidth: 2) }
            .padding(.vertical, 4).contentShape(.rect)
        }
        .buttonStyle(.plain).accessibilityAddTraits(on ? .isSelected : [])
    }
}

/// Rows of chips that wrap, for any text size.
nonisolated struct Wrap: Layout {
    var gap: CGFloat = 8
    private func rows(_ width: CGFloat, _ views: Subviews) -> [(CGRect)] {
        var x = 0.0, y = 0.0, high = 0.0
        return views.map { v in
            let s = v.sizeThatFits(ProposedViewSize(width: width, height: nil))
            if x > 0, x + s.width > width { x = 0; y += high; high = 0 }
            defer { x += s.width + gap; high = max(high, s.height) }
            return CGRect(x: x, y: y, width: min(s.width, width), height: s.height)
        }
    }
    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        let r = rows(proposal.width ?? .infinity, subviews)
        return CGSize(width: proposal.width ?? r.map(\.maxX).max() ?? 0, height: r.map(\.maxY).max() ?? 0)
    }
    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        for (v, r) in zip(subviews, rows(bounds.width, subviews)) {
            v.place(at: CGPoint(x: bounds.minX + r.minX, y: bounds.minY + r.minY), proposal: ProposedViewSize(width: r.width, height: r.height))
        }
    }
}

/// Side by side, or under each other when the text is too large for it.
struct Pair<Content: View>: View {
    @Environment(\.dynamicTypeSize) private var type
    @ViewBuilder let content: Content
    var body: some View {
        let l = type.isAccessibilitySize ? AnyLayout(VStackLayout(spacing: 8)) : AnyLayout(HStackLayout(spacing: 8))
        l { content }
    }
}

struct PictureView: View {
    let store: Store, file: String
    var label: String
    var most: CGFloat = 1200
    @State private var image: UIImage?
    @State private var missing = false
    var body: some View {
        Group {
            if let image { Image(uiImage: image).resizable().scaledToFit() } else {
                Ink.raised.aspectRatio(1, contentMode: .fit).overlay { if missing { Text("This picture is gone.").voice(.small, Ink.soft) } }
            }
        }
        .clipShape(.rect(cornerRadius: 14))
        .accessibilityElement().accessibilityLabel(label).accessibilityAddTraits(.isImage)
        .task(id: file) {
            let url = store.media.appending(path: file)
            image = await Pictures.load(url, most: most)
            missing = image == nil
        }
    }
}

nonisolated enum Pictures {
    /// A picture no larger than the screen needs, read away from the main thread.
    @concurrent static func load(_ url: URL, most: CGFloat) async -> UIImage? {
        (try? Data(contentsOf: url)).flatMap { small($0, most) }
    }
    static func small(_ data: Data, _ most: CGFloat) -> UIImage? {
        guard let s = CGImageSourceCreateWithData(data as CFData, nil) else { return nil }
        let o: [CFString: Any] = [kCGImageSourceCreateThumbnailFromImageAlways: true, kCGImageSourceThumbnailMaxPixelSize: most, kCGImageSourceCreateThumbnailWithTransform: true]
        return CGImageSourceCreateThumbnailAtIndex(s, 0, o as CFDictionary).map { UIImage(cgImage: $0) }
    }
    /// What is sent and kept of a photo: small enough for a request, and without the place it was taken at.
    @concurrent static func photo(_ data: Data) async -> Data? { small(data, 1536)?.jpegData(compressionQuality: 0.85) }
}
