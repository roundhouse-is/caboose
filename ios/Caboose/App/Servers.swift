import Foundation

/// What is known of each server, by its address: so what was learned of one never speaks for another, and one that moved starts anew.
@Observable final class ServerStates {
    struct State { var list: ModelList?, link = AppModel.Link.unknown, voices: [String] = [], tongues: [String: [String]] = [:], key = "", shut = false
        /// " It said: x" of a server that refuses the key, or blank.
        var said = ""
    }
    private var all: [String: State] = [:]
    private let defaults: UserDefaults
    /// One look at a time for each address.
    @ObservationIgnored fileprivate var looking: [String: Task<Void, Never>] = [:]

    private let secrets: Secrets

    init(_ defaults: UserDefaults, _ urls: [String], _ secrets: Secrets = Secrets()) {
        self.defaults = defaults; self.secrets = secrets
        func load<T: Decodable>(_ name: String) -> T? { defaults.data(forKey: name).flatMap { try? JSONDecoder().decode(T.self, from: $0) } }
        let lists: [String: ModelList] = load("lists") ?? [:]
        // An older version kept the list of its one server.
        let old: ModelList? = lists.isEmpty ? load("models") : nil
        var dropped = false
        for u in urls {
            let kept = lists[u] ?? (old?.url == u ? old : nil)
            let cleaned = kept.map { l -> ModelList in
                guard let checks = l.checks else { return l }
                let current = checks.filter(\.value.isCurrent)
                guard current.count != checks.count else { return l }
                dropped = true
                var next = l
                next.checks = current.isEmpty ? nil : current
                return next
            }
            all[u] = State(list: cleaned)
            open(u)
        }
        if dropped { save() }
    }
    subscript(_ url: String) -> State { all[url] ?? State() }
    private func open(_ url: String) {
        switch secrets.drawer(url, .server) {
        case .text(let k): all[url]?.key = k; all[url]?.shut = false
        case .gone: all[url]?.shut = false
        case .notNow: all[url]?.shut = true
        }
    }
    /// Looks again at each key that the Keychain did not give. Says which ones are there now.
    @discardableResult func again() -> [String] {
        let shut = all.filter(\.value.shut).map(\.key)
        shut.forEach(open)
        return shut.filter { !self[$0].shut }
    }

    /// What a service said about models it keeps for its own app stays when a new list comes.
    func set(_ url: String, list: ModelList) {
        var list = list
        if let checks = list.checks {
            let current = checks.filter(\.value.isCurrent)
            if current.count != checks.count { list.checks = current.isEmpty ? nil : current }
        }
        if let was = all[url]?.list, was.url == list.url {
            if list.closedUntil == nil { list.closedUntil = was.closedUntil }
            if list.checks == nil {
                let current = was.checks?.filter { id, c in c.isCurrent && list.models.contains { $0.id == id } }
                list.checks = current?.isEmpty == true ? nil : current
            }
            if let source = list.source, was.source == source {
                if list.probed == nil, let found = was.probed, !found.isEmpty {
                    list = list.marking(Dictionary(found.map { id in (id, was.models.first { $0.id == id }?.voices ?? []) }) { a, _ in a })
                }
                let voiced = Dictionary(was.models.compactMap { m -> (String, [String])? in
                    guard m.ttsProbed == true, let voices = m.voices, !voices.isEmpty,
                          let cur = list.models.first(where: { $0.id == m.id }),
                          cur.ttsProbed != true, cur.voices?.isEmpty != false else { return nil }
                    return (m.id, voices)
                }) { a, _ in a }
                if !voiced.isEmpty { list = list.markingVoices(voiced) }
            }
        }
        guard all[url]?.list != list else { return }
        all[url, default: State()].list = list; save()
    }
    func set(_ url: String, link: AppModel.Link, said: String = "") {
        if self[url].link != link { all[url, default: State()].link = link }
        if self[url].said != said { all[url, default: State()].said = said }
    }
    func set(_ url: String, voices: [String], tongues: [String: [String]] = [:]) { all[url, default: State()].voices = voices; all[url]?.tongues = tongues }
    func keep(_ key: String, for url: String) throws {
        // Blank says that nobody typed one, and the one that does not open now is kept.
        if key.isEmpty, self[url].shut { return }
        try secrets.keep(key, for: url, in: .server)
        all[url, default: State()].key = key; all[url]?.shut = false
    }
    func forget(_ url: String) {
        secrets.drop(url, in: .server)
        all[url] = nil; save()
    }
    private func save() {
        defaults.set(try? JSONEncoder().encode(all.compactMapValues(\.list)), forKey: "lists")
        defaults.removeObject(forKey: "models")
    }
}

/// What a look at an address found, with what a person said about it.
struct Reached: Equatable { var url: String, key: String, list: ModelList?, chat: String? }

extension AppModel {
    func list(of job: Job) -> ModelList? { states[settings.of(job).url].list }
    func link(of job: Job) -> Link { link(of: settings.of(job)) }
    func link(of s: ModelServer) -> Link { s.needsKey || states[s.url].shut ? .refused : states[s.url].link }
    func client(_ s: ModelServer) -> Server { Server(url: s.url, key: states[s.url].key, roundhouse: states[s.url].list?.roundhouse ?? true, name: s.computer != nil ? s.name : settings.label(s), accounts: chatGpt, list: states[s.url].list, shut: states[s.url].shut) }
    /// The key of a server that a person looks at again without typing one.
    func savedKey(_ url: String) throws -> String {
        states.again()
        if states[url].shut { throw KeyShut() }
        return states[url].key
    }
    /// Looks again at every secret that the Keychain did not give. The others are read each time they are needed.
    func reopen() {
        let open = states.again()
        for s in settings.servers where open.contains(s.url) { Task { await refresh(s) } }
        connections.again(); chatGpt.reopen(); kagi.reopen(); backups.drive.reopen()
    }
    func client(_ job: Job) -> Server { client(settings.of(job)) }

    /// At the start of a line.
    func called(_ s: ModelServer) -> String { let n = settings.label(s); return n.isEmpty ? s.service?.name ?? "Your server" : n }
    /// The line over a chat whose server is away. This line only: other status lines keep their own words.
    func chatAway(_ s: ModelServer) -> String {
        if !network { return "No internet." }
        if s.computer != nil, !states[s.url].said.isEmpty { return states[s.url].said }
        let list = states[s.url].list, n = s.name.trimmingCharacters(in: .whitespaces), host = Address.host(s.url)
        let automaticPort = URLComponents(string: s.url)?.port.map { "\(host):\($0)" }.map { n.caseInsensitiveCompare($0) == .orderedSame } ?? false
        let given = !n.isEmpty && !automaticPort && n.caseInsensitiveCompare(host) != .orderedSame && n.caseInsensitiveCompare(Settings.name(of: s.url, list?.program)) != .orderedSame
        if given { return "\(n) is not answering." }
        if list?.program != nil { return settings.servers.count > 1 && !n.isEmpty && !automaticPort ? "\(n) is not answering." : HomeWords.away }
        if settings.servers.count > 1 { return "\(host.isEmpty ? "Your server" : host) is not answering." }
        return "Your server is not answering."
    }
    /// The server of a job where it stands for a choice between it and the iPhone.
    func named(_ job: Job) -> String { jobName(job) }
    func notAnswering(_ s: ModelServer) -> String {
        let n = settings.label(s)
        return !n.isEmpty ? "\(n) is not answering." : states[s.url].list?.program == nil ? ServerError.unreachable.message : HomeWords.away
    }
    /// Said over a chat whose server does not take the key.
    var keyTrouble: String { keyWords(settings.of(.chat)) }
    private func keyWords(_ s: ModelServer) -> String {
        let n = settings.label(s)
        if ChatGpt.owns(s.url) { return s.needsKey ? "Sign in to ChatGPT again." : "ChatGPT said no. Open Settings to see why." }
        if states[s.url].shut { return KeyShut.words(n.isEmpty ? "key of your server" : "key of \(n)") }
        return s.needsKey ? "\(called(s)) needs its key." : (n.isEmpty ? "The server refused this key." : "\(n) refused its key.") + states[s.url].said
    }
    /// Said of a research that waits because `s` goes on refusing the key.
    func keyTrouble(_ s: ModelServer) -> String {
        if ChatGpt.owns(s.url) || states[s.url].shut || s.needsKey { return keyWords(s) }
        return ServerError.refused(401, "").by(settings.label(s)).message
    }
    /// Why a button for this job can do nothing now. Nil while its server may answer. With one server a message waits instead.
    func away(_ job: Job) -> String? {
        let s = settings.of(job)
        return settings.servers.count > 1 && states[s.url].link == .down ? notAnswering(s) : nil
    }
    /// Live hears, answers and speaks, each on the server with that job, or on the iPhone.
    var liveNeeds: String? {
        let hears = ear.ready || ear.attached && SystemEar.available && ear.can == .no
        let jobs: [Job] = (hears ? [] : [.hear]) + [.chat] + (phone.ready ? [] : [.speak])
        return settings.servers.count < 2 ? nil : jobs.first { link(of: $0) == .down }.map { "Live needs \(settings.of($0).name). It is not answering." }
    }

    // MARK: Who does what

    /// Whether a server has something for this job. A list that has not come hides nothing, and where only names are known a person has to have said one.
    func does(_ job: Job) -> Bool {
        let s = settings.of(job)
        if s.computer != nil && !ComputerAsServer.does(job) { return false }
        guard let l = states[s.url].list, !l.models.isEmpty || !l.roundhouse else { return s.service?.jobs.contains(job) ?? true }
        // One that talks in realtime reads aloud only when a person picked it, see `offered`.
        return l.models.isEmpty || !l.kinds ? !model(job).isEmpty : !l.models(for: job).isEmpty || l.offered(for: job).contains { $0.id == model(job) }
    }
    /// The jobs of a server now.
    func jobs(of s: ModelServer) -> [Job] { Job.allCases.filter { settings.of($0).id == s.id && ($0 == .chat || (($0 == .second || $0 == .research) ? !model($0).isEmpty : $0 == .live ? settings.jobs[Job.live.rawValue] != nil && can(.live, s) : does($0))) } }
    /// The models that a server has for a job. Where a list gives only names, every name may be one.
    func options(_ job: Job, _ s: ModelServer, _ list: ModelList? = nil) -> [ServerModel] {
        guard let l = list ?? states[s.url].list else { return [] }
        if job == .live { return ChatGpt.owns(s.url) ? [] : l.models(for: .live) }
        if job == .second { return seconds(l) }
        if job == .research { return l.models(for: .research) }
        return l.kinds || job == .chat || l.service?.jobs.contains(job) == false ? l.offered(for: job) : l.models
    }
    /// Whether a job can be given to a server.
    func can(_ job: Job, _ s: ModelServer, _ list: ModelList? = nil) -> Bool {
        if job == .live {
            guard !ChatGpt.owns(s.url), let l = list ?? states[s.url].list else { return false }
            return !l.models(for: .live).isEmpty
        }
        if s.computer != nil { return ComputerAsServer.does(job) }
        guard let l = list ?? states[s.url].list, !l.models.isEmpty else { return s.service?.jobs.contains((job == .second || job == .research) ? .chat : job) ?? true }
        return !options(job, s, l).isEmpty
    }
    /// The model that a job gets on a server whose list this is when nobody names one. Nil when a person has to.
    func usual(_ job: Job, _ url: String, _ list: ModelList?) -> String? {
        switch job {
        case .second, .research, .live: return nil
        case .chat: let m = chat(at: url, list).model; return m.isEmpty ? nil : m
        default:
            guard let list else { return job.usual }
            let there = list.models(for: job).map(\.id)
            return there.contains(job.usual) ? job.usual : there.first
        }
    }
    /// The same for a job that moves and has a model: that one stays when the new server has it too.
    func moving(_ job: Job, to s: ModelServer) -> String? {
        let now = settings.pick(job).model, list = states[s.url].list
        if job == .live {
            let there = options(.live, s)
            if !now.isEmpty, there.contains(where: { $0.id == now }) { return now }
            return there.isEmpty ? nil : ""
        }
        if !now.isEmpty, list == nil || options(job, s).contains(where: { $0.id == now }) { return now }
        return usual(job, s.url, list)
    }
    /// The server under a job that runs on another one than chats do, else blank. Nobody has a job that says "Same as chat".
    func place(_ job: Job) -> String {
        let s = settings.of(job)
        return s.id == settings.of(.chat).id || (job == .second || job == .research) && model(job).isEmpty ? "" : settings.label(s)
    }
    /// "Now: auto on Studio", or that nobody does it.
    func now(_ job: Job) -> String {
        let m = model(job)
        return m.isEmpty || job != .chat && !does(job) ? job.nobody : settings.of(job).computer != nil ? "Now: \(settings.of(job).name)" : "Now: \(m) on \(settings.of(job).name)"
    }
    /// Said of a model that was chosen and is not there any more, while another one of its kind does the job.
    func gone(_ job: Job) -> String? {
        let chosen = settings.pick(job).model, m = model(job)
        if job == .live {
            guard !chosen.isEmpty, let l = states[settings.of(.live).url].list else { return nil }
            let note = RealtimePicker.resolve(l.models.filter { !l.closed($0.id) }, picked: chosen).note
            return note.isEmpty ? nil : note
        }
        if job == .research, !chosen.isEmpty, let l = states[settings.of(.research).url].list, !l.models.isEmpty, !l.models(for: .research).contains(where: { $0.id == chosen }) {
            return "\(chosen) is not listed, so research uses your chat model."
        }
        return job == .chat || job == .second || job == .research || chosen.isEmpty || m.isEmpty || m == chosen ? nil : "\(chosen) is not listed. Using \(m) for now."
    }

    /// The lamp and the line of a server.
    func status(_ s: ModelServer) -> (light: Link, words: String) {
        let jobs = jobs(of: s), why = settings.servers.count > 1 && !jobs.isEmpty ? " " + ServerWords.needs(jobs) : "", used = settings.inUse.contains { $0.id == s.id }
        if s.needsKey { return (.refused, ChatGpt.owns(s.url) ? "Signed out.\(why)" : "Needs its key.\(why)") }
        if states[s.url].shut { return (.refused, "Its key does not open right now.\(why)") }
        if ChatGpt.owns(s.url), states[s.url].link == .refused { return (.refused, "ChatGPT said no.\(why)") }
        if !used { return (.unknown, settings.spares[s.url]?.isEmpty == false ? Spare.role : "Not used") }
        return switch states[s.url].link {
        case .ok: (.ok, states[s.url].list.map { "Connected, \(ServerWords.count($0))" } ?? "Connected")
        case .checking: (.checking, "Checking")
        case .down: (.down, why.isEmpty ? "Not answering" : "Not answering.\(why)")
        case .refused: (.refused, why.isEmpty && states[s.url].said.isEmpty ? "Refused its key" : "Refused its key.\(states[s.url].said)\(why)")
        // The chats run there, so it is asked, and its own line says the rest.
        case .unknown: s.computer != nil ? (.checking, "Checking") : (.unknown, "Not checked")
        }
    }

    // MARK: Connecting

    /// Takes what setup found, or a new address or key of the server `id`, which is that of the chats when none is named.
    func connect(_ r: Reached, to id: String? = nil) throws {
        var s = settings
        let chats = s.of(.chat), known = s.server(at: r.url)
        try states.keep(r.key, for: known?.url ?? r.url)
        if var here = known {
            here.needsKey = false
            s = s.putting(here)
            if id == nil, here.id != chats.id { s = s.choosing(.chat, "", on: here.id) }
        } else if let was = id.map({ s.server($0) ?? chats }) ?? (s.ready || s.servers.count == 1 ? chats : nil), !was.id.isEmpty {
            states.forget(was.url); s.spares[was.url] = nil
            if was.url != r.url { leavePlan(was.url, forget: true) }
            var new = was
            new.url = r.url; new.needsKey = false
            if was.name == Settings.name(of: was.url) || HomeProgram.allCases.contains(where: { $0.label == was.name }) { new.name = s.removing(was.id).freeName(r.url, r.list?.program) }
            // Another server has other models and other voices.
            for job in Job.allCases where s.pick(job).server == was.id { s.jobs[job.rawValue]?.model = "" }
            if s.of(.speak).id == was.id { s.voice = "" }
            s.jobs = s.jobs.filter { $0.value != JobPick() }
            s = s.putting(new)
        } else {
            // Nobody went on with the server of a backup, so the chats go to the one that came instead.
            let new = ModelServer(id: s.servers.isEmpty ? ModelServer.first : Settings.newID(), url: r.url, name: s.freeName(r.url, r.list?.program))
            if s.servers.isEmpty { s.jobs = [:]; s.voice = "" }
            s = s.putting(new).choosing(.chat, "", on: new.id)
        }
        let at = (known?.url ?? r.url)
        if let chat = r.chat { s = s.choosing(.chat, Self.kept(.chat, chat, at: at, typed: Self.typed(chat, r.list)) ?? "", on: s.of(.chat).id) }
        s.out = false
        // The list first: as soon as the server has a job, the screens ask what it can do.
        settled(at, r.list)
        settings = s
        if let sv = settings.server(at: at) { probeRealtime(sv, states[at].list ?? r.list) }
        learnVoices(at)
    }
    /// The server of the first run is connected, and the new chat carries one green line about what works.
    func connectFromSetup(_ r: Reached) throws { try connect(r); settings.connectedLine = true }
    func connect(url: String, key: String, list: ModelList?, chatModel: String?) throws { try connect(Reached(url: url, key: key, list: list, chat: chatModel)) }
    private func settled(_ url: String, _ list: ModelList?) { if let list { states.set(url, list: list); newList(url) }; states.set(url, link: .ok) }

    /// Adds a server with the jobs it was given. Giving them is the consent: from now on it gets what they need.
    func add(_ r: Reached, name: String, jobs: [Job: String]) throws {
        try states.keep(r.key, for: r.url)
        let new = ModelServer(id: settings.servers.isEmpty ? ModelServer.first : Settings.newID(), url: r.url, name: name.trimmingCharacters(in: .whitespaces))
        settled(r.url, r.list)
        settings = jobs.reduce(settings.putting(new)) { s, j in s.choosing(j.key, Self.kept(j.key, j.value, at: r.url, typed: Self.typed(j.value, r.list)) ?? "", on: new.id) }
        // What the page began is taken up again where it ran out of time, as with a model that still loads. Nothing else goes there now.
        if let list = r.list, RealtimeProbe.shared.looked(r.url, list, key: r.key) { probeRealtime(new, list) }
        learnVoices(r.url)
    }
    func rename(_ s: ModelServer, _ name: String) {
        guard settings.nameProblem(name, s.id) == nil, var new = settings.server(s.id) else { return }
        new.name = name.trimmingCharacters(in: .whitespaces)
        settings = settings.putting(new)
    }

    /// Where the jobs of a server go when it is removed: to the first other server that lists a model for it, the main one before the rest.
    /// Nil where there is none. A blank model of the chats means that a person picks one there.
    func moves(from s: ModelServer) -> [(job: Job, to: JobPick?)] {
        let others = settings.servers.filter { $0.id != s.id && !$0.needsKey }
        return jobs(of: s).map { job in
            (job, (job == .second || job == .live) ? nil : others.lazy.compactMap { o -> JobPick? in
                guard let l = self.states[o.url].list, l.kinds || job == .chat, !l.models(for: job).isEmpty else { return nil }
                return JobPick(server: o.id, model: self.usual(job, o.url, l) ?? "")
            }.first)
        }
    }
    func remove(_ s: ModelServer, _ moves: [Job: JobPick]) {
        var all = moves
        // The usual chat model is nobody's choice there either.
        if let to = all[.chat], let o = settings.server(to.server) { all[.chat]?.model = Self.kept(.chat, to.model, at: o.url, typed: false) ?? "" }
        settings = settings.removing(s.id, all)
        states.forget(s.url); settings.spares[s.url] = nil
        leavePlan(s.url, forget: true)
    }
    /// Deletes the key of the only server. Chats and memory stay, and setup offers its address again.
    func signOut() {
        settings.out = true
        for i in settings.servers.indices { leavePlan(settings.servers[i].url, forget: false); states.forget(settings.servers[i].url); settings.servers[i].needsKey = true }
    }
    /// Ends the sign-in of one ChatGPT plan among several. Its jobs wait for the next one.
    func signOut(_ s: ModelServer) {
        leavePlan(s.url, forget: false)
        var out = s
        out.needsKey = true
        settings = settings.putting(out)
    }

    /// A computer of the person said by itself how it stands.
    func hears(_ s: ModelServer, _ found: Checked) {
        guard settings.server(s.id)?.url == s.url else { return }
        switch found {
        case .listed(let list): states.set(s.url, link: .ok); states.set(s.url, list: list)
        case .waits(let said): states.set(s.url, link: .down, said: said)
        default: break
        }
    }
    /// A computer that is not connected any more is no server either. A file that does not open now says nothing about that.
    func settleComputers(_ shelf: ComputerShelf = .shared, on: Bool = ComputerSwitch.on) {
        // A file that cannot be read or was damaged says nothing about who is connected.
        guard settings.servers.contains(where: { $0.computer != nil }), !on || shelf.connected != nil else { return }
        let names = on ? ComputerAsServer.names(shelf.liveComputers) : [:]
        let new = ComputerAsServer.settled(settings, on ? shelf.connected ?? [] : [], names: names)
        if new != settings { settings = new }
    }

    // MARK: Looking

    /// Asks every server with a job whether it is there and what it has, and waits for the one that chats run on. `quiet` leaves what is said
    /// about one that is away until it answers.
    func refresh(quiet: Bool = false) async {
        guard ready else { return }
        let chats = settings.of(.chat)
        for s in settings.inUse where s.id != chats.id { Task { await refresh(s, quiet: quiet) } }
        await refresh(chats, quiet: quiet)
    }
    /// Some server with a job is away.
    var missing: Bool { settings.inUse.contains { link(of: $0) == .down } }
    func lookAgain() async {
        for s in settings.inUse where link(of: s) == .down { Task { await refresh(s, quiet: true) } }
        lookForSpare()
    }
    func refresh(_ s: ModelServer, quiet: Bool = false) async {
        guard ready, !s.needsKey else { return }
        if let running = states.looking[s.url] { return await running.value }
        if !quiet || states[s.url].link != .down { states.set(s.url, link: .checking) }
        let running = Task { await look(s) }
        states.looking[s.url] = running
        await running.value
        states.looking[s.url] = nil
    }
    private func look(_ s: ModelServer) async {
        states.again()
        guard !states[s.url].shut else { return states.set(s.url, link: .unknown) }
        let at = s.url, key = states[at].key, found = await client(s).look()
        // The address or the key can be another one by now.
        guard settings.server(s.id)?.url == at, states[at].key == key, ready else { return }
        switch found {
        case .notAllowed(let said, key: true): states.set(at, link: .refused, said: said)
        case .listed(let new): states.set(at, link: .ok); states.set(at, list: new); newList(at)
            // One that has no job, such as a spare, is asked for its list at most.
            if settings.inUse.contains(where: { $0.id == s.id }) { probeRealtime(s, states[at].list) }
        // An empty list never replaces one with models: the server may only be starting.
        // What it does not allow can be the list alone. A chat says so when it is refused too.
        // A proxy or a tunnel answers in the place of a server that is off.
        case .trouble(502...504): states.set(at, link: .down)
        case .noList, .empty, .trouble, .notAServer, .notAllowed: states.set(at, link: .ok)
        case .refused, .needsKey, .noPlan, .badKey: states.set(at, link: .refused)
        case .noAnswer, .noName, .shut: states.set(at, link: .down)
        case .waits(let said): states.set(at, link: .down, said: said)
        }
        if states[at].link == .ok { await voices(at) }
    }
    /// Starts the background search for a realtime model when the list states nothing, or states what the list says and needs no probe.
    /// `found` gets the list with the marks, also for a server that is only being added; one that is there already keeps them.
    func probeRealtime(_ s: ModelServer, _ list: ModelList?, key given: String? = nil, found: ((ModelList) -> Void)? = nil) {
        guard let list, !list.models.isEmpty, s.computer == nil else { return }
        let at = s.url, key = given ?? states[at].key
        var latest = list
        RealtimeProbe.shared.consider(s, list, key: key, apply: { [weak self] talks, source in
            latest = latest.marking(talks)
            found?(latest)
            guard let self, self.settings.server(at: at) != nil, self.states[at].key == key,
                  let cur = self.states[at].list, (cur.source ?? RealtimeProbeRules.fingerprint(cur.models)) == source else { return }
            self.states.set(at, list: cur.marking(talks))
        }, applyVoices: { [weak self] voiced, source in
            latest = latest.markingVoices(voiced)
            found?(latest)
            guard let self, self.settings.server(at: at) != nil, self.states[at].key == key,
                  let cur = self.states[at].list, (cur.source ?? RealtimeProbeRules.fingerprint(cur.models)) == source else { return }
            self.states.set(at, list: cur.markingVoices(voiced))
        })
    }
    private func learnVoices(_ url: String) { Task { await voices(url) } }
    private func voices(_ url: String) async {
        let s = settings.of(.speak)
        guard s.url == url, does(.speak) else { return }
        let v = await client(s).voices()
        if !v.isEmpty { states.set(url, voices: v.map(\.id), tongues: Dictionary(v.map { ($0.id, $0.languages) }) { a, _ in a }) }
    }
}
