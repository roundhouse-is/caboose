import Foundation
import SwiftData

/// The guided start of a folder while it is under way, see "Three steps" in docs/design/folder-many.md. It outlives the page, so that the
/// person can connect a mailbox and come back to the same step. `off` are the mailboxes switched off, `months` is 0 for any time and nil until
/// the person picks one, and `line` is what gathering says now.
struct FolderStart: Equatable { var step = 1, about = "", boxes: Set<Int> = [], photos = false, months: Int?, line = "", fault = "", healthCard = false, healthStep = 1, healthSomeone = false, healthPatient = ""
    /// The person tapped A trip on step 1.
    var trip = false
    /// Where to? of a trip whose line names no place: the person's answer, blank for Not sure yet.
    var place = ""
    /// Your calendar on step 2 of a trip.
    var calendar = false
    /// The person tapped Your bills on step 1 with at least one mailbox connected.
    var bills = false
    /// What the person set on the steps, for the trip of the new folder.
    var setup: TripData {
        let town = place.trimmingCharacters(in: .whitespacesAndNewlines)
        return TripData(stops: town.isEmpty ? [] : [TripStated(place: town, source: TripStated.mine)], calendar: calendar)
    } }

/// The folders of the app. Their work goes on when the page is closed, and what was not finished goes on when the page is opened again.
@Observable final class FolderDesk {
    /// What is done for a folder right now. `fault` is why it stopped before the end, and `mail` says that a mailbox is the reason.
    struct Busy: Equatable { var done = 0, of = 0, fault = "", looking = false, mail = false, papers = ""; var runs: Bool { fault.isEmpty } }
    private(set) var busy: [UUID: Busy] = [:]
    #if DEBUG
    func seedBusy(_ id: UUID, _ state: Busy?) { busy[id] = state }
    #endif
    /// The paper that is being read again, if any.
    private(set) var rereading: Int?
    /// The clock of the pass, its reminders and their quiet hours.
    @ObservationIgnored var now: () -> Date = { .now }
    /// Waits for so many seconds of `now`.
    @ObservationIgnored var wait: (Double) async throws -> Void = { try await Task.sleep(for: .seconds($0)) }
    /// Find a doctor status and last search per health folder.
    var doctorStates: [UUID: DoctorDesk.Status] = [:]
    var doctorSpecs: [UUID: DoctorDesk.Spec] = [:]
    @ObservationIgnored var doctorTasks: [UUID: Task<Void, Never>] = [:]
    /// The folder whose camera opens at once, for a picture that is taken again.
    var shoot: UUID?
    /// The paper that the picture taken by `shoot` takes the place of, 0 for none.
    var replacing = 0
    /// Opens Where to look at once for a seeded folder.
    var openWhere: UUID?
    /// Opens the statement review sheet at once for a seeded folder.
    var openStatement: (folder: UUID, state: StatementUi)?
    /// The last job of each folder. It waits for the one before it, so there is one at a time.
    @ObservationIgnored private var jobs: [UUID: (mark: UUID, task: Task<Void, Never>)] = [:]
    /// What the folders say by themselves goes by this, and the watch over it.
    @ObservationIgnored private var mark = 0
    @ObservationIgnored private var saved: (any NSObjectProtocol)?
    @ObservationIgnored private var passes: Task<Void, Never>?
    /// What a folder was before it was deleted on its page.
    @ObservationIgnored private var was: [UUID: Folder.State] = [:]
    @ObservationIgnored unowned let app: AppModel
    init(_ app: AppModel) { self.app = app }

    /// Tidy up all folders, while it reads and after, so that the run outlives the page.
    enum TidyAllPhase: Equatable { case idle, reading(done: Int, total: Int), ready([TidyProposal]), failed(String) }
    private(set) var tidyAll: TidyAllPhase = .idle
    @ObservationIgnored private var tidyAllTask: Task<Void, Never>?
    func startTidyAll() {
        if case .reading = tidyAll { return }
        tidyAllTask?.cancel()
        tidyAll = .reading(done: 0, total: app.store.folders.count)
        tidyAllTask = Task { [weak self] in
            guard let self else { return }
            let unread = Down(), w = self.work(unread)
            let list = await w.tidy(UUID(), all: true, progress: { [weak self] done, total in
                Task { @MainActor in
                    if let self, case .reading = self.tidyAll { self.tidyAll = .reading(done: done, total: total) }
                }
            })
            guard !Task.isCancelled else { return }
            self.tidyAll = Self.tidyFault(away: w.serverUnreachable(), unread: unread.value, list).map { .failed($0) } ?? .ready(list)
        }
    }
    func clearTidyAllIfReady() { if case .ready = tidyAll { tidyAll = .idle } }
    /// What Tidy up of all folders just made, for the list of folders it leads back to.
    var tidied: TidyReceipt?
    func resetTidyAll() { tidyAllTask?.cancel(); tidyAllTask = nil; tidyAll = .idle }
    /// The line under an answer that offers a folder.
    @ObservationIgnored private(set) lazy var offers = FolderOffers(app.links)

    final class Down: @unchecked Sendable { var value = false }
    /// Why what was `found` cannot be shown. "Looks right" would be untrue when an answer could not be read.
    static func tidyFault(away: Bool, unread: Bool, _ found: [TidyProposal]) -> String? {
        away ? "Your server cannot be reached. Moving by hand works." : unread && found.isEmpty ? "Your server gave an answer that Caboose cannot read. Moving by hand works." : nil
    }
    /// Whether two bring lines ask for the same thing, by the decision model, or nil without an answer.
    func sameBring(_ a: String, _ b: String) async -> Bool? { await work.sameBring(a, b) }
    /// When this version first ran. What was read before may have the faults of an earlier version, see `FolderWork.numbersAgain`.
    private var oldReads: Date {
        if let at = app.defaults.object(forKey: "oldReads") as? Date { return at }
        let at = Date.now
        app.defaults.set(at, forKey: "oldReads")
        return at
    }
    var work: FolderWork { work(Down()) }
    /// `unread` is set when the decision model gave an answer that cannot be read.
    func work(_ unread: Down) -> FolderWork {
        let down = Down()
        var w = FolderWork(store: app.store, mail: app.mail.desk, model: model, now: now, language: app.settings.spoken)
        func note(_ r: Scored) -> Scored { if r == .silent { down.value = true }; if r == .unread { unread.value = true }; return r }
        w.owner = { [app] line, task in await app.decide([FolderRead.owner], FolderRead.owned(line, task), seconds: FolderDesk.wait).chance(FolderRead.owner.name).map { $0 >= FolderRead.ownerEnough } }
        w.answered = { [app] e, m in await app.decide([FolderRead.answeredStep], FolderRead.answeredState(e, m), seconds: FolderDesk.wait).chance(FolderRead.answeredStep.name).map { $0 >= FolderRead.answeredEnough } }
        w.asks = { [app] line in await app.decide([FolderOwed.asks], FolderOwed.line(line), seconds: FolderDesk.wait).chance(FolderOwed.asks.name).map { $0 >= FolderOwed.asksEnough } }
        w.owes = { [app] state in
            let a = await app.decide(FolderOwed.questions(state), state, seconds: FolderDesk.wait)
            return FolderOwed.said(odds: a.odds(FolderOwed.question.name), chance: a.chance)
        }
        w.generic = { [app] state in await app.decide([FolderRead.generic], state, seconds: FolderDesk.wait).chance(FolderRead.generic.name).map { $0 >= FolderRead.genericEnough } }
        w.personal = { [app] state in await app.decide([FolderRead.personal], state, seconds: FolderDesk.wait).chance(FolderRead.personal.name).map { $0 >= FolderRead.personalEnough } }
        w.request = { [app] line in await app.decide([FolderRead.request], FolderRead.asked(line), seconds: FolderDesk.wait).chance(FolderRead.request.name).map { $0 >= FolderRead.requestEnough } }
        w.mailCheck = { [app] mail, entry in FolderRead.reviewed(await app.decide(FolderRead.reviewQuestions, FolderRead.reviewState(mail, entry), seconds: FolderDesk.wait)) }
        w.same = { [app] before, now in await app.decide([FolderRead.same], FolderRead.same(before, now), seconds: FolderDesk.wait).chance(FolderRead.same.name).map { $0 >= FolderRead.sameEnough } }
        w.moved = { [app] a, b in await app.decide([FolderRead.moved], FolderRead.moved(a, b), seconds: FolderDesk.wait).chance(FolderRead.moved.name).map { $0 >= FolderRead.movedEnough } }
        w.creditor = { [app] facts in
            guard let q = BillVisit.question(facts) else { return nil }
            return await app.decide([q], BillVisit.state(facts), seconds: FolderDesk.wait).odds(BillVisit.askedCreditor)
        }
        w.proven = { [app] q, words in
            await app.decide([Question(name: "proof", words: q)], .obj(("words", .string(words))), seconds: FolderDesk.wait).chance("proof").map { $0 >= BillSide.proven } == true
        }
        w.follows = { [app] cases, info in
            guard let q = BillJoin.question(cases) else { return nil }
            return await app.decide([q], BillJoin.state(info), seconds: FolderDesk.wait).odds(BillJoin.asked)
        }
        w.numbersBefore = oldReads
        w.cancelled = { [app] a, text in await app.decide([TicketCancel.question(a)], TicketCancel.state(a, text), seconds: FolderDesk.wait).odds(TicketCancel.asked) }
        w.needed = { [app] state in await app.decide([TripNumbers.need], state, seconds: FolderDesk.wait).chance(TripNumbers.need.name) }
        w.billMail = { [app] facts in
            await BillMail.said(facts, app.decide([BillMail.question(facts)], BillMail.state(facts), seconds: FolderDesk.lookWait)) { await Self.byWord(app, $0, $1) }
        }
        w.billSenders = { [app] facts in
            await BillMail.sendersSaid(facts, app.decide(BillMail.senderQuestions(facts.count), BillMail.sendersState(facts), seconds: FolderDesk.lookWait)) { await Self.byWord(app, $0, $1) }
        }
        w.network = { [app] in app.network }
        w.section = { [app] facts in await app.decide([BillSections.question], BillSections.state(facts), seconds: FolderDesk.wait).odds(BillSections.asked) }
        w.resolveMerchants = { [weak self] folderId in
            guard let self, let f = self.app.store.folder(folderId), f.isBills, f.state == .kept else { return }
            let state = FolderState(f.mails, f.entries, zone: .current)
            let cases = BillCases.of(state, zone: .current, today: Day(self.now(), .current))
            var seen = Set<String>()
            for c in cases {
                let resolved = BillCategories.resolve(c, overrides: f.told.merchantCategories)
                guard resolved.shelf == .uncategorised, !BillCategories.isDelicate(c) else { continue }
                let mKey = MerchantCategory.canonicalKey(c.read, variants: f.told.merchantVariants)
                guard !mKey.isEmpty, seen.insert(mKey).inserted else { continue }
                _ = await self.lookupMerchant(f, bill: c, manual: false)
            }
        }
        w.see = { @MainActor [app] in app.pageEye() }
        w.look = { @MainActor [app] in app.pageLook() }
        w.lookReady = { @MainActor [app] in app.pictureLookReady }
        w.pictureDocument = { [app] words in await app.pictureDocument(words) }
        w.isPlace = { [app] word in await app.position.isPlace(word) }
        w.travel = { [app] line in await app.decide([TripKind.ask], .obj(("line", .string(line))), seconds: FolderDesk.wait).chance(TripKind.ask.name) }
        w.links = { [app] fact, ids in await app.decide([TermsLink.ask], TermsLink.state(fact, ids), seconds: FolderDesk.wait).chance(TermsLink.ask.name).map { $0 >= TermsLink.enough } }
        w.brings = { [app] a in await app.decide([BringSame.brings], BringSame.line(a), seconds: FolderDesk.wait).chance(BringSame.brings.name).map { $0 >= BringSame.keeps } }
        w.sameBring = { [app] a, b in await app.decide([BringSame.ask], BringSame.state(a, b), seconds: FolderDesk.wait).chance(BringSame.ask.name).map { $0 >= BringSame.enough } }
        w.receipt = { [app] question, state in note(await app.decide([question], state, seconds: FolderDesk.wait)).chance(question.name).map { $0 >= FolderRead.receiptEnough } }
        w.belongs = { [app] question, state in note(await app.decide([question], state, seconds: FolderDesk.wait)).chance(question.name).map { $0 >= FolderRead.tidyEnough } }
        w.could = { [app] question, state in
            let s = await app.decide([question], state, seconds: FolderDesk.wait)
            switch s {
            case .of: return s.chance(question.name).map { $0 >= FolderRead.couldBe }
            case .silent: return nil
            case .missing, .unread: return await Self.byWord(app, FolderRead.belongs.words, state).map { $0 != .no }
            }
        }
        w.sameMatter = { [app] question, state in note(await app.decide([question], state, seconds: FolderDesk.wait)).chance(question.name).map { $0 >= FolderRead.tidyEnough } }
        w.serverUnreachable = { down.value }
        return w
    }
    /// The small chat model's word on `question` about `state`. Nil when no answer came.
    private static func byWord(_ app: AppModel, _ question: String, _ state: JSON) async -> DecideWord? {
        guard app.link != .down else { return nil }
        return await app.server.decideWord(app.list?.helper ?? app.model(.chat), question: question, data: state.encoded, seconds: 20)
    }
    /// Reads the paper `paper` of the folder `id` again with the best reader of now. Gives what the person is told, or nil when all is well.
    func reread(_ id: UUID, _ paper: Int) async -> String? {
        guard rereading == nil else { return nil }
        rereading = paper
        defer { rereading = nil }
        func words() -> String? { app.store.folder(id).flatMap { f in f.mails.first { $0.id == paper }.map { FolderPapers.speaker($0, f.mails).text } } }
        let had = words(), said = await work.again(id, paper)
        // The new words of a health paper are read for values, whether it had some or not.
        if let now = app.store.folder(id), now.isHealth, words() != had { read(id) }
        return said
    }
    func readAsPaper(_ id: UUID, _ paper: Int) async -> String? {
        guard let folder = app.store.folder(id), let row = folder.mails.first(where: { $0.id == paper }) else { return nil }
        let p = FolderPapers.speaker(row, folder.mails)
        guard p.isPaper, p.place == .inside, PhotoLook.menuAsPaper(p) else { return nil }
        guard rereading == nil else { return nil }
        rereading = p.id
        defer { rereading = nil }
        let said = await work.readAsPaper(id, p.id)
        if said == nil, let cur = app.store.folder(id)?.mails.first(where: { $0.id == p.id }), cur.photoKind == PhotoLook.paper { look(id, asked: true, rests: .none) }
        return said
    }
    var shop: ShopDesk { app.shop }
    @ObservationIgnored var shortAsk: ((String, String) async throws -> String)?
    func shortModel() async throws -> FolderModel {
        if let shortAsk { return FolderModel(room: 8_000, ask: shortAsk) }
        return try await model()
    }
    /// The model for short jobs, as for the steps of research.
    private func model() async throws -> FolderModel {
        let name = app.list?.helper ?? app.model(.chat), server = app.server
        try await app.startModel(name) { _ in }
        let budget = app.budget(of: name), most = max(budget.maxOut, min(8_192, budget.window / 2))
        // The same share of the window that a file of a chat may take whole.
        return FolderModel(room: budget.fileChars) { system, user in try await server.once(name, system, user, session: "folder", maxOut: most, intent: "background").text }
    }

    // MARK: From a chat

    /// With a folder on this iPhone the tool is there without a mailbox too, and every chat has it from the start: whether a message is about one
    /// is not to be seen in its words.
    var any: Bool { !app.store.shelf.isEmpty }
    /// What the tools may use: those of the mailboxes, and the folders that are there without one.
    var tools: Set<String> { app.mail.offered.union(any ? [MailTools.folder] : []) }
    /// Whether a folder can be started: a mailbox can be read and the server has a model for it.
    var starts: Bool { app.caps.tools && app.mail.offered.contains(MailTools.folder) && app.settings.level(FolderTool.tool) != .off }
    func folder(_ id: UUID) -> Folder? { app.store.folder(id).flatMap { $0.state == .removed ? nil : $0 } }
    /// Addresses in what a chat reads of a folder come from mails.
    func saw(_ text: String) { app.mail.found.note(text) }

    /// Looks for new mails before a question is answered, but does not hold the answer up for long. Gives what the answer has to say about that.
    func fresh(_ id: UUID, wait: Double = FolderDesk.wait) async -> String {
        guard let f = app.store.folder(id), work.due(f) else { return "" }
        do { try await patiently(wait, look(id)) } catch { return "New mails are still being looked for, so the newest may be missing." }
        return busy[id].flatMap { $0.runs ? nil : "\($0.fault) New mails may be missing here." } ?? ""
    }
    static let wait = 8.0
    /// The same for somebody who waits for a voice.
    static let waitLive = 3.0
    /// The look of Your bills works in the background, and a small server at home needs longer for ten senders.
    private static let lookWait = 60.0

    /// What to tell the person when a search for a folder failed.
    func told(_ e: any Error) -> String { (e as? MailFault).map(Self.why) ?? app.told(e, "The folder could not be made.") }

    // MARK: Started on purpose

    /// The guided start that is open, or nil.
    var start: FolderStart?
    /// What goes into the folder of the guided start once it is there.
    var carried: Filed?
    /// The folder whose page opens **Add a paper** once, because the person asked for photos and files while starting it.
    var addPaper: UUID?
    /// The mailboxes that a new folder can look in.
    var mailboxes: [Mailbox] { app.mail.all.filter(\.read) }
    func usable(_ b: Mailbox) -> Bool { app.mail.works(b) }

    /// Gathers the folder that `s` describes, from `since` on as 2026-09-15, empty for any time, and gives it to `made`. Without a line, a
    /// mailbox or a model it is an empty folder. Kept at once, since the person asked for it.
    func gather(_ s: FolderStart, since: String, made: @escaping (Folder) -> Void) {
        var s = s
        s.line = "Starting"; s.fault = ""
        start = s
        let thing = carried
        let boxes = Set(mailboxes.filter { usable($0) && s.boxes.contains($0.id) }.map(\.id)), about = s.about.trimmingCharacters(in: .whitespacesAndNewlines)
        Task {
            do {
                let w = work
                let f: Folder
                if about.isEmpty || boxes.isEmpty || !starts { f = w.empty(FolderWork.capital(about)); await w.kind(f, about, said: "", tapped: s.trip, setup: s.setup) }
                else { f = try await w.begin(about, .init(boxes: boxes, since: since), trip: s.trip, setup: s.setup) { [weak self] l in self?.start?.line = l } }
                f.setBoxes(boxes)
                try? app.store.context.save()
                if s.photos { addPaper = f.id }
                if let thing, let no = await bring(f, thing) { notes[f.id] = no }
                carried = nil
                start = nil
                made(f)
            } catch {
                start?.line = ""; start?.fault = told(error)
            }
        }
    }
    /// Starts the person's health folder (or creates a separate one when `patient` is non-empty) and clears the guided start.
    func startHealth(boxes: Set<Int> = [], patient: String = "") -> Folder {
        let f = work.startHealth(patient: patient)
        if !boxes.isEmpty {
            f.setBoxes(boxes)
            try? app.store.context.save()
            look(f.id, asked: true)
        }
        carried = nil
        start = nil
        return f
    }
    /// Starts Your bills (or finds the kept one) and clears the guided start. Mailboxes stay off unless explicitly turned on.
    func startBills(boxes: Set<Int> = [], since: String = "", photos: Bool = false) -> Folder {
        let allowed = Set(mailboxes.filter { usable($0) && boxes.contains($0.id) }.map(\.id))
        let f = work.startBills(boxes: allowed, since: since)
        if !allowed.isEmpty { look(f.id, asked: true) }
        if photos { addPaper = f.id }
        carried = nil
        start = nil
        return f
    }

    /// Updates the one status line for Your bills from its turned-on mailboxes and cursors. Never shows an email address.
    @MainActor func syncBillsReadStatus(_ id: UUID) {
        guard let f = app.store.folder(id) else {
            FolderReadStatus.shared.clear(id); return
        }
        guard f.isBills else { return }
        guard f.state == .kept else {
            FolderReadStatus.shared.clear(id); return
        }
        let boxes = f.boxIds
        if boxes.isEmpty {
            if f.mails.contains(where: { !$0.isPaper }) { FolderReadStatus.shared.set(id, ReadStatus(state: .noneOn)) }
            else { FolderReadStatus.shared.clear(id) }
            return
        }
        let allBoxes = app.mail.all
        let allNames = allBoxes.map { MailName.Box(address: $0.address, provider: $0.provider) }
        let active = allBoxes.filter { boxes.contains($0.id) }
        if active.isEmpty { FolderReadStatus.shared.set(id, ReadStatus(state: .noneOn)); return }
        let rows = (try? app.store.context.fetch(FetchDescriptor<MailCursor>(predicate: #Predicate { $0.folderId == id }))) ?? []
        let byBox = Dictionary(rows.map { ($0.boxId, $0) }) { a, _ in a }
        let failing: [(Mailbox, ReadCause, Date?)] = active.compactMap { b in
            let cur = byBox[b.id]
            let cause = cur?.causeOrNil() ?? (!usable(b) ? .signedOut : nil)
            return cause.map { (b, $0, cur?.nextAt) }
        }
        let fmt = DateFormatter()
        fmt.dateFormat = "HH:mm"
        if failing.isEmpty {
            if busy[id]?.looking == true { return }
            // Only a span that was read to its end is said to be read.
            let w = work
            if !w.through(f) { let (n, all) = w.far(id); FolderReadStatus.shared.set(id, ReadStatus(state: .reading, count: n, of: all)); return }
            FolderReadStatus.shared.set(id, ReadStatus(state: .allWell, time: fmt.string(from: f.checked)))
            return
        }
        let first = failing[0]
        let firstName = MailName.of(MailName.Box(address: first.0.address, provider: first.0.provider), allNames)
        let time = fmt.string(from: first.2 ?? .now)
        var status: ReadStatus
        if failing.count < active.count {
            let okNames = active.filter { b in !failing.contains { $0.0.id == b.id } }
                .map { MailName.of(MailName.Box(address: $0.address, provider: $0.provider), allNames) }
                .joined(separator: ", ")
            status = ReadStatus(state: .someFailing, cause: first.1, name: firstName, time: time, others: "\(okNames) is read.")
        } else if failing.allSatisfy({ $0.1 == first.1 }) {
            status = ReadStatus(state: .allFailingSame, cause: first.1, time: time)
        } else {
            status = ReadStatus(state: .allFailingDifferent, cause: first.1, name: firstName, time: time, more: failing.count - 1)
        }
        // The mails that wait for the server's word, for the line that says that it did not answer.
        if failing.contains(where: { $0.1 == .server }) { let (n, all) = work.far(id); status.count = all - n }
        FolderReadStatus.shared.set(id, status)
    }

    /// Reads a shared bank statement once in memory without persisting it to disk.
    func checkStatement(_ id: UUID, url: URL) async -> FolderWork.StatementResult {
        let leave = url.startAccessingSecurityScopedResource()
        defer { if leave { url.stopAccessingSecurityScopedResource() } }
        guard let data = try? Data(contentsOf: url) else { return .init(serverError: true) }
        let ext = url.pathExtension.lowercased()
        let text: String
        if ["txt", "csv"].contains(ext), let s = String(data: data, encoding: .utf8) ?? String(data: data, encoding: .isoLatin1) {
            text = s
        } else if let kind = FolderFiles.kind(data) {
            let tmp = FileManager.default.temporaryDirectory.appending(path: "stmt-\(UUID().uuidString).\(ext.isEmpty ? "bin" : ext)")
            do {
                try data.write(to: tmp)
            } catch {
                return .init(serverError: true)
            }
            defer { try? FileManager.default.removeItem(at: tmp) }
            let words = await FolderFiles.words(tmp, PaperFile(name: tmp.lastPathComponent, kind: kind, size: data.count), eye: app.pageEye())
            text = words.text
        } else {
            text = ""
        }
        guard !text.isBlank else { return .init() }
        return await work.checkStatement(id, text: text)
    }
    /// A person who was just taken out on their own page, until the list has said so.
    var peopleOut: PeopleOut?
    /// A bill that is none any more, whose page closed, until the page under it has said so.
    var billOut: BillOut?
    /// The line of `billOut` for a page of the folder `id`, once.
    func leftBill(_ id: UUID) -> (said: String, undo: () -> Void)? {
        guard let o = billOut, o.folder == id, let f = app.store.folder(id) else { return nil }
        billOut = nil
        if let told = o.told {
            return (o.said, { self.word(f) { $0.restoreTold(f, told) } })
        }
        return (o.said, { Task { await self.act(f) { await $0.undo(f, entries: o.was) } } })
    }
    /// Runs the 3-step merchant category resolution ladder (local -> cache -> bare-name web search) for one bill (#467, Decision 4).
    /// Caches resolved category per normalized `merchantKey` and returns the hit + offline flag.
    func lookupMerchant(_ f: Folder, bill: BillCase, manual: Bool) async -> (hit: MerchantCategory.LookupHit?, offline: Bool) {
        let state = FolderState(f.mails, f.entries, zone: .current)
        let earlier = BillCases.of(state, zone: .current, today: Day(now(), .current)).compactMap { c -> (String, BillCategories.ShelfKey)? in
            guard c.id != bill.id else { return nil }
            let shelf = BillCategories.resolve(c, overrides: f.told.merchantCategories).shelf
            guard shelf != .uncategorised && shelf != .oneOff else { return nil }
            return (c.read, shelf)
        }
        let orders = app.store.orderPages().map { $0.0.shown }
        let pastMails = f.mails.filter { !$0.isPaper && $0.place == .inside }.prefix(80).map { ($0.name, $0.subject, String($0.text.prefix(400))) }
        let mems = app.settings.aboutOff ? [] : app.memories.all.filter { !$0.never }
        let about = mems.filter(\.pinned).map(\.text)
        let memories = mems.filter { !$0.pinned }.map(\.text)
        let people = app.store.folders.filter(\.isPeople).flatMap { pf in
            pf.entries.filter { !$0.gone && $0.kind == .person }.map { "\($0.words) \($0.value)" }
        }
        let sources = MerchantCategory.LocalSources(
            ownerOverrides: f.told.merchantCategories,
            variants: f.told.merchantVariants,
            earlierBills: earlier,
            orders: orders,
            pastMails: pastMails,
            aboutMe: about,
            memories: memories,
            contacts: people
        )
        let billMail = f.mails.first { $0.id == bill.current?.mail }
        let parentText = billMail?.part.flatMap { pid in f.mails.first { $0.id == pid }?.text } ?? ""
        let billText = [billMail?.text ?? "", parentText].filter { !$0.isEmpty }.joined(separator: "\n")
        let country = SearchWhere.phone(app.settings.language).country
        let webSearchEnabled = Tools.named("web_search").map { app.settings.level($0) != .off } == true
        let res = await MerchantCategory.resolve(
            bill,
            billText: billText,
            country: country,
            sources: sources,
            autoEnabled: app.settings.resolveMerchantsAutomatically,
            manualTap: manual,
            webSearchEnabled: webSearchEnabled,
            now: now().timeIntervalSince1970,
            modelClassify: { [app] text in
                await app.decide([MerchantCategory.localQuestion], .obj(("bill", .string(text))), seconds: FolderDesk.wait).odds(MerchantCategory.asked)
            },
            search: { [app] q in
                await app.searchWeb(q).hits
            },
            classifyWeb: { [app] snippets in
                await app.decide([MerchantCategory.webQuestion], .obj(("snippets", .string(snippets))), seconds: FolderDesk.wait).odds(MerchantCategory.asked)
            }
        )
        let wentOffline = res.hit == nil && res.querySent != nil && !app.network
        let toCache = res.cached ?? (res.hit == nil && res.querySent != nil && !wentOffline
            ? BillCategories.CategoryEntry(
                category: BillCategories.ShelfKey.uncategorised.rawValue,
                source: BillCategories.sourceWeb,
                confidence: 0,
                updatedAt: now().timeIntervalSince1970
            )
            : nil)
        if let cached = toCache {
            let mKey = MerchantCategory.canonicalKey(bill.read, variants: f.told.merchantVariants)
            if !mKey.isEmpty {
                word(f) { $0.setMerchantCategory(f, merchantKey: mKey, category: cached.shelf, source: cached.source, confidence: cached.confidence) }
            }
        }
        return (res.hit, wentOffline)
    }

    /// Your bills, or nil before it is started.
    var bills: Folder? { app.store.folders.first(where: \.isBills) }
    /// What the page of a folder says once when it opens, such as why something could not go in while it was started.
    var notes: [UUID: String] = [:]
    /// Puts a copy of one of the app's own documents, attached files or pictures into `f`. A document or a file goes as its words, a picture as
    /// itself. Gives why it could not, or nil.
    func bring(_ f: Folder, _ thing: Filed) async -> String? {
        do {
            switch thing {
            case .document(let d): try work.addWords(f.id, .document, d.name, FolderPapers.words(d.kind, d.newest?.text ?? ""))
            case .file(let a):
                let text = a.text?.parts.joined(separator: "\n\n") ?? "", papers = app.store.privates
                if let from = papers.key(a), !text.isBlank { papers.copied(from, PrivatePapers.key(MailText.clean(text))) }
                try work.addWords(f.id, .document, a.name, text)
            case .picture(let e):
                guard let file = e.file, let d = try? Data(contentsOf: app.store.media.appending(path: file)) else { return "This picture is not on this iPhone any more." }
                try await work.addPaper(f.id, .shared, [d], name: thing.name)
            case .chat: return nil
            }
        } catch { return app.told(error, "The paper could not be kept.") }
        read(f.id)
        return nil
    }
    /// Puts `pictures` into the kept folder `f` as one paper called `title`. Gives why it could not, or nil.
    @discardableResult func bring(_ f: Folder, pictures: [Entry], title: String = "") async -> String? {
        let all = pictures.compactMap { $0.file.flatMap { try? Data(contentsOf: app.store.media.appending(path: $0)) } }
        guard !all.isEmpty else { return "This picture is not on this iPhone any more." }
        do { try await work.addPaper(f.id, .shared, all, name: title) } catch { return app.told(error, "The paper could not be kept.") }
        read(f.id)
        return nil
    }
    /// Puts the paper of a bill card into `f` and reads it. Gives the row of the paper there, for Undo.
    func keepBill(_ f: Folder, _ pdf: Data?, text: String, name: String) throws -> Int {
        let paper = try work.addBill(f.id, pdf, text: text, name: name)
        read(f.id)
        return paper
    }
    /// Puts the mail `id`, as a tool names it, into the folder `f`. Gives what to tell the person.
    func put(_ f: Folder, mail id: String) async -> String {
        if f.isPeople { return People.only }
        do {
            guard let (box, m) = try await app.mail.desk.mail(id) else { return "This mail is no longer in your mailbox." }
            guard work.put(f, box, m) else { return "It is in \(f.shown) already." }
            read(f.id)
            return "Kept in \(f.shown)."
        } catch { return told(error) }
    }

    // MARK: From the card and the page

    func keep(_ f: Folder, _ ticked: Set<Int>, without: Set<Int> = []) { work.keep(f, ticked, without: without); read(f.id) }
    /// Does a decision of the person at once and then reads what it brought in. Gives what `act` gave, for Undo.
    @discardableResult func word<T>(_ f: Folder, _ act: (FolderWork) -> T) -> T {
        let out = act(work)
        read(f.id)
        return out
    }
    /// The same for an action that asks the decision model: it awaits before reading what changed.
    @discardableResult func act<T>(_ f: Folder, _ act: (FolderWork) async -> T) async -> T {
        let out = await act(work)
        read(f.id)
        return out
    }
    func saw(_ f: Folder, _ news: Date) { f.saw(news); save() }
    func close(_ f: Folder) { f.state = .closed; var t = f.told; t.closedOn = Day(.now, .current).iso; f.told = t; save() }
    func open(_ f: Folder) { f.state = .kept; var t = f.told; t.closedOn = ""; f.told = t; save(); look(f.id, asked: true) }
    /// The person gives the folder `name`, or nil for Caboose's own name. Gives what `given` was, for Undo.
    @discardableResult func rename(_ f: Folder, _ name: String?) -> String { work.rename(f, name) }
    func restoreGiven(_ f: Folder, _ given: String) { work.restoreGiven(f, given) }
    /// What the person set of the trip of `f`. Gives what was there, for Undo.
    @discardableResult func setTrip(_ f: Folder, _ trip: TripData) -> TripData {
        var trip = trip
        let old = f.trip
        // A page writes from what it read before, and what was ticked in the meantime stays.
        trip.pack = old.pack
        if old != trip { f.trip = trip; try? app.store.context.save() }
        return old
    }

    /// The retry state kept for a folder, if its last try failed.
    private func retryState(_ id: UUID) -> ReadRetry.TryState? {
        let rows = (try? app.store.context.fetch(FetchDescriptor<MailCursor>(predicate: #Predicate { $0.folderId == id && $0.cause != "" }))) ?? []
        guard let row = rows.max(by: { $0.failures < $1.failures }), let cause = row.causeOrNil() else { return nil }
        let failedAt: Date
        if let next = row.nextAt {
            let wait = ReadRetry.waitSeconds(cause, max(row.failures, 1)) ?? 0
            failedAt = next.addingTimeInterval(-wait)
        } else { failedAt = .distantPast }
        return ReadRetry.TryState(cause: cause, failures: row.failures, lastFailedAt: failedAt)
    }

    private func recordRetry(_ id: UUID, _ error: Error?) {
        // The look of Your bills notes each mailbox by itself, see `BillLook`.
        guard let f = folder(id), !f.isBills else { return }
        let rows = (try? app.store.context.fetch(FetchDescriptor<MailCursor>(predicate: #Predicate { $0.folderId == id }))) ?? []
        if error == nil {
            for r in rows { if !r.cause.isEmpty { r.cause = ""; r.nextAt = nil; r.failures = 0 } }
            save()
            return
        }
        let fault = (error as? MailFault) ?? MailFault(.other, "")
        let cause = ReadLine.cause(fault.kind, noNetwork: !app.network)
        let prev = retryState(id) ?? ReadRetry.TryState()
        let state = ReadRetry.afterFailure(prev, cause: cause, now: .now)
        let row: MailCursor
        if let first = rows.first { row = first } else {
            row = MailCursor(folderId: id, boxId: 0)
            app.store.context.insert(row)
        }
        row.apply(.init(since: row.since, uidValidity: row.uidValidity, pending: row.pendingUids(), oldestDone: row.oldestDone), cause: state.cause, nextAt: ReadRetry.nextAt(state, now: .now), failures: state.failures)
        save()
    }

    /// Called when the phone comes back onto a network: folders that waited for it start their pass.
    private func waited() async {
        let rows = (try? app.store.context.fetch(FetchDescriptor<MailCursor>(predicate: #Predicate { $0.cause == "no_internet" }))) ?? []
        for id in Set(rows.map(\.folderId)) where retryState(id).map({ ReadRetry.due($0, now: .now, networkBack: true) }) == true {
            await look(id).value
        }
    }

    /// The folders whose run asked the mailboxes, or that have none to ask. Only then it can end or count what kept a look from them.
    @ObservationIgnored private var asked: Set<UUID> = []
    @ObservationIgnored private var going = false
    private static let gap = 60.0

    /// `goOn` at most once a minute, however often the network, the server or a mailbox changes.
    func wake(back: Bool = false) { again.ask(back: back) }
    @ObservationIgnored private lazy var again = OnceIn(Self.gap) { [weak self] back in
        guard let self else { return }
        #if DEBUG
        // The invented faults of this seed stay.
        if Debug.shellSeed == "folders19" { return }
        #endif
        if self.app.network { await self.waited() }
        await self.goOn(back: back)
    }

    /// The mailboxes that `f` needs and that want a sign-in, by their names on the screen.
    func signedOut(_ f: Folder) -> [FolderBox] {
        guard f.state == .kept, !f.isPeople else { return [] }
        let own = f.asksSome ? f.boxIds : nil, all = app.mail.all
        return all.filter { $0.read && own?.contains($0.id) != false && !usable($0) }.map { b in
            named(b)
        }
    }
    private func named(_ b: Mailbox) -> FolderBox {
        FolderBox(id: String(b.id), name: MailName.of(.init(address: b.address, provider: b.provider), app.mail.all.map { .init(address: $0.address, provider: $0.provider) }))
    }
    /// What stopped the look of `f`, with how the mailboxes are now.
    func stop(_ f: Folder) -> FolderStop? { .now(f.told.stop?.shown, signedOut(f), app.mail.all.map(named)) }
    /// Keeps what stopped the run of the folder `id`, or that nothing did, see `LookStop`.
    private func keepStop(_ id: UUID, _ fault: String, _ e: Error? = nil, silent: Set<Int> = []) {
        guard let f = app.store.folder(id) else { return }
        let looked = asked.contains(id), was = f.told.stop, out = signedOut(f).first?.name
        let server = e.map { LookStop.ofServer($0, network: app.network) }
        let why: (why: String, who: String)? = if let server, out == nil || LookStop.ofServer(server) { (server, "") } else if let out { (LookStop.signIn, out) }
            else if !fault.isEmpty, looked { (app.network ? LookStop.mail : LookStop.offline, "") } else { nil }
        let now = why.map { LookStop.after(was, $0.why, $0.who, self.now(), $0.why == LookStop.mail ? silent.sorted().map(String.init) : []) } ?? was.flatMap { $0.ofMail && !looked ? $0 : nil }
        if now != was { f.told.stop = now; save() }
    }
    /// Folders whose mailbox was signed out since say so without a look, which could not be made.
    private func noteSignedOut() {
        for f in app.store.folders where f.state == .kept {
            guard let out = signedOut(f).first?.name, f.told.stop?.ofServer != true, f.told.stop?.why != LookStop.signIn || f.told.stop?.who != out else { continue }
            f.told.stop = .after(f.told.stop, LookStop.signIn, out, now()); save()
        }
    }
    /// Takes up the looks that stopped: when the app is opened, when the network or the server is back, and after a sign-in. The usual round does
    /// the same in the background, and one that runs goes first. A sign-in that is still wanted is not tried. What stops one folder for a reason
    /// of the server or of a mailbox is noted for the others that wait for the same, and they are not tried. `back`: the server answers again.
    func goOn(back: Bool = false) async {
        guard !going else { return }
        going = true
        defer { going = false }
        await passes?.value
        noteSignedOut()
        func due(_ id: UUID) -> LookStop? { app.store.folder(id).flatMap { f in f.state == .kept ? f.told.stop.flatMap { takenUp(f, $0, back) ? $0 : nil } : nil } }
        var ids = app.store.folders.compactMap { f in due(f.id).map { (f.id, $0.last) } }.sorted { $0.1 < $1.1 }.map(\.0)
        while !ids.isEmpty, !Task.isCancelled {
            let id = ids.removeFirst()
            guard due(id) != nil else { continue }
            await look(id, asked: true).value
            guard let left = app.store.folder(id)?.told.stop else { continue }
            if left.why == LookStop.offline { break }
            guard left.ofServer || left.why == LookStop.mail else { continue }
            let same = ids.filter { app.store.folder($0)?.told.stop.map { $0.why == left.why && $0.meets(left.boxes ?? []) } == true }
            for id in same { if let f = app.store.folder(id) { f.told.stop = .after(f.told.stop, left.why, "", now()) } }
            if !same.isEmpty { save() }
            if left.ofServer { break }
            ids.removeAll { same.contains($0) }
        }
    }
    private func takenUp(_ f: Folder, _ s: LookStop, _ back: Bool) -> Bool {
        if app.store.shopPage(for: f.id)?.isShopping == true || !s.ofServer && !signedOut(f).isEmpty { return false }
        if s.why == LookStop.signIn || s.why == LookStop.offline || back && s.ofServer { return true }
        // A mail server that asked to be left alone for a while is.
        if s.ofMail, let r = retryState(f.id), r.cause == .askedToSlowDown, !ReadRetry.due(r, now: now(), opening: true) { return false }
        return !(0..<Self.gap).contains(now().timeIntervalSince(s.last))
    }

    enum RestsEnd { case all, none, file(String) }
    @discardableResult func look(_ id: UUID, asked: Bool = false, rests: RestsEnd = .all) -> Task<Void, Never> {
        run(id) { [weak self] w in
            guard let self else { return "" }
            if asked {
                switch rests { case .all: clearPictureRests(id); case .file(let name): clearPictureRest(id, name); case .none: break }
            }
            #if DEBUG
            if Debug.billSeed != nil, !asked { return "" }
            #endif
            guard let f = app.store.folder(id), app.store.shopPage(for: id)?.isShopping != true else { return "" }
            guard ReadLine.lookRuns(hasMail: !w.mail.boxes().isEmpty) else { self.asked.insert(id); recordRetry(id, nil); return "" }
            #if DEBUG
            if Debug.navSeed == "tripfailmail", !asked, let kept = busy[id], !kept.runs { return kept.fault }
            #endif
            let retry = retryState(id).map { ReadRetry.due($0, now: .now, opening: !asked) } ?? false
            guard asked || w.due(f, asked: false) || retry else { return "" }
            self.asked.insert(id)
            busy[id] = Busy(looking: true)
            do {
                let said = try await w.look(id) { n, of in FolderReadStatus.shared.set(id, ReadStatus(state: .reading, count: n, of: of)) }.joined(separator: " ")
                recordRetry(id, nil)
                return said
            } catch let e as MailFault { recordRetry(id, e); return Self.why(e) } catch let e as ToolFault { recordRetry(id, e); return e.told("") }
        }
    }
    /// Until the jobs of a folder are done, also those that came in the meantime.
    func settled(_ id: UUID) async { while let t = jobs[id]?.task { await t.value } }
    static func why(_ e: MailFault) -> String { e.kind == .offline ? "Your mailbox could not be reached." : e.told("") }
    private func clearPictureRests(_ id: UUID) {
        guard let f = app.store.folder(id), !f.told.pictureRests.isEmpty else { return }
        var told = f.told; told.pictureRests = [:]; f.told = told; save()
    }
    private func clearPictureRest(_ id: UUID, _ name: String) {
        guard let f = app.store.folder(id), f.told.pictureRests[name] != nil else { return }
        var told = f.told; told.pictureRests[name] = nil; f.told = told; save()
    }

    /// Reads what is not read yet and writes the sentences. What a mailbox could not say before is still so.
    private func read(_ id: UUID) { run(id) { [weak self] _ in self?.busy[id].flatMap { $0.mail ? $0.fault : nil } ?? "" } }

    /// Does `step`, which gives what kept it from the mailbox, and then reads.
    @discardableResult private func run(_ id: UUID, _ step: @escaping (FolderWork) async throws -> String) -> Task<Void, Never> {
        let before = jobs[id]?.task, mark = UUID()
        let task = Task<Void, Never> {
            await withTaskCancellationHandler { await before?.value } onCancel: { before?.cancel() }
            if !Task.isCancelled { await go(id, step) }
            if jobs[id]?.mark == mark { jobs[id] = nil }
        }
        jobs[id] = (mark, task)
        return task
    }
    private func go(_ id: UUID, _ step: (FolderWork) async throws -> String) async {
        let stay = Stay(app.away, nil, now: { .init(line: "", share: 0) }, over: { [weak self] in self?.jobs[id]?.task.cancel() })
        var left: Busy?
        asked.remove(id)
        do {
            let w = work
            spoken(w)
            let fault = try await step(w)
            await w.codes(id)
            // A server that is away does not keep the papers from the phone.
            var away: Error?
            do { try await w.read(id) { done, of in busy[id] = Busy(done: done, of: of) } } catch { try Task.checkCancellation(); away = error }
            if try await w.keepPapers(id, { busy[id] = Busy(papers: $0) }), away == nil { try await w.read(id) { done, of in busy[id] = Busy(done: done, of: of) } }
            if let away { throw away }
            await w.passes(id)
            await RentalDesk.look(app, w, id)
            keepStop(id, fault, silent: w.silent.ids)
            left = fault.isEmpty ? nil : Busy(fault: fault, mail: true)
            if app.store.folder(id)?.isBills == true { syncBillsReadStatus(id) }
        } catch {
            let cut = Task.isCancelled || error is CancellationError
            if !cut { keepStop(id, "", error) }
            left = cut ? nil : Busy(fault: app.told(error, "The mails could not be read."))
        }
        stay.end(done: left == nil)
        busy[id] = left
    }

    /// Live progress or end summary for **Bring in papers** on a health folder.
    struct BringState: Equatable {
        var reading = 0, total = 0, endLine = ""
        var active: Bool { total > 0 && reading > 0 }
    }
    var bring: [UUID: BringState] = [:]

    /// Copies unique picked files into `id` (SHA-256 dedupe) and reads each one in order. Outlives the screen.
    func bringPapers(_ id: UUID, urls: [URL]) {
        guard !urls.isEmpty else { return }
        Task { @MainActor in
            guard let f = app.store.folder(id), f.isHealth, f.state == .kept else { return }
            let existingHashes = Set(f.mails.compactMap(\.file).compactMap { pf -> String? in
                let url = FolderFiles.url(app.store, pf)
                return (try? Data(contentsOf: url)).map(HealthBring.sha256)
            })
            var incoming: [(URL, Data, String)] = []
            for url in urls {
                let leave = url.startAccessingSecurityScopedResource()
                defer { if leave { url.stopAccessingSecurityScopedResource() } }
                if let data = try? Data(contentsOf: url) {
                    incoming.append((url, data, HealthBring.sha256(data)))
                }
            }
            let dedupe = HealthBring.dedupe(existing: existingHashes, incoming: incoming.map(\.2))
            let w = work
            var addedIds: [Int] = []
            for idx in dedupe.kept {
                let (url, data, _) = incoming[idx]
                let before = Set((app.store.folder(id)?.mails ?? []).map(\.id))
                if (try? await w.addPaper(id, .shared, [data], name: url.lastPathComponent)) != nil ||
                    (app.store.folder(id)?.mails.contains { !before.contains($0.id) } == true) {
                    if let created = app.store.folder(id)?.mails.first(where: { !before.contains($0.id) && $0.isPaper }) {
                        addedIds.append(created.id)
                    }
                }
            }
            let total = addedIds.count
            spoken(w)
            for (i, pid) in addedIds.enumerated() {
                bring[id] = BringState(reading: i + 1, total: total)
                _ = await w.readOnePaper(id, paperId: pid)
                try? await w.readHealth(id, onlyIds: [pid])
            }
            bring[id] = BringState(endLine: HealthWords.broughtIn(added: total, skipped: dedupe.skipped))
        }
    }

    /// **Add a medicine** from a picture: reading, then the paper it became, or why it could not.
    struct MedRead: Equatable { var reading = false, paper = 0, fault = "" }
    var medRead: [UUID: MedRead] = [:]

    /// Puts a picture or file into the health folder `id` as a paper, reads it at once, and reads it for medicines with the numbers read twice
    /// when the server read a picture. Outlives the sheet: what is found waits in Check these when the sheet was closed.
    func readMedicines(_ id: UUID, _ how: FolderPaper, _ data: [Data], name: String = "") {
        medRead[id] = MedRead(reading: true)
        Task { @MainActor in
            let w = work
            do {
                let before = Set((app.store.folder(id)?.mails ?? []).map(\.id))
                try await w.addPaper(id, how, data, name: name)
                guard let p = app.store.folder(id)?.mails.first(where: { !before.contains($0.id) && $0.isPaper }) else { throw ToolFault(HealthWords.medNotKept) }
                #if DEBUG
                if let fake = Debug.medRead, let f = app.store.folder(id) {
                    f.mails = f.mails.map { o in var o = o; if o.id == p.id { o.text = fake.page; o.reader = .server }; return o }
                    f.entries += HealthPhoto.medicines(HealthCheck.check(fake.said, page: fake.page), mail: p.id, at: .now, phone: fake.phone, next: { f.numbered() })
                    var told = f.told; told.health.append(p.id); f.told = told
                    medRead[id] = MedRead(paper: p.id)
                    return
                }
                #endif
                _ = await w.readOnePaper(id, paperId: p.id)
                var phone: [Int: String] = [:]
                switch app.store.folder(id)?.mails.first(where: { $0.id == p.id })?.reader {
                case .server: phone[p.id] = await w.phoneWords(id, p.id)
                case .phone, .poor: phone[p.id] = ""
                case nil: break
                }
                spoken(w)
                try await w.readHealth(id, onlyIds: [p.id], phone: phone)
                medRead[id] = MedRead(paper: p.id)
            } catch {
                medRead[id] = MedRead(fault: app.told(error, HealthWords.medNotRead))
            }
        }
    }

    /// Resumes reading unread health papers (those not yet in `told.health`) when a health folder opens.
    func resumeUnreadHealthPapers(_ id: UUID) {
        if bring[id]?.active == true { return }
        guard let f = app.store.folder(id), f.isHealth, f.state == .kept else { return }
        let unread = HealthBring.unreadPaperIds(f.mails, told: Set(f.told.health))
        guard !unread.isEmpty else { return }
        Task { @MainActor in
            let w = work
            spoken(w)
            let total = unread.count
            for (i, pid) in unread.enumerated() {
                bring[id] = BringState(reading: i + 1, total: total)
                if let mail = app.store.folder(id)?.mails.first(where: { $0.id == pid }), mail.text.isBlank {
                    _ = await w.readOnePaper(id, paperId: pid)
                }
                try? await w.readHealth(id, onlyIds: [pid])
            }
            bring[id] = nil
        }
    }

    /// Once the person's language changed, the sentences on top are written again in it.
    private func spoken(_ w: FolderWork) {
        guard app.settings.saidIn != w.language else { return }
        w.unsay()
        app.settings.saidIn = w.language
    }

    func remove(_ f: Folder) {
        jobs[f.id]?.task.cancel()
        was[f.id] = f.state
        f.state = .removed
        save()
    }
    func undo(_ f: Folder) { f.state = was[f.id] ?? .kept; save(); look(f.id) }
    /// Puts a paper in and reads it. Gives why it could not be kept, or nil.
    func paper(_ f: Folder, _ how: FolderPaper, _ came: [Data], name: String = "", replace: Int = 0, swapped: (PaperSwap) -> Void = { _ in }) async -> String? {
        do { try await work.addPaper(f.id, how, came, name: name, replace: replace).map(swapped) } catch { return app.told(error, "The paper could not be kept.") }
        read(f.id)
        return nil
    }
    /// Its page was left, so a folder that was deleted on it is gone for good.
    func left(_ id: UUID) {
        guard let f = app.store.folder(id), f.state == .removed else { if let f = app.store.folder(id) { work.leftPapers(f) }; return }
        let candidates = app.store.privates.hashes(of: f)
        app.store.erase(f)
        app.store.freeExchanges()
        save()
        FolderFiles.tidy(app.store)
        app.store.privates.prune(candidates)
    }

    // MARK: By itself

    /// Plans the notices again whenever something in a folder changes, whoever changed it.
    func watch() {
        Task { await work.recheckBills(); settleCards() }
        mark = marked()
        saved = NotificationCenter.default.addObserver(forName: ModelContext.didSave, object: app.store.context, queue: nil) { [weak self] _ in
            MainActor.assumeIsolated { if let self, case let now = self.marked(), now != self.mark { self.mark = now; self.settleCards(); PlannedNotices.soon() } }
        }
    }
    private func marked() -> Int { app.store.everyFolder.filter { $0.state == .kept }.reduce(into: Hasher()) { h, f in h.combine(f.id); h.combine(f.name); h.combine(f.given); h.combine(f.turns); h.combine(f.toldText); h.combine(f.seen) }.finalize() }

    /// Whether there is anything to look for while nobody uses Caboose: an open folder, and a mailbox that can be read.
    private var looks: Bool { app.ready && starts && (!app.store.folders.isEmpty || app.shop.hasMailbox) }
    /// When iOS should start Caboose to look again.
    var wakes: Date? { looks ? .now + Self.every : nil }
    private static let every = 900.0, ahead = 12

    /// Looks after every open folder: searches the mailboxes, reads what came, and says what is due. One at a time.
    func pass() async {
        #if DEBUG
        // Its mailboxes are invented too.
        if Debug.shellSeed == "folders19" { return }
        #endif
        if let passes { return await passes.value }
        let task = Task { await once(); passes = nil }
        passes = task
        await task.value
    }
    private func once() async {
        let start = now()
        noteSignedOut()
        let regular = app.store.folders.filter { app.store.shopPage(for: $0.id)?.isShopping != true }
        if looks, regular.contains(where: { work.due($0) }) {
            let timed = RunLog.shared.took(.mail, way: app.away.open() ? .app : .background, now: start)
            // iOS may have started the app for this, and then nothing is known of the server yet.
            if app.link != .ok { await app.refresh(quiet: true) }
            for id in regular.map(\.id) where !Task.isCancelled { await look(id).value }
            // What the evening would have to ask is looked for in the folder first.
            for id in regular.map(\.id) where !Task.isCancelled { await work.lookAhead(id) }
            if let timed { RunLog.shared.end(timed, Task.isCancelled ? .cut : .done) }
            RunLog.shared.ask(.mail, at: start + Self.every)
        } else if !looks { RunLog.shared.forget(.mail) }
        // Two bookings that hold make a trip folder, also of folders from before the update.
        work.trips(regular)
        work.closeAfterTrips(regular)
        let leave = await FolderBell.Leave.now()
        // The look for new orders needs no permission to notify: it runs with the notices refused too.
        if !Task.isCancelled { await app.shop.lookForNewOrders() }
        if !Task.isCancelled { await app.parcels.look() }
        if leave.may, !Task.isCancelled {
            for f in app.store.folders where app.store.shopPage(for: f.id)?.isShopping != true {
                let told = f.told
                guard let n = work.notice(f) else { continue }
                let content = FolderBell.content(f.shown, n.nudges, n.lines, named: leave.named, moves: n.moves, quiet: n.quiet, shut: f.isHealth && app.lock.isEnabled)
                if FolderBell.leads(n.nudges), let more = MorningNotice.waiting(Router.waiting(Moment(now(), .current), besides: f.id)) { content.body += "\n\(more)" }
                let took = await FolderBell.post(FolderBell.name(f.id, Day(now(), .current)), content)
                // Nobody saw it, so the next pass says it.
                if !took { f.told = told; save() }
            }
        }
        if !Task.isCancelled, app.list == nil, app.link != .down { await app.refresh(quiet: true) }
        // Old pictures are looked at last, after every reminder and notice is out, with one bound of tries for the whole run.
        if !Task.isCancelled {
            var left = FolderFiles.relookMax
            let relooker = work
            for f in app.store.folders where f.state == .kept {
                if left <= 0 { break }
                let r = await relooker.relookOld(f.id, most: left, locked: app.lock.isLocked(f))
                left -= r.tries
                if r.stopped { break }
            }
        }
    }
    /// The time that iOS gave is over.
    func timeUp() { passes?.cancel(); jobs.values.forEach { $0.task.cancel() } }

    /// The notices that the folders want to have shown, if nothing changes.
    func ahead(_ leave: FolderBell.Leave) -> [Planned] {
        bells = [:]
        let now = Moment(now(), .current)
        return app.store.folders.flatMap { f -> [Planned] in
            work.caughtUp(f)
            guard leave.may else { return [] }
            return work.remind(f).ahead(Self.ahead, folder: f.shown).filter { $0.at > now }.enumerated().map { n, p in
                var out = Planned(id: FolderBell.name(f.id, p.at.day), at: p.at.date(), content: FolderBell.content(f.shown, p.nudges, p.lines, named: leave.named, moves: p.moves, shut: f.isHealth && app.lock.isEnabled), lines: p.things, leads: FolderBell.leads(p.nudges))
                out.evening = p.nudges.allSatisfy(\.evening)
                #if DEBUG
                out.turn = n + 1
                #endif
                bells[f.id, default: []].append(.init(id: out.id, at: out.at, keys: p.nudges.map(\.key)))
                return out
            }
        }
    }
    /// The birthdays of Your people while the reminders of that folder are on.
    func birthdays(_ now: Date) -> [Ahead.One] {
        guard let f = app.store.everyFolder.first(where: { $0.isPeople && $0.state == .kept }), !f.told.off else { return [] }
        return Ahead.birthdays(People.Book(f.entries, today: Day(now, .current)).birthdays, folder: f.id, .current)
    }
    /// The bookings and appointments of every folder whose reminders are on, for the notices of `Ahead`. `page`: a folder that is
    /// open counts too.
    /// `all`: also those of the folders whose reminders are off, for the list by day.
    func moments(page: UUID? = nil, all: Bool = false) -> [Ahead.One] { days.booked(page: page, all: all) }
    /// What the folders have for the list by day.
    @ObservationIgnored private(set) lazy var days = FolderDays(app)
    @ObservationIgnored private var bells: [UUID: [Folder.Bell]] = [:]
    /// iOS took the notices `ids`. Once their time is over, they were said.
    func planned(_ ids: Set<String>) {
        for f in app.store.folders { let new = (bells[f.id] ?? []).filter { ids.contains($0.id) }; if f.bells != new { f.bells = new } }
        save()
    }
    /// A button of a notice. No page has to be open for it.
    func did(_ act: String, _ id: UUID, about: [String], step: Int?) {
        guard let f = folder(id) else { return }
        switch act {
        case FolderBell.ordered: if let step { work.markOrdered(f, entryId: step, on: Day(.now, .current)) }
        case FolderBell.done: if work.done(f, step: step) != nil { read(id) }
        case FolderBell.later: work.later(f, about)
        default: close(f)
        }
    }
    /// The page shows what there is to say.
    func seen(_ f: Folder, card: MomentCard.Card? = nil) { work.seen(f); if let card { AheadBell.seen(card, app) }; Task { await FolderBell.clear(f.id) } }
    /// The person closed the moment of `card` on the page. Gives what to say, and Undo.
    func closed(_ f: Folder, _ card: MomentCard.Card) -> (said: String, undo: () -> Void)? {
        guard let id = work.close(f, card) else { return nil }
        return ("\(card.closing) at \(FolderTrip.shown(Moment(now(), .current).minute))", { [weak self] in self?.work.reopen(f, id) })
    }

    /// A restore puts other folders in their place.
    func stop() { jobs.values.forEach { $0.task.cancel() }; busy = [:] }
    private func save() { try? app.store.context.save() }
}
