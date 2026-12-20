import Foundation
import Testing
import UserNotifications
@testable import Caboose

@MainActor struct ActionsTests {
    private let zone = TimeZone(identifier: "UTC")!

    private func int64(_ j: JSON?) -> Int64 {
        if let n = j?.count { return Int64(n) }
        if let d = j?.double { return Int64(d) }
        return 0
    }

    private func day(_ s: String?) -> Day? {
        guard let s, !s.isEmpty else { return nil }
        return Day(s)
    }

    private func minute(_ s: String?) -> Int? {
        guard let s, !s.isEmpty else { return nil }
        let p = s.split(separator: ":")
        guard p.count == 2, let h = Int(p[0]), let m = Int(p[1]) else { return nil }
        return h * 60 + m
    }

    @Test func boardCasesMatchSharedVectors() throws {
        let doc = try vectors("actions")
        let today = try #require(day(doc["today"]?.text))
        let cases = try #require(doc["boardCases"]?.items)

        for bc in cases {
            let caseId = bc["id"]?.text ?? ""
            let rawItems = bc["items"]?.items ?? []
            let inputs: [ActionInput] = rawItems.compactMap { item in
                guard let id = item["id"]?.text,
                      let kindRaw = item["kind"]?.text,
                      let kind = ActionKind(rawValue: kindRaw),
                      let title = item["title"]?.text else { return nil }
                return ActionInput(
                    id: id,
                    kind: kind,
                    title: title,
                    fromKind: item["fromKind"]?.text ?? "",
                    fromName: item["fromName"]?.text ?? "",
                    at: int64(item["at"]),
                    dueDay: day(item["dueDay"]?.text),
                    dueMinute: minute(item["dueTime"]?.text),
                    folderId: item["folderId"]?.text ?? "",
                    folderName: item["folderName"]?.text ?? "",
                    snoozedUntil: day(item["snoozedUntil"]?.text),
                    excluded: item["excluded"]?.flag ?? false,
                    primaryButton: item["primaryButton"]?.text ?? ""
                )
            }
            let board = ActionRules.build(inputs, today: today)
            let expect = try #require(bc["expect"])
            #expect(board.count == expect["count"]?.count, Comment(rawValue: "count mismatch in \(caseId)"))
            #expect(board.overdueCount == expect["overdueCount"]?.count, Comment(rawValue: "overdueCount mismatch in \(caseId)"))

            let expectedGroups = expect["groups"]?.items?.compactMap(\.text) ?? []
            #expect(board.sections.map(\.group.rawValue) == expectedGroups, Comment(rawValue: "groups mismatch in \(caseId)"))

            let expectedOrder = expect["order"]?.items?.compactMap(\.text) ?? []
            #expect(board.rows.map(\.id) == expectedOrder, Comment(rawValue: "order mismatch in \(caseId)"))

            let byId = Dictionary(uniqueKeysWithValues: board.rows.map { ($0.id, $0) })
            if let whenFields = expect["when"]?.fields {
                for f in whenFields {
                    #expect(byId[f.key]?.whenText == f.value.text, Comment(rawValue: "whenText mismatch for \(f.key) in \(caseId)"))
                }
            }
            let expectedOverdue = Set(expect["overdueIds"]?.items?.compactMap(\.text) ?? [])
            #expect(Set(board.rows.filter(\.overdue).map(\.id)) == expectedOverdue, Comment(rawValue: "overdueIds mismatch in \(caseId)"))
        }
    }

    @Test func morningNoticeAndWidgetVectorsMatch() throws {
        let doc = try vectors("actions")
        let today = try #require(day(doc["today"]?.text))
        let morningCases = try #require(doc["morningNotices"]?.items)

        for mc in morningCases {
            let candidates: [MorningCandidate] = (mc["candidates"]?.items ?? []).compactMap { c in
                guard let id = c["id"]?.text,
                      let label = c["label"]?.text,
                      let atRaw = c["at"]?.text,
                      let at = Moment(String(atRaw.prefix(16))) else { return nil }
                return MorningCandidate(
                    id: id,
                    label: label,
                    at: at,
                    overdue: c["overdue"]?.flag ?? false,
                    ownTime: c["ownTime"]?.flag ?? false,
                    done: c["done"]?.flag ?? false,
                    snoozedUntil: day(c["snoozedUntil"]?.text)
                )
            }
            let plan = MorningNotice.plan(candidates, today: today)
            let expect = try #require(mc["expect"])
            if case .null? = expect["gathered"] {
                #expect(plan.gathered == nil)
            } else if let eg = expect["gathered"] {
                let g = try #require(plan.gathered)
                #expect(g.title == eg["title"]?.text)
                #expect(g.count == eg["count"]?.count)
                #expect(g.lockedTitle == eg["lockedTitle"]?.text)
                #expect(g.lockedBody == eg["lockedBody"]?.text)
                for inc in eg["includes"]?.items?.compactMap(\.text) ?? [] {
                    #expect(g.body.contains(inc))
                }
                for exc in eg["excludes"]?.items?.compactMap(\.text) ?? [] {
                    #expect(!g.body.contains(exc))
                }
            }
            let expectedSeparate = expect["separateIds"]?.items?.compactMap(\.text) ?? []
            #expect(plan.separate.map(\.id) == expectedSeparate)
        }

        for wc in doc["widgetCases"]?.items ?? [] {
            let count = wc["count"]?.count ?? 0
            let overdue = wc["overdue"]?.count ?? 0
            #expect(ActionRules.widgetLine(count: count, overdue: overdue) == wc["line"]?.text)
            #expect(TurnBadge.line(count: count, overdue: overdue) == wc["line"]?.text)
        }

        let approvalButtons = doc["buttons"]?["approval"]
        let forbidden = approvalButtons?["forbidden"]?.items?.compactMap(\.text) ?? []
        #expect(forbidden.contains("Allow all"))
        #expect(!ActionRules.menuFor(.approval).contains("Allow all"))
    }

    @Test func followupRowsNameTheAskWaitAndButton() throws {
        let doc = try vectors("actions")
        let today = try #require(day(doc["today"]?.text))
        let follow = try #require(doc["followup"])
        for c in follow["titles"]?.items ?? [] {
            #expect(FolderRemind.askTitle(c["who"]?.text) == c["title"]?.text)
        }
        for c in follow["lines"]?.items ?? [] {
            #expect(FolderRemind.newsLine(quiet: c["quiet"]?.text ?? "", folder: c["folder"]?.text ?? "") == c["line"]?.text)
        }
        #expect(FolderRemind.mailButton(ready: true) == follow["ready"]?.text)
        #expect(FolderRemind.mailButton(ready: false) == follow["notReady"]?.text)
        for c in follow["mailTitles"]?.items ?? [] {
            #expect(FolderRemind.mailAskTitle(c["title"]?.text ?? "", titleToday: c["titleToday"]?.flag ?? false) == c["want"]?.text)
        }
        for bc in doc["followupCases"]?.items ?? [] {
            let caseId = bc["id"]?.text ?? ""
            let inputs: [ActionInput] = (bc["items"]?.items ?? []).compactMap { item in
                guard let id = item["id"]?.text, let kind = ActionKind(rawValue: item["kind"]?.text ?? ""), let title = item["title"]?.text else { return nil }
                return ActionInput(
                    id: id, kind: kind, title: title,
                    fromKind: item["fromKind"]?.text ?? "", fromName: item["fromName"]?.text ?? "",
                    at: int64(item["at"]), dueDay: day(item["dueDay"]?.text), dueMinute: minute(item["dueTime"]?.text),
                    folderId: item["folderId"]?.text ?? "", folderName: item["folderName"]?.text ?? "",
                    snoozedUntil: day(item["snoozedUntil"]?.text), excluded: item["excluded"]?.flag ?? false,
                    primaryButton: item["primaryButton"]?.text ?? ""
                )
            }
            let board = ActionRules.build(inputs, today: today), expect = try #require(bc["expect"])
            let byId = Dictionary(uniqueKeysWithValues: board.rows.map { ($0.id, $0) })
            #expect(board.rows.map(\.id) == (expect["order"]?.items?.compactMap(\.text) ?? []), Comment(rawValue: "order mismatch in \(caseId)"))
            for f in expect["titles"]?.fields ?? [] { #expect(byId[f.key]?.title == f.value.text, Comment(rawValue: "title mismatch for \(f.key) in \(caseId)")) }
            for f in expect["details"]?.fields ?? [] { #expect(byId[f.key]?.detail == f.value.text, Comment(rawValue: "detail mismatch for \(f.key) in \(caseId)")) }
            for f in expect["from"]?.fields ?? [] { #expect(byId[f.key]?.fromText == f.value.text, Comment(rawValue: "from mismatch for \(f.key) in \(caseId)")) }
            for f in expect["buttons"]?.fields ?? [] { #expect(byId[f.key]?.button == f.value.text, Comment(rawValue: "button mismatch for \(f.key) in \(caseId)")) }
            for f in expect["spoken"]?.fields ?? [] { #expect(byId[f.key].map(ActionRules.rowSpoken) == f.value.text, Comment(rawValue: "spoken mismatch for \(f.key) in \(caseId)")) }
        }
    }

    @Test func pointerMutationsChangeOriginalSourcesAndSyncBadgeAndWidget() async throws {
        let store = try Store.temporary()
        let defaults = UserDefaults(suiteName: "actions-\(UUID().uuidString)")!
        let badgeDefaults = UserDefaults(suiteName: "badge-\(UUID().uuidString)")!
        let notices = KeptNotices()
        let previousCenter = Notices.center
        Notices.center = notices
        defer { Notices.center = previousCenter }

        let app = AppModel(store: store, defaults: defaults, secrets: Secrets(saved: false))
        let router = Router(app)
        let desk = ActionsDesk(laterStore: LaterStore(defaults: badgeDefaults))
        let today = Day("2026-12-17")!

        let f = Folder(name: "Flat on Elm Street", at: .now)
        f.state = .kept
        f.entries = [
            FolderEntry(
                id: f.numbered(),
                kind: .step,
                words: "E-sign the flat contract",
                yours: true,
                due: today.iso,
                quote: "Please sign.",
                mail: 1,
                at: .now,
                fix: .mine,
                fixed: .now
            ),
        ]
        store.context.insert(f)

        let chat = Chat(title: "Letters & Bills", system: "")
        store.context.insert(chat)

        let letter = Letter(
            sender: "Elm Water",
            date: "2026-12-01",
            country: "DE",
            says: "Water bill due",
            items: [
                LetterItem(kind: .todo, words: "Pay water bill", value: today.plus(days: -1).iso, quote: "Pay by 16 Dec"),
            ]
        )
        let letterEntry = Entry(order: 0, role: .assistant, kind: .letter, text: "")
        letterEntry.letter = LetterNote(letter: letter)
        letterEntry.chat = chat
        store.context.insert(letterEntry)

        var bill = Bill(kind: .pay)
        bill.payee = Bill.Field("Nordic Power", .printed)
        bill.amount = Bill.Field("64.20", .sum)
        bill.due = Bill.Field(today.iso, .printed)
        let billEntry = Entry(order: 1, role: .assistant, kind: .bill, text: "")
        billEntry.bill = bill
        billEntry.chat = chat
        store.context.insert(billEntry)
        try store.context.save()

        let cm = ChatModel(app)
        let gateTask = Task {
            await cm.ask(Approval(step: Step(id: "s1", tool: "email_send", arguments: "{}"), summary: "Send mail to Kestrel?"))
        }
        await Task.yield()

        let b1 = desk.board(store: store, folders: app.folders, timetable: router.timetable, chats: [cm], today: today, zone: zone)
        #expect(b1.count == 4)
        #expect(b1.overdueCount == 1)
        desk.sync(board: b1)
        #expect(notices.badge == 4)

        let badgeDefaultsOnly = UserDefaults(suiteName: "badge-only-\(UUID().uuidString)")!
        TurnBadge.save(.init(count: b1.count, overdue: b1.overdueCount), to: badgeDefaultsOnly)
        let loaded = TurnBadge.load(from: badgeDefaultsOnly)
        #expect(loaded == TurnBadge.State(count: 4, overdue: 1))
        for rawVal in badgeDefaultsOnly.dictionaryRepresentation().values {
            let s = String(describing: rawVal)
            #expect(!s.contains("Elm Water"))
            #expect(!s.contains("Kestrel"))
        }

        // Resolve live approval with Always -> persists to app.settings.levels and removes row.
        let gateRow = try #require(b1.rows.first { $0.kind == ActionKind.approval })
        #expect(desk.resolveGate(gateRow, answer: .always, chats: [cm]))
        #expect(!desk.resolveGate(gateRow, answer: .once, chats: [cm]))
        let gateAnswer = await gateTask.value
        #expect(gateAnswer == .always)
        #expect(app.settings.levels["email_send"] == .auto)

        // Done on folder step mutates the original Folder and undo reverts it.
        let folderRow = try #require(b1.rows.first { $0.kind == ActionKind.folderStep })
        let undoFolder = try #require(desk.done(folderRow, store: store, folders: app.folders, today: today))
        #expect(FolderState(f.mails, f.entries).next?.yours != true)
        undoFolder()
        #expect(FolderState(f.mails, f.entries).next?.yours == true)

        // Later on letter step snoozes until tomorrow, removing it from today's board, and undo restores it.
        let letterRow = try #require(b1.rows.first { $0.kind == ActionKind.letterStep })
        let undoLater = try #require(desk.later(letterRow, store: store, folders: app.folders, today: today))
        let bAfterLater = desk.board(store: store, folders: app.folders, timetable: router.timetable, chats: [], today: today, zone: zone)
        #expect(!bAfterLater.rows.contains { $0.id == letterRow.id })
        undoLater()

        // Done on letter step mutates the original Entry.letter and undo reverts it.
        let undoLetter = try #require(desk.done(letterRow, store: store, folders: app.folders, today: today))
        #expect(letterEntry.letter?.doneOn != nil)
        undoLetter()
        #expect(letterEntry.letter?.doneOn == nil)

        // Done on bill sets paid != nil on original Entry.bill and undo clears it.
        let billRow = try #require(b1.rows.first { $0.kind == ActionKind.bill })
        let undoBill = try #require(desk.done(billRow, store: store, folders: app.folders, today: today))
        #expect(billEntry.bill?.paid != nil)
        undoBill()
        #expect(billEntry.bill?.paid == nil)
    }

    @Test func morningBellGathersSameDayMorningAndPreservesLockedPlaceholders() {
        let day = Day("2026-12-18")!
        let tMorning = Moment(day, 9 * 60).date(zone)
        let tEvening = Moment(day, 18 * 60).date(zone)

        let c1 = UNMutableNotificationContent(); c1.title = "Elm Power"
        let c2 = UNMutableNotificationContent(); c2.title = "Rent"
        let c3 = UNMutableNotificationContent(); c3.title = "Dentist"
        let items = [
            MorningBell.wrap(Planned(id: "bill:1", at: tMorning, content: c1), label: "Pay Elm Power", overdue: true, zone: zone),
            MorningBell.wrap(Planned(id: "folder:1", at: tMorning, content: c2), label: "Send signed addendum", overdue: false, zone: zone),
            MorningBell.wrap(Planned(id: "letter:1", at: tEvening, content: c3), label: "Clinic appointment", overdue: false, zone: zone),
        ]

        let open = MorningBell.gather(items, named: true, zone: zone)
        #expect(open.count == 2)
        let gathered = open.first { $0.id == MorningBell.name(day) }
        #expect(gathered?.content.title == "2 things for you")
        #expect(gathered?.content.body.contains("Pay Elm Power, overdue") == true)
        #expect(gathered?.content.body.contains("Send signed addendum") == true)
        #expect(open.contains { $0.id == "letter:1" })

        let locked = MorningBell.gather(items, named: false, zone: zone)
        let gatheredLocked = locked.first { $0.id == MorningBell.name(day) }
        #expect(gatheredLocked?.content.title == MorningNotice.lockedTitle)
        #expect(gatheredLocked?.content.body == MorningNotice.lockedBody)
    }

    @Test func displayWhenDropsRepeatedDayUnderHeader() {
        func row(_ group: ActionGroup, _ whenText: String, kind: ActionKind = .folderStep) -> ActionRow {
            ActionRow(
                id: "r1",
                kind: kind,
                group: group,
                title: "Item",
                whenText: whenText,
                fromText: "Folder Test",
                overdue: group == .overdue,
                button: "Done",
                menu: [],
                input: ActionInput(id: "r1", kind: kind, title: "Item", fromKind: "Folder", fromName: "Test", at: 1)
            )
        }

        #expect(ActionRules.displayWhen(row(.today, "Today"), grouped: true) == "")
        #expect(ActionRules.displayWhen(row(.today, "Today 09:00"), grouped: true) == "09:00")
        #expect(ActionRules.displayWhen(row(.tomorrow, "Tomorrow"), grouped: true) == "")
        #expect(ActionRules.displayWhen(row(.tomorrow, "Tomorrow 14:30"), grouped: true) == "14:30")
        #expect(ActionRules.displayWhen(row(.later, "By Tue 22 Dec"), grouped: true) == "By Tue 22 Dec")
        #expect(ActionRules.displayWhen(row(.overdue, "Was due Tue 15 Dec"), grouped: true) == "Was due Tue 15 Dec")
        #expect(ActionRules.displayWhen(row(.ok, "Run at 07:30", kind: .run), grouped: true) == "Run at 07:30")
        #expect(ActionRules.displayWhen(row(.noday, "You decide", kind: .folderDecide), grouped: true) == "You decide")

        #expect(ActionRules.displayWhen(row(.today, "Today"), grouped: false) == "Today")
        #expect(ActionRules.displayWhen(row(.today, "Today 09:00"), grouped: false) == "Today 09:00")
        #expect(ActionRules.displayWhen(row(.tomorrow, "Tomorrow"), grouped: false) == "Tomorrow")
    }

    @Test func shopBoardCasesButtonsAndLockedMatchSharedVectors() throws {
        let doc = try vectors("actions")
        let today = try #require(day(doc["today"]?.text))
        let cases = try #require(doc["shopBoardCases"]?.items)

        for bc in cases {
            let caseId = bc["id"]?.text ?? ""
            let inputs: [ActionInput] = (bc["items"]?.items ?? []).compactMap { item in
                guard let id = item["id"]?.text,
                      let kindRaw = item["kind"]?.text,
                      let kind = ActionKind(rawValue: kindRaw),
                      let title = item["title"]?.text else { return nil }
                return ActionInput(
                    id: id,
                    kind: kind,
                    title: title,
                    fromKind: item["fromKind"]?.text ?? "",
                    fromName: item["fromName"]?.text ?? "",
                    at: int64(item["at"]),
                    dueDay: day(item["dueDay"]?.text),
                    dueMinute: minute(item["dueTime"]?.text)
                )
            }
            let board = ActionRules.build(inputs, today: today)
            let expect = try #require(bc["expect"])
            #expect(board.count == expect["count"]?.count, Comment(rawValue: "count mismatch in \(caseId)"))
            #expect(board.overdueCount == expect["overdueCount"]?.count, Comment(rawValue: "overdueCount mismatch in \(caseId)"))
            #expect(board.sections.map(\.group.rawValue) == (expect["groups"]?.items?.compactMap(\.text) ?? []), Comment(rawValue: "groups mismatch in \(caseId)"))
            #expect(board.rows.map(\.id) == (expect["order"]?.items?.compactMap(\.text) ?? []), Comment(rawValue: "order mismatch in \(caseId)"))

            let byId = Dictionary(uniqueKeysWithValues: board.rows.map { ($0.id, $0) })
            if let whenFields = expect["when"]?.fields {
                for f in whenFields {
                    #expect(byId[f.key]?.whenText == f.value.text, Comment(rawValue: "whenText mismatch for \(f.key) in \(caseId)"))
                }
            }
            #expect(Set(board.rows.filter(\.overdue).map(\.id)) == Set(expect["overdueIds"]?.items?.compactMap(\.text) ?? []))
        }

        if let buttons = doc["shopButtons"]?.fields {
            for f in buttons {
                let kind = try #require(ActionKind(rawValue: f.key))
                #expect(ActionRules.defaultButton(kind) == f.value["primary"]?.text)
                #expect(ActionRules.menuFor(kind) == (f.value["menu"]?.items?.compactMap(\.text) ?? []))
            }
        }
        if let locked = doc["shopLocked"]?.fields {
            for f in locked {
                let kind = try #require(ActionKind(rawValue: f.key))
                #expect(ActionRules.lockedText(kind) == f.value.text)
            }
        }
    }

    @Test func shopTurnCasesButtonsAndLockedMatchSharedVectors() throws {
        let doc = try vectors("actions")
        let today = try #require(day(doc["today"]?.text))
        let cases = try #require(doc["shopTurnCases"]?.items)
        for bc in cases {
            let caseId = bc["id"]?.text ?? ""
            let inputs: [ActionInput] = (bc["items"]?.items ?? []).compactMap { item in
                guard let id = item["id"]?.text,
                      let kindRaw = item["kind"]?.text,
                      let kind = ActionKind(rawValue: kindRaw),
                      let title = item["title"]?.text else { return nil }
                return ActionInput(
                    id: id, kind: kind, title: title,
                    fromKind: item["fromKind"]?.text ?? "",
                    fromName: item["fromName"]?.text ?? "",
                    at: int64(item["at"]),
                    dueDay: day(item["dueDay"]?.text),
                    dueMinute: minute(item["dueTime"]?.text)
                )
            }
            let board = ActionRules.build(inputs, today: today)
            let expect = try #require(bc["expect"])
            #expect(board.count == expect["count"]?.count, Comment(rawValue: "count mismatch in \(caseId)"))
            #expect(board.overdueCount == expect["overdueCount"]?.count, Comment(rawValue: "overdueCount mismatch in \(caseId)"))
            #expect(board.sections.map(\.group.rawValue) == (expect["groups"]?.items?.compactMap(\.text) ?? []), Comment(rawValue: "groups mismatch in \(caseId)"))
            #expect(board.rows.map(\.id) == (expect["order"]?.items?.compactMap(\.text) ?? []), Comment(rawValue: "order mismatch in \(caseId)"))
            let byId = Dictionary(uniqueKeysWithValues: board.rows.map { ($0.id, $0) })
            if let whenFields = expect["when"]?.fields {
                for f in whenFields {
                    #expect(byId[f.key]?.whenText == f.value.text, Comment(rawValue: "whenText mismatch for \(f.key) in \(caseId)"))
                }
            }
            #expect(Set(board.rows.filter(\.overdue).map(\.id)) == Set(expect["overdueIds"]?.items?.compactMap(\.text) ?? []))
        }
        if let buttons = doc["shopTurnButtons"]?.fields {
            for f in buttons {
                let kind = try #require(ActionKind(rawValue: f.key))
                #expect(ActionRules.defaultButton(kind) == f.value["primary"]?.text, Comment(rawValue: "primary \(f.key)"))
                #expect(ActionRules.menuFor(kind) == (f.value["menu"]?.items?.compactMap(\.text) ?? []), Comment(rawValue: "menu \(f.key)"))
                if let second = f.value["second"]?.text {
                    #expect(ActionRules.secondButton(kind) == second, Comment(rawValue: "second \(f.key)"))
                }
            }
        }
        if let locked = doc["shopTurnLocked"]?.fields {
            for f in locked {
                let kind = try #require(ActionKind(rawValue: f.key))
                #expect(ActionRules.lockedText(kind) == f.value.text, Comment(rawValue: "locked \(f.key)"))
            }
        }
    }

    @Test func noticesAreAskedAtTheFirstDueItem() {
        #expect(!NoticeAsk.due(actions: 0, folder: false, timetable: false))
        #expect(NoticeAsk.due(actions: 1, folder: false, timetable: false))
        #expect(NoticeAsk.due(actions: 0, folder: true, timetable: false))
        #expect(NoticeAsk.due(actions: 0, folder: false, timetable: true))
    }

    @Test func turnCountsMatchesSingleCountDefinition() {
        let today = Day("2026-12-18")!
        let mixed = ActionRules.build([
            ActionInput(id: "r1", kind: .run, title: "Run", fromKind: "Timetable", fromName: "", at: 1, dueMinute: 450),
            ActionInput(id: "b1", kind: .bill, title: "Elm Power", fromKind: "Bill", fromName: "Elm Power", at: 2, dueDay: today.plus(days: -2)),
            ActionInput(id: "f1", kind: .folderStep, title: "E-sign", fromKind: "Folder", fromName: "Flat", at: 3, dueDay: today),
            ActionInput(id: "l1", kind: .letterStep, title: "Confirm", fromKind: "Letter", fromName: "Office", at: 4, dueDay: today.plus(days: 1)),
            ActionInput(id: "b2", kind: .bill, title: "Streamly", fromKind: "Bill", fromName: "Streamly", at: 5, dueDay: today.plus(days: 5)),
            ActionInput(id: "d1", kind: .folderDecide, title: "Check", fromKind: "Folder", fromName: "Flat", at: 6),
        ], today: today)
        let mc = ActionRules.turnCounts(mixed, limit: 3)
        #expect(mixed.rows.count == 6)
        #expect(mc.count == 3)
        #expect(mc.overdue == 1)
        #expect(mc.headerText == "3 for today, 1 overdue")
        #expect(mc.seeAllText == "See all")
        #expect(mc.timetableCount == 3)
        #expect(ActionRules.turnLine(count: mc.count, overdue: mc.overdue) == "Your turn: 3 for today, 1 overdue")

        let dueOnly = ActionRules.build([
            ActionInput(id: "t1", kind: .folderStep, title: "C", fromKind: "Folder", fromName: "F", at: 1, dueDay: today),
            ActionInput(id: "t2", kind: .bill, title: "D", fromKind: "Bill", fromName: "B", at: 2, dueDay: today),
        ], today: today)
        let dc = ActionRules.turnCounts(dueOnly, limit: 3)
        #expect(dc.headerText == "2 for today")
        #expect(ActionRules.turnLine(count: dc.count, overdue: dc.overdue) == "Your turn: 2 for today")

        let futureOnly = ActionRules.build([
            ActionInput(id: "f1", kind: .folderStep, title: "A", fromKind: "Folder", fromName: "F", at: 1, dueDay: today.plus(days: 1)),
            ActionInput(id: "f2", kind: .folderStep, title: "B", fromKind: "Folder", fromName: "F", at: 2, dueDay: today.plus(days: 2)),
            ActionInput(id: "f3", kind: .folderStep, title: "C", fromKind: "Folder", fromName: "F", at: 3, dueDay: today.plus(days: 3)),
            ActionInput(id: "f4", kind: .folderDecide, title: "D", fromKind: "Folder", fromName: "F", at: 4),
        ], today: today)
        let fc = ActionRules.turnCounts(futureOnly, limit: 3)
        #expect(futureOnly.rows.count == 4)
        #expect(fc.count == 0)
        #expect(fc.overdue == 0)
        #expect(fc.headerText == nil)
        #expect(fc.seeAllText == "See all")
        #expect(fc.timetableCount == 0)
    }
}
