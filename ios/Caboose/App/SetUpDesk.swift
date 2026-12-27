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

    /// Gives what it added, which the card keeps for Undo. What an earlier tap added stays the card's own.
    @discardableResult func setUp(_ o: SetUpOffer) throws -> SetUpOffer.Made {
        var made = o.made ?? .init()
        // The skill first: it can fail, and then nothing is added.
        if let k = o.skill, skills.named(k.name) == nil {
            guard let t = SetUpLink.skill(k.text, files: k.files) else { throw ToolFault("The skill on the page could not be read again.") }
            made.skill = try skills.open(t).key
        }
        if let s = o.service, !connections.all.contains(where: { $0.url == s.url }) {
            let c = try connections.add(name: s.name, url: s.url, key: "")
            made.service = c.id
            // As after Add a service: its tools are listed, and a service that wants a sign-in says so on its row.
            Task { try? await connections.tools.list(c) }
        }
        return made
    }

    /// Undo takes away again what the card added, so the card offers it once more.
    func undoSetUp(_ o: SetUpOffer) {
        let c = SetUpLink.service(connections.all, o), saved = o.skill.flatMap { skills.named($0.name) }
        let take = SetUpLink.takeOut(o, service: c?.id, skill: saved?.key, head: saved?.head ?? 0)
        if take.service, let c { connections.remove(c) }
        if take.skill, let saved { skills.delete(saved) }
    }
}

extension ChatModel {
    /// Set up on the card. It keeps what it added, so that Undo takes out nothing else.
    func setUp(_ s: Step, _ e: Entry) throws {
        guard let o = s.setUp else { return }
        let made = try app.setUp(o)
        e.steps = e.steps.map { var n = $0; if n.id == s.id { n.setUp?.made = made }; return n }
        try? store.context.save()
    }

    /// Not now: nothing is stored, and the card keeps one quiet line.
    func notNow(_ s: Step, _ e: Entry) {
        e.steps = e.steps.map { var n = $0; if n.id == s.id { n.setUp?.dismissed = true }; return n }
        try? store.context.save()
    }
}
