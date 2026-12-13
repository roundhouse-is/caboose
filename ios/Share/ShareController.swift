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
    private(set) var picture: Data?
    private(set) var reading = true
    private(set) var problem: String?
    let replaces: Bool
    private let items: [NSExtensionItem], inbox: Inbox?, done: (Bool) -> Void
    var ready: Bool { !reading && problem == nil }

    init(_ items: [NSExtensionItem], inbox: Inbox?, done: @escaping (Bool) -> Void) {
        self.items = items; self.inbox = inbox; self.done = done
        replaces = inbox?.hasPicture ?? false
    }

    func read() {
        Task {
            var parts: [String] = [], failed = false
            for item in items {
                if let t = item.attributedContentText?.string { parts.append(t) }
                for a in item.attachments ?? [] {
                    if a.hasItemConformingToTypeIdentifier(UTType.image.identifier) {
                        guard picture == nil else { continue }
                        if let data = await Parcel.data(a, .image) { picture = await Pictures.photo(data) }
                        failed = failed || picture == nil
                    } else if a.canLoadObject(ofClass: URL.self) {
                        // A file would be a path that means nothing to the app.
                        if let u = await Parcel.url(a), !u.isFileURL { parts.append(u.absoluteString) }
                    } else if a.canLoadObject(ofClass: String.self), let t = await Parcel.string(a) { parts.append(t) }
                }
            }
            text = Inbox.draft(parts)
            if inbox == nil { problem = "Caboose cannot take this here. Copy it and paste it into a chat." }
            else if text.isEmpty, picture == nil { problem = failed ? "That picture could not be read." : "There is no text, link or picture in this." }
            reading = false
        }
    }
    func add() {
        do { try inbox?.put(text, picture: picture); done(true) } catch { problem = "It could not be saved. Is the iPhone full?" }
    }
    func cancel() { done(false) }

    private static func data(_ a: NSItemProvider, _ type: UTType) async -> Data? {
        await withCheckedContinuation { c in _ = a.loadDataRepresentation(for: type) { d, _ in c.resume(returning: d) } }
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
                            if let data = parcel.picture, let image = UIImage(data: data) {
                                Image(uiImage: image).resizable().scaledToFit().frame(maxHeight: 220).clipShape(.rect(cornerRadius: 10)).accessibilityLabel("Shared picture")
                            }
                            if !parcel.text.isEmpty { Text(parcel.text.prefix(2_000)).voice(.body).lineLimit(8).frame(maxWidth: .infinity, alignment: .leading) }
                        }
                        .padding(16).frame(maxWidth: .infinity, alignment: .leading).card()
                        Text("It waits as a draft in a new chat. Open Caboose to add your question and send it.").voice(.small, Ink.soft)
                        if parcel.replaces, parcel.picture != nil { Text("It takes the place of the picture that waits already.").voice(.small, Ink.soft) }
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
