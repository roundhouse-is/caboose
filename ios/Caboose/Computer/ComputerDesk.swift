import Foundation

/// A folder that this phone may see at the computer, as the pages show it.
nonisolated struct SharedFolder: Equatable, Sendable, Identifiable {
    /// `since` is when the computer noticed.
    struct Gone: Equatable, Sendable { let since: Int? }
    let id: ComputerId, name: String, files: Int
    /// It is not there now, such as one on a disk that was pulled out.
    var away: Gone?
}

/// What the contract has a name for already and the types of this app do not: which folders are not there now. A line that knows it says it
/// here. Once the types have it, it is read from the state and this goes.
nonisolated protocol ComputerFolderNews: Sendable {
    func away() async throws -> [ComputerId: SharedFolder.Gone]
    /// Returns when the state of the computer is another one, and when the line opens or breaks. A line that is not open goes on dialing.
    func changed() async throws
}

/// The computers of this phone, as the pages and the row in Settings show them.
@Observable final class ComputerShelf {
    static let shared = ComputerShelf(.shared)
    /// Nil until they are read. A file that cannot be read is `failed`, which is not the same as none.
    private(set) var computers: [KnownComputer]?
    private(set) var failed = false
    private(set) var lostOne = false
    /// Something that the next page says once.
    var note = ""
    /// Another one each time the first page starts anew.
    var round = 0
    @ObservationIgnored let store: ComputerStore
    @ObservationIgnored private var desks: [ComputerId: ComputerDesk] = [:]

    @ObservationIgnored private let line: (ComputerId, String) -> (any ComputerLine)?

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

    /// One for each computer, so that every page shows the same.
    func desk(_ id: ComputerId) -> ComputerDesk {
        if let desk = desks[id] { return desk }
        let desk = ComputerDesk(store, id, line: line, now: { Int(Date().timeIntervalSince1970) })
        desks[id] = desk
        return desk
    }
    func name(_ id: ComputerId) -> String {
        guard let i = computers?.firstIndex(where: { $0.id == id }), let computers else { return ComputerWords.name(nil) }
        return ComputerPageWords.names(computers.map { desk($0.id).view.computer ?? $0 })[i]
    }

    /// The row in Settings. Blank until the computer was asked.
    func setting(network: Bool) -> ComputerWords.Setting {
        guard let computers, !failed else { return .init(value: "") }
        guard computers.count == 1 else { return ComputerWords.setting(computers.map { _ in .ready }) }
        let view = desk(computers[0].id).view
        guard view.reach != .asking, let stands = view.standing(network: network, now: Int(Date().timeIntervalSince1970)) else { return .init(value: "") }
        return ComputerWords.setting([stands.worker])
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
    }

    struct View {
        /// Nil when it is not connected any more.
        var computer: KnownComputer?
        var key = KeyIs.gone, reach = Reach.asking, away: [ComputerId: SharedFolder.Gone] = [:]
        /// It may have a new key, and then only a new code helps: it could not be checked for more than a day, or at the third try by hand.
        var anew = false

        var can: Set<ComputerCan> { ComputerCan.read(computer?.state?.can ?? []) }
        /// Nil as long as the computer has not said them, which is not the same as none.
        var folders: [SharedFolder]? { computer?.state?.folders.map { SharedFolder(id: $0.folder, name: ComputerText.clean($0.name, ComputerText.name), files: $0.files, away: away[$0.folder]) } }
        var reached: Bool { reach != .notHere && reach != .notChecked && reach != .later }
        func standing(network: Bool, now: Int) -> Standing? { computer.map { Standing.of($0, network: network, connected: reached, turn: nil, key: key, now: now) } }
    }

    /// What came of something that the person asked for.
    enum Said: Equatable, Sendable {
        case done, atTheComputer
        /// `more` asks for the next page.
        case page([ComputerItem], more: String?)
        /// This phone may not see the folder any more.
        case notAllowed
        case folderAway(since: Int?)
        /// A folder in it that is gone.
        case notThere
        case paused(until: Int?)
        case later(seconds: Int?)
        case notReached, notChecked, failed

        /// Whether the same may come to something else in a moment.
        var again: Bool { self != .notAllowed && self != .notThere }
    }

    private(set) var view: View
    private let store: ComputerStore, id: ComputerId, line: (ComputerId, String) -> (any ComputerLine)?, now: () -> Int

    init(_ store: ComputerStore, _ id: ComputerId, line: @escaping (ComputerId, String) -> (any ComputerLine)?, now: @escaping () -> Int) {
        self.store = store; self.id = id; self.line = line; self.now = now
        view = View(computer: try? store.book[id], key: (try? store.keyIs(id)) ?? .notNow)
    }

    @ObservationIgnored private var asking = 0
    @ObservationIgnored private var waking: Task<Void, Never>?

    /// The app came to the front. A computer cannot call a phone, so one that was put back there hears of it only by asking. A computer that is
    /// connected is not asked, and one that is being asked is not asked twice.
    func wake() async {
        guard waking == nil, asking == 0, view.reach != .here || view.computer?.access != .in else { return }
        let going = Task { await refresh() }
        waking = going
        await going.value
        waking = nil
    }

    /// The tries by hand that could not check it, since it was checked last.
    @ObservationIgnored private var tries = 0

    /// Asks the computer anew. `byHand`: the person wants that.
    func refresh(byHand: Bool = false) async {
        asking += 1
        defer { asking -= 1 }
        guard let known = try? store.book[id] else { view = View(); return }
        let line = open()
        var reach = Reach.notHere, away = view.away
        do {
            if let line {
                reach = try await hear(line, known.pairing)
                if reach == .here { away = try await (line as? any ComputerFolderNews)?.away() ?? [:] }
            }
        } catch is ComputerRevoked {
            // Disconnected or connected anew in between: then it was about the pairing of before.
            reach = (try? store.revoked(id, known.pairing, now: now())) == nil ? .notHere : .here
        } catch { if Task.isCancelled { return } else if !(error is CancellationError), reach != .here { reach = error is ComputerNotVerified ? .notChecked : error is ComputerTooMuch ? .later : .notHere } }
        let at = now()
        if reach == .notChecked {
            if byHand { tries += 1 }
            // Disconnected in between, or the disk is full: the next look counts then.
            try? store.change(id, known.pairing) { $0.notChecked(id, now: at) }
        } else if reach != .notHere, reach != .later { tries = 0 }
        // Disconnected or connected anew in between.
        let computer = try? store.book[id], long = computer?.unchecked.map { at - $0 > Since.day } ?? false
        view = View(computer: computer, key: (try? store.keyIs(id)) ?? .notNow, reach: reach, away: away, anew: reach == .notChecked && (tries >= 3 || long))
    }

    /// Goes on until the page is closed, and asks anew each time something is different there. An answer that is awaited already will do.
    func watch() async {
        if let waking { await waking.value } else { await refresh() }
        while !Task.isCancelled, let news = open() as? any ComputerFolderNews {
            do { try await news.changed() } catch { return }
            await refresh()
        }
    }

    private func open() -> (any ComputerLine)? {
        guard case .text(let key) = try? store.key(id) else { return nil }
        return line(id, key)
    }

    private func hear(_ line: any ComputerLine, _ pairing: String) async throws -> Reach {
        guard let hello = try await line.hello() else { return .notHere }
        guard hello.computer == id else { return .notChecked }
        let at = now()
        try store.change(id, pairing) { $0.hears(id, hello, now: at) }
        guard hello.standing == .in else { return .here }
        switch ContractRules.common(phone: ContractRules.speaks, computer: hello.contract) {
        case .update(let who): return who == .updatePhone ? .updatePhone : .updateComputer
        case .use(let number):
            guard let state = try await line.state(number) else { return .notHere }
            _ = try store.change(id, pairing) { $0.hears(id, .state(state), now: at) }
            return .here
        }
    }

    func addFolder() async -> Said { await call(.addFolder) }

    /// The folder goes from the list only when the computer said so. One that was not seen any more is gone as well.
    func remove(_ folder: ComputerId) async -> Said {
        let pairing = try? store.book[id]?.pairing
        var said = await call(.removeFolder(.init(folder: folder)), folder)
        if said == .notAllowed { said = .done }
        if said == .done, let pairing {
            _ = try? store.change(id, pairing) { $0.removed(id, folder: folder) }
            view.computer = try? store.book[id]
        }
        return said
    }

    func list(_ folder: ComputerId, _ path: String, find: String = "", after: String? = nil) async -> Said {
        let find = find.trimmingCharacters(in: .whitespacesAndNewlines)
        return await call(.list(.init(folder: folder, path: path, find: find.isEmpty ? nil : find, after: after)), folder, inside: !path.isEmpty)
    }

    /// Everything of it goes from this phone. False when the computer does not know that yet, so somebody has to take the phone out there. It
    /// throws when this phone cannot take it away.
    func disconnect() async throws -> Bool {
        let told = await call(.disconnect) == .done
        try store.disconnect(id)
        view = View()
        return told
    }

    private func call(_ call: ComputerCall, _ folder: ComputerId? = nil, inside: Bool = false) async -> Said {
        guard let line = open() else { return .notReached }
        do {
            guard let hello = try await line.hello(), case .use(let number) = ContractRules.common(phone: ContractRules.speaks, computer: hello.contract) else { return .failed }
            let result = try await line.call(number, call)
            var away: SharedFolder.Gone?
            if case .fault = result, let folder { away = try await (line as? any ComputerFolderNews)?.away()[folder] }
            return Self.said(result, inside: inside, away: away)
        } catch { return error is ComputerNotVerified ? .notChecked : error is ComputerTooMuch ? .later(seconds: nil) : .notReached }
    }

    /// `inside`: it was asked about something below the folder. `away`: the computer says that this folder is not there now.
    static func said(_ result: ComputerCallResult?, inside: Bool, away: SharedFolder.Gone?) -> Said {
        switch result {
        case .done: .done
        case .atTheComputer: .atTheComputer
        case .page(let p): .page(p.items, more: p.more)
        case .fault(let f):
            switch f.why {
            case .paused: .paused(until: f.until.map { Int($0) })
            case .gettingReady, .noRoom, .busy: .later(seconds: f.seconds)
            case .notAllowed: .notAllowed
            case .notFound: inside ? .notThere : .notAllowed
            default: away.map { .folderAway(since: $0.since) } ?? .failed
            }
        default: .failed
        }
    }
}
