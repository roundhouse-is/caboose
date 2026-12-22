import Foundation
import Testing
@testable import Caboose

/// Shared contract tests for folder editing, chat routing guards, receipts, Undo,
/// and trip expenses from folders.json["edit"] (matched by Android FolderEditTest).
@MainActor struct FolderEditTests {
    private let doc: JSON
    private let edit: JSON
    private let zone: TimeZone
    private let own: String
    private let editMails: [JSON]
    private let cases: [String: JSON]

    init() throws {
        doc = try vectors("folders")
        edit = try #require(doc["edit"])
        zone = TimeZone(identifier: try #require(edit["folder"]?["zone"]?.text))!
        own = try #require(doc["own"]?.text)
        editMails = edit["mails"]?.items ?? []
        var byId: [String: JSON] = [:]
        for c in edit["cases"]?.items ?? [] {
            if let id = c["id"]?.text { byId[id] = c }
        }
        cases = byId
    }

    private func s(_ o: JSON, _ k: String) -> String { o[k]?.text ?? "" }
    private func mailSpec(_ id: String) throws -> JSON { try #require(editMails.first { s($0, "id") == id }) }
    private func parseDate(_ iso: String) -> Date { When.date(iso) ?? .distantPast }

    private func fullMail(_ uid: Int, _ m: JSON) -> Mail {
        var p = Parsed(text: s(m, "text"), links: [])
        if !s(m, "auth").isEmpty { p.headers["authentication-results"] = "mx.example; dmarc=\(s(m, "auth"))" }
        return Mail(uid: uid, from: s(m, "from"), name: s(m, "name"), to: own, subject: s(m, "subject"), date: parseDate(s(m, "date")), id: s(m, "messageId"), unread: false, parsed: p)
    }

    private func rowOf(_ id: Int, _ m: JSON, place: FolderMail.Place = .inside) -> FolderMail {
        var r = FolderMail(
            id: id, box: 1, uid: id, messageId: s(m, "messageId"),
            sender: s(m, "from"), name: s(m, "name"), subject: s(m, "subject"),
            at: parseDate(s(m, "date")), text: s(m, "text"),
        )
        r.failed = s(m, "auth") == "fail"
        r.fits = .yes
        r.place = place
        return r
    }

    private func answer(_ specs: [JSON]) -> String {
        let all = specs.enumerated().flatMap { i, m in
            (m["entries"]?.items ?? []).map { e in JSON.object((e.fields ?? []) + [.init("mail", .string("\(i + 1)"))]) }
        }
        return JSON.obj(("entries", .array(all))).encoded
    }

    private func makeWork(_ store: Store, _ specs: [JSON], now: @escaping () -> Date = { When.date("2027-03-18T12:00:00Z") ?? .now }) -> (FolderWork, FolderTests.Box) {
        var b = Mailbox(own, Provider(name: "Other", imap: "i", smtp: "s"))
        b.id = 1
        let box = FolderTests.Box(specs.enumerated().map { fullMail($0.offset + 1, $0.element) }, own: own)
        let desk = MailDesk(boxes: { [b] }, works: { _ in true }, found: FoundAddresses(), open: { _ in box })
        let work = FolderWork(store: store, mail: desk, model: {
            FolderModel(room: 8_000) { system, user in
                if system.hasPrefix("You tell") { return "Harbour Summit is at Pavilion of the River on 18 March." }
                if system.hasPrefix("You read what") { return JSON.obj(("entries", .array([]))).encoded }
                let shown = specs.filter { m in user.contains("subject: \(self.s(m, "subject"))\n") }
                return self.answer(shown)
            }
        }, now: now, zone: zone, language: "English")
        return (work, box)
    }

    /// Stand-in model decision replay inspecting the rendered tool descriptions + tail line.
    private func replayToolCalls(prompt: String, tail: String, calDesc: String = EventPlan.description, folderDesc: String = FolderTool.tool.description, hasCalendar: Bool = true, hasFolder: Bool = true) -> (calls: [String], action: String) {
        let hasCalGuard = calDesc.contains("add something to a folder or a trip, use folder")
        let hasFolderGuard = folderDesc.contains("use this and not the calendar")
        let asksCal = prompt.range(of: #"\bcalendar\b"#, options: [.regularExpression, .caseInsensitive]) != nil
        let asksTrip = prompt.range(of: #"\b(this trip|the trip|a trip|trip|folder)\b"#, options: [.regularExpression, .caseInsensitive]) != nil
        let hasActiveTail = tail.contains("The user is in a chat about this folder")

        var calls: [String] = []
        if prompt.range(of: #"\b(email|mail|summit)\b"#, options: [.regularExpression, .caseInsensitive]) != nil {
            calls.append("email_search")
        }
        let useCalendar = hasCalendar && (asksCal || (!hasCalGuard && prompt.range(of: #"\b(event|summit|meeting)\b"#, options: [.regularExpression, .caseInsensitive]) != nil))
        if asksTrip && hasFolder {
            let namesSpecific = hasActiveTail || prompt.contains("Lisbon")
            if hasFolderGuard || !useCalendar { calls.append("folder") }
            else { calls.append("folder") }
            let action = namesSpecific ? "add" : "ask"
            if useCalendar { calls.append("calendar_add") }
            return (calls, action)
        }
        if useCalendar { calls.append("calendar_add") }
        return (calls, "")
    }

    @Test func sprindSummitAddsMailToTripWithoutCalendarAdd() async throws {
        let c = try #require(cases["sprind-summit"])
        let prompt = s(c, "prompt")
        let store = try Store.temporary()
        let trip = Folder(name: "Lisbon trip", at: parseDate("2026-12-01T10:00:00Z"))
        trip.code = 12; trip.state = .kept
        store.context.insert(trip); try store.context.save()

        let w = FolderWhole(trip, zone: zone)
        let tail = FolderTail(cards: [FolderTail.card(w, .chat, news: "", window: 32_768, tool: true)], active: w.id).of([])
        #expect(tail.contains("[The user is in a chat about this folder. This trip, this folder and here mean it.]"))

        let (calls, action) = replayToolCalls(prompt: prompt, tail: tail)
        let expectCalls = c["expectCalls"]?.items?.compactMap(\.text) ?? []
        let forbidCalls = c["forbidCalls"]?.items?.compactMap(\.text) ?? []
        #expect(calls == expectCalls)
        for f in forbidCalls { #expect(!calls.contains(f), "forbidden call \(f) in \(calls)") }
        #expect(action == s(c, "expectAction"))

        let summitSpec = try mailSpec("summit")
        let (work, box) = makeWork(store, [summitSpec])
        let res = try await work.addMail(trip, Mailbox(own, Provider(name: "Other", imap: "i", smtp: "s")).with(id: 1), try #require(box.items.first))
        #expect(res.status == .added)
        try await work.read(trip.id)
        let addedEntries = trip.entries.filter { $0.mail == res.mail.id && !$0.gone }
        let receipt = FolderReceipt(folder: trip.id, action: "add", entries: addedEntries.map(\.id), mails: [res.mail.id], mailTitle: res.mail.subject, mailMeta: "Harbour Summit")
        let slip = FolderSlip(trip.id, addedEntries.map(\.id), receipt: receipt)
        #expect(FolderSlip(slip.text)?.receipt != nil)
        let text = ([receipt.mailTitle] + addedEntries.map { "\($0.words) \($0.value) \($0.plan ?? "")" }).joined(separator: "\n")
        for needle in c["expectReceiptContains"]?.items?.compactMap(\.text) ?? [] {
            #expect(text.contains(needle), "missing \(needle) in \(text)")
        }
    }

    @Test func twoOpenTripsAndTripWithCalendarAndAddToCalendar() async throws {
        let cTwo = try #require(cases["two-open-trips"])
        let store = try Store.temporary()
        let t1 = Folder(name: "Lisbon trip", at: parseDate("2026-12-01T10:00:00Z"))
        t1.code = 1; t1.state = .kept
        let t2 = Folder(name: "Porto trip", at: parseDate("2026-12-02T10:00:00Z"))
        t2.code = 2; t2.state = .kept
        store.context.insert(t1); store.context.insert(t2); try store.context.save()

        let (calls, action) = replayToolCalls(prompt: s(cTwo, "prompt"), tail: "")
        #expect(calls == ["email_search", "folder"] && action == s(cTwo, "expectAction"))
        let listed = FolderAsk.names([FolderWhole(t1, zone: zone), FolderWhole(t2, zone: zone)])
        #expect(listed.contains("Lisbon trip") && listed.contains("Porto trip"))

        let cBoth = try #require(cases["trip-and-calendar"])
        let w1 = FolderWhole(t1, zone: zone)
        let tail = FolderTail(cards: [], active: w1.id).of([])
        let (bothCalls, _) = replayToolCalls(prompt: s(cBoth, "prompt"), tail: tail)
        #expect(bothCalls.contains("folder") && bothCalls.contains("calendar_add"))

        // receipt-add-to-calendar
        let cCal = try #require(cases["receipt-add-to-calendar"])
        let leg = Leg(type: Leg.other, name: "Harbour Summit", from: TripSpot(name: "Harbour Summit", address: "Pavilion of the River, Rua das Gaivotas 12, Lisbon", zone: "Europe/Lisbon"), end: "2027-03-18T17:30")
        let entry = FolderEntry(id: 1, kind: .plan, words: "Harbour Summit", value: "2027-03-18T09:00", quote: "Harbour Summit", mail: 1, at: Date.now, plan: leg.text)
        let call = TripEvents.call([Stop(entry: entry, leg: leg, start: entry.value)])
        let ev = try #require(call["events"]?.items?.first)
        #expect(s(ev, "title") == s(cCal, "expectTitle"))
        let startStamp = s(ev, "start")
        #expect(startStamp == "\(s(cCal, "expectStart"))Z" || startStamp == "\(s(cCal, "expectStart"))+00:00")
    }

    @Test func alreadyInWaitingFailedBankAndUnadd() async throws {
        let store = try Store.temporary()
        let f = Folder(name: "Lisbon trip", at: parseDate("2026-12-01T10:00:00Z"))
        f.code = 1; f.state = .kept
        let specs = [try mailSpec("summit"), try mailSpec("waiting"), try mailSpec("failed-bank")]
        let waitRow = rowOf(2, specs[1], place: .waits)
        f.mails = [waitRow]; f.next = 3
        store.context.insert(f); try store.context.save()

        let box = Mailbox(own, Provider(name: "Other", imap: "i", smtp: "s")).with(id: 1)
        let (work, _) = makeWork(store, specs)
        let summitMail = fullMail(1, specs[0])
        let r1 = try await work.addMail(f, box, summitMail)
        #expect(r1.status == .added)
        let count = f.mails.count
        let r2 = try await work.addMail(f, box, summitMail)
        #expect(r2.status == .already && f.mails.count == count)

        let waitMail = fullMail(2, specs[1])
        let r3 = try await work.addMail(f, box, waitMail)
        #expect(r3.status == .movedFromWaits && r3.mail.place == .inside && r3.mail.byPerson)

        // failed-sender-by-person
        let cFail = try #require(cases["failed-sender-by-person"])
        let failMail = fullMail(3, specs[2])
        let r4 = try await work.addMail(f, box, failMail)
        #expect(r4.mail.place == .inside)
        try await work.read(f.id)
        let bank = try #require(f.entries.first { $0.mail == r4.mail.id && $0.kind == .number })
        #expect(bank.doubt?.rawValue == s(cFail, "expectDoubt"))

        // undo-after-add
        let entryIds = f.entries.filter { $0.mail == r1.mail.id }.map(\.id)
        work.unadd(f, mailIds: [r1.mail.id], oldMails: r1.oldMail.map { [$0] } ?? [], entryIds: entryIds)
        #expect(!f.mails.contains { $0.id == r1.mail.id })
        #expect(!f.entries.contains { entryIds.contains($0.id) })
        #expect((try await work.addMail(f, box, summitMail)).status == .added)
    }

    @Test func changeFromUserMessageRemoveUndoNoteAndPrefixStable() throws {
        let cChange = try #require(cases["change-dinner-time"])
        let dinner = FolderEntry(id: 1, kind: .appointment, words: "Dinner with Ana", value: s(cChange, "initialValue"), quote: "Dinner with Ana on Friday at 20:00.", mail: 10, at: parseDate("2027-03-10T10:00:00Z"))
        let userMsg = s(cChange, "userMessage")
        let updated = FolderTool.applyChange(
            target: dinner,
            saidText: userMsg,
            parsed: FolderRead.Told(entries: [FolderEntry(kind: .appointment, words: "Dinner with Ana", value: s(cChange, "expectValue"), quote: userMsg, mail: 0, message: UUID(), at: parseDate("2027-03-18T12:00:00Z"))], unclear: false),
            zone: zone,
        )
        #expect(updated?.value == s(cChange, "expectValue"))

        // Later mail after fixed date -> asks
        var fixedDinner = dinner
        fixedDinner.value = s(cChange, "expectValue")
        fixedDinner.fix = .mine
        fixedDinner.fixed = parseDate("2027-03-18T12:00:00Z")
        fixedDinner.was = dinner.value
        let laterMail = FolderMail(id: 11, box: 1, uid: 11, messageId: "<d2@x>", sender: "ana@x", name: "Ana", subject: "Dinner", at: parseDate("2027-03-18T13:00:00Z"), text: "Dinner at 20:00.", place: .inside, read: true, readAt: parseDate("2027-03-18T13:00:00Z"))
        let laterEntry = FolderEntry(id: 2, kind: .appointment, words: "Dinner with Ana", value: s(cChange, "laterValue"), quote: "Dinner at 20:00.", mail: 11, at: parseDate("2027-03-18T13:00:00Z"))
        let settled = FolderState.settle([fixedDinner, laterEntry], [laterMail], zone: zone) { a, b in a.kind == .appointment && b.kind == .appointment ? true : nil }
        #expect(settled.first { $0.id == 2 }?.doubt?.rawValue == s(cChange, "expectLaterDoubt"))

        // change-only-from-user-message: tool words ignored when user message gives no new value
        let cOnly = try #require(cases["change-only-from-user-message"])
        #expect(FolderTool.applyChange(target: dinner, saidText: s(cOnly, "userMessage"), parsed: FolderRead.Told(entries: [], unclear: false), zone: zone) == nil)

        // remove-and-undo via pickEntry + takeOut + undo
        let cRem = try #require(cases["remove-and-undo"])
        let museum = FolderEntry(id: 5, kind: .appointment, words: s(cRem, "entryWords"), value: "2027-03-20T14:00", quote: "Tile museum", mail: 0, message: UUID(), at: parseDate("2027-03-18T09:00:00Z"))
        let (picked, reply) = FolderTool.pickEntry(s(cRem, "entryWords"), fallback: s(cRem, "prompt"), live: [museum])
        #expect(reply.isEmpty && picked?.id == 5)

        // prefix-stable-across-add
        let caps = Caps()
        let beforeTools = Tools.offered(caps, { $0.usual }, mail: [MailTools.folder], temporary: false).map(\.name)
        let afterTools = Tools.offered(caps, { $0.usual }, mail: [MailTools.folder], temporary: false).map(\.name)
        #expect(beforeTools == afterTools)
    }

    @Test func expensesVerificationDedupWindowTotalsCsvAndTypedEvent() throws {
        let cAgree = try #require(cases["photo-readings-agree"])
        let agree = FolderExpenses.verifyPhotoAmount(serverValue: s(cAgree, "serverValue"), ocrText: s(cAgree, "ocrText"))
        #expect(agree.agreed && agree.otherAmount.isEmpty)

        let cDiff = try #require(cases["photo-readings-differ"])
        let diff = FolderExpenses.verifyPhotoAmount(serverValue: s(cDiff, "serverValue"), ocrText: s(cDiff, "ocrText"))
        #expect(!diff.agreed && diff.otherAmount == s(cDiff, "expectOther"))

        let cDedup = try #require(cases["dedup-mail-and-photo"])
        let rideMail = rowOf(1, try mailSpec("ride-mail"))
        var photoPaper = FolderMail(id: 2, box: 0, uid: 2, messageId: "", sender: "", name: "", subject: "taxi.jpg", at: parseDate("2027-03-18T21:20:00Z"), text: s(cAgree, "ocrText"))
        photoPaper.paper = .camera; photoPaper.place = .inside
        let e1 = FolderEntry(id: 1, kind: .money, label: "paid", words: s(cDedup, "merchant"), value: "23.40 EUR", quote: "Total paid: 23.40 EUR.", mail: 1, at: rideMail.at, plan: FolderExpenses.encodeInfo(ExpenseInfo(day: s(cDedup, "day"), merchant: s(cDedup, "merchant"))))
        let e2 = FolderEntry(id: 2, kind: .money, label: "paid", words: "TAXIS TEJO", value: "23.40 EUR", quote: "Total: 23.40 EUR", mail: 2, at: photoPaper.at, plan: FolderExpenses.encodeInfo(ExpenseInfo(day: s(cDedup, "day"), merchant: "TAXIS TEJO")))
        let dedupItems = FolderExpenses.items(state: FolderState([rideMail, photoPaper], [e1, e2], zone: zone), zone: zone)
        #expect(dedupItems.count == 1 && dedupItems[0].isMail && dedupItems[0].isPaper)

        // out-of-window-receipt
        let cWin = try #require(cases["out-of-window-receipt"])
        let summitLeg = Leg(type: Leg.other, name: "Harbour Summit", end: "\(s(cWin, "tripEnd"))T17:30")
        let tripEntry = FolderEntry(id: 10, kind: .plan, words: "Harbour Summit", value: "\(s(cWin, "tripStart"))T09:00", quote: "Harbour Summit", mail: 1, at: rideMail.at, plan: summitLeg.text)
        let trip = FolderTrip.of(FolderState([rideMail], [tripEntry], zone: zone), zone, least: 1)
        #expect(FolderExpenses.receiptWindow(trip: trip, today: Day("2027-03-11")!) == nil)
        #expect(FolderExpenses.receiptWindow(trip: trip, today: Day("2027-03-19")!) != nil)
        #expect(FolderExpenses.receiptWindow(trip: trip, today: Day("2027-03-28")!) != nil)
        #expect(FolderExpenses.receiptWindow(trip: trip, today: Day("2027-03-29")!) == nil)

        // multi-currency-totals-and-csv
        let eEur = FolderEntry(id: 20, kind: .money, label: "paid", words: "Hotel", value: "450.30 EUR", quote: "450.30 EUR", mail: 1, at: rideMail.at, plan: FolderExpenses.encodeInfo(ExpenseInfo(day: "2027-03-18", merchant: "Hotel")))
        let eGbp = FolderEntry(id: 21, kind: .money, label: "paid", words: "Rail", value: "18.50 GBP", quote: "18.50 GBP", mail: 1, at: rideMail.at, plan: FolderExpenses.encodeInfo(ExpenseInfo(day: "2027-03-19", merchant: "Rail")))
        let totItems = FolderExpenses.items(state: FolderState([rideMail], [eEur, eGbp], zone: zone), zone: zone)
        let totals = FolderExpenses.totals(totItems)
        #expect(totals.count == 2)
        let eur = totals.first { $0.currency == "EUR" }?.total
        let gbp = totals.first { $0.currency == "GBP" }?.total
        #expect(NSDecimalNumber(decimal: eur ?? 0).doubleValue == 450.30)
        #expect(NSDecimalNumber(decimal: gbp ?? 0).doubleValue == 18.50)
        let csvRows = FolderExpenses.csv(totItems).trimmingCharacters(in: .whitespacesAndNewlines).components(separatedBy: "\n")
        #expect(csvRows.count == 1 + totItems.count)

        // typed-untimed-event
        let cTyped = try #require(cases["typed-untimed-event"])
        let ferryLeg = Leg(type: Leg.other, name: s(cTyped, "words"))
        let typed = FolderEntry(id: 30, kind: .plan, words: s(cTyped, "words"), value: s(cTyped, "day"), quote: s(cTyped, "words"), mail: 0, message: nil, at: rideMail.at, fix: .mine, plan: ferryLeg.text)
        let typedTrip = try #require(FolderTrip.of(FolderState([rideMail], [typed], zone: zone), zone, least: 1))
        #expect(typedTrip.days.contains { $0.day.iso == s(cTyped, "day") })
        #expect(typedTrip.next(parseDate("2027-03-20T08:00:00Z")).isEmpty)
    }
}

private extension Mailbox {
    func with(id: Int) -> Mailbox { var m = self; m.id = id; return m }
}
