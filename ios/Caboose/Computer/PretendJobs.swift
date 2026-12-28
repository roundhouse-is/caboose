#if DEBUG
import Foundation

/// The works of a pretend computer, one for each state that a card has, and what comes of a tap on them. All of it is invented. The Android app has the same.
@MainActor final class PretendJobs {
    private static var now: Int64 { Int64(Date().timeIntervalSince1970) }
    private static let photos = (1...12).map { ComputerPick(folder: "f-1", path: "Lake in summer/Picture \($0).jpg") }
    private static func job(_ job: ComputerJob, _ from: [ComputerPick]) -> ComputerWhat { .job(.init(job: job, from: from)) }
    private static func file(_ name: String, _ bytes: Int64) -> ComputerItem { .init(name: name, path: name, bytes: bytes, changed: now) }
    private static func moves(_ ok: String, inside: String? = nil) -> ComputerWorkState {
        .needsOk(.init(ok: ok, deed: .move, thing: "photos", place: .folder(.init(folder: "f-1", name: inside ?? "Photos 2026", inside: inside)), count: 48, folders: 5,
                       items: (1...20).map { .init(title: "Picture \($0).jpg") }, until: now + 86_400))
    }
    private static func work(_ id: String, _ kind: ComputerWorkKind, _ place: String, _ state: ComputerWorkState, _ tried: ComputerTried? = nil) -> ComputerWork {
        .init(work: id, kind: kind, place: place, started: now - 120, state: state, tried: tried)
    }

    static let notes: [JobNote] = [
        JobNote(computer: "pretend-1", work: "w-going", what: job(.smallerPhotos(.init(side: 1600)), photos), loses: ["otherPictures", "motion"]),
        JobNote(computer: "pretend-1", work: "w-asks", what: .sort(.init(folder: "f-1", inside: "Best", by: .month)), folder: "Best in Photos 2026"),
        JobNote(computer: "pretend-1", work: "w-press", press: PressNote(label: "Renew all", website: "library.example", means: "Renews the three books that you have borrowed.")),
        JobNote(computer: "pretend-1", work: "w-done", what: job(.smallerPhotos(.init(side: 1600)), Array(photos.prefix(3))), byRule: true),
        JobNote(computer: "pretend-1", work: "w-put", what: .put(.init(work: "w-done", folder: "f-1", inside: "")), folder: "Photos 2026"),
        JobNote(computer: "pretend-1", work: "w-stopped", what: job(.turnPhotos(.init(degrees: 90)), photos)),
        JobNote(computer: "pretend-1", work: "w-failed", what: job(.joinPdfs(.init(name: "Letters")), [.init(folder: "f-3", path: "Rent.pdf"), .init(folder: "f-3", path: "Müller, Café bill.pdf")])),
    ]

    private(set) var works: [ComputerWork] = [
        work("w-going", .job, "Photos 2026", .going),
        work("w-asks", .sort, "Photos 2026", moves("o-1", inside: "Best")),
        work("w-press", .act, "library.example", .needsOk(.init(ok: "o-2", deed: .press, thing: "Renew all", place: .website(.init(website: "library.example", address: "https://library.example/loans")), count: 1,
                                                                items: [.init(title: "Renews the three books that you have borrowed.", note: "2.50 EUR")], until: now + 300))),
        work("w-done", .job, "Photos 2026", .ended(.init(files: [file("Picture 1.jpg", 410_000), file("Picture 2.jpg", 388_000), file("Müller at the lake.jpg", 402_000)], count: 3, parcels: [], bytesBefore: 14_200_000, leftBehind: ["motion"]))),
        work("w-put", .put, "Photos 2026", .ended(.init(files: [], count: 3, parcels: [], undo: "d-1"))),
        work("w-stopped", .job, "Photos 2026", .stopped(.init(there: true, done: [.init(title: "Picture 1.jpg")], count: 4, open: 8))),
        work("w-failed", .job, "Tax and insurance papers of the whole family", .failed(.init(why: .damaged)), .init(asked: 2, worked: 0, failed: 1, files: [.init(file: .init(folder: "f-3", path: "Müller, Café bill.pdf"), why: .damaged)])),
    ]

    private func set(_ work: ComputerWork) -> ComputerCallResult { works = works.filter { $0.work != work.work } + [work]; return .work(work) }
    private func set(_ id: String, _ state: ComputerWorkState) -> ComputerCallResult {
        guard let w = works.first(where: { $0.work == id }) else { return .fault(.init(why: .notFound)) }
        _ = set(ComputerWork(work: w.work, kind: w.kind, place: w.place, started: w.started, doing: w.doing, state: state, tried: w.tried))
        return .done
    }
    /// A page to sign in, and the same after the password. What was typed into it is told to nobody.
    private var signedIn = false
    private var page: ComputerWebPage {
        .init(stamp: "p-1", title: "Town library", address: "https://library.example/login", text: signedIn ? "Your loans: The Lighthouse, Winter Birds." : "Sign in to see your loans.", cut: false, things: [
            .init(number: 1, kind: .field, label: "Library card", value: "Anna"), .init(number: 2, kind: .password, label: "Password"), .init(number: 3, kind: .button, label: "Sign in"),
            .init(number: 4, kind: .tick, label: "Stay signed in", on: false)], more: false, loads: false)
    }
    /// Nil when it is about something else.
    func call(_ call: ComputerCall) -> ComputerCallResult? {
        switch call {
        case .openWebsite, .lookAtPage: return .webPage(page)
        case .actOnPage(let a):
            switch a.step {
            case .secret:
                if a.yes != .person { return .fault(.init(why: .notAllowed)) }
                signedIn = true
            case .press: if let w = works.first(where: { $0.work == "w-press" }) { return .work(w) }
            default: break
            }
            return .webPage(page)
        case .start(let s):
            let state: ComputerWorkState = if case .sort = s.what { Self.moves(RequestId.new()) } else { .going }
            return set(Self.work(s.work, .job, "Photos 2026", state))
        case .allow(let a):
            if a.rule, a.work == "w-press" { return .fault(.init(why: .notAllowed)) }
            return set(a.work, a.yes ? .ended(.init(files: [], count: 48, parcels: [], moved: 48, folders: 5, undo: "d-2")) : .stopped(.init(there: false, done: [], count: 0, open: 48)))
        case .stop(let s): return set(s.work, .stopped(.init(there: false, done: [.init(title: "Picture 1.jpg")], count: 7, open: 5)))
        case .undo: return .done
        case .showList(let l):
            guard case .needsOk(let card)? = works.first(where: { $0.work == l.work })?.state else { return .tried(.init(asked: 1, worked: 1, failed: 0, files: [])) }
            return .moves(.init(moves: (1...8).map { .init(from: "Picture \($0).jpg", to: "June/Picture \($0).jpg") }, count: 48, more: "o-1:8", ok: card.ok))
        case .lookInto: return .fault(.init(why: .callNotKnown))
        default: return nil
        }
    }
}
#endif
