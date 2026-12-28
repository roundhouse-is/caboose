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
                    primaryButton: item["primaryButton"]?.text ?? "",
                    page: item["page"].map { ActionPage(quote: $0["quote"]?.text ?? "", text: $0["text"]?.text ?? "") }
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
                    snoozedUntil: day(c["snoozedUntil"]?.text),
                    health: c["health"]?.text ?? "",
                    rank: c["rank"]?.text.flatMap(MorningRank.init) ?? .day,
                    thing: c["thing"]?.text ?? ""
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
                #expect(g.body == eg["body"]?.text, Comment(rawValue: mc["id"]?.text ?? ""))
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

    @Test func aThingOfTheMorningSaysWhoWhatAndWhere() throws {
        let w = try #require(try vectors("actions")["morningWords"])
        func all(_ key: String) throws -> [JSON] { try #require(w[key]?.items) }
        for c in try all("news") {
            #expect(MorningWords.news(c["who"]?.text, since: c["since"]?.text, folder: c["folder"]?.text ?? "", ready: c["ready"]?.flag ?? false, looked: c["unlooked"]?.flag != true) == c["line"]?.text)
        }
        for c in try all("placed") { #expect(MorningWords.placed(c["words"]?.text ?? "", c["where"]?.text ?? "") == c["line"]?.text) }
        for c in try all("orders") { #expect(MorningWords.order(c["title"]?.text ?? "", c["folder"]?.text ?? "") == c["line"]?.text) }
        for c in try all("letters") { #expect(MorningWords.letter(c["words"]?.text ?? "", c["sender"]?.text ?? "") == c["line"]?.text) }
        for c in try all("bills") { #expect(MorningWords.bill(c["payee"]?.text) == c["line"]?.text) }
    }

    /// One notice about two things stays the folder's own. Beside another notice, each of its things has a line.
    @Test func aNoticeAboutSeveralThingsHasALineForEach() {
        let day = Day("2026-12-18")!, at = Moment(day, 9 * 60).date(zone)
        func item(_ id: String, _ lines: [MorningBell.Line]) -> MorningBell.SourceItem {
            MorningBell.wrap(Planned(id: id, at: at, content: UNMutableNotificationContent()), lines: lines, zone: zone)
        }
        let garden = item("folder:1", [.init(label: "Send the form · Garden"), .init(label: "Ask Kestrel Laptops for news", rank: .ask, thing: "silence"), .init(label: "Ask Kestrel Laptops for news", rank: .ask, thing: "silence")])
        #expect(MorningBell.gather([garden], named: true, zone: zone).map(\.id) == ["folder:1"])
        let both = MorningBell.gather([garden, item("shoprow:1", [.init(label: "A gift", rank: .offer)])], named: true, zone: zone)
        #expect(both.map(\.id) == [MorningBell.name(day)])
        #expect(both.first?.content.title == "3 things for you")
        #expect(both.first?.content.body == "• Send the form · Garden\n• Ask Kestrel Laptops for news\n• A gift")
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
        try await until { cm.approval != nil }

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

        // The same words for the same day on one letter in a folder and in a chat are one row, and Done ends both. Red while there were two.
        let same = f.entries[0].words, other = Entry(order: 2, role: .assistant, kind: .letter, text: "")
        other.letter = LetterNote(letter: Letter(sender: "Elm Homes", items: [LetterItem(kind: .todo, words: same, value: today.iso, quote: "Please sign.")]), words: try store.keep(FileText(pages: ["Elm Homes, case 48213377. Please sign."]).data, as: "txt"))
        var paper = FolderMail(); paper.id = 1; paper.place = .inside; paper.paper = .camera; paper.subject = "Letter"; paper.at = .now
        f.mails = f.mails.filter { $0.id != 1 } + [paper]
        other.chat = chat; store.context.insert(other); f.name = "New folder"; f.given = "Margaret"
        try store.context.save()
        func rows(_ text: String) -> [ActionRow] {
            f.mails = f.mails.map { var m = $0; if m.id == 1 { m.text = text }; return m }
            return desk.board(store: store, folders: app.folders, timetable: router.timetable, chats: [], today: today, zone: zone).rows.filter { $0.title == same }
        }
        #expect(rows("Elm Homes, case 48213378. Please sign.").count == 2, "another letter")
        let one = rows("Elm Homes, case 48213377. Please sign.")
        let both = try #require(one.first)
        #expect(one.count == 1 && both.kind == .folderStep && both.fromText == "Margaret")
        let undoBoth = try #require(desk.done(both, store: store, folders: app.folders, today: today))
        #expect(other.letter?.doneOn != nil && FolderState(f.mails, f.entries).next?.yours != true)
        undoBoth()
        #expect(other.letter?.doneOn == nil && FolderState(f.mails, f.entries).next?.yours == true)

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

    @Test func aStepSaysHowItIsClosed() throws {
        let cases = try #require(vectors("actions")["stepButtons"]?.items)
        #expect(!cases.isEmpty)
        for c in cases {
            let e = FolderEntry(id: 1, kind: try #require(FolderEntry.Kind(rawValue: c["kind"]?.text ?? "")), label: c["label"]?.text ?? "", words: "", quote: "", mail: 1, at: .now)
            #expect(CoverPart.button(e) == c["button"]?.text, "\(c["id"]?.text ?? "")")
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

    /// A gift comes in the morning it appears and once more three days before its day, and not every day between.
    @Test func giftNoticeDoesNotRepeatDaily() async throws {
        let kept = KeptNotices(), prev = Notices.center
        Notices.center = kept
        defer { Notices.center = prev }
        let app = AppModel(store: try Store.temporary(), defaults: UserDefaults(suiteName: "gift-notice-\(UUID().uuidString)")!)
        app.settings.servers = [ModelServer(url: "http://127.0.0.1:1", name: "Example AI")]
        let router = Router(app)
        router.takeWishes()
        await RunBell.plan([], keep: [])
        app.settings.shopGifts = true
        app.settings.giftCalendars = ["cal1"]
        app.shop.giftEvents = [
            GiftDays.Event(calendar: "cal1", id: "e1", title: "Mia's birthday", day: "2020-01-16", yearly: true, allDay: true),
            GiftDays.Event(calendar: "cal1", id: "e2", title: "Tom's birthday", day: "2020-01-16", yearly: true, allDay: true),
        ]
        defer { withExtendedLifetime(router) {} }
        let zone = TimeZone.current
        let first = try #require(Day("2027-01-02")), next = try #require(Day("2027-01-03"))
        let giftDay = try #require(Day("2027-01-16")), again = giftDay.plus(days: -3)
        func date(_ d: Day, _ h: Int) -> Date { Moment(d, h * 60).date(zone) }
        var delivered: [UNNotificationRequest] = []
        func plan(_ d: Day, _ h: Int) async {
            let now = date(d, h)
            let waiting = await kept.pending() ?? []
            let due = waiting.filter { r in
                guard let t = r.trigger as? UNCalendarNotificationTrigger, let at = Calendar.current.date(from: t.dateComponents) else { return false }
                return at <= now
            }
            delivered += due
            kept.drop(pending: due.map(\.identifier))
            await PlannedNotices.fit(now: now)
        }

        // Ten runs in the day the rows appear and once at night.
        for h in 0..<10 { await plan(first, h) }
        await plan(first, 23)
        let mornings = delivered.filter { $0.identifier == MorningBell.name(first) }
        #expect(delivered.count == 1 && mornings.count == 1)
        #expect(mornings.first?.content.title == "2 things for you")
        #expect(mornings.first?.content.body.contains("Mia's birthday") == true)
        #expect(mornings.first?.content.body.contains("Tom's birthday") == true)

        // The next day with nothing new brings no notice for the gifts.
        await plan(next, 8)
        await plan(next, 23)
        #expect(delivered.count == 1)
        #expect(!delivered.contains { $0.identifier == MorningBell.name(next) })
        let waiting = await kept.pending() ?? []
        #expect(waiting.map(\.identifier) == [MorningBell.name(again)])

        // Three days before a gift's day there is one more, and no day after it repeats.
        await plan(again, 8)
        await plan(again, 10)
        #expect(delivered.map(\.identifier) == [MorningBell.name(first), MorningBell.name(again)])
        #expect(delivered.last?.content.title == "2 things for you")
        #expect(delivered.last?.content.body.contains("Mia's birthday") == true)
        #expect(delivered.last?.content.body.contains("Tom's birthday") == true)
        for offset in 1...3 { await plan(again.plus(days: offset), 10) }
        #expect(delivered.count == 2)
        #expect((await kept.pending() ?? []).isEmpty)
    }

    private func planAhead(_ kept: KeptNotices, to day: Day, hour: Int, zone: TimeZone, delivered: inout [UNNotificationRequest]) async {
        let now = Moment(day, hour * 60).date(zone)
        let waiting = await kept.pending() ?? []
        let due = waiting.filter { r in
            guard let t = r.trigger as? UNCalendarNotificationTrigger, let at = Calendar.current.date(from: t.dateComponents) else { return false }
            return at <= now
        }
        delivered += due
        kept.drop(pending: due.map(\.identifier))
        await PlannedNotices.fit(now: now)
    }

    private func giftApp(_ events: [GiftDays.Event], on: Bool = true) async throws -> (AppModel, Router) {
        let app = AppModel(store: try Store.temporary(), defaults: UserDefaults(suiteName: "gift-notice-\(UUID().uuidString)")!)
        app.settings.servers = [ModelServer(url: "http://127.0.0.1:1", name: "Example AI")]
        let router = Router(app)
        router.takeWishes()
        await RunBell.plan([], keep: [])
        app.settings.shopGifts = on
        app.settings.giftCalendars = ["cal1"]
        app.shop.giftEvents = events
        return (app, router)
    }

    private var miaBirthday: GiftDays.Event {
        GiftDays.Event(calendar: "cal1", id: "e1", title: "Mia's birthday", day: "2020-01-16", yearly: true, allDay: true)
    }

    private func nearBirthday(days: Int = 10) -> GiftDays.Event {
        let day = Day(Date.now, TimeZone.current).plus(days: days)
        return GiftDays.Event(calendar: "cal1", id: "e1", title: "Mia's birthday", day: day.iso, yearly: true, allDay: true)
    }

    private func giftTarget(_ event: GiftDays.Event) -> GiftTarget {
        GiftTarget(occasion: GiftWord.birthday, title: event.title, day: event.day, eventKey: GiftDays.key(event), person: "")
    }

    private func liveGiftApp(_ events: [GiftDays.Event]) async throws -> (AppModel, Router) {
        let (app, router) = try await giftApp(events)
        let shopping = app.shop.openOrCreateShopping()
        app.store.context.insert(ShopGift(folderId: shopping.id, occasion: GiftWord.christmas, title: GiftDays.endTitle, day: "",
            eventKey: GiftDays.endKey, person: "", state: GiftWord.stop))
        try app.store.context.save()
        return (app, router)
    }

    private func settled(_ kept: KeptNotices, until passes: ([UNNotificationRequest]) -> Bool) async -> [UNNotificationRequest] {
        var now = await kept.pending() ?? []
        for _ in 0..<1000 where !passes(now) {
            await Task.yield()
            now = await kept.pending() ?? []
        }
        return now
    }

    /// Planning at 10:00 on the first day of the row still gives the first morning, the next day, once.
    @Test func lateFirstMorningPlanningIsNotLost() async throws {
        let kept = KeptNotices(), prev = Notices.center
        Notices.center = kept
        defer { Notices.center = prev }
        let (_, router) = try await giftApp([miaBirthday])
        defer { withExtendedLifetime(router) {} }
        let zone = TimeZone.current
        let first = try #require(Day("2027-01-02")), next = try #require(Day("2027-01-03")), again = try #require(Day("2027-01-13"))
        var delivered: [UNNotificationRequest] = []
        await planAhead(kept, to: first, hour: 10, zone: zone, delivered: &delivered)
        #expect(delivered.isEmpty)
        await planAhead(kept, to: next, hour: 9, zone: zone, delivered: &delivered)
        #expect(delivered.count == 1)
        #expect(delivered.first?.content.title.contains("Mia's birthday") == true)
        await planAhead(kept, to: next, hour: 10, zone: zone, delivered: &delivered)
        await planAhead(kept, to: next.plus(days: 1), hour: 10, zone: zone, delivered: &delivered)
        #expect(delivered.count == 1)
        let waiting = await kept.pending() ?? []
        #expect(waiting.count == 1 && waiting.allSatisfy { $0.identifier.hasSuffix(again.iso) })
    }

    /// Turning reminders on two days before the gift still gives the next morning once, and not the gift's day too.
    @Test func giftTurnedOnLateGetsNextMorningOnce() async throws {
        let kept = KeptNotices(), prev = Notices.center
        Notices.center = kept
        defer { Notices.center = prev }
        let (app, router) = try await giftApp([miaBirthday], on: false)
        defer { withExtendedLifetime(router) {} }
        let zone = TimeZone.current
        let first = try #require(Day("2027-01-02")), late = try #require(Day("2027-01-14"))
        let next = try #require(Day("2027-01-15")), gift = try #require(Day("2027-01-16"))
        var delivered: [UNNotificationRequest] = []
        await planAhead(kept, to: first, hour: 10, zone: zone, delivered: &delivered)
        #expect(delivered.isEmpty)
        app.settings.shopGifts = true
        await planAhead(kept, to: late, hour: 10, zone: zone, delivered: &delivered)
        await planAhead(kept, to: next, hour: 9, zone: zone, delivered: &delivered)
        #expect(delivered.count == 1)
        #expect(delivered.first?.content.title.contains("Mia's birthday") == true)
        await planAhead(kept, to: next, hour: 10, zone: zone, delivered: &delivered)
        await planAhead(kept, to: gift, hour: 9, zone: zone, delivered: &delivered)
        await planAhead(kept, to: gift, hour: 10, zone: zone, delivered: &delivered)
        #expect(delivered.count == 1)
        #expect((await kept.pending() ?? []).isEmpty)
    }

    /// No gift this year takes back the notice of a single gift, and its undo plans it again.
    @Test func aSkippedSingleGiftTakesItsNoticeBack() async throws {
        let kept = KeptNotices(), prev = Notices.center
        Notices.center = kept
        defer { Notices.center = prev }
        let event = nearBirthday()
        let (app, router) = try await liveGiftApp([event])
        defer { withExtendedLifetime(router) {} }
        await PlannedNotices.fit()
        let before = await kept.pending() ?? []
        #expect(before.count == 2 && before.allSatisfy { $0.identifier.hasPrefix("shoprow:shop:gift:") })
        let stored = app.defaults.dictionary(forKey: ShopDesk.giftFirstKey) as? [String: String] ?? [:]
        #expect(!stored.isEmpty)
        let undo = try #require(app.shop.skipGift(giftTarget(event)))
        let gone = await settled(kept) { $0.allSatisfy { !$0.identifier.hasPrefix("shoprow:shop:gift:") } }
        #expect(gone.isEmpty)
        let forgotten = app.defaults.dictionary(forKey: ShopDesk.giftFirstKey) as? [String: String] ?? [:]
        #expect(forgotten.isEmpty)
        undo()
        let back = await settled(kept) { $0.contains { $0.identifier.hasPrefix("shoprow:shop:gift:") } }
        #expect(back.count == 2)
    }

    /// Stopping an occasion for good takes its notice back, and Remind me again plans it again.
    @Test func aStoppedGiftTakesItsNoticeBack() async throws {
        let kept = KeptNotices(), prev = Notices.center
        Notices.center = kept
        defer { Notices.center = prev }
        let event = nearBirthday()
        let (app, router) = try await liveGiftApp([event])
        defer { withExtendedLifetime(router) {} }
        await PlannedNotices.fit()
        #expect((await kept.pending() ?? []).count == 2)
        #expect(!((app.defaults.dictionary(forKey: ShopDesk.giftFirstKey) as? [String: String]) ?? [:]).isEmpty)
        let undo = try #require(app.shop.stopGift(giftTarget(event)))
        let gone = await settled(kept) { $0.allSatisfy { !$0.identifier.hasPrefix("shoprow:shop:gift:") } }
        #expect(gone.isEmpty)
        #expect(((app.defaults.dictionary(forKey: ShopDesk.giftFirstKey) as? [String: String]) ?? [:]).isEmpty)
        undo()
        let back = await settled(kept) { $0.contains { $0.identifier.hasPrefix("shoprow:shop:gift:") } }
        #expect(back.count == 2)
    }

    /// Reading the gift calendar again plans its notices, and an empty read takes them back.
    @Test func refreshingGiftEventsPlansAgain() async throws {
        let kept = KeptNotices(), prev = Notices.center
        Notices.center = kept
        defer { Notices.center = prev }
        let event = nearBirthday()
        let (app, router) = try await liveGiftApp([])
        defer { withExtendedLifetime(router) {} }
        ShopDebug.giftEventsSeed = [event]
        defer { ShopDebug.giftEventsSeed = nil }
        await app.shop.refreshGiftEvents()
        let withGift = await settled(kept) { $0.contains { $0.identifier.hasPrefix("shoprow:shop:gift:") } }
        #expect(withGift.count == 2)
        #expect(!((app.defaults.dictionary(forKey: ShopDesk.giftFirstKey) as? [String: String]) ?? [:]).isEmpty)
        ShopDebug.giftEventsSeed = []
        await app.shop.refreshGiftEvents()
        let gone = await settled(kept) { $0.isEmpty }
        #expect(gone.isEmpty)
        #expect(((app.defaults.dictionary(forKey: ShopDesk.giftFirstKey) as? [String: String]) ?? [:]).isEmpty)
    }

    /// Pending gift notices stay when a start has not read the gift calendar yet.
    @Test func giftNoticesStayWhileGiftEventsAreUnread() async throws {
        let kept = KeptNotices(), prev = Notices.center
        Notices.center = kept
        defer { Notices.center = prev }
        let (_, first) = try await giftApp([miaBirthday])
        defer { withExtendedLifetime(first) {} }
        let zone = TimeZone.current
        let firstDay = try #require(Day("2027-01-02")), later = try #require(Day("2027-01-01"))
        await PlannedNotices.fit(now: Moment(firstDay, 0).date(zone))
        #expect((await kept.pending() ?? []).count == 2)
        let app = AppModel(store: try Store.temporary(), defaults: UserDefaults(suiteName: "gift-unread-\(UUID().uuidString)")!)
        app.settings.servers = [ModelServer(url: "http://127.0.0.1:1", name: "Example AI")]
        let router = Router(app)
        router.takeWishes()
        defer { withExtendedLifetime(router) {} }
        app.settings.shopGifts = true
        app.settings.giftCalendars = ["cal1"]
        await PlannedNotices.fit(now: Moment(later, 12 * 60).date(zone))
        let waiting = await kept.pending() ?? []
        #expect(waiting.count == 2 && waiting.allSatisfy { $0.identifier.hasPrefix("shoprow:shop:gift:") })
    }

    /// Turning gifts off and on again gives the next morning when the first was never given.
    @Test func firstGiftMorningIsForgottenWhenGiftsAreTurnedOff() async throws {
        let kept = KeptNotices(), prev = Notices.center
        Notices.center = kept
        defer { Notices.center = prev }
        let (app, router) = try await giftApp([miaBirthday])
        defer { withExtendedLifetime(router) {} }
        let zone = TimeZone.current
        let jan14 = try #require(Day("2027-01-14")), jan15 = try #require(Day("2027-01-15")), jan16 = try #require(Day("2027-01-16"))
        await PlannedNotices.fit(now: Moment(jan14, 10 * 60).date(zone))
        let before = await kept.pending() ?? []
        #expect(before.contains { $0.identifier.hasPrefix("shoprow:shop:gift:") && $0.identifier.hasSuffix(jan15.iso) })
        app.settings.shopGifts = false
        await PlannedNotices.fit(now: Moment(jan14, 20 * 60).date(zone))
        #expect((await kept.pending() ?? []).isEmpty)
        app.settings.shopGifts = true
        await PlannedNotices.fit(now: Moment(jan15, 10 * 60).date(zone))
        let after = await kept.pending() ?? []
        #expect(after.contains { $0.identifier.hasPrefix("shoprow:shop:gift:") && $0.identifier.hasSuffix(jan16.iso) })
    }

    /// A letter step on the gift's morning gathers it into one notice and takes back the single gift's own notice.
    @Test func aGiftGatheredLaterWithALetterTakesBackItsOwnNotice() async throws {
        let kept = KeptNotices(), prev = Notices.center
        Notices.center = kept
        defer { Notices.center = prev }
        let (app, router) = try await giftApp([miaBirthday])
        defer { withExtendedLifetime(router) {} }
        let zone = TimeZone.current, first = try #require(Day("2027-01-02"))
        var delivered: [UNNotificationRequest] = []
        await planAhead(kept, to: first, hour: 0, zone: zone, delivered: &delivered)
        let before = await kept.pending() ?? []
        #expect(before.count == 2 && before.allSatisfy { $0.identifier.hasPrefix("shoprow:") })

        let chat = Chat(title: "Letter", system: "")
        app.store.context.insert(chat)
        let entry = Entry(order: 0, role: .assistant, kind: .letter, text: "")
        entry.chat = chat
        var note = LetterNote(letter: Letter(sender: "Office", date: "2026-12-31", country: "DE", says: "Send the form",
            items: [LetterItem(kind: .todo, words: "Send the form", value: "2027-01-09", quote: "Please send it.")]))
        note.reminders = [LetterTime(id: 1, at: "2027-01-02T09:00", items: [0])]
        entry.letter = note
        app.store.context.insert(entry)
        try app.store.context.save()

        await planAhead(kept, to: first, hour: 0, zone: zone, delivered: &delivered)
        let waiting = await kept.pending() ?? []
        #expect(waiting.first { $0.identifier == MorningBell.name(first) }?.content.body == "• Send the form, by Sat 9 Jan · Office\n• A gift: Mia's birthday, Sat 16 Jan")
        #expect(!waiting.contains { $0.identifier.hasPrefix("shoprow:") && $0.identifier.hasSuffix(first.iso) })
        #expect(waiting.count == 2)
    }

    /// iOS starts the app without a screen. The morning notice of a letter and a birthday still names both.
    @Test func aStartByIOSKeepsTheBirthdayInTheMorningNotice() async throws {
        let kept = KeptNotices(), prev = Notices.center, event = nearBirthday()
        Notices.center = kept
        ShopDebug.giftEventsSeed = [event]
        defer { Notices.center = prev; ShopDebug.giftEventsSeed = nil }
        let (first, router) = try await giftApp([event])
        defer { withExtendedLifetime(router) {} }
        let day = Day(Date.now, TimeZone.current).plus(days: 7)
        let chat = Chat(title: "Letter", system: "")
        first.store.context.insert(chat)
        let entry = Entry(order: 0, role: .assistant, kind: .letter, text: "")
        entry.chat = chat
        var note = LetterNote(letter: Letter(sender: "Office", date: Day(Date.now, TimeZone.current).iso, country: "DE", says: "Send the form",
            items: [LetterItem(kind: .todo, words: "Send the form", value: day.plus(days: 7).iso, quote: "Please send it.")]))
        note.reminders = [LetterTime(id: 1, at: "\(day.iso)T09:00", items: [0])]
        entry.letter = note
        first.store.context.insert(entry)
        try first.store.context.save()
        func morning() async -> String? { await (kept.pending() ?? []).first { $0.identifier == MorningBell.name(day) }.map { "\($0.content.title) \($0.content.body)" } }
        await PlannedNotices.fit()
        let open = await morning() ?? "none"
        #expect(open.contains("Mia's birthday"), "the open app gathers both: \(open)")

        let app = AppModel(store: first.store, defaults: UserDefaults(suiteName: "gift-start-\(UUID().uuidString)")!)
        app.settings.servers = [ModelServer(url: "http://127.0.0.1:1", name: "Example AI")]
        app.settings.shopGifts = true
        app.settings.giftCalendars = ["cal1"]
        let second = Router(app)
        second.takeWishes()
        defer { withExtendedLifetime(second) {} }
        #expect(!app.shop.giftEventsRead)
        await second.timetable.serve()
        await PlannedNotices.fit()
        let started = await morning() ?? "none"
        #expect(started.contains("Mia's birthday"), "\(started)")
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
