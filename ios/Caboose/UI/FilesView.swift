import SwiftData
import SwiftUI

/// Every document, picture and attached file of the saved chats.
struct FilesView: View {
    @Environment(Router.self) private var router
    @Environment(AppModel.self) private var app
    @Query(sort: \Document.changed, order: .reverse) private var documents: [Document]
    @Query(filter: #Predicate<Entry> { $0.file != nil }, sort: \Entry.created, order: .reverse) private var pictures: [Entry]
    @Query(filter: #Predicate<Attached> { !$0.gone && $0.entry != nil }, sort: \Attached.created, order: .reverse) private var attached: [Attached]
    @State var desk = FileDesk(selects: true)
    /// The long lists that are shown as a whole. They would hide that there is more below them.
    @State private var whole: Set<String> = []
    @Environment(\.dynamicTypeSize) private var type
    private static let few = 5

    var body: some View {
        let papers = documents.map(Filed.document).filter(router.shows), files = attached.map(Filed.file).filter(router.shows), drawn = pictures.map(Filed.picture).filter(router.shows)
        let locked = (documents.map(Filed.document) + attached.map(Filed.file) + pictures.map(Filed.picture)).contains { app.locked($0.chat) && router.there($0) }
        ScrollView {
            LazyVStack(alignment: .leading, spacing: 0) {
                VStack(alignment: .leading, spacing: 10) { Display("Files", 44); Rule(heavy: true) }.padding(.bottom, 8)
                if locked {
                    VStack(alignment: .leading, spacing: 0) {
                        Text(HealthWords.lockedFiles).voice(.body).fixedSize(horizontal: false, vertical: true)
                        Button(HealthWords.unlock) { Task { await app.lock.unlock() } }.buttonStyle(WordButton())
                    }
                    .padding(.top, 12)
                } else if papers.isEmpty, files.isEmpty, drawn.isEmpty { Text("Nothing here yet. Documents that an answer writes are kept here, and the files and pictures of your chats.").voice(.body, Ink.soft).padding(.vertical, 20) }
                list("Documents", papers, last: files.isEmpty && drawn.isEmpty)
                list("Attached files", files, last: drawn.isEmpty)
                section("Pictures", drawn.count, drawn, tiles)
            }
            .padding(.horizontal, 16).padding(.vertical, 6)
        }
        .groundedFlush()
        .navigationTitle("Files").toolbarTitleDisplayMode(.inline).toolbar { bar(papers + files + drawn) }.navigationBarBackButtonHidden(desk.chosen != nil)
        .passing { DeletedSaid(); PrivateSaid() }
        .safeAreaInset(edge: .bottom, spacing: 0) { together(papers + files + drawn) }
        .files(desk)
        .onChange(of: pictures.filter { router.there(.picture($0)) }.map(\.id), initial: true) { desk.pictures = pictures.filter { router.there(.picture($0)) } }
    }

    /// While files are chosen the bar says how many and has the ways out.
    @ToolbarContentBuilder private func bar(_ all: [Filed]) -> some ToolbarContent {
        let some = desk.chosen.map { c in all.count(where: c.contains) }
        ToolbarItem(placement: .principal) { Text(some.map { $0 == 0 ? "Choose" : "\($0) chosen" } ?? "").voice(.smallStrong).accessibilityHidden(some == nil) }
        if let some {
            ToolbarItem(placement: .topBarLeading) { Button("Stop choosing", systemImage: "xmark") { desk.chosen = nil }.tint(Ink.text) }
            if some < all.count { ToolbarItem(placement: .topBarTrailing) { Button("All") { desk.chosen = Set(all) }.tint(Ink.text).accessibilityLabel("Select all") } }
        } else if !all.isEmpty {
            ToolbarItem(placement: .topBarTrailing) { Button("Select") { desk.chosen = [] }.tint(Ink.text) }
        }
    }
    @ViewBuilder private func together(_ all: [Filed]) -> some View {
        let some: [Filed] = all.filter { desk.chosen?.contains($0) == true }
        if !some.isEmpty {
            Pair {
                // Asked once, however many of them are private.
                Button("Share") { let asks = some.contains(where: app.asksToShare); app.unlocked(asks) { desk.share(some, app.store.media, asks: asks) } }.buttonStyle(OutlineButton())
                Button("Delete") { desk.chosen = nil; router.removal.start(some) }.buttonStyle(OutlineButton())
            }
            .padding(.horizontal, 16).padding(.vertical, 10).background(Ink.ground).overlay(alignment: .top) { Rule() }
        }
    }

    @ViewBuilder private func list(_ title: String, _ files: [Filed], last: Bool) -> some View {
        let some = whole.contains(title) || last || desk.chosen != nil || files.count <= Self.few + 1 ? files : Array(files.prefix(Self.few))
        section(title, files.count, some) { ForEach($0) { FileRow(file: $0, desk: desk); Rule() } }
        if some.count < files.count { Button("Show all \(files.count) \(title.lowercased())") { whole.insert(title) }.buttonStyle(WordButton()) }
    }
    @ViewBuilder private func section(_ title: String, _ count: Int, _ files: [Filed], @ViewBuilder _ rows: @escaping ([Filed]) -> some View) -> some View {
        if !files.isEmpty {
            Stencil("\(title) \u{00B7} \(count)").padding(.top, 16).padding(.bottom, 6).accessibilityAddTraits(.isHeader)
            ForEach(Filed.byMonth(files), id: \.month) { month, some in
                if !month.isEmpty { Text(month).voice(.strong).padding(.vertical, 8).accessibilityAddTraits(.isHeader) }
                rows(some)
            }
        }
    }
    private func tiles(_ files: [Filed]) -> some View {
        let n = type.isAccessibilitySize ? 2 : 3
        return ForEach(Array(stride(from: 0, to: files.count, by: n)), id: \.self) { i in
            HStack(spacing: 6) { ForEach(files[i..<min(i + n, files.count)]) { FileTile(file: $0, desk: desk) }; ForEach(0..<max(0, i + n - files.count), id: \.self) { _ in Color.clear.aspectRatio(1, contentMode: .fit) } }
                .padding(.bottom, 6)
        }
    }
}

/// What is open of the files, and what is asked about one of them.
@Observable final class FileDesk {
    fileprivate var picture: Entry?
    /// The pictures of the list, in its order, for the viewer to swipe through.
    fileprivate var pictures: [Entry] = []
    /// The one of them that the viewer shows now.
    fileprivate(set) var shown: Entry?
    fileprivate var reader: ChatModel?
    fileprivate var words: Attached?
    var shared: Filed?
    fileprivate var more: Filed?
    /// What is asked for a folder to go into.
    var adding: Filed?
    fileprivate var asks = false
    /// The files that are chosen for something together. Nil while nobody chooses.
    fileprivate(set) var chosen: Set<Filed>?
    fileprivate var parcel: Parcel?
    fileprivate struct Parcel: Identifiable { let id = UUID(), urls: [URL], chats: [Chat], asks: Bool }
    /// Whether the list can choose several.
    fileprivate let selects: Bool
    init(selects: Bool = false) { self.selects = selects }
    /// Starts when what is open is gone from the screen.
    @ObservationIgnored fileprivate var next: (() -> Void)?

    fileprivate func share(_ some: [Filed], _ media: URL, asks: Bool, temporary: URL? = nil) {
        Task { let urls = await DocFile.make(some, media: media, temporary: temporary); if !urls.isEmpty { parcel = Parcel(urls: urls, chats: some.compactMap(\.chat), asks: asks) } }
    }
    func open(_ f: Filed, _ router: Router, _ app: AppModel) {
        if let c = chosen { chosen = c.symmetricDifference([f]); return }
        switch f {
        case .chat(let c): router.open(c)
        case .picture(let e): app.unlocked(app.asks(f)) { self.shown = e; self.picture = e }
        case .file(let a): app.unlocked(app.asks(f)) { self.words = a }
        case .document(let d): if let c = d.chat { let m = router.model(c); m.reading = .init(doc: d.id); reader = m }
        }
    }
    func ask(_ f: Filed) { more = f; asks = true }
    fileprivate func done() { let act = next; next = nil; act?() }
}

private struct FileSheets: ViewModifier {
    @Bindable var desk: FileDesk
    @Environment(Router.self) private var router
    @Environment(AppModel.self) private var app
    @State private var privacy = Privacy()
    func body(content: Content) -> some View {
        content
            .background { Color.clear.choices($desk.asks, desk.more?.name ?? "") { desk.more.map(actions) ?? [] }.environment(\.underLock, app.onHealth(desk.more?.chat)) }
            .background { Color.clear.addsToFolder($desk.adding).environment(\.underLock, app.onHealth(desk.adding?.chat)) }
            .background { Color.clear.asksForLock(privacy) }
            .background { Color.clear.sheetUnderLock(item: $desk.picture, onDismiss: desk.done) { FilePicture(desk: desk, entry: $0) } }
            .background {
                Color.clear.sheetUnderLock(item: $desk.reader, onDismiss: desk.done, covered: { app.onHealth($0.chat) }) { c in
                    DocumentSheet(chat: c, removal: router.removal) { if let d = c.chat?.paper(c.reading?.doc) { desk.next = { router.open(.document(d)) } } }
                }
            }
            .background { Color.clear.sheetUnderLock(item: $desk.words, onDismiss: desk.done, covered: { alone($0.entry?.chat, app.store.privates.asks($0)) }, paper: true, when: .closes) { f in FileSheet(file: f, removal: router.removal) { desk.next = { router.open(.file(f)) } }.underLock(app.onHealth(f.entry?.chat)) } }
            .background {
                Color.clear.sheetUnderLock(item: $desk.shared, onDismiss: { DocFile.clear(temporary: app.store.temporary ? app.store.media : nil) }, covered: { app.onHealth($0.chat) || app.asksToShare($0) }, paper: desk.shared.map { alone($0.chat, true) } == true, when: .closes) { f in
                    switch f {
                    case .document(let d): DocumentShare(name: d.name, kind: d.kind, text: d.newest?.text ?? "", store: app.store)
                    case .picture(let e):
                        if let file = e.file,
                           let dir = app.store.exportDir("documents"),
                           let clean = Pictures.shareCopy(of: app.store.media.appending(path: file), into: dir) {
                            SystemShare(items: [clean]).ignoresSafeArea()
                        }
                    case .file(let f): SystemShare(items: [f.text?.parts.joined(separator: "\n\n") ?? ""]).ignoresSafeArea()
                    case .chat: EmptyView()
                    }
                }
            }
            .background { Color.clear.sheetUnderLock(item: $desk.parcel, onDismiss: { DocFile.clear(temporary: app.store.temporary ? app.store.media : nil) }, covered: { $0.asks || $0.chats.contains(where: app.onHealth) }, paper: desk.parcel?.chats.contains(where: app.onHealth) == false, when: .closes, content: several) }
            // An answer that changes the document goes on when the reader is closed.
            .onChange(of: desk.reader) { old, _ in if let old { old.reading = nil; router.left(old) } }
    }
    /// A private file closes when the lock shuts. One of a chat on a health folder waits there for the unlock, private or not.
    private func alone(_ c: Chat?, _ asks: Bool) -> Bool { asks && !app.onHealth(c) }
    /// A chat is no paper.
    static func folders(_ f: Filed) -> Bool { if case .chat = f { false } else { true } }
    private func several(_ p: FileDesk.Parcel) -> some View { SystemShare(items: p.urls).ignoresSafeArea() }
    private func actions(_ f: Filed) -> [Choice] {
        [Choice(label: "Open chat", icon: "bubble.left") { router.open(f) }, Choice(label: "Share", icon: "square.and.arrow.up") {
            app.unlocked(app.asksToShare(f)) {
                if case .picture = f { desk.share([f], app.store.media, asks: app.asksToShare(f), temporary: app.store.temporary ? app.store.media : nil) }
                else { desk.shared = f }
            }
        }]
            + (app.key(f) == nil ? [] : [privacy.choice(app, on: app.asks(f)) { [app.key(f)].compactMap(\.self) }])
            + (Self.folders(f) ? [Choice(label: "Add to a folder", detail: "A copy goes into the folder", icon: "folder.badge.plus") { desk.adding = f }] : [])
            + (desk.selects ? [Choice(label: "Select", icon: "checkmark.circle") { desk.chosen = [f] }] : []) +
        [Choice(label: "Delete", icon: "trash", red: true) { desk.more = nil; router.removal.start(f) }]
    }
}
/// The viewer of the pictures. A swipe can lead from a picture without the lock to one of a health folder, so the one in view decides.
private struct FilePicture: View {
    let desk: FileDesk, entry: Entry
    @Environment(Router.self) private var router
    @Environment(AppModel.self) private var app
    var body: some View {
        let cur = desk.shown ?? entry
        let fill: (() -> Void)? = cur.role == .user && cur.file != nil ? {
            guard let c = cur.chat, let f = cur.file, let data = app.store.data(f) else { return }
            let model = router.model(c)
            desk.next = { router.path.append(.chat(model)); model.fillForm([data]) }
        } : nil
        PictureSheet(store: app.store, entry: entry, removal: router.removal, toChat: { p in desk.next = { router.open(.picture(p)) } }, fillForm: fill, onShow: { desk.shown = $0 }, all: desk.pictures)
            .underLock(app.onHealth((desk.shown ?? entry).chat))
            // A private one closes. One that is on a health folder too waits for the unlock, as the others there.
            .underLock(!app.onHealth((desk.shown ?? entry).chat) && app.asks(desk.shown ?? entry, in: app.store), .closes, paper: true)
    }
}
extension View {
    func files(_ desk: FileDesk) -> some View { modifier(FileSheets(desk: desk)) }
}

/// The circle of a file that can be chosen. Filled and with a tick when it is, so it does not need its colour.
private struct ChosenMark: View {
    let on: Bool
    var body: some View {
        Image(systemName: on ? "checkmark.circle.fill" : "circle").resizable().symbolRenderingMode(.palette).foregroundStyle(on ? Ink.ground : Ink.text, Ink.text).frame(width: 28, height: 28)
            .background(Ink.ground, in: .circle).accessibilityHidden(true)
    }
}

/// One file as a line. `near` are the words around what was looked for.
struct FileRow: View {
    let file: Filed, desk: FileDesk
    var near: String?
    @Environment(Router.self) private var router
    @Environment(AppModel.self) private var app
    @Environment(\.dynamicTypeSize) private var type
    private var on: Bool? { desk.chosen?.contains(file) }
    private var icon: String { if case .file = file { "doc" } else { "doc.text" } }
    var body: some View {
        let asks = app.asks(file)
        Covered(covered: asks) { row(asks, shut: false) } shut: { row(asks, shut: true) }
    }
    /// While the lock is shut nothing of what is in it, also not the words around what was looked for.
    private func about(_ asks: Bool, _ shut: Bool) -> String? {
        let line = near ?? (file.line.isBlank ? nil : file.line)
        return shut ? PrivacyWords.private : asks ? PrivacyWords.line(line ?? "") : line
    }
    private func row(_ asks: Bool, shut: Bool) -> some View {
        HStack(spacing: 4) {
            Button { desk.open(file, router, app) } label: {
                HStack(spacing: 12) {
                    if let on { ChosenMark(on: on) }
                    if case .picture(let e) = file, let f = e.file { PictureTile(store: app.store, file: f).frame(width: 48, height: 48).accessibilityHidden(true) }
                    else if !type.isAccessibilitySize { Image(systemName: shut ? "lock.fill" : icon).foregroundStyle(shut ? Ink.text : Ink.soft).frame(minWidth: 24).accessibilityHidden(true) }
                    VStack(alignment: .leading, spacing: 3) {
                        if shut, type.isAccessibilitySize, case .file = file { Image(systemName: "lock.fill").foregroundStyle(Ink.text).accessibilityHidden(true) }
                        Text(file.name).voice(.strong).fixedSize(horizontal: false, vertical: true)
                        if let line = about(asks, shut) { Text(line).voice(.small, Ink.soft).lineLimit(4).accessibilityHidden(shut) }
                        Text(file.from.replacingOccurrences(of: #"(\d{1,2}) ([A-Za-z]{3}) (\d{4})"#, with: "$1\u{00A0}$2\u{00A0}$3", options: .regularExpression)).voice(.small, Ink.faint).fixedSize(horizontal: false, vertical: true)
                    }
                    .multilineTextAlignment(.leading).frame(maxWidth: .infinity, alignment: .leading)
                }
                .frame(minHeight: 48).padding(.vertical, 8).contentShape(.rect)
            }
            .buttonStyle(.plain).accessibilityAddTraits(on == true ? .isSelected : [])
            .accessibilityValue(shut ? PrivacyWords.lockedValue : "").accessibilityHint(shut && on == nil ? PrivacyWords.lockedHint : "")
            if on == nil { Button("More for \(file.name)", systemImage: "ellipsis") { desk.ask(file) }.labelStyle(.iconOnly).buttonStyle(.plain).foregroundStyle(Ink.soft).target() }
        }
    }
}

private struct FileTile: View {
    let file: Filed, desk: FileDesk
    @Environment(Router.self) private var router
    @Environment(AppModel.self) private var app
    var body: some View {
        if case .picture(let e) = file, let f = e.file {
            let on = desk.chosen?.contains(file), shut = app.hides(app.asks(file)), traits: AccessibilityTraits = on == true ? [.isButton, .isImage, .isSelected] : [.isButton, .isImage]
            PictureTile(store: app.store, file: f)
                .overlay { if on == true { RoundedRectangle(cornerRadius: 10).strokeBorder(Ink.text, lineWidth: 4) } }
                .overlay(alignment: .topTrailing) { if let on { ChosenMark(on: on).padding(6) } }
                .contentShape(.rect)
                .onTapGesture { desk.open(file, router, app) }.onLongPressGesture { if on == nil { desk.ask(file) } }
                .accessibilityElement().accessibilityLabel("\(file.name). \(file.from)").accessibilityAddTraits(traits).accessibilityAction { desk.open(file, router, app) }.accessibilityAction(named: "More") { desk.ask(file) }
                .accessibilityValue(shut ? PrivacyWords.lockedValue : "").accessibilityHint(shut && on == nil ? PrivacyWords.lockedHint : "")
        }
    }
}

/// A picture that fills a square.
private struct PictureTile: View {
    let store: Store, file: String
    var body: some View { Color.clear.aspectRatio(1, contentMode: .fit).overlay { PictureView(store: store, file: file, label: "", most: 400, fills: true) }.clipShape(.rect(cornerRadius: 10)) }
}

/// The share sheet of the system for something that has no button of its own.
struct SystemShare: UIViewControllerRepresentable {
    let items: [Any]
    /// Hears when an app took it, and not when the sheet was closed.
    var taken: (() -> Void)?
    /// Hears when the share sheet returns, whether an app took it or the person closed it.
    var closed: (() -> Void)?
    func makeUIViewController(context: Context) -> UIActivityViewController {
        let c = UIActivityViewController(activityItems: items, applicationActivities: nil)
        if taken != nil || closed != nil {
            c.completionWithItemsHandler = { _, done, _, _ in
                if done { taken?() }
                closed?()
            }
        }
        return c
    }
    func updateUIViewController(_ c: UIActivityViewController, context: Context) {}
}

/// Says what was deleted and brings it back, over every list that it was deleted from.
struct DeletedSaid: View {
    @Environment(Router.self) private var router
    var body: some View {
        VStack(spacing: 0) {
            if case let all = router.removal.things, !all.isEmpty {
                UndoBar(said: Filed.deleted(all), undo: { router.removal.undo() }, gone: { router.removal.finish() })
            }
        }
        .animation(.snappy(duration: 0.22), value: router.removal.things)
    }
}
/// What was just done, and the way back.
struct UndoBar: View {
    let said: String, undo: (() -> Void)?
    var open: (() -> Void)? = nil
    /// Takes the line away: a swipe down or to a side, or the escape of VoiceOver.
    let gone: () -> Void
    @State private var pulled = CGSize.zero
    /// Room above and below the words that grows with the text, so wrapped words never touch the edge of the bar.
    @ScaledMetric(relativeTo: .footnote) private var room: CGFloat = 6
    @Environment(\.dynamicTypeSize) private var type
    var body: some View {
        let words = Text(said).voice(.small, Ink.ground).fixedSize(horizontal: false, vertical: true)
        Group {
            if type.isAccessibilitySize {
                VStack(alignment: .leading, spacing: 6) {
                    words.frame(maxWidth: .infinity, alignment: .leading)
                    HStack(spacing: 16) {
                        if let undo { Button("Undo", action: undo).buttonStyle(WordButton(color: Ink.ground)).frame(minWidth: 44, minHeight: 44) }
                        if let open { Button("Open", action: open).buttonStyle(WordButton(color: Ink.ground)).frame(minWidth: 44, minHeight: 44) }
                    }
                }
            } else {
                HStack(spacing: 8) {
                    words.frame(maxWidth: .infinity, alignment: .leading)
                    if let undo { Button("Undo", action: undo).buttonStyle(WordButton(color: Ink.ground)).frame(minWidth: 44, minHeight: 44) }
                    if let open { Button("Open", action: open).buttonStyle(WordButton(color: Ink.ground)).frame(minWidth: 44, minHeight: 44) }
                }
            }
        }
            .frame(minHeight: 44).padding(.vertical, room).padding(.horizontal, 16).background(Ink.text, in: .rect(cornerRadius: 14)).padding(.horizontal, 16).padding(.bottom, 8)
            .offset(pulled)
            .gesture(DragGesture(minimumDistance: 12)
                .onChanged { pulled = CGSize(width: abs($0.translation.width) > abs($0.translation.height) ? $0.translation.width : 0, height: max(0, $0.translation.height)) }
                .onEnded { d in if abs(d.translation.width) > 80 || d.translation.height > 24 { gone() } else { withAnimation(.snappy) { pulled = .zero } } })
            .accessibilityAction(.escape, gone)
            .onAppear { AccessibilityNotification.Announcement(said).post() }
    }
}

/// A line that passes, over the foot of what scrolls and just above what is fixed under it, so nothing moves for it. The page gets room at
/// its end, so that its last row can be scrolled free. The room stays when the line goes, as the end of the page would jump.
private struct Passing<Line: View>: ViewModifier {
    @ViewBuilder let line: Line
    @State private var room: CGFloat = 0
    func body(content: Content) -> some View {
        content.contentMargins(.bottom, room > 0 ? room : nil, for: .scrollContent)
            .overlay(alignment: .bottom) {
                VStack(spacing: 0) { line }.frame(maxWidth: .infinity)
                    .onGeometryChange(for: CGFloat.self) { $0.size.height } action: { room = max(room, $0) }
            }
    }
}

extension View {
    func passing(@ViewBuilder _ line: () -> some View) -> some View { modifier(Passing(line: line)) }
}
