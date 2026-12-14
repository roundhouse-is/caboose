import Foundation

/// The same question to one other model, once. These are the rules, apart from how they are drawn. The words are those of the Android app.
/// Nothing here says which model is better: it is the one that a person chose, or a list to choose from.
extension ChatModel {
    /// What stands at the end of the chat and can be asked again. `by` are the models that gave an answer to it, or the one that could not.
    struct Offer: Equatable { var by: Set<String>, photo: Bool, failed: Bool }

    /// Only for the end of the chat: the answer goes there, and nothing that was sent before changes.
    var offer: Offer? {
        guard !busy, let last = entries.last(where: { !$0.beside }), last.role != .user, !last.text.isEmpty,
              // A drawing that failed has no model that was asked, and words are no second drawing.
              last.kind == .text || (last.kind == .fault && last.asked != nil),
              let at = entries.lastIndex(where: { $0.role == .user }), !entries[at...].contains(where: { $0.kind == .research }) else { return nil }
        let answers = entries[at...].dropFirst().filter { $0.kind == .text }
        let by = answers.isEmpty ? [last.asked] : answers.flatMap { [$0.asked, $0.model] }
        return Offer(by: Set(by.compactMap(\.self)), photo: !photos(at: at).isEmpty, failed: last.kind == .fault)
    }

    /// The other chat models that the server lists, without those known not to read a photo that was sent.
    func choices(_ o: Offer) -> [ServerModel] {
        app.seconds.filter { m in !o.by.contains(m.id) && (!o.photo || app.caps(of: m.id).vision) }
    }
    /// Whether the menu has the line at all. A list that has not loaded hides nothing, and only a person knows the names where there is none.
    func offered(_ o: Offer) -> Bool { app.list == nil || app.unlisted || !choices(o).isEmpty }

    /// What a tap does: it asks `ask` at once, or opens the list. `why` says why the model for second opinions is not asked.
    func second(_ o: Offer) -> (ask: String?, why: String) {
        let m = app.model(.second), server = app.service?.name ?? "Your server", listed = app.list?.models(for: .chat) ?? []
        if m.isEmpty { return (nil, "") }
        if o.by.contains(m) { return (nil, "\(m) was asked this already.") }
        if app.link == .down { return (nil, "\(server) is not answering.") }
        if !listed.isEmpty, !listed.contains(where: { $0.id == m }) { return (nil, "\(server) does not list \(m) any more.") }
        if o.photo, !app.caps(of: m).vision { return (nil, "\(m) cannot read photos.") }
        return (m, "")
    }

    /// Who answers next, said once under an added answer at the end.
    var next: String? {
        guard !busy, let last = entries.last(where: { !$0.beside }), last.kind == .text, last.another != nil, let at = entries.lastIndex(where: { $0.role == .user }) else { return nil }
        let n = entries[at...].dropFirst().count { $0.kind == .text && !$0.text.isEmpty }
        return "Your next message goes to \(app.model(.chat)), as always." + (n < 2 ? "" : n == 2 ? " It reads both answers." : " It reads all \(n) answers.")
    }
    /// The model to name above `e`, where what it added begins.
    func heads(_ e: Entry) -> String? {
        guard let by = e.another, let i = entries.firstIndex(of: e), i == 0 || entries[i - 1].another != by else { return nil }
        return by
    }
}

extension AppModel {
    /// Who can be asked for a second opinion. A Roundhouse gives names of Claude models to models of its own, for programs that know no
    /// others. They are left out, because nobody would know who answers.
    var seconds: [ServerModel] { list?.models(for: .second).filter { !($0.alias && ["haiku", "sonnet", "opus"].contains($0.id)) } ?? [] }
}
