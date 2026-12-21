import Foundation

/// What set up from a link stores: the service as Add a service adds it, the skill as an import that is off until it is read.
extension AppModel {
    var setUpReach: SetUpLinkTool.Reach {
        var r = SetUpLinkTool.Reach()
        r.decide = { [weak self] q, state in await self?.decide(q, state, seconds: 8) ?? .missing }
        r.added = { [weak self] url in self?.connections.all.first { $0.url == url }?.name }
        r.saved = { [weak self] name in self?.skills.named(name) != nil }
        r.auto = { [weak self] in self?.settings.autoMode ?? false }
        r.apply = { [weak self] in try self?.setUp($0) }
        return r
    }

    func setUp(_ o: SetUpOffer) throws {
        if let s = o.service, !connections.all.contains(where: { $0.url == s.url }) {
            let c = try connections.add(name: s.name, url: s.url, key: "")
            // As after Add a service: its tools are listed, and a service that wants a sign-in says so on its row.
            Task { try? await connections.tools.list(c) }
        }
        if let k = o.skill, skills.named(k.name) == nil {
            guard let t = SetUpLink.skill(k.text, files: k.files) else { throw ToolFault("The skill on the page could not be read again.") }
            try skills.open(t)
        }
    }

    /// Undo takes both away again, so the card offers them once more.
    func undoSetUp(_ o: SetUpOffer) {
        if let s = o.service { for c in connections.all where c.url == s.url { connections.remove(c) } }
        if let k = o.skill, let saved = skills.named(k.name) { skills.delete(saved) }
    }
}

extension ChatModel {
    /// Not now: nothing is stored, and the card keeps one quiet line.
    func notNow(_ s: Step, _ e: Entry) {
        e.steps = e.steps.map { var n = $0; if n.id == s.id { n.setUp?.dismissed = true }; return n }
        try? store.context.save()
    }
}
