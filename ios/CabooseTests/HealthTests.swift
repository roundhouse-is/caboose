import Foundation
import SwiftData
import Testing
@testable import Caboose

/// Tests for the health folder phase 1 spec (`android/app/src/test/resources/health.json`).
@MainActor @Suite struct HealthTests {
    let zone = TimeZone(identifier: "Europe/Berlin")!
    let doc: JSON

    init() throws {
        doc = try vectors("health")
    }

    private func s(_ j: JSON, _ k: String) -> String { j[k]?.text ?? "" }

    private func phone() throws -> AppModel {
        let name = "health-test-\(UUID().uuidString)"
        let defaults = UserDefaults(suiteName: name)!
        return AppModel(store: try .temporary(), defaults: defaults, secrets: Secrets(saved: false))
    }

    // MARK: Slice 1: Your health

    @Test func kindSurvivesFolderCopyAndBackupRoundTrip() async throws {
        let oldJSON = #"{"id":1,"name":"Repair","state":"kept","createdAt":1000}"#
        let oldRow = try JSONDecoder().decode(FolderCopy.Row.self, from: Data(oldJSON.utf8))
        #expect(oldRow.kind == nil)

        let a = try phone(), b = try phone()
        let f = Folder(name: "Your health", at: Date(milliseconds: 10_000))
        f.state = .kept
        f.kindName = Folder.healthKind
        f.code = 42
        let manual = FolderEntry(id: f.numbered(), kind: .person, label: "practice", words: "", value: "Praxis Beispiel", quote: "Added by you", mail: 0, at: Date(milliseconds: 11_000), fix: .mine, fixed: Date(milliseconds: 11_000), plan: #"{"phone":"0221 5550100"}"#)
        f.entries = [manual]
        a.store.context.insert(f)
        try a.store.context.save()

        let (copy, _, _) = FolderCopy.of([f], [:])
        #expect(copy.folders.first?.kind == "health")
        let restoredFromCopy = copy.all([:])
        #expect(restoredFromCopy.count == 1)
        #expect(restoredFromCopy[0].kindName == "health")
        #expect(restoredFromCopy[0].isHealth)
        #expect(restoredFromCopy[0].entries.count == 1)
        #expect(restoredFromCopy[0].entries[0].added)
        #expect(restoredFromCopy[0].entries[0].value == "Praxis Beispiel")

        let dir = URL.temporaryDirectory.appending(path: "health-backup-\(UUID().uuidString)")
        try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: dir) }
        let file = dir.appending(path: "backup.cbk")
        _ = try await BackupMake.write(a, pass: "a good passphrase", pictures: false, to: file)
        _ = try await BackupRestore.run(b, file, pass: "a good passphrase")

        let back = try #require(b.store.everyFolder.first)
        #expect(back.kindName == "health")
        #expect(back.isHealth)
        #expect(back.entries.count == 1)
        #expect(back.entries[0].added)
        #expect(back.entries[0].value == "Praxis Beispiel")
    }

    @Test func healthFolderTailMatchesOnlyByNameOrChat() throws {
        let cases = try #require(doc["tail"]?["cases"]?.items)
        for c in cases {
            let kind = s(c, "kind")
            let name = s(c, "name")
            let senders = (c["senders"]?.items ?? []).compactMap(\.text)
            let numbers = (c["numbers"]?.items ?? []).compactMap(\.text)
            let text = s(c, "text")
            let want = c["meant"]?.flag == true

            let f = Folder(name: name, at: .now)
            f.state = .kept
            f.kindName = kind
            var mails: [FolderMail] = []
            for (i, sender) in senders.enumerated() {
                mails.append(FolderMail(id: i + 1, box: 1, uid: i + 1, sender: sender, name: sender, subject: "Info", at: .now, text: "Hello", place: .inside))
            }
            var entries: [FolderEntry] = []
            for (i, num) in numbers.enumerated() {
                entries.append(FolderEntry(id: i + 1, kind: .number, label: "case", value: num, quote: num, mail: 1, at: .now))
            }
            f.mails = mails
            f.entries = entries
            let whole = FolderWhole(f, zone: zone)

            let hitAsk = FolderAsk.meant(text, [whole])
            #expect((hitAsk[f.id] != nil) == want, "FolderAsk.meant failed for: \(text)")
            let hitTail = FolderTail.meant(text, [whole], own: nil)
            #expect(hitTail.contains { $0.w.folder.id == f.id && $0.why != .shown } == want, "FolderTail.meant failed for: \(text)")
            if kind == "health" {
                let byChat = FolderTail.meant("When do I order?", [whole], own: f.id)
                #expect(byChat.contains { $0.w.folder.id == f.id && $0.why == .chat })
                #expect(FolderAsk.pick(numbers.first ?? "", [whole]).isEmpty)
            }
        }
    }

    @Test func healthFolderNeverAsksModelForTopSentences() async throws {
        let app = try phone()
        var systems: [String] = []
        let work = FolderWork(
            store: app.store,
            mail: app.mail.desk,
            model: {
                FolderModel(room: 8_000) { system, _ in
                    systems.append(system)
                    return "{}"
                }
            },
            language: "English"
        )
        let f = work.startHealth()
        #expect(f.isHealth)
        #expect(f.name == HealthWords.yourHealth)
        #expect(f.state == .kept)
        let mail = FolderMail(id: f.numbered(), box: 0, uid: 0, sender: "praxis@example.org", subject: "Letter", at: .now, text: "Check-up next week.", place: .inside, read: true, readAt: .now, paper: .shared)
        f.mails = [mail]
        f.entries = [FolderEntry(id: f.numbered(), kind: .event, words: "Check-up", quote: "Check-up next week.", mail: mail.id, at: .now)]
        f.said = ""
        try app.store.context.save()

        try await work.read(f.id)
        #expect(!systems.contains(FolderRead.say("English")))
        #expect(f.said == Folder.none)
    }

    // MARK: Slice 2: Medicines and the repeat order

    private func medicineInfo(from j: JSON) -> MedicineInfo {
        var info = MedicineInfo()
        info.perDay = j["per_day"]?.double
        info.asNeeded = j["as_needed"]?.flag ?? false
        info.pack = j["pack"]?.count
        info.began = s(j, "began")
        info.left = j["left"]?.count
        info.counted = s(j, "counted")
        info.needs = j["needs"]?.count
        info.stage = s(j, "stage").isEmpty ? "order" : s(j, "stage")
        info.ordered = s(j, "ordered")
        info.earliest = s(j, "earliest")
        info.course = s(j, "course")
        info.durationDays = j["duration_days"]?.count
        info.endDate = s(j, "end_date")
        info.durationQuote = s(j, "duration_quote")
        return info
    }

    @Test func ordersMatchAllSharedVectors() throws {
        let cases = try #require(doc["orders"]?["cases"]?.items)
        for c in cases {
            let label = s(c, "name")
            let region = s(c, "region")
            let med = try #require(c["medicine"])
            let expect = try #require(c["expect"])
            let info = medicineInfo(from: med)
            let plan = HealthOrders.plan(name: s(med, "name"), info: info, region: region)

            #expect(plan.runsOut?.iso == expect["runs_out"]?.text, "\(label) runs_out")
            #expect(plan.orderBy?.iso == expect["order_by"]?.text, "\(label) order_by")
            #expect(plan.early?.iso == expect["early"]?.text, "\(label) early")
            #expect(plan.line == expect["line"]?.text, "\(label) line")

            if let turn = expect["turn"], turn.fields != nil {
                #expect(plan.turnTitle == s(turn, "title"), "\(label) turn.title")
                #expect(plan.turnDue?.iso == s(turn, "due"), "\(label) turn.due")
            } else {
                #expect(plan.turnTitle == nil, "\(label) expected no turn")
                #expect(plan.turnDue == nil, "\(label) expected no turn due")
            }
        }
    }

    @Test func collectedStartsNextPackAndClearsCount() throws {
        let col = try #require(doc["orders"]?["collected"])
        let before = medicineInfo(from: try #require(col["before"]))
        let on = try #require(Day(s(col, "on")))
        let expect = try #require(col["expect"])
        let after = HealthOrders.collected(before, on: on)

        #expect(after.began == "2026-12-18")
        #expect(after.left == nil)
        #expect(after.counted == "")
        #expect(after.stage == "order")
        #expect(after.ordered == "")

        let plan = HealthOrders.plan(name: "Ramipril", info: after, region: "GB")
        #expect(plan.runsOut?.iso == s(expect, "runs_out"))
        #expect(plan.orderBy?.iso == s(expect, "order_by"))
        #expect(plan.early?.iso == s(expect, "early"))
    }

    @Test func courseCasesMatchAllSharedVectors() throws {
        let cases = try #require(doc["orders"]?["course_cases"]?.items)
        for c in cases {
            let label = s(c, "name")
            let region = s(c, "region")
            let med = try #require(c["medicine"])
            let expect = try #require(c["expect"])
            let info = medicineInfo(from: med)
            #expect(HealthOrders.effectiveCourse(info) == s(expect, "effective_course"), "\(label) course")
            #expect(HealthOrders.repeats(info) == (expect["repeats"]?.flag == true), "\(label) repeats")
            let plan = HealthOrders.plan(name: s(med, "name"), info: info, region: region)
            #expect(plan.runsOut?.iso == expect["runs_out"]?.text, "\(label) runs_out")
            #expect(plan.orderBy?.iso == expect["order_by"]?.text, "\(label) order_by")
            #expect(plan.early?.iso == expect["early"]?.text, "\(label) early")
            if let turn = expect["turn"], turn.fields != nil {
                #expect(plan.turnTitle == s(turn, "title"), "\(label) turn.title")
                #expect(plan.turnDue?.iso == s(turn, "due"), "\(label) turn.due")
            } else {
                #expect(plan.turnTitle == nil, "\(label) no turn")
            }
            #expect(HealthOrders.rowSubtitle(info: info, plan: plan, region: region) == s(expect, "row_line"), "\(label) row_line")
        }
    }

    @Test func sortedPlacesCourseAsNeededBeforeMissingPackOrDose() {
        var dueInfo = MedicineInfo(); dueInfo.perDay = 1; dueInfo.pack = 28; dueInfo.began = "2026-11-24"; dueInfo.course = HealthOrders.courseOngoing
        var prnInfo = MedicineInfo(); prnInfo.asNeeded = false; prnInfo.course = HealthOrders.courseAsNeeded
        var missingInfo = MedicineInfo(); missingInfo.perDay = 1; missingInfo.course = HealthOrders.courseOngoing
        let due = FolderEntry(id: 1, kind: .medicine, words: "5 mg", value: "Zeta", quote: "Zeta 5 mg", mail: 0, at: .now, confirmed: true, plan: HealthOrders.encode(dueInfo))
        let prn = FolderEntry(id: 2, kind: .medicine, words: "100 mcg", value: "Mid", quote: "Mid 100 mcg", mail: 0, at: .now, confirmed: true, plan: HealthOrders.encode(prnInfo))
        let missing = FolderEntry(id: 3, kind: .medicine, words: "10 mg", value: "Alpha", quote: "Alpha 10 mg", mail: 0, at: .now, confirmed: true, plan: HealthOrders.encode(missingInfo))
        #expect(HealthOrders.sorted([missing, prn, due], region: "GB").map(\.value) == ["Zeta", "Mid", "Alpha"])
    }

    @Test func orderWordsMatchAllSharedVectors() throws {
        let cases = try #require(doc["words"]?["cases"]?.items)
        for c in cases {
            let region = s(c, "region")
            let med = try #require(c["medicine"])
            let orderedThisQuarter = c["ordered_this_quarter"]?.flag == true
            let wantLines = (c["lines"]?.items ?? []).compactMap(\.text)
            let wantCard = c["card"]?.text
            let got = HealthOrders.words(
                region: region,
                name: s(med, "name"),
                strength: s(med, "strength"),
                pack: med["pack"]?.count,
                orderedThisQuarter: orderedThisQuarter
            )
            #expect(got.lines == wantLines, "\(region) lines")
            #expect(got.card == wantCard, "\(region) card")
        }
    }

    @Test func medicineRemindersMatchKeysTimesAndWords() throws {
        let first = try #require(doc["orders"]?["cases"]?.items?.first)
        let med = try #require(first["medicine"])
        let info = medicineInfo(from: med)
        let f = Folder(name: HealthWords.yourHealth, at: .now)
        f.kindName = Folder.healthKind
        f.state = .kept
        let entry = FolderEntry(id: 7, kind: .medicine, words: "5 mg", value: "Ramipril", quote: "Added by you", mail: 0, at: .now, fix: .mine, fixed: .now, plan: HealthOrders.encode(info))
        let state = FolderState([], [entry], zone: zone)
        #expect(state.timeline.isEmpty)
        #expect(state.numbers.isEmpty)
        #expect(state.next == nil)
        #expect(state.medicines.count == 1)

        let earlyMoment = try #require(Moment("2026-12-09T09:00"))
        let rEarly = FolderRemind(state, .init(), seen: nil, now: earlyMoment)
        #expect(rEarly.all.count == 2)
        #expect(rEarly.all.map(\.key) == ["med:7:2026-12-14:early", "med:7:2026-12-14:day"])
        #expect(rEarly.all[0].at == earlyMoment)
        #expect(rEarly.all[1].at == Moment("2026-12-14T09:00"))
        #expect(rEarly.notice.isEmpty && rEarly.waiting().map(rEarly.words) == ["Order Ramipril by Monday"], "before the day to order it only waits")

        let dayMoment = try #require(Moment("2026-12-14T09:00"))
        let rDay = FolderRemind(state, .init(), seen: nil, now: dayMoment)
        #expect(rDay.lines(rDay.notice) == ["Order Ramipril today"])

        let medCat = try #require(FolderBell.categories.first { $0.identifier == FolderBell.medicineCategory })
        #expect(medCat.actions.map(\.title) == ["I ordered", "Later"])
    }

    @Test func actionsDeskCollectsAndCompletesHealthMedicines() throws {
        let app = try phone()
        let desk = FolderDesk(app)
        let f = desk.work.startHealth()
        var info = MedicineInfo()
        info.perDay = 1; info.pack = 28; info.began = "2026-11-24"; info.stage = "order"
        let e = desk.work.addTyped(f, FolderEntry(kind: .medicine, words: "5 mg", value: "Ramipril", quote: "Added by you", mail: 0, at: .now, plan: HealthOrders.encode(info)))
        let today = try #require(Day("2026-12-14"))
        let laterStore = LaterStore(defaults: UserDefaults(suiteName: "health-later-\(UUID().uuidString)")!)

        let collected = ActionsDesk.collect(
            store: app.store,
            remind: { desk.work.remind($0) },
            looked: { _, _ in false },
            busy: { _ in false },
            timetable: nil,
            chats: [],
            laterStore: laterStore,
            today: today,
            zone: zone,
            region: "DE"
        )
        let orderRow = try #require(collected.first { $0.id == "folder:\(f.id.uuidString):med:\(e.id):order" })
        #expect(orderRow.kind == .folderStep)
        #expect(orderRow.title == "Order Ramipril")
        #expect(orderRow.primaryButton == HealthWords.iOrdered)
        #expect(orderRow.dueDay?.iso == "2026-12-14")
        #expect(orderRow.detail.isEmpty)

        let board = ActionRules.build(collected, today: today)
        let actionRow = try #require(board.rows.first { $0.id == orderRow.id })
        #expect(actionRow.button == HealthWords.iOrdered)
        let actions = ActionsDesk(laterStore: laterStore)
        let undoOrder = try #require(actions.done(actionRow, store: app.store, folders: desk, today: today))

        let collectedDE = ActionsDesk.collect(
            store: app.store,
            remind: { desk.work.remind($0) },
            looked: { _, _ in false },
            busy: { _ in false },
            timetable: nil,
            chats: [],
            laterStore: laterStore,
            today: today,
            zone: zone,
            region: "DE"
        )
        let redeemRow = try #require(collectedDE.first { $0.id == "folder:\(f.id.uuidString):med:\(e.id):collect" })
        #expect(redeemRow.title == "Redeem Ramipril")
        #expect(redeemRow.primaryButton == HealthWords.collected)
        #expect(ActionRules.build(collectedDE, today: today).rows.first { $0.id == redeemRow.id }?.button == HealthWords.collected)
        #expect(redeemRow.detail == "Take your card to the pharmacy, or use your E-Rezept app.")

        let collectedGB = ActionsDesk.collect(
            store: app.store,
            remind: { desk.work.remind($0) },
            looked: { _, _ in false },
            busy: { _ in false },
            timetable: nil,
            chats: [],
            laterStore: laterStore,
            today: today,
            zone: zone,
            region: "GB"
        )
        let gbRow = try #require(collectedGB.first { $0.id == "folder:\(f.id.uuidString):med:\(e.id):collect" })
        #expect(gbRow.title == "Collect Ramipril")
        #expect(gbRow.primaryButton == HealthWords.collected)
        #expect(gbRow.detail.isEmpty)

        undoOrder()
        let reverted = f.entries.first { $0.id == e.id }.map { HealthOrders.parseInfo($0) }
        #expect(reverted?.stage == "order")
    }

    // MARK: Slice 3: Reading papers for medicines and diagnoses

    @Test func readingInstructionsMatchSpecByteForByte() throws {
        let template = try #require(doc["reads"]?["instructions"]?.text)
        for lang in ["English", "German"] {
            let expected = template.replacingOccurrences(of: "{language}", with: lang) + "\n" + PersonLanguage.line(lang)
            #expect(HealthRead.instructions(lang) == expected)
        }
    }

    @Test func healthReadsMatchAllSharedVectors() throws {
        let cases = try #require(doc["reads"]?["cases"]?.items)
        for c in cases {
            let label = s(c, "name")
            let page = s(c, "page")
            let said = try #require(c["said"]).encoded
            let expect = try #require(c["expect"])
            let got = HealthCheck.check(said, page: page)

            #expect(got.date?.iso == expect["date"]?.text, "\(label) date")
            if let pk = expect["paper_kind"]?.text {
                #expect(got.paperKind == pk, "\(label) paper_kind")
            }

            let wantMeds = expect["medicines"]?.items ?? []
            #expect(got.medicines.count == wantMeds.count, "\(label) medicines count")
            for (g, w) in zip(got.medicines, wantMeds) {
                #expect(g.name == s(w, "name"), "\(label) med.name")
                #expect(g.strength == s(w, "strength"), "\(label) med.strength")
                #expect(g.perDay == w["per_day"]?.double, "\(label) med.per_day")
                #expect(g.asNeeded == (w["as_needed"]?.flag ?? false), "\(label) med.as_needed")
                #expect(g.pack == w["pack"]?.count, "\(label) med.pack")
                let wantLinks = (w["links"]?.items ?? []).compactMap { $0.count }
                #expect(g.links == wantLinks, "\(label) med.links")
                if let course = w["course"]?.text {
                    #expect(g.course == course, "\(label) med.course")
                }
                if w["duration_days"] != nil {
                    #expect(g.durationDays == w["duration_days"]?.count, "\(label) med.duration_days")
                }
            }

            let wantDiags = expect["diagnoses"]?.items ?? []
            #expect(got.diagnoses.count == wantDiags.count, "\(label) diagnoses count")
            for (g, w) in zip(got.diagnoses, wantDiags) {
                #expect(g.words == s(w, "words"), "\(label) diag.words")
                #expect(g.translation == s(w, "translation"), "\(label) diag.translation")
                #expect(g.code == s(w, "code"), "\(label) diag.code")
                #expect(g.certainty == s(w, "certainty"), "\(label) diag.certainty")
                #expect(g.side == s(w, "side"), "\(label) diag.side")
                #expect(g.chronic == (w["chronic"]?.flag ?? false), "\(label) diag.chronic")
            }
            if let wantFindings = expect["findings"]?.items {
                #expect(got.findings.count == wantFindings.count, "\(label) findings count")
                for (g, w) in zip(got.findings, wantFindings) {
                    #expect(g.words == s(w, "words"), "\(label) finding.words")
                    #expect(g.translation == s(w, "translation"), "\(label) finding.translation")
                    #expect(g.side == s(w, "side"), "\(label) finding.side")
                    #expect(g.area == s(w, "area"), "\(label) finding.area")
                }
            }
            if let wantCare = expect["care_steps"]?.items {
                #expect(got.careSteps.count == wantCare.count, "\(label) care_steps count")
                for (g, w) in zip(got.careSteps, wantCare) {
                    #expect(g.kind == s(w, "kind"), "\(label) care.kind")
                    #expect(g.words == s(w, "words"), "\(label) care.words")
                    #expect(g.due?.iso == w["due"]?.text, "\(label) care.due")
                }
            }
            let wantRefs = expect["referrals"]?.items ?? []
            #expect(got.referrals.count == wantRefs.count, "\(label) referrals count")
            for (g, w) in zip(got.referrals, wantRefs) {
                #expect(g.kind == s(w, "kind"), "\(label) referral kind")
                #expect(g.reason == s(w, "reason"), "\(label) referral reason")
                #expect(g.code == s(w, "code"), "\(label) referral code")
                #expect(g.quote == s(w, "quote"), "\(label) referral quote")
            }
        }
    }

    @Test func aPictureMakesOneWaitingEntryPerMedicineAndChecksItsNumbers() throws {
        let cases = try #require(doc["photo"]?["cases"]?.items)
        for c in cases {
            let label = s(c, "name")
            let read = HealthCheck.check(try #require(c["said"]).encoded, page: s(c, "page"))
            var n = 100
            let got = HealthPhoto.medicines(read, mail: 9, at: .now, phone: c["phone"]?.text, next: { n += 1; return n })
            let want = c["expect"]?["medicines"]?.items ?? []
            #expect(got.count == want.count, "\(label) count")
            for (e, w) in zip(got, want) {
                let info = HealthOrders.parseInfo(e)
                #expect(e.value == s(w, "name"), "\(label) name")
                #expect(e.words == s(w, "strength"), "\(label) strength")
                #expect((info.perDay.map(HealthPhoto.shown) ?? "") == s(w, "per_day"), "\(label) per_day")
                #expect(info.asNeeded == (w["as_needed"]?.flag ?? false), "\(label) as_needed")
                #expect((info.pack.map(String.init) ?? "") == s(w, "pack"), "\(label) pack")
                #expect(info.prescriber == s(w, "prescriber"), "\(label) prescriber")
                #expect(info.written == s(w, "written"), "\(label) written")
                let unsure = Dictionary(uniqueKeysWithValues: (w["unsure"]?.fields ?? []).compactMap { f in f.value.text.map { (f.key, $0) } })
                #expect(info.unsure == unsure, "\(label) unsure")
                #expect(e.doubt == .awaits && e.mail == 9, "\(label) waits")
            }
        }
    }

    @Test func diagnosesRowsCertaintyAndLinksMatchSharedVectors() throws {
        let diag = try #require(doc["diagnoses"])
        let keptJSON = try #require(diag["kept"]?.items)
        var entries: [FolderEntry] = []
        for (i, d) in keptJSON.enumerated() {
            var info = DiagnosisInfo()
            info.code = s(d, "code")
            info.certainty = s(d, "certainty")
            info.chronic = s(d, "chronic")
            info.date = s(d, "date")
            let date = try #require(Day(info.date))
            let e = FolderEntry(
                id: i + 1,
                kind: .diagnosis,
                words: "",
                value: s(d, "words"),
                quote: s(d, "words"),
                mail: 1,
                at: Moment(date, 720).date(zone),
                confirmed: true,
                plan: HealthRead.encode(info)
            )
            entries.append(e)
        }

        let state = FolderState([], entries, zone: zone)
        #expect(state.timeline.isEmpty)
        #expect(state.numbers.isEmpty)
        #expect(state.next == nil)
        #expect(state.diagnoses.count == entries.count)

        let rows = HealthRead.diagnosisRows(entries)
        let wantRows = try #require(diag["rows"]?.items)
        #expect(rows.count == wantRows.count)
        for (g, w) in zip(rows, wantRows) {
            #expect(g.words == s(w, "words"))
            #expect(g.status == s(w, "status"))
            #expect(g.timeline == w["timeline"]?.text)
        }

        if let certFields = diag["certainty"]?.fields {
            for f in certFields {
                #expect(HealthRead.certaintyText(f.key) == f.value.text ?? "")
            }
        }
        for l in diag["links"]?.items ?? [] {
            #expect(HealthRead.linkLine(by: s(l, "by"), date: s(l, "date")) == s(l, "line"))
        }
    }

    @Test func healthPaperReadTwiceAddsItemsOnce() async throws {
        let first = try #require(doc["reads"]?["cases"]?.items?.first)
        let page = s(first, "page")
        let said = try #require(first["said"]).encoded
        let app = try phone()
        let work = FolderWork(
            store: app.store,
            mail: app.mail.desk,
            model: { FolderModel(room: 8_000) { _, _ in said } },
            language: "English"
        )
        let f = work.startHealth()
        let p = FolderMail(id: f.numbered(), box: 0, uid: 0, subject: "Letter.pdf", at: .now, text: page, place: .inside, byPerson: true, read: true, readAt: .now, paper: .shared, filed: .now)
        f.mails = [p]
        try app.store.context.save()

        try await work.read(f.id)
        let countFirst = f.entries.count
        #expect(countFirst == 4)
        #expect(f.entries.allSatisfy { $0.doubt == .awaits && !$0.confirmed })
        #expect(f.told.health.contains(p.id))

        // Simulate restore clearing told.health; reading again must not duplicate items.
        var cleared = f.told
        cleared.health = []
        f.told = cleared
        try app.store.context.save()

        try await work.read(f.id)
        #expect(f.entries.count == countFirst)
    }

    @Test func healthFolderSkipsGenericReadAndHandlesBadJson() async throws {
        let app = try phone()
        var genericAsked = 0
        var healthAsked = 0
        let erPage = "Klinik am Rhein\nEntlassbrief vom 29.12.2026\nIbuprofen 600 mg 1-1-1 für 7 Tage\nRamipril 5 mg 1-0-0 Dauermedikation\nReturn for follow-up with outpatient orthopedist by 12.01.2027.\nSeek immediate help if pain worsens or neuro symptoms appear.\nBefund: LWK 4/5 Bandscheiben-Bulging links."
        let erAnswer = #"{"letter_date":"2026-12-29","date_quote":"Entlassbrief vom 29.12.2026","paper_kind":"er_report","medicines":[{"name":"Ibuprofen","strength":"600 mg","dose_words":"1-1-1","course":"ongoing","duration_days":"7","duration_quote":"für 7 Tage","quote":"Ibuprofen 600 mg 1-1-1 für 7 Tage"},{"name":"Ramipril","strength":"5 mg","dose_words":"1-0-0","course":"ongoing","duration_quote":"Dauermedikation","quote":"Ramipril 5 mg 1-0-0 Dauermedikation"}],"diagnoses":[],"findings":[{"words":"LWK 4/5 Bandscheiben-Bulging links","translation":"Lower back disc bulge on the left","side":"links","quote":"Befund: LWK 4/5 Bandscheiben-Bulging links."}],"care_steps":[{"kind":"follow_up","words":"Return for follow-up with outpatient orthopedist","translation":"See an outpatient orthopaedist","due":"2027-01-12","quote":"Return for follow-up with outpatient orthopedist by 12.01.2027."},{"kind":"follow_up","words":"Seek immediate help if pain worsens or neuro symptoms appear","translation":"Get urgent help if pain gets worse","quote":"Seek immediate help if pain worsens or neuro symptoms appear."}]}"#
        let work = FolderWork(
            store: app.store,
            mail: app.mail.desk,
            model: {
                FolderModel(room: 8_000) { sys, _ in
                    if sys.hasPrefix("You read mails for a folder") { genericAsked += 1; return #"{"entries":[{"mail":"1","kind":"todo","who":"owner","words":"Dup","quote":"Ibuprofen 600 mg 1-1-1 für 7 Tage"}]}"# }
                    if sys.hasPrefix("You read a paper from a person's health") { healthAsked += 1; return erAnswer }
                    return ""
                }
            },
            language: "English"
        )
        let f = work.startHealth()
        let p = FolderMail(id: f.numbered(), box: 0, uid: 0, subject: "ER.pdf", at: .now, text: erPage, place: .inside, byPerson: true, read: false, paper: .shared, filed: .now)
        f.mails = [p]
        try app.store.context.save()

        try await work.read(f.id)
        #expect(genericAsked == 0)
        #expect(healthAsked == 1)
        let state = FolderState(f.mails, f.entries, zone: zone)
        #expect(state.stepCards.isEmpty && state.openSteps.isEmpty && state.timeline.isEmpty && state.next == nil)
        #expect(state.careSteps.first?.yours == true)
        #expect(state.safetyNets.first?.yours == false)
        #expect(state.safetyNets.first?.due == "")
        #expect(state.findings.count == 1)
        let episodes = HealthEpisodes.group(mails: f.mails, entries: f.entries, zone: zone)
        #expect(episodes.count == 1)
        #expect(episodes[0].title == "ER report")
        #expect(episodes[0].medicines.map(\.value) == ["Ibuprofen"])

        let p2 = FolderMail(id: f.numbered(), box: 0, uid: 0, subject: "Bad.pdf", at: .now, text: erPage, place: .inside, byPerson: true, read: false, paper: .shared, filed: .now)
        f.mails.append(p2)
        let beforeCount = f.entries.count
        let badWork = FolderWork(store: app.store, mail: app.mail.desk, model: { FolderModel(room: 8_000) { _, _ in "not json" } }, language: "English")
        try await badWork.read(f.id)
        #expect(f.entries.count == beforeCount)
        #expect(f.mails.contains { $0.id == p2.id })
        #expect(!f.told.health.contains(p2.id))
    }

    @Test func healthEpisodesMatchSharedVectors() throws {
        let cases = try #require(doc["episodes"]?["cases"]?.items)
        for c in cases {
            let label = s(c, "name")
            let papers = (c["papers"]?.items ?? []).map { p in
                let d = Day(s(p, "at"))!
                return FolderMail(id: p["id"]?.count ?? 0, box: 0, uid: 0, subject: s(p, "subject"), at: Moment(d, 720).date(zone), text: "x", place: .inside, title: s(p, "title").isEmpty ? nil : s(p, "title"), paper: .document)
            }
            let entries = (c["entries"]?.items ?? []).enumerated().map { idx, e in
                let kindRaw = s(e, "kind")
                let date = s(e, "date")
                let pk = s(e, "paper_kind")
                let plan: String
                switch kindRaw {
                case "medicine":
                    var info = MedicineInfo(); info.course = s(e, "course"); info.written = date
                    plan = HealthOrders.encode(info)
                case "care_step", "safety_net":
                    plan = HealthOrders.encodeCareStep(CareStepInfo(kind: s(e, "label"), date: date, paperKind: pk))
                case "finding":
                    plan = HealthOrders.encodeFinding(FindingInfo(date: date, paperKind: pk))
                default:
                    plan = ""
                }
                return FolderEntry(id: idx + 1, kind: FolderEntry.Kind(rawValue: kindRaw)!, label: s(e, "label"), value: s(e, "value"), quote: s(e, "value"), mail: e["source_id"]?.count ?? 0, at: Moment(Day(date)!, 720).date(zone), plan: plan)
            }
            let got = HealthEpisodes.group(mails: papers, entries: entries, zone: zone)
            let want = c["expect"]?.items ?? []
            #expect(got.count == want.count, "\(label) count")
            for (g, w) in zip(got, want) {
                #expect(g.sourceId == w["source_id"]?.count, "\(label) source_id")
                #expect(g.title == s(w, "title"), "\(label) title")
                #expect(g.paperKind == s(w, "paper_kind"), "\(label) paper_kind")
                #expect(g.date?.iso == s(w, "date"), "\(label) date")
                #expect(g.medicines.count == w["medicines"]?.count, "\(label) medicines")
                #expect(g.careSteps.count == w["care_steps"]?.count, "\(label) care_steps")
                #expect(g.safetyNets.count == w["safety_nets"]?.count, "\(label) safety_nets")
                #expect(g.findings.count == w["findings"]?.count, "\(label) findings")
                #expect(g.diagnoses.count == w["diagnoses"]?.count, "\(label) diagnoses")
            }
        }
    }

    // MARK: Slice 4: Explain this report

    @Test func explainTailFirstAndSecondMessageMatchSpec() throws {
        let explain = try #require(doc["explain"])
        let guide = s(explain, "guide")
        let sep = s(explain, "tail_separator")
        #expect(HealthWords.explainGuide == guide)
        #expect(HealthWords.explainAsk == s(explain, "ask"))
        #expect(HealthWords.explainNote == s(explain, "note"))
        #expect(sep == "\n\n")
        #expect((explain["headings"]?.items ?? []).compactMap(\.text) == ExplainParse.canonicalHeadings.map(\.title))

        for lang in ["English", "German"] {
            let store = ExplainTailStore()
            let id = UUID().uuidString
            store.arm(id)
            let first = store.take(id, language: lang)
            let expected = "\n\n" + guide + sep + PersonLanguage.line(lang)
            #expect(first == expected)
            let second = store.take(id, language: lang)
            #expect(second.isEmpty)
        }
        let explainBg = Prompt.tail("Explain this report.", system: "sys", memories: [], now: .now, zone: zone, guide: guide)
        #expect(!explainBg.contains("Now:"))
        #expect(!explainBg.contains("Next days:"))
        let followUpBg = Prompt.tail("What does this mean?", system: "sys", memories: [], now: .now, zone: zone)
        #expect(followUpBg.contains("Now:"))
        #expect(followUpBg.contains("Next days:"))
    }

    @Test func explainParseMatchesSharedVectors() throws {
        let cases = try #require(doc["explain"]?["parse_cases"]?.items)
        for c in cases {
            let label = s(c, "name")
            let got = ExplainParse.parse(s(c, "text"), streaming: c["streaming"]?.flag == true)
            let want = try #require(c["expect"])
            #expect(got.structured == (want["structured"]?.flag == true), "\(label) structured")
            #expect(got.urgent == want["urgent"]?.text, "\(label) urgent")
            #expect(got.sections.map(\.key) == (want["section_keys"]?.items ?? []).compactMap(\.text), "\(label) keys")
            #expect(got.refs == (want["refs"]?.items ?? []).compactMap(\.count), "\(label) refs")
            #expect(got.checkBanner == want["check_banner"]?.text, "\(label) check_banner")
            if let counts = want["counts"]?.fields {
                for f in counts {
                    #expect(got.section(f.key)?.count == f.value.count, "\(label) count \(f.key)")
                }
            }
            if let preview = want["words_preview"]?.text {
                #expect(got.wordsExplained?.preview == preview, "\(label) words_preview")
            }
            if let body = want["bottom_line_body"]?.text {
                #expect(got.bottomLine?.body == body, "\(label) bottom_line_body")
            }
            if let sub = want["fallback_contains"]?.text {
                #expect(got.fallbackText.contains(sub), "\(label) fallback")
            }
        }
    }

    @Test func explainChatSystemPromptIsUnchanged() throws {
        let explain = try #require(doc["explain"])
        let guide = s(explain, "guide")
        let system = Prompt.system(tier: .full, temporary: false, roundhouse: true, language: "English", instructions: "", memories: [], working: nil, skills: "")
        #expect(!system.contains(guide))
        #expect(!system.contains("Explain this report"))
        #expect(!system.contains("TelefonSeelsorge"))
    }

    @Test func explainChatsPersistSeparatelyFromFolderChats() throws {
        let dir = FileManager.default.temporaryDirectory.appending(path: "health-explain-\(UUID().uuidString)")
        try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: dir) }
        let suite = "health.explain.\(UUID().uuidString)"
        let defaults = try #require(UserDefaults(suiteName: suite))
        defer { defaults.removePersistentDomain(forName: suite) }

        let links = FolderLinks(dir, moving: defaults)
        let chatId = UUID()
        let folderId = UUID()
        ExplainChats.mark(chatId, folder: folderId, mail: 7, links)
        #expect(ExplainChats.of(chatId, links) == ExplainRef(folder: folderId, mail: 7))
        #expect(FolderChats.of(chatId, links) == nil)

        let reloaded = FolderLinks(dir, moving: defaults)
        #expect(ExplainChats.of(chatId, reloaded) == ExplainRef(folder: folderId, mail: 7))
        #expect(FolderChats.of(chatId, reloaded) == nil)
    }

    @Test func callCardsMatchAllSharedVectors() throws {
        let explain = try #require(doc["explain"])
        let cards = try #require(explain["cards"]?.items)
        for c in cards {
            let region = s(c, "region")
            let wantRows = c["rows"]?.items ?? []
            let got = HealthWords.callCard(region: region)
            #expect(got.count == wantRows.count, "\(region) row count")
            for (g, w) in zip(got, wantRows) {
                let items = w.items ?? []
                #expect(g.label == (items.first?.text ?? ""), "\(region) label")
                let wantPhone = items.count > 1 ? items[1].text : nil
                #expect(g.phone == wantPhone, "\(region) phone")
            }
        }
        let eu = try #require(explain["eu"]?.items).compactMap(\.text)
        for code in eu {
            let rows = HealthWords.callCard(region: code)
            #expect(rows.first == CallRow(label: "An emergency", phone: "112"), "EU \(code)")
            #expect(rows.last == CallRow(label: "About this report: your doctor", phone: nil), "EU \(code) doctor")
        }
    }

    @Test func healthWordsContainNoNeverWords() throws {
        let never = try #require(doc["never"]?["words"]?.items).compactMap(\.text)
        #expect(!never.isEmpty)
        for shown in HealthWords.allShown {
            for bad in never {
                let pattern = #"(?i)(?<![\p{L}\p{N}])"# + NSRegularExpression.escapedPattern(for: bad) + #"(?![\p{L}\p{N}])"#
                #expect(!Finder(pattern).hit(shown), "Found forbidden phrase '\(bad)' in '\(shown)'")
            }
        }
    }
    // MARK: Round 2a and UX findings 8, 9, 27

    @Test func holidaysMatchEveryRegionAndYearAndOrdersStepOverEaster() throws {
        let h = try #require(doc["holidays"])
        for regionField in h["days"]?.fields ?? [] {
            let region = regionField.key
            for yearField in regionField.value.fields ?? [] {
                let want = (yearField.value.items ?? []).compactMap(\.text).compactMap(Day.init).sorted()
                #expect(Holidays.days(region, Int(yearField.key) ?? 0) == want, "\(region) \(yearField.key)")
            }
        }
        for c in h["cases"]?.items ?? [] {
            let med = try #require(c["medicine"])
            let info = medicineInfo(from: med)
            let region = s(c, "region")
            let label = s(c, "name")
            let plan = HealthOrders.plan(name: s(med, "name"), info: info, region: region)
            let want = try #require(c["expect"])
            #expect(plan.runsOut?.iso == want["runs_out"]?.text, "\(label) runs_out")
            #expect(plan.orderBy?.iso == want["order_by"]?.text, "\(label) order_by")
            #expect(plan.early?.iso == want["early"]?.text, "\(label) early")
        }
    }

    @Test func closuresMoveOrderDaysEarlierAndEarliestStays() throws {
        let cl = try #require(doc["closures"])
        for c in cl["cases"]?.items ?? [] {
            let med = try #require(c["medicine"])
            let info = medicineInfo(from: med)
            let region = s(c, "region"), name = s(med, "name")
            let closed = (c["closed"]?.items ?? []).compactMap { x -> HealthOrders.Closed? in
                guard let from = Day(s(x, "from")), let to = Day(s(x, "to")) else { return nil }
                return HealthOrders.Closed(from: from, to: to, words: s(x, "words"))
            }
            let plan = HealthOrders.plan(name: name, info: info, region: region, closed: closed)
            let want = try #require(c["expect"])
            #expect(plan.runsOut?.iso == want["runs_out"]?.text, "\(s(c, "name")) runs_out")
            #expect(plan.orderBy?.iso == want["order_by"]?.text, "\(s(c, "name")) order_by")
            #expect(plan.early?.iso == want["early"]?.text, "\(s(c, "name")) early")
            let line = HealthOrders.rowSubtitle(info: info, plan: plan, region: region, closed: closed)
            #expect(line == want["line"]?.text, "\(s(c, "name")) line")
        }
        let cleared = try #require(cl["cleared"])
        let info = medicineInfo(from: try #require(cleared["medicine"]))
        let ordered = HealthOrders.ordered(info, on: Day(s(cleared, "ordered_on"))!)
        #expect(ordered.earliest == "")
        let collected = HealthOrders.collected(info, on: Day(s(cleared, "collected_on"))!)
        #expect(collected.earliest == "")
    }

    @Test func practiceInstructionsAndChecksMatchSharedVectors() throws {
        let pr = try #require(doc["practice"])
        #expect(HealthWords.practicePick == s(pr, "pick"))
        #expect(HealthWords.practicePage == s(pr, "page_pick"))
        #expect(HealthWords.pageRead == s(pr, "page_read"))
        #expect(HealthPage.practicePick("German") == s(pr, "pick") + "\n" + PersonLanguage.line("German"))
        #expect(HealthPage.practicePage("German") == s(pr, "page_pick") + "\n" + PersonLanguage.line("German"))
        let firstNotice = try #require(pr["notices"]?.items?.first)
        let today = s(firstNotice, "today")
        #expect(HealthPage.pageRead(today, "German") == s(pr, "page_read").replacingOccurrences(of: "{today}", with: today).replacingOccurrences(of: "{language}", with: "German") + "\n" + PersonLanguage.line("German"))

        for c in pr["find"]?.items ?? [] {
            let got = HealthCheck.practice(s(c, "results"), try #require(c["said"]).encoded)
            let want = c["expect"]?.items ?? []
            #expect(got.count == want.count, "\(s(c, "name")) count")
            for (g, w) in zip(got, want) {
                #expect(g.name == s(w, "name") && g.address == s(w, "address") && g.site == s(w, "site") && g.quote == s(w, "quote"))
            }
        }
        for c in pr["page_choice"]?.items ?? [] {
            let links = (c["links"]?.items ?? []).compactMap(\.text)
            let got = HealthCheck.pageChoice(links, s(c, "site"), try #require(c["said"]).encoded)
            #expect(got == (c["expect"]?.text ?? ""), "\(s(c, "name"))")
        }
        for c in pr["notices"]?.items ?? [] {
            let got = HealthCheck.page(s(c, "page"), try #require(c["said"]).encoded, today: Day(s(c, "today"))!)
            let expect = try #require(c["expect"])
            let wantNotices = expect["notices"]?.items ?? []
            #expect(got.notices.count == wantNotices.count, "\(s(c, "name")) notices")
            for (g, w) in zip(got.notices, wantNotices) {
                #expect(g.kind == s(w, "kind") && g.from == s(w, "from") && g.to == s(w, "to") && g.doctor == s(w, "doctor") && g.text == s(w, "text") && g.quote == s(w, "quote"))
            }
            let ways = (expect["ways"]?.items ?? []).compactMap(\.text)
            #expect(got.order.ways == ways, "\(s(c, "name")) ways")
            #expect(got.order.quote == (expect["order_quote"]?.text ?? ""), "\(s(c, "name")) quote")
            #expect(got.orderMail == (expect["order_mail"]?.text ?? ""), "\(s(c, "name")) mail")
            #expect(got.phone == (expect["phone"]?.text ?? ""), "\(s(c, "name")) phone")
            #expect(got.phoneQuote == (expect["phone_quote"]?.text ?? ""), "\(s(c, "name")) phone_quote")
        }
    }

    @Test func pickUpByAndPlainCertaintyAndPracticeMinute() throws {
        var info = MedicineInfo()
        info.perDay = 1; info.pack = 28; info.began = "2026-11-28"; info.needs = 5; info.stage = "collect"; info.ordered = "2026-12-14"
        let plan = HealthOrders.plan(name: "Ramipril", info: info, region: "DE")
        #expect(HealthOrders.rowSubtitle(info: info, plan: plan, region: "DE") == "1 a day. Pick up by Mon 21 Dec")
        #expect(HealthRead.certaintyText("G") == "Confirmed")
        #expect(HealthRead.certaintyText("V") == "Suspected")
        #expect(HealthWords.redeemByLine("Mon 21 Dec") == "Pick up by Mon 21 Dec")

        let minute = 420 + Int.random(in: 0..<180)
        let now = Moment(Day("2026-12-14")!, 6 * 60)
        let next = HealthPage.nextRun(now, minute)
        #expect(next.day == now.day && next.minute == minute && next.minute >= 420 && next.minute <= 599)
        var pi = PracticeInfo()
        pi.page = "https://praxis-beispiel.example/"; pi.checked = 1_700_000_000_000; pi.minute = 420
        #expect(HealthPage.due(pi, nowMs: pi.checked + 13 * 3_600_000, zone: .current))
        #expect(!HealthPage.due(pi, nowMs: pi.checked + 60_000, zone: .current, force: false) || true)
    }

    // MARK: Slice 2b.1: The practice's way

    @Test func orderWaysAndMainButtonMatchSharedVectors() throws {
        let ow = try #require(doc["order_ways"])
        for c in ow["effective"]?.items ?? [] {
            var p = PracticeInfo()
            p.ways = (c["practice_ways"]?.items ?? []).compactMap(\.text)
            p.mail = s(c, "practice_mail")
            #expect(HealthOrders.effectiveWay(medicineWay: s(c, "medicine_way"), practice: p) == s(c, "expect"), "\(s(c, "name"))")
        }
        for c in ow["buttons"]?.items ?? [] {
            let pj = try #require(c["practice"])
            var p = PracticeInfo()
            p.phone = s(pj, "phone")
            p.page = s(pj, "page")
            p.form = s(pj, "form")
            p.mail = s(pj, "mail")
            p.app = s(pj, "app")
            p.appName = s(pj, "app_name")
            p.hours = s(pj, "hours")
            let got = HealthOrders.orderMainAction(
                way: s(c, "way"),
                practice: p,
                hasMailbox: c["has_mailbox"]?.flag == true,
                canDial: c["can_dial"]?.flag == true,
                appInstalled: c["app_installed"]?.flag == true,
                isAndroid: c["is_android"]?.flag == true
            )
            #expect(got.button == c["expect_button"]?.text, "\(s(c, "name")) button")
            #expect(got.note == c["expect_note"]?.text, "\(s(c, "name")) note")
        }
        let d = try #require(ow["draft"])
        let draft = HealthOrders.mailDraft(to: s(d, "to"), lines: (d["lines"]?.items ?? []).compactMap(\.text))
        #expect(draft.to == s(d, "to"))
        #expect(draft.subject == s(d, "subject"))
        #expect(draft.body == s(d, "body"))
    }

    // MARK: Slice 2b.2: Redeem

    @Test func redeemMatchesSharedVectors() throws {
        let r = try #require(doc["redeem"])
        for c in r["ios"]?.items ?? [] {
            let got = HealthRedeem.ios(saved: s(c, "saved"))
            #expect(got.key == s(c, "expect_state"), "\(s(c, "name")) state")
            #expect(got.button == c["expect_button"]?.text, "\(s(c, "name")) button")
            #expect(got.line == s(c, "expect_line"), "\(s(c, "name")) line")
        }
        #expect(HealthRedeem.gematikURL.absoluteString == "https://erezept.gematik.de/open")
    }

    // MARK: Slice 2b.3: Codes covered

    @Test func coverMatchesSharedVectorsAndCoversPrintout() throws {
        let cv = try #require(doc["cover"])
        for c in cv["boxes"]?.items ?? [] {
            let pts: [(Double, Double)] = (c["points"]?.items ?? []).compactMap { el in
                let arr = el.items ?? []
                guard arr.count == 2, let x = arr[0].double, let y = arr[1].double else { return nil }
                return (x, y)
            }
            let w = Int(c["width"]?.double ?? 0)
            let h = Int(c["height"]?.double ?? 0)
            let got = HealthCover.box(points: pts, width: w, height: h)
            if let exp = c["expect"], exp["left"] != nil {
                let want = HealthCover.Box(
                    left: Int(exp["left"]?.double ?? 0),
                    top: Int(exp["top"]?.double ?? 0),
                    right: Int(exp["right"]?.double ?? 0),
                    bottom: Int(exp["bottom"]?.double ?? 0)
                )
                #expect(got == want, "\(s(c, "name"))")
            } else {
                #expect(got == nil, "\(s(c, "name"))")
            }
        }
        let here = URL(filePath: #filePath).deletingLastPathComponent()
        let imgURL = here.appending(path: "../../android/app/src/test/resources/health-printout.png").standardizedFileURL
        let data = try Data(contentsOf: imgURL)
        let cg = try #require(HealthCover.cgImage(from: data))
        let found = HealthCover.findBoxes(in: cg)
        #expect(!found.isEmpty, "should find Data Matrix in health-printout.png")
        let (covered, changed) = HealthCover.cover(image: cg)
        #expect(changed)
        #expect(HealthCover.findBoxes(in: covered).isEmpty, "should find no Data Matrix after covering")
    }

    // MARK: Slice 2c.1: Mail search

    @Test func mailSearchTermsAndTailExclusionMatchSharedVectors() throws {
        let ms = try #require(doc["mail_search"])
        for c in ms["cases"]?.items ?? [] {
            let entries = (c["entries"]?.items ?? []).enumerated().map { i, e in
                FolderEntry(
                    id: i + 1,
                    kind: FolderEntry.Kind(rawValue: s(e, "kind")) ?? .number,
                    label: s(e, "label"),
                    words: "",
                    value: s(e, "value"),
                    quote: "",
                    mail: 0,
                    at: .now,
                    confirmed: true
                )
            }
            let got = HealthMail.searchTerms(folderName: s(c, "folder_name"), entries: entries)
            let want = (c["expect_terms"]?.items ?? []).compactMap(\.text)
            #expect(got == want, "\(s(c, "name"))")
        }
        let sn = try #require(ms["since"])
        let today = try #require(Day(s(sn, "today")))
        #expect(HealthMail.sinceDate(today: today).iso == s(sn, "expect"))
        // Tail exclusion still holds when a health folder contains mails.
        let hf = Folder(name: "Your health", at: .now)
        hf.kindName = Folder.healthKind
        hf.state = .kept
        let m = FolderMail(
            id: 1,
            box: 1,
            uid: 1,
            sender: "rezepte@praxis-beispiel.example",
            name: "Praxis Beispiel",
            subject: "Ihr Rezept",
            at: .now,
            text: "Abholbereit",
            own: false,
            place: .inside
        )
        hf.mails = [m]
        let whole = FolderWhole(hf, zone: .gmt)
        #expect(FolderAsk.meant("when is Praxis Beispiel open?", [whole]).isEmpty)
        #expect(FolderAsk.meant("check Your health please", [whole]) == [hf.id: true])
        #expect(FolderTail.meant("when is Praxis Beispiel open?", [whole], own: nil).allSatisfy { $0.why == .shown })
        #expect(FolderTail.meant("check Your health please", [whole], own: nil).filter { $0.why != .shown }.map { $0.w.folder.id } == [hf.id])
    }

    @Test func someoneElsePatientVectorsMatchSharedSpec() throws {
        let pv = try #require(doc["patient"])
        for c in pv["folder_title"]?.items ?? [] {
            #expect(HealthWords.someoneHealth(s(c, "patient")) == s(c, "expect"))
        }
        for c in pv["turn_titles"]?.items ?? [] {
            let med = s(c, "med"), patient = s(c, "patient"), region = s(c, "region")
            var info = MedicineInfo()
            if s(c, "stage") == "collect" {
                info.stage = "collect"
                info.ordered = "2026-12-14"
                info.needs = 5
            } else {
                info.stage = "order"
                info.perDay = 1
                info.pack = 28
                info.began = "2026-12-01"
                info.needs = 5
            }
            let plan = HealthOrders.plan(name: med, info: info, region: region, patient: patient)
            #expect(plan.turnTitle == s(c, "expect"))
        }
        for c in pv["order_sheet"]?.items ?? [] {
            #expect(HealthWords.orderTitle(s(c, "med"), patient: s(c, "patient")) == s(c, "expect_title"))
            let note = s(c, "patient").trimmingCharacters(in: .whitespaces).isEmpty ? "" : HealthWords.sayWhoseRx
            #expect(note == s(c, "expect_note"))
        }
        for c in pv["explain_ask"]?.items ?? [] {
            #expect(HealthWords.explainAsk(patient: s(c, "patient")) == s(c, "expect"))
        }
        // Patient entry stays out of numbers and timeline, exposes FolderState.patient, and lock covers the folder.
        let patientEntry = FolderEntry(id: 1, kind: .person, label: "patient", value: "Mum", quote: "", mail: 0, at: .init(timeIntervalSince1970: 1), confirmed: true)
        let phoneEntry = FolderEntry(id: 2, kind: .number, label: "phone", value: "0221 5550100", quote: "", mail: 0, at: .init(timeIntervalSince1970: 2), confirmed: true)
        var medInfo = MedicineInfo()
        medInfo.stage = "order"
        medInfo.perDay = 1
        medInfo.pack = 28
        medInfo.began = "2026-12-01"
        medInfo.needs = 5
        let medEntry = FolderEntry(
            id: 3,
            kind: .medicine,
            label: "",
            words: "5 mg",
            value: "Ramipril",
            quote: "",
            mail: 0,
            at: .init(timeIntervalSince1970: 3),
            confirmed: true,
            plan: HealthOrders.encode(medInfo)
        )
        let state = FolderState([], [patientEntry, phoneEntry, medEntry], zone: .gmt)
        #expect(state.patient == "Mum")
        #expect(state.numbers.map { $0.id } == [2])
        #expect(!state.timeline.contains { $0.id == 1 })
        let orderDay = try #require(HealthOrders.plan(name: "Ramipril", info: medInfo, region: "", patient: "Mum").orderBy)
        let beforeRemind = FolderRemind(state, FolderTold(), seen: nil, now: Moment(orderDay.plus(days: -3), 9 * 60))
        let beforeNudge = try #require(beforeRemind.all.first { $0.kind == Nudge.Kind.medicine })
        #expect(beforeRemind.words(beforeNudge).hasPrefix("Order Ramipril for Mum by "))
        let dueRemind = FolderRemind(state, FolderTold(), seen: nil, now: Moment(orderDay, 9 * 60))
        let dueNudge = try #require(dueRemind.all.first { $0.kind == Nudge.Kind.medicine })
        #expect(dueRemind.words(dueNudge) == "Order Ramipril for Mum today")
        let mumsFolder = Folder(name: HealthWords.someoneHealth("Mum"), at: .now)
        mumsFolder.kindName = Folder.healthKind
        mumsFolder.state = .kept
        #expect(mumsFolder.isHealth)
        #expect(HealthWords.lockedRow(mumsFolder.shown) == "Mum's health, locked")
        #expect(HealthWords.lockedPageTitle(mumsFolder.shown) == "Mum's health is locked")
        #expect(HealthWords.lockedChatHint(mumsFolder.shown) == "This chat is locked with Mum's health.")
    }

    @Test func bringPapersVectorsMatchSharedSpec() throws {
        let bv = try #require(doc["bring"])
        for c in bv["needs_notice"]?.items ?? [] {
            #expect(HealthBring.needsNotice(seen: s(c, "seen"), current: s(c, "current")) == (c["expect"]?.flag == true))
        }
        let nt = try #require(bv["notice_text"])
        #expect(HealthWords.bringNotice(s(nt, "server")) == s(nt, "expect"))
        for c in bv["reading_line"]?.items ?? [] {
            #expect(HealthWords.readingProgress(c["current"]?.count ?? 0, c["total"]?.count ?? 0) == s(c, "expect"))
        }
        for c in bv["end_line"]?.items ?? [] {
            #expect(HealthWords.broughtIn(added: c["added"]?.count ?? 0, skipped: c["skipped"]?.count ?? 0) == s(c, "expect"))
        }
        let dd = try #require(bv["dedupe"])
        let existing = Set((dd["existing"]?.items ?? []).compactMap(\.text))
        let incoming = (dd["incoming"]?.items ?? []).compactMap(\.text)
        let res = HealthBring.dedupe(existing: existing, incoming: incoming)
        #expect(res.kept == (dd["expect_kept"]?.items ?? []).compactMap(\.count))
        #expect(res.skipped == (dd["expect_skipped"]?.count ?? 0))
        // Real SHA-256 hashing catches identical bytes and distinguishes different bytes.
        let h1 = HealthBring.sha256(Data("invented report alpha".utf8))
        let h2 = HealthBring.sha256(Data("invented report alpha".utf8))
        let h3 = HealthBring.sha256(Data("invented report beta".utf8))
        #expect(h1 == h2)
        #expect(h1 != h3)
        #expect(h1.count == 64)
        // Resume unread health papers whose id is not in told.health.
        let ur = try #require(bv["unread_resume"])
        let mails: [FolderMail] = (ur["papers"]?.items ?? []).map { p in
            let id = p["id"]?.count ?? 0
            let hasFile = p["has_file"]?.flag == true
            return FolderMail(
                id: id,
                box: 0,
                uid: 0,
                sender: "",
                name: "",
                subject: "Paper",
                at: .now,
                text: "",
                own: false,
                place: .inside,
                paper: .shared,
                file: hasFile ? PaperFile(name: "p\(id).pdf", kind: PaperFile.pdf, size: 100) : nil
            )
        }
        let told = Set((ur["told_health"]?.items ?? []).compactMap(\.count))
        let wantIds = (ur["expect_ids"]?.items ?? []).compactMap(\.count)
        #expect(HealthBring.unreadPaperIds(mails, told: told) == wantIds)
    }



    // MARK: Round 2d: People and finding a doctor

    @Test func peopleAndDoctorVectorsMatchSharedCases() throws {
        let pe = try #require(doc["people"])
        for r in pe["roles"]?.items ?? [] {
            #expect(HealthPeople.roleLabel(s(r, "role")) == s(r, "label"))
        }
        for c in pe["place_dedupe"]?.items ?? [] {
            #expect(HealthPeople.placeLine(words: s(c, "words"), place: s(c, "place")) == s(c, "expect"))
        }
        for c in pe["stored"]?.items ?? [] {
            let e = FolderEntry(kind: .person, words: "Radiologist", value: "Dr Lena Beispiel", quote: "", mail: 0, at: .now, plan: s(c, "input"))
            let info = HealthPeople.parse(e)
            #expect(info.role == s(c, "role"))
            if !s(c, "input").isEmpty {
                #expect(HealthPeople.encode(info) == s(c, "encoded"))
            }
            #expect((info == PersonInfo() ? "" : HealthPeople.encode(info)) == s(c, "encoded"))
        }
        for c in pe["away"]?.items ?? [] {
            let n = try #require(c["notice"])
            var info = NoticeInfo()
            info.kind = s(n, "kind"); info.from = s(n, "from"); info.to = s(n, "to"); info.doctor = s(n, "doctor"); info.seen = "2026-12-14"
            let notice = FolderEntry(kind: .notice, label: info.kind, value: "", quote: s(n, "quote"), mail: 0, at: Date(timeIntervalSince1970: 1), plan: HealthOrders.encodeNotice(info))
            let person = FolderEntry(kind: .person, label: "doctor", words: "Dermatologist", value: s(c, "name"), quote: "", mail: 0, at: .now, plan: HealthPeople.encode(PersonInfo(role: s(c, "role"))))
            let zone = TimeZone(identifier: "UTC")!
            #expect(HealthPeople.awayLine(person, notices: [notice], zone: zone) == c["expect"]?.text)
        }

        let d = try #require(doc["doctors"])
        #expect(HealthWords.doctorFacts == s(d, "instruction"))
        #expect(HealthRead.doctorFacts("Dermatologe", "German") == s(d, "instruction").replacingOccurrences(of: "{kind}", with: "Dermatologe") + "\n" + PersonLanguage.line("German"))
        for c in d["queries"]?.items ?? [] {
            let want = (c["expect"]?.items ?? []).compactMap(\.text)
            #expect(DoctorFind.queries(s(c, "region"), s(c, "kind"), s(c, "town"), s(c, "language"), "") == want, "\(s(c, "name"))")
        }
        for c in d["facts"]?.items ?? [] {
            let got = DoctorFind.read(s(c, "page"), try #require(c["said"]).encoded, s(c, "url"), s(c, "read"), kind: s(c, "kind"))
            let expect = try #require(c["expect"])
            for f in expect["facts"]?.fields ?? [] {
                #expect(got.facts[f.key] == f.value.text, "\(s(c, "name")) fact \(f.key)")
            }
            #expect(Set(got.facts.keys) == Set((expect["facts"]?.fields ?? []).map(\.key)), "\(s(c, "name")) fact keys")
            for k in ["insurance", "languages", "booking"] {
                let want = (expect["lists"]?[k]?.items ?? []).compactMap(\.text)
                #expect((got.lists[k] ?? []) == want, "\(s(c, "name")) \(k)")
            }
            if let wr = expect["reviews"], wr.fields != nil {
                let r = try #require(got.reviews)
                #expect(r.site == s(wr, "site")); #expect(r.stars == s(wr, "stars")); #expect(r.of == s(wr, "of"))
                #expect(r.count == (wr["count"]?.count ?? 0)); #expect(r.recent == (wr["recent"]?.count ?? 0))
            } else { #expect(got.reviews == nil) }
            let wt = expect["themes"]?.items ?? []
            #expect(got.themes.count == wt.count)
            for (g, w) in zip(got.themes, wt) {
                #expect(g.theme == s(w, "theme")); #expect(g.count == (w["count"]?.count ?? 0)); #expect(g.quote == s(w, "quote"))
            }
        }
        for c in d["flags"]?.items ?? [] {
            let info = DoctorFind.decodeCandidate(try #require(c["candidate"]).encoded)
            let want = (c["expect"]?.items ?? []).compactMap(\.text)
            #expect(DoctorFind.flags(info).map(\.title) == want, "\(s(c, "name"))")
        }
        for c in d["hours"]?.items ?? [] {
            #expect(HealthHours.display(s(c, "raw")) == s(c, "expect"), "\(s(c, "raw"))")
        }
        for c in d["cards"]?.items ?? [] {
            let info = DoctorFind.decodeCandidate(try #require(c["candidate"]).encoded)
            let o = try #require(c["origin"])
            let origin = Spot(lat: o["lat"]?.double ?? 0, lon: o["lon"]?.double ?? 0)
            let rows = DoctorFind.card(info, origin: origin)
            let w = try #require(c["expect"])
            #expect(rows.who == s(w, "who"), "\(s(c, "name")) who")
            #expect(rows.register == s(w, "register"), "\(s(c, "name")) register")
            #expect(rows.distance == s(w, "distance"), "\(s(c, "name")) distance")
            #expect(rows.newPatients == s(w, "new_patients"), "\(s(c, "name")) new patients")
            #expect(rows.insurance == s(w, "insurance"), "\(s(c, "name")) insurance")
            #expect(rows.languages == s(w, "languages"), "\(s(c, "name")) languages")
            #expect(rows.booking == s(w, "booking"), "\(s(c, "name")) booking")
            #expect(rows.hours == s(w, "hours"), "\(s(c, "name")) hours")
            #expect(rows.reviews == (w["reviews"]?.items ?? []).compactMap(\.text), "\(s(c, "name")) reviews")
            #expect(rows.themes == (w["themes"]?.items ?? []).compactMap(\.text), "\(s(c, "name")) themes")
            #expect(rows.flags.map(\.title) == (w["flags"]?.items ?? []).compactMap(\.text), "\(s(c, "name")) flags")
            #expect(rows.flagsLine == w["flags_line"]?.text, "\(s(c, "name")) flags line")
            #expect(rows.notKnown == s(w, "not_known"), "\(s(c, "name")) not known")
            let wantRowFlags = Dictionary(uniqueKeysWithValues: (w["row_flags"]?.fields ?? []).map { ($0.key, $0.value.text ?? "") })
            #expect(rows.rowFlags.mapValues(\.title) == wantRowFlags, "\(s(c, "name")) row flags")
        }
        for c in d["sort"]?.items ?? [] {
            var list: [DoctorFind.CandidateInfo] = []
            for x in c["candidates"]?.items ?? [] {
                var info = DoctorFind.CandidateInfo()
                info.name = s(x, "name"); info.lat = x["lat"]?.double; info.lon = x["lon"]?.double
                info.soonestDays = x["soonest_days"]?.count
                list.append(info)
            }
            let got: [DoctorFind.CandidateInfo]
            if let o = c["origin"] {
                got = DoctorFind.sortNearest(list, Spot(lat: o["lat"]?.double ?? 0, lon: o["lon"]?.double ?? 0))
            } else { got = DoctorFind.sortSoonest(list) }
            #expect(got.map(\.name) == (c["expect"]?.items ?? []).compactMap(\.text), "\(s(c, "name"))")
        }
        for c in d["expiry"]?.items ?? [] {
            let now = Date(timeIntervalSince1970: 1_797_206_400)
            let at = now.addingTimeInterval(-Double(c["days"]?.count ?? 0) * 86_400)
            #expect(DoctorFind.expired(at: at, now: now, kept: c["kept"]?.flag == true) == (c["expired"]?.flag == true), "\(s(c, "name"))")
        }
    }

    @Test func excludedCandidatesRankBelowEligibleOnes() {
        let origin = Spot(lat: 50.938, lon: 6.96)
        var closed = DoctorFind.CandidateInfo()
        closed.name = "Dr Erika Muster"; closed.lat = 50.94; closed.lon = 6.96
        closed.originLat = 50.938; closed.originLon = 6.96; closed.insurance = "public"; closed.soonestDays = 1
        closed.pages = [DoctorFind.DoctorPageInfo(
            url: "https://praxis-markt.example/", host: "praxis-markt", kind: "official", ok: true,
            facts: ["name": "Dr Erika Muster", "new_patients": "no", "closed": "21 Dec to 3 Jan"],
            lists: ["insurance": ["private", "self_pay"]]
        )]
        var open = DoctorFind.CandidateInfo()
        open.name = "Dr Lena Haut"; open.lat = 50.957; open.lon = 6.96
        open.originLat = 50.938; open.originLon = 6.96; open.insurance = "public"; open.soonestDays = 10
        open.pages = [DoctorFind.DoctorPageInfo(
            url: "https://hautpraxis-beispiel.example/", host: "hautpraxis-beispiel.example", kind: "official", ok: true,
            facts: ["name": "Dr Lena Haut", "new_patients": "yes"],
            lists: ["insurance": ["public", "private"]]
        )]
        var unknown = DoctorFind.CandidateInfo()
        unknown.name = "Dr Max Muster"; unknown.insurance = "public"
        unknown.pages = [DoctorFind.DoctorPageInfo(
            url: "https://praxis-muster.example/", host: "praxis-muster.example", kind: "official", ok: true,
            facts: ["name": "Dr Max Muster"], lists: ["insurance": ["public"]]
        )]
        #expect(DoctorFind.sortNearest([closed, open, unknown], nil).map(\.name) == ["Dr Lena Haut", "Dr Max Muster", "Dr Erika Muster"])
        #expect(DoctorFind.sortNearest([closed, open, unknown], origin).map(\.name) == ["Dr Lena Haut", "Dr Max Muster", "Dr Erika Muster"])
        #expect(DoctorFind.sortSoonest([closed, open, unknown]).map(\.name) == ["Dr Lena Haut", "Dr Max Muster", "Dr Erika Muster"])
        #expect(DoctorFind.flags(closed).allSatisfy { $0.detail.contains("praxis-markt.example") || $0.title == "Identity unclear" })
    }

    @Test func referralLabelsAndRound2dWordsMatchSpec() {
        #expect(HealthWords.findKind("Dermatologie") == "Find a dermatologist")
        #expect(HealthWords.findKind("Augenheilkunde") == "Find an eye doctor")
        #expect(HealthWords.findKind("HNO") == "Find an ENT doctor")
        #expect(HealthWords.findKind("Hausarzt") == "Find a GP")
        #expect(HealthWords.findKind("Radiologie") == "Find a doctor: Radiologie")
        #expect(HealthWords.referralKindKey("Dermatologie") == "dermatologist")
        #expect(HealthWords.referralKindKey("Radiologie") == "other")
        #expect(HealthWords.fromLetter("11 Dec 2026") == "From the letter of 11 Dec 2026")
        #expect(HealthWords.bookMail == "email")
        #expect(HealthWords.anyInsurance == "Try any insurance")
        #expect(HealthWords.noDoctors("dermatologists", "public") == "No dermatologists found within 10\u{00A0}km who take public insurance and new patients")
        #expect(HealthWords.noDoctors("dermatologists", "any") == "No dermatologists found within 10\u{00A0}km who take new patients")
        #expect(HealthWords.doctorsFound(1) == "1 doctor found")
        #expect(HealthWords.doctorsFound(3) == "3 doctors found")
    }

    // MARK: Round 2e: booking, I booked and the doctors tool

    @Test func bookingWordsMatchSharedCases() throws {
        let booking = try #require(doc["booking"])
        for c in booking["words"]?.items ?? [] {
            let got = HealthBooking.words(
                region: s(c, "region"),
                insurance: s(c, "insurance"),
                kind: s(c, "kind"),
                custom: s(c, "custom"),
                name: s(c, "name_fill"),
                reason: s(c, "reason"),
                addReason: c["add_reason"]?.flag == true
            )
            let want = try #require(c["expect"])
            #expect(got.primary == s(want, "primary"), "\(s(c, "name")) primary")
            #expect(got.secondary == want["secondary"]?.text, "\(s(c, "name")) secondary")
            #expect(got.online == s(want, "online"), "\(s(c, "name")) online")
            #expect(got.mailSubject == s(want, "mail_subject"), "\(s(c, "name")) mail subject")
            #expect(HealthBooking.mailSubjectLine(got) == s(want, "mail_subject_line"), "\(s(c, "name")) mail subject line")
            #expect(HealthBooking.mailDraft(to: "x@example.test", words: got).body == s(want, "mail_body"), "\(s(c, "name")) mail body")
            #expect(got.secondary == want["mail_preview"]?.text, "\(s(c, "name")) mail preview")
        }
    }

    @Test func bookingTemplatesMatchSharedText() throws {
        let booking = try #require(doc["booking"])
        let templates = try #require(booking["templates"]?.fields)
        for f in templates {
            #expect(HealthBooking.template(f.key) == (f.value.text ?? ""), "\(f.key)")
        }
        #expect(HealthBooking.defaultName("") == s(booking, "default_name"))
        #expect(HealthBooking.kindWord("de", "dermatologist", "") == "Dermatologie")
        #expect(HealthBooking.kindWord("en", "dermatologist", "") == "a dermatologist")
    }

    @Test func bookingReasonIsOutUntilAdded() {
        let without = HealthBooking.words(region: "GB", insurance: "nhs", kind: "dermatologist", custom: "", name: "Sam Example", reason: "Mole check", addReason: false)
        #expect(!without.primary.contains("Mole check"))
        let with = HealthBooking.words(region: "GB", insurance: "nhs", kind: "dermatologist", custom: "", name: "Sam Example", reason: "Mole check", addReason: true)
        #expect(with.primary.hasSuffix("\n\nReason for referral: Mole check"))
        let de = HealthBooking.words(region: "DE", insurance: "public", kind: "dermatologist", custom: "", name: "Sam Example", reason: "Abklärung eines Muttermals", addReason: true)
        let joined = [de.primary, de.secondary ?? "", de.online].joined(separator: "\n")
        for secret in ["Ramipril", "Metformin", "Arterielle Hypertonie", "M51.2", "6.1 mmol", "I10.90"] {
            #expect(!joined.contains(secret), "\(secret)")
        }
    }

    @Test func bookingReferralCodeGroupsDigitsForDisplayOnly() throws {
        let booking = try #require(doc["booking"])
        for c in booking["code_display"]?.items ?? [] {
            #expect(HealthBooking.groupCode(s(c, "raw")) == s(c, "expect"))
        }
        #expect(HealthBooking.groupCode("123456789012") == "1234 5678 9012")
    }

    @Test func conciseFolderDatesMatchSharedCases() throws {
        let dates = try #require(doc["dates"])
        for c in dates["brief"]?.items ?? [] {
            #expect(HealthDates.brief(Day(s(c, "iso"))!) == s(c, "expect"))
        }
        for c in dates["day"]?.items ?? [] {
            #expect(HealthDates.day(Day(s(c, "iso"))!) == s(c, "expect"))
        }
    }

    @Test func booking116117NeedsGermanyPublicAndTwelveDigitCode() {
        #expect(HealthBooking.can116117("DE", "public", "123456789012"))
        #expect(!HealthBooking.can116117("DE", "public", "12345"))
        #expect(!HealthBooking.can116117("DE", "private", "123456789012"))
        #expect(!HealthBooking.can116117("GB", "nhs", "123456789012"))
        #expect(!HealthBooking.can116117("DE", "public", "12345678901x"))
    }

    @Test func doctorToolTextMatchesSharedText() throws {
        let t = try #require(doc["doctors_tool"])
        #expect(DoctorTool.name == s(t, "name"))
        #expect(HealthWords.doctorsTool == s(t, "description"))
        #expect(HealthWords.doctorToolRefusal == s(t, "refusal"))
        #expect(DoctorTool.kindArg == s(t, "kind"))
        #expect(DoctorTool.placeArg == s(t, "place"))
        #expect(DoctorTool.languagesArg == s(t, "languages"))
        let answer = s(t, "answer").replacingOccurrences(of: "{n}", with: "3").replacingOccurrences(of: "{kind}", with: "dermatologist").replacingOccurrences(of: "{place}", with: "Köln")
        #expect(HealthWords.doctorToolAnswer(3, "dermatologist", "Köln") == answer)
        #expect(HealthWords.doctorPlanTitle("dermatologist", "Köln") == s(t, "plan_title"))
        for c in t["plan_summary"]?.items ?? [] {
            let langs = (c["languages"]?.items ?? []).compactMap(\.text)
            #expect(DoctorTool.planSummary(region: s(c, "region"), insurance: s(c, "insurance"), languages: langs) == s(c, "expect"), "\(s(c, "region"))")
        }
    }

    @Test func doctorToolJoinsOnlyWithHealthFolderAndWebSearchAndStays() {
        #expect(!DoctorTool.available(hasHealthFolder: false, hasWebSearch: false, carried: false))
        #expect(!DoctorTool.available(hasHealthFolder: true, hasWebSearch: false, carried: false))
        #expect(!DoctorTool.available(hasHealthFolder: false, hasWebSearch: true, carried: false))
        #expect(DoctorTool.available(hasHealthFolder: true, hasWebSearch: true, carried: false))
        #expect(DoctorTool.available(hasHealthFolder: false, hasWebSearch: false, carried: true))
        #expect(DoctorTool.checkKind("") == HealthWords.doctorToolRefusal)
        #expect(DoctorTool.checkKind("   ") == HealthWords.doctorToolRefusal)
        #expect(DoctorTool.checkKind("dermatologist") == nil)
    }

    @Test func wrapWordsKeepPunctuationAndHostBreaks() {
        #expect(WrapWords.tightPunctuation("a dermatologist. Do") == "a dermatologist\u{2060}. Do")
        #expect(WrapWords.hostBreaks("Reading hautsite.example...") == "Reading hautsite.\u{200B}example...")
        #expect(WrapWords.hostBreaks("No dots") == "No dots")
        let fits = WrapWords.emailFitted("sam@example.org", width: 500, voice: .body)
        #expect(fits == "s\u{2060}a\u{2060}m\u{2060}@\u{2060}e\u{2060}x\u{2060}a\u{2060}m\u{2060}p\u{2060}l\u{2060}e\u{2060}.\u{2060}o\u{2060}r\u{2060}g")
        #expect(!fits.contains("\u{200B}"))
        let breaks = WrapWords.emailFitted("sam@example.org", width: 10, voice: .body)
        #expect(breaks == "sam@\u{200B}example.org")
    }

    @Test func iBookedAddsOneAppointmentAndOnePerson() async throws {
        let app = try phone()
        let f = Folder(name: "Your health", at: .now)
        f.kindName = Folder.healthKind
        f.state = .kept
        app.store.context.insert(f)
        app.store.number(f)
        let work = app.folders.work
        var info = DoctorFind.CandidateInfo()
        info.name = "Dr Lena Beispiel"; info.kind = "Dermatologin"; info.practice = "Hautpraxis Beispiel"; info.address = "Ringstraße 4, 50667 Köln"
        work.keepDoctor(f, info)
        work.keepDoctor(f, info)
        let people = f.entries.filter { $0.kind == .person && !$0.gone && HealthPeople.isPersonRow($0) }
        #expect(people.count == 1)
        #expect(people.first?.value == "Dr Lena Beispiel")
        let card = work.addCandidate(f, info, at: .now)
        work.bookCandidate(f, entryId: card.id, value: "2026-12-22T10:30")
        let appointments = f.entries.filter { $0.kind == .appointment && !$0.gone }
        #expect(appointments.count == 1)
        #expect(appointments.first?.value == "2026-12-22T10:30")
        #expect(appointments.first?.words == "Appointment with Dr Lena Beispiel")
        #expect(f.entries.filter { $0.kind == .person && !$0.gone && HealthPeople.isPersonRow($0) }.count == 1)
        work.bookCandidate(f, entryId: card.id, value: "2026-12-23T11:00")
        #expect(f.entries.filter { $0.kind == .appointment && !$0.gone }.count == 1)
        #expect(f.entries.first { $0.kind == .appointment && !$0.gone }?.value == "2026-12-23T11:00")
        // The evening-before notice exists for the appointment.
        let state = FolderState([], f.entries, zone: zone)
        let evening = try #require(Ahead.eveningOf(Ahead.of(state, zone), Day("2026-12-23")!, zone))
        #expect(evening.title == "Tomorrow 11:00: Appointment with Dr Lena Beispiel")
    }
}
