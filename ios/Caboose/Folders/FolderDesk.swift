import Foundation

/// The folders of the app. Their work goes on when the page is closed, and what was not finished goes on when the page is opened again.
@Observable final class FolderDesk {
    /// What is done for a folder right now. `fault` is why it stopped before the end.
    struct Busy: Equatable { var done = 0, of = 0, fault = "" }
    private(set) var busy: [UUID: Busy] = [:]
    @ObservationIgnored private var jobs: [UUID: (mark: UUID, task: Task<Void, Never>)] = [:]
    /// Something was decided while its folder was being read.
    @ObservationIgnored private var again: Set<UUID> = []
    @ObservationIgnored private unowned let app: AppModel
    init(_ app: AppModel) { self.app = app }

    var work: FolderWork { FolderWork(store: app.store, mail: app.mail.desk, model: model) }
    /// The model for short jobs, as for the steps of research.
    private func model() async throws -> FolderModel {
        let name = app.list?.helper ?? app.model(.chat), server = app.server
        try await app.startModel(name) { _ in }
        let budget = app.budget(of: name), most = max(budget.maxOut, min(8_192, budget.window / 2))
        // The same share of the window that a file of a chat may take whole.
        return FolderModel(room: budget.fileChars) { system, user in try await server.once(name, system, user, session: "folder", maxOut: most, intent: "background").text }
    }

    // MARK: From a chat

    /// Searches, and returns what the model is told: that a card is there, and nothing of what is on it. `show` gets the folder for the card.
    func start(_ a: Arguments, show: (UUID) -> Void) async throws -> String {
        let name = String(MailText.header(a.text("name")).prefix(60))
        guard !name.isBlank else { throw ToolFault("Give the folder a name.") }
        guard let f = try await work.find(name, a.text("search").split { ",;".contains($0) }.map(String.init)) else { return FolderTool.none }
        show(f.id)
        return FolderTool.found(f.inside)
    }

    // MARK: From the card and the page

    func keep(_ f: Folder, _ ticked: Set<Int>) { work.keep(f, ticked); read(f.id) }
    func decide(_ f: Folder, _ mail: Int, belongs: Bool) { work.decide(f, mail, belongs: belongs); if belongs { read(f.id) } }
    func confirm(_ f: Folder, _ entry: Int) { work.confirm(f, entry); read(f.id) }

    /// Reads what is not read yet and writes the sentences. One at a time for each folder.
    func read(_ id: UUID) {
        guard jobs[id] == nil else { again.insert(id); return }
        let mark = UUID()
        busy[id] = Busy()
        jobs[id] = (mark, Task { await run(id, mark) })
    }
    private func run(_ id: UUID, _ mark: UUID) async {
        let stay = Stay(app.away, nil, now: { .init(line: "", share: 0) }, over: { [weak self] in self?.jobs[id]?.task.cancel() })
        var fault: String?
        repeat {
            again.remove(id)
            do { try await work.read(id) { done, of in if jobs[id]?.mark == mark { busy[id] = Busy(done: done, of: of) } } } catch { fault = Task.isCancelled || error is CancellationError ? "" : app.told(error, "The mails could not be read.") }
        } while fault == nil && again.contains(id)
        stay.end(done: fault == nil)
        guard jobs[id]?.mark == mark else { return }
        jobs[id] = nil
        busy[id] = fault.flatMap { $0.isEmpty ? nil : Busy(fault: $0) }
    }
    /// Goes on where the app was closed or iOS ended the work.
    func resume(_ f: Folder) { if busy[f.id] == nil, f.state == .kept, !FolderWork.unread(f).isEmpty { read(f.id) } }

    func remove(_ f: Folder) {
        jobs[f.id]?.task.cancel(); jobs[f.id] = nil; busy[f.id] = nil
        f.state = .removed
        try? app.store.context.save()
    }
    func undo(_ f: Folder) { f.state = .kept; try? app.store.context.save(); resume(f) }
    /// Its page was left, so a folder that was deleted on it is gone for good.
    func left(_ id: UUID) {
        guard let f = app.store.folder(id), f.state == .removed else { return }
        app.store.context.delete(f)
        try? app.store.context.save()
    }
}
