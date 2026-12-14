import Foundation

/// Who answers while somebody's own computer is away. The person is asked once, because the chat then goes to another computer and a
/// service can cost money. Without a yes nothing goes there, and the message waits. The rules and the words are those of `Spare` on Android.
enum Spare: Equatable {
    struct Who: Equatable {
        let server: ModelServer, model: String
        /// What a person reads for the server.
        var name: String { server.name }
    }
    /// Nobody said yet whether it may answer. `pays`: it is not known to be a program at home, so it may cost money.
    case ask(Who, pays: Bool)
    /// It may, and it can.
    case use(Who)

    var asks: Who? { if case .ask(let w, _) = self { w } else { nil } }
    var uses: Who? { if case .use(let w) = self { w } else { nil } }

    static func title(_ name: String) -> String { "Ask \(name) while your computer is away?" }
    static func line(_ w: Who, pays: Bool) -> String { "Your chat then goes to \(w.model) on \(w.name)\(pays ? ", and that may cost money" : ""). Caboose remembers your answer." }
    static func helps(_ name: String) -> String { "\(name) answers while your computer is away." }
    static func blind(_ model: String) -> String { "Waiting for your computer. \(model) cannot read photos." }
    static let wait = "Wait for my computer"
    static func row(_ name: String) -> String { "Ask \(name) while your computer is away" }
    static let role = "Answers only while your computer is away"
    static let note = "Your chat then goes there."
}

extension AppModel {
    /// The own computer that chats run on, or nil when they run anywhere else, also when its program only passes the model on to a service.
    private var home: ModelServer? { list?.program == nil || list?.models.first { $0.id == model(.chat) }?.remote == true ? nil : settings.of(.chat) }
    /// Servers that could stand in. One on the same computer is as far away as the first.
    private func others(_ home: ModelServer) -> [ModelServer] {
        settings.servers.filter { $0.id != home.id && !$0.needsKey && Address.host($0.url).lowercased() != Address.host(home.url).lowercased() }
    }
    private func agreed(_ s: ModelServer) -> Bool { settings.spares[s.url]?.isEmpty == false }
    private func works(_ s: ModelServer) -> Bool { settings.inUse.contains { $0.id == s.id } }

    /// Nil when the computer is there, when the iPhone has no network, while nobody else can answer, and after a no to everybody who can.
    var spare: Spare? {
        guard let home, network, link(of: home) == .down else { return nil }
        let second = settings.pick(.second), first = second.model.isEmpty ? "" : second.server, all = others(home)
        let there = (all.filter { $0.id == first } + all.filter { $0.id != first }).compactMap { s in standIn(s).map { Spare.Who(server: s, model: $0) } }
        if let w = there.first(where: { agreed($0.server) && link(of: $0.server) == .ok }) { return .use(w) }
        // One without a job is not contacted before the yes, so nobody knows whether it is there.
        let new = there.first { settings.spares[$0.server.url] == nil && (works($0.server) ? link(of: $0.server) == .ok : link(of: $0.server) != .refused) }
        return new.map { w in
            let l = states[w.server.url].list
            return .ask(w, pays: l?.program == nil || l?.models.first { $0.id == w.model }?.remote == true)
        }
    }
    /// The model that was agreed on, else the one for second opinions when it is there, else the usual one of that server. The first of the
    /// list is no better than the others. It only is the same one every time, and the question names it.
    private func standIn(_ s: ModelServer) -> String? {
        let there = options(.second, s).map(\.id), second = settings.pick(.second)
        return [settings.spares[s.url], second.server == s.id ? second.model : nil, Self.usualChat(s.url)].compactMap(\.self).first(where: there.contains) ?? there.first
    }

    /// The servers to look at now. Only those that may be asked: they have a job, or a yes.
    var spareDue: [ModelServer] {
        guard let home, link(of: home) == .down else { return [] }
        return others(home).filter { s in
            let l = link(of: s)
            return agreed(s) ? l != .ok && l != .checking : settings.spares[s.url] == nil && works(s) && l == .unknown
        }
    }
    func lookForSpare() { for s in spareDue { Task { await refresh(s, quiet: true) } } }

    /// A yes is for the one that was named. Who would rather wait is not asked about the next one either, until there is a new server.
    func answer(_ w: Spare.Who, _ yes: Bool) {
        if yes { settings.spares[w.server.url] = w.model; lookForSpare(); return }
        guard let home else { return }
        for s in others(home) where settings.spares[s.url] == nil { settings.spares[s.url] = "" }
    }
    /// The switches in Settings: each server that was asked about, and whether it may answer.
    var sparesAsked: [(server: ModelServer, yes: Bool)] { home.map { h in others(h).filter { settings.spares[$0.url] != nil }.map { ($0, agreed($0)) } } ?? [] }
    func setSpare(_ s: ModelServer, _ on: Bool) {
        settings.spares[s.url] = on ? standIn(s) ?? Self.usualChat(s.url) : ""
        if on { lookForSpare() }
    }

    /// A message with a photo waits rather than go to a model that cannot see it. So does one with pages that are pictures.
    func reads(_ w: Waiting, _ by: Spare.Who) -> Bool {
        w.photos.isEmpty && !w.files.contains { !$0.shots.isEmpty } || caps(of: by.model, on: by.server).vision
    }
}
