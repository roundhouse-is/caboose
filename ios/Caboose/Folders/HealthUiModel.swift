import Foundation

/// Pure view-model helpers for the redesigned health folder UI (#538, #539, #540, #543).
nonisolated enum HealthReview {
    struct PaperGroup: Identifiable, Equatable, Sendable {
        var id: Int { sourceId }
        let sourceId: Int
        let title: String
        let meta: String
        let paperKind: String
        let date: Day?
        let paper: FolderMail?
        let entries: [FolderEntry]
        var isPdf: Bool { paper?.file?.kind == PaperFile.pdf }
        var openLabel: String { isPdf ? HealthWords.openPdf : HealthWords.openPaper }
    }

    static func isWaiting(_ e: FolderEntry) -> Bool {
        guard !e.gone, e.doubt == .awaits, !e.confirmed else { return false }
        switch e.kind {
        case .medicine, .diagnosis, .finding, .careStep, .safetyNet: return true
        default: return false
        }
    }

    static func waitingEntries(in state: FolderState) -> [FolderEntry] {
        state.given.filter(isWaiting).sorted { a, b in
            if a.mail != b.mail { return a.mail > b.mail }
            return a.id < b.id
        }
    }

    static func counts(in state: FolderState) -> (items: Int, papers: Int) {
        let items = waitingEntries(in: state)
        let papers = Set(items.map(\.mail)).count
        return (items.count, papers)
    }

    private static func entryPaperKind(_ e: FolderEntry) -> String {
        switch e.kind {
        case .careStep, .safetyNet: HealthOrders.parseCareStep(e).paperKind
        case .finding: HealthOrders.parseFinding(e).paperKind
        default: ""
        }
    }

    private static func entryDate(_ e: FolderEntry) -> Day? {
        switch e.kind {
        case .diagnosis: FolderCheck.date(HealthRead.parseInfo(e).date)
        case .finding: FolderCheck.date(HealthOrders.parseFinding(e).date)
        case .careStep, .safetyNet: FolderCheck.date(HealthOrders.parseCareStep(e).date)
        case .medicine: FolderCheck.date(HealthOrders.parseInfo(e).written)
        default: nil
        }
    }

    static func humanPaperTitle(paper: FolderMail?, paperKind: String, date: Day?) -> String {
        let custom = (paper?.title ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
        let kindTitle = HealthEpisodes.paperKindTitle(paperKind)
        let subject = (paper?.subject ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
        let base = !custom.isEmpty ? custom : (!kindTitle.isEmpty ? kindTitle : (!subject.isEmpty ? subject : HealthWords.documents))
        guard let date else { return base }
        return "\(base) \u{00B7} \(HealthRead.shortDate(date))"
    }

    static func groups(state: FolderState, zone: TimeZone = .current) -> [PaperGroup] {
        let waiting = waitingEntries(in: state)
        guard !waiting.isEmpty else { return [] }
        let byMail = Dictionary(state.mails.map { ($0.id, $0) }) { a, _ in a }
        var order: [Int] = []
        var buckets: [Int: [FolderEntry]] = [:]
        for e in waiting {
            if buckets[e.mail] == nil { order.append(e.mail) }
            buckets[e.mail, default: []].append(e)
        }
        return order.compactMap { sourceId in
            guard let list = buckets[sourceId] else { return nil }
            let paper = byMail[sourceId]
            let paperKind = list.lazy.map(entryPaperKind).first { !$0.isEmpty } ?? ""
            let date = list.lazy.compactMap(entryDate).first ?? paper.map { Day($0.at, zone) }
            let title = humanPaperTitle(paper: paper, paperKind: paperKind, date: date)
            let kindTitle = HealthEpisodes.paperKindTitle(paperKind)
            let customTitle = (paper?.title ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
            let metaParts = [
                (!customTitle.isEmpty && customTitle != kindTitle) ? kindTitle : "",
                list.count == 1 ? "1 item" : "\(list.count) items",
            ].filter { !$0.isEmpty }
            return PaperGroup(
                sourceId: sourceId,
                title: title,
                meta: metaParts.joined(separator: " \u{00B7} "),
                paperKind: paperKind,
                date: date,
                paper: paper,
                entries: list
            )
        }.sorted { a, b in
            let da = a.date?.iso ?? ""
            let db = b.date?.iso ?? ""
            if da != db { return da > db }
            return a.sourceId > b.sourceId
        }
    }

    static func typeBadge(_ e: FolderEntry) -> String {
        switch e.kind {
        case .medicine: return HealthWords.typeMedicine
        case .diagnosis: return HealthWords.typeDiagnosis
        case .finding: return HealthWords.typeFinding
        case .safetyNet: return HealthWords.typeSafetyNet
        case .careStep:
            switch HealthOrders.parseCareStep(e).kind {
            case "follow_up": return HealthWords.typeFollowUp
            case "device": return HealthWords.typeDevice
            case "self_care": return HealthWords.typeSelfCare
            case "appointment": return HealthWords.typeAppointment
            default: return HealthWords.typeCareStep
            }
        case .person where e.label == "referral":
            return HealthWords.typeReferral
        default:
            return HealthWords.typeCareStep
        }
    }

    static func destinationLine(_ e: FolderEntry) -> String {
        switch e.kind {
        case .medicine:
            switch HealthOrders.effectiveCourse(HealthOrders.parseInfo(e)) {
            case HealthOrders.courseOngoing, "": return HealthWords.ongoingToMedicines
            case HealthOrders.courseAsNeeded: return HealthWords.asNeededToMedicines
            case HealthOrders.courseUnknown: return HealthWords.courseUnconfirmedToMedicines
            default: return HealthWords.shortCourseToMedicines
            }
        case .diagnosis:
            return HealthWords.diagnosisToConditions
        case .finding:
            return HealthWords.reportFindingToConditions
        case .safetyNet:
            return HealthWords.safetyNetToHelp
        case .careStep:
            return HealthWords.careStepToEpisode
        case .person where e.label == "referral":
            return HealthWords.referralToCareTeam
        default:
            return HealthWords.careStepToEpisode
        }
    }

    static func rowPrimaryTitle(_ e: FolderEntry, keptMedicines: [FolderEntry] = []) -> String {
        if e.kind == .medicine {
            let match = keptMedicines.contains {
                $0.id != e.id && $0.sure && !$0.gone
                    && $0.value.trimmingCharacters(in: .whitespacesAndNewlines).lowercased() == e.value.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
            }
            if match {
                let info = HealthOrders.parseInfo(e)
                let day = Day(info.written) ?? Day(e.at, .current)
                return HealthWords.againFrom(e.value, HealthRead.shortDate(day))
            }
            let info = HealthOrders.parseInfo(e)
            let name = [e.value, e.words].filter { !$0.isEmpty }.joined(separator: " ")
            if info.asNeeded || HealthOrders.effectiveCourse(info) == HealthOrders.courseAsNeeded {
                return "\(name), \(HealthWords.asNeeded.lowercased())"
            }
            if let pd = info.perDay, pd > 0 {
                let pdText = pd == floor(pd) ? "\(Int(pd))" : "\(pd)"
                return "\(name), \(pdText) a day"
            }
            return name
        }
        if e.kind == .diagnosis {
            let info = HealthRead.parseInfo(e)
            let cert = HealthRead.certaintyText(info.certainty)
            return [e.value, info.code, cert].filter { !$0.isEmpty }.joined(separator: ", ")
        }
        if e.kind == .finding {
            let info = HealthOrders.parseFinding(e)
            return [e.value, info.area, info.side].filter { !$0.isEmpty }.joined(separator: ", ")
        }
        return e.value.isEmpty ? e.words : e.value
    }
}

nonisolated enum HealthHub {
    struct GroupedMedicines: Equatable, Sendable {
        var ongoing: [FolderEntry] = []
        var shortCourses: [FolderEntry] = []
        var asNeeded: [FolderEntry] = []
        var pastCourses: [FolderEntry] = []
        var activeCount: Int { ongoing.count + shortCourses.count + asNeeded.count }
    }

    enum ActionItem: Identifiable, Equatable, Sendable {
        case medicine(entry: FolderEntry, plan: HealthOrders.OrderPlan, due: Day)
        case followUp(entry: FolderEntry, due: Day)

        var id: String {
            switch self {
            case .medicine(let e, _, _): "med:\(e.id)"
            case .followUp(let e, _): "care:\(e.id)"
            }
        }
        var due: Day {
            switch self {
            case .medicine(_, _, let d), .followUp(_, let d): d
            }
        }
    }

    struct FindingGroup: Identifiable, Equatable, Sendable {
        var id: String { date?.iso ?? "undated" }
        let date: Day?
        let title: String
        let entries: [FolderEntry]
    }

    static func effectiveEndDay(_ info: MedicineInfo) -> Day? {
        if let end = Day(info.endDate) { return end }
        guard let start = Day(info.began) ?? Day(info.written),
              let days = info.durationDays, days > 0 else { return nil }
        return start.plus(days: days - 1)
    }

    static func isEnded(_ e: FolderEntry, told: FolderTold, today: Day) -> Bool {
        if told.endedMedicines.contains(e.id) { return true }
        let info = HealthOrders.parseInfo(e)
        let course = HealthOrders.effectiveCourse(info)
        if course == HealthOrders.courseShortTerm, let end = effectiveEndDay(info), end < today {
            return true
        }
        return false
    }

    static func groupedMedicines(
        state: FolderState,
        told: FolderTold,
        region: String,
        closed: [HealthOrders.Closed],
        trips: [HealthOrders.Away],
        today: Day
    ) -> GroupedMedicines {
        let kept = HealthOrders.sorted(state.medicines, region: region, closed: closed, trips: trips)
        var out = GroupedMedicines()
        for e in kept {
            if isEnded(e, told: told, today: today) {
                out.pastCourses.append(e)
                continue
            }
            switch HealthOrders.effectiveCourse(HealthOrders.parseInfo(e)) {
            case HealthOrders.courseOngoing, "":
                out.ongoing.append(e)
            case HealthOrders.courseAsNeeded:
                out.asNeeded.append(e)
            case HealthOrders.courseShortTerm, HealthOrders.courseUnknown:
                out.shortCourses.append(e)
            default:
                out.shortCourses.append(e)
            }
        }
        return out
    }

    /// Computes clamped `(currentDay, totalDays)` progress for a short course when start and total duration are known.
    static func shortCourseProgress(_ info: MedicineInfo, today: Day) -> (day: Int, total: Int)? {
        let start = Day(info.began) ?? Day(info.written)
        guard let start else { return nil }
        let total: Int
        if let d = info.durationDays, d > 0 {
            total = d
        } else if let end = Day(info.endDate), end >= start {
            total = start.days(to: end) + 1
        } else {
            return nil
        }
        guard total > 0 else { return nil }
        let elapsed = start.days(to: today) + 1
        let clamped = min(max(elapsed, 1), total)
        return (clamped, total)
    }

    /// Dated, actionable items for Today & next (max 3). Never safety-net warnings, daily doses, self-care, devices, findings, or diagnoses.
    static func todayAndNext(
        state: FolderState,
        told: FolderTold,
        region: String,
        closed: [HealthOrders.Closed],
        trips: [HealthOrders.Away],
        today: Day,
        limit: Int = 3
    ) -> [ActionItem] {
        let ended = Set(told.endedMedicines)
        let booked = Set(told.bookedCareSteps)
        let hidden = Set(told.hiddenCareSteps)
        var items: [ActionItem] = []

        for e in HealthOrders.sorted(state.medicines, region: region, closed: closed, trips: trips) where !ended.contains(e.id) {
            let info = HealthOrders.parseInfo(e)
            let p = HealthOrders.plan(name: e.value, info: info, region: region, closed: closed, patient: state.patient, trips: trips)
            guard let due = p.turnDue, p.turnTitle != nil else { continue }
            items.append(.medicine(entry: e, plan: p, due: due))
        }

        for e in state.careSteps where e.sure && !e.gone && !booked.contains(e.id) && !hidden.contains(e.id) {
            let info = HealthOrders.parseCareStep(e)
            guard info.kind == "follow_up" || info.kind == "appointment" else { continue }
            guard !e.due.isEmpty || !info.due.isEmpty else { continue }
            guard let due = Day(e.due) ?? Day(info.due) else { continue }
            items.append(.followUp(entry: e, due: due))
        }

        return Array(items.sorted { a, b in
            if a.due != b.due { return a.due < b.due }
            return a.id < b.id
        }.prefix(max(0, limit)))
    }

    static func findingsByDate(state: FolderState) -> [FindingGroup] {
        let kept = state.findings.filter { $0.sure && !$0.gone }
        guard !kept.isEmpty else { return [] }
        var buckets: [String: (date: Day?, entries: [FolderEntry])] = [:]
        for e in kept {
            let info = HealthOrders.parseFinding(e)
            let d = FolderCheck.date(info.date) ?? state.mail(e).map { Day($0.at, state.zone) }
            let key = d?.iso ?? "undated"
            var current = buckets[key] ?? (d, [])
            current.entries.append(e)
            buckets[key] = current
        }
        return buckets.values.map { b in
            FindingGroup(
                date: b.date,
                title: b.date.map(HealthRead.shortDate) ?? HealthWords.undated,
                entries: b.entries.sorted { $0.id < $1.id }
            )
        }.sorted { a, b in
            switch (a.date, b.date) {
            case let (da?, db?): return da > db
            case (_?, nil): return true
            case (nil, _?): return false
            case (nil, nil): return a.entries.first?.id ?? 0 > b.entries.first?.id ?? 0
            }
        }
    }

    /// Kept episodes (unreviewed waiting items stay in Review from papers until the user adds them).
    static func allConfirmedEpisodes(state: FolderState) -> [HealthEpisodes.Episode] {
        let confirmed = state.given.filter(\.sure)
        return HealthEpisodes.group(mails: state.mails, entries: confirmed, zone: state.zone)
    }

    static func activeEpisodes(state: FolderState, told: FolderTold) -> [HealthEpisodes.Episode] {
        let archived = Set(told.archivedEpisodes)
        return allConfirmedEpisodes(state: state).filter { !archived.contains($0.sourceId) }
    }

    static func pastEpisodes(state: FolderState, told: FolderTold) -> [HealthEpisodes.Episode] {
        let archived = Set(told.archivedEpisodes)
        return allConfirmedEpisodes(state: state).filter { archived.contains($0.sourceId) }
    }

    static func episodeSummaryTitle(_ ep: HealthEpisodes.Episode) -> String {
        let base = ep.title.trimmingCharacters(in: .whitespacesAndNewlines)
        let title = base.isEmpty ? HealthWords.documents : base
        guard let d = ep.date else { return title }
        return "\(title) \u{00B7} \(HealthRead.shortDate(d))"
    }

    /// Gentle archive prompt only after all follow-ups passed/booked/hidden and all short courses ended.
    /// Returns false when already archived or when an episode has no short-term medicines or dated follow-ups.
    static func shouldPromptArchive(_ ep: HealthEpisodes.Episode, told: FolderTold, today: Day) -> Bool {
        if told.archivedEpisodes.contains(ep.sourceId) { return false }
        let followUps = ep.careSteps.filter {
            let k = HealthOrders.parseCareStep($0).kind
            return k == "follow_up" || k == "appointment"
        }
        let hasShortMeds = !ep.medicines.isEmpty
        let datedFollowUps = followUps.filter { (Day($0.due) ?? Day(HealthOrders.parseCareStep($0).due)) != nil }
        guard hasShortMeds || !datedFollowUps.isEmpty else { return false }
        let medsDone = ep.medicines.allSatisfy { isEnded($0, told: told, today: today) }
        let followUpsDone = followUps.allSatisfy { e in
            if told.bookedCareSteps.contains(e.id) || told.hiddenCareSteps.contains(e.id) { return true }
            let due = Day(e.due) ?? Day(HealthOrders.parseCareStep(e).due)
            return due.map { $0 < today } ?? false
        }
        return medsDone && followUpsDone
    }

    static func firstExplainAssistantIndex(entries: [(role: String, isText: Bool, hasText: Bool)]) -> Int? {
        entries.firstIndex { $0.role == "assistant" && $0.isText && $0.hasText }
    }

    static func explainPaperMeta(ref: ExplainRef, mails: [FolderMail], entries: [FolderEntry], zone: TimeZone = .current) -> String {
        guard ref.leads, ref.mail != 0 else { return "" }
        let paper = mails.first { $0.id == ref.mail }
        let mailEntries = entries.filter { $0.mail == ref.mail && !$0.gone }
        let kind = mailEntries.lazy.compactMap { e -> String? in
            switch e.kind {
            case .careStep, .safetyNet:
                let k = HealthOrders.parseCareStep(e).paperKind
                return k.isEmpty ? nil : k
            case .finding:
                let k = HealthOrders.parseFinding(e).paperKind
                return k.isEmpty ? nil : k
            default:
                return nil
            }
        }.first ?? ""
        let date = mailEntries.lazy.compactMap { e -> Day? in
            switch e.kind {
            case .diagnosis: FolderCheck.date(HealthRead.parseInfo(e).date)
            case .finding: FolderCheck.date(HealthOrders.parseFinding(e).date)
            case .careStep, .safetyNet: FolderCheck.date(HealthOrders.parseCareStep(e).date)
            case .medicine: FolderCheck.date(HealthOrders.parseInfo(e).written)
            default: nil
            }
        }.first ?? paper.map { Day($0.at, zone) }
        return HealthReview.humanPaperTitle(paper: paper, paperKind: kind, date: date)
    }

    static func careTeamCount(state: FolderState) -> Int {
        let practice = state.given.contains { $0.kind == .person && $0.label == "practice" && !$0.gone && !$0.value.isBlank } ? 1 : 0
        let people = state.people.filter { HealthPeople.isPersonRow($0) && $0.sure }.count
        return practice + people
    }

    static func conditionsCount(state: FolderState) -> Int {
        HealthRead.diagnosisRows(state.diagnoses).count + state.findings.filter { $0.sure && !$0.gone }.count
    }

    static func documentsCount(state: FolderState) -> Int {
        FolderPapers.groups(state.papers).count + Conversations.of(state.inside).count + state.waiting.count
    }
}
