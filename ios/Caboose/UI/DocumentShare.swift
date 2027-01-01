import SwiftUI
import UniformTypeIdentifiers

/// Takes the version that is read out of the app: what it should be, then where it goes. Saving asks for the place.
struct DocumentShare: View {
    let name: String, kind: DocKind, text: String, store: Store
    var residue: TemporaryResidueState? = nil
    @Environment(\.dismiss) private var dismiss
    @State private var form = DocForm.pdf
    @State private var file: DocFile?
    @State private var fault = ""
    @State private var saves = false
    @State private var saved = false
    @State private var ownResidue = TemporaryResidueState()
    @State private var pendingShare: IdentifiableShareURL?

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 16) {
                    let all = DocForm.of(kind)
                    VStack(spacing: 0) {
                        ForEach(all) { f in
                            if f != all[0] { Rule() }
                            Button { form = f } label: { ChoiceLine(choice: Choice(label: f.label, detail: f.line, on: f == form)) }.buttonStyle(.plain).accessibilityAddTraits(f == form ? .isSelected : [])
                        }
                    }
                    .card(Ink.edge)
                    if !fault.isEmpty { NoteCard(color: Ink.red, title: fault) } else if saved { HStack(spacing: 8) { Lamp(color: Ink.green); Text("Saved").voice(.small) } }
                }
                .padding(20)
            }
            .grounded().navigationTitle("Share or save").toolbarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .cancellationAction) { Button("Close", systemImage: "xmark") { dismiss() }.tint(Ink.text) } }
            .safeAreaInset(edge: .bottom, spacing: 0) {
                VStack(spacing: 10) {
                    if let file {
                        if store.temporary {
                            Button("Share") {
                                requestExport(.share) {
                                    pendingShare = IdentifiableShareURL(url: file.url)
                                }
                            }
                            .buttonStyle(MainButton())
                        } else {
                            ShareLink(item: file.url) { Text("Share") }.buttonStyle(MainButton())
                        }
                    } else { Button("Share") {}.buttonStyle(MainButton()).disabled(true) }
                    // Side by side where the words fit.
                    ViewThatFits(in: .horizontal) { HStack(spacing: 10) { others }; VStack(spacing: 10) { others } }
                }
                .padding(.horizontal, 20).padding(.vertical, 12).background(Ink.ground).overlay(alignment: .top) { Rule() }
            }
        }
        .task(id: form) {
            file = nil; fault = ""; saved = false
            do { file = try await DocFile.make(name, kind, text, form, media: store.media, temporary: store.temporary ? store.media : nil) } catch is CancellationError {} catch { if !Task.isCancelled { fault = "The file could not be made" } }
        }
        .fileExporter(isPresented: $saves, document: file, contentType: form.type, defaultFilename: file?.url.lastPathComponent) { r in
            switch r {
            case .success: saved = true; AccessibilityNotification.Announcement("Saved").post()
            case .failure: fault = "It could not be saved there"
            }
        }
        .onDisappear { DocFile.clear(temporary: store.temporary ? store.media : nil) }
        .sheetUnderLock(item: $pendingShare, when: .closes) { item in SystemShare(items: [item.url]).ignoresSafeArea() }
        .background { Color.clear.temporaryResidueAlert(ownResidue) }
    }
    @ViewBuilder private var others: some View {
        Button("Save") { requestExport(.saveFile) { saves = true } }.buttonStyle(OutlineButton()).disabled(file == nil)
        if form == .pdf, UIPrintInteractionController.isPrintingAvailable {
            Button("Print") { requestExport(.print) { printed() } }.buttonStyle(OutlineButton()).disabled(file == nil)
        }
    }
    private func requestExport(_ action: TemporaryExternalAction, perform: @escaping () -> Void) {
        residue?.record(action, isTemporary: store.temporary)
        ownResidue.request(action, isTemporary: store.temporary, perform: perform)
    }
    private func printed() {
        guard let file else { return }
        let p = UIPrintInteractionController.shared, info = UIPrintInfo.printInfo()
        info.jobName = name; info.outputType = .general
        p.printInfo = info; p.printingItem = file.data
        p.present(animated: true)
    }
}

/// A document as a file that leaves the app. It lies in a folder of its own until the sheet goes.
struct DocFile: FileDocument {
    static let readableContentTypes: [UTType] = [.data], writableContentTypes: [UTType] = [.pdf, .commaSeparatedText, .html, DocForm.markdown.type, .plainText]
    let data: Data, url: URL

    private static func folder(temporary: URL?) -> URL { (temporary ?? URL.temporaryDirectory).appending(path: "documents") }
    static func clear() { clear(temporary: nil) }
    static func clear(temporary: URL?) { try? FileManager.default.removeItem(at: folder(temporary: temporary)) }
    @MainActor static func make(_ name: String, _ kind: DocKind, _ text: String, _ form: DocForm, media: URL, temporary: URL? = nil) async throws -> DocFile {
        let data = try await data(name, kind, text, form, media: media)
        try Task.checkCancellation()
        if let temporary, !FileManager.default.fileExists(atPath: temporary.path) { throw CocoaError(.fileWriteNoPermission) }
        clear(temporary: temporary)
        return DocFile(data: data, url: try write(data, name, form.ext, temporary: temporary))
    }
    /// Several at once, each as it is most useful to another app: a document as it was written, a table as CSV, an attached file as its words.
    @MainActor static func make(_ all: [Filed], media: URL, temporary: URL? = nil) async -> [URL] {
        if let temporary, !FileManager.default.fileExists(atPath: temporary.path) { return [] }
        clear(temporary: temporary)
        let dir = folder(temporary: temporary)
        var out: [URL] = []
        for f in all {
            switch f {
            case .chat: break
            case .picture(let e):
                if let file = e.file {
                    let src = media.appending(path: file)
                    if let clean = Pictures.shareCopy(of: src, into: dir) { out.append(clean) }
                }
            case .file(let f): if let t = f.text, let u = try? write(Data(t.parts.joined(separator: "\n\n").utf8), (f.name as NSString).deletingPathExtension, "txt", temporary: temporary) { out.append(u) }
            case .document(let d):
                let form: DocForm = switch d.kind { case .csv: .table; case .text: .text; case .web: .web; case .markdown: .markdown }
                if let data = try? await data(d.name, d.kind, d.newest?.text ?? "", form, media: media), let u = try? write(data, d.name, form.ext, temporary: temporary) { out.append(u) }
            }
        }
        return out
    }
    /// Two of one name both get a place.
    private static func write(_ data: Data, _ name: String, _ ext: String, temporary: URL? = nil) throws -> URL {
        let dir = folder(temporary: temporary)
        try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        let name = DocExport.fileName(name)
        var url = dir.appending(path: "\(name).\(ext)"), n = 1
        while FileManager.default.fileExists(atPath: url.path) { n += 1; url = dir.appending(path: "\(name) \(n).\(ext)") }
        try data.write(to: url, options: .completeFileProtection)
        return url
    }
    @MainActor private static func data(_ name: String, _ kind: DocKind, _ text: String, _ form: DocForm, media: URL) async throws -> Data {
        func picture(_ name: String) -> PagePicture? { DocPictures.read(name, in: media) }
        return switch form {
        case .pdf where kind == .web: try await DocPaper.pdf(await DocPictures.page(text, name, in: media))
        case .pdf: try await DocPaper.pdf(name, kind, text, picture: picture)
        case .web where kind == .web: Data(PageSource(html: text, title: name).alone { picture($0)?.inside }.utf8)
        case .web: Data(DocHtml.page(name, kind, text, picture: picture) { ChartPicture.png($0, width: DocPaper.chartWidth) }.utf8)
        case .table: Data(DocExport.csv(text).utf8)
        case .markdown: Data(DocExport.markdown(name, text).utf8)
        case .text: Data(DocExport.text(name, kind, text).utf8)
        }
    }
    private init(data: Data, url: URL) { self.data = data; self.url = url }
    init(configuration: ReadConfiguration) throws { throw CocoaError(.fileReadUnsupportedScheme) }
    func fileWrapper(configuration: WriteConfiguration) throws -> FileWrapper { FileWrapper(regularFileWithContents: data) }
}

/// A picture on its way to another app, stripped of metadata into a temporary folder.
/// For temporary chats it lives under `store.media` so closing the chat deletes it.
struct SharedPicture: Transferable {
    let source: URL, temporary: URL?

    static var transferRepresentation: some TransferRepresentation {
        FileRepresentation(exportedContentType: .image) { SentTransferredFile(try $0.copy()) }
    }

    func copy() throws -> URL {
        if let temporary, !FileManager.default.fileExists(atPath: temporary.path) { throw CocoaError(.fileWriteNoPermission) }
        let dir = (temporary ?? FolderFiles.shareFolder).appending(path: "picture-share")
        guard let clean = Pictures.shareCopy(of: source, into: dir) else { throw CocoaError(.fileReadCorruptFile) }
        return clean
    }
}
