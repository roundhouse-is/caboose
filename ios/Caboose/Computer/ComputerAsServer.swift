import Foundation

/// A computer as one of the servers of this phone. It stands among them only after the person chose it, and goes with its connection. Its address
/// names no place, and nothing of it is kept in a backup: another phone has to be let in anew. The Android app has the same, held by
/// `computer/server.json`.
nonisolated enum ComputerAsServer {
    private static let scheme = "computer://"
    static func url(_ id: ComputerId) -> String { scheme + id }
    static func id(_ url: String) -> ComputerId? { url.hasPrefix(scheme) && url.count > scheme.count ? String(url.dropFirst(scheme.count)) : nil }

    /// What the phone asks a computer for, and by what the computer says that it can. One more is one more row, and `Server` sends it.
    private struct Does { let can: ComputerCan, job: Job, model: String }
    private static let all = [Does(can: .chat, job: .chat, model: "answers")]
    /// Who is named for an answer that the computer called `name` signed with `served`. The name of a row says nothing to the person, so the name
    /// of the computer is kept with the answer, and stays when the chats move or the computer goes. The row that was asked is in `Entry.asked`.
    static func signed(_ served: String?, _ name: String) -> String? {
        guard let served else { return name.isEmpty ? nil : name }
        return row(served) && !name.isEmpty ? name : served
    }
    /// The computer's current display name, or `fallback` if it is no longer known.
    @MainActor static func currentName(_ desk: ComputerDesk, fallback: String) -> String {
        desk.view.computer == nil ? fallback : desk.name
    }
    /// The current display name of each connected computer.
    static func names(_ computers: [KnownComputer]) -> [ComputerId: String] {
        let shown = ComputerPageWords.names(computers)
        return Dictionary(uniqueKeysWithValues: computers.indices.map { (computers[$0].id, shown[$0]) })
    }
    /// Whether `model` is a row of a computer, and so no name to show. Answers from before `signed` have only that.
    static func row(_ model: String?) -> Bool { all.contains { $0.model == model } }
    static func does(_ job: Job) -> Bool { all.contains { $0.job == (job == .second || job == .research ? .chat : job) } }

    /// The computer of this phone with that id. Nil where the app has no such part.
    typealias Desks = @MainActor @Sendable (ComputerId) -> ComputerDesk?
    static let desks: Desks = { id in
        guard ComputerSwitch.on else { return nil }
        let desk = ComputerShelf.shared.desk(id)
        return desk.view.computer == nil ? nil : desk
    }

    /// Its list of models: one row for each thing it can do, called like the computer. Which AI that is, the computer says with each answer.
    static func list(_ state: ComputerState, _ url: String, _ name: String) -> ModelList {
        let can = ComputerCan.read(state.can), photos = switch state.ai.photos { case .nobody, .thisPhone: false; default: true }
        return ModelList(models: all.filter { can.contains($0.can) }.map { ServerModel(id: $0.model, kind: $0.job.kind, alias: true, window: Int(state.ai.room), vision: photos, title: name.isEmpty ? nil : name) }, roundhouse: false, url: url, ordered: true)
    }

    /// Asks the computer how it stands.
    @MainActor static func look(_ url: String, _ name: String, _ desks: Desks) async -> Checked {
        guard let desk = id(url).flatMap(desks) else { return .waits(ComputerWords.notConnected(name)) }
        await desk.refresh()
        return stands(desk.view, url, name, now: Int(Date().timeIntervalSince1970))
    }

    /// Whether a question goes out now. Without a network the app says so itself.
    @MainActor static func stands(_ view: ComputerDesk.View, _ url: String, _ name: String, now: Int) -> Checked {
        guard let computer = view.computer, let standing = view.standing(network: true, now: now) else { return .waits(ComputerWords.notConnected(name)) }
        if view.reach == .updatePhone || view.reach == .updateComputer { return .waits(ComputerPageWords.not(view.reach == .updatePhone ? .updatePhone : .updateComputer).title) }
        if standing.question != .goesOut { return .waits(ComputerWords.line(standing, name: name, ownAi: false, now: now)?.title ?? ComputerWords.nobody(name)) }
        switch WhoAnswers.of(computer) {
        case .known: return computer.state.map { .listed(list($0, url, name)) } ?? .waits(ComputerWords.nobody(name))
        case .notSeen(let by): return .waits(ComputerWords.answers(by.service, name: name).title)
        case .nobody: return .waits(ComputerWords.nobody(name))
        case .notKnown: return .waits(ComputerWords.line(.away(since: now), name: name, ownAi: false, now: now)?.title ?? "")
        }
    }

    /// Nobody had the question, and it can go out later by itself. A fault that would only come again is for the person.
    static func waits(_ said: ComputerDesk.Said, _ refusal: Refusal?, had: Bool, again: Bool = false) -> Bool {
        if had { return again }
        switch refusal?.why { case .switchedOff, .nobody, .noRoom, .gettingReady, .busy, .paused: return true; default: break }
        switch said { case .notReached, .notChecked, .removed, .later, .paused: return true; default: return false }
    }

    /// The end of a question as the rest of the app knows it. Nothing sends it again by itself: `.unreachable` says that nobody had it, and `again`
    /// that whoever takes the fault for passing would only ask a second time.
    @MainActor static func fault(_ end: Asked, _ name: String) -> ServerError? {
        switch end {
        case .whole: return nil
        case .notSeen(let by): return ServerError(kind: .unreachable, message: ComputerWords.answers(by.service, name: name).title)
        case .nobody: return ServerError(kind: .unreachable, message: ComputerWords.nobody(name))
        case .fault(let status, let body): var e = ServerError.refused(status, body: Data(body.utf8)).by(name); e.again = true; return e
        case .not(let said, let refusal, let had, let again):
            let line = ComputerPageWords.notAnswered(said, refusal, had: had, name, now: Int(Date().timeIntervalSince1970))
            // For the queue one sentence is enough, because the line above the message field says the rest.
            if waits(said, refusal, had: had, again: again) { return ServerError(kind: .unreachable, message: line.title) }
            return ServerError(kind: said == .tooLarge ? .refused : .cutOff, code: said == .tooLarge ? 413 : 0, message: line.rest.isEmpty ? line.title : "\(line.title) \(line.rest)", again: true)
        }
    }

    // MARK: The entry among the servers

    /// The person wants this computer to answer the chats.
    static func chosen(_ s: Settings, _ id: ComputerId, _ name: String) -> Settings {
        let was = s.of(.chat)
        var new = s.servers.first { $0.computer == id } ?? ModelServer(id: "computer-\(id)", url: url(id))
        new.name = name
        // Where the chats go back to.
        new.back = was.computer == nil && !was.id.isEmpty ? s.pick(.chat) : was.back
        return s.putting(new).choosing(.chat, "answers", on: new.id)
    }
    /// The chats go back to who had them before, or to the main server.
    static func left(_ s: Settings, _ id: ComputerId) -> Settings {
        guard let it = s.servers.first(where: { $0.computer == id }) else { return s }
        let back = it.back.flatMap { s.server($0.server) == nil ? nil : $0 }
        return s.removing(it.id, answersChats(s, id) ? back.map { [.chat: $0] } ?? [:] : [:])
    }
    /// Who has the chats after `left`. Blank when nobody does.
    static func after(_ s: Settings, _ id: ComputerId) -> String { left(s, id).of(.chat).name }
    static func answersChats(_ s: Settings, _ id: ComputerId) -> Bool { s.of(.chat).computer == id }
    /// Only those that are still connected, with the name each has now.
    static func settled(_ s: Settings, _ connected: Set<ComputerId>, names: [ComputerId: String] = [:]) -> Settings {
        var next = s.servers.compactMap(\.computer).filter { !connected.contains($0) }.reduce(s, left)
        guard !names.isEmpty else { return next }
        next.servers = next.servers.map { sv in
            guard let id = sv.computer, let fresh = names[id], !fresh.isEmpty, fresh != sv.name else { return sv }
            var updated = sv
            updated.name = fresh
            return updated
        }
        return next
    }
}

nonisolated extension Settings {
    /// For a backup. Another phone has to be let in at the computer anew.
    var withoutComputers: Settings { ComputerAsServer.settled(self, []) }
}
