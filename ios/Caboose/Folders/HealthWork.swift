import Foundation

/// Wave-2 health mutations on `FolderWork`: batch review keep/skip, category & course edits, medicine finish/stop, care-step booked/hide, episode archive, and saved Explain summaries.
extension FolderWork {
    private func updateTold(_ f: Folder, _ change: (inout FolderTold) -> Void) {
        var t = f.told
        change(&t)
        f.told = t
        settle(f)
    }

    /// Confirms all selected waiting health entries in one batch. Returns the pre-mutation snapshot for Undo.
    @discardableResult func keepWaitingBatch(_ f: Folder, entryIds: [Int]) -> [FolderEntry] {
        let ordered = f.entries.filter { entryIds.contains($0.id) && HealthReview.isWaiting($0) }.map(\.id)
        guard !ordered.isEmpty else { return [] }
        var seen: [Int: FolderEntry] = [:]
        for id in ordered {
            for old in keepWaiting(f, entryId: id) where seen[old.id] == nil {
                seen[old.id] = old
            }
        }
        return Array(seen.values)
    }

    /// Marks waiting health entries as skipped (`fix = .gone`) while keeping source papers in Papers. Returns pre-mutation snapshot for Undo.
    @discardableResult func skipWaitingBatch(_ f: Folder, entryIds: [Int]) -> [FolderEntry] {
        let target = Set(entryIds)
        var all = f.entries
        let t = now()
        var old: [FolderEntry] = []
        for i in all.indices where target.contains(all[i].id) && HealthReview.isWaiting(all[i]) {
            old.append(all[i])
            all[i].fix = .gone
            all[i].fixed = t
            all[i].confirmed = false
        }
        guard !old.isEmpty else { return [] }
        f.entries = all
        settle(f)
        return old
    }

    /// Moves a health entry between `.diagnosis` and `.finding`, preserving text, quote, date, and side. Returns old entry for Undo.
    @discardableResult func recategorizeHealthEntry(_ f: Folder, entryId: Int, to target: FolderEntry.Kind) -> [FolderEntry] {
        guard target == .diagnosis || target == .finding else { return [] }
        var all = f.entries
        guard let i = all.firstIndex(where: { $0.id == entryId && !$0.gone && ($0.kind == .diagnosis || $0.kind == .finding) }) else { return [] }
        let old = all[i]
        guard old.kind != target else { return [] }
        var next = old
        next.kind = target
        if target == .finding {
            let d = HealthRead.parseInfo(old)
            next.plan = HealthOrders.encodeFinding(FindingInfo(side: d.side, area: "", date: d.date, paperKind: ""))
        } else {
            let fn = HealthOrders.parseFinding(old)
            var d = DiagnosisInfo()
            d.side = fn.side
            d.date = fn.date
            next.plan = HealthRead.encode(d)
        }
        if !HealthReview.isWaiting(old) {
            next.fix = .mine
            next.fixed = now()
        }
        all[i] = next
        f.entries = all
        settle(f)
        return [old]
    }

    /// Updates course lifecycle and optional finite duration on a medicine entry (including waiting entries during Review). Returns old entry for Undo.
    @discardableResult func setHealthEntryCourse(_ f: Folder, entryId: Int, course: String, durationDays: Int?, endDate: String) -> [FolderEntry] {
        var all = f.entries
        guard let i = all.firstIndex(where: { $0.id == entryId && $0.kind == .medicine && !$0.gone }) else { return [] }
        let old = all[i]
        var info = HealthOrders.parseInfo(old)
        let norm = course.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        info.course = norm
        info.asNeeded = norm == HealthOrders.courseAsNeeded
        if norm == HealthOrders.courseShortTerm {
            info.durationDays = durationDays.flatMap { $0 > 0 ? $0 : nil }
            info.endDate = endDate.trimmingCharacters(in: .whitespacesAndNewlines)
        } else {
            info.durationDays = nil
            info.endDate = ""
        }
        all[i].plan = HealthOrders.encode(info)
        if !HealthReview.isWaiting(old) {
            all[i].fix = .mine
            all[i].fixed = now()
        }
        f.entries = all
        settle(f)
        return [old]
    }

    @discardableResult func markMedicineEnded(_ f: Folder, entryId: Int) -> [Int] {
        let was = f.told.endedMedicines
        guard !was.contains(entryId) else { return was }
        updateTold(f) { $0.endedMedicines.append(entryId) }
        return was
    }

    @discardableResult func restoreMedicine(_ f: Folder, entryId: Int) -> [Int] {
        let was = f.told.endedMedicines
        guard was.contains(entryId) else { return was }
        updateTold(f) { $0.endedMedicines.removeAll { $0 == entryId } }
        return was
    }

    func restoreEndedMedicines(_ f: Folder, _ was: [Int]) {
        updateTold(f) { $0.endedMedicines = was }
    }

    @discardableResult func markCareStepBooked(_ f: Folder, entryId: Int) -> [Int] {
        let was = f.told.bookedCareSteps
        guard !was.contains(entryId) else { return was }
        updateTold(f) { $0.bookedCareSteps.append(entryId) }
        return was
    }

    func restoreBookedCareSteps(_ f: Folder, _ was: [Int]) {
        updateTold(f) { $0.bookedCareSteps = was }
    }

    @discardableResult func hideCareStep(_ f: Folder, entryId: Int) -> [Int] {
        let was = f.told.hiddenCareSteps
        guard !was.contains(entryId) else { return was }
        updateTold(f) { $0.hiddenCareSteps.append(entryId) }
        return was
    }

    func restoreHiddenCareSteps(_ f: Folder, _ was: [Int]) {
        updateTold(f) { $0.hiddenCareSteps = was }
    }

    @discardableResult func archiveEpisode(_ f: Folder, sourceId: Int) -> [Int] {
        let was = f.told.archivedEpisodes
        guard !was.contains(sourceId) else { return was }
        updateTold(f) { $0.archivedEpisodes.append(sourceId) }
        return was
    }

    @discardableResult func restoreEpisode(_ f: Folder, sourceId: Int) -> [Int] {
        let was = f.told.archivedEpisodes
        guard was.contains(sourceId) else { return was }
        updateTold(f) { $0.archivedEpisodes.removeAll { $0 == sourceId } }
        return was
    }

    func restoreArchivedEpisodes(_ f: Folder, _ was: [Int]) {
        updateTold(f) { $0.archivedEpisodes = was }
    }

    /// Saves a summary of an Explain answer against its source paper in `FolderTold.savedExplains`. Returns previous map for Undo.
    @discardableResult func saveExplainSummary(_ f: Folder, mailId: Int, summary: String) -> [String: String] {
        let was = f.told.savedExplains
        let clean = summary.trimmingCharacters(in: .whitespacesAndNewlines)
        guard mailId > 0, !clean.isEmpty else { return was }
        updateTold(f) { $0.savedExplains["\(mailId)"] = clean }
        return was
    }

    func restoreSavedExplains(_ f: Folder, _ was: [String: String]) {
        updateTold(f) { $0.savedExplains = was }
    }
}
