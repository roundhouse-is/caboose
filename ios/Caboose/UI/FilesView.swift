import SwiftData
import SwiftUI

/// Every document, picture and attached file of the saved chats.
struct FilesView: View {
    @Environment(Router.self) private var router
    @Query(sort: \Document.changed, order: .reverse) private var documents: [Document]
    @Query(filter: #Predicate<Entry> { $0.file != nil }, sort: \Entry.created, order: .reverse) private var pictures: [Entry]
    @Query(filter: #Predicate<Attached> { !$0.gone && $0.entry != nil }, sort: \Attached.created, order: .reverse) private var attached: [Attached]
    @State private var desk = FileDesk()
    /// The long lists that are shown as a whole. They would hide that there is more below them.
    @State private var whole: Set<String> = []
    @Environment(\.dynamicTypeSize) private var type
    private static let few = 5

    var body: some View {
        let papers = documents.map(Filed.document).filter(router.shows), files = attached.map(Filed.file).filter(router.shows), drawn = pictures.map(Filed.picture).filter(router.shows)
        ScrollView {
            LazyVStack(alignment: .leading, spacing: 0) {
                VStack(alignment: .leading, spacing: 10) { Display("Files", 44); Rule(heavy: true) }.padding(.bottom, 8)
                if papers.isEmpty, files.isEmpty, drawn.isEmpty { Text("Nothing here yet. Documents that an answer writes are kept here, and the files and pictures of your chats.").voice(.body, Ink.soft).padding(.vertical, 20) }
                list("Documents", papers, last: files.isEmpty && drawn.isEmpty)
                list("Attached files", files, last: drawn.isEmpty)
                section("Pictures", drawn.count, drawn, tiles)
            }
            .padding(.horizontal, 16).padding(.vertical, 6)
        }
        .grounded()
        .navigationTitle("Files").toolbarTitleDisplayMode(.inline).toolbar { ToolbarItem(placement: .principal) { Text("").accessibilityHidden(true) } }
        .undoes().files(desk)
    }

    @ViewBuilder private func list(_ title: String, _ files: [Filed], last: Bool) -> some View {
        let some = whole.contains(title) || last || files.count <= Self.few + 1 ? files : Array(files.prefix(Self.few))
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
    fileprivate var reader: ChatModel?
    fileprivate var words: Attached?
    fileprivate var shared: Filed?
    fileprivate var more: Filed?
    fileprivate var asks = false
    /// Starts when what is open is gone from the screen.
    @ObservationIgnored fileprivate var next: (() -> Void)?

    fileprivate func open(_ f: Filed, _ router: Router) {
        switch f {
        case .chat(let c): router.open(c)
        case .picture(let e): picture = e
        case .file(let f): words = f
        case .document(let d): if let c = d.chat { let m = router.model(c); m.reading = .init(doc: d.id); reader = m }
        }
    }
    fileprivate func ask(_ f: Filed) { more = f; asks = true }
    fileprivate func done() { let act = next; next = nil; act?() }
}

private struct FileSheets: ViewModifier {
    @Bindable var desk: FileDesk
    @Environment(Router.self) private var router
    @Environment(AppModel.self) private var app
    func body(content: Content) -> some View {
        content
            .background { Color.clear.choices($desk.asks, desk.more?.name ?? "") { desk.more.map(actions) ?? [] } }
            .background { Color.clear.sheet(item: $desk.picture, onDismiss: desk.done) { e in PictureSheet(store: app.store, entry: e, removal: router.removal) { desk.next = { router.open(.picture(e)) } } } }
            .background {
                Color.clear.sheet(item: $desk.reader, onDismiss: desk.done) { c in
                    DocumentSheet(chat: c, removal: router.removal) { if let d = c.chat?.paper(c.reading?.doc) { desk.next = { router.open(.document(d)) } } }
                }
            }
            .background { Color.clear.sheet(item: $desk.words, onDismiss: desk.done) { f in FileSheet(file: f, removal: router.removal) { desk.next = { router.open(.file(f)) } } } }
            .background {
                Color.clear.sheet(item: $desk.shared) { f in
                    switch f {
                    case .document(let d): DocumentShare(name: d.name, kind: d.kind, text: d.newest?.text ?? "", store: app.store)
                    case .picture(let e): if let file = e.file { SystemShare(item: app.store.media.appending(path: file)).ignoresSafeArea() }
                    case .file(let f): SystemShare(item: f.text?.parts.joined(separator: "\n\n") ?? "").ignoresSafeArea()
                    case .chat: EmptyView()
                    }
                }
            }
            // An answer that changes the document goes on when the reader is closed.
            .onChange(of: desk.reader) { old, _ in if let old { old.reading = nil; router.left(old) } }
    }
    private func actions(_ f: Filed) -> [Choice] {
        [Choice(label: "Open chat", icon: "bubble.left") { router.open(f) }, Choice(label: "Share", icon: "square.and.arrow.up") { desk.shared = f },
         Choice(label: "Delete", icon: "trash", red: true) { desk.more = nil; router.removal.start(f) }]
    }
}
extension View {
    func files(_ desk: FileDesk) -> some View { modifier(FileSheets(desk: desk)) }
}

/// One file as a line. `near` are the words around what was looked for.
struct FileRow: View {
    let file: Filed, desk: FileDesk
    var near: String?
    @Environment(Router.self) private var router
    @Environment(AppModel.self) private var app
    @Environment(\.dynamicTypeSize) private var type
    private var icon: String { if case .file = file { "doc" } else { "doc.text" } }
    var body: some View {
        HStack(spacing: 4) {
            Button { desk.open(file, router) } label: {
                HStack(spacing: 12) {
                    if case .picture(let e) = file, let f = e.file { PictureTile(store: app.store, file: f).frame(width: 48, height: 48).accessibilityHidden(true) }
                    else if !type.isAccessibilitySize { Image(systemName: icon).foregroundStyle(Ink.soft).frame(minWidth: 24).accessibilityHidden(true) }
                    VStack(alignment: .leading, spacing: 3) {
                        Text(file.name).voice(.strong).lineLimit(3)
                        if let line = near ?? (file.line.isBlank ? nil : file.line) { Text(line).voice(.small, Ink.soft).lineLimit(4) }
                        Text(file.from).voice(.small, Ink.faint).lineLimit(3)
                    }
                    .multilineTextAlignment(.leading).frame(maxWidth: .infinity, alignment: .leading)
                }
                .frame(minHeight: 48).padding(.vertical, 8).contentShape(.rect)
            }
            .buttonStyle(.plain)
            Button("More for \(file.name)", systemImage: "ellipsis") { desk.ask(file) }.labelStyle(.iconOnly).buttonStyle(.plain).foregroundStyle(Ink.soft).target()
        }
    }
}

private struct FileTile: View {
    let file: Filed, desk: FileDesk
    @Environment(Router.self) private var router
    @Environment(AppModel.self) private var app
    var body: some View {
        if case .picture(let e) = file, let f = e.file {
            PictureTile(store: app.store, file: f).contentShape(.rect)
                .onTapGesture { desk.open(file, router) }.onLongPressGesture { desk.ask(file) }
                .accessibilityElement().accessibilityLabel("\(file.name). \(file.from)").accessibilityAddTraits([.isButton, .isImage]).accessibilityAction { desk.open(file, router) }.accessibilityAction(named: "More") { desk.ask(file) }
        }
    }
}

/// A picture that fills a square.
private struct PictureTile: View {
    let store: Store, file: String
    var body: some View { Color.clear.aspectRatio(1, contentMode: .fit).overlay { PictureView(store: store, file: file, label: "", most: 400, fills: true) }.clipShape(.rect(cornerRadius: 10)) }
}

/// The share sheet of the system for something that has no button of its own.
private struct SystemShare: UIViewControllerRepresentable {
    let item: Any
    func makeUIViewController(context: Context) -> UIActivityViewController { UIActivityViewController(activityItems: [item], applicationActivities: nil) }
    func updateUIViewController(_ c: UIActivityViewController, context: Context) {}
}

/// Says what was deleted and brings it back, over every list that it was deleted from.
private struct Undoes: ViewModifier {
    @Environment(Router.self) private var router
    func body(content: Content) -> some View {
        content.safeAreaInset(edge: .bottom) {
            if let f = router.removal.thing {
                HStack { Text(words(f)).voice(.small, Ink.ground).frame(maxWidth: .infinity, alignment: .leading); Button("Undo") { router.removal.undo() }.buttonStyle(WordButton(color: Ink.ground)) }
                    .padding(.horizontal, 16).background(Ink.text, in: .rect(cornerRadius: 14)).padding(.horizontal, 16).padding(.bottom, 8)
                    .onAppear { AccessibilityNotification.Announcement(words(f)).post() }
            }
        }
        .animation(.snappy(duration: 0.22), value: router.removal.thing)
    }
    /// What goes with a chat is named before it is gone.
    private func words(_ f: Filed) -> String {
        guard case .chat(let c) = f, case let n = c.documents.count, n > 0 else { return "\(f.what) deleted" }
        return "Chat deleted, with " + (n == 1 ? "1 document." : "\(n) documents.")
    }
}
extension View {
    func undoes() -> some View { modifier(Undoes()) }
}
