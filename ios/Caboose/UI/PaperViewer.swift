import PDFKit
import SwiftUI

/// What the row of a paper shows, and what the viewer that swipes between papers does. The same as on Android, see `paper-marks.json`.
nonisolated enum PaperMarks {
    enum Mark: String { case picture, page, icon }
    /// A photo as itself, a PDF or a scan as the top of its first page, and anything else as the sign of its kind.
    static func mark(_ kind: String?) -> Mark {
        guard let kind else { return .icon }
        if kind.hasPrefix("image/") { return .picture }
        return kind == PaperFile.pdf ? .page : .icon
    }
    static let side: CGFloat = 64, most: CGFloat = 96
    /// Above the words, at the largest text sizes.
    static let wide = CGSize(width: 168, height: 112)
    /// `scaled` is the side as the text size makes it.
    static func size(_ scaled: CGFloat, large: Bool) -> CGSize {
        if large { return wide }
        let s = min(max(scaled, side), most)
        return CGSize(width: s, height: s)
    }

    // MARK: The viewer

    struct Paper: Equatable { let file: Bool, words: Bool }
    static let says = "What it says", share = "Share", out = "Not this", explain = HealthWords.explainThisReport
    /// Which papers the viewer goes through: those with a file or with words, in the order of the page.
    static func items(_ l: [Paper]) -> [Int] { l.indices.filter { l[$0].file || l[$0].words } }
    /// Where the viewer opens for the paper that was tapped.
    static func at(_ tapped: Int, in items: [Int]) -> Int { items.firstIndex(of: tapped) ?? 0 }
    static func says(_ i: Int, _ n: Int) -> String { "\(i + 1) of \(n)" }
    static func next(_ i: Int, _ n: Int) -> Bool { i + 1 < n }
    static func previous(_ i: Int) -> Bool { i > 0 }
    /// The buttons on the bar under the paper.
    static func bar(file: Bool, words: Bool, explain: Bool = false) -> [String] { (explain ? [Self.explain] : []) + (words ? [says] : []) + (file ? [share] : []) }
    /// The menu at the top.
    static func menu(file: Bool, words: Bool, open: Bool, explain: Bool = false) -> [String] { (explain ? [Self.explain] : []) + (words ? [says] : []) + (open ? [out] : []) + (file ? [share] : []) }

    // MARK: The line under the title

    static let scan = "Scan"
    /// "Scan, 2 pages" or "PDF, 1 page, 180 KB". `name` leads in place of the kind when the title is not the name. `pages` is nil until the
    /// first page was drawn. The size of a scan says nothing, since the phone made it, so it shows only until the pages are known.
    static func detail(name: String?, kind: String, pages: Int?, size: String) -> String {
        [name ?? kind, pages.map { $0 == 1 ? "1 page" : "\($0) pages" }, kind != scan || pages == nil ? size : nil].compactMap(\.self).joined(separator: ", ")
    }

    // MARK: The small pictures, made on the phone

    /// In Caches, so they are never in a backup, and made again when iOS clears them.
    static var cache: URL { URL.cachesDirectory.appending(path: "marks") }
    private static func name(_ f: PaperFile, _ px: CGSize) -> String { "\(f.name)_\(Int(px.width))x\(Int(px.height)).png" }
    // The number of pages is kept beside the pictures of all sizes, so that a row can say it without opening the PDF again.
    private static func pagesName(_ f: PaperFile) -> String { "\(f.name)_pages" }

    /// The picture of a paper, and how many pages it has when it is a PDF.
    struct Made: Sendable { let image: UIImage, pages: Int? }

    /// The small picture of `f` at `size` points, or nil when it has none or it cannot be read, as an encrypted PDF.
    @concurrent static func picture(_ url: URL, _ f: PaperFile, _ size: CGSize, scale: CGFloat) async -> Made? {
        let m = mark(f.kind)
        guard m != .icon else { return nil }
        let px = CGSize(width: (size.width * scale).rounded(), height: (size.height * scale).rounded()), kept = cache.appending(path: name(f, px)), count = cache.appending(path: pagesName(f))
        let known = m == .page ? (try? String(contentsOf: count, encoding: .utf8)).flatMap { Int($0.trimmingCharacters(in: .whitespacesAndNewlines)) } : nil
        if m == .picture || known != nil, let d = try? Data(contentsOf: kept), let i = UIImage(data: d, scale: scale) { return Made(image: i, pages: known) }
        let made: Made? = switch m {
        case .picture: (try? Data(contentsOf: url)).flatMap { Pictures.small($0, max(px.width, px.height) * 2) }.map { Made(image: $0, pages: nil) }
        case .page: top(url, px)
        case .icon: nil
        }
        guard let made else { return nil }
        try? FileManager.default.createDirectory(at: cache, withIntermediateDirectories: true)
        try? made.image.pngData()?.write(to: kept, options: [.atomic, .completeFileProtection])
        if let n = made.pages { try? Data("\(n)".utf8).write(to: count, options: [.atomic, .completeFileProtection]) }
        return Made(image: made.image.cgImage.map { UIImage(cgImage: $0, scale: scale, orientation: .up) } ?? made.image, pages: made.pages)
    }

    /// The top of page 1 over the whole width, on white: the letterhead and the heading. Never the middle of a letter. With it, the number of pages.
    static func top(_ url: URL, _ px: CGSize) -> Made? {
        guard let d = PDFDocument(url: url), !d.isLocked, let page = d.page(at: 0) else { return nil }
        let box = page.bounds(for: .cropBox), turned = page.rotation % 180 != 0, size = turned ? CGSize(width: box.height, height: box.width) : box.size
        guard size.width.isFinite, size.height.isFinite, size.width > 1, size.height > 1 else { return nil }
        let w = Int(px.width), h = Int(px.height), scale = px.width / size.width
        guard w > 0, h > 0, let c = CGContext(data: nil, width: w, height: h, bitsPerComponent: 8, bytesPerRow: 0, space: CGColorSpaceCreateDeviceRGB(), bitmapInfo: CGImageAlphaInfo.noneSkipLast.rawValue) else { return nil }
        c.setFillColor(UIColor.white.cgColor); c.fill(CGRect(x: 0, y: 0, width: w, height: h))
        // The page starts at the top edge; what does not fit below is cut.
        c.translateBy(x: 0, y: CGFloat(h) - size.height * scale)
        c.scaleBy(x: scale, y: scale)
        page.draw(with: .cropBox, to: c)
        return c.makeImage().map { Made(image: UIImage(cgImage: $0), pages: d.pageCount) }
    }

    /// Deletes the small pictures of files that no folder holds any more.
    static func tidy(_ held: Set<String>) {
        let there = (try? FileManager.default.contentsOfDirectory(atPath: cache.path)) ?? []
        for n in there {
            let of = n.range(of: "_", options: .backwards).map { String(n[..<$0.lowerBound]) } ?? n
            if !held.contains(of) { try? FileManager.default.removeItem(at: cache.appending(path: n)) }
        }
    }
}

/// The papers of a folder over the whole screen. A swipe goes to the next paper, in the order of the page.
struct PaperViewer: View {
    let groups: [PaperGroup], open: Bool, words: (FolderMail) -> Void, out: ([FolderMail]) -> Void
    let explain: ((FolderMail) -> Void)?
    let canExplain: ((FolderMail) -> Bool)?
    let privacy: FolderPaperPart.PrivacyEntry?, isPrivate: (PaperGroup) -> Bool
    @Environment(AppModel.self) private var app
    @Environment(\.dismiss) private var dismiss
    @Environment(\.colorScheme) private var scheme
    @State private var asking = Privacy()
    /// The pages of the PDF in view, once they are counted.
    @State private var count: [Int: Int] = [:]
    @State private var at: Int?
    @State private var shared: Shared?
    private struct Shared: Identifiable { let id = UUID(), url: URL }
    private let items: [Int]

    init(groups: [PaperGroup], start: Int, open: Bool, words: @escaping (FolderMail) -> Void, out: @escaping ([FolderMail]) -> Void, explain: ((FolderMail) -> Void)? = nil, canExplain: ((FolderMail) -> Bool)? = nil, privacy: FolderPaperPart.PrivacyEntry? = nil, isPrivate: @escaping (PaperGroup) -> Bool = { _ in false }) {
        self.groups = groups; self.open = open; self.words = words; self.out = out; self.explain = explain; self.canExplain = canExplain; self.privacy = privacy; self.isPrivate = isPrivate
        items = PaperMarks.items(groups.map { PaperMarks.Paper(file: Self.file($0) != nil, words: $0.words != nil) })
        _at = State(initialValue: PaperMarks.at(start, in: items))
    }
    /// The row that has the file, as a reply may carry it again without it.
    private static func file(_ g: PaperGroup) -> FolderMail? { g.rows.first { $0.file != nil } }
    private func explainTarget(_ g: PaperGroup) -> FolderMail? {
        guard explain != nil, let t = g.words ?? Self.file(g) else { return nil }
        return (canExplain?(t) ?? true) ? t : nil
    }

    var body: some View {
        let i = min(at ?? 0, max(items.count - 1, 0))
        if items.isEmpty { Color.clear.onAppear { dismiss() } } else {
            let g = groups[items[i]], picture = PaperMarks.mark(Self.file(g)?.file?.kind) == .picture
            VStack(spacing: 0) {
                top(g, i)
                pages
                bar(g)
            }
            .background((picture ? Ink.coal : Ink.ground).ignoresSafeArea())
            .environment(\.colorScheme, picture ? .dark : scheme)
            .sheetUnderLock(item: $shared, onDismiss: { FolderFiles.clearShare("papers") }, when: .closes) { SystemShare(items: [$0.url]).ignoresSafeArea() }
            .asksForLock(asking)
            .task(id: g.id) {
                guard isPrivate(g), count[g.id] == nil, let f = Self.file(g)?.file, f.kind == PaperFile.pdf else { return }
                count[g.id] = PDFDocument(url: FolderFiles.url(app.store, f))?.pageCount
            }
        }
    }

    private func go(_ by: Int) {
        let n = (at ?? 0) + by
        guard items.indices.contains(n) else { return }
        withAnimation { at = n }
        AccessibilityNotification.Announcement(spoken(n)).post()
    }
    private func spoken(_ i: Int) -> String { "\(ManyWords.title(groups[items[i]])), \(PaperMarks.says(i, items.count))" }

    private func top(_ g: PaperGroup, _ i: Int) -> some View {
        HStack(spacing: 8) {
            Button("Close", systemImage: "xmark") { dismiss() }.labelStyle(.iconOnly).font(.title3).foregroundStyle(Ink.text).target()
            Text(PaperMarks.says(i, items.count)).voice(.strong).frame(maxWidth: .infinity)
                .accessibilityLabel(spoken(i))
                .accessibilityAdjustableAction { d in
                    switch d { case .increment: go(1); case .decrement: go(-1); @unknown default: break }
                }
            Menu {
                let all = PaperMarks.menu(file: Self.file(g) != nil, words: g.words != nil, open: open, explain: explainTarget(g) != nil), late = all.firstIndex { $0 == PaperMarks.out || $0 == PaperMarks.share } ?? all.count
                ForEach(all[..<late], id: \.self) { a in Button(a) { act(a, g) } }
                if let c = privacy?(asking, g, { dismiss() }) { Button(c.label, action: c.act) }
                ForEach(all[late...], id: \.self) { a in Button(a) { act(a, g) } }
            } label: { Image(systemName: "ellipsis").font(.title3).foregroundStyle(Ink.text).target() }
            .accessibilityLabel("More for the paper \(ManyWords.title(g))")
        }
        .padding(.horizontal, 8).padding(.vertical, 4)
    }

    private var pages: some View {
        ScrollView(.horizontal) {
            LazyHStack(spacing: 8) {
                ForEach(items.indices, id: \.self) { k in
                    PaperPage(group: groups[items[k]], row: Self.file(groups[items[k]])).containerRelativeFrame(.horizontal).accessibilityHidden(k != at)
                }
            }
            .scrollTargetLayout()
        }
        // The next paper shows at the edge, so there is more to see without words.
        .contentMargins(.horizontal, 16, for: .scrollContent)
        .scrollTargetBehavior(.viewAligned).scrollPosition(id: $at).scrollIndicators(.hidden)
        .frame(maxHeight: .infinity)
    }

    /// On a solid ground, never over the picture.
    private func bar(_ g: PaperGroup) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            // As many lines as they need: the paper above gives way.
            Text(ManyWords.title(g)).voice(.strong).fixedSize(horizontal: false, vertical: true)
            if isPrivate(g) { Text(PrivacyWords.line(ManyWords.detail(g, pages: count[g.id]))).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true) }
            Text(ManyWords.from(g)).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
            Pair {
                ForEach(PaperMarks.bar(file: Self.file(g) != nil, words: g.words != nil, explain: explainTarget(g) != nil), id: \.self) { a in Button(a) { act(a, g) }.buttonStyle(OutlineButton()) }
            }
            .fixedSize(horizontal: false, vertical: true)
        }
        .padding(16).frame(maxWidth: .infinity, alignment: .leading).background(Ink.surface.ignoresSafeArea(edges: .bottom))
        .overlay(alignment: .top) { Rule() }
    }

    private func act(_ a: String, _ g: PaperGroup) {
        switch a {
        case PaperMarks.explain: if let t = explainTarget(g), let explain { explain(t) }
        case PaperMarks.says: if let w = g.words { words(w) }
        case PaperMarks.out: out(g.rows)
        default: if let p = Self.file(g), let f = p.file, let u = PaperCopy.named(app.store, p, f) { shared = Shared(url: u) }
        }
    }
}

/// The pages of the paper that a letter or bill card of a chat was made from, as the viewer of a folder shows them.
struct CardPages: View {
    struct Paper: Identifiable {
        let id = UUID()
        let name: String, file: String, store: Store
        /// In a health folder, which has the lock as a whole.
        let health: Bool
        /// See `Bill.medical`.
        let medical: Bool
        init(name: String, file: String, store: Store, health: Bool = false, medical: Bool = false) { self.name = name; self.file = file; self.store = store; self.health = health; self.medical = medical }
        var url: URL { store.media.appending(path: file) }
    }
    let paper: Paper
    @Environment(AppModel.self) private var app
    @Environment(\.dismiss) private var dismiss
    @State private var asking = Privacy()
    @State private var shared: Shared?
    private struct Shared: Identifiable { let id = UUID(), url: URL }
    var body: some View {
        let on = app.store.privates.asks(paper.url, medical: paper.medical), about = PaperMarks.detail(name: nil, kind: "PDF", pages: PDFDocument(url: paper.url)?.pageCount, size: ByteCountFormatter.string(fromByteCount: Int64((try? FileManager.default.attributesOfItem(atPath: paper.url.path))?[.size] as? Int ?? 0), countStyle: .file))
        NavigationStack {
            PdfSheets(url: paper.url).accessibilityLabel("The pages of the \(paper.name.lowercased())").grounded()
                .navigationTitle(paper.name).toolbarTitleDisplayMode(.inline)
                .toolbar {
                    ToolbarItem(placement: .cancellationAction) { Button("Close", systemImage: "xmark") { dismiss() }.tint(Ink.text) }
                    ToolbarItem(placement: .primaryAction) {
                        Menu {
                            if !paper.store.temporary, !paper.health {
                                let c = asking.choice(app, on: on, close: { dismiss() }) { [app.store.privates.key(paper.url)].compactMap(\.self) }
                                Button(c.label, action: c.act)
                            }
                            Button(PaperMarks.share, action: share)
                        } label: { Image(systemName: "ellipsis").foregroundStyle(Ink.text) }
                        .accessibilityLabel("More for the \(paper.name.lowercased())")
                    }
                }
                .safeAreaInset(edge: .bottom, spacing: 0) {
                    VStack(alignment: .leading, spacing: 10) {
                        Text(on ? PrivacyWords.line(about) : about).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
                        Button(PaperMarks.share, action: share).buttonStyle(OutlineButton())
                    }
                    .padding(16).frame(maxWidth: .infinity, alignment: .leading).background(Ink.surface.ignoresSafeArea(edges: .bottom)).overlay(alignment: .top) { Rule() }
                }
        }
        .sheetUnderLock(item: $shared, when: .closes) { SystemShare(items: [$0.url]).ignoresSafeArea() }
        .asksForLock(asking)
    }
    private func share() { shared = (try? Data(contentsOf: paper.url)).flatMap { BillFile.write($0, "\(paper.name).pdf") }.map { Shared(url: $0) } }
}

/// One paper in the viewer: a picture as a whole, the pages of a PDF from top to bottom, a pass with its code, or the words that were read.
private struct PaperPage: View {
    let group: PaperGroup, row: FolderMail?
    @Environment(AppModel.self) private var app
    @State private var picture: UIImage?
    @State private var missing = false
    var body: some View {
        if let p = row, let f = p.file {
            let url = FolderFiles.url(app.store, f)
            switch f.kind {
            case PaperFile.pdf: PdfSheets(url: url).clipShape(.rect(cornerRadius: 8)).accessibilityLabel("The pages of \(ManyWords.title(group))")
            case PaperFile.pass: ScrollView { PassBody(pass: (try? Data(contentsOf: url)).flatMap { Pass.of($0) }).padding(.vertical, 16) }
            default:
                Group {
                    if let picture { Image(uiImage: picture).resizable().scaledToFit().accessibilityLabel(ManyWords.title(group)) }
                    else if missing { Text("This file cannot be shown here.").voice(.body) }
                    else { Color.clear }
                }
                .frame(maxWidth: .infinity, maxHeight: .infinity)
                .task(id: f.name) { picture = await Pictures.load(url, most: 2400); missing = picture == nil }
            }
        } else if let w = group.words {
            ScrollView { Text(w.text).voice(.body).textSelection(.enabled).padding(.vertical, 16).frame(maxWidth: .infinity, alignment: .leading) }
        } else { Text("This file cannot be shown here.").voice(.body) }
    }
}

/// The pages of a PDF on this phone, one under the other.
struct PdfSheets: UIViewRepresentable {
    let url: URL
    func makeUIView(context: Context) -> PDFView {
        let v = PDFView()
        v.autoScales = true; v.displayMode = .singlePageContinuous; v.displayDirection = .vertical
        v.backgroundColor = UIColor(Ink.raised); v.document = PDFDocument(url: url)
        return v
    }
    func updateUIView(_ v: PDFView, context: Context) {}
}

/// A copy of a paper under its own name, to hand to another app or to the viewer of iOS.
enum PaperCopy {
    static func named(_ store: Store, _ p: FolderMail, _ f: PaperFile) -> URL? {
        let folder = FolderFiles.shareFolder.appending(path: "papers"), name = (p.subject as NSString).pathExtension.lowercased() == f.end ? p.subject : "\(p.subject).\(f.end)"
        let to = folder.appending(path: DocExport.fileName((name as NSString).deletingPathExtension) + ".\(f.end)")
        try? FileManager.default.removeItem(at: folder)
        try? FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        return (try? FileManager.default.copyItem(at: FolderFiles.url(store, f), to: to)) == nil ? nil : to
    }
}
