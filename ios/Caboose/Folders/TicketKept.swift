import Foundation

/// The tickets of bookings for their notices. It reads only the codes that `TravelCodeStore` kept when the paper came in, and never scans a
/// file: a notice must not wait for that. Codes that are not kept give no ticket, and the notice keeps its other button.
nonisolated enum TicketKept {
    /// What a folder says of its tickets, and the journeys that ask, each with the time at which its notice comes.
    struct Ask: Sendable {
        let mails: [FolderMail], entries: [FolderEntry], told: [CancelTold], isTrip: Bool, trip: TripData, shown: String
        var cards: [(key: String, card: MomentCard.Card, at: Date)] = []
    }

    /// The ticket for `card` of `f`, for the short card on Chats and the Timetable. It is there also while nobody knows the time.
    @MainActor static func ticket(_ card: MomentCard.Card, _ f: Folder, _ app: AppModel) async -> String? {
        guard Leg.ways.contains(card.legType), !f.trip.not else { return nil }
        let ask = Ask(mails: f.mails, entries: f.entries, told: f.told.cancels, isTrip: f.kindName == Folder.tripKind, trip: f.trip, shown: f.shown, cards: [("", card, app.folders.now())])
        return await tickets(ask, FolderFiles.folder(app.store))[""]
    }

    /// The moments with the ids of the tickets that the next booking card shows for them. A folder has tickets here where its page has them.
    @MainActor static func filled(_ all: [Ahead.One], _ app: AppModel, _ now: Date) async -> [Ahead.One] {
        var asks: [UUID: Ask] = [:]
        for o in all where !o.hidden && o.card.timed && !o.card.closed && o.card.past > now && Leg.ways.contains(o.card.legType) {
            guard let id = o.folder, let f = app.store.folder(id), !f.trip.not else { continue }
            asks[id, default: Ask(mails: f.mails, entries: f.entries, told: f.told.cancels, isTrip: f.kindName == Folder.tripKind, trip: f.trip, shown: f.shown)].cards.append((o.key, o.card, max(now, o.alert)))
        }
        if asks.isEmpty { return all }
        let papers = FolderFiles.folder(app.store)
        var tickets: [UUID: [String: String]] = [:]
        for (id, ask) in asks { tickets[id] = await Self.tickets(ask, papers) }
        return all.map { o in var o = o; o.ticket = o.folder.flatMap { tickets[$0]?[o.key] }; return o }
    }

    @concurrent private static func tickets(_ ask: Ask, _ papers: URL) async -> [String: String] {
        let state = FolderState(ask.mails, ask.entries, zone: .current, cancels: ask.told)
        guard let trip = ask.isTrip ? state.dayTrip : state.trip else { return [:] }
        var found: [Int: [DetectedCode]] = [:]
        for p in state.papers where p.place == .inside {
            guard let file = p.file, FileManager.default.fileExists(atPath: papers.appending(path: file.name).path) else { continue }
            let kept = codes(file)
            if !kept.isEmpty { found[p.id] = kept }
        }
        if found.isEmpty { return [:] }
        // With what was said of a cancelled ticket, as on the page: its train may run, and the ticket is no good.
        let terms = AgreementTerms.of(state.given, mails: state.mails, zone: state.zone, told: ask.told)
        var out: [String: String] = [:]
        for (key, card, at) in ask.cards {
            let today = Day(at, .current)
            out[key] = TicketDesk(state, codes: found, trip: trip, frame: state.frame(ask.trip, line: ask.shown, today: today), terms: terms, now: at, today: today).on(card).first?.id
        }
        return out
    }

    /// Reads the codes of `papers` for the page of their folder and gives them to `show`. When one was not kept before, the notices are planned
    /// again, since their button follows what is kept.
    @MainActor static func read(_ papers: [FolderMail], _ store: Store, keep: ([Int: [DetectedCode]]) -> Void = { _ in }, show: ([Int: [DetectedCode]]) -> Void) async {
        let (found, new) = await read(papers, FolderFiles.folder(store))
        show(found)
        keep(found)
        if new { await PlannedNotices.fit() }
    }
    @concurrent private static func read(_ papers: [FolderMail], _ folder: URL) async -> (found: [Int: [DetectedCode]], new: Bool) {
        let before = Set(papers.filter { $0.file.map { !codes($0).isEmpty } == true }.map(\.id))
        let found = await TravelCodeStore.forPapers(storeFolder: folder, papers: papers)
        return (found, !before.isSuperset(of: found.keys))
    }

    /// What `TravelCodeStore.scan` left for `file`. A picture that is gone would be cut out anew on the page, so its codes do not count here.
    static func codes(_ file: PaperFile) -> [DetectedCode] {
        let name = file.name.replacingOccurrences(of: "/", with: "_").replacingOccurrences(of: ":", with: "_")
        guard let raw = try? Data(contentsOf: TravelCodeStore.cacheDir.appending(path: "\(name).json")), let kept = try? JSONDecoder().decode([DetectedCode].self, from: raw),
              kept.allSatisfy({ $0.cropPath.isEmpty || FileManager.default.fileExists(atPath: $0.cropPath) }) else { return [] }
        return kept
    }
}
