import Foundation
import Testing
@testable import Caboose

/// Trip receipts and expenses on the iPhone: the decision model gates receipts, Not these sticks, and only trip dates count.
@MainActor struct TripReceiptsTests {
    private let zone = TimeZone(identifier: "Europe/Lisbon")!
    private let own = "mara@example.test"

    private func date(_ iso: String) -> Date { When.date(iso) ?? .distantPast }

    private func mail(_ uid: Int, from: String, name: String, subject: String, at: String, id: String, text: String) -> Mail {
        Mail(uid: uid, from: from, name: name, to: own, subject: subject, date: date(at), id: id, unread: false, parsed: Parsed(text: text, links: []))
    }

    private actor Gate {
        private var open = false, entered = false
        private var enterWait: CheckedContinuation<Void, Never>?
        private var releaseWait: [CheckedContinuation<Void, Never>] = []

        func arrive() async {
            entered = true; enterWait?.resume(); enterWait = nil
            if !open { await withCheckedContinuation { releaseWait.append($0) } }
        }
        func waitEntered() async {
            if entered { return }
            await withCheckedContinuation { enterWait = $0 }
        }
        func release() {
            open = true; releaseWait.forEach { $0.resume() }; releaseWait = []
        }
    }

    private final class Box: MailBackend, @unchecked Sendable {
        let items: [Mail], own: String, gate: Gate?
        var queries: [String] = []
        init(_ items: [Mail], own: String, gate: Gate? = nil) { self.items = items; self.own = own; self.gate = gate }
        func list(all: Bool, _ c: String, _ limit: Int) async throws -> [Mail] {
            queries.append(c)
            let w = c.split(separator: "\"").dropFirst().first.map(String.init) ?? ""
            if c.lowercased().contains("receipt"), let gate { await gate.arrive() }
            return Array(items.filter { c.hasPrefix("TO") ? $0.from == own : c.hasPrefix("FROM") ? $0.from.localizedCaseInsensitiveContains(w) : ($0.subject + "\n" + $0.parsed.text).localizedCaseInsensitiveContains(w) }.prefix(limit))
        }
        func get(all: Bool, _ uid: Int) async throws -> Mail? { items.first { $0.uid == uid } }
        func file(all: Bool, _ uid: Int, _ a: Parsed.Attachment) async throws -> Data? { nil }
        func saveDraft(_ raw: Data) async throws {}
        func send(_ to: [String], _ raw: Data) async throws { Issue.record("nothing is sent") }
    }

    private func tripFolder(_ store: Store) throws -> Folder {
        let f = Folder(name: "Lisbon trip", at: date("2027-03-01T09:00:00+00:00"))
        f.state = .kept
        f.checked = date("2027-03-19T08:00:00+00:00")
        store.context.insert(f)
        store.number(f)
        f.entries = [
            FolderEntry(id: 1, kind: .plan, words: "Train to Lisbon", value: "2027-03-18T09:00", quote: "Train to Lisbon", mail: 0, at: date("2027-03-01T09:00:00+00:00"),
                        plan: Leg(type: Leg.train, number: "IC 12", from: TripSpot(name: "London", code: "LON"), to: TripSpot(name: "Lisbon", code: "LIS"), end: "2027-03-18T17:00").text),
            FolderEntry(id: 2, kind: .plan, words: "Train home", value: "2027-03-21T18:00", quote: "Train home", mail: 0, at: date("2027-03-01T09:00:00+00:00"),
                        plan: Leg(type: Leg.train, number: "IC 19", from: TripSpot(name: "Lisbon", code: "LIS"), to: TripSpot(name: "London", code: "LON"), end: "2027-03-21T23:00").text),
        ]
        try store.context.save()
        return f
    }

    private func work(_ store: Store, _ box: Box, now: @escaping () -> Date = { When.date("2027-03-19T12:00:00+00:00") ?? .distantPast }) -> FolderWork {
        var b = Mailbox(own, Provider(name: "Other", imap: "i", smtp: "s"))
        b.id = 1
        let desk = MailDesk(boxes: { [b] }, works: { _ in true }, found: FoundAddresses(), open: { _ in box })
        return FolderWork(store: store, mail: desk, model: { FolderModel(room: 8_000) { _, _ in "{}" } }, now: now, zone: zone, language: "English")
    }

    @Test func doubtfulBookingsStartNoReceiptSearch() async throws {
        let store = try Store.temporary(), f = try tripFolder(store)
        f.entries = f.entries.map { e in var x = e; x.doubt = .compare; return x }
        try store.context.save()
        let box = Box([], own: own)
        let w = work(store, box)
        try await w.look(f.id)
        #expect(!box.queries.contains { $0.lowercased().contains("receipt") }, "doubtful bookings make no receipt search: \(box.queries)")
    }

    @Test func tripExpensesOnlyCountTripDatesAndRefundsAreMoneyBackOutsideTotals() throws {
        let store = try Store.temporary(), f = try tripFolder(store)
        func exp(_ id: Int, _ label: String, _ amount: String, _ day: String, _ merchant: String) -> FolderEntry {
            var e = FolderEntry(id: id, kind: .money, label: label, words: merchant, value: amount, quote: "", mail: 0, at: date("\(day)T12:00:00+00:00"))
            e.plan = FolderExpenses.encodeInfo(ExpenseInfo(day: day, merchant: merchant))
            return e
        }
        f.entries += [
            exp(10, "paid", "450.30 EUR", "2027-03-18", "Hotel Miradouro"),
            exp(11, "paid", "18.50 GBP", "2027-03-19", "Gatwick Express"),
            exp(12, "paid", "49.00 EUR", "2026-11-18", "Software subscription"),
            exp(13, "refund", "72.00 EUR", "2026-11-18", "Rail refund"),
            exp(14, "refund", "15.00 EUR", "2027-03-20", "Rail refund"),
            exp(15, "paid", "12.00 EUR", "2027-03-22", "Late dinner"),
            exp(16, "paid", "5.00 EUR", "2027-03-23", "After the trip"),
        ]
        let state = FolderState(f.mails, f.entries, zone: zone), items = FolderExpenses.items(state: state, zone: zone)
        #expect(items.map(\.merchant) == ["Software subscription", "Hotel Miradouro", "Gatwick Express", "Rail refund", "Late dinner", "After the trip"])
        let refund = try #require(items.first { $0.merchant == "Rail refund" })
        #expect(refund.refund && !refund.counted)
        let totals = FolderExpenses.totals(items)
        #expect(totals.first { $0.currency == "EUR" }?.total == Decimal(string: "516.30"))
        #expect(totals.first { $0.currency == "GBP" }?.total == Decimal(string: "18.50"))
        let refundDay = try #require(FolderExpenses.byDay(items).first { $0.day.iso == "2027-03-20" })
        #expect(refundDay.items.map(\.merchant) == ["Rail refund"] && refundDay.totals.isEmpty)
        #expect(FolderExpenses.csv(items).contains("Money back (not counted)"))
    }

    /// The person types a flight paid before the trip. A mail of the same day keeps the rule of the trip days.
    @Test func aTypedExpenseCountsWhateverItsDayAndOneFromAMailDoesNot() throws {
        let store = try Store.temporary(), f = try tripFolder(store)
        func exp(_ amount: String, _ day: String, _ merchant: String, mail: Int = 0) -> FolderEntry {
            var e = FolderEntry(id: 0, kind: .money, label: "paid", words: merchant, value: amount, quote: "", mail: mail, at: date("\(day)T12:00:00+00:00"))
            e.plan = FolderExpenses.encodeInfo(ExpenseInfo(day: day, merchant: merchant))
            return e
        }
        let typed = work(store, Box([], own: own)).addTyped(f, exp("212.40 EUR", "2026-11-18", "Flight"))
        var read = exp("49.00 EUR", "2026-11-18", "Softly", mail: 900), said = exp("30.00 EUR", "2027-04-02", "Taxi Rank")
        read.id = 901; said.id = 902; said.message = UUID()
        f.entries += [read, said]
        let items = FolderExpenses.items(state: FolderState(f.mails, f.entries, zone: zone), zone: zone)
        #expect(f.entries.contains { $0.id == typed.id }, "what was typed is kept")
        #expect(items.map(\.merchant) == ["Flight", "Taxi Rank"])
        #expect(FolderExpenses.totals(items).first { $0.currency == "EUR" }?.total == Decimal(string: "242.40"))
    }

    @Test func theExpenseFormStartsOnADayOfTheTrip() throws {
        let store = try Store.temporary(), f = try tripFolder(store)
        let state = FolderState(f.mails, f.entries, zone: zone)
        let days = try #require(state.trip.flatMap(FolderExpenses.tripWindow)), last = days.upperBound.plus(days: -1), before = days.lowerBound.plus(days: -84)
        #expect(FolderExpenses.formDay(f, state, today: before) == days.lowerBound)
        #expect(FolderExpenses.formDay(f, state, today: days.lowerBound.plus(days: 1)) == days.lowerBound.plus(days: 1))
        #expect(FolderExpenses.formDay(f, state, today: last.plus(days: 30)) == last)
        let none = Folder(name: "Laptop repair", at: .now)
        #expect(FolderExpenses.formDay(none, FolderState([], [], zone: zone), today: before) == before)
    }

    /// Red while a last day before the first, as an older save or a backup may have it, made a range of the two and ended the app.
    @Test func theExpenseFormOfATripWhoseLastDayIsBeforeTheFirstStartsOnTheFirst() throws {
        let store = try Store.temporary(), f = try tripFolder(store)
        f.kindName = Folder.tripKind
        f.trip = TripData(from: "2027-03-18", to: "2027-03-10")
        let state = FolderState(f.mails, f.entries, zone: zone), first = try #require(Day("2027-03-18"))
        #expect(FolderExpenses.formDay(f, state, today: first.plus(days: -30)) == first)
        #expect(FolderExpenses.formDay(f, state, today: first.plus(days: 30)) == first)
    }

    @Test func receiptOffersNeedTheDecisionModelAndWordMatchOnlyPicksCandidates() async throws {
        let taxi = mail(1, from: "receipts@taxis.example", name: "Taxis Lisboa", subject: "Your ride receipt", at: "2027-03-18T21:15:00+00:00", id: "<taxi@rides.example>", text: "Thank you for riding with Taxis Lisboa on 18 March 2027.\nTotal paid: 14.20 EUR.")
        let software = mail(2, from: "billing@software.example", name: "Softly", subject: "Your software subscription receipt", at: "2027-03-19T09:00:00+00:00", id: "<soft@software.example>", text: "Your monthly software plan.\nTotal paid: 49.00 EUR.")
        let all = [taxi, software]

        let storeNone = try Store.temporary(), none = try tripFolder(storeNone)
        try await work(storeNone, Box(all, own: own)).look(none.id)
        #expect(none.told.receipts.isEmpty)

        let storeNo = try Store.temporary(), no = try tripFolder(storeNo)
        var questions: [String] = [], states: [JSON] = []
        var wNo = work(storeNo, Box(all, own: own))
        wNo.receipt = { q, s in questions.append(q.words); states.append(s); return false }
        try await wNo.look(no.id)
        #expect(no.told.receipts.isEmpty && !questions.isEmpty && questions.allSatisfy { $0 == FolderRead.receipt.words })
        #expect(Set(states.compactMap { $0["mail"]?["subject"]?.text }) == ["Your ride receipt", "Your software subscription receipt"])
        #expect(states.first?["trip_days"]?.encoded.contains("2027-03-18") == true && states.first?["places"]?.encoded.contains("Lisbon") == true)

        let store = try Store.temporary(), f = try tripFolder(store)
        var w = work(store, Box(all, own: own))
        w.receipt = { _, s in s["mail"]?["subject"]?.text == "Your ride receipt" }
        try await w.look(f.id)
        let offers = f.told.receipts
        #expect(offers.count == 1 && offers.first?.subject == "Your ride receipt" && offers.first?.amount == "14.20 EUR")
    }

    @Test func receiptCurrencyOnLineBeforeAmountIsKept() async throws {
        let chf = mail(1, from: "receipts@taxis.example", name: "Taxis Lisboa", subject: "Your ride receipt", at: "2027-03-18T21:15:00+00:00", id: "<taxi@rides.example>",
                       text: "Thank you for riding with Taxis Lisboa on 18 March 2027.\nCHF\n84,30")
        let store = try Store.temporary(), f = try tripFolder(store)
        var w = work(store, Box([chf], own: own))
        w.receipt = { _, _ in true }
        try await w.look(f.id)
        #expect(f.told.receipts.count == 1 && f.told.receipts.first?.amount == "84.30 CHF")
    }

    @Test func dismissedReceiptsNeverComeBackIncludingBlankMessageIdAndDuringALook() async throws {
        let noId = mail(1, from: "receipts@rides.example", name: "Rides", subject: "Taxi receipt without id", at: "2027-03-18T21:15:00+00:00", id: "", text: "Taxi ride receipt.\nTotal paid: 14.20 EUR.")
        let withId = mail(2, from: "receipts@cafe.example", name: "Cafe", subject: "Restaurant receipt", at: "2027-03-19T13:00:00+00:00", id: "<cafe@meal.example>", text: "Restaurant lunch receipt.\nTotal paid: 22.00 EUR.")
        let store = try Store.temporary(), f = try tripFolder(store)
        var w = work(store, Box([noId, withId], own: own))
        w.receipt = { _, _ in true }
        try await w.look(f.id)
        #expect(f.told.receipts.count == 2)
        w.dismissReceipts(f, f.told.receipts)
        #expect(f.told.receipts.isEmpty && f.told.notReceipts.contains("1:1"))
        try await w.look(f.id)
        #expect(f.told.receipts.isEmpty, "a later look does not add them back")

        let race = mail(3, from: "receipts@rail.example", name: "Rail", subject: "Rail receipt while looking", at: "2027-03-19T11:00:00+00:00", id: "<race@rail.example>", text: "Rail ticket receipt.\nTotal paid: 31.00 EUR.")
        let gate = Gate(), storeRace = try Store.temporary(), raceFolder = try tripFolder(storeRace)
        var wr = work(storeRace, Box([race], own: own, gate: gate))
        wr.receipt = { _, _ in true }
        let task = Task { try await wr.look(raceFolder.id) }
        await gate.waitEntered()
        let pending = ReceiptOffer(box: 1, uid: 3, messageId: "<race@rail.example>", subject: race.subject, sender: race.from, senderName: race.name, at: race.date ?? .distantPast, amount: "31.00 EUR")
        wr.dismissReceipts(raceFolder, [pending])
        await gate.release()
        _ = try await task.value
        #expect(raceFolder.told.receipts.isEmpty, "the in-flight look does not bring it back")
        #expect(raceFolder.told.notReceipts.contains("<race@rail.example>"))
    }

    private func handAdded(_ id: Int, _ amount: String, _ day: String, _ merchant: String) -> FolderEntry {
        var e = FolderEntry(id: id, kind: .money, label: "paid", words: merchant, value: amount, quote: "", mail: 0, at: date("\(day)T12:00:00+00:00"))
        e.plan = FolderExpenses.encodeInfo(ExpenseInfo(day: day, merchant: merchant, paidWith: "card ending 4417"))
        return e
    }

    private func offer(_ name: String, _ amount: String, _ at: String, uid: Int = 7) -> ReceiptOffer {
        ReceiptOffer(box: 1, uid: uid, messageId: "<r\(uid)@rides.example>", subject: "\(name) receipt", sender: "billing@rides.example", senderName: name, at: date(at), amount: amount)
    }

    @Test func aReceiptThatMatchesAnExpenseInTheFolderIsNotOffered() throws {
        let store = try Store.temporary(), f = try tripFolder(store)
        f.entries += [handAdded(10, "450.30 EUR", "2027-03-18", "Hotel Miradouro"), handAdded(11, "14.20 EUR", "2027-03-18", "Cafe Aurora")]
        let state = FolderState(f.mails, f.entries, zone: zone), items = FolderExpenses.items(state: state, zone: zone)
        let trip = try #require(state.trip)
        func covered(_ o: ReceiptOffer) -> Bool { FolderExpenses.covered(o, items: items, trip: trip, zone: zone) }
        #expect(covered(offer("Hotel Miradouro", "450.30 EUR", "2027-03-18T15:05:00+00:00")), "same amount, currency, merchant and a trip day")
        #expect(covered(offer("HOTEL  miradouro", "450.30 EUR", "2027-03-18T15:05:00+00:00")), "case and spacing do not matter")
        #expect(!covered(offer("Hotel Miradouro", "450.00 EUR", "2027-03-18T15:05:00+00:00")), "another amount")
        #expect(!covered(offer("Hotel Miradouro", "450.30 GBP", "2027-03-18T15:05:00+00:00")), "another currency")
        #expect(!covered(offer("Taxis Lisboa", "450.30 EUR", "2027-03-18T21:15:00+00:00")), "another merchant with the same amount")
        #expect(!covered(offer("Hotel Miradouro", "450.30 EUR", "2027-04-18T15:05:00+00:00")), "a day outside the trip")
        #expect(covered(offer("", "14.20 EUR", "2027-03-19T10:00:00+00:00")), "a receipt with no merchant matches on amount and currency")
    }

    /// An entry read from the mail of its own number.
    private func fromMail(_ id: Int, _ amount: String, _ day: String, _ merchant: String) -> (FolderMail, FolderEntry) {
        var e = handAdded(id, amount, day, merchant)
        e.mail = 900 + id
        let m = FolderMail(id: 900 + id, box: 1, uid: 900 + id, messageId: "<\(id)@rides.example>", sender: "billing@rides.example", name: merchant, subject: "Your receipt",
                           at: date("\(day)T19:00:00+00:00"), text: "Total paid: \(amount).", place: .inside)
        return (m, e)
    }

    @Test func aTypedPaymentAndTheSameOneFromAMailCountOnceAfterThePersonSaidSo() throws {
        let store = try Store.temporary(), f = try tripFolder(store), (mail, read) = fromMail(21, "24.80 EUR", "2027-03-20", "Taxi Rank Lisboa")
        let state = FolderState([mail], f.entries + [handAdded(20, "24.80 EUR", "2027-03-19", "Taxi Rank"), read], zone: zone)
        let open = FolderExpenses.items(state: state, zone: zone)
        #expect(FolderExpenses.totals(open).map(\.total) == [Decimal(string: "49.60")], "both count until it is answered")
        let twin = try #require(FolderExpenses.twins(open, [:]).first)
        #expect(twin.typed.id == 20 && twin.read.id == 21)

        let w = work(store, Box([], own: own))
        w.samePayment(f, twin.key, true)
        let once = FolderExpenses.items(state: state, zone: zone, same: f.told.movedSame)
        #expect(FolderExpenses.totals(once).map(\.total) == [Decimal(string: "24.80")])
        #expect(once.map(\.id) == [21], "the one with the mail stays")
        #expect(once.first?.duplicateNote == "Added by hand too")
        #expect(FolderExpenses.twins(once, f.told.movedSame).isEmpty)

        w.samePayment(f, twin.key, false)
        let two = FolderExpenses.items(state: state, zone: zone, same: f.told.movedSame)
        #expect(FolderExpenses.totals(two).map(\.total) == [Decimal(string: "49.60")])
        #expect(FolderExpenses.twins(two, f.told.movedSame).isEmpty, "it is asked once")

        w.samePayment(f, twin.key, nil)
        #expect(FolderExpenses.twins(FolderExpenses.items(state: state, zone: zone, same: f.told.movedSame), f.told.movedSame).count == 1, "Undo asks again")
    }

    @Test func twoRealPaymentsOfOneSumStayTwo() throws {
        let store = try Store.temporary(), f = try tripFolder(store), (mail, read) = fromMail(22, "24.80 EUR", "2027-03-19", "Taxi Rank")
        let typed = [20, 21].map { handAdded($0, "24.80 EUR", "2027-03-19", "Taxi Rank") }
        let state = FolderState([mail], f.entries + typed + [read], zone: zone)
        let same = [FolderState.pairKey(20, 22): true, FolderState.pairKey(21, 22): true]
        let items = FolderExpenses.items(state: state, zone: zone, same: same)
        #expect(Set(items.map(\.id)) == [21, 22], "one mail stands for one typed payment")
        #expect(FolderExpenses.totals(items).map(\.total) == [Decimal(string: "49.60")])
        #expect(FolderExpenses.twins(items, same).isEmpty)
    }

    @Test func onlyALikePaymentIsAskedAbout() throws {
        let store = try Store.temporary(), f = try tripFolder(store)
        func asked(_ amount: String, _ day: String, _ merchant: String) -> Int {
            let (mail, read) = fromMail(21, amount, day, merchant)
            let state = FolderState([mail], f.entries + [handAdded(20, "24.80 EUR", "2027-03-18", "Taxi Rank"), read], zone: zone)
            return FolderExpenses.twins(FolderExpenses.items(state: state, zone: zone), [:]).count
        }
        #expect(asked("24.80 EUR", "2027-03-21", "Taxi Rank") == 1)
        #expect(asked("24.90 EUR", "2027-03-18", "Taxi Rank") == 0, "another sum")
        #expect(asked("24.80 GBP", "2027-03-18", "Taxi Rank") == 0, "another currency")
        #expect(asked("24.80 EUR", "2027-03-18", "Cafe Aurora") == 0, "another seller")
        #expect(asked("24.80 EUR", "2027-03-22", "Taxi Rank") == 0, "four days later")
    }

    @Test func aLookDoesNotOfferAReceiptTheFolderAlreadyHasAsAnExpense() async throws {
        let hotel = mail(1, from: "billing@stays.example", name: "Hotel Miradouro", subject: "Hotel Miradouro receipt", at: "2027-03-18T15:05:00+00:00", id: "<stay@stays.example>", text: "Hotel Miradouro receipt.\nTotal paid: 450.30 EUR.")
        let taxi = mail(2, from: "receipts@taxis.example", name: "Taxis Lisboa", subject: "Your ride receipt", at: "2027-03-18T21:15:00+00:00", id: "<taxi@rides.example>", text: "Taxi ride receipt.\nTotal paid: 14.20 EUR.")
        let store = try Store.temporary(), f = try tripFolder(store)
        f.entries += [handAdded(10, "450.30 EUR", "2027-03-18", "Hotel Miradouro")]
        var w = work(store, Box([hotel, taxi], own: own))
        w.receipt = { _, _ in true }
        try await w.look(f.id)
        #expect(f.told.receipts.map(\.subject) == ["Your ride receipt"])
    }
}
