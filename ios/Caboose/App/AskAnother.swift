import Foundation

/// The same question to one other model, once. These are the rules, apart from how they are drawn. The words are those of the Android app.
/// Nothing here says which model is better: it is the one that a person chose, or a list to choose from.
extension ChatModel {
    /// What stands at the end of the chat and can be asked again. `by` are the models that gave an answer to it, or the one that could not.
    struct Offer: Equatable { var by: Set<JobPick>, photo: Bool, failed: Bool }

    /// Only for the end of the chat: the answer goes there, and nothing that was sent before changes.
    var offer: Offer? {
        guard !busy, let last = entries.last(where: { !$0.beside }), last.role != .user, !last.text.isEmpty,
              // A drawing that failed has no model that was asked, and words are no second drawing.
              last.kind == .text || (last.kind == .fault && last.asked != nil),
              let at = entries.lastIndex(where: { $0.role == .user }), !entries[at...].contains(where: { $0.kind == .research }) else { return nil }
        let answers = entries[at...].dropFirst().filter { $0.kind == .text }
        let chats = app.settings.of(.chat).id, by = (answers.isEmpty ? [last] : answers).flatMap { e in (answers.isEmpty ? [e.asked] : [e.asked, e.model]).compactMap { $0.map { JobPick(server: e.place ?? chats, model: $0) } } }
        return Offer(by: Set(by), photo: !photos(at: at).isEmpty, failed: last.kind == .fault)
    }

    /// A model of some server that can be asked.
    struct Other: Identifiable { let server: ModelServer, model: ServerModel; var id: String { "\(server.id) \(model.id)" } }
    /// The other chat models of every server that has its key, without those known not to read a photo that was sent.
    func choices(_ o: Offer) -> [Other] {
        app.settings.servers.filter { !$0.needsKey }.flatMap { s in
            app.options(.second, s).filter { m in !o.by.contains(JobPick(server: s.id, model: m.id)) && (!o.photo || app.caps(of: m.id, on: s).vision) }.map { Other(server: s, model: $0) }
        }
    }
    /// Whether the menu has the line at all. A list that has not loaded hides nothing, and only a person knows the names where there is none.
    func offered(_ o: Offer) -> Bool { app.list == nil || app.unlisted || !choices(o).isEmpty }

    /// What a tap does: it asks `ask` at once, or opens the list. `why` says why the model for second opinions is not asked.
    func second(_ o: Offer) -> (ask: JobPick?, why: String) {
        let m = app.model(.second), s = app.settings.of(.second), shown = Self.named(m, s), server = app.called(s), listed = app.states[s.url].list?.models(for: .chat) ?? [], to = JobPick(server: s.id, model: m)
        if m.isEmpty { return (nil, "") }
        if o.by.contains(to) { return (nil, "\(Self.first(shown)) was asked this already.") }
        if s.needsKey { return (nil, "\(server) \(s.lacks).") }
        if app.link(of: s) == .down { return (nil, "\(server) is not answering.") }
        if !listed.isEmpty, !listed.contains(where: { $0.id == m }) { return (nil, ComputerAsServer.row(m) ? ComputerWords.nobody(s.name) : "\(server) does not list \(m) any more.") }
        if o.photo, !app.caps(of: m, on: s).vision { return (nil, "\(Self.first(shown)) cannot read photos.") }
        return (to, "")
    }

    /// Who answers next, said once under an added answer at the end.
    var next: String? {
        guard !busy, app.spare?.uses == nil, let last = entries.last(where: { !$0.beside }), last.kind == .text, last.another != nil, let at = entries.lastIndex(where: { $0.role == .user }) else { return nil }
        let n = entries[at...].dropFirst().count { $0.kind == .text && !$0.text.isEmpty }
        return "Your next message goes to \(Self.named(app.model(.chat), app.settings.of(.chat))), as always." + (n < 2 ? "" : n == 2 ? " It reads both answers." : " It reads all \(n) answers.")
    }
    /// A computer without a name.
    static let yours = "your computer"
    /// What a person calls `model` of `s`: a computer by its name, because the name of its row says nothing.
    static func named(_ model: String, _ s: ModelServer?) -> String { !ComputerAsServer.row(model) ? model : s.map(\.name).flatMap { $0.isEmpty ? nil : $0 } ?? yours }
    /// `name` at the beginning of a sentence.
    static func first(_ name: String) -> String { name == yours ? "Your computer" : name }
    /// A model by name, with its server when that is not the one of the chats.
    func who(_ model: String, _ s: ModelServer?) -> String {
        if ComputerAsServer.row(model) { return Self.named(model, s ?? app.settings.of(.chat)) }
        guard let s, s.id != app.settings.of(.chat).id, case let on = app.settings.label(s), !on.isEmpty else { return model }
        return "\(model) on \(on)"
    }
    /// The model to name above `e`, where what it added begins.
    func heads(_ e: Entry) -> String? {
        guard let by = e.another, let i = entries.firstIndex(of: e), i == 0 || entries[i - 1].another != by || entries[i - 1].place != e.place else { return nil }
        // The name that the answer keeps is there also when the computer is not.
        if ComputerAsServer.row(by) { return ComputerAsServer.row(e.model) ? Self.yours : e.model ?? who(by, e.place.flatMap(app.settings.server(_:))) }
        return who(by, e.place.flatMap(app.settings.server(_:)))
    }
}

extension AppModel {
    /// Who can be asked for a second opinion. A Roundhouse gives names of Claude models to models of its own, for programs that know no
    /// others. They are left out, because nobody would know who answers.
    func seconds(_ l: ModelList) -> [ServerModel] { l.models(for: .second).filter { !($0.alias && ["haiku", "sonnet", "opus"].contains($0.id)) } }
}
