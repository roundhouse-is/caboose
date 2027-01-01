import SwiftUI
import UniformTypeIdentifiers

/// Caboose in the share sheet. It shows what was shared and puts it where the app finds it. It sends nothing and needs no network.
@objc(ShareController) final class ShareController: UIViewController {
    override func viewDidLoad() {
        super.viewDidLoad()
        let items = extensionContext?.inputItems.compactMap { $0 as? NSExtensionItem } ?? []
        let parcel = Parcel(items, inbox: .shared()) { [weak self] added in
            if added { self?.extensionContext?.completeRequest(returningItems: nil) } else { self?.extensionContext?.cancelRequest(withError: CocoaError(.userCancelled)) }
        }
        let page = UIHostingController(rootView: ShareView(parcel: parcel))
        addChild(page)
        page.view.frame = view.bounds
        page.view.autoresizingMask = [.flexibleWidth, .flexibleHeight]
        view.addSubview(page.view)
        page.didMove(toParent: self)
        parcel.read()
    }
}

@Observable final class Parcel {
    private(set) var text = ""
    private(set) var pictures: [Data] = []
    private(set) var files: [URL] = []
    private(set) var reading = true
    private(set) var problem: String?
    /// Copies of the files until they are handed over, each in a folder of its own, because two can have the same name.
    private let place = URL.temporaryDirectory.appending(path: "share-\(UUID().uuidString)")
    private let items: [NSExtensionItem], inbox: Inbox?, done: (Bool) -> Void
    var ready: Bool { !reading && problem == nil }

    init(_ items: [NSExtensionItem], inbox: Inbox?, done: @escaping (Bool) -> Void) {
        self.items = items; self.inbox = inbox; self.done = done
    }

    func read() {
        Task {
            var parts: [String] = [], links: [String] = [], failed = false
            for item in items {
                if let t = item.attributedContentText?.string { parts.append(t) }
                for a in item.attachments ?? [] {
                    if a.hasItemConformingToTypeIdentifier(UTType.image.identifier) {
                        guard pictures.count < Pictures.most else { continue }
                        if let data = await Parcel.data(a, .image), let small = await Pictures.photo(data) { pictures.append(small) } else { failed = true }
                    } else if let t = Parcel.file(a) {
                        guard files.count < 4 else { continue }
                        if let f = await Parcel.copy(a, t, to: place.appending(path: "\(files.count)")) { files.append(f) } else { failed = true }
                    } else if a.canLoadObject(ofClass: URL.self) {
                        if let u = await Parcel.url(a), !u.isFileURL { links.append(u.absoluteString) }
                    } else if a.canLoadObject(ofClass: String.self), let t = await Parcel.string(a) { parts.append(t) }
                }
            }
            // The address of a file that came along says nothing more.
            text = Inbox.draft(parts + (files.isEmpty ? links : []))
            if inbox == nil { problem = "Caboose cannot take this here. Copy it and paste it into a chat." }
            else if text.isEmpty, pictures.isEmpty, files.isEmpty { problem = failed ? "It could not be read." : "There is no text, link, picture or file in this." }
            reading = false
        }
    }
    func add(_ mode: String = "chat") {
        do { try inbox?.put(text, pictures: pictures, files: files, mode: mode); finish(true) } catch { problem = "It could not be saved. Is the iPhone full?" }
    }
    func cancel() { finish(false) }
    private func finish(_ added: Bool) { try? FileManager.default.removeItem(at: place); done(added) }

    private static func data(_ a: NSItemProvider, _ type: UTType) async -> Data? {
        await withCheckedContinuation { c in _ = a.loadDataRepresentation(for: type) { d, _ in c.resume(returning: d) } }
    }
    /// The type under which a file is handed over. Text that was selected has none of these.
    private static func file(_ a: NSItemProvider) -> String? {
        a.registeredTypeIdentifiers.first { UTType($0)?.conforms(to: .pdf) == true || UTType($0)?.conforms(to: .rtf) == true || UTType($0) == UTType(filenameExtension: "docx") }
            ?? (a.hasItemConformingToTypeIdentifier(UTType.fileURL.identifier) ? a.registeredTypeIdentifiers.first { UTType($0)?.conforms(to: .data) == true && $0 != UTType.fileURL.identifier } : nil)
    }
    /// The file is there only as long as the block runs.
    private static func copy(_ a: NSItemProvider, _ type: String, to folder: URL) async -> URL? {
        await withCheckedContinuation { c in
            _ = a.loadFileRepresentation(forTypeIdentifier: type) { u, _ in
                let to = u.map { folder.appending(path: $0.lastPathComponent) }
                guard let u, let to else { return c.resume(returning: nil) }
                try? FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
                let isPdf = UTType(type)?.conforms(to: .pdf) == true || to.pathExtension.lowercased() == "pdf"
                if isPdf, let data = try? Data(contentsOf: u) {
                    let clean = PdfMetadata.strip(data, keepTitle: false)
                    c.resume(returning: (try? clean.write(to: to, options: [.atomic, .completeFileProtectionUnlessOpen])) == nil ? nil : to)
                } else {
                    c.resume(returning: (try? FileManager.default.copyItem(at: u, to: to)) == nil ? nil : to)
                }
            }
        }
    }
    private static func url(_ a: NSItemProvider) async -> URL? {
        await withCheckedContinuation { c in _ = a.loadObject(ofClass: URL.self) { u, _ in c.resume(returning: u) } }
    }
    private static func string(_ a: NSItemProvider) async -> String? {
        await withCheckedContinuation { c in _ = a.loadObject(ofClass: String.self) { s, _ in c.resume(returning: s) } }
    }
}

struct ShareView: View {
    let parcel: Parcel
    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 16) {
                    if let problem = parcel.problem { Text(problem).voice(.body) }
                    else if parcel.reading { ProgressView().frame(maxWidth: .infinity, minHeight: 120) }
                    else {
                        VStack(alignment: .leading, spacing: 12) {
                            let images = parcel.pictures.compactMap(UIImage.init(data:))
                            if images.count == 1 {
                                Image(uiImage: images[0]).resizable().scaledToFit().frame(maxHeight: 220).clipShape(.rect(cornerRadius: 10)).accessibilityLabel("Shared picture")
                            } else if !images.isEmpty {
                                LazyVGrid(columns: [GridItem(.adaptive(minimum: 96), spacing: 8, alignment: .leading)], alignment: .leading, spacing: 8) { ForEach(images, id: \.self) { Image(uiImage: $0).resizable().scaledToFill().frame(width: 96, height: 96).clipShape(.rect(cornerRadius: 10)).accessibilityLabel("Shared picture") } }
                            }
                            ForEach(parcel.files, id: \.self) { f in HStack(spacing: 10) { Image(systemName: "doc").foregroundStyle(Ink.soft).accessibilityHidden(true); Text(f.lastPathComponent).voice(.strong) } }
                            if !parcel.text.isEmpty { Text(parcel.text.prefix(2_000)).voice(.body).lineLimit(8).frame(maxWidth: .infinity, alignment: .leading) }
                        }
                        .padding(16).frame(maxWidth: .infinity, alignment: .leading).card()
                        Text("Add waits as a draft in a new chat. Summarise or Draft a reply asks Caboose on your server when you open it.").voice(.small, Ink.soft)
                        if parcel.ready, !parcel.text.isEmpty, parcel.pictures.isEmpty, parcel.files.isEmpty {
                            HStack(spacing: 8) {
                                Button("Summarise") { parcel.add("summarise") }
                                Button("Draft a reply") { parcel.add("draft") }
                            }
                            .font(.callout.weight(.semibold))
                        }
                    }
                }
                .padding(20)
            }
            .background(Ink.ground)
            .navigationTitle("New draft").navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Cancel", systemImage: "xmark") { parcel.cancel() }.tint(Ink.text) }
                ToolbarItem(placement: .confirmationAction) { Button("Add", systemImage: "checkmark") { parcel.add() }.disabled(!parcel.ready) }
            }
        }
        .tint(Ink.redText)
    }
}
