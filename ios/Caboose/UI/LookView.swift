import AVFoundation
import SwiftUI

/// What the camera sees, as high as `height`. A tap makes it large or small.
struct LookPreview: View {
    let look: LookSession, height: CGFloat
    @Binding var large: Bool
    var body: some View {
        ZStack(alignment: .bottomLeading) {
            Button { withAnimation(.snappy(duration: 0.2)) { large.toggle() } } label: {
                Group {
                    if let c = look.eye as? LookCamera { CameraLayer(layer: c.layer) }
                    #if DEBUG
                    if let s = look.eye as? LookStill, let i = UIImage(data: s.picture) { Color.clear.overlay { Image(uiImage: i).resizable().scaledToFill() } }
                    #endif
                }
                .frame(width: height * 0.75, height: height).background(Ink.raised).clipShape(.rect(cornerRadius: 12)).contentShape(.rect)
                .overlay { RoundedRectangle(cornerRadius: 12).strokeBorder(Ink.edge, lineWidth: 2) }
            }
            .accessibilityLabel("Camera preview").accessibilityHint(large ? "Makes it small" : "Makes it large")
            Button { look.turn() } label: {
                Image(systemName: "arrow.triangle.2.circlepath.camera").font(.system(size: 15, weight: .semibold)).foregroundStyle(Ink.text).frame(width: 34, height: 34).background(Ink.coal, in: .circle)
                    .frame(width: 48, height: 48).contentShape(.rect)
            }
            .accessibilityLabel(look.front ? "Use rear camera" : "Use front camera")
        }
        .buttonStyle(.plain)
    }
}

private struct CameraLayer: UIViewRepresentable {
    let layer: AVCaptureVideoPreviewLayer
    final class Box: UIView {
        var held: CALayer? { didSet { if let held, held.superlayer !== layer { layer.addSublayer(held) } } }
        override func layoutSubviews() {
            super.layoutSubviews()
            CATransaction.begin(); CATransaction.setDisableActions(true); held?.frame = bounds; CATransaction.commit()
        }
    }
    func makeUIView(context: Context) -> Box { let v = Box(); v.isUserInteractionEnabled = false; v.held = layer; return v }
    func updateUIView(_ v: Box, context: Context) { if layer.superlayer !== v.layer { v.layer.addSublayer(layer); v.setNeedsLayout() } }
}

/// Under ON AIR, for as long as the camera is open. A lamp and words, so it does not depend on a colour.
struct LookLamp: View {
    let look: LookSession
    var body: some View {
        if look.state.lamp != .off {
            let sends = look.state.lamp == .sending
            HStack(spacing: 8) { Lamp(color: sends ? Ink.amber : Ink.red, pulse: sends); Stencil(sends ? "Camera sending" : "Camera on", sends ? Ink.amberText : Ink.text) }
                .accessibilityElement(children: .combine)
        }
    }
}

/// What the camera has to say, and the switch. In the largest text they scroll with the words.
struct LookWords: View {
    let look: LookSession
    var body: some View {
        VStack(spacing: 4) {
            if look.refused { CameraOff() }
            if let l = look.line { Text(l).voice(.small, Ink.soft) }
            if let r = look.state.ready { Text(r).voice(.small) }
            if look.state.camera {
                Toggle(isOn: Binding { look.state.each } set: { look.every($0) }) { Text("Send a picture each time I speak").voice(.small).multilineTextAlignment(.leading) }.tint(Ink.green).frame(minHeight: 48)
            }
        }
        .multilineTextAlignment(.center)
    }
}

struct LookButton: View {
    let look: LookSession
    var body: some View {
        Button(look.state.taken == nil ? "Look" : "Replace") { look.look() }.buttonStyle(OutlineButton()).disabled(!look.state.canLook).opacity(look.state.canLook ? 1 : 0.5)
            .accessibilityHint("A picture goes with your next words").sensoryFeedback(.impact(weight: .light), trigger: look.state.tapped)
    }
}

/// Before iOS asks for the camera the first time.
struct LookSheet: View {
    let look: LookSession
    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 16) {
                Display("Show Caboose what you see", 30)
                Text("The camera shows a preview on this iPhone. A picture goes to your server only when you tap Look, or each time you speak if you turn that on. The camera goes off when you leave Caboose.").voice(.body, Ink.soft)
                Button("Turn on camera") { Task { await look.accept() } }.buttonStyle(MainButton())
                Button("Not now") { look.decline() }.buttonStyle(OutlineButton())
            }
            .padding(.horizontal, 20).padding(.top, 28).padding(.bottom, 16)
        }
        .scrollBounceBehavior(.basedOnSize).scrollIndicatorsFlash(onAppear: true).background(Ink.ground).presentationDetents([.medium, .large]).presentationDragIndicator(.visible)
    }
}

/// iOS was told no, and asks only once.
struct CameraOff: View {
    @Environment(\.dynamicTypeSize) private var type
    var body: some View {
        let l = type.isAccessibilitySize ? AnyLayout(VStackLayout(alignment: .leading, spacing: 0)) : AnyLayout(HStackLayout(spacing: 12))
        l { Text("The camera is off for Caboose.").voice(.small, Ink.soft); OpenSettings().buttonStyle(WordButton()) }
    }
}
