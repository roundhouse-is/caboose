import QuickLook
import SwiftUI

extension View {
    /// Opens the paper that `paper` is set to, from the phone alone: a PDF or a picture in the viewer of iOS, under its own name, and a pass with
    /// its code to scan. A paper without a file shows what was read in it, by `words`.
    func paperOpen(_ paper: Binding<FolderMail?>, words: @escaping (FolderMail) -> Void) -> some View { modifier(PaperOpen(paper: paper, words: words)) }
}

private struct PaperOpen: ViewModifier {
    @Binding var paper: FolderMail?
    let words: (FolderMail) -> Void
    @Environment(AppModel.self) private var app
    @State private var looks: URL?
    @State private var pass: Shown?
    struct Shown: Identifiable { let id = UUID(), pass: Pass?, name: String }

    func body(content: Content) -> some View {
        content
            .quickLookPreview($looks)
            .sheet(item: $pass) { PassView(pass: $0.pass, name: $0.name) }
            .onChange(of: paper?.id) { if let p = paper { paper = nil; show(p) } }
    }
    private func show(_ p: FolderMail) {
        guard let f = p.file else { return words(p) }
        let url = FolderFiles.url(app.store, f)
        if f.kind == PaperFile.pass { pass = Shown(pass: (try? Data(contentsOf: url)).flatMap { Pass.of($0) }, name: p.subject); return }
        let folder = URL.temporaryDirectory.appending(path: "papers"), name = (p.subject as NSString).pathExtension.lowercased() == f.end ? p.subject : "\(p.subject).\(f.end)"
        let to = folder.appending(path: DocExport.fileName((name as NSString).deletingPathExtension) + ".\(f.end)")
        try? FileManager.default.removeItem(at: folder)
        try? FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        looks = (try? FileManager.default.copyItem(at: url, to: to)) == nil ? nil : to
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
            .grounded().navigationTitle(name.isBlank ? "Pass" : name).toolbarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .cancellationAction) { Button("Close", systemImage: "xmark") { dismiss() }.tint(Ink.text) } }
        }
        .onAppear { guard pass?.code() != nil, let s = screen else { return }; was = s.brightness; s.brightness = 1 }
        .onDisappear { if let was { screen?.brightness = was } }
    }
    private var screen: UIScreen? { (UIApplication.shared.connectedScenes.first { $0.activationState == .foregroundActive } as? UIWindowScene)?.screen }
}
