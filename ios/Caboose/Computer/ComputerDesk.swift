import Foundation

/// A folder that this phone may see at the computer, as the pages show it.
nonisolated struct SharedFolder: Equatable, Sendable, Identifiable {
    /// `since` is when the computer noticed.
    struct Gone: Equatable, Sendable { let since: Int? }
    let id: ComputerId, name: String, files: Int
    /// It is not there now, such as one on a disk that was pulled out.
    var away: Gone?
}

/// A line that notices by itself when something is different at the computer.
nonisolated protocol ComputerChanges: Sendable {
    /// The live line. `heard` gets the whole state first and then everything that happens, so nothing falls between a look and the wait. It
    /// returns when the computer ends it, and throws when the line breaks. `after` is the last number of news that was seen.
    func live(_ contract: Int, after: Int, heard: @escaping @MainActor (ComputerLive) async throws -> Void) async throws
    /// Returns when the computer may stand otherwise than at the last answer of this line, such as when a line that broke is open again. It goes
    /// on dialing.
    func changed() async throws
}

/// The computers of this phone, as the pages and the row in Settings show them.
@Observable final class ComputerShelf {
    static let shared = ComputerShelf(.shared)
    /// Nil until they are read. A file that cannot be read is `failed`, which is not the same as none.
    private(set) var computers: [KnownComputer]?
    private(set) var failed = false
    private(set) var lostOne = false
    /// The computers that are connected. Nil when the file does not say: it was not read, cannot be, or lost one, and that is for the person to hear first.
    var connected: Set<ComputerId>? { failed || lostOne ? nil : computers.map { Set($0.map(\.id)) } }
    /// Something that the next page says once.
    var note = ""
    /// Another one each time the first page starts anew.
    var round = 0
    /// One is being taken off this phone.
    private(set) var leaving = false
    /// That did not work.
    var fault = false
    @ObservationIgnored let store: ComputerStore
    @ObservationIgnored private var desks: [ComputerId: ComputerDesk] = [:]

    @ObservationIgnored private let line: (ComputerId, String) -> (any ComputerLine)?
    /// Hears of each work whose end is whole on this phone.
    @ObservationIgnored var ended: (ComputerId, ComputerWork) -> Void = { _, _ in }
    /// What this phone says of itself, from what the connected computers are like, see `AppModel.says`. Nil while no app model is open.
    var says: ([ComputerDesk.View]) -> PhoneSays? = { _ in nil }
    private var saying: PhoneSays { says((computers ?? (try? store.book.computers) ?? []).map { desk($0.id).view }) ?? PhoneSays() }

    init(_ store: ComputerStore, line: @escaping (ComputerId, String) -> (any ComputerLine)? = { ComputerBuild.line($0, $1) }) { self.store = store; self.line = line }

    /// Each time the app comes to the front, see `ComputerDesk.wake`. A file that cannot be read now waits for the next time.
    func wake() async {
        let going = ((try? store.book.computers) ?? []).map { c in Task { await desk(c.id).wake() } }
        for t in going { await t.value }
    }

    func load() {
        do { computers = try store.book.computers; lostOne = try store.lostOne; failed = false } catch { computers = []; failed = true }
    }
    /// A page has said that one was damaged.
    func toldLost() { try? store.toldLost() }

    /// `again` is the one that the person connects again. The list has the new one as soon as it is connected, however the page is left then.
    func pairing(_ meeting: any ComputerMeeting, again: ComputerId? = nil) -> ComputerPairing {
        ComputerPairing(store, meeting, line: line, now: { Int(Date().timeIntervalSince1970) }, again: again) { [weak self] id in
            guard let self else { return }
            load()
            Task { await self.desk(id).refresh() }
        }
    }

    /// Takes it off this phone. False when the computer does not know that yet, and nil when it did not work.
    func leave(_ id: ComputerId) async -> Bool? {
        guard !leaving else { return nil }
        leaving = true; fault = false
        defer { leaving = false }
        do { return try await desk(id).disconnect() } catch { fault = true; return nil }
    }

    /// One for each computer, so that every page shows the same.
    func desk(_ id: ComputerId) -> ComputerDesk {
        if let desk = desks[id] { return desk }
        let desk = ComputerDesk(store, id, line: line, ended: { [weak self] in self?.ended($0, $1) }, hasKey: { await (ComputerBuild.pickKey ?? PhonePickKey()).kept(id) }, says: { [weak self] in self?.saying ?? PhoneSays() }, now: { Int(Date().timeIntervalSince1970) })
        desks[id] = desk
        return desk
    }
    /// The connected computers with any newer state already heard on their desks.
    var liveComputers: [KnownComputer] {
        guard let computers else { return [] }
        return computers.map { desk($0.id).view.computer ?? $0 }
    }
    func name(_ id: ComputerId) -> String {
        guard let i = computers?.firstIndex(where: { $0.id == id }) else { return ComputerWords.name(nil) }
        return ComputerPageWords.names(liveComputers)[i]
    }

    /// The row in Settings. Blank until the computer was asked.
    func setting(network: Bool) -> ComputerWords.Setting {
        guard let computers, !failed else { return .init(value: "") }
        if computers.isEmpty { return .init(value: ComputerPageWords.needs) }
        guard computers.count == 1 else { return ComputerWords.setting(computers.map { _ in .ready }) }
        return ComputerPageWords.setting(desk(computers[0].id).view, network: network, now: Int(Date().timeIntervalSince1970))
    }
}

/// What the pages know of one connected computer, and what they do there. What it said last stays when it is not reached.
@Observable final class ComputerDesk {
    enum Reach: Sendable {
        /// Not heard since the app started.
        case asking
        case here, notHere, updatePhone, updateComputer
        /// See `ComputerNotVerified`.
        case notChecked
        /// See `ComputerTooMuch`.
        case later
        /// It answers, and the answer cannot be read or could not be written down here.
        case failed

        /// The same for somebody who wanted something of it.
        var said: Said { switch self { case .notChecked: .notChecked; case .later: .later(seconds: nil); case .updatePhone, .updateComputer, .failed: .failed; case .asking, .here, .notHere: .notReached } }
    }

    struct View {
        /// Nil when it is not connected any more.
        var computer: KnownComputer?
        var key = KeyIs.gone, reach = Reach.asking
        /// It may have a new key, and then only a new code helps: it could not be checked for more than a day, or at the third try by hand.
        var anew = false

        /// Only connecting it again helps, and trying again does not.
        var out: Bool { key == .gone || computer.map { $0.access != .in && $0.access != .waiting } ?? true }
        var can: Set<ComputerCan> { ComputerCan.offered(computer?.state?.can ?? []) }
        /// Nil as long as the computer has not said them, which is not the same as none.
        var folders: [SharedFolder]? { computer?.state?.folders.map { SharedFolder(id: $0.folder, name: ComputerText.clean($0.name, ComputerText.name), files: $0.files, away: $0.away.map { .init(since: $0.since.map { Int($0) }) }) } }
        /// What the computer asks this phone and waits for. The phone answers no question yet, so the pages say what to do instead.
        func question(_ now: Int) -> ComputerAskAbout? { reach == .here && computer?.access == .in ? computer?.state?.asks.first { $0.until > now }?.about : nil }
        /// Whether this phone may fetch any file, which only somebody at the computer switches. Nil when this computer has no such thing.
        var allFiles: Bool? { if can.contains(.fetch), case .ownThings(let mine)? = computer?.state?.you.may { mine.fetch } else { nil } }
        /// The services that this phone said no to.
        var refused: [ComputerService] { WhoAnswers.refused(computer?.state) }
        /// Where the person signed in there, nil when this computer cannot say it or has not yet.
        var sites: [ComputerSignIn]? { can.contains(.signIns) ? computer?.sites : nil }
        var reached: Bool { reach != .notHere && reach != .notChecked && reach != .later }
        /// Nothing new begins during it.
        func pause(_ now: Int) -> ComputerDesk.Said? { if case .paused(let until)? = standing(network: true, now: now) { .paused(until: until) } else { nil } }
        func standing(network: Bool, now: Int, turn: ComputerTurn? = nil) -> Standing? { computer.map { Standing.of($0, network: network, connected: reached, turn: turn, key: key, now: now) } }
    }

    /// What came of something that the person asked for.
    enum Said: Equatable, Sendable {
        case done
        /// The computer has a file ready, and its bytes come next.
        case ready(ComputerParcel)
        /// This phone was taken out there.
        case removed
        /// The disk of the computer is full.
        case noSpaceThere
        /// More than a computer takes at once.
        case tooLarge
        /// `more` asks for the next page.
        case page([ComputerItem], more: String?)
        case found(ComputerFound)
        /// This phone may not fetch any file, see `View.allFiles`.
        case notSwitchedOn
        /// The computer has let go of what it found.
        case tooOld
        /// The person did not say with face, finger or code that it is them.
        case notConfirmed
        /// This phone may not see the folder any more.
        case notAllowed
        case folderAway(since: Int?)
        /// A folder in it that is gone.
        case notThere
        case paused(until: Int?)
        case later(seconds: Int?)
        case notReached, notChecked, failed

        var isPause: Bool { if case .paused = self { true } else { false } }
        /// Whether the same may come to something else in a moment.
        var again: Bool { self != .notAllowed && self != .notThere && self != .removed && self != .tooLarge && self != .notSwitchedOn && self != .tooOld }
    }

    private(set) var view: View
    /// The person asked for a try, and it is under way.
    private(set) var trying = false
    /// How many times a new line to it began while a page is open. What broke off with the one before can go on then.
    private(set) var greeted = 0
    /// How many files were asked for that are not there any more. A list from before one of them is old.
    private(set) var missing = 0
    let id: ComputerId
    private let store: ComputerStore, line: (ComputerId, String) -> (any ComputerLine)?, bound: Duration, now: () -> Int
    /// So long the computer keeps an answer for a phone that is away.
    private let kept: Duration
    /// Hears of each work whose end is whole on this phone.
    private let ended: (ComputerId, ComputerWork) -> Void
    /// The key of this phone at this computer, see `PickKey.kept`. Without it the computer hears what the app can use only with a search.
    private let hasKey: (() async -> KeptPickKey?)?
    /// What this phone says of itself, see `PhoneLacks`. Without it the computer hears nothing of that.
    private let says: (() -> PhoneSays)?

    /// `bound` is the longest that one answer may take, see `ComputerBound`.
    /// Its name, told apart from another computer with the same one, as on its page.
    var name: String {
        guard let all = try? store.book.computers, let i = all.firstIndex(where: { $0.id == id }) else { return ComputerWords.name(nil) }
        return ComputerPageWords.names(all)[i]
    }

    init(_ store: ComputerStore, _ id: ComputerId, line: @escaping (ComputerId, String) -> (any ComputerLine)?, bound: Duration = ComputerBound.answer, kept: Duration = ComputerBound.kept, ended: @escaping (ComputerId, ComputerWork) -> Void = { _, _ in }, hasKey: (() async -> KeptPickKey?)? = nil, says: (() -> PhoneSays)? = nil, now: @escaping () -> Int) {
        self.hasKey = hasKey; self.says = says; self.ended = ended; self.kept = kept; self.store = store; self.id = id; self.line = line; self.bound = bound; self.now = now
        view = View(computer: try? store.book[id], key: (try? store.keyIs(id)) ?? .notNow)
        if says != nil { Task { await tells() } }
    }

    @ObservationIgnored private var last: Task<Void, Never>?
    @ObservationIgnored private var asking = 0
    /// One look at a time, in the order in which they were asked for, so that a slow one never writes over a newer one.
    private func inRow<T: Sendable>(_ work: @escaping () async -> T) async -> T {
        let before = last
        let mine = Task { await before?.value; return await work() }
        last = Task { _ = await mine.value }
        asking += 1
        defer { asking -= 1 }
        return await withTaskCancellationHandler { await mine.value } onCancel: { mine.cancel() }
    }

    /// The app came to the front. A computer cannot call a phone, so one that was put back there hears of it only by asking. A computer that is
    /// connected is not asked, and one that is being asked is not asked twice.
    func wake() async { if asking == 0, view.reach != .here || view.computer?.access != .in { await refresh() } }

    /// The tries by hand that could not check it, since it was checked last.
    @ObservationIgnored private var tries = 0

    /// Asks the computer anew. `byHand`: the person wants that. More taps while such a try is under way are the same try.
    func refresh(byHand: Bool = false) async {
        if byHand { if trying { return }; trying = true }
        defer { if byHand { trying = false } }
        await inRow { await self.ask(byHand) }
    }

    private func ask(_ byHand: Bool) async {
        guard let known = try? store.book[id] else { view = View(); return }
        let line = open()
        var reach = Reach.notHere, use: Int?
        if let line {
            let heard = await hear(known.pairing) {
                let hello = try await self.greet(line, known.pairing)
                guard let contract = hello.contract else { return hello }
                guard let state = try await self.bounded({ try await line.state(contract) }) else { return Greeting(reach: .failed) }
                try self.write(known.pairing) { _ = $0.hears(self.id, .state(state), now: self.now()) }
                early = []
                use = contract; sitesOld = true
                return hello
            }
            guard let heard else { return }
            reach = heard.reach
        }
        show(reach, known.pairing, byHand: byHand)
        if let line, let use { introduces(line, known.pairing, use); settles(line, known.pairing, use); lists(line, known.pairing, use) }
    }

    /// Somebody is on the live line. One line is enough for all who watch.
    private var watched = false
    /// The works whose end came over the live line, and their news not yet. Without the number of those the computer does not hear that the end is here.
    @ObservationIgnored private var early = Set<ComputerId>()
    /// Goes on until the page is closed, and shows each thing that happens there. An answer that is awaited already will do.
    func watch() async {
        while watched { guard await until({ !self.watched }) else { return } }
        watched = true
        defer {
            watched = false
            // Who watched has gone when the end came, and nobody hears its news any more.
            if !early.isEmpty { early = []; Task { await refresh() } }
        }
        await stay()
    }

    /// Waits until it `is` so. False when nobody waits any more.
    func until(_ so: @escaping () -> Bool) async -> Bool {
        while !Task.isCancelled {
            let (changes, tell) = AsyncStream.makeStream(of: Void.self)
            if withObservationTracking({ so() }, onChange: { tell.yield(); tell.finish() }) { return true }
            for await _ in changes {}
        }
        return false
    }

    private func stay() async {
        if asking > 0 { await last?.value } else if !(open() is any ComputerChanges) { await refresh() }
        while !Task.isCancelled, let line = open(), let news = line as? any ComputerChanges {
            await follow(line, news)
            if view.reach == .here, view.computer?.access != .in { try? await ComputerBound.within(ComputerBound.out) { try await news.changed() } }
            else { do { try await news.changed() } catch { return } }
        }
    }

    private final class Once { var came = false }
    /// Greets it, and then stays on the live line until that ends.
    private func follow(_ line: any ComputerLine, _ news: any ComputerChanges) async {
        guard let known = try? store.book[id] else { return }
        let hello = await inRow {
            let hello = await self.hear(known.pairing) { try await self.greet(line, known.pairing) }
            if let hello, hello.contract == nil { self.show(hello.reach, known.pairing) }
            return hello
        }
        guard let contract = hello?.contract else { return }
        greeted += 1; sitesOld = true
        introduces(line, known.pairing, contract)
        let after = (try? store.book[id])??.seen ?? 0, once = Once()
        let end = await hear(known.pairing) {
            let work = Task {
                try await news.live(contract, after: after) { message in
                    once.came = true
                    try await self.inRow { self.took(message, known.pairing) }.get()
                    if case .turn = message {} else { self.settles(line, known.pairing, contract); self.lists(line, known.pairing, contract) }
                }
            }
            let late = Task { try await Task.sleep(for: self.bound); if !once.came { work.cancel() } }
            defer { late.cancel() }
            try await withTaskCancellationHandler { try await work.value } onCancel: { work.cancel() }
            return Greeting(reach: .here)
        }
        guard let end else { return }
        if end.reach != .here || (try? store.keyIs(id)) == .gone { await inRow { self.show(end.reach, known.pairing) } }
    }
    private func took(_ message: ComputerLive, _ pairing: String) -> Result<Void, any Error> {
        do { try write(pairing) { _ = $0.hears(self.id, message, now: self.now()) } } catch { return .failure(error) }
        switch message {
        case .state: early = []
        case .work(let w): if WorkRules.isOver(w) { early.insert(w.work) }
        case .news(let n):
            newest = max(newest, Int(n.n))
            if case .workEnded(let end) = n.news { early.remove(end.work) }
            if case .websitesChanged = n.news { sitesOld = true }
        default: break
        }
        show(.here, pairing)
        if case .turn(let t) = message, t.request == onScreen { turn = t }
        return .success(())
    }

    private func show(_ reach: Reach, _ pairing: String, byHand: Bool = false) {
        let at = now()
        if reach == .notChecked {
            if byHand { tries += 1 }
            // Disconnected in between, or the disk is full: the next look counts then.
            try? store.change(id, pairing) { $0.notChecked(id, now: at) }
        } else if reach != .notHere, reach != .later { tries = 0 }
        // Disconnected or connected anew in between.
        let computer = try? store.book[id], long = computer?.unchecked.map { at - $0 > Since.day } ?? false
        view = View(computer: computer, key: (try? store.keyIs(id)) ?? .notNow, reach: reach, anew: reach == .notChecked && (tries >= 3 || long))
    }

    // MARK: Jobs

    /// The newest news of the live line, which the state of before does not know.
    @ObservationIgnored private var newest = 0
    @ObservationIgnored private var settling: Task<Void, Never>?
    /// Brings the end of each work onto the phone, and tells the computer so. Only then it lets go of them, and it takes no new work while 20 wait
    /// for that. Nothing else of the news is lost with it: what is still so stands in the state.
    private func settles(_ line: any ComputerLine, _ pairing: String, _ contract: Int) {
        let before = settling
        settling = Task { await before?.value; try? await settle(line, pairing, contract) }
    }
    private func settle(_ line: any ComputerLine, _ pairing: String, _ contract: Int) async throws {
        guard let c = try store.book[id], c.pairing == pairing, let state = c.state else { return }
        let over = state.works.filter(WorkRules.isOver)
        if over.isEmpty, c.ends.isEmpty, c.seen <= c.confirmed { return }
        let works = store.works(id, pairing), store = store, id = id, bound = bound
        let ends = WorkEnds(works: works, now: now, state: { try store.book[id]?.state?.works }) { work, after in
            try await ComputerBound.within(bound) { try await line.call(contract, .showList(.init(work: work, after: after))) }
        }
        var all = true
        for work in over {
            let new = try works[work.work]?.whole != true
            guard case .here = try await ends.fetch(work.work, work) else { all = false; continue }
            if new, let end = try works[work.work]?.end { ended(id, end) }
        }
        if all { let news = max(Int(state.news), newest); try store.change(id, pairing) { $0.shown(id, news: news) } }
        let at = now()
        _ = try await ComputerCatchUp.settle(store, id, pairing, contract, line, { at })
        await changes(pairing) { _ in }
    }

    /// The websites there may be others than the ones that are kept.
    @ObservationIgnored private var sitesOld = true
    @ObservationIgnored private var listing: Task<Void, Never>?
    /// The list of the websites comes by asking alone. The news of a change names none of them.
    private func lists(_ line: any ComputerLine, _ pairing: String, _ contract: Int) {
        let before = listing
        listing = Task {
            await before?.value
            guard sitesOld, let c = try? store.book[id], c.pairing == pairing, c.state?.can.contains(ComputerCan.signIns.rawValue) == true else { return }
            sitesOld = false
            do { _ = await has(try await bounded { try await line.call(contract, .showWebsites) }, pairing) } catch { sitesOld = true }
        }
    }
    private func has(_ result: ComputerCallResult?, _ pairing: String) async -> Bool {
        guard case .websites(let list)? = result else { return false }
        await changes(pairing) { $0.signedIn(self.id, list.sites) }
        return true
    }

    /// The websites as they are there now. Anything but `.done` says why the ones of before are still there.
    func askSites() async -> Said {
        guard let pairing = try? store.book[id]?.pairing else { return .removed }
        let heard = await hear(.showWebsites)
        return await has(heard.result, pairing) ? .done : heard.said
    }

    /// What the computer has kept of a work, also when it has let go of it.
    func work(_ work: ComputerId) -> ComputerWork? {
        guard let c = view.computer else { return nil }
        return (try? store.works(id, c.pairing)[work])?.end ?? c.state?.works.first { $0.work == work }
    }

    /// `result` is nil when no answer came, and then `said` says why.
    struct Heard { let result: ComputerCallResult?, said: Said }
    /// A call whose whole answer counts. A work that comes with it stands in the `view` before this returns.
    func hear(_ call: ComputerCall, within: Duration? = nil) async -> Heard {
        var result: ComputerCallResult?
        let pairing = try? store.book[id]?.pairing, store = store, id = id, at = now()
        let said = await withLine(within: within.map { min($0, bound) }) { line, number in
            result = try await self.bounded(within: within) {
                if case .start(let start) = call, let pairing { return try await WorkStarts(store: store, computer: id, pairing: pairing, contract: number, line: line, now: { at }).start(start) }
                return try await line.call(number, call)
            }
            return Self.said(result, inside: true, away: nil)
        }
        if case .work(let work)? = result, let pairing { await changes(pairing) { $0.has(id, work) } }
        return Heard(result: result, said: said)
    }

    /// Which cards of which work were answered here. Nil when it is not connected any more.
    func answers() -> CardAnswers? {
        guard let c = try? store.book[id] else { return nil }
        return CardAnswers(works: store.works(id, c.pairing), now: now) { [weak self] in await self?.hear($0).result }
    }

    private func open() -> (any ComputerLine)? {
        guard case .text(let key) = try? store.key(id) else { return nil }
        return line(id, key)
    }

    private struct NotWritten: Error {}
    /// A full disk says nothing about the computer.
    private func write(_ pairing: String, _ f: (inout ComputerBook) -> Void) throws {
        do { try store.change(id, pairing, f) } catch let e as PairingIsOver { throw e } catch { throw NotWritten() }
    }

    /// `contract` is nil when it does not go on after the greeting.
    private struct Greeting: Sendable { let reach: Reach; var contract: Int? }

    /// Nil when nobody waits for it any more.
    private func hear(_ pairing: String, _ hear: () async throws -> Greeting) async -> Greeting? {
        do { return try await hear() } catch {
            if Task.isCancelled { return nil }
            switch error {
            case is ComputerNotVerified: return Greeting(reach: .notChecked)
            case is ComputerTooMuch: return Greeting(reach: .later)
            case is NotWritten, is ComputerUnreadable: return Greeting(reach: .failed)
            case is ComputerRevoked:
                // Disconnected or connected anew in between: then it was about the pairing of before.
                let line = open()
                do { try store.revoked(id, pairing, now: now()); line?.close(); return Greeting(reach: .here) } catch { return Greeting(reach: error is PairingIsOver ? .notHere : .failed) }
            default: return Greeting(reach: .notHere)
            }
        }
    }

    private func greet(_ line: any ComputerLine, _ pairing: String) async throws -> Greeting {
        guard let hello = try await bounded({ try await line.hello() }) else { return Greeting(reach: .failed) }
        guard hello.computer == id else { return Greeting(reach: .notChecked) }
        try write(pairing) { $0.hears(id, hello, now: now()) }
        there = hello.app
        guard hello.standing == .in else { return Greeting(reach: .here) }
        switch ContractRules.common(phone: ContractRules.speaks, computer: hello.contract) {
        case .update(let who): return Greeting(reach: who == .updatePhone ? .updatePhone : .updateComputer)
        case .use(let number): return Greeting(reach: .here, contract: number)
        }
    }

    private func bounded<T: Sendable>(within: Duration? = nil, _ ask: @escaping @MainActor () async throws -> T) async throws -> T { try await ComputerBound.within(within ?? bound) { try await ask() } }

    /// The folder goes from the list only when the computer took it off, or does not have it any more.
    func remove(_ folder: ComputerId) async -> Said {
        let pairing = try? store.book[id]?.pairing
        let said = await call(.removeFolder(.init(folder: folder)), folder) { if case .fault(let f) = $0, f.why == .notFound { .done } else { nil } }
        if said == .done, let pairing { await changes(pairing) { $0.removed(self.id, folder: folder) } }
        return said
    }

    /// Something changed by what the person did here.
    private func changes(_ pairing: String, _ f: @escaping (inout ComputerBook) -> Void) async {
        await inRow {
            _ = try? self.store.change(self.id, pairing, f)
            self.view.computer = try? self.store.book[self.id]
        }
    }

    // MARK: Who answers, and the question itself

    /// The quiet line about this service was there.
    func told(_ service: ComputerId) async { if let pairing = try? store.book[id]?.pairing { await changes(pairing) { $0.hasRead(self.id, service: service) } } }

    /// The person has seen the name of this service and goes on.
    func sees(_ service: ComputerId) async { if let pairing = try? store.book[id]?.pairing { await changes(pairing) { $0.sees(self.id, service: service) } } }

    /// "Not this one", and with `yes` the way back, which shows its name as well. Then the state has who answers instead. A service that is not
    /// there any more is as good as refused.
    func use(_ service: ComputerId, yes: Bool) async -> Said {
        let said = await call(.useService(.init(service: service, yes: yes))) { if case .fault(let f) = $0, f.why == .changed { .done } else { nil } }
        if said == .done { if yes { await sees(service) }; await refresh() }
        return said
    }

    private final class Count { var bytes = 0 }
    /// Asks this computer. `question` is the body for a usual AI server, without the model. The same `request` again is the same question. It goes
    /// only to somebody at home or to whom the person said yes, and a `.task` waits for that. `take` gets the answer as it comes, and
    /// nothing twice.
    /// When the task is cancelled, the computer stops too.
    func ask(_ request: ComputerId, _ question: [JSON.Field], for use: AskFor = .question, take: @escaping @MainActor (Data) async throws -> Void) async -> Asked {
        let waits = Waits(line: open()), count = Gone()
        if use == .question { onScreen = request; turn = nil }
        defer { if onScreen == request { onScreen = nil; turn = nil } }
        // What the computer still hears when nobody here waits for it any more. It is on the phone, or nobody wants it.
        func over() { if count.gone, use.kept { Task { _ = await withLine(within: ComputerBound.goodbye) { line, number in try await line.lets(number, request); return .done } } } }
        let end = await ComputerQuestion(question: question, use: use, state: { self.view.computer }, anew: { await self.refresh(); return self.view.reach.said }, another: { await waits.another(self) }, back: { await waits.back(self, $0) }) { body, from in
            let bytes = Count()
            var refusal: Refusal?, fault: Asked?, left = body == nil
            let said = await self.withLine { line, number in
                left = true; count.gone = true
                do { return try await line.question(number, request, body, from: from, for: use) { if self.onScreen == request { self.turn = nil }; try await take($0); bytes.bytes += $0.count } == true ? .done : .failed }
                catch let e as ComputerRefused { refusal = e.refusal; throw e }
                catch let e as ComputerServiceFault { fault = .fault(status: e.status, body: e.body); return .failed }
                catch let e as ComputerNeverLeft { left = false; throw e.why }
            }
            return .init(bytes: bytes.bytes, said: said, refusal: refusal, fault: fault, left: left && said != .tooLarge)
        }.ask()
        if end == .whole || Task.isCancelled { over() }
        if case .not(.notReached, let refusal, let had, _) = end, view.out { return .not(.removed, refusal, had: had) }
        return end
    }
    private final class Gone { var gone = false }
    /// The last question that somebody waits for, and its place as long as others are before it.
    @ObservationIgnored private var onScreen: ComputerId?
    private(set) var turn: ComputerTurn?
    /// For work that nobody looks at. Its line remembers what it was told, so a computer that answers wrongly is not asked again and again.
    private final class Waits {
        let line: (any ComputerLine)?
        private var until = ContinuousClock.now
        init(line: (any ComputerLine)?) { self.line = line }
        func another(_ desk: ComputerDesk) async -> Bool {
            guard desk.may else { return false }
            if desk.view.computer?.state != nil { await desk.shown(); return desk.may }
            guard let line, let news = line as? any ComputerChanges, (try? await news.changed()) != nil else { return false }
            _ = try? await desk.bounded { try await line.hello() }
            await desk.refresh()
            return desk.may
        }
        /// The line that lost a question may be there again. It took too long when the computer has let go of the answer by then.
        func back(_ desk: ComputerDesk, _ first: Bool) async -> Bool {
            guard desk.may else { return false }
            // A line that comes and goes without a byte does not begin that time anew.
            if first { until = .now + desk.kept }
            let left = until - .now
            guard left > .zero, let line, let news = line as? any ComputerChanges, (try? await ComputerBound.within(left, { try await news.changed() })) != nil else { return false }
            _ = try? await desk.bounded { try await line.hello() }
            return true
        }
    }
    /// A line of a phone that is out has ended for good and returns at once, so nothing waits for that.
    private var may: Bool { !view.out && view.computer?.access == .in }
    /// Waits while a service answers that the person has not seen.
    private func shown() async {
        while may, case .notSeen? = view.computer.map(WhoAnswers.of), !Task.isCancelled {
            let (changes, tell) = AsyncStream.makeStream(of: Void.self)
            withObservationTracking { _ = view } onChange: { tell.yield(); tell.finish() }
            for await _ in changes {}
        }
    }

    // MARK: Any file

    /// The key that the computer has of this phone, as far as this app told it since it started.
    @ObservationIgnored private var toldKey: String?

    /// Which computer: the pairing, and what runs there. And what it heard of this phone.
    private struct Told: Equatable { let pairing: String?, contract: Int, version: String, says: PhoneSays }
    /// What was told since this app started, with what it can use. An update of the app starts it anew.
    @ObservationIgnored private var knows: Told?
    /// The version of Caboose there, by its last greeting.
    @ObservationIgnored private var there = ""
    @ObservationIgnored private var introducing: Task<Void, Never>?
    /// One at a time, because the last key is the one that counts.
    private func introduced<T: Sendable>(_ work: @escaping () async throws -> T) async throws -> T {
        let before = introducing
        let mine = Task { await before?.value; return try await work() }
        introducing = Task { _ = await mine.result }
        return try await withTaskCancellationHandler { try await mine.value } onCancel: { mine.cancel() }
    }
    private func introduce(_ line: any ComputerLine, _ key: String?, _ now: Told) async throws -> ComputerCallResult? {
        let said = try await line.call(now.contract, .introduce(.init(contract: ContractRules.speaks, pickKey: key, lacks: now.says.lacks, ownVoice: now.says.ownVoice, language: now.says.language, uses: ComputerCan.uses)))
        if said == .done { toldKey = key; knows = now }
        return said
    }

    /// An older computer has no ears for what an app can use.
    private static let usesSince = 3
    /// Tells the computer once what this app can use, so that its pages offer only that, and what this phone lacks, so that it gets that ready. Each
    /// such call replaces the key there too, so it brings the one of now. What does not arrive goes with the next greeting.
    private func introduces(_ line: any ComputerLine, _ pairing: String, _ contract: Int) { Task { await tell(line, pairing, contract) } }
    private func tell(_ line: any ComputerLine, _ pairing: String, _ contract: Int) async {
        guard let hasKey, contract >= Self.usesSince else { return }
        try? await introduced {
            let now = self.told(pairing, contract)
            guard self.knows != now, let key = await hasKey() else { return }
            _ = try await self.bounded { try await self.introduce(line, key.key, now) }
        }
    }
    private func told(_ pairing: String?, _ contract: Int) -> Told { Told(pairing: pairing, contract: contract, version: there, says: says?() ?? PhoneSays()) }

    /// Tells it again when something else is set up on this phone. A computer that is away hears it when it is there again.
    private func tells() async {
        var last: PhoneSays?
        while !Task.isCancelled {
            guard await until({ self.connected && self.says?() != last }), let says, let pairing = view.computer?.pairing else { return }
            last = says()
            _ = await withLine { line, number in await self.tell(line, pairing, number); return .done }
        }
    }
    private var connected: Bool { view.reach == .here && view.computer?.access == .in }

    /// Looks for files by their names, anywhere at the computer. `pickKey` is the public key with which the person picks one of them, see `take`.
    func find(_ words: String, pickKey: String) async -> Said {
        await withLine { line, number in
            try await self.bounded {
                // Each time, because the computer keeps the last key alone, and this phone may have got a new one.
                let known = try await self.introduced { try await self.introduce(line, pickKey, self.told(self.view.computer?.pairing, number)) }
                return Self.anyFile(known == .done ? try await line.call(number, .find(.init(words: words.split(separator: " ").map(String.init)))) : known)
            }
        }
    }

    /// Asks for one of the found files. `proof` is the signature of `ContractRules.pickText`, made for this file alone.
    func take(_ list: ComputerId, _ file: ComputerId, proof: String) async -> Said {
        counts(await call(.take(.init(list: list, file: file, proof: proof)), within: bound * ComputerBound.reads) {
            if case .fault(let f)? = $0, f.why == .tooMany, f.seconds == nil { return .tooOld }
            return Self.anyFile($0)
        })
    }
    @discardableResult fileprivate func counts(_ said: Said) -> Said { if said == .notThere { missing += 1 }; return said }

    /// One of the found files, for which the person has searched with `words`. The computer lets go of a list after 10 minutes, or when it brought
    /// 200 files. Then the same is searched again without a word, and it has to be the same file in the same place. The same when the key is
    /// another by now, because a new search brings it. `sign` is nil when the person did not confirm it, or when the key is over: then `key` is a
    /// new one.
    @MainActor final class Pick {
        private let desk: ComputerDesk, words: String, key: () async -> String?, sign: (String) async -> String?
        private var list: ComputerId, file: ComputerFoundFile
        init(_ desk: ComputerDesk, words: String, list: ComputerId, _ file: ComputerFoundFile, key: @escaping () async -> String?, sign: @escaping (String) async -> String?) {
            self.desk = desk; self.words = words; self.list = list; self.file = file; self.key = key; self.sign = sign
        }
        func take() async -> Said {
            let said = await once()
            guard said == .tooOld else { return said }
            guard let mine = await key() else { return .notConfirmed }
            let again = await desk.find(words, pickKey: mine)
            guard case .found(let found) = again else { return again }
            let same = found.files.filter { $0.name == file.name && $0.place == file.place }
            if same.isEmpty, found.notAll == nil { return desk.counts(.notThere) }
            // Two that are also of one size and time are the same to the person too.
            guard let one = same.count == 1 ? same[0] : same.first(where: { $0.bytes == file.bytes && $0.changed == file.changed }) else { return .tooOld }
            file = one; list = found.list
            return await once()
        }
        private func once() async -> Said {
            guard let text = ContractRules.pickText(computer: desk.id, list: list, file: file.file), let proof = await sign(text) else {
                guard let told = desk.toldKey, let mine = await key() else { return .notConfirmed }
                return mine == told ? .notConfirmed : .tooOld
            }
            return await desk.take(list, file.file, proof: proof)
        }
    }

    /// The same as `said` for `find` and `take`, which are about no folder.
    static func anyFile(_ result: ComputerCallResult?) -> Said {
        if case .fault(let f)? = result {
            if f.why == .notAllowed { return .notSwitchedOn }
            // Changed: it was replaced since, or it is gone.
            if f.why == .expired || f.why == .pickNotProved || f.why == .changed { return .tooOld }
        }
        return said(result, inside: true, away: nil)
    }

    func list(_ folder: ComputerId, _ path: String, find: String = "", after: String? = nil) async -> Said {
        let find = find.trimmingCharacters(in: .whitespacesAndNewlines)
        return await call(.list(.init(folder: folder, path: path, find: find.isEmpty ? nil : find, after: after)), folder, inside: !path.isEmpty)
    }

    /// Asks for a file of a folder as it is now. `.ready` when its bytes can come. The computer reads all of it before that.
    func open(_ folder: ComputerId, _ path: String) async -> Said { counts(await call(.open(.init(folder: folder, path: path)), folder, inside: true, within: bound * ComputerBound.reads)) }

    /// Rings when the next piece of a file does not come.
    private final class Bell {
        private let bound: Duration
        private var late: Task<Void, Never>?
        var ring = {}
        init(_ bound: Duration) { self.bound = bound }
        func wait() { stop(); late = Task { try? await Task.sleep(for: bound); if !Task.isCancelled { ring() } } }
        func stop() { late?.cancel() }
    }

    /// The bytes of a parcel from `from` on. `.done` when the computer sent all that it has, `.notThere` when it does not have the parcel any
    /// more. Only the wait for the next piece has a bound, because a large file takes its time. When `take` throws, it ends as if the line broke,
    /// so whoever takes them remembers why.
    func bytes(_ parcel: ComputerId, from: Int64, take: @escaping @MainActor (Data) async throws -> Void) async -> Said {
        await withLine { line, number in
            let bell = Bell(self.bound)
            let work = Task { try await line.parcel(number, parcel, from: from) { bell.stop(); try await take($0); bell.wait() } }
            bell.ring = { work.cancel() }
            bell.wait()
            defer { bell.stop() }
            let whole = try await withTaskCancellationHandler { try await work.value } onCancel: { work.cancel() }
            return switch whole { case true?: .done; case false?: .notThere; case nil: .failed }
        }
    }

    /// What the computer says of a pause, when one cut a file off. The bytes only end then, so it is asked how it stands.
    func paused() async -> Said? {
        if view.pause(now()) == nil { await refresh() }
        return view.pause(now())
    }

    /// The parcel is on this phone. When the computer does not hear of it, it lets it go by itself after a while.
    func have(_ parcel: ComputerId) async { _ = await withLine { line, number in try await self.bounded { try await line.have(number, parcel) }; return .done } }

    /// Everything of it goes from this phone. False when the computer does not know that yet, so somebody has to take the phone out there. It
    /// goes on when the page is left, because the computer may have forgotten this phone by then. It throws when this phone cannot take it away.
    func disconnect() async throws -> Bool {
        try await Task {
            // A person waits for it, and the page says what to do when the computer was not told.
            let told = await call(.disconnect, within: min(bound, ComputerBound.goodbye)) == .done
            let line = open()
            try store.disconnect(id)
            line?.close()
            view = View()
            return told
        }.value
    }

    /// `but` is for a result that means something else to this call.
    private func call(_ call: ComputerCall, _ folder: ComputerId? = nil, inside: Bool = false, within: Duration? = nil, but: @escaping (ComputerCallResult?) -> Said? = { _ in nil }) async -> Said {
        await withLine(within: within.map { min($0, bound) }) { line, number in
            try await self.bounded(within: within) {
                let result = try await line.call(number, call)
                if let said = but(result) { return said }
                return await Self.said(result, inside: inside, away: self.view.folders?.first { $0.id == folder }?.away)
            }
        }
    }

    /// Checks first that it is this computer, and which contract both speak.
    private func withLine(within: Duration? = nil, _ go: (any ComputerLine, Int) async throws -> Said) async -> Said {
        guard let line = open() else { return .notReached }
        do {
            guard let hello = try await bounded(within: within, { try await line.hello() }) else { return .failed }
            guard hello.computer == id else { return .notChecked }
            guard case .use(let number) = ContractRules.common(phone: ContractRules.speaks, computer: hello.contract) else { return .failed }
            if let stored = try? store.book[id], stored.name != hello.name,
               let updated = try? store.change(id, stored.pairing, { $0.hears(id, hello, now: now()); return $0 }),
               let computer = updated[id], view.computer?.pairing == stored.pairing {
                view.computer = computer
            }
            return try await go(line, number)
        } catch {
            if let e = error as? ComputerRefused { return Self.said(.fault(.init(why: e.refusal.why, seconds: e.refusal.seconds, until: e.refusal.until.map { Int64($0) })), inside: true, away: nil) }
            return switch error { case is ComputerNotVerified: .notChecked; case is ComputerTooMuch: .later(seconds: nil); case is ComputerRevoked: .removed; case is ComputerUnreadable: .failed; case is ComputerTooLarge: .tooLarge; default: .notReached }
        }
    }

    /// `inside`: it was asked about something below the folder. `away`: what the computer said last of this folder, for the time since when.
    static func said(_ result: ComputerCallResult?, inside: Bool, away: SharedFolder.Gone?) -> Said {
        switch result {
        case .done: .done
        case .page(let p): .page(p.items, more: p.more)
        case .parcel(let p): .ready(p)
        case .found(let f): .found(f)
        case .fault(let f):
            switch f.why {
            case .removed, .phoneNotKnown: .removed
            case .diskFull: .noSpaceThere
            case .tooLong: .tooLarge
            case .paused: .paused(until: f.until.map { Int($0) })
            case .gettingReady, .noRoom, .busy: .later(seconds: f.seconds)
            // Without a time it is a limit, such as one of 500 files.
            case .tooMany: f.seconds.map { .later(seconds: $0) } ?? .failed
            case .notAllowed: .notAllowed
            case .notFound: inside ? .notThere : .notAllowed
            case .folderAway: .folderAway(since: away?.since)
            default: .failed
            }
        default: .failed
        }
    }
}

/// What a page shows of one folder: one look at a time, and an answer to an earlier one counts for nothing.
@Observable final class ComputerListing {
    struct Shown: Equatable {
        /// Nil until there is a list, which is not the same as an empty one.
        var items: [ComputerItem]?, more: String?, said: ComputerDesk.Said?
        /// More of it is on its way.
        var going = false
        /// One that this phone may not see any more is off the list already.
        var mayStop: Bool { said != .notAllowed }
    }
    private(set) var shown = Shown()
    @ObservationIgnored private var turn = 0
    @ObservationIgnored private var asked = (path: "", find: "")
    /// The last ask was for the next page.
    @ObservationIgnored private var next = false
    @ObservationIgnored private let ask: (_ path: String, _ find: String, _ after: String?) async -> ComputerDesk.Said

    init(_ ask: @escaping (_ path: String, _ find: String, _ after: String?) async -> ComputerDesk.Said) { self.ask = ask }

    func look(_ path: String, _ find: String) async {
        turn += 1
        let mine = turn
        let before = path == asked.path && find == asked.find ? shown : nil
        asked = (path, find); next = false
        shown = Shown()
        let said = await ask(path, find, nil)
        // A pause says nothing about the list, so the one of before stays.
        if mine == turn, !Task.isCancelled { shown = Self.taken(said, said.isPause ? before : nil) }
    }

    func more() async {
        let before = shown, mine = turn
        guard let after = before.more, !before.going else { return }
        shown.going = true; next = true
        let said = await ask(asked.path, asked.find, after)
        if mine == turn { shown = Self.taken(said, before) }
    }

    private static func taken(_ said: ComputerDesk.Said, _ before: Shown?) -> Shown {
        if case .page(let new, let next) = said { Shown(items: (before?.items ?? []) + new, more: next, said: said) } else { Shown(items: before?.items, more: before?.more, said: said) }
    }

    /// A pause is over. Only what it refused is asked for again, and once.
    func goesOn() async { if shown.said?.isPause == true { if next { await more() } else { await look(asked.path, asked.find) } } }

    /// Something else of this folder did not work, and the list stays.
    func says(_ said: ComputerDesk.Said) { shown.said = said }
}
