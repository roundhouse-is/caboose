import Foundation

/// What this phone tells the computers that it is connected to, see `ComputerIntroduce`. Nil is a field that is left out: the phone does not know.
nonisolated struct PhoneSays: Equatable, Sendable { var lacks: [String]?, ownVoice: Bool?, language: String? }

/// For what no service is set up on this phone. The Android app has the same rule, held by `computer/lacks.json`.
nonisolated enum PhoneLacks {
    static let chat = "chat", photos = "photos", hearing = "hearing", speaking = "speaking", decisions = "decisions", search = "search"
    static let all = [chat, photos, hearing, speaking, decisions, search]

    /// `services` has one row for each service: whether it does a job, and no entry when nobody knows yet. `shared` has one for each connected
    /// computer: the jobs that a service added there does, and nil when that is not known, see `counts`. A job that only somebody unknown may do is not
    /// called lacking, and then nothing is said at all, because the list is always the whole one.
    static func of(_ services: [[String: Bool]], shared: [Set<String>?]) -> [String]? {
        let open = all.filter { job in !services.contains { $0[job] == true } && !shared.contains { $0?.contains(job) == true } }
        if open.isEmpty { return open }
        return shared.contains(nil) || open.contains { job in services.contains { $0[job] == nil } } ? nil : open
    }

    /// The jobs that a service added at this computer does for this phone, see `counts`.
    @MainActor static func shared(_ view: ComputerDesk.View, now: Int = Int(Date().timeIntervalSince1970)) -> Set<String>? {
        guard let c = view.computer, c.access == .in else { return [] }
        return counts(said: c.state.map { shared($0) }, kept: c.shares, view.reach, contact: c.contact, now: now)
    }

    /// What counts of a computer that `said` it since the app started, or whose last word was `kept` from before. Nil when the phone does not
    /// know. One that is off counts as it was: it comes back, and nothing large is fetched for the time between. Without a last word the phone
    /// waits only for one that it heard within 7 days, so an old computer that never comes back holds nothing back.
    @MainActor static func counts(said: Set<String>?, kept: Set<String>?, _ reach: ComputerDesk.Reach, contact: Int, now: Int) -> Set<String>? {
        if let said { return said }
        if reach == .asking || reach == .here { return nil }
        return kept ?? (now - contact <= 7 * Since.day ? nil : [])
    }

    static func shared(_ state: ComputerState) -> Set<String> {
        let ai = state.ai, by: [(String, ComputerDoer?)] = [(chat, ai.answers), (photos, ai.photos), (hearing, ai.voice), (speaking, ai.aloud), (decisions, ai.decisions), (search, ai.search)]
        let done = Set(by.filter { if case .service? = $0.1 { true } else { false } }.map(\.0))
        // One that does not answer now is still there, also while the computer answers in its place.
        let refused = Set(WhoAnswers.refused(state).map(\.service))
        return state.services.contains { !refused.contains($0.service) } ? done.union([chat]) : done
    }

    /// The language of the person as a tag: the `setting`, else that of the `phone`.
    static func language(_ setting: String, phone: String) -> String? {
        let own = setting.trimmingCharacters(in: .whitespaces), tag = (own.isEmpty ? phone : own).replacingOccurrences(of: "_", with: "-")
        return tag.isEmpty ? nil : tag
    }
}

extension AppModel {
    /// What each service of this phone does. A connected computer is none, and the chats are looked at as if they had stayed where they were
    /// before it.
    var services: [[String: Bool]] {
        let own = settings.withoutComputers
        return own.servers.map { s in
            let list = states[s.url].list.flatMap { $0.models.isEmpty && $0.roundhouse ? nil : $0 }, chats = own.of(.chat).id == s.id
            func does(_ job: Job) -> Bool? {
                if s.service?.jobs.contains(job) == false { return false }
                let mine = own.of(job).id == s.id
                // Only a server that has the job is asked for its list. What another one could do counts when it is known.
                guard let l = list else { return mine ? nil : false }
                // One that has no list is there for the chats all the same.
                if job == .chat { return l.models.isEmpty || !l.models(for: .chat).isEmpty }
                let chosen = mine ? own.pick(job).model : ""
                return l.models.isEmpty || !l.kinds ? !chosen.isEmpty : !l.models(for: job).isEmpty || l.offered(for: job).contains { $0.id == chosen }
            }
            var row = [PhoneLacks.chat: does(.chat), PhoneLacks.hearing: does(.hear), PhoneLacks.speaking: does(.speak)]
            // Caboose reads photos, decides and searches by meaning only at the server of the chats, and searches at no paid service.
            if chats {
                let named = own.pick(.chat).model
                row[PhoneLacks.photos] = .some(list.map { caps(of: named.isEmpty ? chat(at: s.url, $0).model : named, on: s).vision })
                row[PhoneLacks.decisions] = .some(list.map { $0.decider != nil })
                row[PhoneLacks.search] = .some(s.service != nil ? false : list.map { !$0.embedders.isEmpty })
            } else { for job in [PhoneLacks.photos, PhoneLacks.decisions, PhoneLacks.search] { row[job] = false } }
            return row.compactMapValues(\.self)
        }
    }

    /// What this phone says of itself to the computers with these `views`.
    func says(_ views: [ComputerDesk.View]) -> PhoneSays {
        let hears = ear.ready || ear.attached && ear.can == .no && SystemEar.available
        // Until iOS has named its voices nobody knows whether it speaks.
        let voice = hears || phone.voices?.isEmpty == false ? true : phone.voices == nil || !ear.attached ? nil : false
        return PhoneSays(lacks: PhoneLacks.of(services, shared: views.map { PhoneLacks.shared($0) }), ownVoice: voice, language: PhoneLacks.language(settings.language, phone: Locale.preferredLanguages.first ?? ""))
    }
}
