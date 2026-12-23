import Foundation
import SwiftData

nonisolated struct DoctorDecision: Sendable {
    var spec: DoctorDesk.Spec
    var origin: Spot?
}

extension ChatModel {
    /// Runs the doctors tool: a plan card with Start, then the same research as Find a doctor, with the cards in the chat.
    func doctorsAction(_ a: Arguments) async throws -> String {
        let kind = a.text("kind").trimmingCharacters(in: .whitespacesAndNewlines)
        if let refusal = DoctorTool.checkKind(kind) { return refusal }
        let placeIn = a.text("place").trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ? "here" : a.text("place").trimmingCharacters(in: .whitespacesAndNewlines)
        let languages = a.text("languages").split(separator: ",").map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }.filter { !$0.isEmpty }
        let region = HealthRegion.current
        let folders = DoctorTool.healthFolders(app)
        var insurance = ""
        for f in folders {
            if let p = FolderPapers.counted(f.mails, f.entries).first(where: { $0.kind == .person && $0.label == "practice" && !$0.gone }) {
                let v = HealthOrders.parsePractice(p).insurance.trimmingCharacters(in: .whitespacesAndNewlines)
                if !v.isEmpty { insurance = v; break }
            }
        }
        var state = DoctorTool.ChatState()
        state.kind = kind; state.place = placeIn; state.languages = languages; state.region = region; state.insurance = insurance
        let e = Entry(order: 0, role: .system, kind: .doctors, text: state.encode())
        add(e)
        let entryId = e.id
        let decision: DoctorDecision? = await withCheckedContinuation { (cont: CheckedContinuation<DoctorDecision?, Never>) in
            doctorStarts[entryId] = cont
        }
        guard let decision else {
            state.status = DoctorTool.failed
            e.text = state.encode(); try? store.context.save()
            return ""
        }
        state.status = DoctorTool.running
        state.line = "\(HealthWords.findingDoctors)..."
        state.insurance = decision.spec.insurance
        state.region = decision.spec.region
        e.text = state.encode(); try? store.context.save()
        let folderId = DoctorTool.healthFolders(app).first?.id ?? UUID()
        let run = Task {
            await DoctorDeskRun.search(app: app, work: app.folders.work, folderId: folderId, spec: decision.spec, origin: decision.origin, store: false) { [weak self] status in
                guard let self, !Task.isCancelled else { return }
                if status.running, !status.line.isEmpty { state.line = status.line; e.text = state.encode() }
            }
        }
        doctorRuns[entryId] = run
        let result = await run.value
        doctorRuns.removeValue(forKey: entryId)
        state.line = ""
        if run.isCancelled {
            state.status = DoctorTool.failed
            state.message = HealthWords.searchStopped
            e.text = state.encode(); try? store.context.save()
            return ""
        }
        state.cards = result.cards
        if !result.fault.isEmpty {
            state.status = DoctorTool.failed; state.message = result.fault
        } else if result.cards.isEmpty {
            state.status = DoctorTool.noResults; state.message = result.noResults
        } else {
            state.status = DoctorTool.done
        }
        e.text = state.encode(); try? store.context.save()
        return HealthWords.doctorToolAnswer(state.cards.count, kind, placeIn)
    }

    /// The person tapped Stop on the running card of [e].
    func doctorStop(_ e: Entry) {
        doctorRuns.removeValue(forKey: e.id)?.cancel()
    }

    /// The person tapped Start on the plan card of [e].
    func doctorStart(_ e: Entry) {
        guard let cont = doctorStarts.removeValue(forKey: e.id) else { return }
        let state = DoctorTool.ChatState.decode(e.text)
        let folders = DoctorTool.healthFolders(app)
        let region = state.region.isEmpty ? HealthRegion.current : state.region
        var insurance = state.insurance.trimmingCharacters(in: .whitespacesAndNewlines)
        if insurance.isEmpty {
            for f in folders {
                if let p = FolderPapers.counted(f.mails, f.entries).first(where: { $0.kind == .person && $0.label == "practice" && !$0.gone }) {
                    let v = HealthOrders.parsePractice(p).insurance.trimmingCharacters(in: .whitespacesAndNewlines)
                    if !v.isEmpty { insurance = v; break }
                }
            }
        }
        if insurance.isEmpty { insurance = region.uppercased() == "DE" ? "public" : region.uppercased() == "GB" ? "nhs" : "" }
        let appLanguage = app.settings.spoken
        let regionLang = region.uppercased() == "DE" ? "German" : "English"
        let langs = state.languages.isEmpty ? Array(Set([appLanguage, regionLang].filter { !$0.isEmpty })).sorted() : state.languages
        let rawKind = state.kind.trimmingCharacters(in: .whitespacesAndNewlines)
        let key = HealthWords.referralKindKey(rawKind)
        let kindKey = key == "other" ? "other" : key
        let custom = kindKey == "other" ? rawKind : ""
        let p = state.place.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        let nearHere = ["", "here", "near here", "near me", "nearby"].contains(p)
        let spec = DoctorDesk.Spec(
            kind: kindKey, custom: custom, town: nearHere ? "" : state.place.trimmingCharacters(in: .whitespacesAndNewlines),
            region: region, insurance: insurance, languages: langs, depth: 6, language: appLanguage, nearHere: nearHere
        )
        let folderId = folders.first?.id ?? UUID()
        Task { @MainActor [weak self] in
            var origin: Spot? = nil
            if nearHere, let self { origin = (try? await self.app.position.now())?.at.spot }
            _ = folderId
            cont.resume(returning: DoctorDecision(spec: spec, origin: origin))
        }
    }
}
