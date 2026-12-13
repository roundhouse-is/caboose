import Foundation

/// The files whose words go with the next message. It moves along with the draft, also while one is being read.
@Observable final class FileDrafts {
    struct Draft: Identifiable {
        let id = UUID(); let name: String; var text: FileText; var pictures: [Data] = []
        /// As it goes to a chat model that `sees` or not. Another one can be chosen until it is sent.
        func seen(_ sees: Bool) -> Draft { var d = self; if !sees { d.text.shown = []; d.pictures = [] }; return d }
    }
    private(set) var all: [Draft] = []
    /// What is being read now, with the page when that is known.
    private(set) var reading: String?
    /// Why the last one is not there.
    private(set) var problem: String?
    @ObservationIgnored private var work: Task<Void, Never>?
    var isEmpty: Bool { all.isEmpty }

    /// Reads files one after the other. `mine` are copies, each in a folder of its own, that go when they were read, `taken` the names that the chat has.
    /// `sees` is whether the chat model reads pictures.
    func add(_ urls: [URL], mine: Bool = false, sees: Bool, taken: [String] = []) {
        let before = work
        problem = nil
        work = Task {
            await before?.value
            for url in urls {
                let open = !mine && url.startAccessingSecurityScopedResource()
                defer { if open { url.stopAccessingSecurityScopedResource() }; if mine { try? FileManager.default.removeItem(at: url.deletingLastPathComponent()) } }
                let name = FileMessage.name(url.lastPathComponent)
                guard !Task.isCancelled else { continue }
                guard all.count < FileMessage.most else { problem = "One message takes \(FileMessage.most) files. \(name) was left out."; continue }
                reading = "Reading \(name)"
                do {
                    let got = try await FileReader.read(url, as: name, sees: sees) { page, of in await MainActor.run { self.reading = "Reading \(name), page \(page) of \(of)" } }
                    try Task.checkCancellation()
                    all.append(Draft(name: FileMessage.unused(name, all.map(\.name) + taken), text: got.text, pictures: got.pictures))
                } catch is CancellationError {} catch { problem = (error as? ToolFault)?.errorDescription ?? "\(name) could not be read." }
            }
            reading = nil
        }
    }
    /// A long text as a card. False when there is no place for it.
    func paste(_ text: String, taken: [String] = []) -> Bool {
        guard all.count < FileMessage.most else { return false }
        all.append(Draft(name: FileMessage.unused(Paste.title(text), all.map(\.name) + taken), text: Paste.file(text)))
        return true
    }
    /// The card after its text was changed. One without a word goes.
    func change(_ d: Draft, to text: String) {
        guard let i = all.firstIndex(where: { $0.id == d.id }), Paste.text(d.text) != text else { return }
        if text.isBlank { all.remove(at: i) } else { all[i].text = Paste.file(text) }
    }
    func stop() { work?.cancel() }
    func remove(_ d: Draft) { all.removeAll { $0.id == d.id } }
    /// The files for a message that goes out. Nothing stays.
    func take() -> [Draft] { defer { all = []; problem = nil }; return all }
}
