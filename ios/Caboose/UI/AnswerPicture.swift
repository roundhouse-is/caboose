import SwiftUI

/// A picture from a page that the phone kept, under the paragraph that uses it.
struct AnswerPicture: View {
    let alt: String, src: String
    @State private var open = false

    var body: some View {
        if let kept = PageReading.picture(src), let image = UIImage(data: kept.jpeg) {
            card(kept, image)
        } else {
            Text(Markdown.said(alt, src)).voice(.body)
        }
    }

    private func kind(_ kept: KeptPicture) -> String {
        kept.kind.isEmpty ? "Picture" : String(kept.kind.prefix(1)).uppercased() + String(kept.kind.dropFirst())
    }
    private func words(_ kept: KeptPicture) -> String {
        if !kept.say.isEmpty { return kept.say }
        if !kept.detail.isEmpty { return kept.detail }
        return alt
    }

    @ViewBuilder private func card(_ kept: KeptPicture, _ image: UIImage) -> some View {
        let k = kind(kept)
        let label = k + " from " + kept.host + ", described by your server: " + words(kept)
        VStack(alignment: .leading, spacing: 0) {
            picture(image)
            Text(k + " from " + kept.host + " · described by your server")
                .voice(.small, Ink.soft)
                .fixedSize(horizontal: false, vertical: true)
                .padding(.horizontal, 12).padding(.vertical, 10)
                .frame(maxWidth: .infinity, alignment: .leading)
        }
        .background(Ink.surface)
        .clipShape(RoundedRectangle(cornerRadius: 14))
        .overlay(RoundedRectangle(cornerRadius: 14).strokeBorder(Ink.line, lineWidth: 2))
        .contentShape(Rectangle())
        .onTapGesture { open = true }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(label)
        .accessibilityAddTraits(.isButton)
        .accessibilityHint("Opens the picture")
        .sheetUnderLock(isPresented: $open) { whole(image, label) }
    }

    private func picture(_ image: UIImage) -> some View {
        Image(uiImage: image).resizable().scaledToFit()
            .frame(maxWidth: .infinity)
            .padding(10)
            .overlay(RoundedRectangle(cornerRadius: 8).strokeBorder(Ink.line, lineWidth: 2))
            .padding(6)
    }

    private func whole(_ image: UIImage, _ label: String) -> some View {
        ZStack {
            Color.black.ignoresSafeArea()
            Image(uiImage: image).resizable().scaledToFit().accessibilityLabel(label)
        }
        .onTapGesture { open = false }
    }
}
