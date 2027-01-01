import PassKit
import SwiftData
import SwiftUI
import UniformTypeIdentifiers
import UserNotifications

private struct BringNoticeSheet: View {
    let server: String
    let onCancel: () -> Void
    let onPick: () -> Void
    @Environment(\.dynamicTypeSize) private var type

    var body: some View {
        let buttons = ButtonPairView {
            Button(HealthWords.cancel, action: onCancel).buttonStyle(OutlineButton(fill: true))
            Button(HealthWords.pickPapers, action: onPick).buttonStyle(MainButton())
        }
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 16) {
                    Text(HealthWords.bringNotice(server))
                        .voice(.body)
                        .fixedSize(horizontal: false, vertical: true)
                        .frame(maxWidth: .infinity, alignment: .leading)
                    if type.isAccessibilitySize {
                        buttons
                    }
                }
                .padding(20)
            }
            .grounded()
            .navigationTitle(HealthWords.bringInPapers)
            .toolbarTitleDisplayMode(.inline)
            .safeAreaInset(edge: .bottom, spacing: 0) {
                if !type.isAccessibilitySize {
                    buttons
                        .padding(.horizontal, 20)
                        .padding(.vertical, 12)
                        .background(Ink.ground)
                        .overlay(alignment: .top) { Rule() }
                }
            }
        }
        .presentationDetents(type.isAccessibilitySize ? [.large] : [.medium, .large])
    }
}

/// One mail of a folder, opened at a sentence of it.
nonisolated struct FolderPlace: Hashable {
    let folder: UUID, mail: Int
    var quote = ""
    /// Under the lock though its folder is not: the mail of a medical bill.
    var locked = false
}

/// The last value that was worked out, for as long as its `Key` is the same. No view watches it, so filling it draws nothing.
private final class Once<Key: Equatable, Value> {
    private var last: (key: Key, value: Value)?
    func of(_ key: Key, _ make: () -> Value) -> Value {
        if let last, last.key == key { return last.value }
        let value = make()
        last = (key, value)
        return value
    }
}

/// Where one matter stands. Everything on it but the sentences on top is made by the app from the checked entries.
struct FolderPage: View {
    let id: UUID
    let healthDest: HealthDest?
    @Environment(AppModel.self) private var app
    @Environment(Router.self) private var router
    @Environment(\.scenePhase) private var phase
    @Environment(\.dynamicTypeSize) private var type
    @Query private var found: [Folder]
    @Query(sort: [SortDescriptor(\NotSuggested.at, order: .reverse), SortDescriptor(\NotSuggested.number, order: .reverse)]) private var notSuggested: [NotSuggested]
    @State private var state = FolderState([], [])
    /// Which `state` it is. What follows from it is worked out once for each, and not at each draw.
    @State private var turn = 0
    @State private var termsOnce = Once<Int, AgreementTerms.Result>()
    @State private var toldOnce = Once<ToldKey, AgreementTerms.Result>()
    @State private var ticketsOnce = Once<TicketsKey, TicketDesk>()
    private struct ToldKey: Equatable { let turn: Int, told: [CancelTold] }
    private struct TicketsKey: Equatable {
        let turn: Int, told: [CancelTold], kind: String, shown: String, trip: TripData, events: [TripEvent], codes: [Int: [DetectedCode]], lost: Set<Int>, now: Date, today: Day, same: [String: Bool]
    }
    /// Your bills as its page draws it, and whether this visit shows that the first look ended.
    @State private var bills: BillsView?
    @State private var billsDone = false
    @State private var billsWork: BillsWork?
    /// The mails and papers of `state` that are under the lock though the folder is not, each with the name that its row shows, see `PrivatePapers`.
    @State private var medical: [Int: String] = [:]
    @State private var more = false
    /// Of Your people: the sheet that is open, and the words of its search.
    @State private var peopleAsk: PeopleAsk?
    @State private var findPeople = ""
    /// The letter that was tapped is gone.
    @State private var missing = false
    /// What the sheet with the rest of a row is about.
    @State private var row: FolderItem?
    @State private var asks = false
    @State private var fixing: FolderEntry?
    /// The chips of Numbers and of the bookings in the days, which was copied and which is held.
    @State private var numberChips = ChipState()
    @State private var numberHeld: NumberHeld?
    /// What `numberHeld`'s sheet does once it is gone.
    @State private var numberThen: (() -> Void)?
    @State private var numberPick: PartPicker.Held?
    @State private var replying: FolderEntry?
    @State private var sharing = false
    @State private var renaming = false
    /// What is right? of a trip is open.
    @State private var framing = false
    @State private var termSource: TermSourceTarget?
    @State private var termAll: TermAllTarget?
    @State private var termCompare: TermCompareTarget?
    /// The events of the calendar inside the days of the trip, read only when the person turned Your calendar on for this folder.
    @State private var tripEvents: [TripEvent] = []
    /// The lines for calendars that were not read for the trip.
    @State private var tripMissed: [String] = []
    /// Stops that a booking brought in, with their receipt, until the page is left.
    @State private var receipts: [(key: String, words: String)] = []
    @State private var ticket: FolderMail?
    @State private var paperCodes: [Int: [DetectedCode]] = [:]
    /// The papers that `paperCodes` was read from, see `boardingKey`.
    @State private var codesOf = ""
    /// The papers whose file is not there any more. Their codes may still be kept.
    @State private var paperLost: Set<Int> = []
    @State private var openPass: OpenPass?
    @State private var walletPass: WalletTarget?
    /// The ticket that the full screen opens at, by its id: the list behind it can change. Each tap is one of its own, so a second tap on the
    /// notice goes back to its ticket when the person swiped to another.
    struct OpenPass: Identifiable { let id = UUID(); let ticket: String }
    private struct WalletTarget: Identifiable { let id = UUID(); let pass: PKPass }
    /// What was taken away last, and the way back.
    @State private var back: Back?
    /// The move sheet that is open.
    @State private var moving: FolderMoveTarget?
    /// Picking several rows to move or take out together.
    @State private var picking = false
    @State private var picked = Set<Int>()
    @State private var joinPick = false
    /// What was seen before this visit. What came after it stays pointed out until the page is left.
    @State private var since: Date??
    private struct Back: Identifiable { let id = UUID(), said: String, undo: (() -> Void)?; var open: (() -> Void)? = nil }
    /// The reminders as they are now. Nil while the folder is not open.
    @State private var remind: FolderRemind?
    @State private var reminding: Task<Void, Never>?
    /// The silence that stands open, once the mailboxes have said that no answer is there.
    @State private var quiet: Nudge?
    @State private var writes: Nudge?
    /// What iOS lets Caboose show.
    @State private var leave: UNAuthorizationStatus?
    /// The booking whose menu is open, the days of a trip that are over are shown too, and what goes to the calendar.
    @State private var timing: MissingTimeOf?
    /// The planned stop whose page is open, with its day. One state, since a sheet does not see a second one that the page never reads.
    @State private var changing: Planned?
    private struct Planned: Identifiable { let day: TripStops.DayPlan, stop: PlannedStop; var id: Int { stop.id } }
    /// Where the places of the planned days are, as far as the iPhone knows.
    @State private var places = Leave.Known()
    @State private var tried = LeaveDesk.Tried()
    @State private var allDays = false
    @State private var adding: TripAdd?
    /// The rental or the stay whose end was opened from the list of days, and what follows once its sheet is gone.
    @State private var returning: FolderEntry?
    @State private var returned: (() -> Void)?
    @State private var showAllOrders = false
    @Environment(\.openURL) private var openURL
    /// The Food and rides screen, all of Your shopping or, from a trip, only that trip's days.
    @State private var foodRides: FoodRidesSpan?
    private struct FoodRidesSpan: Hashable { var from: Day?, to: Day? }
    /// The gift idea whose own page is open.
    @State private var gift: UUID?
    @State private var bringingNotice = false
    @State private var bringingFiles = false
    @State private var showAddWatch = false
    @State private var pickingMails = false
    @State private var addRequest: AddRequest?
    /// What a row of Add goes on with once its sheet is gone.
    @State private var addNext: (() -> Void)?
    @State private var addingIdea = false
    @State private var retake = PaperRetake()
    private struct AddRequest: Identifiable { let id = UUID(); let choice: FolderAddChoice; var day: Day? = nil; var missing: TripTickets.Missing? = nil }
    @State private var editingMedicine: MedicineSheetTarget?
    private struct MedicineSheetTarget: Identifiable { let id = UUID(); let entry: FolderEntry? }
    @State private var orderingMedicine: FolderEntry?
    @State private var pack = PackLook()
    /// **Add a medicine**: its three ways, the camera, the files, and the review of what a picture held.
    @State private var addingMedicine = false
    @State private var medCamera = false
    @State private var medCameraOff = false
    @State private var medFiles = false
    @State private var reviewingMedicine = false
    @State private var linkingMedicine: FolderEntry?
    @State private var editingPractice = false
    @State private var selectedDiagnosis: HealthRead.DiagnosisRow?
    @State private var addingPerson = false
    @State private var rolePerson: FolderEntry?
    @State private var bookingEntry: FolderEntry?
    @State private var findDoctorTarget: FindDoctorTarget?
    @State private var reviewEditingMedicine: FolderEntry?
    private struct FindDoctorTarget: Identifiable { let id = UUID(); var kind = "" }
    /// Add a doctor, or one of Your doctors to change.
    private struct DoctorTarget: Identifiable { let id = UUID(); var entry: FolderEntry? }
    @State private var doctorTarget: DoctorTarget?
    /// My doctor on a found doctor when one of that kind is set already: Keep both or Replace.
    private struct Instead: Identifiable { let id = UUID(), entry: FolderEntry, name: String }
    @State private var instead: Instead?
    @State private var promptedLock = false
    @State private var addReceipt = false
    @State private var screenToken = UUID()
    /// False while another page lies over this one.
    @State private var onScreen = false
    @State private var whereOpen = false
    @State private var connecting = false
    @State private var statementPick = false
    @State private var statementState: StatementUi? = nil
    @State private var titleHidden = false
    @State private var scrollTop = 0
    @State private var bringAnswers: [String: Bool] = [:]
    @State private var cardNow = Date.now
    /// Where the notice that opened the page led, so its row stays on view.
    @State private var opened: FolderSpot.Part?

    init(id: UUID, healthDest: HealthDest? = nil) { self.id = id; self.healthDest = healthDest; _found = Query(filter: #Predicate { $0.id == id }) }
    /// The questions asked from the box at the foot, see docs/design/folder-work.md.
    private var asking: FolderAsking { router.asking(id) }
    private var folder: Folder? { found.first }
    private var folderGone: Bool {
        guard let folder, folder.isThere else { return true }
        return folder.state == .removed
    }
    private func closeFolderSheets() {
        peopleAsk = nil; missing = false; row = nil; asks = false; more = false; fixing = nil
        numberHeld = nil; numberThen = nil; numberPick = nil; replying = nil
        sharing = false; renaming = false; framing = false
        termSource = nil; termAll = nil; termCompare = nil
        ticket = nil; openPass = nil; walletPass = nil
        moving = nil; picking = false; picked = []; joinPick = false; writes = nil
        timing = nil; changing = nil; adding = nil; returning = nil; returned = nil
        bringingNotice = false; bringingFiles = false; showAddWatch = false; pickingMails = false
        addRequest = nil; addNext = nil; addingIdea = false
        editingMedicine = nil; orderingMedicine = nil; addingMedicine = false
        medCamera = false; medFiles = false; reviewingMedicine = false; linkingMedicine = nil
        editingPractice = false; selectedDiagnosis = nil; addingPerson = false
        rolePerson = nil; bookingEntry = nil; findDoctorTarget = nil; doctorTarget = nil; instead = nil
        reviewEditingMedicine = nil
        addReceipt = false; whereOpen = false; connecting = false; statementPick = false; statementState = nil
        if app.shop.tracking == id { app.shop.tracking = nil }
        if app.shop.findResult != nil { app.shop.findResult = nil }
        if asking.open { asking.close(app, router) }
    }
    @State private var relookSeen = false
    /// The message of a relook line, or nil when no old picture was looked at again.
    private var relookLine: String? {
        guard let folder, folder.state != .removed, !isHealthLocked, !relookSeen else { return nil }
        let n = Set((folder.isBills ? state.mails : folder.mails).filter { $0.isPaper && $0.place == .inside && $0.photoBy == PhotoLook.byOld }.map { $0.file?.name ?? "row-\($0.id)" }).count
        if n == 0 { return nil }
        return n == 1 ? "Some words on an older picture no longer count here." : "Some words on \(n) older pictures no longer count here."
    }
    private func undoRelook() {
        guard let folder else { return }
        _ = desk.word(folder) { $0.undoOldLook(folder.id) }
    }
    private var desk: FolderDesk { app.folders }
    private var hasMail: Bool { !app.mail.all.isEmpty }
    private var shopPage: ShopPage? { folder.flatMap { app.store.shopPage(for: $0.id) } }

    /// What became of a folder that was closed or deleted stands at the top.
    private var list: some View {
        ScrollViewReader { reader in
            List {
                if let folder { Rows(of: folder) { if folder.state == .removed { gone(folder) } else { parts(folder) } } } else { Text("This folder is no longer here.").voice(.body).padding(.vertical, 8).plainRow().listRowSeparator(.hidden) }
            }
            .environment(\.editMode, .constant(picking ? EditMode.active : EditMode.inactive))
            .onChange(of: folder?.state) { reader.scrollTo(Self.top, anchor: .top) }
            // A row that the notice brings on view is there only now.
            .onChange(of: opened) { _, now in if let now { reader.scrollTo(now, anchor: .top) } }
            .onChange(of: scrollTop) { reader.scrollTo(Self.top, anchor: .top) }
            .onChange(of: picking) { _, now in if now { reader.scrollTo(AnyHashable("Mails"), anchor: .top) } }
            // What a notice leads to may be there only when the mailboxes have answered, and what they bring may push it down.
            .task(id: goal) {
                guard let goal else { return }
                await desk.settled(id)
                guard !Task.isCancelled else { return }
                opened = resolveGoal(goal)
                withAnimation { reader.scrollTo(resolveGoal(goal), anchor: .top) }
                router.spot = nil
            }
            #if DEBUG
            .seedScroll()
            #endif
        }
    }
    private static let top = "top"
    private var boxed: Bool { healthDest == nil && asks(folder) && !picking }
    /// The bring summaries of the folder, for the one decision question that joins lines with one meaning.
    private var bringLines: [String] {
        // The page of Your bills says nothing of what to bring, and reading the terms of many hundred bills at every drawing takes long.
        guard let folder, !folder.isBills else { return [] }
        let lines = terms.agreements.flatMap { a in
            a.effective.filter { $0.fact.topic == "bring" }.map { $0.fact.summary.trimmingCharacters(in: .whitespacesAndNewlines) }
        }.filter { !$0.isEmpty }
        var seen = Set<String>()
        return lines.filter { seen.insert($0).inserted }.sorted()
    }
    /// The part that a notice leads to, when it is on the page.
    private var goal: FolderSpot.Part? {
        guard let s = router.spot, s.folder == id, remind != nil else { return nil }
        return switch s.part { case .next: .next; case .quiet: quiet == nil ? nil : .quiet; case .news: state.news(since ?? nil).none ? nil : .news; case .entry, .card: s.part; case .ticket, .bill, .pack, .medicine, .order: nil }
    }
    /// The medicine that a packing list leads to, or the sheet that orders it.
    private var askedMedicine: FolderSpot.Part? {
        guard let s = router.spot, s.folder == id, folder?.isHealth == true, !isHealthLocked else { return nil }
        return switch s.part { case .medicine, .order: s.part; default: nil }
    }
    /// The ticket that a notice leads to, once the codes of the papers are read. The full screen opens at it.
    private var askedTicket: String? {
        guard let s = router.spot, s.folder == id, case .ticket(let asked) = s.part, let folder, remind != nil, !isHealthLocked else { return nil }
        let key = boardingKey(folder)
        return key.isEmpty || key == codesOf ? asked : nil
    }
    /// Follows a notice's entry id through the replacement chain to the entry the page shows now, and to the next card when it folds it.
    private func resolveGoal(_ part: FolderSpot.Part) -> FolderSpot.Part {
        FolderSpot.shown(part, entries: state.given, card: folder.flatMap { nextCard($0, now: .now) })
    }
    /// How many rows it takes to show the one a notice is about.
    private func noticed(_ l: [FolderEntry]) -> Int {
        guard case .entry(let id)? = opened else { return 0 }
        return (l.firstIndex { $0.id == id } ?? -1) + 1
    }
    private var people: People.Book? { folder?.isPeople == true ? People.Book(state.given, today: Day(.now, state.zone), zone: state.zone) : nil }
    private var isHealthLocked: Bool {
        _ = app.lock.revision
        guard let folder, folder.isHealth else { return false }
        return app.lock.isLocked(folder)
    }

    var body: some View {
        healthSubLock(
            applyActivity(
                applyLifecycle(
                    applyChrome(
                        folderWorkHost(folderContent)
                    )
                )
            )
        )
    }
    @ViewBuilder private var pageContent: some View {
        Group {
            if let healthDest {
                healthDestination(healthDest)
            } else if isHealthLocked, let folder {
                lockedGate(folder)
            } else {
                list.listStyle(.plain).scrollContentBackground(.hidden).cutAbove(box: boxed).grounded(over: boxed)
            }
        }
    }
    private var folderSheets: some View {
        applyTermsSheets(
            applyActionSheets(
                applyPassAndEditSheets(
                    applyItemSheets(
                        applyCoreModifiers(pageContent)
                    )
                )
            )
        )
    }
    private func applyCoreModifiers<V: View>(_ content: V) -> some View {
        content
            .choices($missing, "This letter is not on this iPhone any more.")
            .refreshable { if folder?.state == .kept && !isHealthLocked { desk.look(id, asked: true) } }
            // Your bills is worked out again by itself, see `showBills`.
            .onChange(of: app.store.privates.turn) { if let folder, !folder.isBills { medical = app.store.privates.covered(folder) } }
            // The rows of private papers and of medical bills hide again when the five minutes end while the page is open.
            .task(id: [app.lock.revision, medical.isEmpty ? 0 : 1]) {
                guard !medical.isEmpty, let left = app.lock.left, (try? await Task.sleep(for: .seconds(left))) != nil else { return }
                app.lock.look()
            }
            .background { Color.clear.choices($more, "Folder options") { folder.map(choices) ?? [] } }
            .background { Color.clear.choices($asks, row.map(rowTitle) ?? "") { row.map(choices) ?? [] } }
            .environment(\.chipState, numberChips)
            .environment(\.numberHold) { numberHeld = $0 }
            .overlay(alignment: .bottom) { CopiedNote(state: numberChips).dynamicTypeSize(...DynamicTypeSize.accessibility1) }
    }
    private func applyItemSheets<V: View>(_ content: V) -> some View {
        content
            .sheetUnderLock(item: $numberHeld, onDismiss: { numberChips.held = nil; let next = numberThen; numberThen = nil; next?() }) { numberHeldSheet($0) }
            .sheetUnderLock(item: $numberPick) { PartSheet(held: $0, label: "") { _ in } }
            .sheetUnderLock(item: $changing) { p in StopSheet(stop: p.stop, days: span(p.stop.day), more: plannedChoices(p)) { change(p, $0, $1, $2, $3) } }
            .task(id: PlacesKey(asked: stopAddresses, news: app.leave.news)) { [asked = stopAddresses] in
                await app.leave.locate(asked, tried) { k in
                    // What the iPhone keeps no more is still known to this page.
                    let before = places
                    places = k; places.spots.merge(before.spots) { new, _ in new }; places.zones.merge(before.zones) { new, _ in new }
                }
            }
            .sheetUnderLock(item: $timing) { t in TimeSheet(ask: t.ask) { writeTime(t, $0) } }
            .sheetUnderLock(item: $adding) { TripCalendar(stops: $0.stops) }
            .sheetUnderLock(item: $returning, onDismiss: { let next = returned; returned = nil; next?() }) { e in returnSheet(e) }
    }
    private func applyPassAndEditSheets<V: View>(_ content: V) -> some View {
        content
            .onChange(of: askedMedicine, initial: true) { _, asked in handleAskedMedicine(asked) }
            .packs(folder, pack)
            .onChange(of: askedTicket, initial: true) { _, asked in handleAskedTicket(asked) }
            .viewerUnderLock(item: $openPass) { openPassViewer($0) }
            .sheetUnderLock(item: $walletPass) { AddToWalletSheet(pass: $0.pass) }
            .sheetUnderLock(isPresented: $sharing, covered: !medical.isEmpty, paper: sharing && !ofHealth(), when: .closes) { if let folder { FolderShare(folder: folder, state: state) } }
            .sheetUnderLock(isPresented: $renaming) { if let folder { FolderRenameSheet(folder: folder) { said, old in back = Back(said: said) { app.folders.restoreGiven(folder, old) } } } }
            .paperOpen($ticket, covered: { medical[$0.id] != nil }, words: read)
            .sheetUnderLock(item: $fixing) { fixingSheet($0) }
    }
    private func applyActionSheets<V: View>(_ content: V) -> some View {
        content
            .sheetUnderLock(item: $addRequest, onDismiss: { let next = addNext; addNext = nil; next?() }) { addRequestSheet($0) }
            .sheetUnderLock(isPresented: $pickingMails) { pickingMailsSheet }
            .sheetUnderLock(item: $writes) { n in if let folder { FolderMailSheet(folder: folder, about: n) { back = Back(said: $0, undo: nil) } } }
            .sheetUnderLock(isPresented: $addReceipt) { addReceiptSheet }
            .sheetUnderLock(isPresented: $whereOpen) { whereOpenSheet }
            .sheetUnderLock(isPresented: $connecting) { AddMailView() }
            .sheetUnderLock(item: $statementState) { statementSheet($0) }
            .fileImporter(isPresented: $statementPick, allowedContentTypes: [.pdf, .image, .plainText, .commaSeparatedText]) { handleStatementPick($0) }
            .sheetUnderLock(item: $moving) { t in
                if let folder {
                    FolderMoveSheet(from: folder, target: t) { to in performMove(t, to) } onNew: { name in performMoveNew(t, name) }
                }
            }
            .sheetUnderLock(isPresented: $joinPick) { if let folder { FolderJoinSheet(from: folder) { other, name in performJoin(other, name) } } }
            .sheetUnderLock(item: $replying) { e in if let folder { FolderReplySheet(folder: folder, entry: e) { back = Back(said: $0, undo: nil) } } }
    }
    private func applyTermsSheets<V: View>(_ content: V) -> some View {
        content
            .sheetUnderLock(item: $termSource, covered: { under($0.row.line.entry) }, paper: !ofHealth(), when: folder?.isHealth == true ? .hides : .closes) { termSourceSheet($0) }
            .sheetUnderLock(item: $termAll) { termAllSheet($0) }
            .sheetUnderLock(item: $termCompare, covered: { under($0.conflict.first.entry) || under($0.conflict.second.entry) }, paper: !ofHealth(), when: folder?.isHealth == true ? .hides : .closes) { termCompareSheet($0) }
    }
    private var folderContent: some View {
        VStack(spacing: 0) {
            healthSheets(shopSheets(folderSheets))
                .modifier(peopleSheetsModifier)
                .passing { undoOverlay }
            if picking {
                pickBar
            }
        }
    }
    private var peopleSheetsModifier: PeopleSheets {
        PeopleSheets(
            folder: folder,
            book: people ?? People.Book([], today: Day(.now, .current)),
            ask: $peopleAsk,
            say: { said, undo in back = Back(said: said, undo: undo) },
            added: { router.path.append(.people(PeoplePlace(folder: id, what: .person($0)))) }
        )
    }
    @ViewBuilder private var undoOverlay: some View {
        if picking || healthDest != nil {} else if let back {
            UndoBar(said: back.said, undo: back.undo.map { undo in { undo(); self.back = nil } }, open: back.open.map { open in { open(); self.back = nil } }, gone: { self.back = nil })
        } else if let relookLine {
            UndoBar(said: relookLine, undo: undoRelook, gone: { relookSeen = true })
        }
    }
    private var pickBar: some View {
        FolderPickBar(
            count: picked.count,
            onMove: { if !picked.isEmpty { moving = FolderMoveTarget.of(mails: pickedMails()) } },
            onOut: { let l = pickedMails(); picking = false; picked = []; if !l.isEmpty { notThese(l) } },
            onCancel: { picking = false; picked = [] }
        )
    }
    private func applyChrome<V: View>(_ content: V) -> some View {
        content
            .modifier(RetakesPaper(folder: folder, state: $retake) { swap in
                guard let folder else { return }
                back = Back(said: "The new picture is in, and the poor one is out") { Task { await desk.act(folder) { await $0.undo(folder, mails: swap.undo) } } }
            })
            .navigationTitle(healthDest.map(healthDestTitle) ?? (folder.map(pageTitle) ?? "Folder"))
            .toolbarTitleDisplayMode(.inline)
            .toolbar { bar }
            .toolbarBackground(Ink.ground, for: .navigationBar)
            .toolbarBackgroundVisibility(.visible, for: .navigationBar)
            .background(Ink.ground.ignoresSafeArea(edges: .bottom))
    }
    private func applyLifecycle<V: View>(_ content: V) -> some View {
        content
            .onAppear(perform: appeared)
            .onChange(of: desk.notes[id]) { _, n in handleNotesChange(n) }
            .onDisappear(perform: handleDisappear)
            .onChange(of: folder?.turns, initial: true) { show() }
            // A ticket that is cancelled, or stands after all, takes its train along.
            // So does the turn of the others when they owe nothing.
            .onChange(of: Said(cancels: folder?.told.cancels, owed: folder?.told.owed)) { show() }
            .task(id: BillsView.stamp(app, folder?.isBills == true ? folder : nil)) { await showBills() }
            .onChange(of: folderGone) { _, gone in handleFolderGone(gone) }
            .onChange(of: isHealthLocked) { _, locked in
                // The sheets stay with what was typed, under the lock. A question of iOS cannot be hidden.
                if locked { instead = nil; openPass = nil }
            }
    }
    private func applyActivity<V: View>(_ content: V) -> some View {
        content
            .onChange(of: phase, initial: true) { _, newPhase in handlePhaseChange(newPhase) }
            .onChange(of: Moves(told: folder?.toldText, state: folder?.state, checked: folder?.checked, runs: desk.busy[id]?.runs, phase: phase, card: onScreen ? cardNow : nil), initial: true) { look() }
            .task(id: bringLines.joined(separator: "\u{1f}")) { await handleBringLines() }
            .task(id: back?.id) { if back != nil, (try? await Task.sleep(for: .seconds(FolderRenameSheet.undoSeconds))) != nil { back = nil } }
            .environment(\.underLock, folder?.isHealth == true)
    }
    private func handleAskedMedicine(_ asked: FolderSpot.Part?) {
        guard let asked, let folder else { return }
        router.spot = nil
        switch asked {
        case .medicine(let n): if let e = folder.entries.first(where: { $0.id == n }) { editingMedicine = MedicineSheetTarget(entry: e) }
        case .order(let n): orderingMedicine = folder.entries.first { $0.id == n }
        default: break
        }
    }
    private func handleAskedTicket(_ asked: String?) {
        guard let asked, let folder else { return }
        router.spot = nil
        if ticketDesk(folder).deck.passes.contains(where: { $0.id == asked }) { ticket = nil; openPass = OpenPass(ticket: asked) }
    }
    private func handleNotesChange(_ note: String?) {
        if let note {
            desk.notes.removeValue(forKey: id)
            back = Back(said: note, undo: nil)
        }
    }
    private func handleDisappear() {
        onScreen = false
        if healthDest == nil, let folder, folder.isHealth { app.lock.screenLeft(screenToken) }
    }
    private func handleFolderGone(_ gone: Bool) {
        if gone {
            var now = Transaction(); now.disablesAnimations = true
            withTransaction(now) { closeFolderSheets() }
        }
    }
    private func handlePhaseChange(_ newPhase: ScenePhase) {
        guard newPhase == .active else { return }
        if healthDest == nil {
            if let folder, folder.isHealth {
                app.lock.screenShowed(onScreen ? screenToken : nil)
                desk.readPracticeIfDue(folder)
            }
            desk.look(id)
        }
        Task { await ask() }
    }
    private func handleBringLines() async {
        let lines = bringLines
        for i in lines.indices {
            for j in (i + 1)..<lines.count {
                let k = BringLines.key(lines[i], lines[j])
                if bringAnswers[k] == nil, let answer = await desk.sameBring(lines[i], lines[j]) {
                    if Task.isCancelled { return }
                    bringAnswers[k] = answer
                }
            }
        }
    }
    private func handleStatementPick(_ result: Result<URL, any Error>) {
        if case .success(let url) = result, let folder {
            statementState = .reading
            Task {
                let res = await desk.checkStatement(folder.id, url: url)
                statementState = res.serverError ? .serverError : .ready(res.matches)
            }
        }
    }
    private func numberHeldSheet(_ h: NumberHeld) -> some View {
        ChipSheet(held: ChipHeld(words: h.words, parts: Parts.of(lines: [h.words]), part: 0, found: Chips.detect(h.words)), ask: nil, searches: false, kind: h.kind, more: h.rows) { act in
            switch act {
            case .copy: numberThen = { numberChips.copy(h.words) }
            case .open(let u): numberThen = { UIApplication.shared.open(u) }
            case .select: numberThen = { numberPick = .init(parts: Parts.of(lines: [h.words]), part: 0) }
            case .run(let f): numberThen = f
            case .search, .ask, .notForMe: break
            }
        }
    }
    @ViewBuilder private func openPassViewer(_ target: OpenPass) -> some View {
        if let folder {
            BoardingPassFullView(passes: ticketDesk(folder).deck.passes, start: target.ticket) { paperId in
                if let p = folder.mails.first(where: { $0.id == paperId }) { ticket = p }
            }
        }
    }
    private func fixingSheet(_ e: FolderEntry) -> some View {
        FolderFix(entry: e, mail: state.mail(e), covered: under(e), booked: booked(e), out: { takeOut(e, "Taken out") }) { new in
            if let folder {
                Task {
                    let old = await desk.act(folder) { await $0.correct(folder, new) }
                    back = Back(said: "Saved") { Task { await desk.act(folder) { await $0.undo(folder, entries: old) } } }
                }
            }
        }
    }
    @ViewBuilder private func addRequestSheet(_ req: AddRequest) -> some View {
        if let folder {
            FolderAddSheet(folder: folder, initialChoice: req.choice, dayPrefill: req.day,
                           expenseDay: FolderExpenses.formDay(folder, state, today: Day(.now, .current)),
                           timePrefill: req.missing.map { String(format: "%02d:%02d", $0.time.hour, $0.time.minute) } ?? "",
                           titlePrefill: req.missing.map { $0.kind.prefix(1).uppercased() + $0.kind.dropFirst() } ?? "", bookingForm: req.missing != nil,
                           bookingType: req.missing?.kind ?? Leg.train,
                           rows: adds, way: { goesOn($0, folder) },
                           notes: addNotes(folder)) { msg, undoId in
                if let undoId {
                    back = Back(said: msg) { desk.word(folder) { $0.dropTyped(folder, [undoId]) } }
                } else {
                    back = Back(said: msg, undo: nil)
                }
            }
        }
    }
    @ViewBuilder private var pickingMailsSheet: some View {
        if let folder {
            MailPickView(purpose: folder.isBills ? .bills : shopPage?.isShopping == true ? .shopping : .folder, known: senders(folder), here: { isHere($0, folder) }) { l, _, alive in try await putMails(l, folder, alive) }
        }
    }
    private var addReceiptSheet: some View {
        ShopReceiptSheet(onAdded: { said, undo in back = Back(said: said, undo: undo) }, onOpen: { id in
            addReceipt = false
            router.path.append(.folder(id))
        })
    }
    @ViewBuilder private var whereOpenSheet: some View {
        if let folder {
            if let bills, folder.isBills {
                BillsWhere(folder: folder, view: bills, state: state, noBill: { router.path.append(.bills(BillsPlace(folder: folder.id, what: .noBill))) }, missing: { addRequest = AddRequest(choice: .menu) })
            } else {
                FolderWhereToLook(folder: folder)
            }
        }
    }
    private func statementSheet(_ st: StatementUi) -> some View {
        BillStatementSheet(state: st) { chosen in
            statementState = nil
            guard let folder else { return }
            let ids = desk.work.applyStatementMatches(folder.id, matches: chosen)
            let msg = ids.count == 1 ? "Marked 1 bill paid" : "Marked \(ids.count) bills paid"
            back = Back(said: msg) { desk.word(folder) { $0.dropTyped(folder, ids) } }
        }
    }
    private func termSourceSheet(_ t: TermSourceTarget) -> some View {
        let mail = folder?.mails.first { $0.id == t.row.line.entry.mail }
        let canOpen = t.row.line.entry.mail > 0 && mail != nil && !t.row.line.mine && !t.row.line.entry.posted
        return TermsSourceSheet(target: t, openLabel: mail?.isPaper == true ? "Open the paper" : "Open the mail",
                                onOpen: canOpen ? { read(t.row.line.entry) } : nil)
    }
    private func termAllSheet(_ t: TermAllTarget) -> some View {
        TermsAllSheet(target: t, today: tripToday,
                      onRow: { row in
                          DispatchQueue.main.async {
                              if let c = row.conflict { compare(c) } else { source(row, t.agreement.kind) }
                          }
                      },
                      onCompare: { c in DispatchQueue.main.async { compare(c) } },
                      onAsk: folder.map { f in { DispatchQueue.main.async { ask(f) } } },
                      onRetry: { mid in Task { if let f = folder { await desk.work.retryTerms(f.id, mailId: mid); show() } } })
    }
    private func termCompareSheet(_ t: TermCompareTarget) -> some View {
        let c = t.conflict
        return TermsCompareSheet(target: t,
            onUse: { keep in
                guard let f = folder else { return }
                let drop = [c.first, c.second].first { $0.entry.id != keep.entry.id }?.entry.id ?? keep.entry.id
                desk.word(f) { $0.chooseTerm(f, keep: keep.entry.id, drop: drop) }
            },
            onKeepBoth: { if let f = folder { desk.word(f) { $0.keepBothTerms(f, c.first.entry.id, c.second.entry.id) } } })
    }
    @ViewBuilder private func folderWorkHost<V: View>(_ content: V) -> some View {
        if healthDest == nil {
            content.modifier(FolderWorkHost(asking: asking, name: folder?.shown ?? "Folder", box: boxed, placeholder: folder?.isHealth == true ? HealthWords.askAboutYourHealth : "Message"))
        } else {
            content
        }
    }
    @ViewBuilder private func healthSubLock<V: View>(_ content: V) -> some View {
        if healthDest != nil {
            content.underLock(folder?.isHealth != false, page: true)
        } else {
            content
        }
    }
    private func consumeEndedWatch() {
        guard shopPage?.isShopping == true, router.path.last == .folder(id), let did = app.shop.ended else { return }
        app.shop.ended = nil
        if did.fresh { back = Back(said: did.said, undo: did.undo) }
    }
    private func shopSheets<V: View>(_ content: V) -> some View {
        content
            .sheetUnderLock(isPresented: Binding(get: { app.shop.findResult != nil }, set: { if !$0 { app.shop.findResult = nil } })) {
                if let res = app.shop.findResult {
                    ShopFindSheet(result: res) { picked in
                        app.shop.keepFoundOrders(picked)
                    } onDismiss: {
                        app.shop.dismissFindOrders()
                    }
                }
            }
            .navigationDestination(isPresented: $showAllOrders) {
                if let folder { ShopAllOrdersView(parentId: folder.id) }
            }
            .navigationDestination(item: $foodRides) { span in
                FoodRidesView(parentId: shopPage?.isShopping == true ? folder?.id : nil, from: span.from, to: span.to)
            }
            .navigationDestination(item: $gift) { id in
                GiftPageView(id: id, onTakenOut: { said, undo in back = Back(said: said, undo: undo) }, onClose: { gift = nil })
            }
            .sheetUnderLock(isPresented: $showAddWatch) {
                GiftFieldSheet(title: "Add a watch", label: "What do you want to watch?", hint: "Orrin T3 headphones, black", note: "A product, or only a kind of thing. A link works too.", main: "Watch it", value: "") {
                    let id = app.shop.startWatch($0)
                    back = Back(said: "Watching \(WatchRules.short(app.store.priceWatch(id)?.name ?? ""))") { app.shop.undoWatch(id) }
                    return nil
                }
            }
            // What was done on the page of a watch, which has left.
            .onChange(of: app.shop.ended?.at, initial: true) { consumeEndedWatch() }
            .onChange(of: router.path.last) { consumeEndedWatch() }
            .sheetUnderLock(isPresented: Binding(get: { folder != nil && app.shop.tracking == folder?.id && shopPage?.isOrder == true }, set: { if !$0 { app.shop.tracking = nil } })) {
                if let folder { TrackingSheet(folder: folder, current: ShopTracking.numbers(state.given).last) }
            }
    }
    private func healthSheets<V: View>(_ content: V) -> some View {
        healthCareSheets(healthMedicineSheets(content))
    }
    private func healthMedicineSheets<V: View>(_ content: V) -> some View {
        content
            .sheetUnderLock(item: $editingMedicine) { medicineSheet($0) }
            .sheetUnderLock(item: $reviewEditingMedicine) { reviewCourseSheet($0) }
            .choices($addingMedicine, HealthWords.addMedicine) { medicineWays }
            .modifier(PageCamera(open: $medCamera, take: medicineShot, failed: { back = Back(said: "The camera did not work. Try again.", undo: nil) }, refused: $medCameraOff))
            .fileImporter(isPresented: $medFiles, allowedContentTypes: [.pdf, .image], onCompletion: medicineFile)
            .onChange(of: medCameraOff) { if medCameraOff { back = Back(said: HealthWords.medCameraOff, undo: nil) } }
            .sheetUnderLock(isPresented: $reviewingMedicine) { medicineReviewSheet }
            .sheetUnderLock(item: $linkingMedicine) { linkSheet($0) }
    }
    private func healthCareSheets<V: View>(_ content: V) -> some View {
        content
            .sheetUnderLock(item: $selectedDiagnosis) { diagnosisSheet($0) }
            .sheetUnderLock(item: $orderingMedicine) { orderSheet($0) }
            .sheetUnderLock(isPresented: $editingPractice) { practiceSheet }
            .sheetUnderLock(isPresented: $addingPerson) { addPersonSheet }
            .sheetUnderLock(item: $doctorTarget) { doctorSheet($0) }
            .alert(instead.map { HealthWords.insteadOf($0.name) } ?? "", isPresented: Binding(get: { instead != nil }, set: { if !$0 { instead = nil } }), presenting: instead) { i in
                Button(HealthWords.keepBoth) { myDoctor(i.entry, replace: false) }
                Button(HealthWords.replace) { myDoctor(i.entry, replace: true) }
                Button(HealthWords.cancel, role: .cancel) {}
            }
            .sheetUnderLock(item: $rolePerson) { rolePersonSheet($0) }
            .sheetUnderLock(item: $bookingEntry) { bookSheet($0) }
            .sheetUnderLock(item: $findDoctorTarget) { findDoctorSheet($0) }
            .sheetUnderLock(isPresented: $bringingNotice) { bringNoticeSheet }
            .fileImporter(isPresented: $bringingFiles, allowedContentTypes: [.pdf, .image], allowsMultipleSelection: true) { result in
                if case .success(let urls) = result, let folder {
                    desk.bringPapers(folder.id, urls: urls)
                }
            }
    }
    @ViewBuilder private func reviewCourseSheet(_ e: FolderEntry) -> some View {
        if let folder {
            ReviewCourseEditSheet(entry: e) { course, days, end in
                let old = desk.work.setHealthEntryCourse(folder, entryId: e.id, course: course, durationDays: days, endDate: end)
                if !old.isEmpty {
                    back = Back(said: "Saved") { Task { await desk.act(folder) { await $0.undo(folder, entries: old) } } }
                }
            }
        }
    }
    @ViewBuilder private var medicineReviewSheet: some View {
        if let folder {
            MedicineReviewSheet(folder: folder, onType: { editingMedicine = MedicineSheetTarget(entry: nil) }) { keep, leave in
                for (e, info) in keep {
                    var e = e
                    e.plan = HealthOrders.encode(info)
                    Task {
                        _ = await desk.act(folder) { await $0.correct(folder, e) }
                        await desk.work.confirm(folder, e.id)
                    }
                }
                Task { for e in leave { _ = await desk.work.takeOut(folder, e.id) } }
                back = Back(said: "Saved", undo: nil)
            }
        }
    }
    @ViewBuilder private var addPersonSheet: some View {
        if let folder {
            AddPersonSheet { name, what, phone in
                _ = desk.work.addPerson(folder, name: name, what: what, phone: phone)
                addingPerson = false
                back = Back(said: "Saved", undo: nil)
            }
        }
    }
    @ViewBuilder private func doctorSheet(_ t: DoctorTarget) -> some View {
        if let folder {
            DoctorSheet(current: t.entry, paste: { try await desk.work.pasteDoctor($0) },
                        onTakeOut: t.entry.map { e in { takeOut(e, "Taken out") } }) { d in
                let was = desk.word(folder) { $0.saveDoctor(folder, entryId: t.entry?.id, kind: d.kind, name: d.name, words: d.words, address: d.address, phone: d.phone, site: d.site) }
                back = Back(said: t.entry == nil ? HealthWords.addedToHealth : "Saved") { desk.word(folder) { $0.undoWas(folder, was) } }
            }
        }
    }
    @ViewBuilder private func rolePersonSheet(_ person: FolderEntry) -> some View {
        if let folder {
            PersonRoleSheet(person: person) { role in
                let old = desk.word(folder) { $0.setPersonRole(folder, entryId: person.id, role: role) }
                rolePerson = nil
                back = Back(said: "Saved") { Task { await desk.act(folder) { await $0.undo(folder, entries: old) } } }
            }
        }
    }
    @ViewBuilder private func bookSheet(_ e: FolderEntry) -> some View {
        if let folder {
            let info = DoctorFind.decodeCandidate(e.plan ?? "")
            let ref = state.given.first { $0.kind == .person && $0.label == "referral" && !$0.gone }
            #if DEBUG
            let seed = Debug.healthSeed
            #else
            let seed: String? = nil
            #endif
            BookSheet(
                info: info,
                region: HealthRegion.current,
                referralReason: ref?.words ?? "",
                referralCode: ref.map { HealthPeople.referralCode($0) } ?? "",
                hasMailbox: app.mail.all.contains(where: app.mail.works) || seed == "book-mail",
                initialDraftOpen: seed == "book-mail",
                initialStep: seed == "book-when" || seed == "book-when-time" ? "when" : "ways",
                initialAddReason: seed == "book-reason",
                initialTime: seed == "book-when-time" ? "10:30" : nil
            ) { value in
                bookingEntry = nil
                _ = desk.work.bookCandidate(folder, entryId: e.id, value: value)
                back = Back(said: HealthWords.appointmentAdded, undo: nil)
            }
        }
    }
    @ViewBuilder private func findDoctorSheet(_ target: FindDoctorTarget) -> some View {
        if let folder {
            let info = state.given.first { $0.kind == .person && $0.label == "practice" && !$0.gone }.map { HealthOrders.parsePractice($0) }
            FindDoctorSheet(region: HealthRegion.current, initialKind: target.kind, initialInsurance: info?.insurance ?? "") { spec in
                app.folders.findDoctors(folder, spec: spec)
            }
        }
    }
    private var healthServerName: String {
        let s = app.settings.of(.chat).name
        return s.isBlank ? app.serverLineName : s
    }
    private func startBring() {
        if HealthBring.needsNotice(seen: app.settings.bringServer, current: healthServerName) {
            bringingNotice = true
        } else {
            bringingFiles = true
        }
    }
    private var bringNoticeSheet: some View {
        BringNoticeSheet(server: healthServerName, onCancel: { bringingNotice = false }) {
            app.settings.bringServer = healthServerName
            bringingNotice = false
            bringingFiles = true
        }
    }
    private func appeared() {
        onScreen = true
        if healthDest != nil { return }
        if let folder, folder.isBills {
            desk.syncBillsReadStatus(folder.id)
            if desk.openWhere == folder.id { desk.openWhere = nil; whereOpen = true }
            if let st = desk.openStatement, st.folder == folder.id { desk.openStatement = nil; statementState = st.state }
        }
        if let folder, folder.isHealth {
            app.lock.screenShowed(screenToken)
            if app.lock.isLocked(folder) {
                #if DEBUG
                let skipPrompt = Debug.healthSeed == "locked-page"
                #else
                let skipPrompt = false
                #endif
                if !promptedLock && !skipPrompt {
                    promptedLock = true
                    Task { _ = await app.lock.unlock() }
                }
            } else {
                desk.resumeUnreadHealthPapers(folder.id)
                desk.sweepCandidates(folder)
            }
        }
        #if DEBUG
        if let folder, let sheet = Debug.healthOpenSheet {
            Debug.healthOpenSheet = nil
            // `state` of the page is worked out beside the screen and is still empty now.
            let given = FolderState(folder.mails, folder.entries).given
            let target = HealthOrders.sorted(FolderState(folder.mails, given).medicines, region: HealthRegion.current, closed: HealthOrders.closed(given)).first
            if sheet == "practice-find" || sheet == "practice" {
                Task {
                    try? await Task.sleep(for: .milliseconds(350))
                    editingPractice = true
                }
            } else if sheet == "order", let target {
                Task {
                    try? await Task.sleep(for: .milliseconds(350))
                    orderingMedicine = target
                }
            } else if sheet == "medicine", let target {
                Task {
                    try? await Task.sleep(for: .milliseconds(350))
                    editingMedicine = MedicineSheetTarget(entry: target)
                }
            } else if sheet == "bring-first" {
                Task {
                    try? await Task.sleep(for: .milliseconds(350))
                    bringingNotice = true
                }
            } else if sheet == "add-doctor" {
                Task { try? await Task.sleep(for: .milliseconds(350)); doctorTarget = DoctorTarget(entry: nil) }
            } else if sheet == "add-person" {
                Task { try? await Task.sleep(for: .milliseconds(350)); addingPerson = true }
            } else if sheet == "role" {
                let person = given.first { $0.kind == .person && HealthPeople.parse($0).role == "preferred" }
                    ?? given.first { $0.kind == .person && HealthPeople.parse($0).role == "gp" }
                if let person { Task { try? await Task.sleep(for: .milliseconds(350)); rolePerson = person } }
            } else if sheet == "find" || sheet.hasPrefix("find:") {
                let kind = sheet.hasPrefix("find:") ? String(sheet.dropFirst(5)) : ""
                Task { try? await Task.sleep(for: .milliseconds(350)); findDoctorTarget = FindDoctorTarget(kind: kind) }
            } else if sheet == "book" || sheet.hasPrefix("book-") {
                if let card = given.first(where: { $0.kind == .candidate && !$0.gone }) {
                    Task { try? await Task.sleep(for: .milliseconds(350)); bookingEntry = card }
                }
            }
        }
        #endif
        if let folder, folder.isHealth { desk.readPracticeIfDue(folder) }
        if let o = desk.peopleOut, o.folder == id, let folder { desk.peopleOut = nil; back = Back(said: o.said) { app.folders.work.undoPeople(folder, o.was) } }
        if let o = desk.leftBill(id) { back = Back(said: o.said, undo: o.undo) }
        if let n = desk.notes.removeValue(forKey: id) { back = Back(said: n, undo: nil) }
        if app.folders.addPaper == id { app.folders.addPaper = nil; addRequest = AddRequest(choice: .photo) }
    }
    @ViewBuilder private func medicineSheet(_ target: MedicineSheetTarget) -> some View {
        if let folder {
            let linkedLabel = target.entry.flatMap { e -> String? in
                guard let link = HealthOrders.parseInfo(e).links.first,
                      let diag = state.diagnoses.first(where: { $0.id == link.diagnosis }) else { return nil }
                return HealthWords.forConditionLine(diag.value, HealthRead.linkLine(by: link.by, date: link.day))
            }
            let practiceInfo = HealthOrders.practice(in: state.given).map { HealthOrders.parsePractice($0.entry) } ?? PracticeInfo()
            MedicineEditSheet(
                existing: target.entry,
                sourceMail: target.entry.flatMap { state.mail($0) },
                linkedLabel: linkedLabel,
                practiceInfo: practiceInfo,
                onLink: target.entry.flatMap { e in state.diagnoses.isEmpty ? nil : { linkingMedicine = e } },
                onOpenPaper: { read($0) },
                onDelete: target.entry.map { e in { takeOut(e, "Taken out") } }
            ) { name, strength, info in
                saveMedicine(folder, existing: target.entry, name: name, strength: strength, info: info)
            }
        }
    }
    @ViewBuilder private func linkSheet(_ med: FolderEntry) -> some View {
        if let folder {
            LinkDiagnosisSheet(medicine: med, diagnoses: state.diagnoses) { diag in
                let old = desk.work.linkMedicine(folder, medicineId: med.id, diagnosisId: diag.id, on: Day(.now, .current))
                back = Back(said: "Saved") { Task { await desk.act(folder) { await $0.undo(folder, entries: old) } } }
            }
        }
    }
    @ViewBuilder private func diagnosisSheet(_ row: HealthRead.DiagnosisRow) -> some View {
        if let folder {
            let ids = Set(row.entries.map(\.id))
            let meds = state.medicines.filter { HealthOrders.parseInfo($0).links.contains { ids.contains($0.diagnosis) } }.map(\.value)
            let explainAction: ((FolderMail) -> Void)? = state.mail(row.newest).flatMap { m in
                canExplain(m) ? { mail in explainPaper(folder, mail) } : nil
            }
            DiagnosisDetailSheet(
                row: row,
                sourceMail: state.mail(row.newest),
                linkedMedicines: meds,
                open: folder.state == .kept,
                onToggleChronic: {
                    let old = desk.work.toggleChronic(folder, entryIds: row.entries.map(\.id))
                    back = Back(said: "Saved") { Task { await desk.act(folder) { await $0.undo(folder, entries: old) } } }
                },
                onMoveToFindings: {
                    var old: [FolderEntry] = []
                    for entryId in row.entries.map(\.id) {
                        old += desk.work.recategorizeHealthEntry(folder, entryId: entryId, to: .finding)
                    }
                    if !old.isEmpty {
                        back = Back(said: HealthWords.categoryChanged) { Task { await desk.act(folder) { await $0.undo(folder, entries: old) } } }
                    }
                },
                onOpenPaper: { read($0) },
                onExplain: explainAction
            )
        }
    }
    @ViewBuilder private func orderSheet(_ entry: FolderEntry) -> some View {
        if let folder {
            let p = HealthOrders.practice(in: state.given)
            let pInfo = p.map { HealthOrders.parsePractice($0.entry) } ?? PracticeInfo()
            let hasMailbox = app.mail.all.contains(where: { app.mail.works($0) })
            #if DEBUG
            let openDraft = Debug.healthSeed == "order-mail-draft"
            let seededBox = Debug.healthSeed == "order-mail" || Debug.healthSeed == "order-mail-draft"
            #else
            let openDraft = false
            let seededBox = false
            #endif
            OrderNowSheet(
                entry: entry,
                practiceName: p?.entry.value ?? "",
                practicePhone: p?.phone ?? "",
                practiceInfo: pInfo,
                hasMailbox: hasMailbox || seededBox,
                region: HealthRegion.current,
                orderedThisQuarter: HealthOrders.orderedThisQuarter(entries: state.given, told: folder.told, today: Day(.now, .current)),
                patient: FolderState(folder.mails, state.given).patient,
                initialDraftOpen: openDraft
            ) {
                markMedicineOrdered(folder, entry)
            }
        }
    }
    @ViewBuilder private var practiceSheet: some View {
        if let folder {
            let p = HealthOrders.practice(in: state.given)
            let info: PracticeInfo = {
                guard let e = p?.entry, let row = state.given.first(where: { $0.id == e.id }) else { return PracticeInfo() }
                return HealthOrders.parsePractice(row)
            }()
            let canSearch = app.caps.tools && Tools.named("web_search").map { app.settings.level($0) != .off } == true
            let seededHits: [HealthCheck.PracticeHit] = {
                #if DEBUG
                return Debug.healthSeed == "practice-find" ? Debug.practiceSeedHits : []
                #else
                return []
                #endif
            }()
            PracticeEditSheet(
                existingName: p?.entry.value ?? "",
                existingPhone: p?.phone ?? "",
                existingInfo: info,
                canSearch: canSearch,
                seededHits: seededHits,
                onFind: { name, town in try await desk.findPractice(name: name, town: town) },
                onPreview: { hit in
                    #if DEBUG
                    if Debug.healthSeed == "practice-find", let pv = Debug.practiceSeedPreview { return pv }
                    #endif
                    return try await desk.previewPractice(hit)
                },
                onUsePage: { name, phone, old, hit, preview in
                    #if DEBUG
                    if Debug.healthSeed == "practice-find" {
                        var ni = old
                        ni.phone = phone; ni.page = preview.page; ni.site = hit.site; ni.title = preview.title
                        ni.checked = Int64(Date.now.timeIntervalSince1970 * 1000)
                        ni.wayQuote = "Rezepte bitten wir über unser Online-Formular oder telefonisch zwischen 10 und 12 Uhr anzufordern."
                        _ = desk.work.savePracticeInfo(folder, name: name, info: ni)
                        return
                    }
                    #endif
                    await desk.usePracticePage(folder, name: name, phone: phone, old: old, hit: hit, preview: preview)
                },
                onSave: { name, newInfo in
                    savePractice(folder, name: name, info: newInfo)
                }
            )
        }
    }
    /// What was said of the folder that changes what its entries mean.
    private struct Said: Equatable { let cancels: [CancelTold]?, owed: Owed? }
    /// What can change the reminders without a change of the entries.
    private struct Moves: Equatable { let told: String?, state: Folder.State?, checked: Date?, runs: Bool?, phase: ScenePhase, card: Date? }
    /// Brings the reminders up to date. What the page shows is said with that.
    private func look() {
        reminding?.cancel()
        guard let folder, folder.state == .kept else { remind = nil; quiet = nil; return }
        guard folder.isBills else { return look(folder, desk.work.remind(folder)) }
        // Many hundred bills take a while, so their reminders come beside the main thread, as the page does. Before that there is nothing to say.
        guard let state = billsWork?.state else { return }
        reminding = Task { let r = await desk.work.remindApart(folder, state); if !Task.isCancelled { look(folder, r) } }
    }
    private func look(_ folder: Folder, _ r: FolderRemind) {
        let w = desk.work
        remind = r
        quiet = desk.busy[id]?.runs == true ? nil : r.open(.silence).flatMap { w.looked(folder, $0) ? $0 : nil }
        // Only the card that stands on the page is seen: its clock can be behind when Caboose comes back, and another page can lie over it.
        if phase == .active, healthDest == nil { desk.seen(folder, card: onScreen ? nextCard(folder, now: cardNow) : nil); if r.next != nil || !r.due.isEmpty || !r.coming.isEmpty { Task { await router.askNoticesIfDue() } } }
    }
    private func ask() async {
        leave = await Notices.center.settings()?.status
    }
    private func later(_ n: Nudge) {
        guard let folder else { return }
        let was = desk.work.later(folder, [n.about])
        back = Back(said: MorningNotice.moved(desk.work.remind(folder).ends(n), Moment(desk.now(), .current))) { desk.work.moved(folder, was) }
    }
    private func notNeeded() {
        guard let folder else { return }
        back = Back(said: FolderRemind.notNeeded, undo: desk.work.notNeeded(folder))
    }
    /// The person says that the moment of `c` is done. The words are as on the notice: "Picked up at 11:52".
    private func close(_ f: Folder, _ c: MomentCard.Card) {
        if let done = desk.closed(f, c) { back = Back(said: done.said, undo: done.undo) }
    }
    private func did(_ f: Folder, step: FolderEntry? = nil) {
        guard let id = desk.word(f, { $0.done(f, step: step?.id) }) else { return }
        back = Back(said: "Done") { desk.word(f) { $0.untell(f, [id]) } }
    }
    private func show() {
        // Your bills is worked out beside the main thread, see `showBills`.
        guard let folder, !folder.isBills else { return }
        show(folder, FolderState(folder.mails, folder.entries, cancels: folder.told.cancels, owed: folder.told.owed), app.store.privates.covered(folder))
    }
    private func show(_ folder: Folder, _ new: FolderState, _ locked: [Int: String] = [:]) {
        let mails = new.mails
        state = new; turn += 1
        medical = locked
        if since == nil { since = .some(folder.seen) }
        look()
        if let newest = mails.compactMap(\.news).max(), newest > folder.seen ?? .distantPast { desk.saw(folder, newest) }
    }
    private func showBills() async {
        guard let folder, folder.isBills, let work = await BillsWork.of(folder, app.store.privates, billsWork) else { return }
        if work.turns != billsWork?.turns || work.words != billsWork?.words || work.today != billsWork?.today { billsWork = work; show(folder, work.state, work.medical) }
        let view = BillsView.of(app, folder, work), mail = view.mail
        bills = view
        // The box that says that all is read shows from the visit that sees it first until the page is left.
        if !mail.on.isEmpty, !mail.first, !mail.failing, mail.reach.contains(where: \.whole), !view.cases.isEmpty, !folder.told.billsDone {
            billsDone = true
            var t = folder.told; t.billsDone = true; folder.told = t
            try? app.store.context.save()
        }
    }
    @ToolbarContentBuilder private var bar: some ToolbarContent {
        if healthDest == nil {
            if picking || titleHidden, let folder {
                ToolbarItem(placement: .principal) {
                    Text(pageTitle(folder)).voice(.strong).lineLimit(1)
                }
            } else if !(type.isAccessibilitySize && folder.map(ticketDesk)?.deck.visible == true) {
                ToolbarItem(placement: .principal) { Text("").accessibilityHidden(true) }
            }
            if !adds.isEmpty, !picking {
                ToolbarItem(placement: .topBarTrailing) { Button("Add") { if people?.people.isEmpty == true { peopleAsk = PeopleAsk(what: .person) } else { addRequest = AddRequest(choice: .menu) } }.tint(Ink.text) }
            }
            ToolbarItem(placement: .topBarTrailing) {
                if let folder, folder.state != .removed, !isHealthLocked { Button("More for this folder", systemImage: "ellipsis") { more = true }.tint(Ink.text) }
            }
        }
    }
    private func lockedGate(_ f: Folder) -> some View {
        VStack(spacing: 16) {
            Image(systemName: "lock.fill")
                .font(.largeTitle)
                .foregroundStyle(Ink.soft)
                .accessibilityHidden(true)
            Text(HealthWords.lockedPageTitle(f.shown))
                .voice(.title)
                .multilineTextAlignment(.center)
                .fixedSize(horizontal: false, vertical: true)
                .accessibilityAddTraits(.isHeader)
            Text(HealthWords.lockedFolderBody)
                .voice(.body, Ink.soft)
                .multilineTextAlignment(.center)
                .fixedSize(horizontal: false, vertical: true)
            Button(HealthWords.unlock) {
                Task { _ = await app.lock.unlock() }
            }
            .buttonStyle(MainButton())
            .frame(maxWidth: .infinity)
        }
        .padding(24)
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .grounded()
    }
    private func title(_ f: Folder) -> some View {
        VStack(alignment: .leading, spacing: 10) { Text(pageTitle(f)).voice(.title).fixedSize(horizontal: false, vertical: true).accessibilityAddTraits(.isHeader); Rule(heavy: true) }
            .onAppear { titleHidden = false }.onDisappear { titleHidden = true }
            .plainRow().listRowSeparator(.hidden).id(Self.top)
    }

    /// An order page is named by what was bought, never by its number.
    private func pageTitle(_ f: Folder) -> String {
        guard f.given.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty, let sp = app.store.shopPage(for: f.id), sp.isOrder else { return f.shown }
        if sp.isSpend { return SpendSummary.build(folder: f, page: sp).title }
        return OrderSummary.build(folder: f, page: sp, state: FolderState(f.mails, state.given), waiting: app.store.shopWaiting(for: sp.folderId) != nil).rowTitle
    }

    // MARK: What can be done

    private func choices(_ f: Folder) -> [Choice] {
        let closeLabel = shopPage?.isShopping == true ? "Close Your shopping" : "Close folder"
        let closeDetail = shopPage?.isShopping == true ? "Stops reading order mails and checking watches" : f.isPeople ? "It stays here to read. Nothing can be added" : "It stays here to read. No new mail comes in"
        let turn = f.state == .closed ? Choice(label: "Open again", detail: f.isPeople ? nil : "New mail comes in again", icon: "tray.full") { desk.open(f) }
            : Choice(label: closeLabel, detail: closeDetail, icon: "archivebox") { desk.close(f) }
        var orderChoices: [Choice] = []
        if let sp = app.store.shopPage(for: f.id), sp.isSpend {
            let s = SpendSummary.build(folder: f, page: sp)
            let notBought = Choice(label: "Not bought by me", icon: "xmark.circle") {
                back = Back(said: "Not bought by you. Taken out of Your shopping.", undo: app.shop.removeOrder(f))
            }
            var spend = [Choice(label: "This is a parcel", detail: "Gets steps, tracking and a return day", icon: "shippingbox") {
                if let undo = app.shop.setKind(f, to: Spend.order) { back = Back(said: "Moved to Orders", undo: undo) }
            }]
            if f.mails.contains(where: { !$0.isPaper && !$0.own }) {
                spend.append(Choice(label: "Write to \(s.app) about it", detail: "A draft with the order number", icon: "envelope") { writeAbout(f, sp) })
            }
            return spend + [notBought]
        }
        if let sp = app.store.shopPage(for: f.id), sp.isOrder {
            if let tid = sp.trackId, let tracked = app.store.folder(tid), tracked.state != .removed {
                orderChoices.append(Choice(label: "Open its folder", detail: tracked.shown, icon: "folder") { router.path.append(.folder(tid)) })
            } else if app.shop.hasMailbox, f.mails.contains(where: { !$0.isPaper }) {
                orderChoices.append(Choice(label: "Keep track of this", detail: "A folder of its own for what goes on", icon: "tray.full") { keepTrack(f) })
            }
            let typed = ShopTracking.given(state.given) != nil
            if f.state == .kept, typed || sp.receivedAt == nil && !ShopTracking.numbers(state.given).isEmpty {
                orderChoices.append(Choice(label: "Change tracking", detail: typed ? "The parcel number you added" : "The parcel number from the mail", icon: "shippingbox") { app.shop.tracking = f.id })
            }
            if f.state == .kept, sp.missingAt == nil, sp.receivedAt == nil,
               f.mails.contains(where: { !$0.isPaper }) {
                let summary = OrderSummary.build(folder: f, page: sp, state: state)
                if !OrderStep.terminal.contains(summary.step.step) {
                    orderChoices.append(Choice(label: "It did not come", detail: "Tell the folder the parcel never arrived", icon: "exclamationmark.triangle") {
                        if let undo = app.shop.markMissing(f) {
                            back = Back(said: "Marked as not arrived", undo: undo)
                        }
                    })
                }
            }
            if f.state == .kept {
                orderChoices.append(Choice(label: "Food or a ride", detail: "Leaves Orders for Food and rides", icon: "fork.knife") {
                    if let undo = app.shop.setKind(f, to: ShopDesk.spendKind(f)) { back = Back(said: "Moved to Food and rides", undo: undo) }
                })
                orderChoices.append(Choice(label: "Not bought by me", icon: "xmark.circle") {
                    back = Back(said: "Not bought by you. Taken out of Your shopping.", undo: app.shop.removeOrder(f))
                })
            }
        }
        var kindChoice: [Choice] = []
        if f.kindName == Folder.tripKind {
            kindChoice = [Choice(label: "Not a trip", detail: "It shows as an ordinary folder, and stays one", icon: "suitcase") {
                let old = desk.work.setTrip(f, on: false); back = Back(said: "Not a trip.") { f.kindName = old.kind; desk.setTrip(f, old.trip); try? app.store.context.save() }
            }]
        } else if f.kindName.isEmpty, app.store.shopPage(for: f.id) == nil, f.state != .closed {
            kindChoice = [Choice(label: "This is a trip", detail: "Days, stops and bookings in one place", icon: "suitcase") {
                let old = desk.work.setTrip(f, on: true); back = Back(said: "A trip now.") { f.kindName = old.kind; desk.setTrip(f, old.trip); try? app.store.context.save() }
            }]
        }
        let healthMailChoice: [Choice] = f.isHealth && f.state == .kept ? [
            Choice(label: HealthWords.lookInMailMenu, detail: "Search your mailboxes for health mails", icon: "envelope") {
                if !f.boxIds.isEmpty {
                    desk.look(f.id, asked: true)
                } else if app.mail.all.contains(where: \.read) {
                    whereOpen = true
                } else {
                    connecting = true
                }
            },
        ] : []
        let whereChoice: [Choice] = app.mail.all.contains(where: \.read) && f.state == .kept && !f.isPeople ? [Choice(label: "Where to look", detail: "Turn mailboxes on or off for this folder", icon: "envelope") { whereOpen = true }] : []
        // Without a mailbox there is no Where to look, and a paper that the person called no bill still has its way back.
        let noneChoice = whereChoice.isEmpty && f.isBills && f.state == .kept && !BillsPage.noBill(state).isEmpty ? [Choice(label: "Read, but no bill", detail: "Take one back if it is a bill", icon: "doc.text") { router.path.append(.bills(BillsPlace(folder: f.id, what: .noBill))) }] : []
        // The page has Add the trip to your calendar, so the menu does not repeat it; the order is that of Android.
        let tidy = app.store.shopPage(for: f.id) == nil && !f.apart && tidyAvailable(app) ? [Choice(label: "Tidy up this folder", detail: "Caboose reads it again and shows what to change", icon: "wand.and.stars") { router.path.append(.tidy(f.id)) }] : []
        let moveSome = app.store.shopPage(for: f.id) == nil && !f.apart ? [Choice(label: "Move some to another folder", detail: "Pick some to move or split", icon: "checklist") { picking = true; picked = [] }, Choice(label: "Put together with another folder", detail: "Combine both into one folder", icon: "arrow.triangle.merge") { joinPick = true }] : []
        return orderChoices + healthMailChoice + whereChoice + noneChoice + tidy + moveSome + [Choice(label: "Rename", detail: "Give it a name of your own", icon: "pencil", spoken: "Rename folder \(f.shown)") { renaming = true }] + kindChoice + (f.isPeople ? [] : [Choice(label: "Share as PDF", detail: "One document. You see it first", icon: "square.and.arrow.up") { sharing = true }]) + [turn, Choice(label: "Delete folder", detail: f.isPeople ? "With everybody in it. Your chats stay as they are" : "Your mailbox and chats stay as they are", icon: "trash", red: true) { desk.remove(f) }]
    }
    /// A draft to the app or shop about food or a ride, with the order number. The person sends it from Mail.
    private func writeAbout(_ f: Folder, _ sp: ShopPage) {
        let s = SpendSummary.build(folder: f, page: sp)
        let newest = f.mails.filter { !$0.isPaper && !$0.own && !$0.failed }.max { $0.at < $1.at }
        let order = OrderMailDraft.Order(shopName: s.app, number: s.orderNumber, ordered: s.day, replyTo: newest?.replyTo ?? "", sender: newest?.sender ?? "")
        let draft = OrderMailDraft.of(order, .about)
        if let url = draft.url { openURL(url) }
    }
    private func keepTrack(_ f: Folder) {
        Task {
            do {
                let tracked = try await app.shop.keepTrack(of: f)
                back = Back(said: "Kept as its own folder", undo: { app.shop.untrackOrder(f, trackedId: tracked.id) })
            } catch {
                back = Back(said: app.told(error, "The order could not be kept in its own folder."), undo: nil)
            }
        }
    }
    private struct PlacesKey: Equatable { let asked: [String], news: Int }
    private func plannedChoices(_ p: Planned) -> [Choice] {
        guard folder?.state == .kept else { return [] }
        let day = p.day, s = p.stop
        var l: [Choice] = []
        for later in [false, true] {
            let to = day.step(s.id, later: later)
            if !to.isEmpty { let low = to.prefix(1).lowercased() + to.dropFirst(); l.append(Choice(label: "\(later ? "Later" : "Earlier"): \(low)") { replan("\(s.name): \(low)", day.moved(s.id, later: later)) }) }
        }
        return l + [Choice(label: "Take it out") { takeOut(s.entry, "Taken out") }]
    }
    /// The days that a stop of `day` can move to: those of the trip and its own.
    private func span(_ day: Day) -> ClosedRange<Day> {
        guard let f = folder else { return day...day }
        let all = [day] + (dayPlan(f)?.plan.sections ?? []).flatMap { $0.days.map(\.day) } + (trip(f)?.days ?? []).map(\.day)
        return (all.min() ?? day)...(all.max() ?? day)
    }
    private func change(_ p: Planned, _ name: String, _ address: String, _ day: Day, _ about: String) {
        let s = p.stop
        let new = TripStops.changed(s, name, address, day, about: about, stands: p.day.items.first { $0.stop?.id == s.id }?.at), said = TripStops.said(s, new)
        guard let folder, !said.isEmpty else { return }
        Task {
            let old = await desk.act(folder) { await $0.correct(folder, new) }
            back = Back(said: said) { Task { await desk.act(folder) { await $0.undo(folder, entries: old) } } }
        }
    }
    private func replan(_ said: String, _ marks: [Int: StopMark]) {
        guard let folder else { return }
        Task {
            let old = await desk.act(folder) { $0.plan(folder, marks) }
            back = Back(said: said) { Task { await desk.act(folder) { await $0.undo(folder, entries: old) } } }
        }
    }
    /// The booking of `e` for the calendar, or nil where it does not go in.
    private func booked(_ e: FolderEntry) -> Stop? {
        guard e.kind == .plan, let f = folder, tripActs(f.state == .kept).calendar else { return nil }
        return trip(f)?.stops.first { $0.entry.id == e.id && !$0.leg.cancelled }
    }
    private func writeTime(_ t: MissingTimeOf, _ minutes: Int) {
        guard let folder else { return }
        Task {
            let old = await desk.act(folder) { await $0.writeTime(folder, t.id, minutes) }
            // A mail or paper brought the time meanwhile.
            guard !old.isEmpty else { return }
            back = Back(said: MissingTime.saved(t.type, minutes)) { Task { await desk.act(folder) { await $0.undo(folder, entries: old) } } }
        }
    }
    /// What the card on the day before says about the return or the check-out, opened from its row.
    @ViewBuilder private func returnSheet(_ e: FolderEntry) -> some View {
        if let f = folder, let t = trip(f), let c = MomentCard.returns(t, terms, entry: e.id) {
            let acts = tripActs(f.state == .kept), then = { (run: @escaping () -> Void) in returned = run; returning = nil }
            SheetPage(title: c.title) {
                NextMomentCardView(folder: f, card: c, state: state, onRead: { e in then { read(e) } }, onPaper: { p in then { ticket = p } }, openChat: { id in then { acts.openChat?(id) } }, acts: CompareActs(keep: acts.compare.keep.map { k in { e, c in then { k(e, c) } } }, fix: acts.compare.fix.map { x in { e in then { x(e) } } }), next: false)
            }
        }
    }
    private func tripActs(_ open: Bool) -> TripActs {
        let calendar = open && Tools.named(EventPlan.name).map { app.settings.level($0) != .off } == true
        return TripActs(
            open: open, calendar: calendar, read: read, add: { adding = TripAdd(stops: $0) }, close: { if let folder { desk.close(folder) } },
            paper: { ticket = $0 }, fix: { fixing = $0 }, addOnDay: { d in addRequest = AddRequest(choice: .day, day: d) },
            openChat: { msgId in
                let desc = FetchDescriptor<Entry>(predicate: #Predicate { $0.id == msgId })
                if let chat = (try? app.store.context.fetch(desc).first)?.chat { router.open(chat, at: msgId) }
            },
            returns: { returning = $0 },
            time: open ? { timing = $0 } : nil,
            planned: open ? { changing = Planned(day: $0, stop: $1) } : nil,
            day: open ? folder.map(dayActs) : nil,
            keep: { e, c in
                guard let folder else { return }
                Task {
                    if c.entry != nil {
                        let old = await desk.act(folder) { await $0.choose(folder, e.id, c) }
                        back = Back(said: "Changed") { Task { await desk.act(folder) { await $0.undo(folder, entries: old) } } }
                    } else {
                        let old = await desk.act(folder) { await $0.confirm(folder, e.id) }
                        back = Back(said: "Kept") { Task { await desk.act(folder) { $0.undoWas(folder, old) } } }
                    }
                }
            }
        )
    }
    private func dayActs(_ f: Folder) -> DayActs {
        DayActs(folder: f, make: asks(f) && (app.list == nil || app.caps.tools) ? { d, w in
            ask(f)
            router.exchange?.startsTyping = false; router.exchange?.submit(FolderTool.planWords(d, w), plans: d)
        } : nil, clear: { d in
            Task {
                let old = await desk.act(f) { $0.clearPlan(f, d) }
                back = Back(said: "The plan of \(FolderTrip.on(d).prefix { $0 != " " }) is off the day") { Task { await desk.act(f) { await $0.undo(f, entries: old) } } }
            }
        }, change: replan)
    }
    /// What is planned for today before the booking on the `card`, and when it is time for it.
    private func upNext(_ f: Folder, _ card: MomentCard.Card?, _ now: Date) -> (day: TripStops.DayPlan, item: TripStops.Item, stop: PlannedStop, town: String)? {
        let now = tripNow(now) ?? now, stops = plannedStops
        guard !stops.isEmpty else { return nil }
        let trip = trip(f), today = Day(now, .current), town = towns(dayPlan(f)?.plan)[today] ?? ""
        guard stops.contains(where: { $0.day == today }) else { return nil }
        let day = TripStops.day(today, trip?.days.first { $0.day == today }?.rows ?? [], stops, trip, places, town)
        let booked = card.flatMap { c in c.day == today ? c.time.flatMap(FolderTrip.clock) ?? 0 : c.day < today ? 0 : nil }
        guard let m = DayDesk.clock(day, now), let x = DayMaker.next(day, m, booked: booked), let s = x.stop else { return nil }
        return (day, x, s, town)
    }
    private func choices(_ item: FolderItem) -> [Choice] {
        let open = folder?.state == .kept
        // A mail that was read and gave no bill can be read again, with the newest reading.
        func noBill(_ m: FolderMail) -> Bool { folder?.isBills == true && BillMail.mailLine(m, entries: state.given, today: Day(.now, state.zone), papers: folder?.mails ?? []) == BillMail.noBill }
        switch item {
        case .mail(let m):
            return (open ? [Choice(label: "Not this", detail: "Takes out the mail, its dates and amounts. You can undo.", icon: "minus.circle") { notThis(m) }] : [])
                + (open && noBill(m) ? [Choice(label: "Read it again", detail: "Asks your server to read this mail once more", icon: "arrow.clockwise") { readAgain(m) }] : [])
                + [Choice(label: "Move to another folder", detail: "Moves it, its dates and amounts to the folder you pick", icon: "folder") { startMove(mails: [m]) }, Choice(label: "Select", detail: "Pick some to move together", icon: "checklist") { beginPick([m]) }]
        case .conversation(let t):
            let again = open ? t.mails.last { noBill($0) } : nil
            return (open ? [Choice(label: "Not this", detail: ManyWords.out(t), icon: "minus.circle") { notThese(t.mails) }] : [])
                + (again.map { m in [Choice(label: "Read it again", detail: "Asks your server to read this mail once more", icon: "arrow.clockwise") { readAgain(m) }] } ?? [])
                + [Choice(label: "Move to another folder", detail: "Moves it, its dates and amounts to the folder you pick", icon: "folder") { startMove(mails: t.mails) }, Choice(label: "Select", detail: "Pick some to move together", icon: "checklist") { beginPick(t.mails) }]
        case .entry(let e):
            let manual = e.said || e.added
            let fromMail = !manual && !e.posted && e.mail > 0
            let label = fromMail ? "Move the mail it came from" : "Move to another folder"
            return (manual ? [] : [Choice(label: e.posted ? "Open its letter" : state.mail(e)?.isPaper == true ? "Open its paper" : "Open its mail", icon: e.posted ? "doc.text" : "envelope") { read(e) }])
                + [Choice(label: label, detail: "Moves it, its dates and amounts to the folder you pick", icon: "folder") { if fromMail, let m = state.mail(e) { startMove(mails: [m]) } else { startMove(entries: [e]) } }, Choice(label: "Select", detail: "Pick some to move together", icon: "checklist") { beginPick([e].compactMap { state.mail($0) }) }]
                + (open ? [Choice(label: "Not right", detail: "Correct it or take it out", icon: "pencil") { fixing = e }] : [])
        }
    }
    /// The rows of the folder for a held number: Open the mail, Edit, Take it out.
    private func numberActs(_ open: Bool) -> NumberActs {
        NumberActs(rows: { r in
            let e = r.entry, own = e.kind == .number || e.kind == .person
            var l: [Choice] = []
            if !e.said, !e.added, !e.posted, e.mail > 0 { l.append(Choice(label: state.mail(e)?.isPaper == true ? "Open the paper" : "Open the mail") { read(e) }) }
            if open { l.append(Choice(label: "Edit") { fixing = e }) }
            if open, own { l.append(Choice(label: "Take it out", red: true) { takeOut(e, "Taken out") }) }
            return l
        }, folder: acts(open), state: state)
    }
    private func acts(_ open: Bool) -> FolderActs {
        FolderActs(open: open, read: read, more: { row = $0; asks = true }) { e in if let folder { Task { await desk.act(folder) { await $0.confirm(folder, e.id) } } } }
    }
    private func read(_ e: FolderEntry) {
        if e.added { if folder?.state == .kept { fixing = e }; return }
        if e.said { return }
        guard e.posted else { return router.path.append(.mail(FolderPlace(folder: id, mail: e.mail, quote: e.quote))) }
        if e.letter.map(router.open(letter:)) != true { missing = true }
    }
    private func read(_ m: FolderMail) { router.path.append(.mail(FolderPlace(folder: id, mail: m.id))) }
    private func startMove(mails: [FolderMail] = [], entries: [FolderEntry] = [], title: String = "") {
        moving = FolderMoveTarget.of(mails: mails, entries: entries, title: title)
    }
    private func beginPick(_ mails: [FolderMail] = []) { picking = true; picked = Set(mails.map(\.id)) }
    private func togglePick(_ ids: [Int]) {
        if !ids.isEmpty && ids.allSatisfy({ picked.contains($0) }) { picked.subtract(ids) } else { picked.formUnion(ids) }
    }
    private func pickedMails() -> [FolderMail] { (folder?.mails ?? []).filter { picked.contains($0.id) } }
    private func performJoin(_ other: Folder, _ name: String) {
        guard let folder else { return }
        Task {
            guard let r = await desk.work.join(keep: folder, other: other, name: name) else {
                back = Back(said: "These folders could not be put together", undo: nil); return
            }
            scrollTop += 1
            back = Back(said: "Put together as \(r.toName)", undo: { desk.work.undoMove(r) })
        }
    }
    private func performMove(_ t: FolderMoveTarget, _ to: Folder) {
        guard let folder else { return }
        picking = false; picked = []
        let w = desk.work
        guard let r = w.move(from: folder, mails: t.mails, entries: t.entries, to: to) else {
            back = Back(said: "It could not be moved", undo: nil); return
        }
        showMoved(r, t.movedLine(r.toName, isHealth: to.isHealth))
    }
    private func performMoveNew(_ t: FolderMoveTarget, _ name: String) {
        guard let folder else { return }
        picking = false; picked = []
        let w = desk.work
        guard let r = w.moveNew(from: folder, mails: t.mails, entries: t.entries, name: name) else {
            back = Back(said: "It could not be moved", undo: nil); return
        }
        showMoved(r, t.movedLine(r.toName, isHealth: false))
    }
    private func showMoved(_ r: FolderMoveReceipt, _ said: String) {
        scrollTop += 1
        back = Back(said: said, undo: { desk.work.undoMove(r) }, open: { router.path.append(.folder(r.to)) })
    }
    private func notThis(_ m: FolderMail) { notThese([m]) }
    /// A mail that gave no bill is read once more: its old entries go, and the reading runs on it.
    private func readAgain(_ m: FolderMail) {
        guard let folder else { return }
        let p = m.isPaper ? FolderPapers.speaker(m, folder.mails) : m
        desk.work.readAgain(folder.id, p.id)
        desk.look(folder.id, asked: true, rests: p.file.map { .file($0.name) } ?? .none)
    }
    /// Takes out several at once, such as a conversation or the rows of one paper, with one Undo.
    private func notThese(_ l: [FolderMail]) {
        guard let folder else { return }
        let old = desk.word(folder) { $0.decide(folder, Set(l.map(\.id)), belongs: false) }
        back = Back(said: "Taken out of this folder") { Task { await desk.act(folder) { await $0.undo(folder, mails: old) } } }
    }
    /// Keeps a word about a cancelled ticket, with Undo.
    private func settle(_ f: Folder, _ said: String, _ act: (FolderWork) -> [CancelTold]) {
        let old = desk.word(f, act)
        back = Back(said: said) { desk.word(f) { $0.undoCancels(f, old) } }
    }
    private func takeOut(_ e: FolderEntry, _ said: String) {
        guard let folder else { return }
        Task {
            let old = await desk.act(folder) { await $0.takeOut(folder, e.id) }
            back = Back(said: said) { Task { await desk.act(folder) { await $0.undo(folder, entries: old) } } }
        }
    }
    /// Reading a picture is offered when the server has a model that reads pictures, or while its model list is not known, so nothing is hidden for that.
    private var readsMedicinePictures: Bool {
        let s = app.settings.of(.chat)
        guard !s.url.isEmpty, !s.needsKey else { return false }
        return app.list == nil || app.pageEye() != nil
    }
    private var medicineWays: [Choice] {
        (PageCamera.there ? [Choice(label: HealthWords.medTakePhoto, detail: HealthWords.medTakePhotoNote, icon: "camera") { medCameraOff = false; medCamera = true }] : [])
            + [Choice(label: HealthWords.medChoose, detail: HealthWords.medChooseNote, icon: "photo") { medFiles = true },
               Choice(label: HealthWords.medType, detail: HealthWords.medTypeNote, icon: "keyboard") { editingMedicine = MedicineSheetTarget(entry: nil) }]
    }
    private func medicineShot(_ pages: Int, _ page: @escaping (Int) -> UIImage) {
        readMedicines(.camera, (0..<pages).compactMap { page($0).jpegData(compressionQuality: 0.9) })
    }
    private func medicineFile(_ r: Result<URL, any Error>) {
        guard case .success(let u) = r else { return }
        let leave = u.startAccessingSecurityScopedResource()
        defer { if leave { u.stopAccessingSecurityScopedResource() } }
        guard let d = try? Data(contentsOf: u) else { back = Back(said: "This file could not be opened.", undo: nil); return }
        readMedicines(.shared, [d], name: u.lastPathComponent)
    }
    private func addMedicine() { if readsMedicinePictures { addingMedicine = true } else { editingMedicine = MedicineSheetTarget(entry: nil) } }
    /// A mailbox is there to pick from, also one that needs a new sign-in, which the page says.
    private var picksMail: Bool { desk.mailboxes.contains(where: \.read) }
    private func putMails(_ l: [(box: Int, mail: Mail)], _ f: Folder, _ alive: () -> Bool) async throws {
        let a = try await MailsAdded.into(app, f, l, alive: alive)
        if a.nothing { return }
        if a.any { a.follow(app, f) }
        back = Back(said: a.line, undo: a.any ? { a.undo.forEach { $0() } } : nil)
    }
    private func isHere(_ r: PickRow, _ f: Folder) -> String? {
        guard let m = f.mails.first(where: { !$0.isPaper && $0.place == .inside && ((!$0.messageId.isEmpty && $0.messageId == r.mail.id) || ($0.box == r.box && $0.uid != 0 && $0.uid == r.mail.uid)) }) else {
            return shopPage?.isShopping == true && MailsAdded.inOrders(app, f).contains { MailsAdded.same($0, r.mail, r.box) } ? "In an order" : nil
        }
        return f.isBills && BillsPage.noBill(state).contains { $0.id == m.id } ? "Read, no bill found" : "In this folder"
    }
    /// A sender in Your health, or of a mail under the lock, is not offered.
    private func senders(_ f: Folder) -> [MailPick.Sender] {
        f.isHealth ? [] : f.mails.filter { !$0.isPaper && !$0.own && $0.place == .inside && medical[$0.id] == nil }.sorted { $0.at > $1.at }.map { MailPick.Sender(name: $0.name, address: $0.sender) }
    }
    /// What **Add** offers here, nothing while the folder is closed, locked or deleted.
    private var adds: [[FolderAdd]] {
        guard let folder else { return [] }
        let page = shopPage.map { $0.isShopping ? FolderAdd.Page.shopping : .order }
        return FolderAdd.rows(kind: folder.kindName, page: page, state: folder.state, locked: isHealthLocked, mail: picksMail, pack: pack.held?.at == .nowhere)
    }
    private func addNotes(_ f: Folder) -> [FolderAdd: String] { f.isPeople ? [.person: "A name is enough", .note: "For next time, a promise, or what they like"] : [:] }
    private func goesOn(_ r: FolderAdd, _ f: Folder) -> Bool { addNext = addWay(r, f); return addNext != nil }
    /// The rows of Add that have a sheet or a page of their own.
    private func addWay(_ r: FolderAdd, _ f: Folder) -> (() -> Void)? {
        switch r {
        case .person where f.isPeople: { peopleAsk = PeopleAsk(what: .person) }
        case .contacts: { peopleAsk = PeopleAsk(what: .contacts) }
        case .birthdays: { peopleAsk = PeopleAsk(what: .calendar) }
        case .date where f.isPeople: { peopleAsk = PeopleAsk(what: .whoDate) }
        case .note where f.isPeople: { peopleAsk = PeopleAsk(what: .whoNote) }
        case .mail: { pickingMails = true }
        case .statement: { statementPick = true }
        case .files: { startBring() }
        case .medicine: { addMedicine() }
        case .doctor: { doctorTarget = DoctorTarget(entry: nil) }
        case .person: { addingPerson = true }
        case .receipt: { addReceipt = true }
        case .watch: { showAddWatch = true }
        case .idea: { addingIdea = true }
        case .pack: { PackDesk(app).change(f) { var d = $0; d.on = PackData.yes; return d }; router.path.append(.pack(f.id)) }
        default: nil
        }
    }
    private func readMedicines(_ how: FolderPaper, _ data: [Data], name: String = "") {
        guard let folder, !data.isEmpty else { return }
        desk.readMedicines(folder.id, how, data, name: name)
        reviewingMedicine = true
    }
    private func saveMedicine(_ f: Folder, existing: FolderEntry?, name: String, strength: String, info: MedicineInfo) {
        if var e = existing {
            e.value = name
            e.words = strength
            e.plan = HealthOrders.encode(info)
            Task { let old = await desk.act(f) { await $0.correct(f, e) }; back = Back(said: "Saved") { Task { await desk.act(f) { await $0.undo(f, entries: old) } } } }
        } else {
            let created = desk.work.addTyped(f, FolderEntry(kind: .medicine, words: strength, value: name, quote: "Added by you", mail: 0, at: .now, plan: HealthOrders.encode(info)))
            back = Back(said: "Saved") { desk.work.dropTyped(f, [created.id]) }
        }
    }
    private func savePractice(_ f: Folder, name: String, info: PracticeInfo) {
        _ = desk.work.savePracticeInfo(f, name: name, info: info)
        back = Back(said: "Saved", undo: nil)
    }
    private func markMedicineOrdered(_ f: Folder, _ e: FolderEntry) {
        guard let prev = desk.work.markOrdered(f, entryId: e.id, on: Day(.now, .current)) else { return }
        back = Back(said: HealthWords.markedAsOrdered) { desk.work.restoreHealthOrdered(f, entry: prev.old, healthOrdered: prev.wasOrdered) }
    }
    private func markMedicineCollected(_ f: Folder, _ e: FolderEntry) {
        guard let old = desk.work.markCollected(f, entryId: e.id, on: Day(.now, .current)) else { return }
        back = Back(said: HealthWords.markedAsCollected) { Task { await desk.work.undo(f, entries: [old]) } }
    }

    // MARK: Deleted

    @ViewBuilder private func gone(_ f: Folder) -> some View {
        title(f)
        VStack(alignment: .leading, spacing: 12) {
            Text(f.isPeople ? "This folder is deleted, with everybody in it. Your chats stay." : "This folder is deleted, with its copies of the mails. The mails in your mailbox and your chats stay.").voice(.body).fixedSize(horizontal: false, vertical: true)
            Text("You can undo it until you leave this page.").voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
            Button("Undo") { desk.undo(f) }.buttonStyle(MainButton())
        }
        .padding(.trailing, 8).plainRow().listRowSeparator(.hidden)
        .onAppear { back = nil; AccessibilityNotification.Announcement("Folder deleted").post() }
    }

    // MARK: Where it stands

    /// A folder with a kept recipe that passes is drawn by it; any other is the general folder.
    @ViewBuilder private func parts(_ f: Folder) -> some View {
        let view = f.isBills ? bills : nil
        if f.isPeople, let book = people, let recipe = Recipes.of(f.recipe) {
            Rows(of: f) { title(f) }
            if f.state == .closed { closed(f).plainRow().listRowSeparator(.hidden) }
            // The line with Undo would lie over what is found.
            PeopleFind(book: book, text: $findPeople).onChange(of: findPeople) { if !findPeople.isEmpty { back = nil } }
            ForEach(Array(RecipeParts.people(recipe, book).enumerated()), id: \.offset) { _, p in PeopleRows(folder: f, part: p, book: book, find: findPeople) { peopleAsk = PeopleAsk(what: $0) } }
            FolderWorkPart(asking)
            if f.state == .kept, !book.birthdays.isEmpty {
                if let leave { FolderSwitch(folder: f, leave: leave, says: "The evening before a birthday, with whose it is.").padding(.top, 24).plainRow().listRowSeparator(.hidden) }
                Color.clear.frame(height: 0).task { await router.askNoticesIfDue(); leave = await Notices.center.settings()?.status }.plainRow().listRowSeparator(.hidden)
            }
        } else if let drawn = shopPage == nil && !f.isHealth ? Recipes.of(f.recipe).flatMap({ RecipeParts.of($0, view?.cases ?? [], today: Day(.now, state.zone), senders: view?.maybes.count ?? 0, first: view?.mail.first == true, sent: view?.sent.count ?? 0) }) : nil {
            // Your bills says on its own page how far the look is and when the mail was checked. A mailbox that fails stays on top.
            let calm = f.isBills && { switch FolderReadStatus.shared.byFolder[f.id]?.state { case nil, .allWell, .reading: true; case .noneOn: view?.cases.isEmpty == true; default: false } }()
            FolderRecipe(folder: f, parts: drawn, view: view, open: f.state == .kept, done: billsDone, add: { addRequest = AddRequest(choice: .menu) }, whereTo: { whereOpen = true }, connect: { connecting = true },
                         say: { said, undo in back = Back(said: said, undo: undo) }, state: state,
                         head: { Rows(of: f) { title(f) }; if !calm { readLine(f) }; if f.state == .closed { closed(f).plainRow().listRowSeparator(.hidden) } }, work: { FolderWorkPart(asking) }, papers: { paperPart(f) }, mails: { mailsPart(f.state == .kept) })
        } else {
            general(f)
        }
    }
    /// Without a status it draws nothing, and a row of nothing would still be as high as a list row is at the largest text.
    @ViewBuilder private func readLine(_ f: Folder) -> some View {
        if FolderReadStatus.shared.byFolder[f.id] != nil {
            FolderReadLine(folder: f.id, openWhere: { whereOpen = true }) { label in
                switch label {
                case "Try now": desk.look(f.id, asked: true)
                case "Look further back": Task { await app.shop.findOrders(days: 730, maxMails: 600) }
                case "Where to look": whereOpen = true
                default: break
                }
            }
            .plainRow().listRowSeparator(.hidden)
        }
    }
    /// True for a fact with a sentence out of a row under the lock.
    private func under(_ e: FolderEntry) -> Bool { !e.posted && medical[e.mail] != nil }
    /// True when the lock over the whole folder is that of Your health, and not of private papers.
    private func ofHealth() -> Bool { folder.map { app.store.privates.ofHealth($0) } == true }
    /// Both sheets show the sentence that a fact was read from, so one out of a private paper asks as the paper does.
    private func source(_ row: TermsView.Row, _ kind: String) { app.unlocked(under(row.line.entry)) { termSource = TermSourceTarget(row: row, kind: kind) } }
    private func compare(_ c: AgreementTerms.TermConflict) { app.unlocked(under(c.first.entry) || under(c.second.entry)) { termCompare = TermCompareTarget(conflict: c) } }
    /// Those whose rows show nothing of them now.
    private var lockedRows: [Int: String] { medical.isEmpty ? [:] : app.lock.hides(medical, away: phase == .background) }
    private func name(_ t: Conversation, _ locked: [Int: String]) -> String? { t.mails.lazy.compactMap { locked[$0.id] }.first }
    private func rowTitle(_ r: FolderItem) -> String { if case .conversation(let t) = r, let name = name(t, lockedRows) { name } else { r.title } }
    private func paperPart(_ f: Folder) -> some View {
        let searches = app.caps.tools && Tools.named("web_search").map { app.settings.level($0) != .off } == true
        let canFindHere = f.isHealth && f.state == .kept && searches
        let referralFor: (FolderMail) -> FolderEntry? = { m in
            state.given.first { $0.kind == .person && $0.label == "referral" && !$0.gone && $0.mail == m.id }
        }
        let find: ((FolderMail) -> Void)? = canFindHere ? { m in
            if let ref = referralFor(m) { findDoctorTarget = FindDoctorTarget(kind: ref.value) }
        } : nil
        let findLabel: ((FolderMail) -> String?)? = f.isHealth ? { m in
            referralFor(m).map { HealthWords.findKind($0.value) }
        } : nil
        return FolderPaperPart(
            folder: f,
            state: state,
            open: f.state == .kept,
            out: notThese,
            words: read,
            move: { rows in startMove(mails: rows) },
            picking: picking,
            isPicked: { rows in !rows.isEmpty && rows.allSatisfy { picked.contains($0.id) } },
            pick: { rows in togglePick(rows.map(\.id)) },
            retake: retake,
            explain: f.isHealth ? { explainPaper(f, $0) } : nil,
            canExplain: f.isHealth ? { canExplain($0) } : nil,
            covered: f.isHealth ? Set(f.told.covered) : [],
            medical: medical,
            locked: lockedRows,
            bring: f.isHealth ? desk.bring[f.id] : nil,
            findDoctor: find,
            findLabel: findLabel,
            privacy: f.isHealth ? nil : { p, g, close in
                // A pass opens at the gate, and a paper with neither a file nor words has nothing to lock.
                g.file?.kind == PaperFile.pass || g.file == nil && g.words == nil ? nil
                    : p.choice(app, on: g.rows.contains { medical[$0.id] != nil }, close: close, said: { back = Back(said: $0, undo: $1) }) { g.rows.compactMap(app.store.privates.key) }
            }
        )
    }
    @ViewBuilder private func mailsPart(_ open: Bool, shortDates: Bool = false, mailLine: ((FolderMail) -> String)? = nil) -> some View {
        let threads = Conversations.of(state.inside)
        let locked = lockedRows
        if !threads.isEmpty { part("Mails") { FirstFew(all: threads, first: 3, whole: true) { t in conversation(t, open, shortDates: shortDates, mailLine: mailLine, locked: name(t, locked)).plainRow() } } }
    }
    @ViewBuilder private func general(_ f: Folder) -> some View {
        let open = f.state == .kept, acts = acts(open), threads = Conversations.of(state.inside)
        let sp = shopPage
        let compactTitle = type.isAccessibilitySize && ticketDesk(f).deck.visible
        if !picking && !compactTitle { Rows(of: f) { title(f) } }
        readLine(f)
        Rows(of: f, sp) { main(f, sp, open, acts, threads, compactTitle) }
        Rows(of: f, sp) { sources(f, sp, open, acts, threads) }
    }
    /// What the kind of the folder puts first: the shopping, the order, or the cards and days of any other.
    @ViewBuilder private func main(_ f: Folder, _ sp: ShopPage?, _ open: Bool, _ acts: FolderActs, _ threads: [Conversation], _ compactTitle: Bool) -> some View {
        if let sp, sp.isShopping {
            if f.state == .closed { closed(f).padding(.trailing, 8).plainRow().listRowSeparator(.hidden) }
            ShopFolderPart(
                folder: f,
                page: sp,
                open: open,
                onFindOrders: { only in Task { await app.shop.findOrders(only: only) } },
                onAddWatch: { showAddWatch = true },
                onOpenOrder: { router.path.append(.folder($0)) },
                onAllOrders: { showAllOrders = true },
                onOpenWatch: { router.path.append(.watch($0)) },
                onAllWatches: { router.path.append(.allWatches(.prices)) },
                addingIdea: $addingIdea,
                onUndo: { said, undo in back = Back(said: said, undo: undo) },
                onFoodRides: { foodRides = FoodRidesSpan() },
                onOpenGift: { gift = $0 }
            )
            .padding(.trailing, 8).plainRow().listRowSeparator(.hidden)
        } else if let sp, sp.isSpend {
            if f.state == .closed { closed(f).padding(.trailing, 8).plainRow().listRowSeparator(.hidden) }
            SpendPart(folder: f, page: sp, onOpenMail: { mailId in router.path.append(.mail(FolderPlace(folder: f.id, mail: mailId, quote: ""))) })
                .padding(.trailing, 8).plainRow().listRowSeparator(.hidden)
        } else if let sp, sp.isOrder {
            if f.state == .closed { closed(f).padding(.trailing, 8).plainRow().listRowSeparator(.hidden) }
            let summary = OrderSummary.build(folder: f, page: sp, state: state, waiting: app.store.shopWaiting(for: sp.folderId) != nil)
            let ret = ReturnDay.of(
                shop: summary.named,
                returns: ReturnDay.Spec.from(summary.returnsEntry),
                ordered: summary.orderedDay,
                arrived: summary.arrivedDay,
                region: Locale.current.region?.identifier ?? "",
                today: Day(.now, .current),
                keeping: sp.keepingAt != nil
            )
            let retInfo: (line: String, source: String, lastDay: Day?)? = summary.isReceipt || ret.line.isEmpty ? nil : (ret.line, ret.source, ret.lastDay)
            ShopOrderPart(
                folder: f,
                page: sp,
                state: state,
                open: open,
                onOpenMail: { mailId, quote in router.path.append(.mail(FolderPlace(folder: f.id, mail: mailId, quote: quote))) },
                onNotAnOrder: {
                    let undo = app.shop.removeOrder(f)
                    back = Back(said: "Not bought by you. Taken out of Your shopping.", undo: undo)
                },
                onHaveIt: { if let undo = app.shop.markReceived(f) { back = Back(said: "Received", undo: undo) } },
                onNotHere: { if let undo = app.shop.notHere(f) { back = Back(said: "Back on its way", undo: undo) } },
                onTakeOut: {
                    let undo = app.shop.takeOutWaiting(f)
                    back = Back(said: "Receipt taken out", undo: undo)
                },
                onOpenReturnChat: { orderFolder in
                    let c = ChatModel(app)
                    c.about = orderFolder.id
                    c.draft = "Help me return this"
                    router.open(c)
                },
                onOpenFolder: { router.path.append(.folder($0)) },
                onOpenPaper: { ticket = $0 },
                returnInfo: retInfo
            )
            .padding(.trailing, 8).plainRow().listRowSeparator(.hidden)
        } else {
            Rows(of: f) { top(f, threads) }.padding(.trailing, 8).plainRow().listRowSeparator(.hidden).id(compactTitle ? AnyHashable(Self.top) : AnyHashable("top-body"))
            FolderWorkPart(asking)
            if open {
                if let remind {
                    FolderOpen(folder: f, remind: remind, quiet: quiet, later: later, end: notNeeded) { writes = quiet }.padding(.top, 8).padding(.trailing, 8).plainRow().listRowSeparator(.hidden).id(FolderSpot.Part.quiet)
                }
                Rows(of: f) { asked(acts); news(acts) }
            }
            let trip = trip(f), stops = plannedStops
            if let trip { tripFoodRides(trip) }
            // A trip that nothing is booked for yet has its days too, so that they can be planned.
            if let p = dayPlan(f), !p.plan.sections.isEmpty {
                if trip != nil, p.phase.name == TripPhase.after { expenses(f, open) }
                Rows(of: f) { planDays(trip, p, tripActs(open), stops) }
                if let held = pack.held, held.at == .below { PackRow(folder: f.id, held: held).padding(.top, 12).padding(.trailing, 8).plainRow().listRowSeparator(.hidden) }
            } else if trip != nil || !stops.isEmpty { Rows(of: f) { days(trip, tripActs(open), stops) } }
            if f.isHealth {
                HealthOverviewHub(
                    folder: f,
                    state: state,
                    open: open,
                    region: HealthRegion.current,
                    trips: desk.work.away(f, state),
                    onNavigate: { router.path.append(.health(HealthPlace(folder: f.id, dest: $0))) },
                    onOrder: { orderingMedicine = $0 },
                    onOrdered: { markMedicineOrdered(f, $0) },
                    onCollected: { markMedicineCollected(f, $0) },
                    onMarkBooked: { markCareStepBooked(f, $0) },
                    onBook: { bookFollowUp(f, $0) },
                    onArchiveEpisode: { archiveEpisode(f, $0) }
                )
            }
            // An order page says what was paid once, in its Paid row; an expense list there repeated it with the payment service as payee.
            if tripPlan(f)?.phase.name != TripPhase.after, shopPage?.isOrder != true { expenses(f, open) }
            // A folder of papers only looks in no mailbox, so it has no line about mail.
            switch ReadLine.folderBar(
                hasMail: hasMail,
                readsMail: FolderBill.readsMail(f),
                hasBoxIds: !f.boxIds.isEmpty,
                checkedAt: f.checked.milliseconds,
                isClosed: f.state == .closed,
                isShopping: sp?.isShopping == true,
                isHealth: f.isHealth,
                isTrip: f.kindName == Folder.tripKind,
                hasBill: !state.bills.isEmpty,
                hasThreads: !threads.isEmpty,
                hasWaiting: !state.waiting.isEmpty
            ) {
            case .connectTrip:
                VStack(alignment: .leading, spacing: 2) {
                    Text(ReadLine.connectTrip).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
                    Button("Connect mail") { connecting = true }.buttonStyle(WordButton(color: Ink.text))
                }
                .padding(.top, 12).plainRow().listRowSeparator(.hidden)
            case .checked:
                checked(f).padding(.top, 12).plainRow().listRowSeparator(.hidden)
            case .lookOnly:
                if f.state == .kept, desk.busy[f.id]?.runs != true {
                    Button("Look now") { desk.look(f.id, asked: true) }.buttonStyle(OutlineButton()).accessibilityLabel("Look for new mails now").padding(.top, 12).plainRow().listRowSeparator(.hidden)
                }
            case .none:
                if f.mails.isEmpty, state.given.isEmpty, f.kindName != Folder.tripKind, !f.isHealth, app.mail.all.isEmpty {
                    Button("Connect mail") { connecting = true }.buttonStyle(OutlineButton()).padding(.top, 8).padding(.trailing, 8).plainRow().listRowSeparator(.hidden)
                }
            }
        }
    }
    /// The numbers, the timeline, the papers and the mails.
    @ViewBuilder private func sources(_ f: Folder, _ sp: ShopPage?, _ open: Bool, _ acts: FolderActs, _ threads: [Conversation]) -> some View {
        if !f.isHealth {
        // The numbers that the summary offers to copy are not said twice. A trip and a health folder have no summary.
        let hideNumbers = trip(f) != nil || f.isHealth || sp?.isShopping == true || sp?.isOrder == true
        let shown = hideNumbers ? [] : Set(ManyWords.key(state.numbers).map(\.id))
        let more = sp?.isShopping == true || sp?.isOrder == true ? [] : state.numbers.filter { !shown.contains($0.id) && !(f.isHealth && $0.kind == .person) }
        // Said once for each paper whose reading went across its columns, in place of Compare on each of its rows.
        ForEach(state.scrambled, id: \.paper.id) { s in
            VStack(alignment: .leading, spacing: 6) {
                Text(FolderWords.scrambled(s.paper, s.entries.count)).voice(.small, Ink.amberText).fixedSize(horizontal: false, vertical: true)
                Button("Open the paper") { acts.read(s.entries[0]) }.buttonStyle(OutlineButton()).accessibilityLabel("Open \(s.paper.subject)")
            }
            .padding(.vertical, 6).padding(.trailing, 8).plainRow().listRowSeparator(.hidden)
        }
        if let t = trip(f) {
            let n = TripNumbers.of(state, t, today: tripToday)
            if !n.groups.isEmpty || !n.over.isEmpty || n.loose != nil { part(TripNumbers.part) { NumbersRows(groups: n.groups, over: n.over, loose: n.loose, chips: numberChips, acts: numberActs(open)) } }
        } else if !more.isEmpty { part("Numbers and people") { NumbersRows(groups: [TripNumbers.plain(state, more)], over: [], loose: nil, chips: numberChips, acts: numberActs(open)) } }
        // The bookings of a trip have their days above.
        // In a folder of a bill, an open step that the Your turn card shows is not in the timeline again.
        let carded = state.bills.isEmpty ? [] : Set(state.stepCards.map(\.id))
        let drawn = (trip(f) == nil ? state.timeline : state.timeline.filter { $0.kind != .plan || !$0.sure }).filter { !carded.contains($0.id) }
        let rest = sp?.isOrder == true ? OrderSummary.newLines(drawn) : drawn
        if !rest.isEmpty { part("Timeline") { FirstFew(all: rest, first: max(5, noticed(rest)), whole: true) { FolderTimeRow(state: state, entry: $0, acts: acts).plainRow().id(FolderSpot.Part.entry($0.id)) } } }
        Rows(of: f) { paperPart(f) }
        mailsPart(open, shortDates: f.isBills, mailLine: f.isBills ? { m in BillMail.mailLine(m, entries: state.given, today: Day(.now, state.zone), papers: f.mails) } : nil)
        if open, picksMail, !picking, !threads.isEmpty, sp?.isOrder != true { Panel { GoRow(title: "Is a mail missing?", line: FolderWords.missing(more: f.told.backMore)) { pickingMails = true }.inPanel() }.padding(.top, 12).padding(.trailing, 8).plainRow().listRowSeparator(.hidden) }
        if open, f.mails.isEmpty, state.given.isEmpty, trip(f) == nil, !f.isHealth, sp == nil {
            VStack(alignment: .leading, spacing: 10) {
                Text("Nothing in here yet").voice(.title).accessibilityAddTraits(.isHeader)
                Text("Put in what you have about it. Caboose reads it and tells you what to do next.").voice(.body)
                Panel {
                    if picksMail { GoRow(title: "Add a mail", line: "From your mailbox") { pickingMails = true }.inPanel(); Rule() }
                    GoRow(title: picksMail ? "Add something else" : "Add something", line: "A paper, a photo, an event or a note") { addRequest = AddRequest(choice: .menu) }.inPanel()
                }
            }
            .fixedSize(horizontal: false, vertical: true).padding(.top, 12).padding(.trailing, 8).plainRow().listRowSeparator(.hidden)
        }
        if open, !state.waiting.isEmpty { part("Not sure about") { FirstFew(all: state.waiting) { waits(f, $0).plainRow() } } }
        if open, sp?.isShopping != true, let remind, let leave { FolderSwitch(folder: f, remind: remind, leave: leave).padding(.top, 24).padding(.trailing, 8).plainRow().listRowSeparator(.hidden) }
        }
    }
    private func myDoctor(_ e: FolderEntry, replace: Bool) {
        guard let folder, let was = desk.word(folder, { $0.myDoctor(folder, entryId: e.id, replace: replace) }) else { return }
        back = Back(said: HealthWords.addedToHealth) { desk.word(folder) { $0.undoWas(folder, was) } }
    }
    /// The title is a row like the others. One that stays at the top takes a third of the screen in large text.
    @ViewBuilder private func part(_ name: String, at spot: FolderSpot.Part? = nil, @ViewBuilder _ rows: () -> some View) -> some View {
        Stencil(name).padding(.top, 24).accessibilityAddTraits(.isHeader).plainRow().listRowSeparator(.hidden).id(spot.map(AnyHashable.init) ?? AnyHashable(name))
        rows()
    }
    /// The day and the time that the trip page counts from. A debug build can set the day, to show a trip on a hop day.
    private var tripToday: Day { let now = desk.now(); return Day(tripNow(now) ?? now, .current) }
    private func tripNow(_ d: Date) -> Date? {
        #if DEBUG
        if Debug.clock == nil, let day = Debug.today { return Moment(day, Debug.minute).date(.current) }
        #endif
        return nil
    }
    /// **I have a place**: the night stays out of Not booked yet.
    private func hide(_ g: TripGap, _ f: Folder) {
        var d = f.trip; d.hidden.append(g.key)
        let old = app.folders.setTrip(f, d)
        back = Back(said: "Noted. It is out of Not booked yet.") { app.folders.setTrip(f, old) }
    }
    /// Food and rides within the trip's days: one row that opens them, linked and never copied.
    @ViewBuilder private func tripFoodRides(_ trip: FolderTrip) -> some View {
        if let from = trip.days.first?.day, let to = trip.days.last?.day,
           let line = FoodRides.trip(app.store.spendItems().map(\.2.item), from: from, to: to) {
            Button { foodRides = FoodRidesSpan(from: from, to: to) } label: {
                HStack(spacing: 8) {
                    Text(line).voice(.body).fixedSize(horizontal: false, vertical: true).frame(maxWidth: .infinity, alignment: .leading)
                    Image(systemName: "chevron.right").font(.system(size: 14, weight: .semibold)).foregroundStyle(Ink.soft).accessibilityHidden(true)
                }
                .multilineTextAlignment(.leading)
                .padding(14)
                .frame(maxWidth: .infinity, minHeight: 52, alignment: .leading)
                .contentShape(.rect)
            }
            .buttonStyle(.plain)
            .accessibilityElement(children: .combine)
            .card(Ink.edge)
            .padding(.trailing, 8).plainRow().listRowSeparator(.hidden)
        }
    }
    @ViewBuilder private func expenses(_ f: Folder, _ open: Bool) -> some View {
        FolderExpensesView(folder: f, state: state, open: open, onAddExpense: { addRequest = AddRequest(choice: .expense) }, onSame: { t, yes in
            desk.word(f) { $0.samePayment(f, t.key, yes) }
            back = Back(said: yes ? "Counted once" : "Both are counted") { desk.word(f) { $0.samePayment(f, t.key, nil) } }
        }) { fixing = $0 }
    }
    /// The days of a trip folder by stop, with the gaps and the phase, when its frame has days.
    private func tripPlan(_ f: Folder) -> (frame: TripFrame, plan: TripPlan, phase: TripPhase)? {
        trip(f) == nil ? nil : dayPlan(f)
    }
    /// The same also while nothing is booked.
    private func dayPlan(_ f: Folder) -> (frame: TripFrame, plan: TripPlan, phase: TripPhase)? {
        guard f.kindName == Folder.tripKind, let frame = tripFrame(f) else { return nil }
        let booked = TripPlan.of(frame, trip(f)?.booked() ?? [], hidden: f.trip.hidden), phase = TripPlan.phase(frame, booked, tripToday)
        return (frame, booked.sections.isEmpty && trip(f) == nil ? TripPlan.bare(frame) : booked, phase)
    }
    private var plannedStops: [PlannedStop] { TripStops.of(folder?.entries ?? []) }
    /// The towns of the days of the trip.
    private func towns(_ p: TripPlan?) -> [Day: String] {
        var out: [Day: String] = [:]
        for s in p?.sections ?? [] { for d in s.days { out[d.day] = s.stop.place } }
        return out
    }
    /// The places of the planned days, and the town of each other day, which is enough for its sunset.
    private var stopAddresses: [String] {
        guard let f = folder, f.state != .removed else { return [] }
        let stops = plannedStops, trip = trip(f), today = tripToday, towns = towns(dayPlan(f)?.plan)
        var out: [String] = [], seen = Set<String>(), days: [Day] = []
        for s in stops where !days.contains(s.day) { days.append(s.day) }
        // A day with the car is looked up too: only then a long drive is seen.
        for d in trip?.days.map(\.day) ?? [] where d >= today && !days.contains(d) {
            if trip!.stops.contains(where: { $0.leg.type == Leg.car && !$0.leg.cancelled && d >= $0.day && d <= ($0.endDay ?? $0.day) }) { days.append(d) }
        }
        for d in days.filter({ $0 >= today }) + days.filter({ $0 < today }) { out += TripStops.addresses(d, trip?.days.first { $0.day == d }?.rows ?? [], stops, trip, towns[d] ?? "") }
        out += towns.filter { $0.key >= today }.sorted { $0.key < $1.key }.map(\.value)
        return out.filter { !$0.isBlank && seen.insert($0).inserted }
    }
    /// A day with its planned stops. `flags` says of its rows whether each shows where it comes from.
    private func dayPart(_ day: Day, _ rows: [TripRow], _ trip: FolderTrip?, _ stops: [PlannedStop], _ town: String, _ acts: TripActs, _ flags: [Bool]) -> some View {
        let plan = TripStops.day(day, rows, stops, trip, places, town)
        // The rows keep their order among the stops.
        var from: [Int: Bool] = [:], n = 0
        for (i, x) in plan.items.enumerated() where x.row != nil { from[i] = n < flags.count ? flags[n] : true; n += 1 }
        return TripDayPart(trip: trip, plan: plan, town: town, acts: acts, showFrom: from, clock: { tripNow($0) ?? $0 }).padding(.top, 16).plainRow().listRowSeparator(.hidden)
    }
    /// The frame of a trip: shown for a folder whose bookings make a trip, or whose trip the person or the line set.
    /// The day view: a trip folder has one with a single booking.
    private func trip(_ f: Folder) -> FolderTrip? { state.journey(f) }
    private func tripFrame(_ f: Folder) -> TripFrame? {
        guard trip(f) != nil || f.kindName == Folder.tripKind || f.tripData != nil, !f.trip.not else { return nil }
        return state.frame(f.trip, line: f.shown, today: tripToday, calendar: f.trip.calendar ? tripEvents : [])
    }
    /// The card on top of a trip after its first look. The look is done at once for a folder here: it has the time it was made.
    private func setupCard(_ f: Folder, _ frame: TripFrame?) -> TripSetup.Card? {
        guard f.state != .closed, trip(f) != nil || f.kindName == Folder.tripKind || f.tripData != nil else { return nil }
        return TripSetup.card(f.trip, frame, looked: true)
    }
    /// What the calendar has inside the days of the frame without it, as the key of the task that reads it.
    private func calendarKey(_ f: Folder) -> String {
        guard f.trip.calendar, !f.trip.not, let b = state.frame(f.trip, line: f.shown, today: Day(.now, .current)), let a = b.first else { return "" }
        return a.iso + (b.last ?? a).iso
    }
    /// A stop that a booking brought in gets a receipt once; the towns on the page are noted as seen.
    private func note(_ f: Folder, _ frame: TripFrame) {
        guard f.state == .kept else { return }
        var d = f.trip
        for (t, words) in frame.added(d) where !receipts.contains(where: { $0.key == t.key }) { receipts.append((t.key, words)) }
        let towns = frame.stops.filter { !$0.cancelled }.map(\.place)
        if towns.contains(where: { p in !d.seen.contains { TripFrame.same($0, p) } }) {
            for t in towns where !d.seen.contains(t) { d.seen.append(t) }
            app.folders.setTrip(f, d)
        }
    }
    /// The tickets of the trip and which of them belongs to the next booking.
    private func ticketDesk(_ f: Folder) -> TicketDesk {
        guard !paperCodes.isEmpty, !isHealthLocked, (trip(f) != nil || f.kindName == Folder.tripKind || f.tripData != nil), !f.trip.not else { return .none }
        let key = TicketsKey(turn: turn, told: f.told.cancels, kind: f.kindName, shown: f.shown, trip: f.trip, events: tripEvents, codes: paperCodes, lost: paperLost, now: tripNow(cardNow) ?? cardNow, today: tripToday, same: bringAnswers)
        return ticketsOnce.of(key) {
            TicketDesk(state, codes: paperCodes, trip: trip(f), frame: tripFrame(f), terms: settled(f), now: key.now, today: key.today, lost: paperLost) { a, b in key.same[BringLines.key(a, b)] }
        }
    }
    /// The terms of the folder without what the person said about a cancellation.
    private var terms: AgreementTerms.Result { termsOnce.of(turn) { AgreementTerms.of(state.given, mails: state.mails, zone: state.zone) } }
    /// The terms with what was said about which ticket a mail cancels.
    private func settled(_ f: Folder) -> AgreementTerms.Result {
        let cancels = f.told.cancels
        return toldOnce.of(ToldKey(turn: turn, told: cancels)) { AgreementTerms.of(state.given, mails: state.mails, zone: state.zone, told: cancels) }
    }
    private func boardingKey(_ f: Folder) -> String {
        guard (trip(f) != nil || f.kindName == Folder.tripKind || f.tripData != nil), !f.trip.not else { return "" }
        return state.papers.compactMap { p in p.file.map { "\(p.id):\($0.name)" } }.sorted().joined(separator: ",")
    }
    private func openPaper(_ f: Folder, _ id: Int) { if let p = f.mails.first(where: { $0.id == id }) { ticket = p } }
    /// The next booking of a trip, from main's folded trip and the bring answers the decision model gave.
    private func nextCard(_ f: Folder, now: Date) -> MomentCard.Card? {
        guard let trip = booking(f), !isHealthLocked else { return nil }
        let clock = tripNow(now) ?? now
        return MomentCard.of(trip, terms, now: clock, today: tripToday) { a, b in bringAnswers[BringLines.key(a, b)] }
    }
    /// The bookings that the card speaks of. One alone makes no trip, but it has the same card.
    private func booking(_ f: Folder) -> FolderTrip? { trip(f) ?? (app.store.shopPage(for: f.id) == nil ? state.dayTrip : nil) }
    /// The next booking and the appointments that are near, from the evening before.
    private func cards(_ f: Folder, _ next: MomentCard.Card?, now: Date) -> [MomentCard.Card] {
        let near = f.state == .kept && !isHealthLocked ? Ahead.visits(remind?.moments ?? [], now, .current) : []
        return ((next.map { [$0] } ?? []) + near).sorted { $0.at < $1.at }
    }
    /// What was cancelled with nothing in its place.
    private func lost(_ f: Folder, now: Date) -> [MomentCard.Card] {
        guard f.state == .kept, !isHealthLocked, let t = booking(f) else { return [] }
        return MomentCard.cancelled(t, terms, now: tripNow(now) ?? now)
    }
    private func askNew(_ f: Folder, _ words: String) {
        let c = ChatModel(app)
        c.about = f.id; c.draft = words
        router.open(c)
    }
    /// One card of the page.
    private func bookingCard(_ f: Folder, _ c: MomentCard.Card, first: Bool, tickets: CardTickets? = nil) -> some View {
        let kept = f.state == .kept, acts = tripActs(kept)
        return NextMomentCardView(folder: f, card: c, state: state, onRead: { read($0) }, onPaper: { ticket = $0 }, openChat: acts.openChat, acts: acts.compare,
                                  onClose: kept && c.closable(tripNow(cardNow) ?? cardNow, tripToday) ? { close(f, c) } : nil, next: first, tickets: tickets, way: true,
                                  ask: kept ? { askNew(f, $0) } : nil, time: acts.time)
            .id(FolderSpot.Part.card(c.entryId))
    }
    /// What of today is past and nobody closed.
    private func earlier(_ f: Folder, now: Date) -> [MomentCard.Card] {
        guard !isHealthLocked else { return [] }
        let booked = booking(f).map { MomentCard.earlier($0, terms, now: tripNow(now) ?? now, today: tripToday) } ?? []
        return booked + Ahead.missed(remind?.moments ?? [], now, .current)
    }
    private func top(_ f: Folder, _ threads: [Conversation]) -> some View {
        let next = nextCard(f, now: cardNow), past = earlier(f, now: cardNow), kept = f.state == .kept
        let tickets = ticketDesk(f), shown = tickets.on(next), below = tickets.without(shown)
        // The first ticket is another one as soon as one is over.
        let wakes = MomentCard.wakes(cardNow, ([booking(f).flatMap { MomentCard.changes($0, cardNow) }] + (remind?.moments ?? []).filter(\.doctor).flatMap { [$0.card.comes(.current), $0.card.past, Ahead.eve($0.card)] } + tickets.deck.passes.map(\.over)).compactMap(\.self).filter { $0 > cardNow }.min())
        return VStack(alignment: .leading, spacing: 14) {
            if f.state == .closed { closed(f) } else if let b = desk.busy[f.id] { if b.runs { busy(b) } else if FolderReadStatus.shared.byFolder[f.id] == nil && ReadLine.showFault(hasMail: hasMail, busyMail: b.mail, busyFault: b.fault) { fault(f, b) } }
            ForEach(lost(f, now: cardNow), id: \.entryId) { bookingCard(f, $0, first: false) }
            let up = kept ? upNext(f, next, cardNow) : nil
            if let up {
                PlannedNext(plan: up.day, item: up.item, stop: up.stop, town: up.town, skip: { takeOut($0, "Taken out") }, booked: next) {
                    if let next { NextMomentCardView(folder: f, card: next, state: state, onRead: { read($0) }, onPaper: { ticket = $0 }, openChat: tripActs(kept).openChat, acts: tripActs(kept).compare, next: false, time: tripActs(kept).time) }
                }
            }
            // What is planned next stands first, with the booking after it, and visits stand after both.
            let near = cards(f, up == nil ? next : nil, now: cardNow)
            ForEach(near, id: \.entryId) { c in
                bookingCard(f, c, first: up == nil && c == near.first, tickets: shown.isEmpty || c != next ? nil : CardTickets(items: shown, open: { openPass = OpenPass(ticket: $0) }, openPaper: { openPaper(f, $0) }, wallet: { walletPass = WalletTarget(pass: $0) }))
            }
            if !past.isEmpty { EarlierToday(cards: past, close: kept ? { close(f, $0) } : nil) }
            if below.visible {
                BoardingPassCard(
                    deck: below,
                    onOpenFull: { openPass = OpenPass(ticket: $0) },
                    onAddToWallet: { walletPass = WalletTarget(pass: $0) },
                    onOpenPaper: { openPaper(f, $0) }
                )
            }
            if let card = setupCard(f, tripFrame(f)) {
                TripSetupCard(card: card, frame: tripFrame(f), today: Day(.now, .current), days: { a, b in
                    var d = f.trip; d.from = a; d.to = b
                    let old = app.folders.setTrip(f, d)
                    back = Back(said: "The trip's days are set.") { app.folders.setTrip(f, old) }
                }, unsure: { var d = f.trip; d.unsure = true; app.folders.setTrip(f, d) },
                keep: { var d = f.trip; d.returned = true; app.folders.setTrip(f, d) },
                change: { var d = f.trip; d.returned = true; app.folders.setTrip(f, d); framing = true })
            }
            if let frame = tripFrame(f) {
                let actionsOpen = f.state == .kept && tripPlan(f)?.phase.name != TripPhase.after
                TripFrameLine(frame: frame, today: tripToday, open: actionsOpen, receipts: receipts, missed: tripMissed, phase: tripPlan(f)?.phase ?? TripPhase(name: "", line: "", place: ""),
                    undo: { key in receipts.removeAll { $0.key == key }; var d = f.trip; d.dropped.append(key); app.folders.setTrip(f, d) },
                    change: { framing = true }) { ask, yes in
                    var d = f.trip
                    if !yes { d.hidden.append(ask.key) } else if ask.end { d.to = ask.day.iso } else { d.from = ask.day.iso }
                    let old = app.folders.setTrip(f, d)
                    back = Back(said: yes ? "The trip's days changed." : "Kept your days.") { app.folders.setTrip(f, old) }
                }
                .task(id: frame.stops.map(\.key)) { note(f, frame) }
                .task(id: calendarKey(f)) {
                    guard !calendarKey(f).isEmpty, let b = state.frame(f.trip, line: f.shown, today: Day(.now, .current)), let a = b.first else { tripEvents = []; tripMissed = []; return }
                    (tripEvents, tripMissed) = await CalendarRead.trip(a, b.last ?? a, off: app.settings.calendarsOff, desk: app.calendars)
                }
                .sheetUnderLock(isPresented: $framing) {
                    TripFrameSheet(frame: frame, data: f.trip, today: Day(.now, .current)) { d in
                        let old = app.folders.setTrip(f, d)
                        back = Back(said: "Your trip is changed.") { app.folders.setTrip(f, old) }
                    }
                }
            }
            let terms = f.isBills ? AgreementTerms.of([], mails: [], zone: state.zone) : settled(f)
            if trip(f) != nil || !terms.agreements.isEmpty {
                let today = tripToday
                ForEach(Array(terms.agreements.enumerated()), id: \.offset) { _, a in
                    let card = TermsView.card(a, kind: a.kind, today: today, trip: trip(f)) { x, y in bringAnswers[BringLines.key(x, y)] }
                    if card.count > 0 {
                        TermsCardView(card: card,
                            onRow: { row in
                                if let c = row.conflict { compare(c) } else { source(row, a.kind) }
                            },
                            onAll: { termAll = TermAllTarget(agreement: a) },
                            onAsk: f.state == .kept ? { ask(f) } : nil,
                            onStands: f.state == .kept ? { settle(f, "Not cancelled") { $0.stands(f, a.key) } } : nil,
                            onSource: { id in if let m = f.mails.first(where: { $0.id == id }) { ticket = m } })
                    }
                }
            }
            if f.state == .kept, !terms.questions.isEmpty {
                CancelAsks(asks: terms.questions, open: { a in if let m = f.mails.first(where: { $0.id == a.mail.id }) { ticket = m } }) { a, t in
                    settle(f, t == nil ? "None of these" : "Marked as cancelled") { $0.cancels(f, mail: a.mail.id, t) }
                }
            }
            if f.state == .kept, trip(f) != nil, !state.rentalAsks.isEmpty {
                RentalAsks(asks: state.rentalAsks, mail: state.mail, open: { a in if let m = state.mail(a.entry) { ticket = m } }) { a, part in
                    Task {
                        let old = await desk.act(f) { await $0.rental(f, a.id, part) }
                        back = Back(said: part == Leg.partEnd ? "One rental" : "Two rentals") { Task { await desk.act(f) { await $0.undo(f, entries: old) } } }
                    }
                }
            }
            if let trip = trip(f) { TimelineView(.periodic(from: .now, by: 30)) { TripTop(trip: trip, now: tripNow($0.date) ?? $0.date, acts: tripActs(f.state == .kept), showNext: false) } } else if !f.isHealth {
                let said = state.empty ? nil : FolderBill.page(boxes: f.boxIds, said: f.said, state, today: Day(.now, state.zone)) ?? state.summary(f.said, hasMail: hasMail)
                FolderSummary(said: said, numbers: state.numbers, threads: threads, papers: FolderPapers.groups(state.papers).count, reading: f.state == .kept && desk.busy[f.id]?.runs == true, hasMail: hasMail && FolderBill.readsMail(f), fix: f.state == .kept ? { fixing = $0 } : nil, sure: f.state == .kept ? { e in Task { await desk.act(f) { await $0.confirm(f, e.id) } } } : nil)
            }
            if let p = tripPlan(f), f.state == .kept {
                // Before the trip every gap is said once; during it, those of today; after it, none.
                let gaps = p.phase.name == TripPhase.during ? p.plan.gaps.filter { $0.day == tripToday } : p.phase.name == TripPhase.after ? [] : p.plan.gaps
                let missing = p.phase.name == TripPhase.after ? [] : TripTickets.missing(self.terms, state)
                if !gaps.isEmpty || !missing.isEmpty {
                    TripGapsPanel(gaps: gaps, open: true, hide: { hide($0, f) }, missing: missing, addMissing: { m in addRequest = AddRequest(choice: .event, day: m.day, missing: m) })
                }
            }
            if let held = pack.held, held.at == .above { PackRow(folder: f.id, held: held) }
            if !f.isHealth {
                ForEach(Array(state.stepCards.enumerated()), id: \.element.id) { i, e in
                    stepCard(e).id(i == 0 ? AnyHashable(FolderSpot.Part.next) : AnyHashable("step-\(e.id)"))
                    if f.state == .kept, e.yours {
                        let billInfo = e.label == FolderBill.pay ? (state.groups.first(where: { $0.newest.id == e.id })?.owed ?? FolderBill.of(e)) : nil
                        let isSplit = billInfo?.isSplitShare == true
                        Pair {
                            if !isSplit, FolderReply.canReply(state, e) {
                                Button("Reply") { replying = e }.buttonStyle(MainButton()).accessibilityLabel("Reply: \(e.words)")
                            }
                            // A bill to pay is done once it is paid, so its card says so, as the main action.
                            if e.label == FolderBill.pay, let info = billInfo {
                                if info.unstatedShare || info.shareCurrencyMismatch {
                                    Button("Check who pays") { router.path.append(.bill(BillPlace(folder: f.id, step: e.id))) }.buttonStyle(OutlineButton())
                                } else if info.isSplitShare {
                                    let owner = BillTotals.shown(info.ownerShare, info.ownerPayableCurrency)
                                    Button("I paid \(owner)") { did(f, step: e) }.buttonStyle(MainButton()).accessibilityLabel("I paid \(owner): \(e.words)")
                                } else if !info.insurerPaysAll && !info.isRefundFlow {
                                    Button("I paid it") { did(f, step: e) }.buttonStyle(MainButton()).accessibilityLabel("I paid it: \(e.words)")
                                }
                            } else if e.label == FolderBill.pay {
                                Button("I paid it") { did(f, step: e) }.buttonStyle(MainButton()).accessibilityLabel("I paid it: \(e.words)")
                            } else {
                                Button(CoverPart.button(e)) { did(f, step: e) }.buttonStyle(OutlineButton()).accessibilityLabel("\(CoverPart.button(e)): \(e.words)")
                            }
                        }
                        if let turn = remind?.openTurn(e.id) {
                            Button("Later") { later(turn) }.buttonStyle(OutlineButton()).accessibilityLabel("Later, remind me tomorrow")
                        }
                    }
                }
            }
        }
        // It runs without a card as well: a return or a check-out can be the next to come. The page can come back long after it was left, with
        // the time of then. A new mail or a correction can bring the change forward while the page is open, and the clock can be a little
        // behind when the wait ends: then the time of the change is the same, and it waits again for the rest.
        .task(id: [cardNow, wakes]) {
            let wait = wakes.timeIntervalSince(desk.now())
            if wait > 0 { do { try await desk.wait(wait) } catch { return } }
            cardNow = desk.now()
        }
        .task(id: boardingKey(f)) {
            let key = boardingKey(f)
            guard !key.isEmpty else { return }
            let folderURL = FolderFiles.folder(app.store)
            let papers = state.papers
            paperLost = Set(papers.filter { p in p.file.map { !FileManager.default.fileExists(atPath: folderURL.appending(path: $0.name).path) } ?? true }.map(\.id))
            await TicketKept.read(papers, app.store, keep: { if f.kindName == Folder.tripKind { desk.work.boarding(f.id, $0) } }) { found in
                paperCodes = found
                if !Task.isCancelled { codesOf = key }
            }
        }
    }
    private var healthUndoBar: AnyView? {
        guard let back else { return nil }
        return AnyView(
            UndoBar(
                said: back.said,
                undo: back.undo.map { fn in { fn(); self.back = nil } },
                open: back.open.map { fn in { fn(); self.back = nil } },
                gone: { self.back = nil }
            )
        )
    }
    private func markMedicineEnded(_ f: Folder, _ e: FolderEntry, said: String) {
        let was = desk.work.markMedicineEnded(f, entryId: e.id)
        back = Back(said: said) { desk.work.restoreEndedMedicines(f, was) }
    }
    private func restoreMedicineEntry(_ f: Folder, _ e: FolderEntry) {
        let was = desk.work.restoreMedicine(f, entryId: e.id)
        back = Back(said: "Restored") { desk.work.restoreEndedMedicines(f, was) }
    }
    private func markCareStepBooked(_ f: Folder, _ e: FolderEntry) {
        let was = desk.work.markCareStepBooked(f, entryId: e.id)
        back = Back(said: HealthWords.booked) { desk.work.restoreBookedCareSteps(f, was) }
    }
    private func hideCareStep(_ f: Folder, _ e: FolderEntry) {
        let was = desk.work.hideCareStep(f, entryId: e.id)
        back = Back(said: HealthWords.hidden) { desk.work.restoreHiddenCareSteps(f, was) }
    }
    private func bookFollowUp(_ f: Folder, _ e: FolderEntry) {
        if let ref = state.given.first(where: { $0.kind == .person && $0.label == "referral" && !$0.gone && $0.mail == e.mail }) {
            findDoctorTarget = FindDoctorTarget(kind: ref.value)
        } else {
            let info = HealthOrders.parseCareStep(e)
            addRequest = AddRequest(choice: .event, day: Day(e.due) ?? Day(info.due))
        }
    }
    private func archiveEpisode(_ f: Folder, _ sourceId: Int) {
        let was = desk.work.archiveEpisode(f, sourceId: sourceId)
        back = Back(said: HealthWords.archived) { desk.work.restoreArchivedEpisodes(f, was) }
    }
    private func restoreEpisode(_ f: Folder, _ sourceId: Int) {
        let was = desk.work.restoreEpisode(f, sourceId: sourceId)
        back = Back(said: "Restored") { desk.work.restoreArchivedEpisodes(f, was) }
    }
    private func healthDestTitle(_ dest: HealthDest) -> String {
        switch dest {
        case .review: HealthWords.reviewFromPapers
        case .medicines: HealthWords.medicinesTitle
        case .conditions: HealthWords.conditionsAndFindings
        case .careTeam: HealthWords.careTeam
        case .documents: HealthWords.documents
        case .episode(let sourceId):
            isHealthLocked ? HealthWords.yourHealth : (HealthHub.allConfirmedEpisodes(state: state).first { $0.sourceId == sourceId }?.title ?? HealthWords.activeEpisode)
        case .pastEpisodes: HealthWords.pastEpisodes
        }
    }
    @ViewBuilder private func healthDestination(_ dest: HealthDest) -> some View {
        if let f = folder, f.isHealth, !isHealthLocked {
            let open = f.state == .kept
            let canSearch = app.caps.tools && Tools.named("web_search").map { app.settings.level($0) != .off } == true
            switch dest {
            case .review: healthReviewDestination(f, open: open)
            case .medicines: healthMedicinesDestination(f, open: open)
            case .conditions: healthConditionsDestination(f, open: open)
            case .careTeam: healthCareTeamDestination(f, open: open, canSearch: canSearch)
            case .documents: healthDocumentsDestination(f, open: open)
            case .episode(let sourceId): healthEpisodeDestination(f, sourceId: sourceId, open: open)
            case .pastEpisodes: healthPastEpisodesDestination(f, open: open)
            }
        } else if folder != nil, isHealthLocked {
            Ink.ground
        }
    }
    private func healthReviewDestination(_ f: Folder, open: Bool) -> some View {
        HealthReviewPage(
            folder: f,
            state: state,
            open: open,
            canExplain: { canExplain($0) },
            onOpenPaper: { read($0) },
            onExplain: { explainPaper(f, $0) },
            onAddSelected: { ids in
                let old = desk.work.keepWaitingBatch(f, entryIds: ids)
                if !old.isEmpty {
                    back = Back(said: HealthWords.addedCount(ids.count)) { Task { await desk.act(f) { await $0.undo(f, entries: old) } } }
                }
            },
            onSkip: { ids in
                let old = desk.work.skipWaitingBatch(f, entryIds: ids)
                if !old.isEmpty {
                    back = Back(said: HealthWords.skippedCount(old.count)) { Task { await desk.act(f) { await $0.undo(f, entries: old) } } }
                }
            },
            onEditMedicine: { reviewEditingMedicine = $0 },
            onChangeCategory: { entry, target in
                let old = desk.work.recategorizeHealthEntry(f, entryId: entry.id, to: target)
                if !old.isEmpty {
                    back = Back(said: HealthWords.categoryChanged) { Task { await desk.act(f) { await $0.undo(f, entries: old) } } }
                }
            },
            undoBar: healthUndoBar
        )
    }
    private func healthMedicinesDestination(_ f: Folder, open: Bool) -> some View {
        HealthMedicinesPage(
            folder: f,
            state: state,
            open: open,
            region: HealthRegion.current,
            trips: desk.work.away(f, state),
            onAdd: addMedicine,
            onEdit: { editingMedicine = MedicineSheetTarget(entry: $0) },
            onOrder: { orderingMedicine = $0 },
            onOrdered: { markMedicineOrdered(f, $0) },
            onCollected: { markMedicineCollected(f, $0) },
            onFinish: { markMedicineEnded(f, $0, said: HealthWords.finished) },
            onStop: { markMedicineEnded(f, $0, said: HealthWords.stopped) },
            onRemove: { takeOut($0, HealthWords.removedEntry) },
            onRestore: { restoreMedicineEntry(f, $0) },
            onPractice: { editingPractice = true },
            onLink: { linkingMedicine = $0 },
            undoBar: healthUndoBar
        )
    }
    private func healthConditionsDestination(_ f: Folder, open: Bool) -> some View {
        HealthConditionsPage(
            state: state,
            open: open,
            canExplain: { canExplain($0) },
            onTapDiagnosis: { selectedDiagnosis = $0 },
            onChangeCategory: { entry, target in
                let old = desk.work.recategorizeHealthEntry(f, entryId: entry.id, to: target)
                if !old.isEmpty {
                    back = Back(said: HealthWords.categoryChanged) { Task { await desk.act(f) { await $0.undo(f, entries: old) } } }
                }
            },
            onOpenPaper: { read($0) },
            onExplain: { explainPaper(f, $0) },
            onRemove: { takeOut($0, HealthWords.removedEntry) },
            undoBar: healthUndoBar
        )
    }
    private func healthCareTeamDestination(_ f: Folder, open: Bool, canSearch: Bool) -> some View {
        HealthCareTeamPage(
            folder: f,
            state: state,
            open: open,
            region: HealthRegion.current,
            canSearch: canSearch,
            notForMe: notSuggested.map(\.place),
            onPractice: { editingPractice = true },
            onDoctor: { doctorTarget = DoctorTarget(entry: $0) },
            onAddDoctor: { doctorTarget = DoctorTarget(entry: nil) },
            onNotRightNotice: { takeOut($0, "Taken out") },
            onRemindNotice: { e in _ = desk.word(f) { $0.remindOffer(f, e) } },
            onAddPerson: { addingPerson = true },
            onRole: { rolePerson = $0 },
            onFind: { kind in findDoctorTarget = FindDoctorTarget(kind: kind) },
            onMyDoctor: { e in
                let info = DoctorFind.decodeCandidate(e.plan ?? "")
                let kind = info.searched.isBlank ? HealthWords.kindKey(info.kind) : info.searched
                if let own = desk.work.ownOfKind(f, kind.isBlank ? "doctor" : kind) {
                    instead = Instead(entry: e, name: own.value)
                } else { myDoctor(e, replace: false) }
            },
            onBook: { bookingEntry = $0 },
            onNotForMe: { info in
                let p = DoctorFind.place(info)
                let undo = NotSuggestedStore(context: app.store.context).add(p)
                back = Back(said: NotForMe.note(p.name), undo: undo)
            },
            onSuggestAgain: { p in
                let undo = NotSuggestedStore(context: app.store.context).remove(p)
                back = Back(said: "\(NotForMe.suggestAgain): \(p.name)", undo: undo)
            },
            onSearchFurther: { any in
                if let spec = app.folders.doctorSpec(f.id) {
                    let next = DoctorDesk.Spec(kind: spec.kind, custom: spec.custom, town: spec.town, region: spec.region,
                        insurance: any ? "" : spec.insurance, languages: spec.languages, depth: min(spec.depth * 2, 20),
                        language: spec.language, nearHere: spec.nearHere)
                    app.folders.findDoctors(f, spec: next)
                }
            },
            onStopSearch: { app.folders.stopDoctors(f.id) },
            undoBar: healthUndoBar
        )
    }
    private func healthDocumentsDestination(_ f: Folder, open: Bool) -> some View {
        HealthDocumentsPage(
            papers: { Rows(of: f) { paperPart(f) } },
            mails: { mailsPart(open) },
            extra: {
                if !state.timeline.isEmpty {
                    let rowActs = acts(open)
                    part("Timeline") { FirstFew(all: state.timeline, first: max(5, noticed(state.timeline)), whole: true) { FolderTimeRow(state: state, entry: $0, acts: rowActs).plainRow().id(FolderSpot.Part.entry($0.id)) } }
                }
                if open, !state.waiting.isEmpty { part("Not sure about") { FirstFew(all: state.waiting) { waits(f, $0).plainRow() } } }
                checked(f).padding(.top, 12).plainRow().listRowSeparator(.hidden)
                if open, let remind, let leave { FolderSwitch(folder: f, remind: remind, leave: leave).padding(.top, 24).padding(.trailing, 8).plainRow().listRowSeparator(.hidden) }
            },
            undoBar: healthUndoBar
        )
    }
    private func healthEpisodeDestination(_ f: Folder, sourceId: Int, open: Bool) -> some View {
        HealthEpisodePage(
            sourceId: sourceId,
            folder: f,
            state: state,
            open: open,
            canExplain: { canExplain($0) },
            onOpenPaper: { read($0) },
            onExplain: { explainPaper(f, $0) },
            onEditMedicine: { editingMedicine = MedicineSheetTarget(entry: $0) },
            onFinishMedicine: { markMedicineEnded(f, $0, said: HealthWords.finished) },
            onMarkBooked: { markCareStepBooked(f, $0) },
            onBook: { bookFollowUp(f, $0) },
            onHideCareStep: { hideCareStep(f, $0) },
            onChangeCategory: { entry, target in
                let old = desk.work.recategorizeHealthEntry(f, entryId: entry.id, to: target)
                if !old.isEmpty {
                    back = Back(said: HealthWords.categoryChanged) { Task { await desk.act(f) { await $0.undo(f, entries: old) } } }
                }
            },
            onArchive: { archiveEpisode(f, sourceId) },
            onRestore: { restoreEpisode(f, sourceId) },
            undoBar: healthUndoBar
        )
    }
    private func healthPastEpisodesDestination(_ f: Folder, open: Bool) -> some View {
        HealthPastEpisodesPage(
            folder: f,
            state: state,
            open: open,
            onOpenEpisode: { router.path.append(.health(HealthPlace(folder: f.id, dest: .episode($0)))) },
            onRestore: { restoreEpisode(f, $0) },
            undoBar: healthUndoBar
        )
    }
    /// A new question about the folder, in the sheet over the page. Nothing is sent.
    private func ask(_ f: Folder) { asking.ask(app, router) }
    /// The box is there for a folder that a server can answer about. Nothing is hidden while the model list has not loaded.
    private func asks(_ f: Folder?) -> Bool {
        guard let f, f.state == .kept || f.state == .closed, !isHealthLocked else { return false }
        return app.list == nil || !app.model(.chat).isEmpty
    }
    private func canExplain(_ p: FolderMail) -> Bool {
        if app.list != nil, app.model(.chat).isEmpty { return false }
        if p.file?.kind.hasPrefix("image/") == true, (p.text.isBlank || !PhotoLook.usesWords(p.photoKind)), app.list != nil, !app.caps.vision { return false }
        return true
    }
    private func explainPaper(_ f: Folder, _ p: FolderMail) {
        let c = ChatModel(app)
        let patient = FolderState(f.mails, state.given).patient
        c.startExplain(title: HealthWords.explainTitle(FolderWords.subject(p)), folder: f.id, paper: p, patient: patient)
        router.path.append(.chat(c))
    }
    private func closed(_ f: Folder) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            Text(f.isPeople ? "This folder is closed. Nothing can be added." : "This folder is closed. No new mail comes in.").voice(.body).fixedSize(horizontal: false, vertical: true)
            Button("Open again") { desk.open(f) }.buttonStyle(OutlineButton())
        }
        .padding(14).frame(maxWidth: .infinity, alignment: .leading).card()
        .onAppear { AccessibilityNotification.Announcement(f.isPeople ? "This folder is closed. Nothing can be added." : "This folder is closed. No new mail comes in.").post() }
    }
    private func busy(_ b: FolderDesk.Busy) -> some View {
        HStack(alignment: .firstTextBaseline, spacing: 8) { Lamp(color: Ink.amber, pulse: true); Text(FolderWords.busy(b)).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true) }.accessibilityElement(children: .combine)
    }
    private func fault(_ f: Folder, _ b: FolderDesk.Busy) -> some View {
        let why = b.mail ? "\(b.fault) New mails may be missing here." : b.fault
        return VStack(alignment: .leading, spacing: 4) {
            Text(why).voice(.body).fixedSize(horizontal: false, vertical: true)
            Button("Try again") { desk.look(f.id, asked: true) }.buttonStyle(WordButton(color: Ink.text))
        }
        .padding(.horizontal, 14).padding(.vertical, 10).frame(maxWidth: .infinity, alignment: .leading).card(Ink.amber, fill: Ink.amberFill)
        .onAppear { AccessibilityNotification.Announcement(why).post() }
    }
    private func stepCard(_ e: FolderEntry) -> some View {
        let source = e.said ? nil : e
        return Button { source.map(read) } label: {
            VStack(alignment: .leading, spacing: 6) {
                Stencil(e.yours ? "Your turn" : "Their turn", e.yours ? Ink.text : Ink.soft).fixedSize(horizontal: false, vertical: true)
                Text(e.words).voice(.strong).fixedSize(horizontal: false, vertical: true)
                if let d = FolderCheck.date(e.due) { Text((d < Day(.now, .current) ? "It was due by " : "By ") + d.full).voice(.body).fixedSize(horizontal: false, vertical: true) }
            }
            .multilineTextAlignment(.leading).padding(14).frame(maxWidth: .infinity, alignment: .leading)
            .card(e.yours ? Ink.amber : Ink.edge, fill: e.yours ? Ink.amberFill : Ink.surface).contentShape(.rect)
        }
        .buttonStyle(.plain).disabled(source == nil).accessibilityElement(children: .combine).accessibilityHint(source.map(FolderWords.opens) ?? "")
    }
    /// When the mailboxes were looked at, and the way to do it now for who does not pull the page down.
    private func checked(_ f: Folder) -> some View {
        let old = f.state == .kept && f.checked.timeIntervalSince1970 > 0 && Date.now.timeIntervalSince(f.checked) > 86_400
        return VStack(alignment: .leading, spacing: 2) {
            Text(FolderWords.checked(f.checked)).voice(.small, old ? Ink.amberText : Ink.soft).fixedSize(horizontal: false, vertical: true)
            if f.state == .kept, desk.busy[f.id]?.runs != true { Button("Look now") { desk.look(f.id, asked: true) }.buttonStyle(WordButton(color: Ink.text)).frame(maxWidth: .infinity, alignment: .leading).accessibilityLabel("Look for new mails now") }
        }.padding(.trailing, 8)
    }

    /// The mail or entry a row's provenance names, so it stands once per mail on a screen.
    private func sourceKey(_ s: Stop) -> Int { s.entry.mail != 0 ? s.entry.mail : -s.entry.id }
    /// The days under the stop they are in: free days say so, a hop day starts with its way. Before the trip two days show, during it today,
    /// after it none; the rest is a tap away.
    @ViewBuilder private func planDays(_ trip: FolderTrip?, _ p: (frame: TripFrame, plan: TripPlan, phase: TripPhase), _ acts: TripActs, _ stops: [PlannedStop]) -> some View {
        let all = p.plan.sections.flatMap { s in s.days.map { (section: s, day: $0) } }, today = tripToday, towns = towns(p.plan), loose = Set(stops.map(\.day)).subtracting(all.map(\.day.day)).sorted()
        // The way of a hop day comes first, but a planned day is in the order of its times.
        let rows = { (d: TripPlanDay) in trip?.days.first { $0.day == d.day }.map { day in stops.contains { $0.day == d.day } ? day.rows : hopFirst(day, d.hop).rows } ?? [] }
        let range: Range<Int> = {
            if allDays { return 0..<all.count }
            switch p.phase.name {
            case TripPhase.during: let i = all.firstIndex { $0.day.day >= today } ?? 0; return i..<min(i + 1, all.count)
            case TripPhase.after: return 0..<0
            default: return 0..<min(2, all.count)
            }
        }()
        let flags: [Int: [Bool]] = {
            var seen = Set<Int>(), out: [Int: [Bool]] = [:]
            for (i, x) in all.enumerated() where range.contains(i) {
                out[i] = rows(x.day).map { r in seen.insert(sourceKey(r.stop)).inserted }
            }
            return out
        }()
        if range.lowerBound > 0 { more(range.lowerBound == 1 ? "Show the other day" : "Show the other \(range.lowerBound) days") }
        ForEach(Array(all.enumerated()).filter { range.contains($0.offset) }, id: \.offset) { i, x in
            if i == range.lowerBound || all[i - 1].section.stop.key != x.section.stop.key {
                Text(x.section.title).voice(.title).fixedSize(horizontal: false, vertical: true).padding(.top, 24).accessibilityAddTraits(.isHeader).plainRow().listRowSeparator(.hidden)
            }
            dayPart(x.day.day, rows(x.day), trip, stops, towns[x.day.day] ?? "", acts, flags[i] ?? [])
        }
        if range.upperBound < all.count {
            let n = all.count - range.upperBound
            more(p.phase.name == TripPhase.after ? "Show the days" : n == 1 ? "Show the other day" : "Show the other \(n) days")
        }
        // The person can have planned a day that the trip does not have any more. It must not be lost.
        if !loose.isEmpty {
            Text("Outside the days of the trip").voice(.title).fixedSize(horizontal: false, vertical: true).padding(.top, 24).accessibilityAddTraits(.isHeader).plainRow().listRowSeparator(.hidden)
            ForEach(loose, id: \.self) { dayPart($0, [], trip, stops, "", acts, []) }
        }
        if let trip, acts.calendar, p.phase.name != TripPhase.after { calendarButton(acts, trip) }
    }
    /// The way of a hop day comes first, under the town it arrives in.
    private func hopFirst(_ d: TripDay, _ hop: Int?) -> TripDay {
        guard let hop else { return d }
        return TripDay(day: d.day, rows: d.rows.filter { $0.stop.entry.id == hop } + d.rows.filter { $0.stop.entry.id != hop })
    }
    private func more(_ title: String) -> some View { Button(title) { allDays = true }.buttonStyle(OutlineButton()).padding(.top, 16).padding(.trailing, 8).plainRow().listRowSeparator(.hidden) }
    @ViewBuilder private func calendarButton(_ acts: TripActs, _ trip: FolderTrip) -> some View {
        let label = type.isAccessibilitySize ? "Add to calendar" : "Add the trip to your calendar"
        Button(label) { acts.add(trip.days.flatMap(\.rows).filter { !$0.ends }.map(\.stop)) }.buttonStyle(OutlineButton()).padding(.top, 8).padding(.trailing, 8).plainRow().listRowSeparator(.hidden)
    }

    @ViewBuilder private func days(_ trip: FolderTrip?, _ acts: TripActs, _ stops: [PlannedStop]) -> some View {
        let had = trip?.days ?? [], planned = Set(stops.map(\.day)), today = tripToday
        let days = (had + planned.subtracting(had.map(\.day)).map { TripDay(day: $0, rows: []) }).sorted { $0.day < $1.day }
        let current = trip.flatMap { t in let n = t.current(.now); return n < had.count ? had[n].day : nil }
        let from = days.firstIndex { d in current.map { d.day >= $0 } ?? false || d.day >= today && planned.contains(d.day) } ?? 0
        if from > 0, !allDays { Button(from == 1 ? "Show the day before" : "Show the \(from) days before") { allDays = true }.buttonStyle(OutlineButton()).padding(.top, 16).padding(.trailing, 8).plainRow().listRowSeparator(.hidden) }
        let visible = Array(days.enumerated()).dropFirst(allDays ? 0 : from)
        let flags: [Int: [Bool]] = {
            var seen = Set<Int>(), out: [Int: [Bool]] = [:]
            for (off, d) in visible { out[off] = d.rows.map { r in seen.insert(sourceKey(r.stop)).inserted } }
            return out
        }()
        ForEach(visible, id: \.offset) { off, d in
            dayPart(d.day, d.rows, trip, stops, "", acts, flags[off] ?? [])
        }
        if let trip, acts.calendar, !trip.over(tripNow(.now) ?? .now) { calendarButton(acts, trip) }
    }

    @ViewBuilder private func asked(_ acts: FolderActs) -> some View {
        if !state.asks.isEmpty {
            part("You decide") { ForEach(state.asks) { e in FolderAskRow(state: state, same: folder?.told.movedSame ?? [:], entry: e, acts: acts) { takeOut(e, "Left as it was") }.plainRow() } }
        }
    }
    @ViewBuilder private func news(_ acts: FolderActs) -> some View {
        let n = state.news(since ?? nil)
        if !n.none {
            part("Since you last looked", at: .news) {
                FirstFew(all: n.entries) { e in
                    if e.kind == .number || e.kind == .person { FolderNumberRow(state: state, entry: e, acts: acts).plainRow() } else { FolderTimeRow(state: state, entry: e, acts: acts, before: true).plainRow() }
                }
                FirstFew(all: n.mails) { m in mail(m, false).plainRow() }
                if n.waiting > 0 { Text(n.waiting == 1 ? "1 new mail waits under Not sure about." : "\(n.waiting) new mails wait under Not sure about.").voice(.body).padding(.vertical, 8).plainRow() }
            }
        }
    }

    // MARK: Mails

    @ViewBuilder private func conversation(_ t: Conversation, _ menu: Bool, shortDates: Bool = false, mailLine: ((FolderMail) -> String)? = nil, locked: String? = nil) -> some View {
        let ids = t.mails.map(\.id), fresh = FolderState.fresh(t.mails, since ?? nil).count
        if picking {
            HStack(spacing: 8) {
                PickTick(on: !ids.isEmpty && ids.allSatisfy({ picked.contains($0) })) { togglePick(ids) }
                Button { togglePick(ids) } label: { ConversationRow(conversation: t, shortDates: shortDates, mailLine: mailLine, locked: locked, mails: folder?.mails ?? [], fresh: fresh) }.buttonStyle(.plain)
            }
        } else {
            FolderLine(menu: menu ? "More for the conversation \(locked ?? t.subject)" : nil, more: { row = .conversation(t); asks = true }) {
                Button { read(t.latest) } label: { ConversationRow(conversation: t, shortDates: shortDates, mailLine: mailLine, locked: locked, mails: folder?.mails ?? [], fresh: fresh) }.buttonStyle(.plain).accessibilityHint("Opens this conversation")
            }
        }
    }
    @ViewBuilder private func mail(_ m: FolderMail, _ menu: Bool) -> some View {
        if picking {
            HStack(spacing: 8) {
                PickTick(on: picked.contains(m.id)) { togglePick([m.id]) }
                Button { togglePick([m.id]) } label: { MailLines(mail: m, mails: folder?.mails ?? []).frame(minHeight: 48).contentShape(.rect) }.buttonStyle(.plain).accessibilityElement(children: .combine)
            }
        } else {
            FolderLine(menu: menu ? "More for this mail: \(MailLines.called(m, folder?.mails ?? []))" : nil, more: { row = .mail(m); asks = true }) {
                Button { read(m) } label: { MailLines(mail: m, mails: folder?.mails ?? []).frame(minHeight: 48).contentShape(.rect) }.buttonStyle(.plain).accessibilityElement(children: .combine).accessibilityHint("Opens this mail")
            }
        }
    }
    /// The question of a mail that holds a booking of another trip to a place of this one.
    private func other(_ m: FolderMail) -> String? { if case .other(let q)? = m.why { q } else { nil } }
    private func waits(_ f: Folder, _ m: FolderMail) -> some View {
        let called = MailLines.called(m, f.mails)
        return VStack(alignment: .leading, spacing: 8) {
            Button { read(m) } label: { MailLines(mail: m, why: FolderWords.why(m), mails: f.mails).frame(minHeight: 48).contentShape(.rect) }.buttonStyle(.plain).accessibilityElement(children: .combine).accessibilityHint("Opens this mail")
            Pair {
                Button("Not this") { notThis(m) }.buttonStyle(OutlineButton()).accessibilityLabel("Not this: \(called)")
                Button("Belongs here") { _ = desk.word(f) { $0.decide(f, m.id, belongs: true) } }.buttonStyle(OutlineButton()).accessibilityLabel("Belongs here: \(called)")
            }
            .padding(.trailing, 8)
            // Another trip to the same place: the folder for it starts from the question's place and days.
            if let question = other(m) {
                Button("Start a folder for it") {
                    app.folders.start = FolderStart(about: TripSearch.startLine(question))
                    router.path.append(.newFolder)
                }.buttonStyle(OutlineButton()).accessibilityLabel("Start a folder for it: \(called)").padding(.trailing, 8)
            }
            Button("Move to another folder") { startMove(mails: [m]) }.buttonStyle(OutlineButton()).frame(maxWidth: .infinity).accessibilityLabel("Move to another folder: \(called)")
                .padding(.trailing, 8).padding(.bottom, 8)
        }
    }
}

/// The copy of a mail, at the sentence of an entry. Its links are words here and lead nowhere.
struct FolderMailPage: View {
    let place: FolderPlace
    @Environment(AppModel.self) private var app
    @Environment(\.dismiss) private var dismiss
    private struct Cut { var before: [String] = [], line = AttributedString(), after: [String] = [], found = true }
    @State private var mail: FolderMail?
    @State private var cut = Cut()
    @State private var laid = false
    private static let mark = "sentence"

    private var noWords: Bool { let k = mail?.photoKind ?? ""; return (mail?.isPaper ?? false) && !PhotoLook.usesWords(k) }
    var body: some View {
        ScrollViewReader { reader in
            ScrollView {
                if let mail {
                    VStack(alignment: .leading, spacing: 16) {
                        if mail.isPaper, let f = mail.file, f.kind.hasPrefix("image/"), let pic = UIImage(contentsOfFile: FolderFiles.url(app.store, f).path) {
                            Image(uiImage: pic).resizable().scaledToFit().frame(maxWidth: .infinity).clipShape(.rect(cornerRadius: 10))
                                .accessibilityLabel(noMailWords(mail) ? (mail.shows.isBlank ? "Picture" : mail.shows) : FolderWords.subject(mail))
                        }
                        head(mail)
                        if let saved = app.store.folder(place.folder)?.told.savedExplains["\(place.mail)"], !saved.isBlank {
                            VStack(alignment: .leading, spacing: 6) {
                                Stencil(HealthWords.explainSavedSummary, Ink.soft)
                                    .accessibilityAddTraits(.isHeader)
                                MarkdownView(text: saved)
                            }
                            .padding(14)
                            .frame(maxWidth: .infinity, alignment: .leading)
                            .card(Ink.edge)
                        }
                        if mail.reader != .poor, !noMailWords(mail) { Rule(); if mail.isPaper { text } else { look(mail) } }
                    }.padding(16).frame(maxWidth: .infinity, alignment: .leading)
                }
            }
            // The place is there once its row is laid out.
            .onChange(of: laid) { if laid, !place.quote.isEmpty, cut.found { reader.scrollTo(Self.mark, anchor: UnitPoint(x: 0, y: 0.25)) } }
        }
        .grounded().navigationTitle(mail?.isPaper == true ? PhotoLook.pageName(mail?.photoKind ?? "") : "Mail").toolbarTitleDisplayMode(.inline)
        .onAppear(perform: load)
    }
    private func noMailWords(_ m: FolderMail) -> Bool { m.isPaper && !PhotoLook.usesWords(m.photoKind) }
    private func head(_ m: FolderMail) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(FolderWords.subject(m)).voice(.title).accessibilityAddTraits(.isHeader)
            if m.isPaper {
                Text(PaperWords.from(m)).voice(.strong)
                if noMailWords(m) || FolderWords.notLookedAt(m) {
                    // The picture shows itself; its sentence is above and there are no words that the phone read.
                } else if m.reader == .poor {
                    Text("The iPhone could not read this picture well, so its words are not shown. Nothing was made from it.").voice(.body).padding(.top, 4)
                    Button("Take it again") { app.folders.replacing = m.id; app.folders.shoot = place.folder; dismiss() }.buttonStyle(MainButton()).padding(.top, 4)
                } else {
                    if let line = m.reader?.line { Text(line).voice(.small, Ink.soft) }
                    Text("The words that were read in it. Those of a photo can be wrong.").voice(.small, Ink.soft)
                }
            } else {
                Text(FolderWords.from(m)).voice(.strong)
                Text(MailCard.breakable(m.sender)).voice(.small, Ink.soft)
            }
            if !m.isPaper { Text(FolderWords.day(m.at)).voice(.small, Ink.soft) }
            if m.place == .waits { Text(FolderWords.why(m)).voice(.small, Ink.amberText) }
            if !cut.found { Text(FolderWords.missing(m, place.quote)).voice(.body, Ink.amberText).padding(.top, 8) }
        }
    }
    private func look(_ m: FolderMail) -> some View {
        MailLookView(mail: m, entries: FolderPapers.counted(app.store.folder(place.folder)?.mails ?? [], app.store.folder(place.folder)?.entries ?? []).filter { $0.mail == m.id }, quote: place.quote) { mark in
            let c = Self.cut(m.text, mark)
            VStack(alignment: .leading, spacing: 12) { words(c.before); if !c.line.characters.isEmpty { Text(c.line).voice(.body) }; words(c.after) }.textSelection(.enabled)
        }
    }
    private var text: some View {
        VStack(alignment: .leading, spacing: 12) {
            words(cut.before)
            if !cut.line.characters.isEmpty { Text(cut.line).voice(.body).id(Self.mark).onGeometryChange(for: Bool.self) { $0.size.height > 0 } action: { laid = $0 } }
            words(cut.after)
        }
        .textSelection(.enabled)
    }
    private func words(_ l: [String]) -> some View { ForEach(Array(l.enumerated()), id: \.offset) { Text($0.element).voice(.body) } }

    private func load() {
        guard let f = app.store.folder(place.folder), let row = f.mails.first(where: { $0.id == place.mail }) else { return }
        let m = row.isPaper ? FolderPapers.speaker(row, f.mails) : row
        cut = FolderWords.notLookedAt(m) ? Cut(before: ["Not looked at yet."]) : Self.cut(m.text, place.quote)
        mail = m
    }
    /// The text in three parts, so that the page can go to the one in the middle: the lines of the sentence, with the sentence marked.
    private static func cut(_ text: String, _ quote: String) -> Cut {
        if text.isBlank { return Cut(before: ["This mail has no text."]) }
        guard !quote.isEmpty else { return Cut(before: LongText.lines(text, 2_000)) }
        guard let at = FolderCheck.find(text, quote) else { return Cut(before: LongText.lines(text, 2_000), found: false) }
        let whole = text as NSString, lines = whole.lineRange(for: at)
        func part(_ from: Int, _ to: Int) -> String { whole.substring(with: NSRange(location: from, length: to - from)) }
        var mark = AttributedString(part(at.location, at.upperBound))
        mark.backgroundColor = Ink.amberFill; mark.inlinePresentationIntent = .stronglyEmphasized
        let line = AttributedString(part(lines.location, at.location)) + mark + AttributedString(part(at.upperBound, lines.upperBound).trimmingCharacters(in: .newlines))
        return Cut(before: LongText.lines(part(0, lines.location), 2_000), line: line, after: LongText.lines(part(lines.upperBound, whole.length), 2_000))
    }
}
