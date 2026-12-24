import PDFKit
import PhotosUI
import SwiftUI
import UniformTypeIdentifiers

/// The words about where a paper is from, and why it is not here. The same as on Android.
enum PaperWords {
    /// "PDF" or "photo", as a button says it.
    static func button(_ p: FolderMail) -> String { let kind = p.file.map(Self.kind) ?? "Paper"; return kind == "PDF" ? kind : kind.lowercased() }
    /// "Open PDF", or with the title when `among` has two of a kind.
    static func open(_ p: FolderMail, among papers: [FolderMail]) -> String {
        guard papers.count(where: { $0.file?.kind == p.file?.kind }) > 1 else { return "Open " + button(p) }
        return "Open " + (p.subject.count > 28 ? p.subject.prefix(18) + "…" + p.subject.suffix(8) : Substring(p.subject))
    }
    static func from(_ p: FolderMail) -> String {
        let day = FolderWords.day(p.at).replacingOccurrences(of: " ", with: "\u{00A0}")
        switch p.paper {
        case .mail: return p.own ? "From your mail of \(day)" : FolderWords.from(p).isBlank ? "From a mail of \(day)" : "From the mail of \(FolderWords.from(p)), \(day)"
        case .camera: return "You took it with the camera on \(day)"
        case .bill: return "From a bill in a chat, added on \(day)"
        case .document: return "From your Library, added on \(day)"
        default: return "You added it on \(day)"
        }
    }
    static func missing(_ p: FolderMail) -> String? {
        switch p.why {
        case .big: return "It is larger than \(FolderPapers.mostMB) MB, so it stays in its mail."
        case .full: return "The papers of this folder take \(FolderPapers.roomMB) MB already, so it stays in its mail."
        case .many: return "Its mail has more than \(FolderPapers.perMail) files, so this one stays there."
        default: break
        }
        if p.file != nil || (p.paper == .bill || p.paper == .document) && !p.text.isBlank { return nil }
        return p.added ? "The file is no longer on this iPhone. Caboose still has its words." : "It is not on this iPhone yet. Tap Look now while you are online."
    }
    static func waitingLine(_ missing: Int) -> String {
        missing == 1
            ? "1 mail has papers not on this iPhone yet. Tap Look now while you are online."
            : "\(missing) mails have papers not on this iPhone yet. Tap Look now while you are online."
    }
    static func kind(_ f: PaperFile) -> String { f.kind == PaperFile.pdf ? "PDF" : f.kind == PaperFile.pass ? "Pass" : "Picture" }
    static func size(_ f: PaperFile) -> String { ByteCountFormatter.string(fromByteCount: Int64(f.size), countStyle: .file) }
    static func add(_ sees: Bool) -> String {
        sees ? "It stays with this folder on your phone. Your server gets the picture once, to read it."
            : "It stays with this folder on your phone. The phone reads the words in it, and your server gets those words."
    }
}

/// The papers on the page of a folder, and the way to put one in. `out` is **Not this**, with its Undo on the page, and `words` opens what was
/// read in a paper.
struct FolderPaperPart: View {
    let folder: Folder, state: FolderState, open: Bool, out: ([FolderMail]) -> Void, words: (FolderMail) -> Void
    var move: (([FolderMail]) -> Void)? = nil
    var picking = false
    var isPicked: ([FolderMail]) -> Bool = { _ in false }
    var pick: (([FolderMail]) -> Void)? = nil
    var showAddButton = true
    /// A new picture took the place of a poor paper. The page offers Undo.
    var replaced: (PaperSwap) -> Void = { _ in }
    var explain: ((FolderMail) -> Void)? = nil
    var canExplain: ((FolderMail) -> Bool)? = nil
    var covered: Set<Int> = []
    /// Private papers and those of a medical bill, which open under the lock.
    var medical: [Int: String] = [:]
    /// Those of them that are shut now, each with its name or the name of its bill: their rows say no more and have no picture.
    var locked: [Int: String] = [:]
    var bring: FolderDesk.BringState? = nil
    var onBring: (() -> Void)? = nil
    var findDoctor: ((FolderMail) -> Void)? = nil
    var findLabel: ((FolderMail) -> String?)? = nil
    /// The entry that makes a paper private or takes it back. The closure shuts the paper where it is open.
    var privacy: PrivacyEntry? = nil
    typealias PrivacyEntry = (Privacy, PaperGroup, @escaping () -> Void) -> Choice?
    @State private var asking = Privacy()
    @Environment(AppModel.self) private var app
    @State private var row: PaperGroup?
    @State private var asks = false
    @State private var adding = false
    @State private var camera = false
    @State private var cameraOff = false
    @State private var photos = false
    @State private var files = false
    @State private var busy = false
    @State private var picked: [PhotosPickerItem] = []
    @State private var fault = ""
    /// The poor paper that the picture of the camera takes the place of, 0 for none.
    @State private var replacing = 0
    @State private var viewing: Viewing?
    private struct Viewing: Identifiable { let id: Int, groups: [PaperGroup] }

    /// What every paper says about why it is not here, when it is the same for all of them: said once above the list.
    private var said: String? {
        let why = FolderPapers.groups(state.papers).map { PaperWords.missing($0.latest) }
        return why.first.flatMap { $0 }.flatMap { w in why.count > 1 && why.allSatisfy { $0 == w } ? w : nil }
    }
    /// Mails whose files were not asked for yet.
    private var waiting: Int { folder.mails.count { $0.place == .inside && !$0.isPaper && $0.filed == nil } }
    var body: some View {
        let groups = FolderPapers.groups(state.papers)
        if !groups.isEmpty || waiting > 0 && app.folders.busy[folder.id] == nil {
            Stencil("Papers").padding(.top, 24).accessibilityAddTraits(.isHeader).plainRow().listRowSeparator(.hidden)
                .background { Color.clear.choices($asks, row.map(title) ?? "") { row.map(choices) ?? [] } }
                .viewerUnderLock(item: $viewing, covered: { $0.groups.contains(where: under) }) { v in
                    PaperViewer(groups: v.groups, start: v.id, open: open, words: { w in viewing = nil; words(w) }, out: { l in viewing = nil; out(l) }, explain: explain.map { fn in { m in viewing = nil; fn(m) } }, canExplain: canExplain, privacy: privacy, isPrivate: under)
                }
                .background { Color.clear.asksForLock(asking) }
            // When every paper has the same thing to say about why it is not here, it is said once above the list.
            if let said { Text(said).voice(.small, Ink.text).fixedSize(horizontal: false, vertical: true).plainRow().listRowSeparator(.hidden) }
            FirstFew(all: groups, first: 3, whole: true) { g in line(g, groups).plainRow().id("paper:\(g.first.subject)") }
            if waiting > 0 { Text(PaperWords.waitingLine(waiting)).voice(.body).padding(.vertical, 8).plainRow() }
            if let bring {
                if bring.active {
                    HStack(alignment: .firstTextBaseline, spacing: 8) {
                        Lamp(color: Ink.amber, pulse: true)
                        Text(HealthWords.readingProgress(bring.reading, bring.total)).voice(.small, Ink.soft)
                    }
                    .accessibilityElement(children: .combine).plainRow()
                } else if !bring.endLine.isEmpty {
                    Text(bring.endLine).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true).plainRow()
                }
            }
        }
        if open, showAddButton {
            add.padding(.top, onBring == nil || busy || !fault.isEmpty || cameraOff ? 16 : 0).plainRow().listRowSeparator(.hidden)
                // Asked for when the folder was started.
                .onAppear {
                    if app.folders.addPaper == folder.id { app.folders.addPaper = nil; fault = ""; adding = true }
                    // A picture that could not be read well is taken again.
                    if app.folders.shoot == folder.id { app.folders.shoot = nil; replacing = app.folders.replacing; app.folders.replacing = 0; fault = ""; cameraOff = false; camera = PageCamera.there }
                }
        }
        if open, let onBring {
            Button(HealthWords.bringInPapers, action: onBring).buttonStyle(OutlineButton())
                .padding(.top, 8).plainRow().listRowSeparator(.hidden)
        }
    }

    @ViewBuilder private func line(_ g: PaperGroup, _ groups: [PaperGroup]) -> some View {
        let target = g.speaker, p = target.file == nil ? nil : target, title = title(g), name = name(g)
        let bill = noBill(g)
        let showExplain = explain != nil && (canExplain?(target) ?? true)
        let findTitle: String? = findLabel.flatMap { fn in fn(target) }
        let showFind = findDoctor != nil && findTitle != nil
        if picking, let pick {
            HStack(spacing: 8) {
                PickTick(on: isPicked(g.rows)) { pick(g.rows) }
                Button { pick(g.rows) } label: { PaperGroupLine(group: g, covered: g.rows.contains { covered.contains($0.id) }, locked: name) }.buttonStyle(.plain)
            }
        } else {
            VStack(alignment: .leading, spacing: 8) {
            FolderLine(menu: "More for the paper \(title)", more: { row = g; asks = true }) {
                Button { view(g, groups) } label: { PaperGroupLine(group: g, covered: g.rows.contains { covered.contains($0.id) }, said: said, noBill: bill, locked: name, isPrivate: under(g)) }
                    .buttonStyle(.plain).disabled(p == nil).accessibilityElement(children: .combine).accessibilityValue(name == nil ? "" : PrivacyWords.lockedValue)
                    .accessibilityHint(name != nil ? PrivacyWords.lockedHint : p == nil ? "" : "Opens this paper")
            }
            if showExplain, let explain {
                ButtonPairView {
                    Button("Open") { view(g, groups) }
                        .buttonStyle(MainButton())
                        .disabled(p == nil)
                        .accessibilityLabel("Open \(title)")
                    Button(HealthWords.explainThisReport) { explain(target) }
                        .buttonStyle(OutlineButton(fill: true))
                        .accessibilityLabel("\(HealthWords.explainThisReport): \(title)")
                }
                .padding(.bottom, 6)
            }
            if showFind, let title = findTitle, let findDoctor {
                Button(title) { findDoctor(target) }
                    .buttonStyle(OutlineButton())
                    .padding(.bottom, 6)
                    .accessibilityLabel("\(title): \(title)")
            }
            }
        }
    }
    private func under(_ g: PaperGroup) -> Bool { g.rows.contains { medical[$0.id] != nil } }
    private func name(_ g: PaperGroup) -> String? { g.rows.lazy.compactMap { locked[$0.id] }.first }
    private func title(_ g: PaperGroup) -> String { name(g) ?? ManyWords.title(g) }
    /// Opens the paper. A private one asks for the lock first, and from another one a swipe goes past those that are under it.
    private func view(_ g: PaperGroup, _ groups: [PaperGroup]) {
        let covered = under(g), l = covered ? groups : groups.filter { !under($0) }
        let v = Viewing(id: l.firstIndex(of: g) ?? 0, groups: l)
        app.unlocked(covered) { viewing = v }
    }
    private func noBill(_ g: PaperGroup) -> Bool {
        guard folder.isBills else { return false }
        let m = g.speaker
        return BillMail.mailLine(m, entries: state.given, today: Day(.now, state.zone), papers: folder.mails) == BillMail.noBill
    }
    /// Reads a paper that gave no bill again, with the newest reading.
    private func readAgain(_ g: PaperGroup) {
        let m = g.speaker
        app.folders.work.readAgain(folder.id, m.id)
        app.folders.look(folder.id, asked: true, rests: m.file.map { .file($0.name) } ?? .none)
    }
    private func choices(_ g: PaperGroup) -> [Choice] {
        let voice = g.speaker
        return (g.words.map { w in [Choice(label: "What it says", detail: "The words that were read in it", icon: "text.alignleft") { words(w) }] } ?? [])
            + (privacy?(asking, g) {}.map { [$0] } ?? [])
            + (open && PhotoLook.menuAsPaper(voice) ? [Choice(label: "Read it as a paper", detail: "The words are read and checked like a paper's", icon: "text.alignleft") { asPaper(voice) }] : [])
            + (open && noBill(g) ? [Choice(label: "Read it again", detail: "Asks your server to read this paper once more", icon: "arrow.clockwise") { readAgain(g) }] : [])
            + (open && voice.file != nil && g.words != nil ? [Choice(label: "Read it again", detail: "With the best reader there is now", icon: "arrow.clockwise") { again(g) }] : [])
            + (open ? [Choice(label: "Not this", detail: ManyWords.out(g), icon: "minus.circle") { out(g.rows) }] : [])
            + (move.map { act in [Choice(label: "Move to another folder", detail: "Moves it, its dates and amounts to the folder you pick", icon: "folder") { act(g.rows) }] } ?? [])
    }
    /// Reads the paper again, and tells what changed in the line under it.
    private func again(_ g: PaperGroup) {
        let p = g.speaker
        guard p.file != nil else { return }
        Task { if let said = await app.folders.reread(folder.id, p.id) { fault = said } }
    }
    /// Reads an unsure picture as a paper, because the person said so.
    private func asPaper(_ p: FolderMail) {
        Task { if let said = await app.folders.readAsPaper(folder.id, p.id) { fault = said } }
    }

    // MARK: Putting one in

    private var add: some View {
        VStack(alignment: .leading, spacing: 10) {
            if busy {
                HStack(alignment: .firstTextBaseline, spacing: 8) { Lamp(color: Ink.amber, pulse: true); Text("Putting the paper in").voice(.small, Ink.soft) }.accessibilityElement(children: .combine)
            } else if onBring == nil { Button("Add a paper") { fault = ""; replacing = 0; adding = true }.buttonStyle(OutlineButton()) }
            if !fault.isEmpty { NoteCard(color: Ink.amber, title: fault) }
            if cameraOff { OpenSettings() }
        }
        .choices($adding, "Add a paper", note: PaperWords.add(app.readsPictures)) { ways }
        .modifier(PageCamera(open: $camera, take: shot, failed: { fault = "The camera did not work. Try again." }, refused: $cameraOff))
        .photosPicker(isPresented: $photos, selection: $picked, maxSelectionCount: FolderPapers.perMail, selectionBehavior: .ordered, matching: .images)
        .fileImporter(isPresented: $files, allowedContentTypes: [.pdf, .image] + [UTType(filenameExtension: "pkpass")].compactMap(\.self), onCompletion: opened)
        .onChange(of: picked) { took() }
        .onChange(of: cameraOff) { if cameraOff { fault = "Caboose may not use the camera. You can allow it in Settings." } }
    }
    private var ways: [Choice] {
        (PageCamera.there ? [Choice(label: "Camera", detail: "One page after the other", icon: "camera") { cameraOff = false; camera = true }] : [])
            + [Choice(label: "Photos", detail: "Pages that you photographed before", icon: "photo") { photos = true },
               Choice(label: "File", detail: "A PDF, a picture or a pass, up to \(FolderPapers.mostMB) MB", icon: "doc") { files = true }]
    }
    private func shot(_ pages: Int, _ page: @escaping (Int) -> UIImage) {
        let l = (0..<pages).compactMap { page($0).jpegData(compressionQuality: 0.9) }
        put(.camera, l, replace: replacing)
    }
    private func took() {
        let l = picked
        guard !l.isEmpty else { return }
        picked = []
        Task {
            var all: [Data] = []
            for p in l { if let d = try? await p.loadTransferable(type: Data.self) { all.append(d) } }
            put(all.count > 1 ? .camera : .shared, all)
        }
    }
    private func opened(_ r: Result<URL, any Error>) {
        guard case .success(let u) = r else { return }
        let leave = u.startAccessingSecurityScopedResource()
        defer { if leave { u.stopAccessingSecurityScopedResource() } }
        let size = (try? u.resourceValues(forKeys: [.fileSizeKey]).fileSize) ?? 0
        guard size <= FolderPapers.most else { fault = "This file is larger than \(FolderPapers.mostMB) MB, so it cannot be kept here."; return }
        guard let d = try? Data(contentsOf: u) else { fault = "This file could not be opened."; return }
        put(.shared, [d], name: u.lastPathComponent)
    }
    private func put(_ how: FolderPaper, _ l: [Data], name: String = "", replace: Int = 0) {
        guard !l.isEmpty else { return }
        busy = true; fault = ""
        Task {
            fault = await app.folders.paper(folder, how, l, name: name, replace: replace, swapped: replaced) ?? ""
            busy = false
            if fault.isEmpty { AccessibilityNotification.Announcement("The paper is in the folder").post() }
        }
    }
}

// MARK: Share as PDF

/// Makes one document of a folder. The person says what is in it and sees every page before it goes anywhere.
struct FolderShare: View {
    let folder: Folder, state: FolderState
    @Environment(AppModel.self) private var app
    @Environment(\.dismiss) private var dismiss
    @State private var on: Set<FolderBook.Part> = [.dates, .numbers, .timeline]
    @State private var papers: Set<Int> = []
    @State private var made: Made?
    @State private var busy = false
    @State private var fault = ""
    struct Made: Hashable { let url: URL, data: Data, lost: String }

    private var can: [FolderMail] { state.papers.filter(FolderPdf.can) }
    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 16) {
                    Text("Made on this iPhone. You see it before it goes anywhere.").voice(.body)
                    VStack(spacing: 0) {
                        ForEach(FolderBook.Part.allCases) { p in
                            if p != .dates { Rule() }
                            switchRow(p.title, p.note, Binding { on.contains(p) } set: { if $0 { on.insert(p) } else { on.remove(p) } })
                        }
                    }
                    .card(Ink.edge)
                    if !can.isEmpty {
                        Stencil("Papers at the end").padding(.top, 8).accessibilityAddTraits(.isHeader)
                        VStack(spacing: 0) {
                            ForEach(can) { p in
                                if p.id != can[0].id { Rule() }
                                switchRow(p.subject, PaperWords.from(p), Binding { papers.contains(p.id) } set: { if $0 { papers.insert(p.id) } else { papers.remove(p.id) } })
                            }
                        }
                        .card(Ink.edge)
                    }
                    if state.papers.contains(where: { $0.file?.kind == PaperFile.pass }) { Text("A pass with a code to scan is never put in.").voice(.small, Ink.soft) }
                    if !fault.isEmpty { NoteCard(color: Ink.red, title: fault) }
                }
                .padding(20).frame(maxWidth: .infinity, alignment: .leading)
            }
            .grounded().navigationTitle("Share as PDF").toolbarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .cancellationAction) { Button("Close", systemImage: "xmark") { dismiss() }.tint(Ink.text) } }
            .safeAreaInset(edge: .bottom, spacing: 0) {
                Button(busy ? "Making the PDF" : "Look at it", action: make).buttonStyle(MainButton()).disabled(busy)
                    .padding(.horizontal, 20).padding(.vertical, 12).background(Ink.ground).overlay(alignment: .top) { Rule() }
            }
            .navigationDestination(item: $made) { FolderPdfLook(made: $0) }
        }
        .disabled(busy)
        .onDisappear { FolderFiles.clearShare("folder-pdf") }
    }
    private func switchRow(_ title: String, _ note: String, _ value: Binding<Bool>) -> some View {
        Toggle(isOn: value) {
            VStack(alignment: .leading, spacing: 2) { Text(title).voice(.body); Text(note).voice(.small, Ink.soft) }.fixedSize(horizontal: false, vertical: true)
        }
        .tint(Ink.green).frame(minHeight: 48).padding(.horizontal, 14).padding(.vertical, 6)
    }
    private func make() {
        busy = true; fault = ""
        Task {
            defer { busy = false }
            let book = FolderBook(folder.shown, said: folder.said, state, parts: on, papers: papers, now: .now)
            do {
                let (data, lost) = try await FolderPdf.make(book, store: app.store)
                let dir = FolderFiles.shareFolder.appending(path: "folder-pdf"), url = dir.appending(path: DocExport.fileName(folder.shown) + ".pdf")
                try? FileManager.default.removeItem(at: dir)
                try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
                try data.write(to: url, options: .completeFileProtection)
                made = Made(url: url, data: data, lost: lost)
            } catch is CancellationError {} catch { fault = "Could not make the PDF. Is there room left on this iPhone?" }
        }
    }
}

/// Every page of the document, before it is saved or shared.
private struct FolderPdfLook: View {
    let made: FolderShare.Made
    @State private var saves = false
    @State private var shared = false
    @State private var said = ""
    var body: some View {
        PdfPages(data: made.data).ignoresSafeArea(edges: .horizontal).accessibilityLabel("The pages of the PDF")
            .safeAreaInset(edge: .bottom, spacing: 0) {
                VStack(alignment: .leading, spacing: 10) {
                    if !made.lost.isEmpty { Text(made.lost).voice(.small, Ink.amberText) }
                    Text(said.isEmpty ? "It is still only on this iPhone." : said).voice(.small, Ink.soft)
                    Button("Share") { share() }.buttonStyle(MainButton())
                    Button("Save") { saves = true }.buttonStyle(OutlineButton())
                }
                .padding(.horizontal, 20).padding(.vertical, 12).background(Ink.ground).overlay(alignment: .top) { Rule() }
            }
            .navigationTitle("Look at it").toolbarTitleDisplayMode(.inline)
            .fileExporter(isPresented: $saves, document: PdfFile(data: made.data), contentType: .pdf, defaultFilename: made.url.lastPathComponent) { r in
                said = if case .success = r { "Saved" } else { "It could not be saved there." }
                AccessibilityNotification.Announcement(said).post()
            }
            .sheetUnderLock(isPresented: $shared, onDismiss: { FolderFiles.clearShare("folder-pdf") }, when: .closes) {
                SystemShare(items: [made.url], closed: { FolderFiles.clearShare("folder-pdf") }).ignoresSafeArea()
            }
    }
    private func share() {
        let dir = made.url.deletingLastPathComponent()
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        if !FileManager.default.fileExists(atPath: made.url.path) {
            try? made.data.write(to: made.url, options: .completeFileProtection)
        }
        shared = true
    }
}

private struct PdfFile: FileDocument {
    static let readableContentTypes: [UTType] = [.pdf]
    let data: Data
    init(data: Data) { self.data = data }
    init(configuration: ReadConfiguration) throws { throw CocoaError(.fileReadUnsupportedScheme) }
    func fileWrapper(configuration: WriteConfiguration) throws -> FileWrapper { FileWrapper(regularFileWithContents: data) }
}

private struct PdfPages: UIViewRepresentable {
    let data: Data
    func makeUIView(context: Context) -> PDFView {
        let v = PDFView()
        v.autoScales = true; v.displayMode = .singlePageContinuous; v.displayDirection = .vertical
        v.backgroundColor = UIColor(Ink.raised); v.document = PDFDocument(data: data)
        return v
    }
    func updateUIView(_ v: PDFView, context: Context) {}
}

// MARK: From Library

/// **Add to a folder** for one of the app's own documents, attached files or pictures: each open folder, and **New folder**, which starts one with
/// it in. A copy goes in, so taking it out of the folder leaves it here.
private struct AddingToFolder: ViewModifier {
    @Binding var thing: Filed?
    /// Closes the sheet that this stands on, once the guided start is open under it.
    let leave: () -> Void
    @Environment(AppModel.self) private var app
    @Environment(Router.self) private var router
    @State private var shown = false
    @State private var said = ""
    static let note = "A copy stays with the folder on your iPhone. Your server reads its words like those of a mail. Taking it out of the folder leaves it here."
    func body(content: Content) -> some View {
        content
            .background { Color.clear.choices($shown, "Add to a folder", note: Self.note) { thing.map(choices) ?? [] } }
            .background { Color.clear.choices(Binding { !said.isEmpty } set: { if !$0 { said = "" } }, said) }
            .onChange(of: thing) { if thing != nil { shown = true } }
            .onChange(of: shown) { if !shown { thing = nil } }
    }
    private func choices(_ t: Filed) -> [Choice] {
        app.store.folders.map { f in Choice(label: f.shown, icon: "folder", key: f.id.uuidString) { put(t, f) } }
            + [Choice(label: "New folder", detail: "Start one with this in it", icon: "folder.badge.plus") { start(t) }]
    }
    private func put(_ t: Filed, _ f: Folder) {
        Task {
            let no = await app.folders.bring(f, t)
            said = no ?? "Kept in \(f.shown)."
            AccessibilityNotification.Announcement(said).post()
        }
    }
    private func start(_ t: Filed) {
        app.folders.start = FolderStart(); app.folders.carried = t
        router.path.append(.newFolder)
        leave()
    }
}
extension View {
    /// Asks which folder `thing` goes into while it is set. `leave` closes a sheet that stands over the page of the new folder.
    func addsToFolder(_ thing: Binding<Filed?>, leave: @escaping () -> Void = {}) -> some View { modifier(AddingToFolder(thing: thing, leave: leave)) }
}
