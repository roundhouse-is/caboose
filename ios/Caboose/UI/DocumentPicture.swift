import SwiftUI

/// A picture of the chat in a document, or the place of one that is on the web. That one is not loaded by itself: its site would learn who
/// reads this, and when.
struct DocumentPicture: View {
    let alt: String, src: String, store: Store
    /// Loads a picture from the web and says what went wrong. Nil while the text cannot be changed.
    let load: ((String) async -> String?)?
    var body: some View {
        let file = DocPictures.name(String(src.dropFirst(DocPictures.scheme.count)))
        VStack(alignment: .leading, spacing: 6) {
            if src.hasPrefix(DocPictures.scheme), FileManager.default.fileExists(atPath: store.media.appending(path: file).path) {
                PictureView(store: store, file: file, label: alt.isEmpty ? "Picture" : alt).frame(maxHeight: 420)
            } else { Place(src: src, load: load) }
            // The picture has said it.
            if !alt.isEmpty { Text(alt).voice(.small, Ink.soft).accessibilityHidden(src.hasPrefix(DocPictures.scheme)) }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }

    /// Its whole address is there for those who want to read it.
    private struct Place: View {
        let src: String, load: ((String) async -> String?)?
        @State private var whole = false
        @State private var busy = false
        @State private var fault = ""
        var body: some View {
            let web = src.hasPrefix("http"), host = web ? URL(string: src)?.host() : nil
            VStack(alignment: .leading, spacing: 8) {
                Text(host.map { "Picture from \($0.hasPrefix("www.") ? String($0.dropFirst(4)) : $0), not loaded" } ?? (web ? "This picture cannot be loaded" : "This picture is not on this phone")).voice(.small, Ink.soft)
                if whole { Text(src).voice(.mono).textSelection(.enabled) }
                if !fault.isEmpty { Text(fault).voice(.small) }
                if host != nil {
                    Wrap(gap: 28) {
                        if let load { Button(busy ? "Loading" : "Show") { show(load) }.buttonStyle(WordButton()) }
                        Button(whole ? "Hide address" : "Address") { whole.toggle() }.buttonStyle(WordButton())
                    }
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading).padding(14).card(Ink.edge)
        }
        private func show(_ load: @escaping (String) async -> String?) {
            guard !busy else { return }
            busy = true; fault = ""
            Task {
                fault = await load(src) ?? ""; busy = false
                if !fault.isEmpty { AccessibilityNotification.Announcement(fault).post() }
            }
        }
    }
}
