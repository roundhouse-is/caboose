import Foundation
import Testing
@testable import Caboose

/// Wave-2 unit tests for Review from papers (#538), Overview hub & Conditions & findings (#539), Care episodes (#540), and Explain v2 UI helpers (#543).
@MainActor struct HealthRedesignTests {
    private let zone = TimeZone(identifier: "UTC")!

    private func work(_ store: Store, at: Date = Date(timeIntervalSince1970: 1_798_588_800)) -> FolderWork {
        FolderWork(
            store: store,
            mail: MailDesk(boxes: { [] }, works: { _ in false }, found: FoundAddresses(), open: { _ in fatalError("no mailbox") }),
            model: { FolderModel(room: 4_000) { _, _ in "" } },
            now: { at },
            zone: zone,
            language: "English"
        )
    }

    private func makePaper(_ id: Int, subject: String, title: String? = nil, day: String = "2026-12-29", isPdf: Bool = true) -> FolderMail {
        var m = FolderMail()
        m.id = id
        m.subject = subject
        m.title = title
        m.at = Moment(Day(day)!, 600).date(zone)
        m.place = .inside
        m.paper = .document
        if isPdf {
            m.file = PaperFile(name: "paper-\(id).pdf", kind: PaperFile.pdf, size: 1024)
        }
        return m
    }

    private func makeMed(
        _ id: Int,
        mail: Int,
        name: String,
        strength: String = "",
        course: String = "",
        perDay: Double? = nil,
        pack: Int? = nil,
        began: String = "",
        written: String = "",
        durationDays: Int? = nil,
        endDate: String = "",
        asNeeded: Bool = false,
        stage: String = "order",
        ordered: String = "",
        awaits: Bool = false
    ) -> FolderEntry {
        var info = MedicineInfo()
        info.course = course
        info.perDay = perDay
        info.pack = pack
        info.began = began
        info.written = written
        info.durationDays = durationDays
        info.endDate = endDate
        info.asNeeded = asNeeded
        info.stage = stage
        info.ordered = ordered
        var e = FolderEntry(kind: .medicine, words: strength, value: name, quote: "\(name) \(strength)", mail: mail, at: Moment(Day("2026-12-29")!, 600).date(zone))
        e.id = id
        e.plan = HealthOrders.encode(info)
        e.doubt = awaits ? .awaits : nil
        e.confirmed = !awaits
        return e
    }

    private func makeCare(
        _ id: Int,
        mail: Int,
        kind: String,
        words: String,
        translation: String = "",
        due: String = "",
        date: String = "2026-12-29",
        paperKind: String = "er_report",
        awaits: Bool = false
    ) -> FolderEntry {
        let isSafety = kind == "safety_net"
        var e = FolderEntry(
            kind: isSafety ? .safetyNet : .careStep,
            label: kind,
            words: translation,
            value: words,
            yours: !isSafety,
            due: isSafety ? "" : due,
            quote: words,
            mail: mail,
            at: Moment(Day(date)!, 600).date(zone)
        )
        e.id = id
        e.plan = HealthOrders.encodeCareStep(CareStepInfo(kind: kind, due: isSafety ? "" : due, date: date, paperKind: paperKind))
        e.doubt = awaits ? .awaits : nil
        e.confirmed = !awaits
        return e
    }

    private func makeFinding(_ id: Int, mail: Int, words: String, translation: String = "", date: String = "", area: String = "", side: String = "", paperKind: String = "imaging", awaits: Bool = false) -> FolderEntry {
        var e = FolderEntry(kind: .finding, words: translation, value: words, quote: words, mail: mail, at: Moment(Day("2026-12-30")!, 600).date(zone))
        e.id = id
        e.plan = HealthOrders.encodeFinding(FindingInfo(side: side, area: area, date: date, paperKind: paperKind))
        e.doubt = awaits ? .awaits : nil
        e.confirmed = !awaits
        return e
    }

    private func makeDiagnosis(_ id: Int, mail: Int, words: String, translation: String = "", date: String = "2026-12-29", code: String = "", chronic: String = "", awaits: Bool = false) -> FolderEntry {
        var info = DiagnosisInfo()
        info.date = date
        info.code = code
        info.chronic = chronic
        var e = FolderEntry(kind: .diagnosis, words: translation, value: words, quote: words, mail: mail, at: Moment(Day(date)!, 600).date(zone))
        e.id = id
        e.plan = HealthRead.encode(info)
        e.doubt = awaits ? .awaits : nil
        e.confirmed = !awaits
        return e
    }

    @Test func reviewGroupsBySourcePaperWithHumanTitleAndDestinations() {
        let erPaper = makePaper(10, subject: "scan-123.pdf", title: nil, day: "2026-12-29")
        let mriPaper = makePaper(20, subject: "20261230_mri.pdf", title: "MRI lower back", day: "2026-12-30")
        let entries = [
            makeMed(1, mail: 10, name: "Ibuprofen", strength: "600 mg", course: HealthOrders.courseShortTerm, durationDays: 7, awaits: true),
            makeCare(2, mail: 10, kind: "safety_net", words: "Seek immediate help if pain worsens", paperKind: "er_report", awaits: true),
            makeFinding(3, mail: 20, words: "Disc bulge L4/5", translation: "Bulging disc", date: "2026-12-30", awaits: true),
            makeMed(4, mail: 20, name: "Ramipril", strength: "5 mg", course: HealthOrders.courseOngoing, awaits: false),
        ]
        let state = FolderState([erPaper, mriPaper], entries, zone: zone)
        let groups = HealthReview.groups(state: state, zone: zone)
        #expect(groups.count == 2)
        #expect(groups[0].sourceId == 20)
        #expect(groups[0].title == "MRI lower back \u{00B7} 30 Dec 2026")
        #expect(groups[0].entries.map(\.id) == [3])
        #expect(groups[1].sourceId == 10)
        #expect(groups[1].title == "ER report \u{00B7} 29 Dec 2026")
        #expect(groups[1].entries.map(\.id) == [1, 2])
        #expect(groups[1].openLabel == "Open PDF")
        #expect(HealthReview.counts(in: state) == (3, 2))
        #expect(HealthReview.destinationLine(entries[0]) == "Short course -> Medicines")
        #expect(HealthReview.destinationLine(entries[1]) == "When to get help -> Episode")
        #expect(HealthReview.destinationLine(entries[2]) == "Report finding -> Conditions & findings")
    }

    @Test func todayAndNextLimitsToThreeDatedActionableAndExcludesSafetyAndNoise() {
        let today = Day("2026-12-30")!
        let entries = [
            makeMed(1, mail: 10, name: "Ramipril", course: HealthOrders.courseOngoing, perDay: 1, pack: 28, began: "2026-12-10"),
            makeMed(2, mail: 10, name: "Metformin", course: HealthOrders.courseOngoing, perDay: 1, pack: 28, began: "2026-12-11"),
            makeMed(3, mail: 10, name: "Ibuprofen", course: HealthOrders.courseShortTerm, perDay: 3, durationDays: 7, began: "2026-12-29"),
            makeCare(4, mail: 10, kind: "follow_up", words: "See orthopaedist", due: "2027-01-12"),
            makeCare(5, mail: 10, kind: "appointment", words: "Lab visit", due: "2027-01-05"),
            makeCare(6, mail: 10, kind: "safety_net", words: "Seek immediate help if fever develops"),
            makeCare(7, mail: 10, kind: "self_care", words: "Elevate ankle", due: "2026-12-31"),
            makeCare(8, mail: 10, kind: "device", words: "Wear brace", due: "2026-12-31"),
            makeFinding(9, mail: 20, words: "Disc bulge", date: "2026-12-30"),
            makeDiagnosis(10, mail: 10, words: "Sprain", date: "2026-12-29"),
        ]
        let state = FolderState([], entries, zone: zone, today: today)
        var told = FolderTold()
        told.bookedCareSteps = [5]
        let items = HealthHub.todayAndNext(state: state, told: told, region: "DE", closed: [], trips: [], today: today)
        #expect(items.count == 3)
        #expect(!items.contains { $0.id == "med:3" })
        #expect(!items.contains { $0.id == "care:5" })
        #expect(!items.contains { $0.id == "care:6" })
        #expect(!items.contains { $0.id == "care:7" })
        #expect(!items.contains { $0.id == "care:8" })
    }

    @Test func medicinesGroupIntoOngoingShortAsNeededAndPastWithProgress() {
        let today = Day("2027-01-01")!
        let entries = [
            makeMed(1, mail: 1, name: "Ramipril", course: "", perDay: 1, pack: 28, began: "2026-12-10"),
            makeMed(2, mail: 1, name: "Ibuprofen", course: HealthOrders.courseShortTerm, perDay: 3, began: "2026-12-30", durationDays: 7),
            makeMed(3, mail: 1, name: "Salbutamol", course: HealthOrders.courseAsNeeded, asNeeded: true),
            makeMed(4, mail: 1, name: "Antibiotic", course: HealthOrders.courseShortTerm, began: "2026-12-10", endDate: "2026-12-17"),
            makeMed(5, mail: 1, name: "UnknownMed", course: HealthOrders.courseUnknown, perDay: 1),
            makeMed(6, mail: 1, name: "StoppedMed", course: HealthOrders.courseOngoing, perDay: 1, pack: 28, began: "2026-12-10"),
        ]
        var told = FolderTold()
        told.endedMedicines = [6]
        let state = FolderState([], entries, zone: zone, today: today)
        let grouped = HealthHub.groupedMedicines(state: state, told: told, region: "DE", closed: [], trips: [], today: today)
        #expect(grouped.ongoing.map(\.id) == [1])
        #expect(Set(grouped.shortCourses.map(\.id)) == Set([2, 5]))
        #expect(grouped.asNeeded.map(\.id) == [3])
        #expect(Set(grouped.pastCourses.map(\.id)) == Set([4, 6]))

        let progress = HealthHub.shortCourseProgress(HealthOrders.parseInfo(entries[1]), today: today)
        #expect(progress?.day == 3 && progress?.total == 7)
    }

    @Test func findingsGroupNewestFirstWithUndatedLast() {
        let entries = [
            makeFinding(1, mail: 1, words: "Older", date: "2026-12-10"),
            makeFinding(2, mail: 2, words: "Newest", date: "2026-12-30"),
            makeFinding(3, mail: 0, words: "Undated", date: ""),
        ]
        let groups = HealthHub.findingsByDate(state: FolderState([], entries, zone: zone))
        #expect(groups.map(\.id) == ["2026-12-30", "2026-12-10", "undated"])
    }

    @Test func archivePromptWaitsUntilFollowUpPassedAndShortCoursesFinished() {
        let paper = makePaper(10, subject: "er.pdf", day: "2026-12-20")
        let entries = [
            makeMed(1, mail: 10, name: "Ibuprofen", course: HealthOrders.courseShortTerm, began: "2026-12-20", endDate: "2026-12-27"),
            makeCare(2, mail: 10, kind: "follow_up", words: "Check ankle", due: "2027-01-05"),
        ]
        let state = FolderState([paper], entries, zone: zone)
        let ep = HealthHub.activeEpisodes(state: state, told: FolderTold())[0]
        #expect(!HealthHub.shouldPromptArchive(ep, told: FolderTold(), today: Day("2026-12-25")!))
        #expect(!HealthHub.shouldPromptArchive(ep, told: FolderTold(), today: Day("2026-12-29")!))
        #expect(HealthHub.shouldPromptArchive(ep, told: FolderTold(), today: Day("2027-01-06")!))

        var booked = FolderTold()
        booked.bookedCareSteps = [2]
        #expect(HealthHub.shouldPromptArchive(ep, told: booked, today: Day("2026-12-29")!))

        var archived = FolderTold()
        archived.archivedEpisodes = [10]
        #expect(!HealthHub.shouldPromptArchive(ep, told: archived, today: Day("2027-01-06")!))

        let pureFinding = makeFinding(3, mail: 20, words: "Disc bulge", date: "2026-12-30")
        let mriEp = HealthHub.activeEpisodes(state: FolderState([makePaper(20, subject: "mri.pdf", day: "2026-12-30")], [pureFinding], zone: zone), told: FolderTold())[0]
        #expect(!HealthHub.shouldPromptArchive(mriEp, told: FolderTold(), today: Day("2027-01-10")!))
    }

    @Test func reviewEditsKeepWaitingEntriesInReviewAndUndoCleanly() async throws {
        let store = try Store.temporary()
        let w = work(store)
        let f = w.startHealth()
        f.mails = [makePaper(10, subject: "er.pdf")]
        f.entries = [
            makeMed(1, mail: 10, name: "Ibuprofen", course: HealthOrders.courseShortTerm, awaits: true),
            makeDiagnosis(2, mail: 10, words: "Disc bulge", date: "2026-12-29", awaits: true),
        ]

        let oldCourse = w.setHealthEntryCourse(f, entryId: 1, course: HealthOrders.courseOngoing, durationDays: nil, endDate: "")
        let updatedMed = try #require(f.entries.first { $0.id == 1 })
        #expect(HealthReview.isWaiting(updatedMed))
        #expect(HealthOrders.parseInfo(updatedMed).course == HealthOrders.courseOngoing)
        await w.undo(f, entries: oldCourse)
        #expect(HealthOrders.parseInfo(try #require(f.entries.first { $0.id == 1 })).course == HealthOrders.courseShortTerm)

        let oldCat = w.recategorizeHealthEntry(f, entryId: 2, to: .finding)
        let updatedFinding = try #require(f.entries.first { $0.id == 2 })
        #expect(updatedFinding.kind == .finding)
        #expect(HealthReview.isWaiting(updatedFinding))
        await w.undo(f, entries: oldCat)
        #expect(try #require(f.entries.first { $0.id == 2 }).kind == .diagnosis)

        let addedOld = w.keepWaitingBatch(f, entryIds: [1])
        #expect(f.entries.first { $0.id == 1 }?.confirmed == true)
        #expect(HealthReview.isWaiting(try #require(f.entries.first { $0.id == 2 })))
        let skippedOld = w.skipWaitingBatch(f, entryIds: [2])
        #expect(f.entries.first { $0.id == 2 }?.gone == true)
        await w.undo(f, entries: skippedOld)
        #expect(HealthReview.isWaiting(try #require(f.entries.first { $0.id == 2 })))
        await w.undo(f, entries: addedOld)
        #expect(HealthReview.isWaiting(try #require(f.entries.first { $0.id == 1 })))
    }

    @Test func endedMedicinesLeaveRemindersAndToldRenumberingPreservesNewFields() throws {
        let store = try Store.temporary()
        let w = work(store)
        let f = w.startHealth()
        f.entries = [makeMed(5, mail: 10, name: "Ramipril", course: HealthOrders.courseOngoing, perDay: 1, pack: 28, began: "2026-12-10")]

        let wasEnded = w.markMedicineEnded(f, entryId: 5)
        let state = FolderState([], f.entries, zone: zone, today: Day("2026-12-30")!)
        let remind = FolderRemind(state, f.told, seen: nil, now: Moment(Day("2027-01-04")!, 600))
        #expect(!remind.all.contains { $0.kind == .medicine })
        w.restoreEndedMedicines(f, wasEnded)
        let remindAgain = FolderRemind(state, f.told, seen: nil, now: Moment(Day("2027-01-04")!, 600))
        #expect(remindAgain.all.contains { $0.kind == .medicine })

        var told = FolderTold()
        told.endedMedicines = [5]
        told.archivedEpisodes = [10]
        told.bookedCareSteps = [7]
        told.hiddenCareSteps = [8]
        told.savedExplains = ["10": "Plain summary"]
        let decoded = FolderTold(told.text)
        #expect(decoded == told)
        let renumbered = decoded.renumbered([5: 50, 7: 70, 8: 80], [10: 100])
        #expect(renumbered.endedMedicines == [50])
        #expect(renumbered.archivedEpisodes == [100])
        #expect(renumbered.bookedCareSteps == [70])
        #expect(renumbered.hiddenCareSteps == [80])
        #expect(renumbered.savedExplains == ["100": "Plain summary"])
    }

    @Test func explainCardAnchorsToFirstAssistantMessageAndBuildsPaperMeta() {
        let idx = HealthHub.firstExplainAssistantIndex(entries: [
            (role: "user", isText: true, hasText: true),
            (role: "assistant", isText: false, hasText: false),
            (role: "assistant", isText: true, hasText: true),
            (role: "user", isText: true, hasText: true),
            (role: "assistant", isText: true, hasText: true),
        ])
        #expect(idx == 2)

        let paper = makePaper(42, subject: "scan.pdf", title: "MRI lower back", day: "2026-12-30")
        let ref = ExplainRef(folder: UUID(), mail: 42)
        let meta = HealthHub.explainPaperMeta(ref: ref, mails: [paper], entries: [makeFinding(1, mail: 42, words: "Disc bulge", date: "2026-12-30")], zone: zone)
        #expect(meta == "MRI lower back \u{00B7} 30 Dec 2026")
    }

    @Test func shortCourseDerivesEndFromDurationDaysAndWrittenOrBegan() {
        let paper = makePaper(10, subject: "er.pdf", day: "2026-12-20")
        let erShort = makeMed(1, mail: 10, name: "Ibuprofen", course: HealthOrders.courseShortTerm, written: "2026-12-20", durationDays: 7)
        let manualShort = makeMed(2, mail: 0, name: "Cefuroxim", course: HealthOrders.courseShortTerm, began: "2026-12-25", durationDays: 5)
        let care = makeCare(3, mail: 10, kind: "follow_up", words: "Check ankle", due: "2026-12-26")

        #expect(HealthHub.effectiveEndDay(HealthOrders.parseInfo(erShort))?.iso == "2026-12-26")
        #expect(HealthHub.effectiveEndDay(HealthOrders.parseInfo(manualShort))?.iso == "2026-12-29")
        #expect(!HealthHub.isEnded(erShort, told: FolderTold(), today: Day("2026-12-26")!))
        #expect(HealthHub.isEnded(erShort, told: FolderTold(), today: Day("2026-12-27")!))
        #expect(!HealthHub.isEnded(manualShort, told: FolderTold(), today: Day("2026-12-29")!))
        #expect(HealthHub.isEnded(manualShort, told: FolderTold(), today: Day("2026-12-30")!))

        let state = FolderState([paper], [erShort, care], zone: zone)
        let ep = HealthHub.activeEpisodes(state: state, told: FolderTold())[0]
        #expect(!HealthHub.shouldPromptArchive(ep, told: FolderTold(), today: Day("2026-12-26")!))
        #expect(HealthHub.shouldPromptArchive(ep, told: FolderTold(), today: Day("2026-12-27")!))
    }

    @Test func todayAndNextIncludesPatientNameAndMedReadingNoteMentionsReview() {
        let today = Day("2026-12-30")!
        let patient = FolderEntry(kind: .person, label: "patient", value: "Mum", quote: "Mum", mail: 0, at: .now, confirmed: true)
        let med = makeMed(1, mail: 10, name: "Ramipril", course: HealthOrders.courseOngoing, perDay: 1, pack: 28, began: "2026-12-10")
        let state = FolderState([], [patient, med], zone: zone, today: today)
        let items = HealthHub.todayAndNext(state: state, told: FolderTold(), region: "DE", closed: [], trips: [], today: today)
        if case .medicine(_, let plan, _) = items.first {
            #expect(plan.turnTitle == "Order Ramipril for Mum")
        } else {
            Issue.record("expected medicine action item")
        }
        #expect(HealthWords.medReadingNote.contains("Review from papers"))
        #expect(!HealthWords.medReadingNote.contains("Check these"))
    }
}
