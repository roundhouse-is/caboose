import Foundation
import SwiftData

/// The other folder that a card offers, see `JobArgs.other`. `taken` by a tap, which is a no to the one of the card.
@MainActor final class OtherFolder: Equatable {
    let label: String
    var taken = false
    init(_ label: String) { self.label = label }
    nonisolated static func == (a: OtherFolder, b: OtherFolder) -> Bool { a === b }
}

/// The cards of jobs in the chats: what is written on them, and what a tap on one does.
enum JobNotes {
    private static func row(_ context: ModelContext, _ work: ComputerId) -> (Entry, JobNote)? {
        let kind = Entry.Kind.computerJob.rawValue
        let all = (try? context.fetch(FetchDescriptor<Entry>(predicate: #Predicate { $0.kindName == kind }, sortBy: [.init(\.created, order: .reverse)]))) ?? []
        return all.lazy.compactMap { e in JobNote.of(e.text).flatMap { $0.work == work ? (e, $0) : nil } }.first
    }

    static func change(_ context: ModelContext, _ work: ComputerId, _ f: (inout JobNote) -> Void) {
        guard let (entry, note) = row(context, work) else { return }
        var next = note
        f(&next)
        if next != note { entry.text = next.encode(); try? context.save() }
    }

    /// The chat that waits for the answer to the card of this work.
    static func waiting(_ work: ComputerId) -> ChatModel? { Router.models.first { $0.approval?.work == work } }

    /// The person takes the other folder of a card that a chat waits for.
    static func other(_ work: ComputerId) {
        guard let chat = waiting(work), let other = chat.approval?.other else { return }
        other.taken = true
        chat.resolve(.no)
    }

    /// Applies an `Allow` answer onto `note`, recording terminal `Failed(unclear)` when a yes is unclear.
    nonisolated static func afterAllow(_ note: inout JobNote, ok: ComputerId, yes: Bool, result: ComputerCallResult, now: Int) {
        note.yes = yes; note.byRule = nil; note.answered = ok
        if yes, JobRun.isUnclear(result) { note.last = JobRun.unclear(note, now: now) }
    }

    /// What `JobTap.tryAgainWarned` sends: narrows to timed-out files only when every file in the job is accounted for.
    nonisolated static func retryWarned(_ note: JobNote, _ work: ComputerWork?) -> ComputerWhat? {
        guard case .job(let job)? = note.what, let work, let tried = work.tried,
              tried.worked >= 0, tried.failed >= 0, tried.more == nil,
              Int64(tried.worked) + Int64(tried.failed) == Int64(tried.asked) else { return note.what }
        let files = WorkRules.toTryAgain(work)
        return files.isEmpty ? note.what : .job(.init(job: job.job, from: files))
    }

    /// Nil when it was done.
    static func tap(_ entry: Entry, _ note: JobNote, _ tap: JobTap, _ list: CardList? = nil) async -> ComputerDesk.Said? {
        guard let context = entry.modelContext else { return .failed }
        let desk = ComputerShelf.shared.desk(note.computer), work = JobRun.known(desk.work(note.work), note.last)
        func change(_ f: (inout JobNote) -> Void) { Self.change(context, note.work, f) }
        func bad(_ h: ComputerDesk.Heard) -> ComputerDesk.Said? { switch h.result { case nil, .fault?: h.said; default: nil } }
        func anew(_ what: ComputerWhat) async -> ComputerDesk.Said? {
            let next = JobNote(computer: note.computer, name: desk.name, work: RequestId.new(), what: what, folder: note.folder)
            // Its card is there before the computer hears of it. When the app ends in between, the same job is asked for again and not another one.
            JobRun.starts.insert(next.work); defer { JobRun.starts.remove(next.work) }
            guard let row = add(next, beside: entry, context) else { return .failed }
            change { $0.wentOn = true }
            let heard = await desk.hear(.start(.init(work: next.work, what: what)))
            switch heard.result {
            case nil: Self.change(context, next.work) { $0.refused = .unreachable }
            case .work(let began)?: Self.change(context, next.work) { $0.last = began }
            default:
                // The computer said no, so there is no other job, and the card of before offers it again.
                if let open = Router.models.first(where: { m in m.entries.contains { $0 === row } }) { open.remove(row) } else { context.delete(row); try? context.save() }
                change { $0.wentOn = nil }
                return heard.said
            }
            return nil
        }
        let job: ComputerWhatJobInner? = if case .job(let j)? = note.what { j } else { nil }
        switch tap {
        case .yes, .no:
            guard case .needsOk(let card)? = work?.state else { return nil }
            let yes = tap == .yes
            // The chat that waits for the answer hears it first, and says it to the computer.
            if list == nil, let chat = waiting(note.work) { chat.resolve(yes ? .once : .no); return nil }
            guard let result = try? await desk.answers()?.answer(note.work, card, list, yes: yes, byItself: false) else { return .notReached }
            let unclear = yes && JobRun.isUnclear(result)
            let now = Int(Date().timeIntervalSince1970)
            change { JobNotes.afterAllow(&$0, ok: card.ok, yes: yes, result: result, now: now) }
            if let chat = entry.chat?.id { AutomationRun.answered(chat, context) }
            await desk.refresh()
            if unclear { return nil }
            if case .fault(let f) = result, f.why != .changed, f.why != .expired { return ComputerDesk.said(result, inside: true, away: nil) }
            return nil
        case .showList: return nil
        case .stop:
            let heard = await desk.hear(.stop(.init(work: note.work)))
            await desk.refresh()
            return bad(heard)
        case .undo:
            guard let did = work.flatMap(WorkRules.undo) else { return nil }
            let heard = await desk.hear(.undo(.init(did: did)), within: ComputerBound.of(.undo(.init(did: did))))
            switch heard.result {
            case .done?: change { $0.undone = 0; $0.undoneAt = Date.now.ms }
            case .moves(let m)?: change { $0.undone = m.count; $0.undoneAt = Date.now.ms }
            default: return heard.said
            }
            return nil
        case .goOn:
            guard let work, let what = note.what, let next = WorkRules.next(work, what) else { return nil }
            return await anew(next)
        case .tryAgain:
            if let work {
                guard let job else { return nil }
                return await anew(.job(.init(job: job.job, from: WorkRules.toTryAgain(work))))
            }
            // The same id never begins it twice.
            guard let what = note.what else { return nil }
            let heard = await desk.hear(.start(.init(work: note.work, what: what)))
            change {
                if case .work(let began)? = heard.result { $0.last = began; $0.refused = nil }
                if case .fault(let f)? = heard.result { $0.refused = f.why }
            }
            return bad(heard)
        case .tryAgainWarned:
            guard let what = JobNotes.retryWarned(note, work) else { return nil }
            return await anew(what)
        case .without:
            guard let work, let job else { return nil }
            return await anew(.job(.init(job: job.job, from: WorkRules.withoutThoseInTheWay(work, job))))
        }
    }

    /// The card of another job under this one, also in a chat that is not open.
    private static func add(_ note: JobNote, beside entry: Entry, _ context: ModelContext) -> Entry? {
        guard let chat = entry.chat else { return nil }
        let e = Entry(order: 0, role: .system, kind: .computerJob, text: note.encode())
        if let open = Router.models.first(where: { $0.chat?.id == chat.id }) { open.add(e); return e }
        e.order = (chat.entries.map(\.order).max() ?? -1) + 1
        context.insert(e); e.chat = chat
        try? context.save()
        return e
    }
}
