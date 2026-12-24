import QuickLook
import SwiftUI

extension View {
    /// Opens the paper that `paper` is set to, from the phone alone: a PDF or a picture in the viewer of iOS, under its own name, and a pass with
    /// its code to scan. A paper without a file shows what was read in it, by `words`.
    /// A `covered` or private paper, or one of a page under the lock, asks for the lock first and closes when it shuts.
    func paperOpen(_ paper: Binding<FolderMail?>, covered: @escaping (FolderMail) -> Bool = { _ in false }, words: @escaping (FolderMail) -> Void) -> some View { modifier(PaperOpen(paper: paper, covered: covered, words: words)) }
}

private struct PaperOpen: ViewModifier {
    @Binding var paper: FolderMail?
    let covered: (FolderMail) -> Bool
    let words: (FolderMail) -> Void
    @Environment(AppModel.self) private var app
    @Environment(\.underLock) private var above
    /// The paper that was opened last is covered itself, on a page that need not be.
    @State private var own = false
    @State private var looks: URL?
    @State private var pass: Shown?
    struct Shown: Identifiable { let id = UUID(), pass: Pass?, name: String }

    func body(content: Content) -> some View {
        content
            .looksUnderLock($looks, covered: own)
            .sheetUnderLock(item: $pass, covered: { _ in own }, when: .closes) { PassView(pass: $0.pass, name: $0.name) }
            .onChange(of: paper?.id) { if let p = paper { paper = nil; show(p) } }
    }
    private func show(_ p: FolderMail) {
        own = covered(p) || app.store.privates.asks(p)
        guard own || above, app.lock.isShut else { return open(p) }
        Task { if await app.lock.unlock(reason: above ? HealthWords.lockReason : PrivacyWords.unlock) { open(p) } }
    }
    private func open(_ p: FolderMail) {
        guard let f = p.file else { return words(p) }
        if f.kind == PaperFile.pass { pass = Shown(pass: (try? Data(contentsOf: FolderFiles.url(app.store, f))).flatMap { Pass.of($0) }, name: p.subject); return }
        looks = PaperCopy.named(app.store, p, f)
    }
}

/// A pass over the screen. The code is black on white in both looks, with the screen at its brightest while it is shown, so that a scanner
/// reads it. Nothing in the pass is followed.
private struct PassView: View {
    let pass: Pass?, name: String
    @Environment(\.dismiss) private var dismiss
    @State private var was: CGFloat?
    var body: some View {
        NavigationStack {
            ScrollView {
                PassBody(pass: pass)
            }
            .grounded().navigationTitle(name.isBlank ? "Pass" : name).toolbarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .cancellationAction) { Button("Close", systemImage: "xmark") { dismiss() }.tint(Ink.text) } }
        }
        .onAppear { guard pass?.code() != nil, let s = screen else { return }; was = s.brightness; s.brightness = 1 }
        .onDisappear { if let was { screen?.brightness = was } }
    }
    private var screen: UIScreen? { (UIApplication.shared.connectedScenes.first { $0.activationState == .foregroundActive } as? UIWindowScene)?.screen }
}

/// What a pass says, with its code to scan.
struct PassBody: View {
    let pass: Pass?
    var body: some View {
        VStack(alignment: .leading, spacing: 16) {
            if let pass {
                VStack(alignment: .leading, spacing: 2) { Text(pass.from).voice(.small, Ink.soft); Text(pass.title).voice(.strong) }
                if let code = pass.code() {
                    VStack(spacing: 8) {
                        Image(uiImage: code).interpolation(.none).resizable()
                            .aspectRatio(code.size.height < 2 ? nil : code.size.width / code.size.height, contentMode: .fit)
                            .frame(height: code.size.height < 2 ? 110 : nil).frame(maxWidth: .infinity)
                            .accessibilityLabel("The code to scan")
                        if !pass.alt.isEmpty { Text(pass.alt).voice(.body, .black).multilineTextAlignment(.center) }
                    }
                    .padding(24).frame(maxWidth: .infinity).background(.white, in: .rect(cornerRadius: 12))
                } else { Text("This pass has no code to scan.").voice(.body) }
                if !pass.fields.isEmpty {
                    VStack(alignment: .leading, spacing: 0) {
                        ForEach(Array(pass.fields.enumerated()), id: \.offset) { i, f in
                            if i > 0 { Rule() }
                            VStack(alignment: .leading, spacing: 2) {
                                if !f.label.isEmpty { Text(f.label).voice(.small, Ink.soft) }
                                Text(f.value).voice(.strong)
                            }
                            .padding(.horizontal, 14).padding(.vertical, 10).frame(maxWidth: .infinity, alignment: .leading).accessibilityElement(children: .combine)
                        }
                    }
                    .card(Ink.edge)
                }
            } else { Text("This file cannot be shown here.").voice(.body) }
        }
        .padding(20).frame(maxWidth: .infinity, alignment: .leading)
    }
}
