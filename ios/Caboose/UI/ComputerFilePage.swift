import SwiftUI

/// One file of the computer: on its way, and then shown. It is asked for only because the person tapped it.
struct ComputerFilePage: View {
    let desk: ComputerDesk, computer: String, onBack: () -> Void, onAsked: () -> Void
    @State private var fetch: ComputerFetch
    @Environment(\.scenePhase) private var phase

    init(_ fetch: ComputerFetch, desk: ComputerDesk, computer: String, onBack: @escaping () -> Void, onAsked: @escaping () -> Void) {
        self.desk = desk; self.computer = computer; self.onBack = onBack; self.onAsked = onAsked
        _fetch = State(initialValue: fetch)
    }

    var body: some View {
        page
            .task { await fetch.go() }
            .task { await desk.watch() }
            .onChange(of: paused) { _, now in if !now { Task { await fetch.back(pauseOver: true) } } }
            .onChange(of: desk.greeted) { Task { await fetch.back() } }
            .onChange(of: phase) { _, now in if now == .active { Task { await fetch.back() } } }
            .onDisappear { Task { await fetch.close() } }
    }

    private var paused: Bool { desk.view.pause(Int(Date().timeIntervalSince1970)) != nil }

    @ViewBuilder private var page: some View {
        switch fetch.step {
        case .here(let file, let kind, let bytes): FileHere(name: fetch.name, file: file, kind: kind, bytes: bytes, computer: computer, copy: fetch.copyForFiles, onAsked: onAsked)
        case .not(let why):
            ComputerFrame(title: fetch.name) {
                let line = ComputerPageWords.not(why, computer, now: Int(Date().timeIntervalSince1970))
                SaidPanel(line).id(line.title)
            } buttons: { if why.again { Button(ComputerPageWords.tryAgain) { Task { await fetch.go() } }.buttonStyle(MainButton()) } }
        case .mobile(let bytes):
            let asks = ComputerPageWords.mobile(bytes)
            ComputerFrame(title: fetch.name) {
                VStack(alignment: .leading, spacing: 6) { Text(asks.title).voice(.strong); Text(asks.rest).voice(.body) }.accessibilityElement(children: .combine)
                    .onAppear { AccessibilityNotification.Announcement("\(asks.title) \(asks.rest)").post() }
            } buttons: {
                TwoButtons { Button(ComputerPageWords.notNow, action: onBack).buttonStyle(OutlineButton()) } main: {
                    Button(ComputerPageWords.mobileYes) { Task { await fetch.go(mobileToo: true) } }.buttonStyle(MainButton())
                }
            }
        case .asking, .going:
            ComputerFrame(title: fetch.name) {
                GoingLine(ComputerPageWords.fetching(computer))
                if case .going(let done, let total) = fetch.step, total > 0 {
                    ProgressView(value: min(1, Double(done) / Double(total))).tint(Ink.red).accessibilityLabel(ComputerPageWords.fetching(computer))
                    Text(ComputerPageWords.far(done, total)).voice(.body)
                    if total > ComputerFileRules.large { Text(ComputerPageWords.keepOpen).voice(.small, Ink.soft) }
                }
            } buttons: { Button(ComputerPageWords.stop, action: onBack).buttonStyle(OutlineButton()) }
        }
    }
}

/// The file fills the page, and what can be done with it stands under it on its own ground.
private struct FileHere: View {
    let name: String, file: URL, kind: ComputerFileRules.Kind, bytes: Int64, computer: String, copy: () async throws -> URL, onAsked: () -> Void
    @Environment(AppModel.self) private var app
    @Environment(Router.self) private var router
    @State private var saves = false
    /// What the system takes into Files.
    @State private var copied: URL?
    @State private var shared: SharedComputerFile?
    @State private var sharedDir: URL?
    @State private var handing = false
    /// What the page says once it is saved.
    @State private var kept: String?
    @State private var fault = ""

    var body: some View {
        Group {
            if bytes == 0 { plain(ComputerPageWords.emptyFile, .body) } else {
                switch kind {
                case .picture: Picture(file: file, name: name)
                case .pdf: PdfSheets(url: file).accessibilityLabel("The pages of \(name)")
                case .text: Words(file: file)
                case .other: plain(ComputerPageWords.noView, .strong)
                }
            }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .safeAreaInset(edge: .bottom, spacing: 0) { below }
        .groundedFlush().navigationTitle(name).toolbarTitleDisplayMode(.inline)
        .sheetUnderLock(isPresented: $saves, when: .closes) { if let copied { SaveToFiles(file: copied) { kept = ComputerPageWords.kept($0); AccessibilityNotification.Announcement(ComputerPageWords.kept($0)).post() }.ignoresSafeArea() } }
        .sheetUnderLock(item: $shared, onDismiss: { if let sharedDir { try? FileManager.default.removeItem(at: sharedDir); self.sharedDir = nil } }, when: .closes) { SystemShare(items: [$0.url]).ignoresSafeArea() }
    }

    private var below: some View {
        VStack(alignment: .leading, spacing: 8) {
            Text("\(ComputerPageWords.from(computer)), \(ComputerPageWords.size(bytes))").voice(.small, Ink.soft)
            if let kept { Text(kept).voice(.strong) }
            if bytes > 0, name.unicodeScalars.first == "." { Text(ComputerPageWords.dotName).voice(.small, Ink.soft) }
            if !fault.isEmpty { Text(fault).voice(.body, Ink.redText) }
            // An empty file is nothing that anyone could use.
            if bytes > 0 {
                Wrap {
                    if kept == nil { Button(ComputerPageWords.keep) { save() } }
                    Button(ComputerPageWords.share) { share() }
                    // Without a server there is nobody to ask.
                    if app.ready, let asked = ComputerFileRules.asked(name, kind) { Button(ComputerPageWords.askAbout) { ask(asked) } }
                }
                .buttonStyle(OutlineButton(inline: true)).disabled(handing)
            }
        }
        .padding(.horizontal, 16).padding(.vertical, 12).frame(maxWidth: .infinity, alignment: .leading).background(Ink.surface.ignoresSafeArea(edges: .bottom)).overlay(alignment: .top) { Rule() }
    }

    private func plain(_ words: String, _ voice: Voice) -> some View { ScrollView { Text(words).voice(voice).padding(16).frame(maxWidth: .infinity, alignment: .leading) } }

    private func save() {
        guard !handing else { return }
        handing = true; fault = ""
        Task { do { copied = try await copy(); saves = true } catch { fault = ComputerPageWords.failed }; handing = false }
    }

    private func share() {
        guard !handing else { return }
        handing = true; fault = ""
        let source = file, targetName = name
        let dir = FolderFiles.shareFolder.appending(path: "computer-\(UUID().uuidString)")
        Task {
            defer { handing = false }
            guard let clean = await Task.detached(operation: { Pictures.shareCopy(of: source, into: dir, as: targetName) }).value else {
                try? FileManager.default.removeItem(at: dir)
                fault = ComputerPageWords.failed
                return
            }
            sharedDir = dir
            shared = SharedComputerFile(url: clean)
        }
    }

    private func ask(_ asked: String) {
        guard !handing else { return }
        handing = true; fault = ""
        Task {
            defer { handing = false }
            guard let inbox = await ComputerFileAsk.parcel(file, kind, as: asked) else { fault = ComputerPageWords.failed; return }
            router.receive(inbox)
            inbox.clear()
            onAsked()
        }
    }
}

private struct SharedComputerFile: Identifiable {
    let id = UUID(), url: URL
}

/// It goes to a new chat as a file that another app shares does, and nothing is sent there before the person sends it.
nonisolated enum ComputerFileAsk {
    @concurrent static func parcel(_ file: URL, _ kind: ComputerFileRules.Kind, as name: String) async -> Inbox? {
        let own = URL.temporaryDirectory.appending(path: "named-\(UUID().uuidString)"), inbox = Inbox(folder: URL.temporaryDirectory.appending(path: "asked-\(UUID().uuidString)"))
        // Only the folder that was made here goes, and never one that is worked out from the name.
        defer { try? FileManager.default.removeItem(at: own) }
        do {
            if kind == .picture {
                guard let photo = await Pictures.photo(try Data(contentsOf: file)) else { inbox.clear(); return nil }
                try inbox.put("", pictures: [photo])
            } else {
                let named = try ComputerFileRules.place(name, in: own)
                try FileManager.default.createDirectory(at: own, withIntermediateDirectories: true)
                let data = try Data(contentsOf: file)
                let ext = named.pathExtension.lowercased()
                if kind == .pdf || Pictures.isPdf(data, fileExtension: ext) {
                    try PdfMetadata.strip(data, keepTitle: false).write(to: named, options: [.atomic, .completeFileProtection])
                    try inbox.put("", files: [named])
                } else if Pictures.isImage(data, fileExtension: ext) {
                    guard let clean = Pictures.stripMetadata(data, maxEdge: nil, quality: 0.9) else { inbox.clear(); return nil }
                    let target = Pictures.renamedExtension(of: named, for: clean)
                    try clean.write(to: target, options: [.atomic, .completeFileProtection])
                    try inbox.put("", files: [target])
                } else {
                    try FileManager.default.copyItem(at: file, to: named)
                    try inbox.put("", files: [named])
                }
            }
            return inbox
        } catch { inbox.clear(); return nil }
    }
}

/// The place chooser of the system, which takes `file` away. With `asCopy` it loses the older file when the name is taken and the person taps Keep
/// Both, seen on iOS 27.2. `kept` hears the name that the file has there, and nothing when the person closes it.
private struct SaveToFiles: UIViewControllerRepresentable {
    let file: URL, kept: (String) -> Void
    func makeCoordinator() -> Ear { Ear(kept) }
    func makeUIViewController(context: Context) -> UIDocumentPickerViewController {
        let c = UIDocumentPickerViewController(forExporting: [file], asCopy: false)
        c.delegate = context.coordinator
        return c
    }
    func updateUIViewController(_ c: UIDocumentPickerViewController, context: Context) {}
    final class Ear: NSObject, UIDocumentPickerDelegate {
        let kept: (String) -> Void
        init(_ kept: @escaping (String) -> Void) { self.kept = kept }
        func documentPicker(_ c: UIDocumentPickerViewController, didPickDocumentsAt urls: [URL]) { if let u = urls.first { kept(u.lastPathComponent) } }
    }
}

private struct Picture: View {
    let file: URL, name: String
    @State private var picture: UIImage?
    @State private var missing = false
    var body: some View {
        Group {
            if let picture { Image(uiImage: picture).resizable().scaledToFit().accessibilityLabel(name) }
            else if missing { Text(ComputerPageWords.noView).voice(.strong).padding(16) }
            else { Color.clear }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .task { picture = await Pictures.load(file, most: 2400); missing = picture == nil }
    }
}

/// The words as they are. They are a stranger's: nothing in them is a link or a picture.
private struct Words: View {
    let file: URL
    @State private var got: (lines: [String], cut: Bool)?
    @State private var missing = false
    var body: some View {
        ScrollView {
            LazyVStack(alignment: .leading, spacing: 0) {
                if missing { Text(ComputerPageWords.failed).voice(.strong) }
                if let got {
                    if got.cut { Text(ComputerPageWords.textCut).voice(.small, Ink.soft).padding(.bottom, 12) }
                    ForEach(got.lines.indices, id: \.self) { Text(verbatim: got.lines[$0].isEmpty ? " " : got.lines[$0]).voice(.body).textSelection(.enabled) }
                }
            }
            .padding(16).frame(maxWidth: .infinity, alignment: .leading)
        }
        .task { got = await Self.read(file); missing = got == nil }
    }
    @concurrent private nonisolated static func read(_ file: URL) async -> (lines: [String], cut: Bool)? {
        guard let size = try? file.resourceValues(forKeys: [.fileSizeKey]).fileSize, let head = try? ComputerPart.head(file, ComputerFileRules.shown) else { return nil }
        let cut = size > ComputerFileRules.shown
        let lines = ComputerFileRules.text(head, cut: cut).replacingOccurrences(of: "\r\n", with: "\n").components(separatedBy: "\n").flatMap { line in
            stride(from: 0, to: max(line.count, 1), by: 2_000).map { String(line.dropFirst($0).prefix(2_000)) }
        }
        return (lines, cut)
    }
}
