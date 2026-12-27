import Foundation

/// Runs a Find a doctor search for a health folder and leaves one candidate card per doctor it could check.
nonisolated enum DoctorDesk {
    struct Spec: Equatable, Sendable {
        var kind = "", custom = "", town = "", region = "DE", insurance = ""
        var languages: [String] = []
        var depth = 6
        var language = "English"
        var nearHere = false
    }

    struct Status: Equatable, Sendable {
        var running = false, done = 0, total = 0
        var line = "", fault = "", noResults = ""
        var spec: Spec? = nil
        var cards: [DoctorFind.CandidateInfo] = []
    }
}

@MainActor extension FolderDesk {
    func doctorState(_ id: UUID) -> DoctorDesk.Status? { doctorStates[id] }
    func doctorSpec(_ id: UUID) -> DoctorDesk.Spec? { doctorSpecs[id] }

    func findDoctors(_ f: Folder, spec: DoctorDesk.Spec, origin: Spot? = nil) {
        doctorTasks[f.id]?.cancel()
        doctorSpecs[f.id] = spec
        doctorStates[f.id] = DoctorDesk.Status(running: true, line: "\(HealthWords.findingDoctors)...", spec: spec)
        let app = self.app
        let w = work
        let id = f.id
        doctorTasks[id] = Task {
            let status = await DoctorDeskRun.search(app: app, work: w, folderId: id, spec: spec, origin: origin) { st in
                guard !Task.isCancelled else { return }
                self.doctorStates[id] = st
            }
            if !Task.isCancelled {
                self.doctorStates[id] = status
                self.doctorTasks.removeValue(forKey: id)
            }
        }
    }

    func stopDoctors(_ id: UUID) {
        doctorTasks.removeValue(forKey: id)?.cancel()
        doctorStates[id] = DoctorDesk.Status(running: false, spec: doctorSpecs[id])
    }

    func sweepCandidates(_ f: Folder) {
        let w = work
        let all = f.entries
        if all.contains(where: { $0.kind == .candidate && !$0.gone && DoctorFind.expired(at: $0.at, now: .now, kept: $0.mine) }) {
            w.sweepCandidates(f)
        }
    }
}

@MainActor
enum DoctorDeskRun {
    static func search(app: AppModel, work w: FolderWork, folderId: UUID, spec: DoctorDesk.Spec, origin: Spot?, store: Bool = true, report: @escaping (DoctorDesk.Status) -> Void) async -> DoctorDesk.Status {
        let today = Day(.now, .current)
        let now = Date.now
        if store && !spec.insurance.isEmpty {
            if Task.isCancelled { return DoctorDesk.Status(running: false, spec: spec) }
        if let f = app.store.folder(folderId) {
                let old = w.savePracticeInsurance(f, insurance: spec.insurance)
                _ = old
            }
        }
        var origin = origin
        var town = spec.town.trimmingCharacters(in: .whitespacesAndNewlines)
        if town.isEmpty && spec.nearHere {
            if origin == nil, let got = try? await app.position.now() { origin = got.at.spot }
            if let o = origin, let area = await app.position.place(o)?.area {
                town = area.split(separator: ",").first.map(String.init)?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
            }
        }
        if origin == nil && !town.isEmpty {
            if let found = await app.position.find(town), let first = found.first { origin = first.spot }
        }
        let qlang = spec.language
        let custom = spec.custom.trimmingCharacters(in: .whitespacesAndNewlines)
        let kindWord = DoctorFind.kindWord(spec.region, spec.kind, custom)
        let queries = DoctorFind.queries(spec.region, spec.kind, town, qlang, custom)
        let registerQuery = spec.region.uppercased() == "DE" ? queries.last : nil
        var hits: [(WebHit, String)] = []
        for q in queries {
            if Task.isCancelled { return DoctorDesk.Status(running: false, spec: spec) }
            let got: [WebHit]
            do { got = try await Web.find(q, language: qlang).hits } catch { got = [] }
            let sourceKind = q == registerQuery ? "register" : "official"
            for h in got where !hits.contains(where: { $0.0.url == h.url }) { hits.append((h, sourceKind)) }
            if hits.count >= spec.depth * 2 { break }
        }
        if hits.isEmpty {
            return DoctorDesk.Status(running: false, noResults: HealthWords.noDoctors(plural(kindWord), spec.insurance), spec: spec)
        }
        let total = min(hits.count, spec.depth * 2)
        var cards: [DoctorFind.CandidateInfo] = []
        var seenNames = Set<String>()
        let notForMe = NotSuggestedStore(context: app.store.context).all
        let m: FolderModel
        do { m = try await w.model() } catch { return DoctorDesk.Status(running: false, fault: HealthWords.findingDoctors, spec: spec) }
        for (i, pair) in hits.enumerated() {
            if Task.isCancelled { return DoctorDesk.Status(running: false, spec: spec) }
            if cards.count >= spec.depth { break }
            let (hit, sourceKind) = pair
            // A place the person said is not for them is not read again.
            if notForMe.contains(where: { NotForMe.hitIs(title: hit.title, url: hit.url, snippet: hit.snippet, $0) }) { continue }
            let host = URL(string: hit.url)?.host?.lowercased().replacingOccurrences(of: "www.", with: "", options: .anchored) ?? ""
            report(DoctorDesk.Status(running: true, done: i + 1, total: total, line: "Reading \(host)...", spec: spec))
            guard let url = URL(string: hit.url), ["http", "https"].contains(url.scheme?.lowercased() ?? "") else { continue }
            let got = await HealthPage.fetch(hit.url, nil, conditional: false)
            if got.fault == HealthPage.robots || !(200..<300).contains(got.status) { continue }
            let base = got.url.isEmpty ? hit.url : got.url
            let doc = Web.facts(html: got.body, at: URL(string: base) ?? url)
            let text = String((doc.text.isEmpty ? got.body : doc.text).prefix(12_000))
            if text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty { continue }
            let system = HealthRead.doctorFacts(kindWord, qlang)
            let input = MailText.wrap(id: "doctor-page", from: "A doctor's page", subject: kindWord, date: "", body: text)
            guard let answer = try? await m.ask(system, input) else { continue }
            let page = DoctorFind.read(text, answer, base, today.iso, kind: sourceKind)
            if (page.facts["name"] ?? "").isEmpty && (page.facts["practice"] ?? "").isEmpty { continue }
            let key = (page.facts["name"] ?? "").trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
            let realKey = key.isEmpty ? host : key
            if !seenNames.insert(realKey).inserted { continue }
            var info = DoctorFind.CandidateInfo()
            info.insurance = spec.insurance
            info.originLat = origin?.lat
            info.originLon = origin?.lon
            info.searched = spec.kind
            info = DoctorFind.merge(info, page)
            if NotForMe.find(DoctorFind.place(info), notForMe) != nil { continue }
            let addr = info.address.trimmingCharacters(in: .whitespacesAndNewlines)
            if !addr.isEmpty, let spot = await app.position.coords(addr)?.spot {
                info.lat = spot.lat
                info.lon = spot.lon
            }
            cards.append(info)
        }
        if Task.isCancelled { return DoctorDesk.Status(running: false, spec: spec) }
        if store, let f = app.store.folder(folderId) {
            for info in cards { _ = w.addCandidate(f, info, at: now) }
            w.sweepCandidates(f, now: now)
        }
        if cards.isEmpty {
            return DoctorDesk.Status(running: false, noResults: HealthWords.noDoctors(plural(kindWord), spec.insurance), spec: spec, cards: [])
        }
        return DoctorDesk.Status(running: false, done: cards.count, total: cards.count, spec: spec, cards: cards)
    }

    private static func plural(_ kind: String) -> String {
        let k = kind.trimmingCharacters(in: .whitespacesAndNewlines)
        if k.isEmpty { return "doctors" }
        return k.lowercased().hasSuffix("s") ? k : k + "s"
    }
}
