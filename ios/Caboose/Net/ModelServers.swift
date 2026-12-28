import Foundation

/// A server with models. Its key is in the Keychain under its address, so two of them never have the same one.
nonisolated struct ModelServer: Codable, Equatable, Identifiable, Sendable {
    /// The id of the server that setup makes.
    static let first = "first"
    static let none = ModelServer(id: "", url: "")
    var id = Self.first
    var url: String
    var name = ""
    /// It had a key and this iPhone does not have it: after a sign-out or a restore.
    var needsKey = false
    /// Who had the chats before a computer of the person got them.
    var back: JobPick?
    /// The computer of the person that this is, see `ComputerAsServer`.
    var computer: ComputerId? { ComputerAsServer.id(url) }
    /// The known service at this address.
    var service: Service? { Service.at(url) }
    /// What it lacks when `needsKey`.
    var lacks: String { ChatGpt.owns(url) ? "needs a new sign-in" : "needs its key" }
}

/// Who does a job. A blank server is the main one, and a blank model means that nothing was chosen: the usual one of its kind.
nonisolated struct JobPick: Codable, Hashable, Sendable {
    var server = "", model = ""
    /// Both in one, for an Undo that looks whether they still stand.
    var words: String { "\(server)\n\(model)" }
}

/// Servers and jobs. The main server is the first one. It does every job without a server of its own, and the next one takes its place.
nonisolated extension Settings {
    var main: ModelServer { servers.first ?? .none }
    func server(_ id: String) -> ModelServer? { servers.first { $0.id == id } }
    func server(at url: String) -> ModelServer? { servers.first { Address.same($0.url, url) } }
    func of(_ job: Job) -> ModelServer {
        if job == .live { return jobs[job.rawValue].flatMap { $0.server.isEmpty ? nil : server($0.server) } ?? of(.chat) }
        return jobs[job.rawValue].flatMap { server($0.server) } ?? main
    }
    func pick(_ job: Job) -> JobPick { JobPick(server: of(job).id, model: jobs[job.rawValue]?.model ?? "") }
    /// The address of the server that chats run on.
    var url: String { of(.chat).url }
    /// The servers with a job. No other one is contacted.
    var inUse: [ModelServer] {
        let ids = Set(Job.allCases.filter {
            switch $0 {
            case .second, .research: !pick($0).model.isEmpty
            case .live: jobs[$0.rawValue] != nil
            default: true
            }
        }.map { of($0).id })
        return servers.filter { ids.contains($0.id) }
    }
    /// Its name once there are several, else blank: with one server nobody has to be told which.
    func label(_ s: ModelServer) -> String { servers.count > 1 ? s.name : "" }

    func choosing(_ job: Job, _ model: String, on id: String) -> Settings {
        var s = self
        if job == .live {
            s.jobs[job.rawValue] = (model.isEmpty && id == of(.chat).id) ? nil : JobPick(server: id, model: model)
            return s
        }
        // While a computer has the chats, a blank server for pictures is one that is asked about first, see `PictureServer`.
        let pick = JobPick(server: id == main.id && !(job == .images && of(.chat).computer != nil) ? "" : id, model: model)
        s.jobs[job.rawValue] = pick == JobPick() ? nil : pick
        // The name of a voice belongs to the server that has it.
        if s.of(.speak).id != of(.speak).id { s.voice = "" }
        return s
    }
    func putting(_ new: ModelServer) -> Settings {
        var s = self
        if let i = servers.firstIndex(where: { $0.id == new.id }) { s.servers[i] = new } else { s.servers.append(new) }
        return s
    }
    /// Without a server. Each of its jobs goes where `moves` says, or to the main server.
    func removing(_ id: String, _ moves: [Job: JobPick] = [:]) -> Settings {
        var s = self
        s.servers.removeAll { $0.id == id }; s.jobs = [:]
        for job in Job.allCases {
            let was = pick(job)
            if was.server == id { if let to = moves[job] { s = s.choosing(job, to.model, on: to.server) } } else { s = s.choosing(job, was.model, on: was.server) }
        }
        s.voice = s.of(.speak).id == of(.speak).id ? voice : ""
        return s
    }

    // MARK: Names

    /// What a server is called until somebody gives it another name.
    static func name(of url: String, _ program: HomeProgram? = nil) -> String { Service.at(url)?.name ?? program?.label ?? Address.host(url) }
    /// The same, so that no two servers are called alike.
    func freeName(_ url: String, _ program: HomeProgram? = nil) -> String {
        if ChatGpt.owns(url) { return free([Self.name(of: url)]) }
        let port = URLComponents(string: url)?.port.map { "\(Address.host(url)):\($0)" }
        return free([Self.name(of: url, program), Address.host(url), port].compactMap(\.self))
    }
    fileprivate func free(_ names: [String]) -> String {
        func taken(_ n: String) -> Bool { servers.contains { $0.name.caseInsensitiveCompare(n) == .orderedSame } }
        return names.first { !taken($0) } ?? (2...).lazy.map { "\(names[0]) \($0)" }.first { !taken($0) }!
    }
    /// Why a server cannot be called this, or nil.
    func nameProblem(_ name: String, _ id: String? = nil) -> String? {
        let n = name.trimmingCharacters(in: .whitespaces)
        if n.isEmpty { return "Give it a name." }
        return servers.contains { $0.id != id && $0.name.caseInsensitiveCompare(n) == .orderedSame } ? "Another server has this name." : nil
    }
    static func newID() -> String { String(UUID().uuidString.lowercased().prefix(8)) }
}

nonisolated extension Address {
    /// Whether two addresses lead to the same server.
    static func same(_ a: String, _ b: String) -> Bool { plain(a) == plain(b) }
    private static func plain(_ url: String) -> String {
        guard let at = clean(url)?.url, var c = URLComponents(string: at) else { return url }
        c.host = c.host?.lowercased()
        if c.port == (c.scheme == "http" ? 80 : 443) { c.port = nil }
        return c.string ?? at
    }
}

// MARK: Words

nonisolated extension Job {
    /// At the start of a line.
    var title: String { noun.prefix(1).uppercased() + noun.dropFirst() }
    /// Said where no server has a model for it.
    var nobody: String { self == .second ? "No model is set." : self == .research ? "Same as chat." : self == .live ? "No other server lists a live voice model." : "No other server lists \(self == .images ? "image" : noun) models." }
}
nonisolated enum ServerWords {
    static func join(_ l: [String]) -> String { l.count < 2 ? l.first ?? "" : l.dropLast().joined(separator: ", ") + " and " + l.last! }
    /// "Images need it."
    static func needs(_ jobs: [Job]) -> String {
        guard !jobs.isEmpty else { return "" }
        let all = join(jobs.map { $0 == .chat ? "chats" : $0.noun }), one = jobs.count == 1 && [.hear, .speak].contains(jobs[0])
        return all.prefix(1).uppercased() + all.dropFirst() + (one ? " needs it." : " need it.")
    }
    static func count(_ l: ModelList) -> String { l.models.isEmpty ? "no model list" : l.models.count == 1 ? "1 model" : "\(l.models.count) models" }
    static let lost = "Its key is deleted from this iPhone. Your chats stay."
    static let last = "Chats run on this server and no other one lists a chat model, so it cannot be removed."
    static let none = "Lists no model for this."
}

// MARK: A backup

/// The servers and jobs of a backup with those of this iPhone, whose keys stay. The rules are those of `withServersFrom` on Android.
nonisolated struct JoinedServers {
    private(set) var settings: Settings
    /// The id that each server of the file has here.
    private(set) var ids: [String: String] = [:]
    /// Jobs of the file whose server has them at a path of its own, which the iPhone does not know.
    private(set) var odd: [(server: String, job: Job)] = []

    /// `list` is what the server at an address was last seen to have.
    init(_ here: Settings, _ doc: BackupDoc, list: (String) -> ModelList?, newID: () -> String = Settings.newID) {
        // Those of the person stay as they are, because a file knows nothing of one.
        let computers = here.servers.filter { $0.computer != nil }, here = here.withoutComputers
        settings = here
        defer { settings.servers += computers }
        // A signed-out server has no key here, so there is nothing to keep.
        if !here.ready { settings.servers = []; settings.jobs = [:] }
        let had = settings
        var seen: Set<String> = []
        let copies = (doc.modelServers ?? []).compactMap { c -> BackupDoc.ModelServer? in
            guard !c.id.isEmpty, seen.insert(c.id).inserted else { return nil }
            // A plan has no address of its own. It is the one here of that name or id, or a new one that needs its sign-in.
            if c.login == ChatGpt.login {
                let here = had.servers.first { ChatGpt.owns($0.url) && ($0.id == c.id || $0.name == c.name) }
                return BackupDoc.ModelServer(id: c.id, name: c.name, url: here?.url ?? ChatGpt.address(newID()), keyed: true, typed: c.typed, paths: c.paths)
            }
            return Address.clean(c.url).map { at in BackupDoc.ModelServer(id: c.id, name: c.name, url: at.url, keyed: c.keyed, typed: c.typed, paths: c.paths) }
        }
        guard let ran = copies.first else {
            // A file from before there could be several brings names only.
            settings = here
            for (job, name) in [(Job.chat, doc.chatModel), (.images, doc.imageModel), (.hear, doc.sttModel), (.speak, doc.ttsModel)] where had.ready && list(had.main.url)?.models.contains(where: { $0.id == name }) == true {
                settings = settings.choosing(job, name == job.usual ? "" : name, on: had.main.id)
            }
            return
        }
        // Not when the main server here is another one of the file. Then the main one of the file is added like the rest.
        let swap = !copies.dropFirst().contains { Address.same($0.url, had.main.url) }, home = had.servers.isEmpty ? ModelServer.first : had.main.id
        for c in copies {
            if let there = had.server(at: c.url) ?? (c.id == ran.id && swap ? had.servers.first : nil) {
                ids[c.id] = there.id
                // A name that somebody gave wins over the one that the app gives.
                if Address.same(there.url, c.url), there.name == Settings.name(of: there.url), settings.nameProblem(c.name, there.id) == nil {
                    var new = there
                    new.name = c.name
                    settings = settings.putting(new)
                }
            } else {
                let id = c.id == ran.id && swap ? home : c.id != home && settings.server(c.id) == nil ? c.id : newID()
                ids[c.id] = id
                settings.servers.append(ModelServer(id: id, url: c.url, name: settings.free([c.name.isBlank ? Settings.name(of: c.url) : c.name]), needsKey: c.keyed ?? false))
            }
        }
        let first = ids[ran.id]!
        settings.servers = settings.servers.filter { $0.id == first } + settings.servers.filter { $0.id != first }
        settings.jobs = [:]
        for job in Job.allCases {
            let said = doc.jobs?[job.saved], to = copies.first { $0.id == said?.server } ?? ran, at = settings.server(ids[to.id]!)!
            let name = said?.model ?? "", now = had.pick(job)
            if to.paths?[(job == .second || job == .research ? Job.chat : job).saved] != nil, said != nil || (job != .second && job != .research) { odd.append((at.name, job)) } else if said != nil {
                // A name means something on the server that it was chosen for.
                if !had.ready || Address.same(at.url, to.url) || list(at.url)?.models.contains(where: { $0.id == name }) == true {
                    let typed = to.typed?.contains { $0.model == name && $0.job == job.saved } == true
                    settings = settings.choosing(job, AppModel.kept(job, name, at: at.url, typed: typed) ?? "", on: at.id)
                    continue
                }
                settings = settings.choosing(job, now.server == at.id ? now.model : "", on: at.id)
                continue
            }
            // What the file does not say stays as it is here.
            if now.server == first { settings = settings.choosing(job, now.model, on: first) }
        }
        // Setup asks for the key of the server that the chats run on.
        if !here.ready {
            var asked = settings.of(.chat)
            asked.needsKey = true
            settings = settings.putting(asked); settings.out = true
        }
    }
}
