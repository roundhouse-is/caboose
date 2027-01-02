#if DEBUG
import CoreImage
import CryptoKit
import Foundation
import Network
import SwiftData
import SwiftUI
import UIKit
import UserNotifications
import WebKit

/// What gen.py drew in one picture, beside it in words.json.
private nonisolated struct PictureExpected: Decodable { let kind: String, lines: [String] }

/// What a debug build takes from its launch environment. A release build has none of this. The names are in docs/reference/debug-flags.md.
enum Debug {
    nonisolated static let env = ProcessInfo.processInfo.environment
    static var pictureLookDir: String? { env["CABOOSE_PICTURE_LOOK_DIR"] }

    private nonisolated static func wordTokens(_ lines: [String]) -> [String] {
        lines.flatMap { $0.split(whereSeparator: { $0.isWhitespace }) }.map { String($0).trimmingCharacters(in: CharacterSet.alphanumerics.inverted).lowercased() }.filter { !$0.isEmpty }
    }
    private nonisolated static func cameBack(_ expected: [String], _ got: [String]) -> Int {
        var left = got, n = 0
        for w in expected { if let i = left.firstIndex(of: w) { left.remove(at: i); n += 1 } }
        return n
    }

    @MainActor static func measurePictureLook(_ app: AppModel, _ dir: String) async {
        let url = URL(fileURLWithPath: dir), ext = ["jpg", "jpeg", "png", "webp"]
        let files = ((try? FileManager.default.contentsOfDirectory(at: url, includingPropertiesForKeys: nil)) ?? []).filter { ext.contains($0.pathExtension.lowercased()) }.sorted { $0.lastPathComponent < $1.lastPathComponent }
        let expected = ((try? Data(contentsOf: url.appending(path: "words.json"))).flatMap { try? JSONDecoder().decode([String: PictureExpected].self, from: $0) }) ?? [:]
        let look = app.pageLook(), ask: (String) async -> Bool? = { words in await app.pictureDocument(words) }
        let looker = app.pictureLooker(), model = looker?.id ?? "none", role = looker?.role ?? "none"
        var counts: [String: Int] = [:]
        for f in files {
            let started = Date()
            var outcome: PhotoLook.Outcome = .couldNotLook
            if let look, let raw = try? Data(contentsOf: f), let small = await PhotoPages.small(raw) {
                outcome = await look(await PhotoPages.upright(small)) ?? .couldNotLook
                if case .plain(let text, let reader) = outcome { outcome = await PhotoLook.byWords(text, ask: ask, fromReader: reader) }
            }
            let seconds = String(format: "%.2f", locale: Locale(identifier: "en_US_POSIX"), Date().timeIntervalSince(started))
            var kind = "could not look", sentence = "", lines: [String] = []
            if case .stated(let got) = outcome { kind = got.kind; sentence = got.sentence; lines = got.lines }
            counts[kind, default: 0] += 1
            var words = ""
            if let want = expected[f.lastPathComponent], [PhotoLook.paper, PhotoLook.screen, PhotoLook.label].contains(want.kind) {
                let total = wordTokens(want.lines)
                words = " words=\(cameBack(total, wordTokens(lines)))/\(total.count)"
            }
            print("LOOK file=\(f.lastPathComponent) kind=\(kind) sentence=\(sentence) model=\(model) role=\(role) seconds=\(seconds)\(words)")
        }
        for (k, n) in counts.sorted(by: { $0.key < $1.key }) { print("LOOK total kind=\(k) n=\(n)") }
    }

    /// The version that this iPhone is said to have had before, empty for one that kept nothing (`CABOOSE_NEWS_HAD=0.17.0`).
    static var newsHad: String? { env["CABOOSE_NEWS_HAD"] }
    /// The notices of Caboose stay with the app and are allowed, because the service of iOS can stall for minutes on a simulator (`CABOOSE_KEPT_NOTICES=1`).
    static var keptNotices: URL? {
        guard env["CABOOSE_KEPT_NOTICES"] != nil else { return nil }
        let file = URL.temporaryDirectory.appending(path: "kept-notices")
        if fresh { try? FileManager.default.removeItem(at: file) }
        return file
    }
    static var fresh: Bool { env["CABOOSE_FRESH"] != nil }
    /// A debug build asks Apple Maps for no address and no travel time by itself, so that no test and no invented trip gets there. `CABOOSE_TRAVEL_TIMES=on` turns it on,
    /// and a number is the answer of the seeds `onballleave`.
    static var travelTimes: Bool { env["CABOOSE_TRAVEL_TIMES"] == "on" }
    /// The test scheme sets it for the app that holds the unit tests.
    static var hostsTests: Bool { env["CABOOSE_TEST_HOST"] != nil }
    static var undo: Double? { env["CABOOSE_UNDO_SECONDS"].flatMap(Double.init) }
    static var notice: Double? { env["CABOOSE_NOTICE_SECONDS"].flatMap(Double.init) }

    /// Starts as after an install.
    static func reset() {
        Keychain.clear()
        Inbox.shared()?.clear()
        Notices.center.dropAllPending()
        Notices.center.dropAllShown()
        UserDefaults.standard.removePersistentDomain(forName: Bundle.main.bundleIdentifier ?? "")
        try? FileManager.default.removeItem(at: .applicationSupportDirectory.appending(path: "Caboose"))
    }

    /// The day that a trip page takes for today (`CABOOSE_SEED_TODAY=2026-12-26`), so a screenshot can show the trip on a hop day.
    static var today: Day? { env["CABOOSE_SEED_TODAY"].flatMap { Day($0) } }
    /// The minute of that day (`CABOOSE_SEED_TIME=15:00`), 9:00 without it.
    static var minute: Int { env["CABOOSE_SEED_TIME"].flatMap(FolderTrip.clock) ?? 9 * 60 }
    /// The clock of the folder pages (`CABOOSE_SEED_CLOCK=2027-03-18T12:00`), of which a day lasts a minute, so a page left open sees days go by.
    static var clock: Date? { env["CABOOSE_SEED_CLOCK"].flatMap { When.date($0, zone: .current) } }
    static func runClock(_ desk: FolderDesk) {
        guard let from = clock else { return }
        let start = Date.now, fast = 1_440.0
        desk.now = { from + Date.now.timeIntervalSince(start) * fast }
        desk.wait = { try await Task.sleep(for: .seconds($0 / fast)) }
    }

    static var seedScreen: String? { env["CABOOSE_SEED_SCREEN"] }
    /// The weather tool answers with the invented Ostrelde card, without the network.
    static var weatherSeed: Bool { env["CABOOSE_WEATHER_SEED"] == "1" }
    /// The year of 2 January in the notices of the seeded practice, so that they are never past: a notice goes with its last day.
    static var noticeYear: Int { let t = Day(.now, .current); return t.month == 1 && t.day <= 2 ? t.year : t.year + 1 }
    /// The trip to Lyon is from 12 to 16 March in the next year in which that is ahead of the day of the run. After it, its folder is one to close.
    static var tidySpring: Int { let today = Day(.now, .current); return today < Day("\(today.year)-03-12")! ? today.year : today.year + 1 }
    /// The day by which others have their turn in the seed `tidy` (`CABOOSE_SEED_DUE=2026-12-21`).
    static var tidyDue: String { env["CABOOSE_SEED_DUE"] ?? "2026-12-21" }
    static var tidySeed: String? { env["CABOOSE_SEED_TIDY"]?.lowercased() }
    static var privateSeed: String? { env["CABOOSE_SEED_PRIVATE"]?.lowercased() }
    static var pictureSeed: String? { env["CABOOSE_SEED_PICTURES"]?.lowercased() }
    static var changeSeed: String? { env["CABOOSE_SEED_CHANGE"]?.lowercased() }
    static var lookupSeed: String? { env["CABOOSE_SEED_LOOKUP"]?.lowercased() }
    static var healthSeed: String? { env["CABOOSE_SEED_HEALTH"] }
    static var healthOpenSheet: String?
    /// Where a seeded screen opens (`CABOOSE_SEED_SCROLL`): the part with that id at the top, `<id>@end` with the end of the part at the bottom,
    /// `end` at the end, or `top` at the start of a chat.
    static var seedScroll: (id: String, anchor: UnitPoint)? {
        guard let raw = env["CABOOSE_SEED_SCROLL"], !raw.isEmpty else { return nil }
        if raw.hasSuffix("@end") { return (id: String(raw.dropLast(4)), anchor: .bottom) }
        return (id: raw, anchor: raw == "end" ? .bottom : .top)
    }
    /// Where a seeded page or sheet opens: `seedScroll`, or Diagnoses for the seed `page-diagnoses`.
    static var pageSpot: (id: String, anchor: UnitPoint)? {
        if let s = seedScroll { return s }
        if healthSeed == "page-diagnoses" { return (id: HealthWords.diagnosesTitle, anchor: .top) }
        return nil
    }
    /// Invented practice search results and preview for the practice-find screenshots and UI tests.
    static var practiceSeedHits: [HealthCheck.PracticeHit] = []
    static var practiceSeedPreview: HealthPage.Preview?
    /// `on`, `off` or `none` pretends the phone has or has no screen lock for screenshots and UI tests.
    static var lockMode: String? { env["CABOOSE_LOCK"] }
    /// Every time in the background counts as this many minutes more for the lock (`CABOOSE_LOCK_AWAY=6`), so a test need not wait for them.
    static var lockAway: Double { env["CABOOSE_LOCK_AWAY"].flatMap(Double.init) ?? 0 }
    static var lockPromptResult: Bool { !["no", "deny"].contains(env["CABOOSE_LOCK_PROMPT"]?.lowercased() ?? "") }

    /// Seeds invented Your health states for screenshots and UI tests (`CABOOSE_SEED_HEALTH`).
    @MainActor
    static func seedHealth(_ app: AppModel, router: Router) {
        guard let mode = healthSeed else { return }
        if let look = env["CABOOSE_SEED_THEME"]?.lowercased(), let l = Settings.Look(rawValue: look) {
            app.settings.look = l
        }
        if lockMode == "off" { app.settings.lockOn = false }
        if !app.ready {
            app.settings.servers = [ModelServer(url: "http://127.0.0.1:1", name: "Roundhouse")]
            app.settings.out = false
        }
        app.greeting = false
        let ctx = app.store.context
        let zone = TimeZone.current
        let today = Day(.now, zone)
        let region = HealthRegion.current

        for old in app.store.everyFolder where old.isHealth { ctx.delete(old) }

        func makeHealthFolder() -> Folder {
            let f = Folder(name: HealthWords.yourHealth, at: .now)
            f.kindName = Folder.healthKind
            f.state = .kept
            f.said = Folder.none
            ctx.insert(f)
            app.store.number(f)
            return f
        }

        func ramiprilBeganForOrderToday() -> String {
            // runsOut = today + 5 working days, began = runsOut - 27 days (pack 28, 1/day).
            let runsOut = HealthOrders.stepForwardWorking(today, 5)
            return runsOut.plus(days: -27).iso
        }

        func medicineEntry(_ f: Folder, name: String, strength: String, info: MedicineInfo, mailId: Int = 0, doubt: FolderEntry.Doubt? = nil, confirmed: Bool = false, quote: String = "Added by you", at: Date = .now) -> FolderEntry {
            FolderEntry(
                id: f.numbered(),
                kind: .medicine,
                words: strength,
                value: name,
                quote: quote,
                mail: mailId,
                at: at,
                doubt: doubt,
                confirmed: confirmed,
                plan: HealthOrders.encode(info)
            )
        }

        func diagnosisEntry(_ f: Folder, words: String, translation: String, info: DiagnosisInfo, mailId: Int, doubt: FolderEntry.Doubt? = nil, confirmed: Bool = true) -> FolderEntry {
            let at = Day(info.date).map { Moment($0, 720).date(zone) } ?? .now
            return FolderEntry(
                id: f.numbered(),
                kind: .diagnosis,
                words: translation,
                value: words,
                quote: words,
                mail: mailId,
                at: at,
                doubt: doubt,
                confirmed: confirmed,
                plan: HealthRead.encode(info)
            )
        }

        func addSamplePapers(_ f: Folder) -> (letter1: FolderMail, letter2: FolderMail) {
            let d1 = today.plus(days: -9)
            let d2 = today.plus(days: -2)
            let p1 = FolderMail(
                id: f.numbered(), box: 0, uid: 0,
                subject: "Arztbrief Praxis Beispiel",
                at: Moment(d1, 600).date(zone),
                text: "Praxis Beispiel\n\(d1.day).\(d1.month).\(d1.year)\nDiagnosen:\nArterielle Hypertonie I10.90 G (Dauerdiagnose)\nMedikation:\nRamipril 5 mg 1-0-0 bei arterieller Hypertonie",
                place: .inside, byPerson: true, read: true, readAt: .now, paper: .document,
                file: PaperFile(name: "Arztbrief Praxis Beispiel.pdf", kind: PaperFile.pdf, size: 42_000), filed: .now
            )
            let p2 = FolderMail(
                id: f.numbered(), box: 0, uid: 0,
                subject: "Laborbefund Beispiel",
                at: Moment(d2, 600).date(zone),
                text: "Klinik Example, Labor\n\(d2.day).\(d2.month).\(d2.year)\nBlutzucker 6.1 mmol/l\nGesamtcholesterin 5.2 mmol/l\nEmpfehlung: Kontrolle in 6 Monaten.",
                place: .inside, byPerson: true, read: true, readAt: .now, paper: .document,
                file: PaperFile(name: "Laborbefund Beispiel.pdf", kind: PaperFile.pdf, size: 42_000), filed: .now
            )
            f.mails = [p1, p2]
            return (p1, p2)
        }

        func populateRich(_ f: Folder) {
            let (p1, p2) = addSamplePapers(f)
            let practice = FolderEntry(
                id: f.numbered(), kind: .person, label: "practice", words: "",
                value: "Praxis Beispiel", quote: "Added by you", mail: 0, at: .now,
                plan: HealthOrders.encodePractice(PracticeInfo(phone: "0221 5550100"))
            )

            var htInfo = DiagnosisInfo()
            htInfo.code = "I10.90"; htInfo.certainty = "G"; htInfo.chronic = "letter"; htInfo.date = today.plus(days: -42).iso
            let ht = diagnosisEntry(f, words: "Arterielle Hypertonie", translation: "High blood pressure", info: htInfo, mailId: p1.id)

            var dVInfo = DiagnosisInfo()
            dVInfo.code = "M51.2"; dVInfo.certainty = "V"; dVInfo.side = "links"; dVInfo.date = today.plus(days: -90).iso
            let dV = diagnosisEntry(f, words: "V. a. Bandscheibenprotrusion L4/5 links", translation: "Suspected bulging disc at L4/5, left", info: dVInfo, mailId: p2.id)

            var dGInfo = DiagnosisInfo()
            dGInfo.code = "M51.2"; dGInfo.certainty = "G"; dGInfo.side = "links"; dGInfo.date = today.plus(days: -14).iso
            let dG = diagnosisEntry(f, words: "Bandscheibenprotrusion L4/5 links", translation: "Bulging disc at L4/5, left", info: dGInfo, mailId: p2.id)

            var gInfo = DiagnosisInfo()
            gInfo.code = "K29.7"; gInfo.certainty = "A"; gInfo.date = today.plus(days: -60).iso
            let g = diagnosisEntry(f, words: "Verdacht auf Gastritis", translation: "Suspected stomach lining inflammation", info: gInfo, mailId: p1.id)

            var ramInfo = MedicineInfo()
            ramInfo.perDay = 1; ramInfo.pack = 28; ramInfo.began = today.plus(days: -20).iso; ramInfo.needs = 5; ramInfo.stage = "order"
            ramInfo.links = [MedicineLink(diagnosis: ht.id, by: "letter", day: htInfo.date)]
            let ram = medicineEntry(f, name: "Ramipril", strength: "5 mg", info: ramInfo, mailId: p1.id, confirmed: true, quote: "Ramipril 5 mg 1-0-0")

            var metInfo = MedicineInfo()
            metInfo.perDay = 2; metInfo.pack = 100; metInfo.began = today.plus(days: -45).iso; metInfo.needs = 5; metInfo.stage = "collect"; metInfo.ordered = today.iso
            let met = medicineEntry(f, name: "Metformin", strength: "500 mg", info: metInfo, mailId: p1.id, confirmed: true, quote: "Metformin 500 mg 1-0-1")

            var panInfo = MedicineInfo()
            panInfo.asNeeded = true; panInfo.pack = 14; panInfo.began = today.plus(days: -5).iso
            let pan = medicineEntry(f, name: "Pantoprazol", strength: "20 mg", info: panInfo, mailId: p1.id, confirmed: true, quote: "Pantoprazol 20 mg bei Bedarf")

            f.entries = [practice, ram, met, pan, ht, dV, dG, g]
            var told = f.told
            told.health = [p1.id, p2.id]
            f.told = told
            f.settle(zone)
        }

        func entry(_ f: Folder, _ kind: FolderEntry.Kind, label: String = "", words: String = "", value: String = "", quote: String = "", mailId: Int = 0, plan: String = "", added: Bool = false) -> FolderEntry {
            FolderEntry(id: f.numbered(), kind: kind, label: label, words: words, value: value, quote: quote, mail: mailId, at: .now, confirmed: true,
                        fix: added || mailId == 0 ? .mine : nil, fixed: added || mailId == 0 ? .now : nil, plan: plan)
        }
        let openSeeds = ["people", "people-empty", "person-add", "role", "find-start", "find-referral", "find-running", "cards", "no-results", "referral-paper", "page", "page-diagnoses", "order", "order-form", "order-mail", "order-mail-draft", "redeem", "redeem-ask", "redeem-card", "covered", "medicine", "check", "turn", "explain", "practice", "practice-find", "practice-card", "bring-busy", "missing", "book", "booked", "doctor-chat", "doctor-plan", "book-when", "book-when-time", "book-mail", "book-reason", "doctor-running", "doctor-nothing", "doctors", "add-doctor"]
        if openSeeds.contains(mode) { app.lock.seedOpen() }

        /// A page of an invented practice.
        func healthPdf() -> Data {
            UIGraphicsPDFRenderer(bounds: CGRect(x: 0, y: 0, width: 595, height: 842)).pdfData { c in
                c.beginPage()
                for (i, l) in ["Praxis Beispiel", "Beispielweg 4, 12345 Beispielstadt", "", "Bitte senden Sie den Fragebogen zurück."].enumerated() { (l as NSString).draw(at: CGPoint(x: 50, y: 60 + i * 26), withAttributes: [.font: UIFont.systemFont(ofSize: 16)]) }
            }
        }

        switch mode {
        case "start":
            app.folders.start = FolderStart()
            router.path = [.newFolder]
        case "card":
            app.folders.start = FolderStart(healthCard: true)
            router.path = [.newFolder]
        case "mail-step":
            var box = Mailbox("sam@example.org", Provider(name: "Fastmail", imap: "imap.example.com", smtp: "smtp.example.com"), user: "sam@example.org")
            box.read = true
            _ = try? app.mail.keep(box, "pass")
            var box2 = Mailbox("sam.work@example.net", Provider(name: "Other", imap: "imap.example.net", smtp: "smtp.example.net"), user: "sam.work@example.net")
            box2.read = true
            _ = try? app.mail.keep(box2, "pass")
            let keptIds = Set(app.mail.all.filter(\.read).map(\.id))
            app.folders.start = FolderStart(boxes: keptIds, healthCard: true, healthStep: 2)
            router.path = [.newFolder]
        case "people", "people-empty", "person-add", "role", "find-start", "find-referral", "find-running", "cards", "no-results", "referral-paper":
            let f = makeHealthFolder()
            var entries: [FolderEntry] = []
            var practiceInfo = PracticeInfo(); practiceInfo.phone = "0221 5550100"
            entries.append(entry(f, .person, label: "practice", value: "Praxis Beispiel", plan: HealthOrders.encodePractice(practiceInfo)))
            var preferred: FolderEntry?
            if mode != "people-empty" {
                let (p1orig, p2) = addSamplePapers(f)
                var p1 = p1orig
                p1.text = "Praxis Beispiel\nÜberweisung an Dermatologie, Terminservicestelle 123456789012\nDr Lena Beispiel, Hausärztin\nDr Max Muster, Dermatologe\nDr Anna Beispiel, Radiologin"
                f.mails = f.mails.map { $0.id == p1.id ? p1 : $0 }
                entries.append(entry(f, .person, label: "doctor", words: "Hausärztin", value: "Dr Lena Beispiel", quote: "Dr Lena Beispiel, Hausärztin", mailId: p1.id, plan: HealthPeople.encode(PersonInfo(role: "gp", phone: "0221 5550100"))))
                let pref = entry(f, .person, label: "doctor", words: "Dermatologe", value: "Dr Max Muster", quote: "Dr Max Muster, Dermatologe", mailId: p1.id, plan: HealthPeople.encode(PersonInfo(role: "preferred", place: "Hautpraxis Muster, Ringstraße 4")))
                entries.append(pref); preferred = pref
                entries.append(entry(f, .person, label: "doctor", words: "Radiologin", value: "Dr Anna Beispiel", quote: "Dr Anna Beispiel, Radiologin", mailId: p1.id, plan: HealthPeople.encode(PersonInfo(place: "Radiologie am Ring"))))
                entries.append(entry(f, .person, label: "doctor", words: "Apotheke", value: "Apotheke Beispiel", quote: "Added by you", plan: HealthPeople.encode(PersonInfo(role: "pharmacy", place: "Marktplatz 1")), added: true))
                var away = NoticeInfo(); away.kind = "away"; away.from = "\(noticeYear)-01-04"; away.to = "\(noticeYear)-01-15"; away.doctor = "Dr Max Muster"; away.seen = today.iso
                let awayText = "Dr. Max Muster ist vom 04.01.\(noticeYear) bis 15.01.\(noticeYear) nicht da."
                entries.append(FolderEntry(id: f.numbered(), kind: .notice, label: "away", words: awayText, value: "Dr Max Muster away 4 to 15 Jan", quote: awayText, mail: 0, at: .now, fix: .mine, fixed: .now, plan: HealthOrders.encodeNotice(away)))
                entries.append(entry(f, .person, label: "referral", words: "Abklärung eines Muttermals", value: "Dermatologie", quote: "Überweisung an Dermatologie, Terminservicestelle 123456789012", mailId: p1.id, plan: HealthPeople.encode(PersonInfo(code: "123456789012"))))
                var told = f.told; told.health = [p1.id, p2.id]; f.told = told
            }
            if mode == "cards" {
                func pg(_ kind: String = "official", _ host: String, _ facts: [String: String], _ lists: [String: [String]] = [:], _ reviews: DoctorFind.ReviewInfo? = nil, _ themes: [DoctorFind.ThemeInfo] = []) -> DoctorFind.DoctorPageInfo {
                    DoctorFind.DoctorPageInfo(url: "https://\(host)/", host: host, kind: kind, read: today.iso, ok: true, facts: facts, lists: lists, quotes: [:], reviews: reviews, themes: themes)
                }
                var full = DoctorFind.CandidateInfo()
                full.name = "Dr Lena Haut"; full.kind = "Dermatologin"; full.practice = "Hautpraxis Beispiel"; full.address = "Ringstraße 4, 50667 Köln"
                full.lat = 50.957; full.lon = 6.96; full.originLat = 50.938; full.originLon = 6.96; full.insurance = "public"; full.read = today.iso; full.registerUrl = "https://116117.example/arzt"
                full.pages = [
                    pg("official", "hautpraxis-beispiel.example", ["name": "Dr Lena Haut", "kind": "Dermatologin", "practice": "Hautpraxis Beispiel", "address": "Ringstraße 4, 50667 Köln", "new_patients": "yes", "phone": "0221 5550101", "hours": "Open now until 12:00"], ["insurance": ["public", "private"], "languages": ["German", "English"], "booking": ["online", "phone"]], DoctorFind.ReviewInfo(site: "example-reviews.de", stars: "4.4", of: "5", count: 87, recent: 23), [DoctorFind.ThemeInfo(theme: "waiting", count: 9, quote: "Man wartet lange.")]),
                    pg("register", "116117.example", ["name": "Dr Lena Haut", "address": "Ringstraße 4, 50667 Köln"], ["insurance": ["public"]]),
                ]
                var sparse = DoctorFind.CandidateInfo(); sparse.name = "Dr Max Muster"; sparse.kind = "Hausarzt"; sparse.practice = "Praxis Muster"; sparse.address = "Musterweg 2, 12345 Musterstadt"; sparse.insurance = "public"; sparse.read = today.iso
                sparse.pages = [pg("official", "praxis-muster.example", ["name": "Dr Max Muster", "kind": "Hausarzt", "practice": "Praxis Muster", "address": "Musterweg 2, 12345 Musterstadt", "phone": "0221 5550199"], ["insurance": ["public"]])]
                var closed = DoctorFind.CandidateInfo(); closed.name = "Dr Erika Muster"; closed.kind = "Dermatologin"; closed.practice = "Praxis am Markt"; closed.address = "Marktplatz 3, 50667 Köln"; closed.lat = 50.94; closed.lon = 6.96; closed.originLat = 50.938; closed.originLon = 6.96; closed.insurance = "public"; closed.read = today.plus(days: -1).iso; closed.registerUrl = "https://116117.example/arzt"
                closed.pages = [pg("official", "praxis-markt.example", ["name": "Dr Erika Muster", "kind": "Dermatologin", "practice": "Praxis am Markt", "address": "Marktplatz 3, 50667 Köln", "new_patients": "no", "closed": "21 Dec to 3 Jan", "phone": "0221 5550102"], ["insurance": ["private", "self_pay"], "languages": ["German"], "booking": ["mail"]])]
                for info in [full, sparse, closed] {
                    let card = FolderEntry(id: f.numbered(), kind: .candidate, words: [info.kind, info.practice, info.address].filter { !$0.isEmpty }.joined(separator: ", "), value: info.name, quote: "", mail: 0, at: .now, confirmed: true, plan: DoctorFind.encodeCandidate(info))
                    entries.append(card)
                }
            }
            f.entries = entries
            f.settle(zone)
            if mode == "person-add" { Debug.healthOpenSheet = "add-person" }
            if mode == "role" { Debug.healthOpenSheet = "role" }
            if mode == "find-start" { Debug.healthOpenSheet = "find" }
            if mode == "find-referral" { Debug.healthOpenSheet = "find:Dermatologie" }
            if mode == "find-running" {
                app.folders.doctorStates[f.id] = DoctorDesk.Status(running: true, done: 1, total: 4, line: "Reading hautsite.example...", spec: DoctorDesk.Spec(kind: "dermatologist", town: "Köln", region: "DE", insurance: "public", depth: 6))
            }
            if mode == "no-results" {
                app.folders.doctorStates[f.id] = DoctorDesk.Status(running: false, noResults: HealthWords.noDoctors("dermatologists", "public"), spec: DoctorDesk.Spec(kind: "dermatologist", town: "Köln", region: "DE", insurance: "public", depth: 6))
            }
            _ = preferred
            router.path = [.folder(f.id)]
        case "doctors", "add-doctor":
            let f = makeHealthFolder()
            for old in (try? ctx.fetch(FetchDescriptor<NotSuggested>())) ?? [] { ctx.delete(old) }
            var lind = PracticeInfo(phone: "0555 2201 11"); lind.address = "Rosengasse 2, Altbruck"; lind.site = "praxis-lind.example"
            var entries = [entry(f, .person, label: "practice", words: "Dr Mara Lind, family doctor", value: "Hausarztpraxis Lind", plan: HealthOrders.encodePractice(lind))]
            entries.append(entry(f, .person, label: "doctor", words: "Zahnarztpraxis Feld", value: "Dr Jonas Feld", quote: "Added by you",
                                 plan: HealthPeople.encode(PersonInfo(role: "dentist", phone: "0555 2290 75", address: "Bahnhofstrasse 30, Altbruck")), added: true))
            func pg(_ host: String, _ facts: [String: String], _ lists: [String: [String]] = [:], _ reviews: DoctorFind.ReviewInfo? = nil) -> DoctorFind.DoctorPageInfo {
                DoctorFind.DoctorPageInfo(url: "https://\(host)/", host: host, kind: "official", read: today.iso, ok: true, facts: facts, lists: lists, quotes: [:], reviews: reviews)
            }
            func doctor(_ name: String, _ address: String, north km: Double?, _ host: String, _ facts: [String: String], _ lists: [String: [String]] = [:], _ reviews: DoctorFind.ReviewInfo? = nil) -> DoctorFind.CandidateInfo {
                var d = DoctorFind.CandidateInfo(); d.name = name; d.address = address; d.searched = "gp"; d.insurance = "public"; d.read = today.iso
                d.originLat = 50.0; d.originLon = 8.0
                if let km { d.lat = 50.0 + km / 111.2; d.lon = 8.0 }
                var all = facts; all["name"] = name; all["address"] = address
                d.pages = [pg(host, all, lists, reviews)]
                return d
            }
            let found = [
                doctor("Dr Ines Varga", "Lindenweg 4, Altbruck", north: 0.6, "praxis-varga.example", ["new_patients": "yes", "open_now": "open until 18:00", "hours": "Mo bis Fr 8 bis 18", "phone": "0555 2203 18"],
                       ["insurance": ["public", "private"], "booking": ["online https://praxis-varga.example/termine", "phone"]], DoctorFind.ReviewInfo(site: "example-reviews.de", stars: "4.5", of: "5", count: 41, recent: 19)),
                doctor("Marktplatz Practice", "Marktplatz 9, Altbruck", north: 1.1, "marktplatz-practice.example", ["open_now": "open Saturday 09:00 to 12:00", "phone": "0555 2207 40"]),
                doctor("Dr Otto Brenner", "Kirchgasse 17, Oberwiesen", north: 6.8, "praxis-brenner.example", ["new_patients": "no", "phone": "0555 3140 02"]),
                doctor("Praxis am Bach", "Bachweg 5, Altbruck", north: nil, "praxis-bach.example", ["phone": "0555 2210 07"]),
            ]
            for info in found {
                entries.append(FolderEntry(id: f.numbered(), kind: .candidate, words: info.address, value: info.name, quote: "", mail: 0, at: .now, confirmed: true, plan: DoctorFind.encodeCandidate(info)))
            }
            f.entries = entries
            f.settle(zone)
            try? ctx.save()
            if mode == "add-doctor" { healthOpenSheet = "add-doctor" }
            router.path = [.folder(f.id)]
        case "book", "booked", "doctor-chat", "doctor-plan", "book-when", "book-when-time", "book-mail", "book-reason", "doctor-running", "doctor-nothing":
            let f = makeHealthFolder()
            let (p1orig, p2) = addSamplePapers(f)
            var p1 = p1orig
            p1.text = "Praxis Beispiel\nÜberweisung an Dermatologie, Terminservicestelle 123456789012\nBei Verdacht auf ein Muttermal."
            f.mails = f.mails.map { $0.id == p1.id ? p1 : $0 }
            var seededTold = f.told
            seededTold.health = [p1.id, p2.id]
            f.told = seededTold
            var practiceInfo = PracticeInfo(); practiceInfo.phone = "0221 5550100"
            var entries: [FolderEntry] = [entry(f, .person, label: "practice", value: "Praxis Beispiel", plan: HealthOrders.encodePractice(practiceInfo))]
            entries.append(entry(f, .person, label: "referral", words: "Abklärung eines Muttermals", value: "Dermatologie", quote: "Überweisung an Dermatologie, Terminservicestelle 123456789012", mailId: p1.id, plan: HealthPeople.encode(PersonInfo(code: "123456789012"))))
            func pg(_ kind: String = "official", _ host: String, _ facts: [String: String], _ lists: [String: [String]] = [:]) -> DoctorFind.DoctorPageInfo {
                DoctorFind.DoctorPageInfo(url: "https://\(host)/", host: host, kind: kind, read: today.iso, ok: true, facts: facts, lists: lists, quotes: [:])
            }
            let ins = region.uppercased() == "GB" ? "nhs" : "public"
            var lena = DoctorFind.CandidateInfo()
            lena.name = "Dr Lena Beispiel"; lena.kind = "Dermatologin"; lena.practice = "Hautpraxis Beispiel"; lena.address = "Ringstraße 4, 50667 Köln"
            lena.lat = 50.957; lena.lon = 6.96; lena.originLat = 50.938; lena.originLon = 6.96; lena.insurance = ins; lena.read = today.iso; lena.registerUrl = "https://116117.example/arzt"
            lena.pages = [
                pg("official", "hautpraxis-beispiel.example", ["name": "Dr Lena Beispiel", "kind": "Dermatologin", "practice": "Hautpraxis Beispiel", "address": "Ringstraße 4, 50667 Köln", "new_patients": "yes", "phone": "0221 5550101", "mail": "termine@hautpraxis-beispiel.example", "hours": "Mo bis Fr 8 bis 12", "open_now": "Open now until 12:00"], ["insurance": ["public", "private"], "languages": ["German", "English"], "booking": ["online https://hautpraxis-beispiel.example/termine", "phone", "mail", "form https://hautpraxis-beispiel.example/form"]]),
                pg("register", "116117.example", ["name": "Dr Lena Beispiel", "address": "Ringstraße 4, 50667 Köln"], ["insurance": ["public"]]),
            ]
            var max = DoctorFind.CandidateInfo(); max.name = "Dr Max Muster"; max.kind = "Hausarzt"; max.practice = "Praxis Muster"; max.address = "Musterweg 2, 12345 Musterstadt"; max.insurance = ins; max.read = today.iso
            max.pages = [pg("official", "praxis-muster.example", ["name": "Dr Max Muster", "kind": "Hausarzt", "practice": "Praxis Muster", "address": "Musterweg 2, 12345 Musterstadt", "phone": "0221 5550199"], ["insurance": ["public"]])]
            var erika = DoctorFind.CandidateInfo(); erika.name = "Dr Erika Muster"; erika.kind = "Dermatologin"; erika.practice = "Praxis am Markt"; erika.address = "Marktplatz 3, 50667 Köln"; erika.lat = 50.94; erika.lon = 6.96; erika.originLat = 50.938; erika.originLon = 6.96; erika.insurance = ins; erika.read = today.plus(days: -1).iso; erika.registerUrl = "https://116117.example/arzt"
            erika.pages = [pg("official", "praxis-markt.example", ["name": "Dr Erika Muster", "kind": "Dermatologin", "practice": "Praxis am Markt", "address": "Marktplatz 3, 50667 Köln", "new_patients": "no", "closed": "21 Dec to 3 Jan", "phone": "0221 5550102"], ["insurance": ["private", "self_pay"], "languages": ["German"], "booking": ["mail"]])]
            if ["book", "book-when", "book-when-time", "book-mail", "book-reason"].contains(mode) {
                let card = FolderEntry(id: f.numbered(), kind: .candidate, words: [lena.kind, lena.practice, lena.address].joined(separator: ", "), value: lena.name, quote: "", mail: 0, at: .now, confirmed: true, plan: DoctorFind.encodeCandidate(lena))
                entries.append(card)
                if mode == "book-mail" {
                    var box = Mailbox("sam@example.org", Provider(name: "Fastmail", imap: "imap.example.com", smtp: "smtp.example.com"), user: "sam@example.org")
                    box.send = true
                    _ = try? app.mail.keep(box, "pass")
                }
                f.entries = entries
                f.settle(zone)
                healthOpenSheet = mode
                router.path = [.folder(f.id)]
            } else if mode == "booked" {
                entries.append(entry(f, .person, label: "doctor", words: "Dermatologin, Hautpraxis Beispiel, Ringstraße 4, 50667 Köln", value: "Dr Lena Beispiel", quote: "Added by you", plan: HealthPeople.encode(PersonInfo(place: "Hautpraxis Beispiel, Ringstraße 4, 50667 Köln")), added: true))
                entries.append(FolderEntry(id: f.numbered(), kind: .appointment, label: "doctor", words: HealthWords.appointmentWith("Dr Lena Beispiel"), value: "\(today.iso)T23:59", quote: "Added by you", mail: 0, at: .now, confirmed: true, fix: .mine, fixed: .now))
                f.entries = entries
                f.settle(zone)
                router.path = [.folder(f.id)]
            } else {
                if mode == "booked" { f.entries = entries }
                f.entries = entries
                f.settle(zone)
                let chat = Chat(title: "Find a dermatologist", system: "")
                ctx.insert(chat)
                let q = Entry(order: 0, role: .user, text: "Find an English-speaking dermatologist near me")
                q.chat = chat; ctx.insert(q)
                var state = DoctorTool.ChatState()
                state.kind = mode == "doctor-plan" ? "dermatologist" : "Dermatologin"
                state.place = "Köln"; state.languages = ["English", "German"]; state.region = region.uppercased()
                state.insurance = mode == "doctor-plan" ? "" : ins
                if mode == "doctor-plan" {
                    state.status = DoctorTool.plan
                    let card = Entry(order: 1, role: .system, kind: .doctors, text: state.encode())
                    card.chat = chat; ctx.insert(card)
                } else if mode == "doctor-running" {
                    state.status = DoctorTool.running
                    state.line = "Reading hautsite.example..."
                    let card = Entry(order: 1, role: .system, kind: .doctors, text: state.encode())
                    card.chat = chat; ctx.insert(card)
                } else if mode == "doctor-nothing" {
                    state.status = DoctorTool.noResults
                    state.message = HealthWords.noDoctors("dermatologists", ins)
                    let card = Entry(order: 1, role: .system, kind: .doctors, text: state.encode())
                    card.chat = chat; ctx.insert(card)
                } else {
                    state.status = DoctorTool.done
                    state.cards = [lena, max, erika]
                    let a = Entry(order: 1, role: .assistant, text: "Here are three dermatologists near Köln.")
                    a.chat = chat; ctx.insert(a)
                    let card = Entry(order: 2, role: .system, kind: .doctors, text: state.encode())
                    card.chat = chat; ctx.insert(card)
                }
                router.path = [.chat(router.model(chat))]
            }
        case "page", "page-diagnoses", "order", "order-form", "order-mail", "order-mail-draft", "redeem", "redeem-ask", "redeem-card", "covered", "medicine":
            let f = makeHealthFolder()
            populateRich(f)
            if mode == "covered", let topPaper = f.mails.filter({ $0.isPaper }).max(by: { $0.at < $1.at }) {
                var told = f.told
                told.covered = [topPaper.id]
                f.told = told
            }
            if mode == "redeem" { app.settings.rxRedeem = "app" }
            if mode == "redeem-ask" { app.settings.rxRedeem = "" }
            if mode == "redeem-card" { app.settings.rxRedeem = "card" }
            if mode == "order-form" || mode == "order-mail" || mode == "order-mail-draft" {
                var all = f.entries
                if let idx = all.firstIndex(where: { $0.kind == .person && $0.label == "practice" }) {
                    var pInfo = HealthOrders.parsePractice(all[idx])
                    if mode == "order-form" {
                        pInfo.ways = ["form"]
                        pInfo.page = "https://praxis-beispiel.example/aktuelles"
                        pInfo.form = "https://praxis-beispiel.example/rezept"
                    } else {
                        pInfo.ways = ["mail"]
                        pInfo.mail = "rezepte@praxis-beispiel.example"
                        var box = Mailbox("sam@example.org", Provider(name: "Fastmail", imap: "imap.example.com", smtp: "smtp.example.com"), user: "sam@example.org")
                        box.send = true
                        _ = try? app.mail.keep(box, "pass")
                    }
                    all[idx].plan = HealthOrders.encodePractice(pInfo)
                    f.entries = all
                }
                healthOpenSheet = "order"
            }
            if mode == "order" { healthOpenSheet = "order" }
            if mode == "medicine" { healthOpenSheet = "medicine" }
            router.path = [.folder(f.id)]
        case "check":
            let f = makeHealthFolder()
            let (p1, _) = addSamplePapers(f)
            var ramInfo = MedicineInfo()
            ramInfo.perDay = 1; ramInfo.pack = 28; ramInfo.began = ramiprilBeganForOrderToday(); ramInfo.needs = 5; ramInfo.stage = "order"
            let ram = medicineEntry(f, name: "Ramipril", strength: "5 mg", info: ramInfo, confirmed: true)

            var waitMedInfo = MedicineInfo()
            waitMedInfo.perDay = 0.5; waitMedInfo.pack = 30
            let waitMed = medicineEntry(f, name: "Bisoprolol", strength: "2.5 mg", info: waitMedInfo, mailId: p1.id, doubt: .awaits, confirmed: false, quote: "Bisoprolol 2.5 mg 1/2-0-0")

            var waitDiagInfo = DiagnosisInfo()
            waitDiagInfo.code = "I10.90"; waitDiagInfo.certainty = "G"; waitDiagInfo.date = today.plus(days: -14).iso
            let waitDiag = diagnosisEntry(f, words: "Arterielle Hypertonie", translation: "High blood pressure", info: waitDiagInfo, mailId: p1.id, doubt: .awaits, confirmed: false)

            f.entries = [ram, waitMed, waitDiag]
            var told = f.told
            told.health = [p1.id]
            f.told = told
            f.settle(zone)
            router.path = [.folder(f.id)]
        case "turn":
            let f = makeHealthFolder()
            var ramInfo = MedicineInfo()
            ramInfo.perDay = 1; ramInfo.pack = 28; ramInfo.began = ramiprilBeganForOrderToday(); ramInfo.needs = 5; ramInfo.stage = "order"
            let ram = medicineEntry(f, name: "Ramipril", strength: "5 mg", info: ramInfo, confirmed: true)

            var metInfo = MedicineInfo()
            metInfo.perDay = 2; metInfo.pack = 100; metInfo.began = today.plus(days: -45).iso; metInfo.needs = 5; metInfo.stage = "collect"; metInfo.ordered = today.iso
            let met = medicineEntry(f, name: "Metformin", strength: "500 mg", info: metInfo, confirmed: true)

            f.entries = [ram, met]
            f.settle(zone)
            router.path = []
            _ = region
        case "explain":
            let f = makeHealthFolder()
            let (_, p2) = addSamplePapers(f)
            let title = HealthWords.explainTitle(FolderWords.subject(p2))
            let chat = Chat(title: title, system: "")
            ctx.insert(chat)
            let q = Entry(order: 0, role: .user, text: HealthWords.explainAsk)
            let a = Entry(order: 1, role: .assistant, text: """
            ### 1. The paper
            A radiology report (`Laborbefund Beispiel`) from Klinik Example.

            ### 2. In short
            The report describes a bulging disc at L4/5 on the left (`Bandscheibenprotrusion L4/5 links`) with no sign of nerve compression (`ohne Nervenkompression`).

            ### 3. Urgency
            The report does not say how urgent this is. Your doctor can.

            ### 4. Questions for your doctor
            - Should I continue my current exercises or change anything?
            - When should we follow up on the back symptoms?
            """)
            q.chat = chat; a.chat = chat
            ctx.insert(q); ctx.insert(a)
            ExplainChats.mark(chat.id, folder: f.id, mail: p2.id, app.links)
            let cm = router.model(chat)
            router.path = [.chat(cm)]
        case "locked":
            app.lock.reset()
            let f = makeHealthFolder()
            var ramInfo = MedicineInfo()
            ramInfo.perDay = 1; ramInfo.pack = 28; ramInfo.began = ramiprilBeganForOrderToday(); ramInfo.needs = 5; ramInfo.stage = "order"
            f.entries = [medicineEntry(f, name: "Ramipril", strength: "5 mg", info: ramInfo, confirmed: true)]
            f.settle(zone)
            router.path = []
        case "locked-timetable":
            // What is to do today, tomorrow and later, on the Timetable.
            app.lock.reset()
            let f = makeHealthFolder()
            f.entries = [(0, "Call the heart clinic"), (1, "Send the blood values"), (9, "Ask about Metformin")].map { n, w in
                FolderEntry(id: f.numbered(), kind: .step, words: w, yours: true, due: today.plus(days: n).iso, quote: "", mail: 0, at: .now, confirmed: true)
            }
            f.settle(zone)
            router.path = [.timetable]
        case "locked-page":
            app.lock.reset()
            let f = makeHealthFolder()
            var ramInfo = MedicineInfo()
            ramInfo.perDay = 1; ramInfo.pack = 28; ramInfo.began = ramiprilBeganForOrderToday(); ramInfo.needs = 5; ramInfo.stage = "order"
            f.entries = [medicineEntry(f, name: "Ramipril", strength: "5 mg", info: ramInfo, confirmed: true)]
            f.settle(zone)
            router.path = [.folder(f.id)]
        case "locked-chat", "locked-explain-list":
            app.lock.reset()
            let f = makeHealthFolder()
            let (_, p2) = addSamplePapers(f)
            let title = HealthWords.explainTitle(FolderWords.subject(p2))
            let chat = Chat(title: title, system: "")
            ctx.insert(chat)
            let q = Entry(order: 0, role: .user, text: HealthWords.explainAsk)
            let a = Entry(order: 1, role: .assistant, text: "The report describes a bulging disc at L4/5 on the left.")
            q.chat = chat; a.chat = chat
            ctx.insert(q); ctx.insert(a)
            ExplainChats.mark(chat.id, folder: f.id, mail: p2.id, app.links)
            router.path = mode == "locked-chat" ? [.chat(router.model(chat))] : []
        case "locked-answers":
            // Any other chat answers from the folder while it is locked.
            app.lock.reset()
            let f = makeHealthFolder(), chat = Chat(title: "An allergy", system: "")
            ctx.insert(chat)
            let q = Entry(order: 0, role: .user, text: "What am I allergic to?")
            let a = Entry(order: 1, role: .assistant, text: "According to your allergy pass of 25 December you are allergic to **penicillin** and **hazelnuts**.")
            a.steps = [Step(id: "seed-health", tool: MailTools.folder, arguments: #"{"action":"read","name":"Your health"}"#, state: .done, result: "about allergies", seconds: 0.2)]
            let c = Entry(order: 2, role: .assistant, kind: .folder, text: FolderSlip(f.id).text)
            for e in [q, a, c] { e.chat = chat; ctx.insert(e) }
            router.path = [.chat(router.model(chat))]
        case "locked-papers", "locked-mail":
            // A mail of the practice and the paper that it brought, both open to view after the lock.
            app.lock.reset()
            let f = makeHealthFolder(), at = Moment(today.plus(days: -2), 600).date(zone)
            var mail = FolderMail()
            mail.id = f.numbered(); mail.box = 1; mail.uid = 1; mail.sender = "praxis@beispiel.example"; mail.name = "Praxis Beispiel"; mail.subject = "Ihr Arztbrief"
            mail.at = at; mail.text = "Guten Tag,\nim Anhang finden Sie den Arztbrief vom Montag.\nPraxis Beispiel"; mail.place = .inside; mail.read = true; mail.readAt = .now; mail.filed = .now
            let kept = try? FolderFiles.put(app.store, healthPdf(), PaperFile.pdf)
            var paper = FolderMail(id: f.numbered(), box: 1, uid: 1, subject: "Arztbrief", at: at, text: "Praxis Beispiel\nBeispielweg 4, 12345 Beispielstadt\nDiagnosen: Arterielle Hypertonie",
                                   place: .inside, byPerson: true, read: true, readAt: .now, paper: .document, file: kept, filed: .now)
            paper.part = mail.id
            f.mails = [mail, paper]
            var told = f.told; told.health = [mail.id, paper.id]; f.told = told
            f.settle(zone)
            router.path = [.folder(f.id)] + (mode == "locked-mail" ? [.mail(FolderPlace(folder: f.id, mail: mail.id))] : [])
        case "locked-letter":
            app.lock.reset()
            let f = makeHealthFolder(), pdf = healthPdf()
            let chat = Chat(title: "A letter", system: ""), e = Entry(order: 0, role: .assistant, kind: .letter, text: "")
            var n = LetterNote(letter: Letter(sender: "Praxis Beispiel", date: today.plus(days: -3).iso, country: "DE", says: "It asks for the form.", items: [LetterItem(kind: .todo, words: "Send the form back", value: today.plus(days: 26).iso, quote: "Bitte senden Sie den Fragebogen zurück.")]))
            n.files = (try? app.store.keep(pdf, as: "pdf")).map { [$0] } ?? []
            n.home = f.id; n.kept = true
            ctx.insert(chat); e.letter = n; e.chat = chat; ctx.insert(e)
            router.path = [.chat(router.model(chat))]
        case "practice-find":
            let f = makeHealthFolder()
            let p = FolderEntry(id: f.numbered(), kind: .person, label: "practice", words: "", value: "Praxis Beispiel", quote: "", mail: 0, at: .now, fix: .mine, fixed: .now, plan: HealthOrders.encodePractice(PracticeInfo(phone: "0221 5550100")))
            f.entries = [p]
            f.settle(zone)
            practiceSeedHits = [
                HealthCheck.PracticeHit(name: "Praxis Beispiel", address: "Lindenweg 12, 50667 Musterstadt", site: "https://praxis-beispiel.example/", quote: "Praxis Beispiel, Lindenweg 12, 50667 Musterstadt"),
                HealthCheck.PracticeHit(name: "Praxis am Beispielplatz", address: "Marktstraße 3, 50667 Musterstadt", site: "https://beispielplatz.example/", quote: "Praxis am Beispielplatz, Marktstraße 3, 50667 Musterstadt"),
                HealthCheck.PracticeHit(name: "Hausarztpraxis Muster", address: "Bahnhofstraße 40, 50823 Neudorf", site: "https://muster.example/", quote: "Hausarztpraxis Muster, Bahnhofstraße 40, 50823 Neudorf"),
            ]
            practiceSeedPreview = HealthPage.Preview(hit: practiceSeedHits[0], page: "https://praxis-beispiel.example/aktuelles", title: "Aktuelles und Sprechzeiten", wayQuote: "Rezepte bitten wir über unser Online-Formular oder telefonisch zwischen 10 und 12 Uhr anzufordern.", ways: ["form", "phone"], mail: "rezepte@praxis-beispiel.example")
            healthOpenSheet = "practice-find"
            router.path = [.folder(f.id)]
        case "practice":
            let f = makeHealthFolder()
            var pInfo = PracticeInfo()
            pInfo.phone = "0221 5550100"; pInfo.page = "https://praxis-beispiel.example/aktuelles"; pInfo.site = "https://praxis-beispiel.example/"; pInfo.title = "Aktuelles und Sprechzeiten"
            pInfo.checked = Int64(Date.now.timeIntervalSince1970 * 1000); pInfo.wayQuote = "Rezepte bitten wir über unser Online-Formular oder telefonisch zwischen 10 und 12 Uhr anzufordern."
            let p = FolderEntry(id: f.numbered(), kind: .person, label: "practice", words: "", value: "Praxis Beispiel", quote: "", mail: 0, at: .now, fix: .mine, fixed: .now, plan: HealthOrders.encodePractice(pInfo))
            let seen = "\(noticeYear - 1)-12-14"
            let n1 = FolderEntry(id: f.numbered(), kind: .notice, label: "closed", words: "Die Praxis ist vom 24.12.\(noticeYear - 1) bis 02.01.\(noticeYear) geschlossen.", value: "Closed 24 Dec to 2 Jan", quote: "Die Praxis ist vom 24.12.\(noticeYear - 1) bis 02.01.\(noticeYear) geschlossen.", mail: 0, at: .now, fix: .mine, fixed: .now,
                plan: HealthOrders.encodeNotice(NoticeInfo(kind: "closed", from: "\(noticeYear - 1)-12-24", to: "\(noticeYear)-01-02", doctor: "", seen: seen)))
            let n2 = FolderEntry(id: f.numbered(), kind: .notice, label: "away", words: "Dr. Lena Beispiel ist vom 04.01.\(noticeYear) bis 15.01.\(noticeYear) nicht da.", value: "Dr Lena Beispiel away 4 to 15 Jan", quote: "Dr. Lena Beispiel ist vom 04.01.\(noticeYear) bis 15.01.\(noticeYear) nicht da.", mail: 0, at: .now, fix: .mine, fixed: .now,
                plan: HealthOrders.encodeNotice(NoticeInfo(kind: "away", from: "\(noticeYear)-01-04", to: "\(noticeYear)-01-15", doctor: "Dr Lena Beispiel", seen: seen)))
            let n3 = FolderEntry(id: f.numbered(), kind: .notice, label: "offer", words: "Grippeschutzimpfung: fragen Sie an der Rezeption.", value: "Flu jabs: ask at the desk", quote: "Grippeschutzimpfung: fragen Sie an der Rezeption.", mail: 0, at: .now, fix: .mine, fixed: .now,
                plan: HealthOrders.encodeNotice(NoticeInfo(kind: "offer", from: "", to: "", doctor: "", seen: seen)))
            var mInfo = MedicineInfo()
            mInfo.perDay = 1; mInfo.pack = 28; mInfo.began = "2026-11-28"; mInfo.needs = 1; mInfo.stage = "order"
            let med = FolderEntry(id: f.numbered(), kind: .medicine, words: "5 mg", value: "Ramipril", quote: "", mail: 0, at: .now, fix: .mine, fixed: .now, plan: HealthOrders.encode(mInfo))
            f.entries = [p, n1, n2, n3, med]
            f.settle(zone)
            router.path = [.folder(f.id)]
        case "someone", "someone-order":
            let f = Folder(name: HealthWords.someoneHealth("Mum"), at: .now)
            f.kindName = Folder.healthKind
            f.state = .kept
            f.said = Folder.none
            let pat = FolderEntry(id: f.numbered(), kind: .person, label: "patient", words: "", value: "Mum", quote: "Added by you", mail: 0, at: .now, confirmed: true, fix: .mine, fixed: .now)
            let p = FolderEntry(id: f.numbered(), kind: .person, label: "practice", words: "", value: "Praxis Beispiel", quote: "", mail: 0, at: .now, confirmed: true, fix: .mine, fixed: .now, plan: HealthOrders.encodePractice(PracticeInfo(phone: "0221 5550100")))
            var ramInfo = MedicineInfo()
            ramInfo.perDay = 1; ramInfo.pack = 28; ramInfo.began = ramiprilBeganForOrderToday(); ramInfo.needs = 5; ramInfo.stage = "order"
            let ram = medicineEntry(f, name: "Ramipril", strength: "5 mg", info: ramInfo, confirmed: true)
            f.entries = [pat, p, ram]
            ctx.insert(f)
            app.store.number(f)
            f.settle(zone)
            if mode == "someone-order" { healthOpenSheet = "order" }
            router.path = [.folder(f.id)]
        case "bring", "bring-first", "bring-busy":
            let f = makeHealthFolder()
            let (p1, p2) = addSamplePapers(f)
            var ramInfo = MedicineInfo()
            ramInfo.perDay = 1; ramInfo.pack = 28; ramInfo.began = today.plus(days: -2).iso; ramInfo.needs = 5; ramInfo.stage = "order"
            let waitMed = medicineEntry(f, name: "Ramipril", strength: "5 mg", info: ramInfo, mailId: p1.id, doubt: .awaits, confirmed: false, quote: "Ramipril 5 mg 1-0-0")
            f.entries = [waitMed]
            var told = f.told
            told.health = [p1.id, p2.id]
            f.told = told
            f.settle(zone)
            if mode == "bring" {
                app.folders.bring[f.id] = FolderDesk.BringState(endLine: HealthWords.broughtIn(added: 2, skipped: 1))
            } else if mode == "bring-busy" {
                app.folders.bring[f.id] = FolderDesk.BringState(reading: 2, total: 5)
            } else {
                app.settings.bringServer = ""
                healthOpenSheet = "bring-first"
            }
            router.path = [.folder(f.id)]
        case "missing":
            let f = makeHealthFolder()
            let d1 = today.plus(days: -5)
            let missingPaper = FolderMail(
                id: f.numbered(), box: 0, uid: 0,
                subject: "Arztbrief Praxis Beispiel",
                at: Moment(d1, 600).date(zone),
                text: "Praxis Beispiel\nRamipril 5 mg 1-0-0",
                place: .inside, byPerson: true, read: true, readAt: .now, paper: .shared,
                file: nil, filed: .now
            )
            f.mails = [missingPaper]
            var told = f.told
            told.health = [missingPaper.id]
            f.told = told
            f.settle(zone)
            router.path = [.folder(f.id)]
        case "someone-start":
            _ = makeHealthFolder()
            app.folders.start = FolderStart()
            router.path = [.newFolder]
        case "someone-whose":
            _ = makeHealthFolder()
            app.folders.start = FolderStart(healthSomeone: true, healthPatient: "Mum")
            router.path = [.newFolder]
        case "new-step1-ready":
            app.folders.start = FolderStart(step: 1, about: "My laptop repair")
            router.path = [.newFolder]
        case "new-step2":
            var box = Mailbox("sam@example.org", Provider(name: "Fastmail", imap: "imap.example.com", smtp: "smtp.example.com"), user: "sam@example.org")
            box.read = true
            _ = try? app.mail.keep(box, "pass")
            var box2 = Mailbox("sam.work@example.net", Provider(name: "Other", imap: "imap.example.net", smtp: "smtp.example.net"), user: "sam.work@example.net")
            box2.read = true
            _ = try? app.mail.keep(box2, "pass")
            let keptIds = Set(app.mail.all.filter(\.read).map(\.id))
            app.folders.start = FolderStart(step: 2, about: "My laptop repair", boxes: keptIds)
            router.path = [.newFolder]
        case "new-step3":
            app.folders.start = FolderStart(step: 3, about: "My laptop repair")
            router.path = [.newFolder]
        case "practice-card":
            let f = makeHealthFolder()
            var pInfo = PracticeInfo()
            pInfo.phone = "0221 5550100"; pInfo.phoneFromPage = true; pInfo.page = "https://praxis-beispiel.example/aktuelles"; pInfo.site = "https://praxis-beispiel.example/"; pInfo.title = "Aktuelles und Sprechzeiten"
            pInfo.checked = Int64(Date.now.timeIntervalSince1970 * 1000); pInfo.wayQuote = "Rezepte bitten wir über unser Online-Formular oder telefonisch zwischen 10 und 12 Uhr anzufordern."
            let p = FolderEntry(id: f.numbered(), kind: .person, label: "practice", words: "", value: "Praxis Beispiel", quote: "", mail: 0, at: .now, fix: .mine, fixed: .now, plan: HealthOrders.encodePractice(pInfo))
            f.entries = [p]
            f.settle(zone)
            healthOpenSheet = "practice"
            router.path = [.folder(f.id)]
        default:
            break
        }
        try? ctx.save()
    }
    /// Pretends this iPhone is below the memory that Parakeet needs, and fakes its own speech recognizer for screenshots and tests.
    static var forceEarUnfit: Bool { env["CABOOSE_FORCE_EAR_UNFIT"] == "1" }
    static var systemEarWords: String? { env["CABOOSE_SYSTEM_EAR_WORDS"].flatMap { $0.isEmpty ? nil : $0 } }
    static var systemEarNone: Bool { env["CABOOSE_SYSTEM_EAR_NONE"] == "1" }

    /// Seeds invented Your turn items for screenshots and manual checks (`CABOOSE_SEED_ACTIONS=demo|empty`).
    @MainActor
    static func seed(_ app: AppModel, router: Router) {
        guard let mode = env["CABOOSE_SEED_ACTIONS"] else { return }
        if !app.ready {
            app.settings.servers = [ModelServer(url: "http://127.0.0.1:1", name: "Demo")]
            app.settings.out = false
        }
        app.greeting = false
        let ctx = app.store.context
        router.actions.laterStore.clear()
        if mode == "demo" {
            let today = Day(.now, .current)
            let alreadySeeded = app.store.folders.contains { $0.name == "Flat on Elm Street" }
            if !alreadySeeded {
                let f = Folder(name: "Flat on Elm Street", at: .now)
                f.state = .kept
                f.entries = [
                    FolderEntry(
                        id: f.numbered(),
                        kind: .step,
                        words: "E-sign the flat contract",
                        yours: true,
                        due: today.iso,
                        quote: "Please sign and return.",
                        mail: 1,
                        at: .now,
                        fix: .mine,
                        fixed: .now
                    ),
                    FolderEntry(
                        id: f.numbered(),
                        kind: .event,
                        words: "Check updated key pickup date",
                        quote: "21 Dec",
                        mail: 1,
                        at: .now,
                        doubt: .asks
                    ),
                ]
                ctx.insert(f)

                let chat = Chat(title: "Oakridge & Streamly", system: "")
                ctx.insert(chat)

                var billOverdue = Bill(kind: .pay)
                billOverdue.payee = Bill.Field("Elm Power", .printed)
                billOverdue.amount = Bill.Field("84.30", .sum)
                billOverdue.due = Bill.Field(today.plus(days: -2).iso, .printed)
                let billEntry1 = Entry(order: 0, role: .assistant, kind: .bill, text: "")
                billEntry1.bill = billOverdue
                billEntry1.chat = chat
                ctx.insert(billEntry1)

                var billLater = Bill(kind: .pay)
                billLater.payee = Bill.Field("Streamly", .printed)
                billLater.amount = Bill.Field("14.99", .sum)
                billLater.due = Bill.Field(today.plus(days: 5).iso, .printed)
                let billEntry2 = Entry(order: 1, role: .assistant, kind: .bill, text: "")
                billEntry2.bill = billLater
                billEntry2.chat = chat
                ctx.insert(billEntry2)

                let letter = Letter(
                    sender: "City Tax Office",
                    date: today.plus(days: -3).iso,
                    country: "DE",
                    says: "Needs bank confirmation",
                    items: [
                        LetterItem(kind: .todo, words: "Confirm bank details", value: today.plus(days: 1).iso, quote: "Confirm by tomorrow")
                    ]
                )
                let letterEntry = Entry(order: 2, role: .assistant, kind: .letter, text: "")
                letterEntry.letter = LetterNote(letter: letter)
                letterEntry.chat = chat
                ctx.insert(letterEntry)

                let nextNum = (router.timetable.all.last?.number ?? 0) + 1
                let a = Automation(number: nextNum)
                a.name = "Morning mail digest"
                a.prompt = "Summarize urgent mail"
                a.due = a.next(after: router.timetable.phone.now())
                ctx.insert(a)
                let r = AutomationRun(at: .now, .open, "Ready to send confirmation?")
                r.automation = a
                ctx.insert(r)

                try? ctx.save()
            }
        } else if mode == "empty" {
            for f in app.store.folders { ctx.delete(f) }
            for a in router.timetable.all { ctx.delete(a) }
            if let chats = try? ctx.fetch(FetchDescriptor<Chat>()) {
                for c in chats { app.store.delete(c) }
            }
            try? ctx.save()
        }
        router.actions.bump()
        router.actions.sync(board: router.actionsBoard())
        switch env["CABOOSE_SEED_SCREEN"] {
        case "timetable":
            router.path = [.timetable]
        case "chats":
            router.path = []
        case "newchat":
            router.new()
        default:
            break
        }
    }

    /// Skips setup on a simulator.
    static func connect(_ app: AppModel) async {
        guard let raw = env["CABOOSE_SERVER_URL"], let at = Address.clean(raw) else { return }
        let key = env["CABOOSE_SERVER_KEY"] ?? ""
        guard case .listed(let list) = await Server(url: at.url, key: key).look() else { return }
        try? app.connect(url: at.url, key: key, list: list, chatModel: env["CABOOSE_CHAT_MODEL"])
        app.greeting = false
    }

    /// Asks this in a new chat, as the Shortcut does, so that a screen can be seen without a test runner.
    static func ask() { if let q = env["CABOOSE_ASK"], !q.isBlank { try? Wish.grant(.ask(q)) } }
    static var researchSeed: String? { env["CABOOSE_RESEARCH_SEED"].flatMap { $0.isEmpty ? nil : $0 } }
    static var connSeed: String? { env["CABOOSE_SEED_CONNECTIONS"].flatMap { $0.isEmpty ? nil : $0 } }
    static var mailAddSeed: String? { env["CABOOSE_MAIL_ADD_SEED"].flatMap { $0.isEmpty ? nil : $0 } }
    static var calendarSeed: String? { env["CABOOSE_SEED_CALENDARS"].flatMap { $0.isEmpty ? nil : $0 } }
    /// Towns the geocoder is said to know, for UI tests with invented places (`CABOOSE_SEED_PLACES=Selvhaven,Tindvik`).
    static var places: Set<String>? { env["CABOOSE_SEED_PLACES"].map { Set($0.split(separator: ",").map { $0.trimmingCharacters(in: .whitespaces) }) } }
    /// The nav seeds of trips: the page of one, step 1, 2 or 3 of a new one, a trip that asks When?, and one whose days a booking gave.
    static let tripSeeds: Set<String> = ["morningone", "morningmore", "morningbill", "trip", "tripstart", "tripcalendar", "tripwhere", "tripwhen", "tripknown", "tripother", "tripoutside", "triptickets", "triptells", "ticketday", "flightday", "flightdaychats", "flightboth", "flightclash", "ticketdaylost", "ticketdaynotice", "ticketdaylink", "ticketdaygo", "ticketdaystands", "tripcancelask", "tripcancelled", "tripreceipts", "tripnomail", "tripfailmail", "tripcalendarasks", "tripboarding1", "tripboarding2", "tripboardingcutout", "trippass", "triprental", "terms", "termschat", "tripnumbers", "tripafterrental", "tripbybooking", "tripstops", "tripstopsempty", "tripedit", "tripeditagain", "tripeditchats", "onball", "onballchats", "onballtrains", "onballafter", "onballreturn", "onballhealth", "onballsoon", "onballmerged", "onballflight", "onballvisits", "onballappointment", "onballcancelled", "onballmoved", "onballoneway", "onballhotel", "onballpaper", "onballearlier", "onballday", "onballdaylist", "onballdayeve", "onballdayevelist", "onballdaylost", "onballnotice", "onballnoticehealth", "onballnoticetoday", "onballeve", "onballstay", "onballleave", "onballleaveask", "onballleavevisit", "onballleavenotice", "onballleavenoticehealth", "onballasks", "onballasknotice", "onballasktime", "tripday", "tripdayrain", "tripdaybroken", "tripdayweb", "tripdaywait", "packing", "packingtrip"]
    static var navSeed: String? { env["CABOOSE_SEED_NAV"].flatMap { $0.isEmpty ? nil : $0 } }
    static var foldersSeed: String? { env["CABOOSE_SEED_FOLDERS"].flatMap { $0.isEmpty ? nil : $0 } }
    /// Invented data shared by the shell redesign screenshots on both phones (`home18`, `settings17`, `folders19`, `chat4`).
    static var shellSeed: String? { env["CABOOSE_SEED_SHELL"].flatMap { $0.isEmpty ? nil : $0 } }

    @MainActor
    static func seedShell(_ app: AppModel, router: Router) {
        guard let mode = shellSeed else { return }
        let url = env["CABOOSE_SERVER_URL"].flatMap { $0.isEmpty ? nil : $0 } ?? "http://127.0.0.1:1/"
        app.settings.servers = [ModelServer(id: ModelServer.first, url: url, name: "Roundhouse")]
        app.settings.out = false
        app.greeting = false
        let models = [ServerModel(id: "small-9b", tools: true), ServerModel(id: "speaks", kind: "speech")]
        app.states.set(url, list: ModelList(models: models, url: url))
        app.states.set(url, link: .ok)
        app.settings.jobs["chat"] = JobPick(server: ModelServer.first, model: "small-9b")
        app.settings.autoMode = false
        app.settings.instructions = ""
        app.settings.voice = ""
        app.settings.phoneSpeaks = false
        if let look = env["CABOOSE_SEED_THEME"]?.lowercased(), let l = Settings.Look(rawValue: look) { app.settings.look = l }
        let ctx = app.store.context
        for c in (try? ctx.fetch(FetchDescriptor<Chat>())) ?? [] { ctx.delete(c) }
        for f in app.store.everyFolder { ctx.delete(f) }
        for m in (try? ctx.fetch(FetchDescriptor<Memory>())) ?? [] { ctx.delete(m) }
        for d in (try? ctx.fetch(FetchDescriptor<Document>())) ?? [] { ctx.delete(d) }
        let now = Date.now
        router.path = []

        switch mode {
        case "home18", "home18empty", "home18many":
            let chat = Chat(title: "Boiler service quote", system: "")
            chat.created = now.addingTimeInterval(-600)
            chat.changed = now.addingTimeInterval(-600)
            ctx.insert(chat)
            let question = Entry(order: 0, role: .user, text: "Is 240 fair for a yearly boiler service?")
            let answer = Entry(order: 1, role: .assistant, text: "Quotes in your area mostly run from 180 to 260.")
            answer.model = "small-9b"
            ctx.insert(question); ctx.insert(answer)
            question.chat = chat; answer.chat = chat
            question.created = now.addingTimeInterval(-590); answer.created = now.addingTimeInterval(-580)
            chat.unseen = true

            let train = Chat(title: "Train to Harrowmere", system: "")
            train.created = now.addingTimeInterval(-86_400)
            train.changed = now.addingTimeInterval(-86_400)
            ctx.insert(train)
            let trip = Entry(order: 0, role: .user, text: "Which train gets to Harrowmere before noon?")
            ctx.insert(trip); trip.chat = train; trip.created = now.addingTimeInterval(-86_400)

            if mode != "home18empty" {
                let memory = Memory(text: "The boiler service is each autumn", learned: true)
                memory.created = now.addingTimeInterval(-1000)
                ctx.insert(memory)

                let doc = Document(name: "Boiler service report", about: "Yearly service and flue check", kind: DocKind.markdown)
                doc.created = now.addingTimeInterval(-900); doc.changed = now.addingTimeInterval(-900)
                ctx.insert(doc)
                doc.chat = chat
                _ = doc.add("# Boiler service report\n\nThe yearly service and flue check.", whole: true)
            }
            if mode == "home18many" {
                for (i, fact) in ["Rent is due on the first of the month", "The car goes to the garage in March", "Shoe size is 43", "The spare key is with the neighbour"].enumerated() {
                    let m = Memory(text: fact, learned: i % 2 == 0)
                    m.created = now.addingTimeInterval(Double(-2000 - i * 3600))
                    ctx.insert(m)
                }
                for (i, name) in ["Lease for the flat", "Garden plan", "Ferry timetable", "Car insurance letter"].enumerated() {
                    let d = Document(name: name, about: "Kept from a chat", kind: DocKind.markdown)
                    d.created = now.addingTimeInterval(Double(-5000 - i * 86_400)); d.changed = d.created
                    ctx.insert(d)
                    d.chat = chat
                    _ = d.add("# \(name)\n\nKept for later.", whole: true)
                }
            }
        case "aboutmefound", "aboutmefoundchat":
            // Seven trips to one place, one to another, and the bills of a subscription, for what Caboose counts. With `chat` the last question went out with it.
            app.settings.aboutCount = true; app.settings.aboutGone = [:]
            let today = Day(now, .current)
            func booking(_ f: Folder, _ day: Day) -> FolderMail { FolderMail(id: f.numbered(), box: 1, uid: f.next, sender: "tickets@rail.example", name: "Nordbahn", subject: "Your booking", at: Moment(day, 720).date(), text: "Your booking", place: .inside, read: true, readAt: now) }
            for (ago, ahead, paid, time, to) in [(20, 1, "69.00", "09:12", "Kornmark"), (41, 16, "29.00", "09:12", "Kornmark"), (68, 2, "64.00", "09:42", "Kornmark"), (83, 20, "31.00", "10:12", "Kornmark"), (125, 1, "59.00", "09:12", "Kornmark"), (167, 21, "33.00", "10:02", "Kornmark"), (202, 16, "31.00", "11:02", "Kornmark"), (230, 8, "40.00", "10:12", "Lindau")] {
                let day = today.plus(days: -ago), f = Folder(name: "\(to) in \(day.short.split(separator: " ")[1])", at: Moment(day.plus(days: -ahead), 720).date()), m = booking(f, day.plus(days: -ahead))
                f.kindName = Folder.tripKind; f.mails = [m]; f.state = .closed
                f.entries = [FolderEntry(id: f.numbered(), kind: .plan, words: "Train to \(to)", value: "\(day.iso)T\(time)", quote: "Your booking", mail: m.id, at: m.at, plan: Leg(type: Leg.train, number: "ICE 71", from: TripSpot(name: "Nordheim Süd"), to: TripSpot(name: to), end: "\(day.iso)T13:40").text),
                             FolderEntry(id: f.numbered(), kind: .money, label: "paid", words: "Paid", value: "\(paid) EUR", quote: "Your booking", mail: m.id, at: m.at)]
                ctx.insert(f)
            }
            let bills = Folder(name: "Your bills", at: now); bills.kindName = Folder.bills; bills.state = .kept
            for n in (0..<8).reversed() {
                let day = today.plus(days: -5).plus(months: -n), m = booking(bills, day)
                var i = FolderBill.Info(); i.payee = "Tonwelle"; i.amount = n > 3 ? "9.99" : "12.99"; i.currency = "EUR"; i.section = BillSections.subscriptions; i.how = "model"; i.paper = BillPaper.debit; i.paid = day.iso; i.sub.provider = "Tonwelle"; i.sub.what = "music"; i.sub.billing = "month"; i.sub.kind = "music"
                bills.mails.append(m); bills.entries.append(FolderEntry(id: bills.numbered(), kind: .step, label: FolderBill.pay, words: FolderBill.words(i), yours: true, quote: "Your booking", mail: m.id, at: m.at, plan: FolderBill.write(i)))
            }
            ctx.insert(bills)
            app.about.add("Window seat")
            if mode == "aboutmefoundchat" {
                Task {
                    // All of it counts, as after a few weeks.
                    for _ in 0..<4 { await app.countInsights(); for m in app.about.all where m.found { m.created = now.addingTimeInterval(-8 * 86_400); app.about.hold(m.id) } }
                    let c = Chat(title: "Train to Kornmark", system: "You are Caboose."), q = Entry(order: 0, role: .user, text: "Which train to Kornmark on Friday 15 January?"), r = Entry(order: 1, role: .assistant, text: "The **09:12** from Nordheim Süd, there at 11:40 with one change. Book it soon: two weeks ahead you paid 31.00 EUR on average, in the last three days 64.00 EUR.")
                    q.tail = Prompt.tail(q.text, system: "", memories: app.about.all.map(\.thing).filter { $0.topic == "travel" }.map { AboutMe.atEnd(AboutMe.words($0)) }, ranked: true, now: now, most: 9)
                    ctx.insert(c); ctx.insert(q); ctx.insert(r); q.chat = c; r.chat = c; try? ctx.save()
                }
            }
        case "aboutmepack":
            for (n, t) in DebugPack.things.enumerated() { let m = Memory(text: t.0, learned: false); m.topic = AboutMe.pack; m.pinned = t.1; m.created = now.addingTimeInterval(Double(n)); ctx.insert(m) }
        case "aboutmepayee":
            // Two bills of one payee and one of another, all kept.
            let bills = Chat(title: "Bills of the winter", system: ""); ctx.insert(bills)
            for (n, b) in [("Musterstrom GmbH", "DE71110220330123456789", "84.30", 5), ("Musterstrom GmbH", "DE71110220330123456789", "79.10", 35), ("Stadtwerke Südhang", "DE89370400440532013000", "41.00", 12)].enumerated() {
                var bill = Bill(kind: .pay); bill.payee = .init(b.0, .printed); bill.account = .init(b.1, .sum); bill.amount = .init(b.2, .printed); bill.keep = .kept
                let e = Entry(order: n, role: .assistant, kind: .bill, text: ""); e.bill = bill; e.created = now.addingTimeInterval(-Double(b.3) * 86_400); ctx.insert(e); e.chat = bills
            }
        case _ where mode.hasPrefix("aboutme"):
            // `aboutme0`, `aboutme1`, `aboutme` for one of each kind, and `aboutme25` or `aboutme300` for so many, `aboutmemem` with Nowledge Mem on.
            let night = Chat(title: "Night trains to Vienna", system: ""), asked = Entry(order: 0, role: .user, text: "I like night trains. Which one goes to Vienna?")
            ctx.insert(night); ctx.insert(asked); asked.chat = night
            func keep(_ text: String, _ topic: String, _ days: Double, always: Bool = false, never: Bool = false, chat: UUID? = nil, said: Bool = false) {
                let m = Memory(text: text, learned: chat != nil)
                m.topic = topic; m.created = now.addingTimeInterval(-days * 86_400); m.pinned = always; m.never = never; m.neverAt = never ? now : nil; m.chat = chat; m.said = said
                ctx.insert(m)
            }
            let n = Int(mode.dropFirst(7))
            if mode == "aboutmemem" { app.settings.mem.on = true; app.settings.mem.url = "http://127.0.0.1:1" }
            if n == nil || n == 1 { keep("Eats no meat", "food", 1, always: true, chat: night.id, said: true) }
            if let n, n > 1 {
                let words = ["Takes the train to Müller's Café, number", "Eats no", "Wears size", "Has a shelf for"]
                for i in 0..<n { keep("\(words[i % 4]) \(i + 1)", ["travel", "food", "shopping", "home", "other", ""][i % 6], Double(i % 400), always: i % 9 == 0) }
            }
            if n == nil {
                keep("Likes night trains with a bed, and hates to change in the middle of the night because the children wake up and nobody sleeps again before Donaudampfschifffahrtsgesellschaftskapitän", "travel", 3, chat: night.id, said: true)
                keep("Lives near the Lange Straße", "home", 40); keep("Meets Mr Müller on Mondays", "", 5, chat: UUID()); keep("Likes loud hostels", "travel", 6, never: true, chat: night.id)
                NotSuggestedStore(context: ctx).add(NotForMe.Place(name: "Café Brenner", address: "Lange Straße 7", reason: "too far"))
            }
        case "settings17":
            app.settings.voice = ""
        case "folders19":
            let chat = Chat(title: "Boiler service quote", system: "")
            chat.created = now.addingTimeInterval(-600)
            chat.changed = now.addingTimeInterval(-600)
            ctx.insert(chat)
            let today = Day(now, .current)
            // Two mailboxes on servers that do not exist. The second does not answer.
            let silent = ["Gmail", "Outlook"].compactMap { try? app.mail.keep(Mailbox("lena@\($0.lowercased()).example", Provider(name: $0, imap: "imap.mail.example", smtp: "smtp.mail.example")), "invented") }.last
            let names = ["Rent", "Boiler service", "Kitchen repair", "Harrowmere trip", "Car service"]
            let steps = ["Pay the rent", "Book the boiler check", "Order the kitchen tiles", "Book the Harrowmere train", "Send the car to the garage"]
            for i in 1...26 {
                let name = i <= names.count ? names[i - 1] : "Matter \(String(format: "%02d", i))"
                let f = Folder(name: name, at: now.addingTimeInterval(Double(-i * 60)))
                f.state = .kept
                f.checked = now
                f.saw(i >= 2 && i <= 5 ? now.addingTimeInterval(-6 * 86_400) : now)
                if i == 1 {
                    let entry = FolderEntry(id: f.numbered(), kind: .step, words: steps[0], yours: true, due: today.plus(days: 7).iso, quote: "Do it", mail: 0, at: now.addingTimeInterval(-60))
                    f.entries = [entry]
                }
                if i >= 2 && i <= 5 {
                    let at = now.addingTimeInterval(-5 * 86_400 - Double(i) * 3600)
                    f.mails = [FolderMail(id: f.numbered(), box: 1, uid: i, sender: "service@kestrel.example", name: "Kestrel Laptops", subject: "Update on your matter", at: at, text: "There is news about this matter.", place: .inside, read: true, readAt: at)]
                }
                // New mail while the other side has the step, new mail before a step that is far off, a step far off with a mailbox that is away for days, and a refused key.
                let far: [Int: (yours: Bool, days: Int?)] = [2: (false, nil), 5: (true, 22), 10: (true, 21), 11: (false, nil)]
                if let s = far[i] {
                    f.entries = [FolderEntry(id: f.numbered(), kind: .step, words: "The next step", yours: s.yours, due: s.days.map { today.plus(days: $0).iso } ?? "", quote: "Do it", mail: 0, at: now.addingTimeInterval(-6 * 86_400))]
                }
                f.checked = f.created
                if i == 10 { f.told.stop = LookStop(why: LookStop.mail, tries: 3, first: now.addingTimeInterval(-2 * 86_400), last: now, boxes: silent.map { [String($0)] }) }
                if i == 11 { f.told.stop = LookStop(why: LookStop.key, tries: 1, first: now, last: now) }
                if i == 13 { f.told.stop = LookStop(why: LookStop.other, tries: 3, first: now.addingTimeInterval(-2 * 86_400), last: now) }
                if i == 12 { f.told.stop = LookStop(why: LookStop.mail, tries: 1, first: now, last: now) }
                if i == 6 {
                    f.name = "Train tickets"
                    f.kindName = Folder.tripKind
                    f.trip = TripData(from: today.plus(days: -3).iso, to: today.plus(days: -2).iso)
                }
                if i == 7 {
                    f.name = "Your shopping"
                    ctx.insert(f)
                    app.store.number(f)
                    ctx.insert(ShopPage(folderId: f.id, role: "shopping"))
                    for j in 1...2 {
                        let order = Folder(name: "Order \(j)", at: now.addingTimeInterval(Double(-(100 + j) * 60)))
                        order.state = .kept
                        order.checked = order.created
                        ctx.insert(order)
                        app.store.number(order)
                        ctx.insert(ShopPage(folderId: order.id, role: "order", parentId: f.id, number: "204\(j)", shop: "Kornhaus"))
                    }
                    continue
                }
                if i == 8 {
                    f.entries = [FolderEntry(id: f.numbered(), kind: .event, words: "Policy renewed", quote: "Policy renewed", mail: 0, at: now.addingTimeInterval(-3 * 86_400))]
                }
                if i == 9 {
                    f.mails = [FolderMail(id: f.numbered(), box: 1, uid: 1, sender: "service@kestrel.example", name: "Kestrel Laptops", subject: "Your repair", at: now.addingTimeInterval(-5 * 86_400), text: "The repair is booked.", place: .inside, read: true, readAt: now.addingTimeInterval(-5 * 86_400))]
                }
                ctx.insert(f)
                app.store.number(f)
            }
            for (j, name) in ["Lisbon trip", "Old claim", "Winter coat", "Archived lease"].enumerated() {
                let f = Folder(name: name, at: now.addingTimeInterval(Double(-(27 + j) * 60)))
                f.state = .closed
                f.checked = now
                if j == 0 {
                    f.kindName = Folder.tripKind
                    f.trip = TripData(from: today.plus(days: -30).iso, to: today.plus(days: -24).iso, closed: true)
                }
                if j == 1 {
                    var t = f.told
                    t.closedOn = today.plus(days: -17).iso
                    f.told = t
                }
                if j == 2 {
                    f.entries = [FolderEntry(id: f.numbered(), kind: .money, label: "refund", words: "Refund", value: "49.00 EUR", quote: "Refunded 49.00 EUR", mail: 0, at: now.addingTimeInterval(-4 * 86_400))]
                }
                ctx.insert(f)
                app.store.number(f)
            }
        case "chat4":
            let chat = Chat(title: "Ferry to Example Island and the Long Crossing", system: "")
            chat.created = now.addingTimeInterval(-120)
            chat.changed = now.addingTimeInterval(-120)
            chat.unseen = true
            ctx.insert(chat)
            let question = Entry(order: 0, role: .user, text: "When does the ferry leave?")
            let answer = Entry(order: 1, role: .assistant, text: "At 9:15 and 16:40.")
            answer.model = "small-9b"
            ctx.insert(question); ctx.insert(answer)
            question.chat = chat; answer.chat = chat
            question.created = now.addingTimeInterval(-110); answer.created = now.addingTimeInterval(-100)
        default:
            break
        }
        try? ctx.save()
    }

    /// An invented trip folder with a train tomorrow and the real lookup's answer in a chat (`CABOOSE_SEED_LOOKUP=train`).
    @MainActor
    static func seedLookup(_ app: AppModel, router: Router) {
        guard lookupSeed == "train" else { return }
        let offline = env["CABOOSE_SERVER_URL"] ?? "http://127.0.0.1:1/"
        app.settings.servers = [ModelServer(id: ModelServer.first, url: offline, name: "Roundhouse")]
        app.settings.out = false
        app.greeting = false
        app.states.set(offline, list: ModelList(models: [ServerModel(id: "auto", tools: true)], url: offline))
        app.states.set(offline, link: .ok)
        if let look = env["CABOOSE_SEED_THEME"]?.lowercased(), let l = Settings.Look(rawValue: look) { app.settings.look = l }
        let ctx = app.store.context
        for c in (try? ctx.fetch(FetchDescriptor<Chat>())) ?? [] { ctx.delete(c) }
        for f in app.store.folders { ctx.delete(f) }
        let now = Date.now, zone = TimeZone.current
        let day = Day(now, zone).plus(days: 1)
        let folder = Folder(name: "Trip to Kornmark", at: now)
        folder.state = .kept; folder.kindName = Folder.tripKind; folder.checked = now
        ctx.insert(folder)
        app.store.number(folder)
        folder.entries = [
            FolderEntry(id: folder.numbered(), kind: .plan, words: "Train to Kornmark", value: "\(day.iso)T10:30",
                        quote: "Train R 41 Selvhaven to Kornmark on \(day.long) at 10:30.", mail: 0, at: now,
                        plan: Leg(type: Leg.train, number: "R 41", from: TripSpot(name: "Selvhaven"), to: TripSpot(name: "Kornmark"), end: "\(day.iso)T12:10").text),
        ]
        let chat = Chat(title: "When is my train", system: "")
        chat.created = now.addingTimeInterval(-60); chat.changed = now.addingTimeInterval(-40)
        ctx.insert(chat)
        let ask = Entry(order: 0, role: .user, text: "when is my train tomorrow")
        ctx.insert(ask); ask.chat = chat
        try? ctx.save()
        Task { @MainActor in
            let result = (try? await CalendarRead.run("tomorrow", "", "train", off: [], askUser: false,
                folders: { [app] _, _ in .read(DayLookup.entries(app.folders.work.all)) },
                mail: { _, _, _ in .notSearched("No mail account is connected.") })) ?? ""
            guard result.contains("Train R 41 to Kornmark"), result.contains("10:30"), result.contains("folder Trip to Kornmark") else { return }
            let answer = Entry(order: 1, role: .assistant, text: "Your train R 41 to Kornmark leaves tomorrow at 10:30. It comes from the folder Trip to Kornmark.")
            answer.created = now.addingTimeInterval(-40)
            ctx.insert(answer); answer.chat = chat
            try? ctx.save()
            router.open(router.model(chat))
        }
    }

    /// Invented folders for the Chats shelf and the Folders page (`CABOOSE_SEED_FOLDERS=thirty`).
    @MainActor
    static func seedFolders(_ app: AppModel, router: Router) {
        guard foldersSeed == "thirty" else { return }
        let offline = "http://127.0.0.1:1/"
        app.settings.servers = [ModelServer(id: ModelServer.first, url: offline, name: "Roundhouse")]
        app.settings.out = false
        app.greeting = false
        app.states.set(offline, list: ModelList(models: [ServerModel(id: "auto", tools: true)], url: offline))
        app.states.set(offline, link: .ok)
        if let look = env["CABOOSE_SEED_THEME"]?.lowercased(), let l = Settings.Look(rawValue: look) { app.settings.look = l }
        let ctx = app.store.context
        for c in (try? ctx.fetch(FetchDescriptor<Chat>())) ?? [] { ctx.delete(c) }
        for f in app.store.folders { ctx.delete(f) }
        let now = Date.now
        let chat = Chat(title: "Boiler service quote", system: "")
        chat.created = now; chat.changed = now; ctx.insert(chat)
        let e = Entry(order: 0, role: .user, text: "Is 240 fair for a yearly service?")
        ctx.insert(e); e.chat = chat
        for i in 1...30 {
            let f = Folder(name: String(format: "Folder %02d", i), at: now.addingTimeInterval(Double(-i * 60)))
            f.state = .kept
            f.checked = now
            ctx.insert(f)
            app.store.number(f)
        }
        try? ctx.save()
    }

    /// Seeds invented chats, a linked folder, an unseen answer, a marked row and a kept temporary chat (`CABOOSE_SEED_NAV=chats`).
    @MainActor
    static func seedNav(_ app: AppModel, router: Router) {
        guard navSeed == "chats" else { return }
        let offline = "http://127.0.0.1:1/"
        app.settings.servers = [ModelServer(id: ModelServer.first, url: offline, name: "Roundhouse")]
        app.settings.out = false
        app.greeting = false
        app.states.set(offline, list: ModelList(models: [ServerModel(id: "auto", tools: true)], url: offline))
        app.states.set(offline, link: .ok)
        if let look = env["CABOOSE_SEED_THEME"]?.lowercased(), let l = Settings.Look(rawValue: look) { app.settings.look = l }
        let ctx = app.store.context
        for c in (try? ctx.fetch(FetchDescriptor<Chat>())) ?? [] { ctx.delete(c) }
        for f in app.store.folders { ctx.delete(f) }
        let now = Date.now

        let folder = Folder(name: "Boiler repair", at: now)
        folder.state = .kept
        ctx.insert(folder)

        let quote = Chat(title: "Boiler service quote", system: "")
        quote.created = now.addingTimeInterval(-600)
        quote.changed = now.addingTimeInterval(-600)
        ctx.insert(quote)
        let qEntry = Entry(order: 0, role: .user, text: "Is 240 EUR fair for a yearly boiler service?")
        ctx.insert(qEntry); qEntry.chat = quote

        let letter = Chat(title: "Tax letter", system: "")
        letter.created = now.addingTimeInterval(-1800)
        letter.changed = now.addingTimeInterval(-1800)
        letter.unseen = true
        ctx.insert(letter)
        let lUser = Entry(order: 0, role: .user, text: "What does this tax letter ask for?")
        let lAns = Entry(order: 1, role: .assistant, text: "It asks you to confirm your bank details by 8 January.")
        ctx.insert(lUser); lUser.chat = letter
        ctx.insert(lAns); lAns.chat = letter

        let about = Chat(title: "Boiler check", system: "")
        about.created = now.addingTimeInterval(-3600)
        about.changed = now.addingTimeInterval(-3600)
        ctx.insert(about)
        let aEntry = Entry(order: 0, role: .user, text: "Do I need to be home for the whole slot?")
        ctx.insert(aEntry); aEntry.chat = about

        let tickets = Chat(title: "Train tickets to Graz", system: "")
        tickets.created = now.addingTimeInterval(-3 * 86400)
        tickets.changed = now.addingTimeInterval(-3 * 86400)
        ctx.insert(tickets)
        let tEntry = Entry(order: 0, role: .user, text: "Which train leaves before nine?")
        ctx.insert(tEntry); tEntry.chat = tickets

        let dentist = Chat(title: "Dentist appointment", system: "")
        dentist.created = now.addingTimeInterval(-5 * 86400)
        dentist.changed = now.addingTimeInterval(-5 * 86400)
        ctx.insert(dentist)
        let dEntry = Entry(order: 0, role: .user, text: "Move Thursday's checkup to Friday")
        ctx.insert(dEntry); dEntry.chat = dentist

        try? ctx.save()
        FolderChats.mark(about.id, folder.id, app.links)

        if let tempStore = try? Store.temporary() {
            let tc = Chat(title: "Temporary chat", system: "")
            tempStore.context.insert(tc)
            let tu = Entry(order: 0, role: .user, text: "Check train times to Harrowmere")
            let ta = Entry(order: 1, role: .assistant, text: "Trains leave at 07:42 and 08:42.")
            tempStore.context.insert(tu); tu.chat = tc
            tempStore.context.insert(ta); ta.chat = tc
            try? tempStore.context.save()
            let held = ChatModel(app, store: tempStore, chat: tc)
            router.path = [.chat(held)]
            router.path = []
        }
        router.markReturned(.chat(quote.id))
    }

    /// Seeds an invented trip of three stops whose line names the first, with two stops new since the last visit, and opens its page
    /// (`CABOOSE_SEED_NAV=trip`).
    @MainActor
    static func seedTrip(_ app: AppModel, router: Router) {
        // A trip folder closes by itself 14 days after its trip. The made trips have fixed days, so they are marked as closed once, as after Open
        // again, and stay open whatever day a test runs on.
        defer { for f in app.store.everyFolder where f.kindName == Folder.tripKind && f.state == .kept { f.trip.closed = true } }
        // A plan of a day ends with words of the model, so its seeds have the server of the test.
        let offline = env["CABOOSE_SERVER_URL"].flatMap { DebugDay.seeds.contains(navSeed ?? "") ? $0 : nil } ?? "http://127.0.0.1:1/"
        app.settings.servers = [ModelServer(id: ModelServer.first, url: offline, name: "Roundhouse")]
        app.settings.out = false
        app.greeting = false
        if let look = env["CABOOSE_SEED_THEME"]?.lowercased(), let l = Settings.Look(rawValue: look) { app.settings.look = l }
        if navSeed == "tripreceipts" {
            seedTripReceipts(app, router: router)
            return
        }
        if navSeed?.hasPrefix("morning") == true { seedMorning(app, router: router); return }
        // On the ball step 1: today's car pick-up first, yesterday's train over, and three folders with missed steps beside it.
        if navSeed == "onball" || navSeed == "onballchats" {
            let ctx = app.store.context, now = Date.now, today = Debug.today ?? Day(now, .current)
            let old = Set(["Selvhaven in December", "Bike service", "Boiler service", "Kitchen repair"])
            for f in app.store.everyFolder where old.contains(f.name) { ctx.delete(f) }
            let f = Folder(name: "Selvhaven in December", at: now)
            f.given = "Selvhaven in December"; f.state = .kept; f.said = Folder.none; f.kindName = Folder.tripKind; f.checked = now; f.saw(now)
            f.trip = TripData(stops: [TripStated(place: "Selvhaven", from: today.plus(days: -1).iso, to: today.plus(days: 4).iso, source: TripStated.mine)],
                              from: today.plus(days: -1).iso, to: today.plus(days: 4).iso, seen: ["Selvhaven"])
            ctx.insert(f); app.store.number(f)
            let sent = now.addingTimeInterval(-10 * 86_400)
            let carText = "Thank you for booking with Kestrel Cars. Booking number KC-7719. Pick-up in Selvhaven on \(today.iso) at 11:30. Return on \(today.plus(days: 4).iso) at 17:00. Please bring your driving licence and a credit card. Deposit: 250 EUR, held on the card."
            let trainText = "Your ticket for train R 41 Selvhaven to Kornmark on \(today.plus(days: -1).iso) at 08:00. Valid on that day only."
            func mail(_ uid: Int, _ sender: String, _ name: String, _ subject: String, _ text: String) -> FolderMail {
                var m = FolderMail(id: f.numbered(), box: 1, uid: uid, messageId: "<onball-\(uid)@trip.example>", sender: sender, name: name, subject: subject, at: sent, text: text)
                m.place = .inside; m.read = true; m.readAt = sent; m.termsAt = now
                return m
            }
            let carMail = mail(1, "bookings@kestrel-cars.example", "Kestrel Cars", "Your Kestrel Cars booking KC-7719", carText)
            let trainMail = mail(2, "tickets@norland-rail.example", "Norland Rail", "Your train ticket", trainText)
            func plan(_ m: FolderMail, _ start: String, _ words: String, _ quote: String, _ leg: Leg) -> FolderEntry {
                var e = FolderEntry(id: f.numbered(), kind: .plan, words: words, value: start, quote: quote, mail: m.id, at: sent); e.plan = leg.text; return e
            }
            func term(_ m: FolderMail, _ n: Double, _ kind: String, _ topic: String, _ label: String, _ summary: String, _ quote: String, _ detail: [String: String] = [:]) -> FolderEntry {
                var e = FolderEntry(id: f.numbered(), kind: .term, label: label, words: label, value: summary, quote: quote, mail: m.id, at: sent.addingTimeInterval(n))
                e.plan = TermFact(agreementKind: kind, agreementId: kind == "car" ? "KC-7719" : "RT-0912", parties: kind == "car" ? "Kestrel Cars" : "Norland Rail",
                                  topic: topic, label: label, summary: summary, detail: detail, quote: quote).text
                return e
            }
            let car = Leg(type: Leg.car, name: "Kestrel Cars", booking: "KC-7719",
                          from: TripSpot(name: "Kestrel Cars", address: "4 Harbour Road, 7410 Selvhaven", phone: "+49 30 5550 7788", zone: "Europe/Berlin", hours: "Mon-Sat 08:00-18:00"),
                          end: Moment(today.plus(days: 4), 17 * 60).iso)
            let train = Leg(type: Leg.train, number: "R 41", booking: "RT-0912", from: TripSpot(name: "Selvhaven", zone: "Europe/Berlin"),
                            to: TripSpot(name: "Kornmark", zone: "Europe/Berlin"), end: Moment(today.plus(days: -1), 9 * 60 + 20).iso)
            f.mails = [carMail, trainMail]
            f.entries = [
                plan(trainMail, Moment(today.plus(days: -1), 8 * 60).iso, "Train to Kornmark", trainText, train),
                plan(carMail, Moment(today, 11 * 60 + 30).iso, "Rental car", "Pick-up in Selvhaven on \(today.iso) at 11:30.", car),
                term(trainMail, 1, "train", "dates_term", "Valid", "only \(today.plus(days: -1).iso)", "Valid on that day only.", ["start": today.plus(days: -1).iso, "end": today.plus(days: -1).iso]),
                term(trainMail, 2, "train", "bring", "What to bring", "Photo ID of the traveller", trainText),
                term(carMail, 3, "car", "bring", "What to bring", "Driving licence and a credit card", carText),
                term(carMail, 4, "car", "bring", "What to bring", "Driving licence, credit card in your name", carText),
                term(carMail, 5, "car", "price.deposit", "Deposit", "250 EUR, held on the card", carText),
            ]
            for (i, name) in ["Bike service", "Boiler service", "Kitchen repair"].enumerated() {
                let other = Folder(name: name, at: now.addingTimeInterval(Double(-(i + 1) * 60)))
                other.given = name; other.state = .kept; other.said = Folder.none; other.checked = now; other.saw(now)
                ctx.insert(other); app.store.number(other)
                let e = FolderEntry(id: other.numbered(), kind: .step, words: "Reply to the quote for \(name)", yours: true,
                                    due: today.plus(days: -(1 + i)).iso, quote: "Reply to the quote.", mail: 0, at: now.addingTimeInterval(-86_400))
                other.entries = [e]
            }
            let chat = Chat(title: "Boiler service quote", system: "")
            chat.created = now.addingTimeInterval(-600); chat.changed = now.addingTimeInterval(-600)
            ctx.insert(chat)
            let q = Entry(order: 0, role: .user, text: "Is 240 EUR fair for a yearly boiler service?")
            ctx.insert(q); q.chat = chat; q.created = now.addingTimeInterval(-590)
            try? ctx.save()
            router.path = navSeed == "onballchats" ? [] : [.folder(f.id)]
            return
        }
        // On the ball extra shots: two trains under one booking number, tomorrow after a pick-up, the car return, and a locked health folder.
        if ["onballtrains", "onballafter", "onballreturn", "onballhealth", "onballsoon", "onballmerged", "onballflight", "onballvisits", "onballappointment", "onballcancelled", "onballmoved", "onballoneway", "onballhotel", "onballpaper", "onballearlier", "onballday", "onballdaylist", "onballdayeve", "onballdayevelist", "onballdaylost", "onballnotice", "onballnoticehealth", "onballnoticetoday", "onballeve", "onballstay", "onballleave", "onballleaveask", "onballleavevisit", "onballleavenotice", "onballleavenoticehealth", "onballasks", "onballasknotice", "onballasktime"].contains(navSeed) {
            // The notices of a day ahead are planned at any time of the day, see `CABOOSE_NOTICE_SECONDS`.
            let ctx = app.store.context, real = Date.now, today = ["onballnotice", "onballnoticehealth", "onballleavenotice", "onballleavenoticehealth", "onballasknotice", "onballasktime"].contains(navSeed) ? Day(real, .current).plus(days: 2) : Debug.today ?? Day(real, .current)
            let names = Set(["Tindvik rail day", "Tindvik soon", "Brightwater pickup", "Brightwater car return", "Oslo flight day", "Selvhaven visits", "Selvhaven stay", "Brightwater one way", "Your health", "Selvhaven in March", "Flat on Elm Street"])
            for f in app.store.everyFolder where names.contains(f.name) { ctx.delete(f) }
            let sent = real.addingTimeInterval(-10 * 86_400)
            func mail(_ f: Folder, _ uid: Int, _ sender: String, _ name: String, _ subject: String, _ text: String) -> FolderMail {
                var m = FolderMail(id: f.numbered(), box: 1, uid: uid, messageId: "<extra-\(uid)@trip.example>", sender: sender, name: name, subject: subject, at: sent, text: text)
                m.place = .inside; m.read = true; m.readAt = sent; m.termsAt = real
                return m
            }
            func plan(_ f: Folder, _ m: FolderMail, _ start: String, _ words: String, _ quote: String, _ leg: Leg) -> FolderEntry {
                var e = FolderEntry(id: f.numbered(), kind: .plan, words: words, value: start, quote: quote, mail: m.id, at: sent); e.plan = leg.text; return e
            }
            func term(_ f: Folder, _ m: FolderMail, _ n: Double, _ kind: String, _ id: String, _ topic: String, _ label: String, _ summary: String, _ quote: String) -> FolderEntry {
                var e = FolderEntry(id: f.numbered(), kind: .term, label: label, words: label, value: summary, quote: quote, mail: m.id, at: sent.addingTimeInterval(n))
                e.plan = TermFact(agreementKind: kind, agreementId: id, parties: kind == "car" ? "Kestrel Cars" : "Norland Rail", topic: topic, label: label, summary: summary, quote: quote).text
                return e
            }
            if navSeed == "onballhealth" || navSeed == "onballnoticehealth" {
                let f = Folder(name: "Your health", at: real)
                f.given = "Your health"; f.state = .kept; f.said = Folder.none; f.kindName = Folder.healthKind; f.checked = real; f.saw(real)
                ctx.insert(f); app.store.number(f)
                let m = mail(f, 1, "clinic@lindenhof.example", "Lindenhof practice", "Your appointment", "Appointment on \(today.iso) at 09:30.")
                f.mails = [m]
                f.entries = [("Dr. Linde", 9), ("Blood test", 11)].map { words, hour in
                    FolderEntry(id: f.numbered(), kind: .appointment, words: words, value: Moment(today, hour * 60 + 30).iso, quote: "Appointment on \(today.iso) at 09:30.", mail: m.id, at: sent)
                }
                try? ctx.save()
                router.path = []
                return
            }
            func start(_ name: String, _ from: Day, _ to: Day) -> Folder {
                let f = Folder(name: name, at: real)
                f.given = name; f.state = .kept; f.said = Folder.none; f.kindName = Folder.tripKind; f.checked = real; f.saw(real)
                f.trip = TripData(stops: [TripStated(place: "Selvhaven", from: from.iso, to: to.iso, source: TripStated.mine)], from: from.iso, to: to.iso, seen: ["Selvhaven"])
                ctx.insert(f); app.store.number(f)
                return f
            }
            // When to leave: from the hotel of the night before with the estimate or, with a number in `CABOOSE_TRAVEL_TIMES`, an answer of that
            // many minutes. `onballleaveask` has no hotel, so the card asks. Nothing reaches Apple Maps.
            if navSeed?.hasPrefix("onballleave") == true {
                let f = start("Selvhaven in March", today.plus(days: -1), today.plus(days: 4)), here = TimeZone.current.identifier
                let m1 = mail(f, 1, "bookings@kestrel-cars.example", "Kestrel Cars", "Your Kestrel Cars booking KC-7719", "Booking number KC-7719. Pick-up at 11:30.")
                let m2 = mail(f, 2, "desk@brygga.example", "Hotel Brygga", "Your room", "Check in from 15:00.")
                let car = Leg(type: Leg.car, name: "Kestrel Cars", booking: "KC-7719", from: TripSpot(name: "Kestrel Cars", address: "4 Harbour Road, 7410 Selvhaven", phone: "+49 30 5550 7788", zone: here), end: Moment(today.plus(days: 4), 17 * 60).iso)
                let hotel = Leg(type: Leg.stay, name: "Hotel Brygga", from: TripSpot(name: "Hotel Brygga", address: "1 Quay Lane, Selvhaven", zone: here), end: Moment(today.plus(days: 2), 11 * 60).iso)
                f.mails = [m1, m2]
                f.entries = (["onballleavevisit", "onballleavenoticehealth"].contains(navSeed) ? [] : [plan(f, m1, Moment(today, 11 * 60 + 30).iso, "Rental car", "Pick-up at 11:30.", car)])
                    + (navSeed == "onballleaveask" ? [] : [plan(f, m2, Moment(today.plus(days: navSeed?.hasPrefix("onballleavenotice") == true ? -3 : -1), 15 * 60).iso, "Hotel", "Check in from 15:00.", hotel)])
                var open = f
                if navSeed == "onballleavevisit" || navSeed == "onballleavenoticehealth" {
                    let h = Folder(name: "Your health", at: real), at = navSeed == "onballleavevisit" ? Moment(real + 4 * 3_600, .current) : Moment(today, 9 * 60 + 30)
                    h.given = "Your health"; h.state = .kept; h.said = Folder.none; h.kindName = Folder.healthKind; h.checked = real; h.saw(real)
                    ctx.insert(h); app.store.number(h)
                    let m = mail(h, 1, "clinic@lindenhof.example", "Lindenhof practice", "Your appointment", "Your appointment.")
                    var e = FolderEntry(id: h.numbered(), kind: .appointment, words: "Blood test with Dr. Linde", value: at.iso, quote: "Your appointment.", mail: m.id, at: sent)
                    e.place = TripPlace(); e.place?.at = "Praxis Linde"; e.place?.address = "7 Elm Street, Selvhaven"
                    h.mails = [m]; h.entries = [e]; open = h
                }
                if let day = Debug.today { app.folders.now = { Moment(day, 9 * 60).date(.current) } }
                app.position.allowed = { false }; app.position.undecided = { true }
                app.position.coords = { ["4 Harbour Road, 7410 Selvhaven": Spot(lat: 54.32, lon: 10.14), "1 Quay Lane, Selvhaven": Spot(lat: 54.336, lon: 10.14), "7 Elm Street, Selvhaven": Spot(lat: 54.325, lon: 10.16)][$0].map { Located(spot: $0) } }
                let minutes = env["CABOOSE_TRAVEL_TIMES"].flatMap { Int($0) }
                app.leave.eta = { _, _, _, _ in minutes.map { .found(minutes: $0, before: $0) } ?? .nothing }
                app.leave.live = true
                try? ctx.save()
                router.path = [.folder(open.id)]
                return
            }
            // Booked without a time, and read when the evening before was over. It is said from 07:00 to 22:00, so the page has 9:00.
            if navSeed == "onballnoticetoday" {
                let day = Day(real, .current), f = start("Selvhaven visits", day, day)
                let m = mail(f, 1, "tours@fortress.example", "Fortress tours", "Your tour", "Your tour of the fortress.")
                f.mails = [m]
                f.entries = [plan(f, m, day.iso, "Fortress tour", "Your tour of the fortress.", Leg(type: Leg.other, name: "Fortress tour", booking: "FT-20", from: TripSpot(name: "Old gate", address: "2 Castle Hill, Selvhaven")))]
                try? ctx.save()
                app.folders.now = { Moment(day, 9 * 60).date(.current) }
                router.path = []
                return
            }
            // A train of the early morning that nobody closed, and the car at 11:30, which has to come back with a full tank. The hotel is only
            // for the notice of the evening, which names all of the day.
            // The day in one list: `onballday` on Chats and `onballdaylist` on the Timetable.
            // `onballdayeve`: at eight in the evening, with a flight at six the next morning. `onballdaylost`: with a train in two weeks that
            // was cancelled.
            let eve = navSeed?.hasPrefix("onballdayeve") == true, gone = navSeed == "onballdaylost", whole = eve || gone || navSeed == "onballday" || navSeed == "onballdaylist"
            // A booking whose mail and paper tell two times, or a table without one: the card compares, and the evening asks.
            if ["onballasks", "onballasknotice", "onballasktime"].contains(navSeed) {
                let f = start("Brightwater pickup", today, today.plus(days: 4)), local = navSeed == "onballasks" ? "Europe/Berlin" : TimeZone.current.identifier
                let m1 = mail(f, 1, "bookings@kestrel-cars.example", "Kestrel Cars", "Your Kestrel Cars booking KC-7719", "Booking number KC-7719. Pick-up at 10:00.")
                var m2 = mail(f, 2, "bookings@kestrel-cars.example", "Kestrel Cars", "Voucher KC-7719.pdf", "Voucher KC-7719. Pick-up at 17:00.")
                m2.paper = .mail
                let car = Leg(type: Leg.car, name: "Kestrel Cars", booking: "KC-7719", from: TripSpot(name: "Kestrel Cars", address: "4 Harbour Road, 7410 Selvhaven", phone: "+49 30 5550 7788", zone: local), end: Moment(today.plus(days: 4), 17 * 60).iso)
                let m3 = mail(f, 3, "post@gasthof-lind.example", "Gasthof Lind", "Your table", "Your table for two is booked.")
                let table = Leg(type: Leg.table, name: "Gasthof Lind", from: TripSpot(name: "Gasthof Lind", address: "2 Mill Lane, Selvhaven", zone: local))
                f.mails = navSeed == "onballasktime" ? [m3] : [m1, m2]
                f.entries = navSeed == "onballasktime" ? [plan(f, m3, today.iso, "Table for two", "Your table for two is booked.", table)]
                    : [plan(f, m1, Moment(today, 10 * 60).iso, "Rental car", "Pick-up at 10:00.", car), plan(f, m2, Moment(today, 17 * 60).iso, "Rental car", "Pick-up at 17:00.", car)]
                try? ctx.save()
                router.path = [.folder(f.id)]
                return
            }
            if navSeed == "onballearlier" || navSeed == "onballnotice" || whole {
                let f = start("Brightwater pickup", today, today.plus(days: 4)), local = navSeed == "onballnotice" ? TimeZone.current.identifier : "Europe/Berlin"
                let m1 = mail(f, 1, "tickets@norland-rail.example", "Norland Rail", "Your train ticket", "Train R 41 Tindvik to Selvhaven at 05:10.")
                let m2 = mail(f, 2, "bookings@kestrel-cars.example", "Kestrel Cars", "Your Kestrel Cars booking KC-7719", "Booking number KC-7719. Pick-up at 11:30.")
                let m3 = mail(f, 3, "stay@casa-azulina.example", "Casa Azulina", "Your room", "Check in from 15:00.")
                let train = Leg(type: Leg.train, number: "R 41", booking: "RT-0912", from: TripSpot(name: "Tindvik", zone: local), to: TripSpot(name: "Selvhaven", zone: local), end: Moment(today, 6 * 60 + 20).iso)
                let car = Leg(type: Leg.car, name: "Kestrel Cars", booking: "KC-7719", from: TripSpot(name: "Kestrel Cars", address: "4 Harbour Road, 7410 Selvhaven", phone: "+49 30 5550 7788", zone: local, hours: "Mon-Sat 08:00-18:00"),
                              end: Moment(today.plus(days: 4), 17 * 60).iso)
                let hotel = Leg(type: Leg.stay, name: "Casa Azulina", booking: "ST-4410", from: TripSpot(name: "Casa Azulina", address: "1 Quay Lane, Selvhaven", zone: local), end: Moment(today.plus(days: 4), 11 * 60).iso)
                f.mails = navSeed == "onballnotice" ? [m2, m3] : [m1, m2]
                f.entries = (navSeed == "onballnotice" ? [plan(f, m3, Moment(today, 15 * 60).iso, "Hotel", "Check in from 15:00.", hotel)] : [plan(f, m1, Moment(today, 5 * 60 + 10).iso, "Train to Selvhaven", "Train R 41 Tindvik to Selvhaven at 05:10.", train)]) + [
                    plan(f, m2, Moment(today, 11 * 60 + 30).iso, "Rental car", "Pick-up at 11:30.", car),
                    term(f, m2, 1, "car", "KC-7719", "bring", "What to bring", "Driving licence and a credit card", "Bring your driving licence and a credit card."),
                    term(f, m2, 2, "car", "KC-7719", "price.deposit", "Deposit", "250 EUR, held on the card", "Deposit: 250 EUR, held on the card."),
                    term(f, m2, 3, "car", "KC-7719", "allowance.fuel", "Fuel", "Bring it back with a full tank", "Bring it back with a full tank."),
                ]
                if whole {
                    // Ten in the morning of the day of the phone, from which the steps count.
                    app.folders.now = { Moment(today, eve ? 20 * 60 : 10 * 60).date(.current) ?? .now }
                    let m4 = mail(f, 4, "tickets@norland-rail.example", "Norland Rail", "Your train ticket", "Train R 43 Selvhaven to Kornmark at 09:00.")
                    f.mails.append(m4)
                    f.entries.append(plan(f, m4, Moment(today.plus(days: 1), 9 * 60).iso, "Train to Kornmark", "Train R 43 Selvhaven to Kornmark at 09:00.",
                        Leg(type: Leg.train, number: "R 43", booking: "RT-0913", from: TripSpot(name: "Selvhaven", zone: local), to: TripSpot(name: "Kornmark", zone: local), end: Moment(today.plus(days: 1), 10 * 60 + 20).iso)))
                    if eve {
                        let m = mail(f, 5, "tickets@nordvind.example", "Nordvind", "Your flight NV 210", "Flight NV 210 Selvhaven to Oslo at 06:00.")
                        f.mails.append(m)
                        f.entries.append(plan(f, m, Moment(today.plus(days: 1), 6 * 60).iso, "Flight to Oslo", "Flight NV 210 Selvhaven to Oslo at 06:00.",
                            Leg(type: Leg.flight, number: "NV 210", booking: "FL7Q2K", from: TripSpot(name: "Selvhaven Airport", code: "SLV", zone: local), to: TripSpot(name: "Oslo Airport", code: "OSL", zone: "Europe/Oslo"), end: Moment(today.plus(days: 1), 7 * 60 + 40).iso)))
                    }
                    if gone {
                        let m = mail(f, 5, "tickets@norland-rail.example", "Norland Rail", "Your train is cancelled", "Train R 60 Kornmark to Tindvik at 08:15 is cancelled.")
                        var leg = Leg(type: Leg.train, number: "R 60", booking: "RT-0960", from: TripSpot(name: "Kornmark", zone: local), to: TripSpot(name: "Tindvik", zone: local))
                        leg.cancelled = true
                        f.mails.append(m)
                        f.entries.append(plan(f, m, Moment(today.plus(days: 14), 8 * 60 + 15).iso, "Train to Tindvik", "Train R 60 Kornmark to Tindvik at 08:15 is cancelled.", leg))
                    }
                    let flat = Folder(name: "Flat on Elm Street", at: real)
                    flat.given = flat.name; flat.state = .kept; flat.said = Folder.none; flat.checked = real; flat.saw(real)
                    ctx.insert(flat); app.store.number(flat)
                    let m = mail(flat, 1, "office@oakridge.example", "Oakridge Homes", "Your contract", "Please sign the contract, send the meter reading and pay the deposit.")
                    flat.mails = [m]
                    flat.entries = [("Send the meter reading", -2), ("Sign the flat contract", 0), ("Call about the keys", 1), ("Buy a gift for Ada", 14)].map { words, days in
                        FolderEntry(id: flat.numbered(), kind: .step, words: words, yours: true, due: today.plus(days: days).iso, quote: "Please sign the contract", mail: m.id, at: sent)
                    }
                    try? ctx.save(); router.actions.bump()
                    router.path = navSeed?.hasSuffix("list") == true ? [.timetable] : []
                    return
                }
                try? ctx.save()
                router.path = [.folder(f.id)]
                return
            }
            if navSeed == "onballtrains" {
                let f = start("Tindvik rail day", today, today)
                let m1 = mail(f, 1, "tickets@norland-rail.example", "Norland Rail", "Train R 41", "Train R 41 Selvhaven to Kornmark at 12:00.")
                let m2 = mail(f, 2, "tickets@nordvind.example", "Nordvind", "Train RE 96", "Train RE 96 Selvhaven to Tindvik at 18:00.")
                let l1 = Leg(type: Leg.train, number: "R 41", booking: "RT-0912", from: TripSpot(name: "Selvhaven Hbf", address: "Station Road 1", zone: "Europe/Berlin"), to: TripSpot(name: "Kornmark", zone: "Europe/Berlin"), end: "\(today.iso)T13:20")
                let l2 = Leg(type: Leg.train, number: "RE 96", booking: "RT-0912", from: TripSpot(name: "Selvhaven Hbf", address: "Station Road 1", zone: "Europe/Berlin"), to: TripSpot(name: "Tindvik", zone: "Europe/Berlin"), end: "\(today.iso)T19:30")
                f.mails = [m1, m2]
                f.entries = [plan(f, m1, "\(today.iso)T12:00", "Train to Kornmark", "Train R 41 Selvhaven to Kornmark at 12:00.", l1),
                             plan(f, m2, "\(today.iso)T18:00", "Train to Tindvik", "Train RE 96 Selvhaven to Tindvik at 18:00.", l2)]
                try? ctx.save()
                router.path = [.folder(f.id)]
                return
            }
            if navSeed == "onballflight" {
                let f = start("Oslo flight day", today, today.plus(days: 2))
                let m1 = mail(f, 1, "tickets@nordvind.example", "Nordvind", "Your flight NV 210", "Flight NV 210 Selvhaven to Oslo at 16:00, boarding 15:20.")
                let m2 = mail(f, 2, "stay@hotel-brygga.example", "Hotel Brygga", "Your room", "Check in from 15:00.")
                let hotel = Leg(type: Leg.stay, name: "Hotel Brygga", booking: "ST-1", from: TripSpot(name: "Hotel Brygga", address: "1 Quay Lane, Oslo", zone: "Europe/Oslo"), end: Moment(today.plus(days: 2), 11 * 60).iso)
                let flight = Leg(type: Leg.flight, number: "NV 210", booking: "FL7Q2K", from: TripSpot(name: "Selvhaven Airport", code: "SLV", terminal: "1", gate: "B12", zone: "Europe/Berlin"),
                                 to: TripSpot(name: "Oslo Airport", code: "OSL", zone: "Europe/Oslo"), end: "\(today.iso)T18:05", boards: "15:20", closes: "15:45")
                f.mails = [m1, m2]
                f.entries = [plan(f, m2, "\(today.iso)T15:00", "Hotel", "Check in from 15:00.", hotel), plan(f, m1, "\(today.iso)T16:00", "Flight", "Flight NV 210 Selvhaven to Oslo at 16:00.", flight)]
                try? ctx.save()
                router.path = [.folder(f.id)]
                return
            }
            if navSeed == "onballvisits" {
                let f = start("Selvhaven visits", today, today)
                let m = mail(f, 1, "orders@selvhaven-visits.example", "Selvhaven Visits", "Your order T-55", "Order T-55: Harbour museum 11:00, Fortress tour 14:00.")
                f.mails = [m]
                f.entries = [("Harbour museum", 11), ("Fortress tour", 14)].map { name, hour in
                    plan(f, m, "\(today.iso)T\(hour):00", name, "\(name) \(hour):00", Leg(type: Leg.other, name: name, booking: "T-55", from: TripSpot(name: "Castle Square", address: "1 Castle Square, Selvhaven", zone: "Europe/Berlin")))
                }
                try? ctx.save()
                router.path = [.folder(f.id)]
                return
            }
            if navSeed == "onballoneway" {
                let f = start("Brightwater one way", today.plus(days: -4), today)
                let m = mail(f, 1, "bookings@kestrel-cars.example", "Kestrel Cars", "Your Kestrel Cars booking KC-7719", "Return at Oslo Airport at 17:00.")
                let car = Leg(type: Leg.car, name: "Kestrel Cars", booking: "KC-7719", from: TripSpot(name: "Kestrel Cars", address: "4 Harbour Road, 7410 Selvhaven", zone: "Europe/Berlin"),
                              to: TripSpot(name: "Oslo Airport", zone: "Europe/Oslo"), end: Moment(today, 17 * 60).iso)
                f.mails = [m]
                f.entries = [plan(f, m, Moment(today.plus(days: -4), 11 * 60 + 30).iso, "Rental car", "Return at Oslo Airport at 17:00.", car),
                             term(f, m, 1, "car", "KC-7719", "bring", "What to bring", "Driving licence and a credit card", "Bring your driving licence and a credit card."),
                             term(f, m, 2, "car", "KC-7719", "price.deposit", "Deposit", "250 EUR, held on the card", "Deposit: 250 EUR, held on the card.")]
                try? ctx.save()
                router.path = [.folder(f.id)]
                return
            }
            if navSeed == "onballhotel" || navSeed == "onballstay" {
                // The first has only the town of the hotel, and the second an address and a telephone for four nights.
                let long = navSeed == "onballstay", end = today.plus(days: long ? 4 : 2), f = start("Selvhaven stay", today, end)
                let spot = long ? TripSpot(name: "Casa Azulina", address: "1 Quay Lane, 7410 Selvhaven", phone: "+49 30 5550 2214", zone: "Europe/Berlin") : TripSpot(name: "Selvhaven", zone: "Europe/Berlin")
                let m = mail(f, 1, "stay@casa-azulina.example", "Casa Azulina", "Your room", "Casa Azulina in Selvhaven, check in from 15:00.")
                let hotel = Leg(type: Leg.stay, name: "Casa Azulina", booking: "ST-4410", from: spot, end: Moment(end, 11 * 60).iso)
                f.mails = [m]; f.entries = [plan(f, m, Moment(today, 15 * 60).iso, "Hotel", "Check in from 15:00.", hotel)]
                try? ctx.save()
                router.path = [.folder(f.id)]
                return
            }
            // A train in three hours by the real clock. While the app is in the background, its time is corrected to the next full minute at least 30 s away.
            if navSeed == "onballmoved" {
                func iso(_ d: Date) -> String { let c = Calendar.current.dateComponents([.hour, .minute], from: d); return Moment(Day(d, .current), (c.hour ?? 0) * 60 + (c.minute ?? 0)).iso }
                let f = start("Tindvik soon", Day(real, .current), Day(real.addingTimeInterval(18_000), .current)), zone = TimeZone.current.identifier
                let m = mail(f, 1, "tickets@norland-rail.example", "Norland Rail", "Train R 41", "Train R 41 Selvhaven to Kornmark.")
                let ride = Leg(type: Leg.train, number: "R 41", booking: "RT-0912", from: TripSpot(name: "Selvhaven Hbf", zone: zone), to: TripSpot(name: "Kornmark", zone: zone), end: iso(real.addingTimeInterval(14_400)))
                f.mails = [m]; f.entries = [plan(f, m, iso(real.addingTimeInterval(10_800)), "Train to Kornmark", "Train R 41 Selvhaven to Kornmark.", ride)]
                try? ctx.save()
                router.path = [.folder(f.id)]
                Task {
                    for await _ in NotificationCenter.default.notifications(named: UIApplication.didEnterBackgroundNotification) {
                        var e = f.entries[0]
                        e.fix = .mine; e.was = e.value; e.value = iso(Date(timeIntervalSince1970: ((Date.now.timeIntervalSince1970 + 30) / 60).rounded(.up) * 60))
                        f.entries[0] = e; try? ctx.save()
                        return
                    }
                }
                return
            }
            if navSeed == "onballcancelled" {
                let f = start("Selvhaven stay", today, today.plus(days: 1))
                let m = mail(f, 1, "stay@hotel-brygga.example", "Hotel Brygga", "Your room", "Your booking is cancelled.")
                var hotel = Leg(type: Leg.stay, name: "Hotel Brygga", booking: "ST-1", from: TripSpot(name: "Hotel Brygga", address: "1 Quay Lane"), end: Moment(today.plus(days: 1), 11 * 60).iso)
                hotel.cancelled = true
                f.mails = [m]; f.entries = [plan(f, m, "\(today.iso)T15:00", "Hotel", "Your booking is cancelled.", hotel)]
                try? ctx.save()
                router.path = [.folder(f.id)]
                return
            }
            // A trip whose timeline has an appointment under nine other things, opened from the notice of that appointment.
            if navSeed == "onballappointment" {
                let f = start("Selvhaven stay", today, today.plus(days: 1))
                let m = mail(f, 1, "stay@hotel-brygga.example", "Hotel Brygga", "Your room", "Check in from 15:00.")
                let hotel = Leg(type: Leg.stay, name: "Hotel Brygga", booking: "ST-1", from: TripSpot(name: "Hotel Brygga", address: "1 Quay Lane"), end: Moment(today.plus(days: 1), 11 * 60).iso)
                let visit = FolderEntry(id: f.numbered(), kind: .appointment, words: "Dentist check", value: "\(today.plus(days: -30).iso)T10:00", quote: "Dentist check.", mail: m.id, at: sent.addingTimeInterval(-86_400 * 30))
                f.mails = [m]
                f.entries = [visit, plan(f, m, "\(today.iso)T15:00", "Hotel", "Check in from 15:00.", hotel)] + (1...9).map { n in
                    FolderEntry(id: f.numbered(), kind: .event, words: "News number \(n)", value: today.plus(days: -n).iso, quote: "News number \(n).", mail: m.id, at: sent.addingTimeInterval(Double(n)))
                }
                try? ctx.save()
                router.spot = FolderSpot(folder: f.id, about: "appointment:\(visit.id):\(visit.value)")
                router.path = [.folder(f.id)]
                return
            }
            // A train that arrives at the next full minute at least 30 s away, and one two hours after it, by the real clock.
            if navSeed == "onballsoon" {
                func iso(_ d: Date) -> String { let day = Day(d, .current), c = Calendar.current.dateComponents([.hour, .minute], from: d); return Moment(day, (c.hour ?? 0) * 60 + (c.minute ?? 0)).iso }
                let arrives = Date(timeIntervalSince1970: ((real.timeIntervalSince1970 + 30) / 60).rounded(.up) * 60)
                let f = start("Tindvik soon", Day(real, .current), Day(arrives.addingTimeInterval(10_800), .current)), zone = TimeZone.current.identifier
                let m1 = mail(f, 1, "tickets@norland-rail.example", "Norland Rail", "Train R 41", "Train R 41 Selvhaven to Kornmark.")
                let m2 = mail(f, 2, "tickets@nordvind.example", "Nordvind", "Train RE 96", "Train RE 96 Kornmark to Tindvik.")
                let l1 = Leg(type: Leg.train, number: "R 41", booking: "RT-0912", from: TripSpot(name: "Selvhaven Hbf", zone: zone), to: TripSpot(name: "Kornmark", zone: zone), end: iso(arrives))
                let l2 = Leg(type: Leg.train, number: "RE 96", booking: "RT-0913", from: TripSpot(name: "Kornmark", zone: zone), to: TripSpot(name: "Tindvik", zone: zone), end: iso(arrives.addingTimeInterval(10_800)))
                f.mails = [m1, m2]
                f.entries = [plan(f, m1, iso(arrives.addingTimeInterval(-3600)), "Train to Kornmark", "Train R 41 Selvhaven to Kornmark.", l1),
                             plan(f, m2, iso(arrives.addingTimeInterval(7200)), "Train to Tindvik", "Train RE 96 Kornmark to Tindvik.", l2)]
                try? ctx.save()
                router.path = [.folder(f.id)]
                return
            }
            // One pick-up in two mails, opened from a notice of the mail that lacks the time, with days of other trains under it.
            if navSeed == "onballmerged" {
                let f = start("Brightwater pickup", today, today.plus(days: 4))
                let m1 = mail(f, 1, "bookings@kestrel-cars.example", "Kestrel Cars", "Your booking", "Pick-up on \(today.iso).")
                let m2 = mail(f, 2, "bookings@kestrel-cars.example", "Kestrel Cars", "Your pick-up time", "Pick-up on \(today.iso) at 11:30.")
                let m3 = mail(f, 3, "tickets@norland-rail.example", "Norland Rail", "Your tickets", "Trains.")
                func car(_ address: String) -> Leg { Leg(type: Leg.car, name: "Kestrel Cars", booking: "KC-7719", from: TripSpot(name: "Kestrel Cars", address: address, zone: "Europe/Berlin"), end: Moment(today.plus(days: 4), 17 * 60).iso) }
                let short = plan(f, m1, today.iso, "Rental car", "Pick-up on \(today.iso).", car(""))
                var all = [short, plan(f, m2, Moment(today, 11 * 60 + 30).iso, "Rental car", "Pick-up on \(today.iso) at 11:30.", car("4 Harbour Road, 7410 Selvhaven"))]
                for n in 1...3 {
                    all.append(plan(f, m3, Moment(today.plus(days: n), 9 * 60).iso, "Train to Kornmark", "Train R \(n) at 09:00.",
                                    Leg(type: Leg.train, number: "R \(n)", booking: "RT-\(n)", from: TripSpot(name: "Tindvik", zone: "Europe/Berlin"), to: TripSpot(name: "Kornmark", zone: "Europe/Berlin"), end: Moment(today.plus(days: n), 600).iso)))
                }
                f.mails = [m1, m2, m3]; f.entries = all
                try? ctx.save()
                router.spot = FolderSpot(folder: f.id, about: "booking:\(short.id):\(today.iso)")
                router.path = [.folder(f.id)]
                return
            }
            let carEnd: Day = navSeed == "onballafter" ? today.plus(days: 4) : navSeed == "onballeve" ? today.plus(days: 1) : today
            let carStart: Day = navSeed == "onballafter" ? today : today.plus(days: -4)
            let f = start(navSeed == "onballafter" ? "Brightwater pickup" : "Brightwater car return", carStart, carEnd)
            let carMail = mail(f, 1, "bookings@kestrel-cars.example", "Kestrel Cars", "Your Kestrel Cars booking KC-7719", "Booking number KC-7719.")
            let car = Leg(type: Leg.car, name: "Kestrel Cars", booking: "KC-7719",
                          from: TripSpot(name: "Kestrel Cars", address: "4 Harbour Road, 7410 Selvhaven", phone: "+49 30 5550 7788", zone: "Europe/Berlin", hours: "Mon-Sat 08:00-18:00"),
                          end: Moment(carEnd, 17 * 60).iso)
            var entries = [plan(f, carMail, Moment(carStart, 11 * 60 + 30).iso, "Rental car", "Pick-up at 11:30.", car),
                           term(f, carMail, 1, "car", "KC-7719", "bring", "What to bring", "Driving licence and a credit card", "Bring your driving licence and a credit card."),
                           term(f, carMail, 2, "car", "KC-7719", "price.deposit", "Deposit", "250 EUR, held on the card", "Deposit: 250 EUR, held on the card.")]
            if navSeed == "onballeve" { entries.append(term(f, carMail, 3, "car", "KC-7719", "allowance.fuel", "Fuel", "Bring it back with a full tank", "Bring it back with a full tank.")) }
            var mails = [carMail]
            if navSeed == "onballafter" {
                let trainMail = mail(f, 2, "tickets@norland-rail.example", "Norland Rail", "Your train ticket", "Train R 41 Tindvik to Kornmark on \(today.plus(days: 1).iso) at 09:00.")
                let train = Leg(type: Leg.train, number: "R 41", booking: "RT-0912", from: TripSpot(name: "Tindvik", zone: "Europe/Berlin"),
                                to: TripSpot(name: "Kornmark", zone: "Europe/Berlin"), end: Moment(today.plus(days: 1), 10 * 60 + 20).iso)
                mails.append(trainMail)
                entries.append(plan(f, trainMail, Moment(today.plus(days: 1), 9 * 60).iso, "Train to Kornmark", "Train R 41 Tindvik to Kornmark at 09:00.", train))
            }
            // The mail that came with the paper names no branch.
            if navSeed == "onballpaper" {
                let note = mail(f, 3, "bookings@kestrel-cars.example", "Kestrel Cars", "Your booking KC-7719", "Your car from Kestrel Cars, voucher attached.")
                mails.append(note)
                entries.append(plan(f, note, Moment(carStart, 11 * 60 + 30).iso, "Rental car", "Your car from Kestrel Cars", Leg(type: Leg.car, name: "Kestrel Cars", booking: "KC-7719", end: car.end)))
            }
            f.mails = mails; f.entries = entries
            try? ctx.save()
            router.path = [.folder(f.id)]
            return
        }
        // What the reading keeps of the pass in flight-card.json, with its paper: it says when boarding begins and not when it leaves.
        // `flightdaychats` stays on Chats, once the code of the pass is kept. In `flightboth` and `flightclash` the person wrote the departure, after boarding and before it.
        if ["flightday", "flightdaychats", "flightboth", "flightclash"].contains(navSeed) {
            if let day = Debug.today { app.folders.now = { Moment(day, Debug.minute).date(.current) } }
            let ctx = app.store.context, name = "Lisbon in winter", now = app.folders.now(), day = Day(now, .current), at = now.addingTimeInterval(-40_000)
            for old in app.store.everyFolder where old.name == name { ctx.delete(old) }
            let f = Folder(name: name, at: .now)
            f.given = name; f.state = .kept; f.said = Folder.none; f.kindName = Folder.tripKind
            ctx.insert(f); app.store.number(f)
            let month = ["JAN", "FEB", "MAR", "APR", "MAY", "JUN", "JUL", "AUG", "SEP", "OCT", "NOV", "DEC"][day.month - 1], of = Day("\(day.year)-01-01")!.days(to: day) + 1
            let lines = ["MUELLER/ANNA MRS", "BERGEN BGO TO LISBON LIS", "FLIGHT NV 0482   \(day.day)\(month)", "TERMINAL 1   GATE B12", "BOARDING 11:00", "SEAT 14C"]
            let payload = "M1MUELLER/ANNA MRS    EK7PXQ2 BGOLISNV 0482 \(String(format: "%03d", of))Y014C0042 100"
            let file = makeTicketPdf(header: "NORDVIND AIR BOARDING PASS", lines: lines, payload: payload, aztec: true).flatMap { try? FolderFiles.put(app.store, $0, PaperFile.pdf) }
            var p = FolderPapers.added(.shared, "boarding-pass.pdf", file, now: at, text: lines.joined(separator: "\n"))
            p.id = f.numbered(); p.place = .inside; p.read = true; p.readAt = at; p.termsAt = at; p.title = "Boarding pass"
            var leg = Leg(type: Leg.flight, number: "NV 0482", booking: "K7PXQ2", from: TripSpot(name: "BERGEN", code: "BGO", terminal: "Terminal 1", gate: "B12", zone: "Europe/Oslo"), to: TripSpot(name: "LISBON", code: "LIS", zone: "Europe/Lisbon"),
                          people: [Rider(name: "MUELLER/ANNA MRS", seat: "14C"), Rider(name: "Anna Müller", seat: "14C")])
            leg.boards = "11:00"
            f.mails = [p]
            f.entries = [
                FolderEntry(id: f.numbered(), kind: .plan, words: "Flight to Lisbon", value: day.iso, quote: lines[2], mail: p.id, at: at, plan: leg.text),
                FolderEntry(id: f.numbered(), kind: .term, label: "What to bring", words: "What to bring", value: "Passport", quote: "Passport", mail: p.id, at: at,
                            plan: TermFact(agreementKind: "flight", agreementId: "K7PXQ2", parties: "Nordvind Air", topic: "bring", label: "What to bring", summary: "Passport", quote: "Passport").text),
            ]
            if navSeed == "flightboth" || navSeed == "flightclash" { f.entries[0].was = day.iso; f.entries[0].value += navSeed == "flightboth" ? "T11:30" : "T10:30"; f.entries[0].fix = .mine }
            try? ctx.save()
            if navSeed != "flightdaychats" { router.path = [.folder(f.id)]; return }
            // The short card reads only what is kept.
            let entries = f.entries, folder = FolderFiles.folder(app.store); f.entries = []; try? ctx.save()
            Task { _ = await TravelCodeStore.forPapers(storeFolder: folder, papers: [p]); f.entries = entries; try? ctx.save() }
            router.path = []
            return
        }
        // Two rail tickets with an invented code each, for two people, and trains that the tickets do not cover. As seed_trip=ticketday on Android.
        // With `ticketdaylost` the file of the way out is gone, with `ticketdaynotice` the page opens from the notice about the way back.
        // `ticketdaylink` prints a web link beside the code of the way out, and `ticketdaygo` plans the notices once the codes are kept.
        // With `ticketdaystands` a mail cancels the tickets, and the person said that the way out stands.
        if navSeed == "ticketday" || navSeed == "ticketdaylost" || ["ticketdaynotice", "ticketdaylink", "ticketdaygo", "ticketdaystands"].contains(navSeed) {
            let ctx = app.store.context, name = "Ammerfeld to Tindvik"
            for old in app.store.everyFolder where old.name == name { ctx.delete(old) }
            let f = Folder(name: name, at: .now)
            f.given = name; f.state = .kept; f.said = Folder.none; f.kindName = Folder.tripKind
            f.trip = TripData(stops: [TripStated(place: "Tindvik", from: "2027-02-09", to: "2027-02-14", source: TripStated.mine)], from: "2027-02-09", to: "2027-02-14", seen: ["Tindvik"])
            ctx.insert(f); app.store.number(f)
            let pAt = When.date("2026-12-22T09:00:00Z") ?? .now, order = "700100200300", cover = "The ticket is not valid on this section."
            var papers: [FolderMail] = []
            func paper(_ name: String, _ title: String, _ lines: [String], _ payload: String) -> Int {
                let file = makeTicketPdf(header: "Nordbahn online ticket", lines: lines, payload: payload, aztec: false, link: navSeed == "ticketdaylink" && name == "way-out.pdf" ? webLinkCode() : nil).flatMap { try? FolderFiles.put(app.store, $0, PaperFile.pdf) }
                var p = FolderPapers.added(.shared, name, file, now: pAt, text: (lines + ["Order \(order)", cover]).joined(separator: "\n"))
                p.id = f.numbered(); p.place = .inside; p.read = true; p.readAt = pAt; p.termsAt = pAt; p.title = title
                papers.append(p); return p.id
            }
            let out = paper("way-out.pdf", "Ticket, way out", ["Ammerfeld to Nordhafen, 9 Feb 2027, 13:14", "ICE 9903, 2 people, coach 23"], "INVENTED-WAY-OUT-0902")
            let back = paper("way-back.pdf", "Ticket, way back", ["Kornmark to Ammerfeld, 14 Feb 2027, 11:03", "ICE 9598, 2 people"], "INVENTED-WAY-BACK-1402")
            func rail(_ number: String, _ from: String, _ to: String, _ end: String, _ people: [Rider] = []) -> Leg {
                Leg(type: Leg.train, number: number, booking: order, from: TripSpot(name: from, zone: "Europe/Berlin"), to: TripSpot(name: to, zone: "Europe/Berlin"), end: end, people: people)
            }
            func train(_ source: Int, _ start: String, _ leg: Leg) -> FolderEntry {
                FolderEntry(id: f.numbered(), kind: .plan, words: "Train to \(leg.to.name)", value: start, quote: leg.number, mail: source, at: pAt + 1, plan: leg.text)
            }
            func step(_ source: Int, _ n: Int, _ leg: Leg, _ start: String) -> FolderEntry {
                var e = FolderEntry(id: f.numbered(), kind: .step, label: CoverPart.label, words: leg.coverStep(start), quote: cover, mail: source, at: pAt + Double(20 + n))
                e.yours = true; e.plan = CoverPart(start: start, from: leg.from.name, to: leg.to.name).text; return e
            }
            func term(_ source: Int, _ n: Int, _ topic: String, _ label: String, _ summary: String, _ detail: [String: String] = [:]) -> FolderEntry {
                FolderEntry(id: f.numbered(), kind: .term, label: label, words: label, value: summary, quote: summary, mail: source, at: pAt + Double(10 + n),
                            plan: TermFact(agreementKind: "train", agreementId: order, parties: "Nordbahn", topic: topic, label: label, summary: summary, detail: detail, quote: summary).text)
            }
            var lateOut = rail("RE96", "Nordhafen Hbf", "Tindvik", "2027-02-09T20:47"); lateOut.notCovered = true; lateOut.coverQuote = cover
            var earlyBack = rail("RE95", "Tindvik", "Kornmark Hbf", "2027-02-14T10:43"); earlyBack.notCovered = true; earlyBack.coverQuote = cover
            f.mails = papers
            f.entries = [
                train(out, "2027-02-09T13:14", rail("ICE 9903", "Ammerfeld Hbf", "Nordhafen Hbf", "2027-02-09T17:52", [Rider(name: "Mara Beispiel", seat: "23/51"), Rider(name: "", seat: "23/53")])),
                train(out, "2027-02-09T18:09", lateOut), step(out, 1, lateOut, "2027-02-09T18:09"),
                train(back, "2027-02-14T09:33", earlyBack), step(back, 2, earlyBack, "2027-02-14T09:33"),
                train(back, "2027-02-14T11:03", rail("ICE 9598", "Kornmark Hbf", "Ammerfeld Hbf", "2027-02-14T15:42", [Rider(name: "Mara Beispiel"), Rider(name: "")])),
                term(out, 1, "plan_tier", "Fare", "Saver, way out", ["direction": "out"]),
                term(out, 2, "dates_term", "Valid", "9 Feb 2027 to 10 Feb 2027, 10:00", ["start": "2027-02-09T00:00", "end": "2027-02-10T10:00", "direction": "out"]),
                term(out, 3, "bring", "What to bring", "Photo ID"),
                term(back, 4, "plan_tier", "Fare", "Saver, way back", ["direction": "back"]),
                term(back, 5, "dates_term", "Valid", "14 Feb 2027 to 15 Feb 2027, 10:00", ["start": "2027-02-14T00:00", "end": "2027-02-15T10:00", "direction": "back"]),
            ]
            if navSeed == "ticketdaystands" {
                let at = When.date("2027-01-05T10:00:00Z") ?? .now, words = "Your ticket is cancelled."
                var m = FolderMail(id: f.numbered(), box: 1, uid: 3, sender: "tickets@nordbahn.example", name: "Nordbahn", subject: "Your ticket is cancelled", at: at, text: "Order \(order). \(words)")
                m.fits = .yes; m.place = .inside; m.read = true; m.readAt = at; m.termsAt = at; m.hintAt = at
                f.mails.append(m)
                f.entries.append(FolderEntry(id: f.numbered(), kind: .term, label: "agreement", words: "Cancellation", value: words, quote: words, mail: m.id, at: at + 1,
                                             plan: TermFact(agreementKind: "train", agreementId: order, parties: "Nordbahn", topic: "agreement", effect: TermFact.cancels, label: "Cancellation", summary: words, quote: words).text))
                f.told.cancels = [CancelTold(mail: m.id, ticket: out, order: "train:\(order)", not: true)]
            }
            try? ctx.save()
            if navSeed == "ticketdaylost", let file = papers.first?.file { try? FileManager.default.removeItem(at: FolderFiles.url(app.store, file)) }
            if navSeed == "ticketdaygo" {
                // The notices read only what is kept, so the bookings come after the scan. Only the first train, as more notices would lie in one stack.
                let entries = f.entries.filter { $0.kind == .term || $0.value == "2027-02-09T13:14" }, folder = FolderFiles.folder(app.store); f.entries = []; try? ctx.save()
                Task {
                    _ = await TravelCodeStore.forPapers(storeFolder: folder, papers: papers)
                    f.entries = entries; try? ctx.save()
                    await PlannedNotices.fit()
                }
                return
            }
            // As Show ticket of the notice about the way back does it.
            if navSeed == "ticketdaynotice" { router.spot = FolderSpot(folder: f.id, about: "\(FolderSpot.ticket)\(back):0:0") }
            router.path = [.folder(f.id)]
            return
        }
        // The invented Ammerfeld to Tindvik pair of tickets on the day of the way out, with Next, both cards and Not booked yet.
        if navSeed == "triptickets" {
            let ctx = app.store.context
            for old in app.store.everyFolder where old.name == "Ammerfeld to Tindvik" { ctx.delete(old) }
            let f = Folder(name: "Ammerfeld to Tindvik", at: .now)
            f.given = "Ammerfeld to Tindvik"; f.state = .kept; f.said = Folder.none; f.kindName = Folder.tripKind
            f.trip = TripData(stops: [TripStated(place: "Tindvik", from: "2027-02-09", to: "2027-02-14", source: TripStated.mine)], from: "2027-02-09", to: "2027-02-14", seen: ["Tindvik"])
            ctx.insert(f); app.store.number(f)
            let pAt = When.date("2026-12-22T09:00:00Z") ?? .now
            let coverQuote = "Die Fahrkarte ist für diesen Abschnitt nicht gültig."
            let outText = "Online-Ticket\nFahrkarte Beispielbahn\nGültigkeit: 09.02.2027 00:00 Uhr bis 10.02.2027 10:00 Uhr\nAuftragsnummer: 700100200300\n\(coverQuote)"
            let backText = "Online-Ticket\nFahrkarte Beispielbahn\nGültigkeit: 14.02.2027 00:00 Uhr bis 15.02.2027 10:00 Uhr\nAuftragsnummer: 700100200300\n\(coverQuote)"
            func paper(_ name: String, _ text: String) -> FolderMail {
                var p = FolderPapers.added(.shared, name, nil, now: pAt, text: text)
                p.id = f.numbered(); p.read = true; p.readAt = pAt; return p
            }
            let out = paper("way-out.pdf", outText), back = paper("way-back.pdf", backText)
            func plan(_ source: Int, _ start: String, _ words: String, _ leg: Leg) -> FolderEntry {
                var e = FolderEntry(id: f.numbered(), kind: .plan, words: words, value: start, quote: words, mail: source, at: pAt.addingTimeInterval(1))
                e.plan = leg.text; return e
            }
            func term(_ source: Int, _ n: Int, _ topic: String, _ label: String, _ summary: String, _ quote: String, detail: [String: String] = [:]) -> FolderEntry {
                var e = FolderEntry(id: f.numbered(), kind: .term, label: label, words: label, value: summary, quote: quote, mail: source, at: pAt.addingTimeInterval(Double(10 + n)))
                e.plan = TermFact(agreementKind: "train", agreementId: "700100200300", parties: "Fahrkarte Beispielbahn", topic: topic, effect: TermFact.base, scope: TermFact.agreement, leg: "", item: "", label: label, summary: summary, detail: detail, quote: quote, termsLink: "").text
                return e
            }
            let iceOut = Leg(type: Leg.train, number: "ICE 9903", booking: "700100200300", from: TripSpot(name: "Ammerfeld Hbf"), to: TripSpot(name: "Nordhafen Hbf"), end: "2027-02-09T17:52")
            var reOut = Leg(type: Leg.train, number: "RE96", booking: "700100200300", from: TripSpot(name: "Nordhafen Hbf", gate: "3"), to: TripSpot(name: "Tindvik"), end: "2027-02-09T20:47")
            reOut.notCovered = true; reOut.coverQuote = coverQuote
            var reBack = Leg(type: Leg.train, number: "RE95", booking: "700100200300", from: TripSpot(name: "Tindvik"), to: TripSpot(name: "Kornmark Hbf"), end: "2027-02-14T10:43")
            reBack.notCovered = true; reBack.coverQuote = coverQuote
            let doubt = Leg(type: Leg.train, number: "RE97", booking: "700100200300", from: TripSpot(name: "Tindvik"), to: TripSpot(name: "Kornmark Hbf"), end: "2027-02-10T10:13")
            let stay = Leg(type: Leg.stay, name: "Hotel Fjord", booking: "700100200300", from: TripSpot(name: "Hotel Fjord", address: "Fjordvegen 4, Tindvik", zone: "Europe/Oslo"), end: "2027-02-14T10:00")
            func coverStep(_ source: Int, _ n: Int, _ leg: Leg, _ start: String) -> FolderEntry {
                var e = FolderEntry(id: f.numbered(), kind: .step, label: "cover", words: leg.coverStep(start), quote: coverQuote, mail: source, at: pAt.addingTimeInterval(Double(20 + n)))
                e.yours = true; e.plan = CoverPart(start: start, from: leg.from.name.isEmpty ? leg.from.code : leg.from.name, to: leg.to.name.isEmpty ? leg.to.code : leg.to.name).text
                return e
            }
            f.mails = [out, back]
            f.entries = [
                plan(out.id, "2027-02-09T13:14", "Train to Nordhafen Hbf", iceOut),
                { var e = plan(out.id, "2027-02-09T14:00", "Train to Tindvik", Leg(type: Leg.train, number: "RE98", booking: "700100200300", from: TripSpot(name: "Ammerfeld Hbf"), to: TripSpot(name: "Tindvik"), end: "2027-02-09T17:30")); e.doubt = .compare; return e }(),
                plan(out.id, "2027-02-09T18:09", "Train to Tindvik", reOut),
                plan(back.id, "2027-02-14T09:33", "Train to Kornmark Hbf", reBack),
                plan(out.id, "2027-02-09T15:00", "Hotel Fjord", stay),
                { var e = plan(out.id, "2027-02-10T09:03", "Train to Kornmark Hbf", doubt); e.doubt = .compare; return e }(),
                coverStep(out.id, 1, reOut, "2027-02-09T18:09"),
                coverStep(back.id, 2, reBack, "2027-02-14T09:33"),
                term(out.id, 1, "plan_tier", "Fare", "Sparpreis Beispiel (Hinfahrt)", "Sparpreis Beispiel (Hinfahrt)", detail: ["direction": "out"]),
                term(out.id, 2, "dates_term", "Valid", "9 Feb 2027, 00:00 to 10 Feb 2027, 10:00", "09.02.2027 00:00 Uhr bis 10.02.2027 10:00 Uhr", detail: ["start": "2027-02-09T00:00", "end": "2027-02-10T10:00", "direction": "out"]),
                term(out.id, 3, "rights.changes", "Train binding", "Fixed to ICE 9903", "Zugbindung ICE 9903, 13:14 Uhr am 09.02.2027", detail: ["departs": "2027-02-09T13:14", "leaves_from": "Ammerfeld Hbf"]),
                term(out.id, 4, "bring", "What to bring", "Photo ID", "Ihre Fahrkarte ist nur gültig mit einem amtlichen Lichtbildausweis."),
                term(back.id, 5, "plan_tier", "Fare", "Sparpreis Beispiel (Rückfahrt)", "Sparpreis Beispiel (Rückfahrt)", detail: ["direction": "back"]),
                term(back.id, 6, "dates_term", "Valid", "14 Feb 2027, 00:00 to 15 Feb 2027, 10:00", "14.02.2027 00:00 Uhr bis 15.02.2027 10:00 Uhr", detail: ["start": "2027-02-14T00:00", "end": "2027-02-15T10:00", "direction": "back"]),
                term(back.id, 7, "rights.changes", "Train binding", "Fixed to ICE 9598", "Zugbindung ICE 9598, 11:03 Uhr am 14.02.2027", detail: ["departs": "2027-02-14T11:03", "leaves_from": "Kornmark Hbf"]),
                term(back.id, 8, "bring", "What to bring", "Photo ID", "Ihre Fahrkarte ist nur gültig mit einem amtlichen Lichtbildausweis."),
            ]
            try? ctx.save()
            router.path = [.folder(f.id)]
            return
        }
        // A rail trip whose mail cancels the return trip, with tickets that do not print which way they are. The page asks which one, or shows
        // the ticket that the decision model chose. As seed_trip=cancel_ask and cancelled on Android.
        if navSeed == "tripcancelask" || navSeed == "tripcancelled" {
            let ctx = app.store.context
            for f in app.store.everyFolder where f.name == "Nordhafen by rail" { ctx.delete(f) }
            let f = Folder(name: "Nordhafen by rail", at: .now)
            f.given = "Nordhafen by rail"; f.state = .kept; f.said = Folder.none; f.kindName = Folder.tripKind
            ctx.insert(f); app.store.number(f)
            func mail(_ uid: Int, _ subject: String, _ iso: String, _ text: String) -> FolderMail {
                let at = When.date(iso) ?? .now
                var m = FolderMail(id: f.numbered(), box: 1, uid: uid, messageId: "<seed-cancel-\(uid)@rail.example>", sender: "tickets@nordbahn.example", name: "Nordbahn", subject: subject, at: at, text: text)
                m.fits = .yes; m.place = .inside; m.read = true; m.readAt = at; m.termsAt = at; m.hintAt = at
                return m
            }
            func term(_ m: FolderMail, _ n: Int, _ topic: String, _ label: String, _ summary: String, _ quote: String, effect: String = TermFact.base, detail: [String: String] = [:]) -> FolderEntry {
                var e = FolderEntry(id: f.numbered(), kind: .term, label: topic, words: label, value: summary, quote: quote, mail: m.id, at: m.at.addingTimeInterval(Double(n)))
                e.plan = TermFact(agreementKind: "train", agreementId: "700100200300", parties: "Nordbahn", topic: topic, effect: effect, scope: TermFact.agreement, leg: "", item: "", label: label, summary: summary, detail: detail, quote: quote, termsLink: "").text
                return e
            }
            func train(_ m: FolderMail, _ start: String, _ end: String, _ a: String, _ b: String, _ number: String, _ quote: String) -> FolderEntry {
                var e = FolderEntry(id: f.numbered(), kind: .plan, words: "Train to \(b)", value: start, quote: quote, mail: m.id, at: m.at)
                e.plan = Leg(type: Leg.train, number: number, name: "Nordbahn", booking: "700100200300", from: TripSpot(name: a), to: TripSpot(name: b), end: end).text
                return e
            }
            let out = mail(1, "Your ticket for 9 Feb", "2026-12-20T09:00:00Z", "Ammerfeld Hbf 13:14, Nordhafen Hbf 17:52, ICE 9001, 9 Feb 2027. Super saver. No refund.")
            let back = mail(2, "Your ticket for 14 Feb", "2026-12-20T09:05:00Z", "Nordhafen Hbf 11:03, Ammerfeld Hbf 15:40, ICE 9002, 14 Feb 2027. Saver. Refund with a fee of 10.00 EUR.")
            let cancel = mail(3, "Your return trip is cancelled", "2027-01-05T10:00:00Z", "Order 700100200300. Your return trip is cancelled. You get your money back in 14 days.")
            f.mails = [out, back, cancel]
            f.entries = [
                train(out, "2027-02-09T13:14", "2027-02-09T17:52", "Ammerfeld Hbf", "Nordhafen Hbf", "ICE 9001", "Ammerfeld Hbf 13:14, Nordhafen Hbf 17:52, ICE 9001, 9 Feb 2027."),
                term(out, 1, "plan_tier", "Fare", "Super saver", "Super saver."), term(out, 2, "rights.refunds", "Refunds", "No refund", "No refund."),
                train(back, "2027-02-14T11:03", "2027-02-14T15:40", "Nordhafen Hbf", "Ammerfeld Hbf", "ICE 9002", "Nordhafen Hbf 11:03, Ammerfeld Hbf 15:40, ICE 9002, 14 Feb 2027."),
                term(back, 1, "plan_tier", "Fare", "Saver", "Saver."), term(back, 2, "rights.refunds", "Refunds", "Refund with a fee of 10.00 EUR", "Refund with a fee of 10.00 EUR."),
                term(cancel, 1, "agreement", "Cancellation", "Your return trip is cancelled", "Your return trip is cancelled.", effect: TermFact.cancels, detail: ["direction": "back"]),
            ]
            f.told.cancels = [navSeed == "tripcancelled" ? CancelTold(mail: cancel.id, ticket: back.id, order: "train:700100200300", by: CancelTold.model) : CancelTold(mail: cancel.id, by: CancelTold.ask)]
            try? ctx.save()
            router.path = [.folder(f.id)]
            return
        }
        // A trip whose mails do not agree: a train with two times, a mail that may tell the return of the car, and one place set twice.
        if navSeed == "triptells" {
            let ctx = app.store.context
            for f in app.store.everyFolder where f.name == "Winter trip" { ctx.delete(f) }
            for b in app.mail.all { app.mail.remove(b) }
            let f = Folder(name: "Winter trip", at: .now)
            f.given = "Winter trip"; f.state = .kept; f.said = Folder.none; f.kindName = Folder.tripKind
            ctx.insert(f); app.store.number(f)
            var trip = TripData()
            trip.stops = [TripStated(place: "Kornmark", from: "2027-02-04", to: "2027-02-06"), TripStated(place: "Kornmark", from: "2027-02-07", to: "2027-02-09"), TripStated(place: "Olsund", from: "2027-02-09", to: "2027-02-11")]
            trip.from = "2027-02-04"; trip.to = "2027-02-11"
            f.trip = trip
            func mail(_ on: String, _ from: String, _ text: String) -> FolderMail {
                var m = FolderMail(); m.id = f.numbered(); m.box = 1; m.uid = m.id; m.messageId = "<seed-tells-\(m.id)@mail.example>"; m.sender = "post@mail.example"; m.name = from
                m.subject = String(text.prefix { $0 != "\n" }); m.at = When.date(on) ?? .now; m.text = text; m.fits = .yes; m.place = .inside; m.read = true; m.readAt = m.at; m.termsAt = .now
                return m
            }
            func plan(_ m: FolderMail, _ value: String, _ quote: String, _ leg: Leg, doubt: FolderEntry.Doubt? = nil) -> FolderEntry {
                var e = FolderEntry(id: f.numbered(), kind: .plan, value: value, quote: quote, mail: m.id, at: m.at)
                e.plan = leg.text; e.doubt = doubt
                return e
            }
            let town = TripSpot(name: "Kornmark"), start = "Pick-up: Thursday 4 February 2027, 10:00, Kornmark"
            let end = "Please think of your car from Kestrel Cars on Tuesday 9 February 2027, 23:00, Kornmark.", train = "Train R 41 from Kornmark to Olsund on Tuesday 9 February 2027 at 08:20"
            let booking = mail("2027-01-20T09:00:00Z", "Kestrel Cars", "Your rental car\nBooking KC-70418\n\(start)\nReturn: Tuesday 9 February 2027, Kornmark\nKestrel Cars")
            let reminder = mail("2027-02-08T07:00:00Z", "Kestrel Cars", "Your car\n\(end)"), ticket = mail("2027-02-04T07:00:00Z", "Nordbahn", "Your ticket\n\(train)")
            f.mails = [booking, reminder, ticket]
            f.entries = [
                plan(booking, "2027-02-04T10:00", start, Leg(type: Leg.car, name: "Kestrel Cars", booking: "KC-70418", from: town, to: town, end: "2027-02-09")),
                plan(reminder, "2027-02-09T23:00", end, Leg(type: Leg.car, name: "Kestrel Cars", from: town, to: town)),
                plan(ticket, "2027-02-09T08:05", train, Leg(type: Leg.train, number: "R 41", from: town, to: TripSpot(name: "Olsund")), doubt: .compare),
            ]
            try? ctx.save()
            router.path = [.folder(f.id)]
            return
        }
        // The invented Nordhafen car hire with its booking mail, read before numbers were held to the person's own matter. Its rental
        // agreement was read across its two columns, so the page says so once for that paper. As seed_trip=numbers on Android.
        if navSeed == "tripnumbers" {
            let ctx = app.store.context
            for f in app.store.everyFolder where f.name == "Nordhafen car hire" { ctx.delete(f) }
            let f = Folder(name: "Nordhafen car hire", at: .now)
            f.given = "Nordhafen car hire"; f.state = .kept; f.said = Folder.none; f.kindName = Folder.tripKind
            ctx.insert(f); app.store.number(f)
            let t = When.date("2027-04-02T09:00:00Z") ?? .now
            var mail = FolderMail(); mail.id = f.numbered(); mail.box = 1; mail.uid = 1; mail.messageId = "<seed-numbers-1@hire.example>"; mail.sender = "bookings@hire.example"; mail.name = "Larkspur Car Hire"
            mail.subject = "Your booking LK-58213"; mail.at = t; mail.fits = .yes; mail.place = .inside; mail.read = true; mail.readAt = t
            mail.text = "Dear Mira Okafor,\nThank you for your booking LK-58213 with Larkspur Car Hire.\nPick-up: Nordhafen Airport, 14 May 2027 at 10:00.\nFor questions about your booking call +49 30 5550 7788.\nYour voucher VC-4410 is attached.\nLarkspur Car Hire GmbH, HRB 123456, Nordhafen register court."
            var paper = mail; paper.id = f.numbered(); paper.uid = 2; paper.messageId = "<seed-numbers-2@hire.example>"; paper.subject = "Rental agreement.pdf"; paper.paper = .mail; paper.part = mail.id; paper.filed = t
            paper.text = "Rental agreement Larkspur Car Hire\nYour rental agreement number is Pick-up at the Nordhafen Airport desk,\nRA-77120 for the car below. open from 7:00 to 22:00 every day."
            func number(_ source: Int, _ label: String, _ words: String, _ value: String, _ quote: String, doubt: FolderEntry.Doubt? = nil, _ n: Double) -> FolderEntry {
                var e = FolderEntry(id: f.numbered(), kind: .number, label: label, words: words, value: value, quote: quote, mail: source, at: t.addingTimeInterval(n))
                e.doubt = doubt
                return e
            }
            f.mails = [mail, paper]
            f.entries = [
                number(mail.id, "booking", "Booking number", "LK-58213", "Thank you for your booking LK-58213 with Larkspur Car Hire.", 0),
                number(mail.id, "phone", "Larkspur Car Hire", "+49 30 5550 7788", "For questions about your booking call +49 30 5550 7788.", 1),
                number(mail.id, "other", "Voucher", "VC-4410", "Your voucher VC-4410 is attached.", 2),
                number(paper.id, "other", "Rental agreement", "RA-77120", "Your rental agreement number is RA-77120 for the car below.", doubt: .compare, 3),
            ]
            try? ctx.save()
            router.path = [.folder(f.id)]
            return
        }
        if navSeed == "terms" || navSeed == "termschat" {
            let ctx = app.store.context, zone0 = TimeZone(identifier: "Europe/Oslo")!
            for f in app.store.everyFolder where f.name == "Nordhavn trip" { ctx.delete(f) }
            for c in (try? ctx.fetch(FetchDescriptor<Chat>())) ?? [] where c.title == "Flight BX412 baggage" { ctx.delete(c) }
            let f = Folder(name: "Nordhavn trip", at: .now)
            f.given = "Nordhavn to Sodervik"; f.state = .kept; f.said = Folder.none; f.kindName = Folder.tripKind
            ctx.insert(f); app.store.number(f)
            func at(_ iso: String) -> Date { When.date(iso) ?? .now }
            let confirmationText = "Beispiel Air booking BX412. Economy Light.\nCabin bag: 1 bag, 40 x 30 x 15 cm, 8 kg.\nFree change until 21 Dec 2026, 14:00.\nChanges after 21 Dec 2026: 45.00 EUR.\nRefunds: airport taxes only after cancel.\nFull baggage rules: https://airline.example/baggage-rules\nSeat fee: 0.00 EUR."
            let seatText = "Seat fee: 14.00 EUR for seat 12A."
            let passText = "Welcome aboard! Duty-free offers inside. Economy Light. Incheckat bagage / Checked baggage: 1 x 23 kg. Gate closes 15 min before departure."
            func mail(_ uid: Int, _ sender: String, _ name: String, _ subject: String, _ iso: String, _ text: String, paper: FolderPaper? = nil, part: Int? = nil) -> FolderMail {
                var m = FolderMail(); m.id = f.numbered(); m.box = 1; m.uid = uid; m.messageId = "<seed-terms-\(uid)@trip.example>"; m.sender = sender; m.name = name; m.subject = subject; m.at = at(iso); m.text = text
                m.fits = .yes; m.place = .inside; m.read = true; m.readAt = at(iso); m.termsAt = Date.now
                if let paper { m.paper = paper; m.part = part; m.filed = at(iso) }
                return m
            }
            let confirm = mail(1, "confirmations@airline.example", "Booking confirmation", "Your booking BX412", "2026-11-04T09:00:00Z", confirmationText)
            let seat = mail(2, "billing@airline.example", "Seat receipt", "Seat receipt", "2026-11-18T10:00:00Z", seatText)
            let passMail = mail(3, "confirmations@airline.example", "Booking confirmation", "Boarding pass.pdf", "2026-12-19T09:00:00Z", passText, paper: .mail, part: confirm.id)
            let t4 = at("2026-11-04T09:00:00Z"), t18 = at("2026-11-18T10:00:00Z"), t19 = at("2026-12-19T09:00:00Z")
            func term(_ source: Int, _ whenAt: Date, _ topic: String, _ label: String, _ summary: String, _ quote: String, detail: [String: String] = [:], link: String = "") -> FolderEntry {
                var e = FolderEntry(id: f.numbered(), kind: .term, label: label, words: label, value: summary, quote: quote, mail: source, at: whenAt)
                e.plan = TermFact(agreementKind: "flight", agreementId: "K7M9P2", parties: "Beispiel Air", topic: topic, effect: TermFact.base, scope: TermFact.agreement, leg: "BX412", label: label, summary: summary, detail: detail, quote: quote, termsLink: link).text
                return e
            }
            var leg = Leg(); leg.type = Leg.flight; leg.number = "BX412"; leg.name = "Beispiel Air"; leg.booking = "K7M9P2"
            leg.from = TripSpot(name: "Nordhavn", code: "NOR", zone: "Europe/Oslo"); leg.to = TripSpot(name: "Sodervik", code: "SOD", zone: "Europe/Oslo")
            leg.end = "2026-12-21T16:30"; leg.people = [Rider(name: "Ola Berg")]
            var flightEntry = FolderEntry(id: f.numbered(), kind: .plan, words: "Flight to Sodervik", value: "2026-12-21T14:00", quote: "Beispiel Air booking BX412. Economy Light.", mail: confirm.id, at: t4)
            flightEntry.plan = leg.text
            f.mails = [confirm, seat, passMail]
            f.entries = [
                flightEntry,
                term(confirm.id, t4, "allowance.bag_cabin", "Cabin bag", "1 bag, 40 x 30 x 15 cm, 8 kg", "Cabin bag: 1 bag, 40 x 30 x 15 cm, 8 kg.", link: "https://airline.example/baggage-rules"),
                term(confirm.id, t4.addingTimeInterval(1), "rights.cancel_free", "Free change", "Change without fee until Mon 21 Dec 2026, 14:00", "Free change until 21 Dec 2026, 14:00.", detail: ["until": "2026-12-21T14:00"]),
                term(confirm.id, t4.addingTimeInterval(2), "rights.changes", "Changes", "45.00 EUR after Mon 21 Dec", "Changes after 21 Dec 2026: 45.00 EUR.", detail: ["amount": "45.00 EUR"]),
                term(confirm.id, t4.addingTimeInterval(3), "rights.refunds", "Refunds", "Airport taxes only after cancel", "Refunds: airport taxes only after cancel."),
                term(confirm.id, t4.addingTimeInterval(4), "price.seat_fee", "Seat fee", "0.00 EUR", "Seat fee: 0.00 EUR.", detail: ["amount": "0.00 EUR"]),
                term(seat.id, t18, "price.seat_fee", "Seat fee", "14.00 EUR", "Seat fee: 14.00 EUR for seat 12A.", detail: ["amount": "14.00 EUR"]),
                term(passMail.id, t19, "plan_tier", "Fare", "Economy Light", "Economy Light."),
                term(passMail.id, t19.addingTimeInterval(1), "allowance.bag_checked", "Checked bag", "1 bag, 23 kg", "Incheckat bagage / Checked baggage: 1 x 23 kg.", detail: ["count": "1", "weight": "23 kg", "language_note": "Shown in English from the Swedish and English line."]),
                term(passMail.id, t19.addingTimeInterval(2), "deadlines.gate", "Gate closes", "15 min before departure", "Gate closes 15 min before departure."),
            ]
            if navSeed == "termschat" {
                let c = Chat(title: "Flight BX412 baggage", system: "")
                c.created = .now; c.changed = .now
                ctx.insert(c)
                let q = Entry(order: 0, role: .user, text: "Can I bring my games console on flight BX412?")
                let a = Entry(order: 1, role: .assistant, text: "On flight BX412 you have 1 under-seat bag (40 x 30 x 15 cm, 8 kg, Booking confirmation, 4 Nov) and 1 checked bag (23 kg, Boarding pass.pdf, 19 Dec).\n\n> \"Incheckat bagage / Checked baggage: 1 x 23 kg.\"\n> Boarding pass.pdf, 19 Dec 2026\n\nI did not find any rule about games consoles or electronics in those papers. Your Booking confirmation (4 Nov) refers to airline.example for full baggage rules, which Caboose did not read. Want me to read it?")
                ctx.insert(q); ctx.insert(a); q.chat = c; a.chat = c
                try? ctx.save()
                router.open(c)
            } else {
                try? ctx.save()
                router.path = [.folder(f.id)]
            }
            return
        }
        // Step 1 of a new folder with the line of the trip, for screens of A trip to. The town is invented, so the geocoder is told it.
        if navSeed == "tripstart" {
            app.position.isPlace = { $0 == "Selvhaven" }
            app.folders.start = FolderStart(about: "Selvhaven trip December 2026", months: nil)
            router.path = [.newFolder]
            return
        }
        // Step 2 of a trip whose line names its town: Your calendar, off, and two steps.
        if navSeed == "tripcalendar" {
            app.position.isPlace = { $0 == "Selvhaven" }
            app.folders.start = FolderStart(step: 2, about: "Selvhaven trip December 2026", trip: true)
            router.path = [.newFolder]
            return
        }
        // Step 3 of a trip whose line names no place: Where to?.
        if navSeed == "tripwhere" {
            app.position.isPlace = { _ in false }
            app.folders.start = FolderStart(step: 3, about: "Trip", trip: true)
            router.path = [.newFolder]
            return
        }
        let ctx = app.store.context, zone = TimeZone(identifier: "Europe/Oslo")!
        // A Bergen trip with one hand-added rail ticket paper and either no mailbox or a failing connected mailbox.
        if navSeed == "tripnomail" || navSeed == "tripfailmail" || navSeed == "tripcalendarasks" {
            // A trip that reads the calendar, with one that waits for an answer.
            let asks = navSeed == "tripcalendarasks", withMail = asks || navSeed == "tripfailmail"
            for old in app.store.everyFolder where old.name == "Bergen trip" { ctx.delete(old) }
            for b in app.mail.all { app.mail.remove(b) }
            let now = Date.now
            let f = Folder(name: "Bergen trip", at: now)
            f.given = "Bergen trip"; f.state = .kept; f.said = Folder.none; f.kindName = Folder.tripKind
            f.checked = withMail ? now : Date(milliseconds: 0)
            f.trip = TripData(stops: [TripStated(place: "Bergen", from: "2027-02-14", to: "2027-02-17", source: TripStated.mine)], from: "2027-02-14", to: "2027-02-17", seen: ["Bergen"])
            if withMail {
                let box = Mailbox("alex@example.com", Provider(name: "Fastmail", imap: "imap.example.com", smtp: "smtp.example.com"), user: "alex@example.com")
                if let bid = try? app.mail.keep(box, "invented") {
                    app.mail.change(bid) {
                        $0.read = true; $0.checked = now
                        if asks { $0.caldavCalendars = [RemoteCalendar(id: "work", name: "Work", href: "https://caldav.example.test/calendars/alex/work/")]; $0.calendarState = "found" }
                    }
                    f.setBoxes([bid])
                    f.trip.calendar = asks
                }
            }
            ctx.insert(f); app.store.number(f)
            let pdf = Data("%PDF-1.4\n1 0 obj<</Type/Catalog/Pages 2 0 R>>endobj\n2 0 obj<</Type/Pages/Count 1/Kids[3 0 R]>>endobj\n3 0 obj<</Type/Page/Parent 2 0 R/MediaBox[0 0 595 842]>>endobj\ntrailer<</Root 1 0 R>>\n%%EOF\n".utf8)
            let file = try? FolderFiles.put(app.store, pdf, PaperFile.pdf)
            let paperText = "Rail ticket, Oslo to Bergen. Booking number QK4P2M. Order number 914-5521873306(2)."
            var paper = FolderPapers.added(.shared, "Pass_2041_K.pdf", file, now: now, text: paperText)
            paper.id = f.numbered(); paper.title = "Rail ticket, Oslo to Bergen"; paper.read = true; paper.readAt = now; paper.filed = now
            let booking = FolderEntry(id: f.numbered(), kind: .number, label: "booking", words: "Booking number", value: "QK4P2M", quote: "Booking number QK4P2M.", mail: paper.id, at: now)
            let order = FolderEntry(id: f.numbered(), kind: .number, label: "order", words: "Order number", value: "914-5521873306(2)", quote: "Order number 914-5521873306(2).", mail: paper.id, at: now)
            f.mails = [paper]; f.entries = [booking, order]
            try? ctx.save()
            if withMail, !asks {
                app.folders.seedBusy(f.id, FolderDesk.Busy(fault: "Your mailbox could not be reached.", mail: true))
            }
            router.path = [.folder(f.id)]
            return
        }
        // A Tindvik trip from two screenshots of boarding passes and no mailbox: one names its day and terminal, the other names no day,
        // so its flight is doubtful and cannot be said to be right.
        if navSeed == "trippass" {
            for old in app.store.everyFolder where old.name == "Tindvik trip" { ctx.delete(old) }
            for b in app.mail.all { app.mail.remove(b) }
            let now = Date.now
            let f = Folder(name: "Tindvik trip", at: now)
            f.given = "Tindvik trip"; f.state = .kept; f.said = Folder.none; f.kindName = Folder.tripKind; f.checked = Date(milliseconds: 0)
            ctx.insert(f); app.store.number(f)
            let outText = "BOARDING PASS\nNordvind Air\nFlight NV418\nMon 21 Dec 2026\nKornmark (KRM) Departs 11:15 Terminal 1\nTindvik (TDV) Arrives 12:50\nBooking QPL7RZ\nSeat 14C"
            let backText = "BOARDING PASS\nNordvind Air\nFlight NV421\nTindvik (TDV) to Kornmark (KRM)\nBooking QPL7RZ\nSeat 9A"
            let pdf = Data("%PDF-1.4\n1 0 obj<</Type/Catalog/Pages 2 0 R>>endobj\n2 0 obj<</Type/Pages/Count 1/Kids[3 0 R]>>endobj\n3 0 obj<</Type/Page/Parent 2 0 R/MediaBox[0 0 595 842]>>endobj\ntrailer<</Root 1 0 R>>\n%%EOF\n".utf8)
            func paper(_ name: String, _ text: String) -> FolderMail {
                var p = FolderPapers.added(.camera, name, try? FolderFiles.put(app.store, pdf, PaperFile.pdf), now: now, text: text)
                p.id = f.numbered(); p.read = true; p.readAt = now; p.filed = now
                return p
            }
            let out = paper("Boarding pass NV418", outText), back = paper("Boarding pass NV421", backText)
            var there = Leg(type: Leg.flight, number: "NV418", name: "Nordvind Air", booking: "QPL7RZ", from: TripSpot(name: "Kornmark", code: "KRM", terminal: "Terminal 1"), to: TripSpot(name: "Tindvik", code: "TDV"))
            there.end = "2026-12-21T12:50"; there.people = [Rider(name: "Alex Lund", seat: "14C")]
            var a = FolderEntry(id: f.numbered(), kind: .plan, words: "Flight NV418 to Tindvik", value: "2026-12-21T11:15", quote: "Kornmark (KRM) Departs 11:15 Terminal 1", mail: out.id, at: now)
            a.plan = there.text
            let home = Leg(type: Leg.flight, number: "NV421", name: "Nordvind Air", booking: "QPL7RZ", from: TripSpot(name: "Tindvik", code: "TDV"), to: TripSpot(name: "Kornmark", code: "KRM"))
            var b = FolderEntry(id: f.numbered(), kind: .plan, words: "Flight NV421 to Kornmark", value: "2026-12-27T15:10", quote: "Flight NV421", mail: back.id, at: now)
            b.plan = home.text; b.doubt = .compare
            f.mails = [out, back]; f.entries = [a, b]
            try? ctx.save()
            router.path = [.folder(f.id)]
            return
        }
        // A Brightwater trip with a rental whose mail names only the town, the branch that the lookup found on the company's site, and the
        // car terms of the mail, as Android's TripBuild rental.
        if navSeed == "triprental" {
            for old in app.store.everyFolder where old.name == "Brightwater trip" { ctx.delete(old) }
            for b in app.mail.all { app.mail.remove(b) }
            let now = Date.now, t = When.date("2026-12-21T09:00:00Z") ?? now
            let f = Folder(name: "Brightwater trip", at: now)
            f.given = "Brightwater trip"; f.state = .kept; f.said = Folder.none; f.kindName = Folder.tripKind; f.checked = now
            ctx.insert(f); app.store.number(f)
            let quote = "Pick-up in Brightwater on 27 December 2026 at 10:00."
            let text = "Thank you for booking with Kestrel Cars. Booking number KC-48213.\n\(quote) Return on 30 December 2026 at 18:00.\nPlease bring your driving licence and a credit card for the deposit.\nDeposit: 300.00 EUR, held on your card.\nFuel: full to full."
            var m = FolderMail(); m.id = f.numbered(); m.box = 1; m.uid = 1; m.messageId = "<seed-rental-1@trip.example>"; m.sender = "infos@mail.kestrelcars.example"; m.name = "Kestrel Infos"
            m.subject = "Your Kestrel Cars booking KC-48213"; m.at = t; m.text = text; m.fits = .yes; m.place = .inside; m.read = true; m.readAt = t; m.termsAt = now
            let car = Leg(type: Leg.car, name: "Kestrel Cars", booking: "KC-48213", from: TripSpot(name: "Brightwater"), end: "2026-12-30T18:00")
            var rental = FolderEntry(id: f.numbered(), kind: .plan, words: "Rental car", value: "2026-12-27T10:00", quote: quote, mail: m.id, at: t)
            rental.plan = car.text
            rental.place = TripPlace(at: "Kestrel Cars Brightwater Harbour", address: "4 Harbour Road, 7410 Brightwater", town: "Brightwater", lat: 54.3121, lon: 10.1204, hours: "Mon-Sat 08:00-18:00", site: "kestrelcars.example", on: "2026-12-21")
            func term(_ n: Double, _ topic: String, _ label: String, _ summary: String, _ quote: String) -> FolderEntry {
                var e = FolderEntry(id: f.numbered(), kind: .term, label: label, words: label, value: summary, quote: quote, mail: m.id, at: t.addingTimeInterval(n))
                e.plan = TermFact(agreementKind: "car", agreementId: "KC-48213", parties: "Kestrel Cars", topic: topic, label: label, summary: summary, quote: quote).text
                return e
            }
            f.mails = [m]
            f.entries = [
                rental,
                term(1, "bring", "What to bring", "Driving licence, credit card for the deposit", "Please bring your driving licence and a credit card for the deposit."),
                term(2, "price.deposit", "Deposit", "300.00 EUR, held on your card", "Deposit: 300.00 EUR, held on your card."),
                term(3, "allowance.fuel", "Fuel", "Full to full", "Fuel: full to full."),
            ]
            try? ctx.save()
            router.path = [.folder(f.id)]
            return
        }
        // A Dresden trip with days the person set and an older Hamburg to Munich train ticket in Not sure about.
        if navSeed == "tripoutside" {
            for old in app.store.everyFolder where old.name == "Dresden trip" { ctx.delete(old) }
            let now = Date.now
            let f = Folder(name: "Dresden trip", at: now)
            f.given = "Dresden trip"; f.state = .kept; f.said = Folder.none; f.kindName = Folder.tripKind
            f.trip = TripData(stops: [TripStated(place: "Dresden", from: "2027-01-09", to: "2027-01-11", source: TripStated.mine)], from: "2027-01-09", to: "2027-01-11", seen: ["Dresden"])
            ctx.insert(f); app.store.number(f)
            let stayAt = When.date("2026-12-08T09:00:00Z") ?? now, paperAt = When.date("2026-12-12T10:00:00Z") ?? now
            let stayText = "Hotel Kieselhof, Dresden. Check-in 9 January 2027, check-out 11 January 2027."
            var hm = FolderMail(id: f.numbered(), box: 1, uid: 1, messageId: "<stay-dresden@hotel-kieselhof.example>", sender: "booking@hotel-kieselhof.example", name: "Hotel Kieselhof",
                                subject: "Your stay at Hotel Kieselhof", at: stayAt, text: stayText)
            hm.place = .inside; hm.read = true; hm.readAt = stayAt; hm.filed = stayAt
            let stay = Leg(type: Leg.stay, name: "Hotel Kieselhof", from: TripSpot(name: "Hotel Kieselhof", address: "Kieselgasse 12, 01067 Dresden", zone: "Europe/Berlin"), end: "2027-01-11T11:00")
            var se = FolderEntry(id: f.numbered(), kind: .plan, words: "Hotel Kieselhof", value: "2027-01-09T15:00", quote: stayText, mail: hm.id, at: stayAt)
            se.plan = stay.text
            let pdf = Data("%PDF-1.4\n1 0 obj<</Type/Catalog/Pages 2 0 R>>endobj\n2 0 obj<</Type/Pages/Count 1/Kids[3 0 R]>>endobj\n3 0 obj<</Type/Page/Parent 2 0 R/MediaBox[0 0 595 842]>>endobj\ntrailer<</Root 1 0 R>>\n%%EOF\n".utf8)
            let file = try? FolderFiles.put(app.store, pdf, PaperFile.pdf)
            let title = "Train ticket, Hamburg to Munich"
            let paperText = "Train ticket, Hamburg to Munich. Train ICE 512 on 2 December 2026 at 09:00 from Hamburg Hbf to Munich Hbf."
            var paper = FolderPapers.added(.shared, "Pass_5190_2026__K.pdf", file, now: paperAt, text: paperText)
            paper.id = f.numbered(); paper.place = .waits; paper.byPerson = true; paper.read = true; paper.readAt = paperAt; paper.filed = paperAt
            paper.why = .other("Another trip to Munich, 2 Dec?"); paper.title = title; paper.found = paperAt
            let train = Leg(type: Leg.train, number: "ICE 512", booking: "RN-4071", from: TripSpot(name: "Hamburg Hbf", zone: "Europe/Berlin"), to: TripSpot(name: "Munich Hbf", zone: "Europe/Berlin"), end: "2026-12-02T13:00")
            var te = FolderEntry(id: f.numbered(), kind: .plan, words: "Train to Munich", value: "2026-12-02T09:00",
                                 quote: "Train ICE 512 on 2 December 2026 at 09:00 from Hamburg Hbf to Munich Hbf.", mail: paper.id, at: paperAt)
            te.plan = train.text
            f.mails = [hm, paper]; f.entries = [se, te]
            try? ctx.save()
            router.path = [.folder(f.id)]
            return
        }
        // The Kornmark trip of the Numbers design: a train out and back of one mail, a rental car, a stay, and their numbers. With
        // CABOOSE_SEED_TODAY the page is seen before the trip or on its day.
        // At the station: the train goes on 14 March, the rental of two mails ended the day before, and an insurer has no booking here.
        if navSeed == "tripafterrental" {
            for old in app.store.everyFolder where old.name == "Selvhaven trip" { ctx.delete(old) }
            let f = Folder(name: "Selvhaven trip", at: .now)
            f.given = "Days in Selvhaven"; f.state = .kept; f.said = Folder.none; f.kindName = Folder.tripKind
            f.trip = TripData(stops: [TripStated(place: "Selvhaven", source: TripStated.line)], seen: ["Selvhaven"])
            ctx.insert(f); app.store.number(f)
            let sent = When.date("2027-03-01T09:00:00Z") ?? .now
            func mail(_ uid: Int, _ sender: String, _ name: String) -> FolderMail {
                var m = FolderMail(id: f.numbered(), box: 1, uid: uid, messageId: "<seed-\(uid)@selvhaven.example>", sender: sender, name: name, subject: "Your booking \(uid)", at: sent.addingTimeInterval(Double(uid)), text: "Selvhaven")
                m.place = .inside; m.read = true; m.readAt = sent
                return m
            }
            let rail = mail(1, "tickets@railco.example", "Railco"), car = mail(2, "bookings@kestrel-cars.example", "Kestrel Cars"), paper = mail(3, "service@kestrel-cars.example", "Rental team")
            let help = mail(4, "service@kestrel-cars.example", "Rental team"), cover = mail(5, "claims@velmora-mutual.example", "Velmora Mutual")
            func plan(_ m: FolderMail, _ start: String, _ leg: Leg) -> FolderEntry { var e = FolderEntry(id: f.numbered(), kind: .plan, value: start, quote: start, mail: m.id, at: m.at); e.plan = leg.text; return e }
            func number(_ m: FolderMail, _ label: String, _ words: String, _ value: String) -> FolderEntry { FolderEntry(id: f.numbered(), kind: .number, label: label, words: words, value: value, quote: value, mail: m.id, at: m.at) }
            f.mails = [rail, car, paper, help, cover]
            f.entries = [
                plan(car, "2027-03-10T09:30", Leg(type: Leg.car, name: "Kestrel Cars", from: TripSpot(name: "Selvhaven"), end: "2027-03-13T18:00")),
                plan(paper, "2027-03-10", Leg(type: Leg.car, booking: "KC-88214", from: TripSpot(name: "Selvhaven"))),
                plan(rail, "2027-03-14T15:20", Leg(type: Leg.train, number: "RE 4417", booking: "4410 7712 38", from: TripSpot(name: "Selvhaven"), to: TripSpot(name: "Velmora"), end: "2027-03-14T18:05", people: [Rider(name: "Ada Brenn", seat: "12/41")])),
                number(paper, "booking", "Booking number", "KC-88214"), number(help, "phone", "Emergency phone", "0555 4410 33"), number(paper, "other", "Contract number", "RA 771 2045"),
                number(rail, "booking", "Order number", "4410 7712 38"), number(rail, "order", "Order", "27-64 J."), number(rail, "order", "Order number", "2 BC25 5"), number(rail, "order", "Fare", "Super Saver"),
                number(cover, "other", "Policy number", "VM 3381 07"),
            ]
            try? ctx.save()
            router.path = [.folder(f.id)]
            return
        }
        if navSeed == "tripbybooking" {
            for old in app.store.everyFolder where old.name == "Kornmark trip" { ctx.delete(old) }
            let f = Folder(name: "Kornmark trip", at: .now)
            f.given = "Winter trip to Kornmark"; f.state = .kept; f.said = Folder.none; f.kindName = Folder.tripKind
            f.trip = TripData(stops: [TripStated(place: "Kornmark", source: TripStated.line)], seen: ["Kornmark"])
            ctx.insert(f); app.store.number(f)
            let sent = When.date("2026-12-05T09:00:00Z") ?? .now
            func mail(_ uid: Int, _ sender: String, _ name: String, _ text: String) -> FolderMail {
                var m = FolderMail(id: f.numbered(), box: 1, uid: uid, messageId: "<seed-\(uid)@kornmark.example>", sender: sender, name: name, subject: "Your booking", at: sent, text: text)
                m.place = .inside; m.read = true; m.readAt = sent
                return m
            }
            let rail = mail(1, "tickets@railco.example", "Railco", "Train IC 2417 Velmora Central to Kornmark, booking 2308 4471 90. Train RE 3310 back, booking 2308 5512 07.")
            let car = mail(2, "bookings@kestrel-cars.example", "", "Kestrel Cars booking 1210 5583. Driver ID 1404 2271. Branch 0555 3190 77.")
            let stay = mail(3, "stay@pension-lind.example", "Pension Lind", "Pension Lind booking 8063 1142. Phone 0555 7781 20.")
            func plan(_ m: FolderMail, _ start: String, _ leg: Leg) -> FolderEntry {
                var e = FolderEntry(id: f.numbered(), kind: .plan, value: start, quote: start, mail: m.id, at: sent); e.plan = leg.text; return e
            }
            func number(_ m: FolderMail, _ label: String, _ words: String, _ value: String, _ n: NumberFor = NumberFor(), doubt: FolderEntry.Doubt? = nil) -> FolderEntry {
                var e = FolderEntry(id: f.numbered(), kind: .number, label: label, words: words, value: value, quote: value, mail: m.id, at: sent)
                e.doubt = doubt; if !n.text.isEmpty { e.plan = n.text }
                return e
            }
            var company = FolderEntry(id: f.numbered(), kind: .person, words: "Car rental company Kestrel Cars", value: "Kestrel Cars", quote: "Kestrel Cars", mail: car.id, at: sent); company.label = ""
            f.mails = [rail, car, stay]
            f.entries = [
                plan(rail, "2027-01-08T07:12", Leg(type: Leg.train, number: "IC 2417", booking: "2308 4471 90", from: TripSpot(name: "Velmora Central", gate: "4"), to: TripSpot(name: "Kornmark"), end: "2027-01-08T10:40",
                                                     people: [Rider(name: "Ada Brenn", seat: "27/64"), Rider(name: "Tomas Brenn", seat: "27/65")])),
                plan(car, "2027-01-08T12:30", Leg(type: Leg.car, name: "Kestrel Cars", booking: "1210 5583", from: TripSpot(name: "Kornmark Harbour", address: "4 Harbour Road, Kornmark", phone: "0555 3190 77"), end: "2027-01-11T10:00")),
                plan(stay, "2027-01-08T15:00", Leg(type: Leg.stay, name: "Pension Lind", from: TripSpot(name: "Pension Lind", address: "7 Linden Lane, Kornmark", phone: "0555 7781 20"), end: "2027-01-11T10:00")),
                plan(rail, "2027-01-11T16:05", Leg(type: Leg.train, number: "RE 3310", booking: "2308 5512 07", from: TripSpot(name: "Kornmark"), to: TripSpot(name: "Velmora"), end: "2027-01-11T18:20",
                                                     people: [Rider(name: "Ada Brenn", seat: "12/41"), Rider(name: "Tomas Brenn", seat: "12/42")])),
                number(rail, "booking", "Booking number", "2308 4471 90"),
                number(rail, "other", "Ticket number", "7Q4X 2281", NumberFor(booking: "IC 2417", day: false)),
                number(rail, "phone", "If delayed", "0555 1100 40", NumberFor(booking: "2308 4471 90")),
                number(rail, "other", "Ticket number", "9F2K 7TQ", doubt: .compare),
                number(car, "booking", "Booking number", "1210 5583"),
                number(car, "other", "Driver ID 1404 2271", "1404 2271", NumberFor(day: false)),
                number(car, "phone", "Phone", "0555 3190 77"),
                company,
                number(stay, "booking", "Booking number", "8063 1142"),
                number(stay, "phone", "Phone of the house", "0555 7781 20"),
            ]
            try? ctx.save()
            router.path = [.folder(f.id)]
            return
        }
        if let navSeed, DebugPack.seeds.contains(navSeed) { router.path = DebugPack.seed(app, navSeed); return }
        if let navSeed, DebugDay.seeds.contains(navSeed) { router.path = [.folder(DebugDay.seed(app, navSeed))]; return }
        // A day of a trip to plan, by car between two towns; `tripstopsempty` has nothing booked and planned stops outside its days.
        if navSeed == "tripstops" || navSeed == "tripstopsempty" {
            for old in app.store.everyFolder where old.name == "Coast trip" { ctx.delete(old) }
            let f = Folder(name: "Coast trip", at: .now), zone = "Europe/Oslo", at = Date(timeIntervalSince1970: 1_790_000_000)
            f.given = "Coast trip"; f.state = .kept; f.said = Folder.none; f.kindName = Folder.tripKind
            f.trip = TripData(stops: [TripStated(place: "Kornmark", source: TripStated.line)], from: "2027-04-11", to: "2027-04-16", seen: ["Olsund", "Kornmark"])
            ctx.insert(f); app.store.number(f)
            func booked(_ words: String, _ start: String, _ leg: Leg) -> FolderEntry {
                var e = FolderEntry(id: f.numbered(), kind: .plan, words: words, value: start, quote: "", mail: 0, at: at); e.plan = leg.text; return e
            }
            func stop(_ name: String, _ address: String, _ day: String, _ about: String) -> FolderEntry {
                var e = TripStops.entry(name, address, Day(day)!, about: about, at: at + 60); e.id = f.numbered(); return e
            }
            let olsund = TripSpot(name: "Olsund", address: "4 Pier Road, Olsund", zone: zone)
            f.entries = navSeed == "tripstopsempty" ? [stop("Tarn Lighthouse", "9 Cliff Road, Tarn", "2027-04-11", "11:10"), stop("Old mill", "", "2027-04-22", "")] : [
                booked("Fjord Rooms", "2027-04-11T15:00", Leg(type: Leg.stay, name: "Fjord Rooms", from: olsund, end: "2027-04-13T10:30")),
                booked("Rental car", "2027-04-11T12:00", Leg(type: Leg.car, name: "Nordic Wheels", from: olsund, to: olsund, end: "2027-04-16T12:00")),
                booked("Hotel Brygga", "2027-04-13T15:00", Leg(type: Leg.stay, name: "Hotel Brygga", from: TripSpot(name: "Kornmark", address: "2 Quay Street, Kornmark", zone: zone), end: "2027-04-16T11:00")),
                booked("Table at Tangmoor", "2027-04-13T19:00", Leg(type: Leg.table, name: "Tangmoor", from: TripSpot(address: "8 Mill Lane, Kornmark", zone: zone))),
                stop("Glass Museum", "", "2027-04-13", "16:30"), stop("Old mill", "", "2027-04-13", ""),
            ]
            app.position.coords = { ["4 Pier Road, Olsund": Spot(lat: 62.47, lon: 6.15), "2 Quay Street, Kornmark": Spot(lat: 62.74, lon: 7.16), "9 Cliff Road, Tarn": Spot(lat: 62.56, lon: 6.0), "8 Mill Lane, Kornmark": Spot(lat: 62.742, lon: 7.17),
                                       "Glass Museum, Kornmark": Spot(lat: 62.738, lon: 7.15), "Kornmark": Spot(lat: 62.74, lon: 7.16)][$0].map { Located(spot: $0, zone: zone) } }
            app.leave.eta = { _, _, _, _ in .nothing }
            app.leave.live = true
            try? ctx.save()
            router.path = [.folder(f.id)]
            return
        }
        // Bookings without their time; `tripeditchats` has one of today and opens Chats, `tripeditagain` opens what an earlier start left.
        if let navSeed, navSeed.hasPrefix("tripedit") {
            if navSeed == "tripeditagain", let f = app.store.everyFolder.first(where: { $0.name == "Lisbon" }) { router.path = [.folder(f.id)]; return }
            for old in app.store.everyFolder where old.name == "Lisbon" { ctx.delete(old) }
            let f = Folder(name: "Lisbon", at: .now), lisbon = "Europe/Lisbon"
            f.state = .kept; f.said = Folder.none; f.kindName = Folder.tripKind
            ctx.insert(f); app.store.number(f)
            func book(_ quote: String, _ value: String, _ leg: Leg) {
                let m = FolderMail(id: f.numbered(), box: 1, uid: f.mails.count + 1, sender: "tickets@nordvind.example", name: "Nordvind", subject: "Your booking", at: .now, text: quote, place: .inside, read: true, readAt: .now)
                f.mails.append(m)
                f.entries.append(FolderEntry(id: f.numbered(), kind: .plan, value: value, quote: quote, mail: m.id, at: m.at, plan: leg.text))
            }
            let out = Leg(type: Leg.flight, number: "XQ 418", booking: "K7QM2X", from: TripSpot(name: "Munich", code: "MUC", zone: "Europe/Berlin"), to: TripSpot(name: "Lisbon", code: "LIS", zone: lisbon), people: [Rider(name: "Anna Müller", seat: "14C")])
            if navSeed == "tripeditchats" { book("Flight XQ 418 from Munich to Lisbon", Day(.now, .current).iso, out); try? ctx.save(); router.path = []; return }
            book("Flight XQ 418 from Munich to Lisbon on 12 February 2027", "2027-02-12", out)
            book("Your table at Casa Lumi on 12 February 2027", "2027-02-12", Leg(type: Leg.table, name: "Casa Lumi", from: TripSpot(name: "Casa Lumi", address: "Rua do Exemplo 40, 1200-001 Lisbon", zone: lisbon)))
            book("Kestrel Cars, pick-up on 13 February 2027, return on 14 February 2027", "2027-02-13", Leg(type: Leg.car, name: "Kestrel Cars", from: TripSpot(name: "Kestrel Cars", address: "4 Harbour Road, 1200-002 Lisbon", phone: "+351 21 555 0142", zone: lisbon), end: "2027-02-14T18:00"))
            book("Flight XQ 419 from Lisbon to Munich on 15 February 2027, boarding 11:00", "2027-02-15", Leg(type: Leg.flight, number: "XQ 419", booking: "K7QM2X", from: TripSpot(name: "Lisbon", code: "LIS", zone: lisbon), to: TripSpot(name: "Munich", code: "MUC", zone: "Europe/Berlin"), boards: "11:00"))
            try? ctx.save()
            router.path = [.folder(f.id)]
            return
        }
        // A trip after its first look with no booking: the card asks When?.
        if navSeed == "tripwhen" {
            for f in app.store.everyFolder where f.name == "Trip" { ctx.delete(f) }
            let f = Folder(name: "Trip", at: .now)
            f.given = "Trip"; f.state = .kept; f.said = Folder.none; f.kindName = Folder.tripKind
            ctx.insert(f)
            app.store.number(f)
            try? ctx.save()
            router.path = [.folder(f.id)]
            return
        }
        for f in app.store.everyFolder where f.name == "Norland trip" { ctx.delete(f) }
        let f = Folder(name: "Norland trip", at: .now)
        f.given = "Selvhaven trip December 2026"; f.state = .kept; f.said = Folder.none
        f.kindName = Folder.tripKind
        let seen = env["CABOOSE_SEED_TRIP_SEEN"] == "new" ? ["Selvhaven"] : ["Selvhaven", "Kornmark", "Tindvik"]
        f.trip = TripData(stops: ["Selvhaven"].map { TripStated(place: $0, source: TripStated.line) }, seen: seen, unsure: navSeed == "tripknown")
        ctx.insert(f)
        app.store.number(f)
        func at(_ day: String) -> Date { Moment(Day(day)!, 600).date(zone) }
        /// "2026-12-23" as "23 December", as the Android seed words it.
        func said(_ day: String) -> String { let f = DateFormatter(); f.locale = Locale(identifier: "en_US_POSIX"); f.timeZone = zone; f.dateFormat = "d MMMM"; return f.string(from: at(day)) }
        var mails: [FolderMail] = [], entries: [FolderEntry] = []
        func mail(_ sender: String, _ name: String, _ subject: String, _ day: String, _ text: String) -> FolderMail {
            let m = FolderMail(id: f.numbered(), box: 1, uid: mails.count + 1, sender: sender, name: name, subject: subject, at: at(day), text: text, place: .inside, read: true, readAt: at(day))
            mails.append(m); return m
        }
        func booking(_ m: FolderMail, _ words: String, _ value: String, _ leg: Leg) {
            entries.append(FolderEntry(id: f.numbered(), kind: .plan, words: words, value: value, quote: m.text, mail: m.id, at: m.at, plan: leg.text))
        }
        func stay(_ n: Int, _ name: String, _ town: String, _ a: String, _ b: String, _ day: String) {
            let m = mail("booking@stays.example", name, "Your stay at \(name)", day, "\(name), \(town). Check-in \(said(a)), check-out \(said(b)).")
            var l = Leg(); l.type = Leg.stay; l.name = name; l.from = TripSpot(name: name, address: "Strandgata \(n), 880\(n) \(town), Norland", zone: "Europe/Oslo"); l.end = b
            booking(m, name, a, l)
        }
        let fly = mail("tickets@nordvind.example", "Nordvind", "Your flight to Selvhaven", "2026-11-28", "Flight NV 210 Berlin to Selvhaven on \(said("2026-12-23")) at 08:15.")
        var air = Leg(); air.type = Leg.flight; air.number = "NV 210"; air.from = TripSpot(name: "Berlin", code: "BER", terminal: "1", gate: "B4", zone: "Europe/Berlin"); air.to = TripSpot(name: "Selvhaven", code: "SLV", zone: "Europe/Oslo")
        air.end = "2026-12-23T10:40"; air.people = [Rider(name: "Ola Berg", seat: "12A"), Rider(name: "Mia Berg", seat: "12B")]
        booking(fly, "Flight to Selvhaven", "2026-12-23T08:15", air)
        stay(1, "Hotel Brygga", "Selvhaven", "2026-12-23", "2026-12-26", "2026-12-01")
        let rail = mail("tickets@rail.example", "Norland Rail", "Your train to Kornmark", "2026-12-03", "Train R 41 Selvhaven to Kornmark on \(said("2026-12-26")) at 11:04.")
        var train = Leg(); train.type = Leg.train; train.number = "R 41"; train.from = TripSpot(name: "Selvhaven", gate: "3", zone: "Europe/Oslo"); train.to = TripSpot(name: "Kornmark", zone: "Europe/Oslo"); train.end = "2026-12-26T13:20"
        train.people = [Rider(name: "Mia Berg", seat: "42")]
        booking(rail, "Train to Kornmark", "2026-12-26T11:04", train)
        stay(2, "Pension Lind", "Kornmark", "2026-12-26", "2026-12-28", "2026-12-04")
        stay(3, "Tindvik Fjordhotell", "Tindvik", "2026-12-28", "2026-12-30", "2026-12-05")
        // A booking of the same town in May, which the search found: it waits with the question.
        if navSeed == "tripother" {
            var m = FolderMail(id: f.numbered(), box: 1, uid: mails.count + 1, sender: "booking@stays.example", name: "Strandhotell", subject: "Your stay at Strandhotell", at: at("2026-12-10"), text: "Strandhotell, Selvhaven. Check-in \(said("2027-05-04")), check-out \(said("2027-05-08")).", place: .waits)
            m.why = .other("Another trip to Selvhaven, 4 to 8 May 2027?")
            mails.append(m)
        }
        if navSeed == "tripboarding1" || navSeed == "tripboarding2" || navSeed == "tripboardingcutout" {
            let cutout = navSeed == "tripboardingcutout"
            let bpPayload = "M1BERG/OLA            EAB12CD BERSLVNV 0210 357Y012A0001 100"
            let bpFlight = cutout
                ? makeCutoutPng(payload: "M1BERG/OLA            EAB12CD BERSLVNV 0210 357Y012B0001 100")
                : makeTicketPdf(
                    header: "Nordvind Boarding Pass",
                    lines: ["Flight NV 210 BER to SLV", "Wed 23 Dec 2026, 08:15", "Ola Berg, seat 12A"],
                    payload: bpPayload,
                    aztec: true
                )
            if let bpFlight, let bpFile = try? FolderFiles.put(app.store, bpFlight, cutout ? "image/png" : PaperFile.pdf) {
                let pAt = at("2026-12-20")
                if cutout {
                    writeCutoutCache(fileName: bpFile.name, png: bpFlight, value: "M1BERG/OLA            EAB12CD BERSLVNV 0210 357Y012B0001 100")
                }
                var bp = FolderPapers.added(.shared, cutout ? "NV210-Ola.png" : "NV210-Ola.pdf", bpFile, now: pAt, text: "Nordvind Boarding Pass NV 210 BER to SLV 23 December 2026 08:15 Ola Berg seat 12A")
                bp.id = f.numbered(); bp.place = .inside; bp.read = true; bp.readAt = pAt; bp.filed = pAt; bp.title = "Boarding pass, NV 210"; bp.part = fly.id
                mails.append(bp)
                var bpLeg = air; bpLeg.people = [Rider(name: "Ola Berg", seat: "12A")]
                entries.removeAll { $0.mail == fly.id }
                entries.append(FolderEntry(id: f.numbered(), kind: .plan, words: "Flight to Selvhaven", value: "2026-12-23T08:15", quote: bp.text, mail: bp.id, at: pAt, plan: bpLeg.text))
            }
            if navSeed == "tripboarding2" {
                let trainPdf = makeTicketPdf(
                    header: "Norland Rail Ticket",
                    lines: ["Train R 41 Selvhaven to Kornmark", "Sat 26 Dec 2026, 11:04", "Mia Berg, seat 42"],
                    payload: "NR-R41-SLV-KMK-20261226-MIA-42",
                    aztec: false
                )
                if let trainPdf, let trFile = try? FolderFiles.put(app.store, trainPdf, PaperFile.pdf) {
                    let tAt = at("2026-12-21")
                    var tp = FolderPapers.added(.shared, "R41-Mia.pdf", trFile, now: tAt, text: "Norland Rail Ticket R 41 Selvhaven to Kornmark 26 December 2026 11:04 Mia Berg seat 42")
                    tp.id = f.numbered(); tp.place = .inside; tp.read = true; tp.readAt = tAt; tp.filed = tAt; tp.title = "Train ticket, R 41"; tp.part = rail.id
                    mails.append(tp)
                    entries.removeAll { $0.mail == rail.id }
                    entries.append(FolderEntry(id: f.numbered(), kind: .plan, words: "Train to Kornmark", value: "2026-12-26T11:04", quote: tp.text, mail: tp.id, at: tAt, plan: train.text))
                }
            }
        }
        f.mails = mails; f.entries = entries
        try? ctx.save()
        router.path = [.folder(f.id)]
    }

    /// What the notice of the next morning is made of: `morningone` one step on its last day, `morningbill` a bill on its day, and `morningmore`
    /// the step, a bill of the day after and four matters that wait for others.
    @MainActor
    static func seedMorning(_ app: AppModel, router: Router) {
        let ctx = app.store.context, now = Date.now, today = Day(now, .current), then = now.addingTimeInterval(-9 * 86_400)
        for f in app.store.everyFolder { ctx.delete(f) }
        func folder(_ name: String, _ kind: String? = nil) -> Folder {
            let f = Folder(name: name, at: then); f.state = .kept; f.checked = now; f.saw(now)
            if let kind { f.kindName = kind }
            ctx.insert(f); app.store.number(f)
            return f
        }
        func mail(_ f: Folder, _ name: String) -> FolderMail { FolderMail(id: f.numbered(), box: 1, uid: f.next, sender: "post@matter.example", name: name, subject: "Your matter", at: then, text: "We write to you.", place: .inside, read: true, readAt: then) }
        if navSeed != "morningbill" {
            let f = folder("Garden"), m = mail(f, "The club"); f.mails = [m]
            f.entries = [FolderEntry(id: f.numbered(), kind: .step, words: "Send the signed form", yours: true, due: today.plus(days: 1).iso, quote: "We write to you.", mail: m.id, at: then)]
        }
        if navSeed != "morningone" {
            let f = folder("Your bills", Folder.bills), m = mail(f, "Water works"); f.mails = [m]
            var i = FolderBill.Info(); i.payee = "Water works"; i.amount = "84.20"; i.currency = "EUR"; i.how = "model"; i.due = today.plus(days: navSeed == "morningbill" ? 1 : 2).iso
            f.entries = [FolderEntry(id: f.numbered(), kind: .step, label: FolderBill.pay, words: FolderBill.words(i), yours: true, due: i.due, quote: "We write to you.", mail: m.id, at: then, plan: FolderBill.write(i))]
        }
        if navSeed == "morningmore" {
            for name in ["Laptop repair", "Flat on Elm Street", "Car claim", "Lost parcel"] {
                let f = folder(name), m = mail(f, name); f.mails = [m]
                f.entries = [FolderEntry(id: f.numbered(), kind: .deadline, words: "They write back", value: today.plus(days: -3).iso, quote: "We write to you.", mail: m.id, at: then)]
            }
        }
        try? ctx.save()
        router.path = []
    }

    /// An invented Lisbon trip with receipts from its mail days for the picker and its details, plus two expenses (`CABOOSE_SEED_NAV=tripreceipts`).
    @MainActor
    static func seedTripReceipts(_ app: AppModel, router: Router) {
        let ctx = app.store.context, zone = TimeZone(identifier: "Europe/Lisbon")!
        for f in app.store.everyFolder where f.name == "Lisbon trip" { ctx.delete(f) }
        let f = Folder(name: "Lisbon trip", at: .now)
        f.state = .kept; f.said = Folder.none; f.kindName = Folder.tripKind
        ctx.insert(f)
        app.store.number(f)
        func date(_ iso: String) -> Date { ISO8601DateFormatter().date(from: iso) ?? .now }
        f.entries = [
            FolderEntry(id: f.numbered(), kind: .plan, words: "Train to Lisbon", value: "2027-03-18T09:00", quote: "Train to Lisbon", mail: 0, at: date("2027-03-01T09:00:00Z"),
                        plan: Leg(type: Leg.train, number: "IC 12", from: TripSpot(name: "London", code: "LON", zone: "Europe/London"), to: TripSpot(name: "Lisbon", code: "LIS", zone: "Europe/Lisbon"), end: "2027-03-18T17:00").text),
            FolderEntry(id: f.numbered(), kind: .plan, words: "Hotel Miradouro", value: "2027-03-18T15:00", quote: "Hotel Miradouro, Lisbon", mail: 0, at: date("2027-03-01T09:00:00Z"),
                        plan: Leg(type: Leg.stay, name: "Hotel Miradouro", from: TripSpot(name: "Hotel Miradouro", address: "Rua das Flores 14, Lisbon", zone: "Europe/Lisbon"), end: "2027-03-21T11:00").text),
        ]
        let when = DateFormatter()
        when.locale = Locale(identifier: "en_US_POSIX"); when.timeZone = zone; when.dateFormat = "d MMMM yyyy 'at' HH:mm"
        func add(uid: Int, subject: String, sender: String, name: String, at: String, amount: String, place: String, purchase: String? = nil, ticked: Bool = true) -> ReceiptOffer {
            let o = ReceiptOffer(box: 1, uid: uid, messageId: "<seed-\(uid)@receipts.example>", subject: subject, sender: sender, senderName: name,
                                 at: date(at), amount: amount, ticked: ticked)
            let who = name.isEmpty ? subject : name
            let whenText = purchase ?? when.string(from: o.at)
            let lines: [String?] = [who, place.isEmpty ? nil : "Place: \(place)", whenText, amount.isEmpty ? nil : "Total paid: \(amount)", "Thank you."]
            let text = lines.compactMap { $0 }.joined(separator: "\n")
            f.mails += [FolderMail(id: f.numbered(), box: 1, uid: uid, messageId: o.messageId, sender: sender, name: name, subject: subject,
                                   at: o.at, text: text, fits: .no, place: .out, read: true, readAt: o.at)]
            return o
        }
        let offers = [
            add(uid: 91, subject: "Your ride receipt", sender: "receipts@taxis.example", name: "Taxis Lisboa", at: "2027-03-18T21:15:00Z", amount: "14.20 EUR", place: "Lisbon"),
            add(uid: 92, subject: "Purchase receipt", sender: "orders@kornhaus.example", name: "Kornhaus", at: "2027-03-18T12:05:00Z", amount: "28.30 EUR", place: "Lisbon"),
            add(uid: 93, subject: "Purchase receipt", sender: "till@nordlys.example", name: "Nordlys Kafe", at: "2027-03-19T08:40:00Z", amount: "49.64 EUR", place: "Lisbon"),
            add(uid: 94, subject: "Your bakery receipt", sender: "orders@pastelariasol.example", name: "Pastelaria Sol", at: "2027-03-18T19:50:00Z", amount: "28.30 EUR", place: "Lisbon", purchase: "18 March 2027 at 19:42"),
            add(uid: 95, subject: "Your newsletter receipt", sender: "someone@newsletter.example [via Relay]", name: "", at: "2027-03-19T09:10:00Z", amount: "8.40 EUR", place: "", ticked: false),
            add(uid: 96, subject: "Your booking receipt for the harbour ferry crossing over the river", sender: "billing@ferry.example", name: "Harbour Ferry", at: "2027-03-18T18:00:00Z", amount: "6.20 EUR", place: "Lisbon"),
        ]
        var told = f.told; told.receipts = offers; f.told = told
        var expenses: [FolderEntry] = []
        func expense(_ amount: String, _ day: String, _ merchant: String, _ paidWith: String = "") -> FolderEntry {
            var e = FolderEntry(id: f.numbered(), kind: .money, label: "paid", words: merchant, value: amount, quote: "", mail: 0, at: date("\(day)T12:00:00Z"))
            e.plan = FolderExpenses.encodeInfo(ExpenseInfo(day: day, merchant: merchant, paidWith: paidWith))
            return e
        }
        expenses.append(expense("450.30 EUR", "2027-03-18", "Hotel Miradouro", "card ending 4417"))
        expenses.append(expense("18.50 GBP", "2027-03-18", "Gatwick Express"))
        f.entries += expenses
        try? ctx.save()
        router.path = [.folder(f.id)]
    }

    private static func writeCutoutCache(fileName: String, png: Data, value: String) {
        let fm = FileManager.default
        let dir = TravelCodeStore.cacheDir
        try? fm.createDirectory(at: dir, withIntermediateDirectories: true)
        let crop = dir.appending(path: "\(fileName)_p0_0.png")
        try? png.write(to: crop, options: [.atomic])
        let code = DetectedCode(page: 0, format: TravelCodeFormat.pdf417, value: value, cropPath: crop.path, blurry: true)
        if let data = try? JSONEncoder().encode([code]) {
            try? data.write(to: dir.appending(path: "\(fileName).json"), options: [.atomic])
        }
    }

    private static func makeCutoutPng(payload: String) -> Data? {
        let filter = CIFilter(name: "CIPDF417BarcodeGenerator")
        filter?.setValue(Data(payload.utf8), forKey: "inputMessage")
        guard let raw = filter?.outputImage else { return nil }
        let scaled = raw.transformed(by: CGAffineTransform(scaleX: 466.0 / raw.extent.width, y: 112.0 / raw.extent.height))
        guard let scaledCG = CIContext().createCGImage(scaled, from: scaled.extent) else { return nil }
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        let page = UIGraphicsImageRenderer(size: CGSize(width: 546, height: 192), format: format).image { r in
            UIColor.white.setFill()
            r.fill(CGRect(x: 0, y: 0, width: 546, height: 192))
            r.cgContext.interpolationQuality = .none
            r.cgContext.draw(scaledCG, in: CGRect(x: 40, y: 40, width: 466, height: 112))
        }
        guard let cg = page.cgImage else { return nil }
        let ci = CIImage(cgImage: cg)
        let blurred = ci.clampedToExtent().applyingGaussianBlur(sigma: 2).cropped(to: ci.extent)
        guard let out = CIContext().createCGImage(blurred, from: ci.extent) else { return nil }
        return UIImage(cgImage: out).pngData()
    }

    private static func makeTicketPdf(header: String, lines: [String], payload: String, aztec: Bool, link: CGImage? = nil) -> Data? {
        let data = Data(payload.utf8)
        let ci: CIImage?
        if aztec {
            let filter = CIFilter(name: "CIAztecCodeGenerator")
            filter?.setValue(data, forKey: "inputMessage")
            ci = filter?.outputImage
        } else {
            let filter = CIFilter(name: "CIQRCodeGenerator")
            filter?.setValue(data, forKey: "inputMessage")
            filter?.setValue("M", forKey: "inputCorrectionLevel")
            ci = filter?.outputImage
        }
        guard let rawCi = ci else { return nil }
        let sharpCi = rawCi.transformed(by: CGAffineTransform(scaleX: 20, y: 20))
        guard let codeCG = CIContext().createCGImage(sharpCi, from: sharpCi.extent) else { return nil }
        let page = CGRect(x: 0, y: 0, width: 612, height: 792)
        return UIGraphicsPDFRenderer(bounds: page).pdfData { ctx in
            ctx.beginPage()
            UIColor.white.setFill()
            ctx.fill(page)
            let hAttrs: [NSAttributedString.Key: Any] = [.font: UIFont.boldSystemFont(ofSize: 22), .foregroundColor: UIColor.black]
            (header as NSString).draw(at: CGPoint(x: 48, y: 48), withAttributes: hAttrs)
            let lAttrs: [NSAttributedString.Key: Any] = [.font: UIFont.systemFont(ofSize: 15), .foregroundColor: UIColor.darkGray]
            for (i, line) in lines.enumerated() {
                (line as NSString).draw(at: CGPoint(x: 48, y: 92 + i * 24), withAttributes: lAttrs)
            }
            let side: CGFloat = 260
            let box = CGRect(x: (page.width - side) / 2, y: 260, width: side, height: side)
            ctx.cgContext.interpolationQuality = .none
            ctx.cgContext.draw(codeCG, in: box)
            if let link { ctx.cgContext.draw(link, in: CGRect(x: (page.width - 160) / 2, y: 590, width: 160, height: 160)) }
        }
    }
    /// The web link that some papers print beside the code of the ticket.
    private static func webLinkCode() -> CGImage? {
        let filter = CIFilter(name: "CIQRCodeGenerator")
        filter?.setValue(Data("https://nordbahn.example/app".utf8), forKey: "inputMessage")
        guard let big = filter?.outputImage?.transformed(by: CGAffineTransform(scaleX: 20, y: 20)) else { return nil }
        return CIContext().createCGImage(big, from: big.extent)
    }

    @MainActor
    static func seedMailAdd(app: AppModel, router: Router) {
        guard mailAddSeed != nil else { return }
        let url = "http://127.0.0.1:1/"
        if !app.ready {
            app.settings.servers = [ModelServer(id: ModelServer.first, url: url, name: "Stand-in")]
            app.settings.out = false
        }
        app.states.set(url, list: ModelList(models: [ServerModel(id: "model-1", tools: true)], url: url))
        app.states.set(url, link: .ok)
        app.greeting = false
        router.settingsFocus = .mailAdd
        router.showSettings = true
    }

    /// Seeds an invented mail account with CalDAV calendars, a Proton link and a Timetable run whose result shows an event from it.
    @MainActor
    static func seedCalendars(app: AppModel, router: Router) {
        guard calendarSeed != nil else { return }
        let url = "http://127.0.0.1:1/"
        if !app.ready {
            app.settings.servers = [ModelServer(id: ModelServer.first, url: url, name: "Roundhouse")]
            app.settings.out = false
        }
        app.states.set(url, list: ModelList(models: [ServerModel(id: "model-1", tools: true)], url: url))
        app.states.set(url, link: .ok)
        app.greeting = false
        if let look = env["CABOOSE_SEED_THEME"]?.lowercased(), let l = Settings.Look(rawValue: look) { app.settings.look = l }
        for b in app.mail.all { app.mail.remove(b) }
        for l in app.proton.all { app.proton.remove(l.id) }
        let box = Mailbox("alex@example.com", Provider(name: "Fastmail", imap: "imap.example.com", smtp: "smtp.example.com"), user: "alex@example.com")
        if let id = try? app.mail.keep(box, "app-password") {
            app.mail.change(id) {
                $0.checked = .now
                if calendarSeed == "ask" { $0.calendarState = "ask"; $0.calendarAsk = "calendar.example.org"; return }
                if calendarSeed != "ask-stored" { $0.calendarYes = ["caldav.example.test"] }
                $0.caldavCalendars = [
                    RemoteCalendar(id: "work", name: "Work", href: "https://caldav.example.test/calendars/alex/work/", writable: true, account: "alex@example.com"),
                    RemoteCalendar(id: "family", name: "Family", href: "https://caldav.example.test/calendars/alex/family/", writable: false, account: "alex@example.com"),
                ]
                $0.calendarState = "found"; $0.calendarNote = ""
            }
        }
        if calendarSeed == "multi" {
            let sam = Mailbox("sam@example.com", Provider(name: "Fastmail", imap: "imap.example.com", smtp: "smtp.example.com"), user: "sam@example.com")
            if let id = try? app.mail.keep(sam, "app-password") {
                app.mail.change(id) {
                    $0.checked = .now; $0.calendarYes = ["caldav.example.test"]
                    $0.caldavCalendars = [
                        RemoteCalendar(id: "work", name: "Work", href: "https://caldav.example.test/calendars/sam/work/", writable: true, account: "sam@example.com"),
                    ]
                    $0.calendarState = "found"; $0.calendarNote = ""
                }
            }
            let jordan = Mailbox("jordan@gmail.com", Providers.gmail, user: "jordan@gmail.com")
            if let id = try? app.mail.keep(jordan, "app-password") {
                app.mail.change(id) {
                    $0.checked = .now; $0.calendarYes = ["caldav.example.test"]
                    $0.caldavCalendars = [
                        RemoteCalendar(id: "shared", name: "Shared", href: "https://caldav.example.test/calendars/jordan/shared/", writable: false, account: "jordan@gmail.com"),
                    ]
                    $0.calendarState = "found"; $0.calendarNote = ""
                }
            }
        }
        _ = try? app.proton.add(name: "Family", url: "https://calendar.proton.me/share/invented-link")
        let ctx = app.store.context
        let existing = (try? ctx.fetch(FetchDescriptor<Automation>())) ?? []
        if !existing.contains(where: { $0.name == "What is on today?" }) {
            let a = Automation(number: (existing.map(\.number).max() ?? 0) + 1)
            a.name = "What is on today?"
            a.prompt = "Tell me what is on my calendar today."
            a.kind = Repeat.daily.kind; a.hour = 7; a.minute = 30; a.tools = [CalendarRead.name]
            a.due = a.next(after: router.timetable.phone.now())
            ctx.insert(a)
            let r = AutomationRun(at: .now, .ok, "Mon 19 Oct 2026:\n- 09:00 to 09:30: Standup, at Room 2 [Work] {id: standup@example.test}")
            r.automation = a
            ctx.insert(r)
            try? ctx.save()
        }
    }

    static var selfHelpSeed: String? { env["CABOOSE_SEED_SELFHELP"].flatMap { $0.isEmpty ? nil : $0 } }
    static var slashSeed: String? { env["CABOOSE_SEED_SLASH"].flatMap { $0.isEmpty ? nil : $0 } }
    static var contactsSeed: String? { env["CABOOSE_SEED_CONTACTS"].flatMap { $0.isEmpty ? nil : $0 } }
    static var probeSeed: String? { env["CABOOSE_SEED_PROBE"].flatMap { $0.isEmpty ? nil : $0 } }
    static var probeBusy: Bool { env["CABOOSE_SEED_PROBE"] == "running" }
    static var cutStepSeed: Bool { env["CABOOSE_SEED_CUT_STEP"]?.isEmpty == false }
    static var runTimesSeed: String? { env["CABOOSE_SEED_RUN_TIMES"].flatMap { $0.isEmpty ? nil : $0 } }
    static var messagesSeed: String? { env["CABOOSE_SEED_MESSAGES"].flatMap { $0.isEmpty ? nil : $0 } }
    static var searchSeed: String? { env["CABOOSE_SEARCH_SEED"].flatMap { $0.isEmpty ? nil : $0 } }
    /// With `CABOOSE_MED_READ` naming a JSON file `{"page", "phone", "said"}`: **Add a medicine** reads its picture as if the server read `page`, the
    /// phone read `phone` and the model answered `said`. Nothing is sent anywhere.
    static let medRead: (page: String, phone: String, said: String)? = env["CABOOSE_MED_READ"].flatMap { path in
        guard let d = try? Data(contentsOf: URL(filePath: path)), let o = try? JSONSerialization.jsonObject(with: d) as? [String: Any],
              let page = o["page"] as? String, let phone = o["phone"] as? String, let said = o["said"] else { return nil }
        let raw = (try? JSONSerialization.data(withJSONObject: said)).flatMap { String(data: $0, encoding: .utf8) } ?? ""
        return (page, phone, raw)
    }
    static var pagesSeed: String? { env["CABOOSE_SEED_PAGES"].flatMap { $0.isEmpty ? nil : $0 } }
    static var partsSeed: String? { env["CABOOSE_SEED_PARTS"].flatMap { $0.isEmpty ? nil : $0 } }
    static var orderSeed: String? { env["CABOOSE_SEED_ORDER"].flatMap { $0.isEmpty ? nil : $0 } }
    static var billSeed: String? { env["CABOOSE_SEED_BILL"].flatMap { $0.isEmpty ? nil : $0 } }

    /// With `CABOOSE_SEED_BILL=folder`: a folder made from a scan of an invented payment reminder, as reading it leaves it without a model.
    /// With `changed`, a mail from the payee after the scan names another account, which the folder warns about.
    /// With `yours`: Your bills with five invented bills around today, one of each state, as the `one-of-each` case of bills.json.
    @MainActor
    static func seedBill(_ app: AppModel, router: Router) {
        if seedsBillsPage { return seedBillsPage(app, router: router) }
        if billSeed == "subscriptions" || billSeed == "subscriptions_turn" {
            seedYours(app, router: router, subs: true)
            if billSeed == "subscriptions_turn" { router.path = [.timetable] }
            return
        }
        if let billSeed, ["mail", "mail-slow", "mail-where", "statement", "statement-reading", "statement-empty", "statement-error", "start-mail", "start-mail-out"].contains(billSeed) { return seedMail(app, router: router, mode: billSeed) }
        if billSeed == "yours" || ["medical", "medical-mail", "medical-gap", "medical-card", "medical-card-closed"].contains(billSeed) || billSeed == "join" || billSeed == "bills-paid" { return seedYours(app, router: router, medical: billSeed?.hasPrefix("medical") == true, join: billSeed == "join", paid: billSeed == "bills-paid") }
        guard billSeed == "folder" || billSeed == "changed" else { return }
        // A UI test brings its own stand-in server, which Debug.connect sets once the app runs.
        if !app.ready, env["CABOOSE_SERVER_URL"] == nil { app.settings.servers = [ModelServer(url: "http://127.0.0.1:1", name: "Example AI")]; app.settings.out = false }
        app.greeting = false
        if let look = env["CABOOSE_SEED_THEME"]?.lowercased(), let l = Settings.Look(rawValue: look) { app.settings.look = l }
        let ctx = app.store.context, now = Date.now
        for old in app.store.everyFolder where [FolderBill.defaultName, "Abrechnungsstelle Nord GmbH"].contains(old.name) { ctx.delete(old) }
        let text = ["Abrechnungsstelle Nord GmbH", "Postfach 12 34, 20999 Hamburg", "Zahlungserinnerung", "Rechnung Nr. 2026-118804 vom 03.11.2026",
                    "Behandlung vom 14.10.2026, Praxis Dr. med. Erika Muster", "Rechnungsbetrag 187,40 EUR", "Mahngebühr 2,50 EUR", "Offener Betrag 189,90 EUR",
                    "Bitte überweisen Sie den offenen Betrag bis zum 30.12.2026.", "Zahlungsempfänger: Abrechnungsstelle Nord GmbH", "IBAN: DE89 3704 0044 0532 0130 00", "Verwendungszweck: 2026-118804"].joined(separator: "\n")
        let f = Folder(name: FolderBill.defaultName, at: now)
        f.state = .kept
        var paper = FolderPapers.added(.camera, "Scan", nil, now: now, text: text)
        paper.id = f.numbered(); paper.place = .inside; paper.read = true; paper.readAt = now
        f.mails = [paper]
        var number = FolderEntry(kind: .number, label: "case", words: "Invoice number", quote: "Rechnung Nr. 2026-118804 vom 03.11.2026", mail: paper.id, at: now)
        number.value = "2026-118804"
        f.entries = FolderBill.merge(paper, [number], FolderBill.read(text, today: Day(now, .current))).map { e in var e = e; e.id = f.numbered(); return e }
        if let payee = FolderBill.name(name: f.name, given: f.given, boxes: f.boxIds, f.mails, f.entries) { f.name = payee }
        f.settle()
        if billSeed == "changed" {
            let line = "Unsere Bankverbindung hat sich geändert, IBAN: DE02 1203 0000 0000 2020 51", later = now.addingTimeInterval(60)
            var mail = FolderMail()
            mail.id = f.numbered(); mail.box = 1; mail.uid = 1; mail.sender = "service@abrechnung-nord.example"; mail.name = "Abrechnungsstelle Nord GmbH"
            mail.subject = "Neue Bankverbindung"; mail.at = later; mail.text = "Sehr geehrte Damen und Herren,\n\(line)\nMit freundlichen Grüßen"; mail.place = .inside; mail.read = true
            // Its papers are fetched already, so the look on opening asks no mailbox the seed does not have.
            mail.readAt = later; mail.filed = later
            f.mails.append(mail)
            var account = FolderEntry(kind: .number, label: "account", words: "Account", quote: line, mail: mail.id, at: later)
            account.id = f.numbered(); account.value = "DE02 1203 0000 0000 2020 51"; account.doubt = .new
            f.entries.append(account)
        }
        f.said = Folder.none
        ctx.insert(f)
        try? ctx.save()
        router.path = [.folder(f.id)]
    }
    @MainActor
    private static func seedYours(_ app: AppModel, router: Router, medical: Bool = false, join: Bool = false, subs: Bool = false, paid: Bool = false) {
        if !app.ready, env["CABOOSE_SERVER_URL"] == nil { app.settings.servers = [ModelServer(url: "http://127.0.0.1:1", name: "Example AI")]; app.settings.out = false }
        app.greeting = false
        if let look = env["CABOOSE_SEED_THEME"]?.lowercased(), let l = Settings.Look(rawValue: look) { app.settings.look = l }
        let ctx = app.store.context, zone = TimeZone.current, today = Day(.now, zone)
        for old in app.store.everyFolder where old.isBills { ctx.delete(old) }
        try? ctx.save()
        let f = app.folders.work.startBills()
        if subs {
            struct SubSeed { let payee: String, amount: String, due: Day, reference: String, what: String, sender: String, sub: BillSubs.Data }
            func clause(_ v: String, _ q: String) -> BillSubs.Clause { BillSubs.Clause(value: v, quote: q) }
            let list: [SubSeed] = [
                SubSeed(payee: "StreamBox", amount: "12.99", due: today.plus(days: 15), reference: "SB-2041", what: "streaming", sender: "service@streambox.example",
                    sub: BillSubs.Data(provider: "StreamBox", what: "streaming", billing: BillSubs.month, start: clause("2026-03-01", "Beginn: 01.03.2026"),
                        term: clause("12 months", "Mindestlaufzeit: 12 Monate"), notice: clause("1 month", "Kündigungsfrist: 1 Monat"), renewal: clause("12 months", "Verlängerung: 12 Monate"),
                        cancelUrl: clause("https://streambox.example/cancel", "Kündigung unter https://streambox.example/cancel"))),
                SubSeed(payee: "Kraftraum Studio", amount: "29.00", due: today.plus(days: 20), reference: "M-2211", what: "gym", sender: "service@kraftraum.example",
                    sub: BillSubs.Data(provider: "Kraftraum Studio", what: "gym", billing: BillSubs.month, start: clause(today.plus(days: -300).iso, "Beginn"),
                        term: clause("12 months", "Mindestlaufzeit: 12 Monate"), notice: clause("1 month", "Kündigungsfrist: 1 Monat"), cancelBy: clause(today.plus(days: 14).iso, "Kündigen bis \(today.plus(days: 14).short)"))),
                SubSeed(payee: "Stromwerk Beispiel", amount: "84.00", due: today.plus(days: 25), reference: "KD 40021-7", what: "power", sender: "service@stromwerk.example",
                    sub: BillSubs.Data(provider: "Stromwerk Beispiel", what: "power", billing: BillSubs.month, term: clause("none", "Jederzeit kündbar"))),
                SubSeed(payee: "Funkwelle Mobil", amount: "44.99", due: today.plus(days: 30), reference: "RE 99812", what: "phone", sender: "service@funkwelle.example",
                    sub: BillSubs.Data(provider: "Funkwelle Mobil", what: "phone", billing: BillSubs.month)),
            ]
            if app.mail.find("sam@example.org") == nil {
                var box = Mailbox("sam@example.org", Provider(name: "Fastmail", imap: "imap.example.com", smtp: "smtp.example.com"), user: "sam@example.org")
                box.read = true; box.send = true
                _ = try? app.mail.keep(box, "pass")
            } else if let found = app.mail.find("sam@example.org") { app.mail.change(found.id) { $0.read = true; $0.send = true } }
            let others: [SubSeed] = [
                SubSeed(payee: "Malerbetrieb Lindner", amount: "1,250.00", due: today.plus(days: 1), reference: "AN-0412", what: "", sender: "", sub: BillSubs.Data()),
                SubSeed(payee: "Stadt Beispielstadt", amount: "25.00", due: today.plus(days: 2), reference: "VW-77120", what: "", sender: "", sub: BillSubs.Data()),
                SubSeed(payee: "Finanzamt Beispiel", amount: "310.00", due: today.plus(days: 3), reference: "ST-2026-04", what: "", sender: "", sub: BillSubs.Data()),
            ]
            let enc = JSONEncoder(); enc.outputFormatting = .sortedKeys
            var mails: [FolderMail] = [], entries: [FolderEntry] = []
            for s in list + others {
                let at = Moment(today.plus(days: -20), 540).date(zone)
                let words = [s.payee, "Rechnung", "Betrag \(s.amount) EUR", "Bitte zahlen Sie bis zum \(String(format: "%02d.%02d.%04d", s.due.day, s.due.month, s.due.year)).",
                             "IBAN: DE89 3704 0044 0532 0130 00", "Verwendungszweck: \(s.reference)"]
                let file = (Self.scan(words)).flatMap { try? FolderFiles.put(app.store, $0, "image/jpeg") }
                var paper = FolderPapers.added(.camera, BillWords.paper(s.payee), file, now: at, text: words.joined(separator: "\n"))
                paper.id = f.numbered(); paper.read = true; paper.readAt = at; paper.sender = s.sender
                mails.append(paper)
                let section = s.sub.billing.isEmpty ? (s.payee == "Malerbetrieb Lindner" ? "one_off" : s.payee == "Stadt Beispielstadt" ? "fines" : "taxes") : "subscriptions"
                let info = FolderBill.Info(payee: s.payee, amount: s.amount, currency: "EUR", due: s.due.iso, account: "DE89370400440532013000", reference: s.reference,
                                           section: section, how: s.sub.billing.isEmpty && s.payee == "Malerbetrieb Lindner" ? "unsure" : "model", sub: s.sub)
                var step = FolderEntry(kind: .step, label: FolderBill.pay, words: FolderBill.words(info), quote: words[2], mail: paper.id, at: at)
                step.id = f.numbered(); step.yours = true; step.due = info.due
                step.plan = (try? enc.encode(info)).map { String(decoding: $0, as: UTF8.self) }
                entries.append(step)
            }
            f.mails = mails; f.entries = entries
            // The folder's own reminders stay quiet for these screenshots, so no notice covers the page.
            var quiet = FolderTold(); quiet.off = true; f.told = quiet
            f.settle(zone)
            try? ctx.save()
            router.path = [.folder(f.id)]
            return
        }
        let at = Moment(today.plus(days: -25), 540).date(zone)
        typealias Visit = (creditor: String, doctor: String, treated: Day?)
        let none: Visit = ("", "", nil), muster: Visit = ("Praxis Dr. Muster", "Dr. med. Erika Muster", today.plus(days: -30))
        // With `medical`: one visit with a billing service and a lab, a visit of another doctor, and a medical bill with no visit, and Your health
        // holds the appointment of the first visit, so that its case links to it.
        let medicals: [(payee: String, amount: String, due: Day?, paid: Day?, reference: String, section: String, how: String, check: Bool, visit: Visit)] = [
            ("Abrechnungsstelle Nord GmbH", "189.90", today.plus(days: 11), nil, "2026-118804", "medical", "model", false, muster),
            ("Labor Beispiel", "31.00", today.plus(days: 9), nil, "L-5530", "medical", "model", false, (creditor: "", doctor: muster.doctor, treated: muster.treated)),
            ("Zahnarztpraxis Beispiel", billSeed == "medical-gap" ? "" : "64.20", today.plus(days: 2), nil, "Z-1180", "medical", "model", false, (creditor: "", doctor: "Dr. Jörg Käfer", treated: today.plus(days: -12))),
            ("Apotheke Beispiel", "12.80", today.plus(days: -3), nil, "A-0071", "medical", "model", false, none),
            ("Stromwerk Beispiel", "84.00", today.plus(days: 4), nil, "KD 40021-7", "subscriptions", "model", false, none),
        ]
        if medical {
            for old in app.store.everyFolder where old.isHealth { ctx.delete(old) }
            let h = app.folders.work.startHealth()
            h.entries.append(FolderEntry(id: h.numbered(), kind: .appointment, words: "Appointment at Praxis Dr. Muster", quote: "Appointment", mail: 0, at: at))
            h.entries[h.entries.count - 1].value = (muster.treated?.iso ?? "") + "T09:30"
        }
        // With `join`: a reminder that joined its invoice, one whose lines do not make its total, one to compare, a final notice and a collector's letter.
        struct Joined { var ago = 25, number = "", kind = "", collector = "", lines: [BillJoin.Line] = [], join = "", to = 0, rule = 0 }
        func fee(_ a: String, _ b: String, _ label: String = "fee") -> [BillJoin.Line] { [.init(label: "claim", amount: a), .init(label: label, amount: b)] }
        let jumps: [(Joined)] = [
            Joined(ago: 40, number: "2026-118"), Joined(ago: 5, number: "2026-118", kind: BillJoin.reminder, lines: fee("187.40 EUR", "2.50 EUR"), join: BillJoin.same, to: 0, rule: 1),
            Joined(ago: 38, number: "R-100"), Joined(ago: 4, number: "R-100", kind: BillJoin.reminder, lines: fee("84.00 EUR", "2.50 EUR"), join: BillJoin.same, to: 2, rule: 1),
            Joined(ago: 34), Joined(ago: 3, kind: BillJoin.reminder, lines: [.init(label: "fee", amount: "7.50 EUR")], join: BillJoin.ask, to: 4, rule: 4),
            Joined(ago: 55, number: "F-7731"), Joined(ago: 30, number: "F-7731", kind: BillJoin.reminder, lines: fee("44.99 EUR", "5.00 EUR"), join: BillJoin.same, to: 6, rule: 1),
            Joined(ago: 2, number: "F-7731", kind: BillJoin.finalNotice, lines: fee("49.99 EUR", "10.00 EUR", "costs"), join: BillJoin.same, to: 6, rule: 1),
            Joined(ago: 70, number: "K-90"), Joined(ago: 1, number: "K-90", kind: BillJoin.collector, collector: "Inkasso Beispiel GmbH", lines: fee("29.00 EUR", "17.60 EUR", "costs"), join: BillJoin.same, to: 9, rule: 1),
        ]
        let joins: [(payee: String, amount: String, due: Day?, paid: Day?, reference: String, section: String, how: String, check: Bool, visit: Visit)] = [
            ("Abrechnungsstelle Nord GmbH", "187.40", today.plus(days: -20), nil, "2026-118804", "medical", "model", false, ("Praxis Dr. Muster", "", nil)),
            ("Abrechnungsstelle Nord GmbH", "189.90", today.plus(days: 11), nil, "2026-118804", "", "", false, none),
            ("Stromwerk Beispiel", "84.00", today.plus(days: -18), nil, "KD 40021-7", "subscriptions", "model", false, none),
            ("Stromwerk Beispiel", "88.00", today.plus(days: 4), nil, "KD 40021-7", "", "", false, none),
            ("Malerbetrieb Lindner", "1,250.00", today.plus(days: -14), nil, "M-2210", "", "", false, none),
            ("Malerbetrieb Lindner", "1,257.50", today.plus(days: 9), nil, "M-2210", "", "", false, none),
            ("Funkwelle Mobil", "44.99", today.plus(days: -30), nil, "F-7731", "", "", false, none),
            ("Funkwelle Mobil", "49.99", today.plus(days: -9), nil, "F-7731", "", "", false, none),
            ("Funkwelle Mobil", "59.99", today.plus(days: 6), nil, "F-7731", "", "", false, none),
            ("Kraftraum Studio", "29.00", today.plus(days: -40), nil, "K-90", "", "", false, none),
            ("Inkasso Beispiel GmbH", "46.60", today.plus(days: 8), nil, "K-90", "", "", false, none),
        ]
        let seeded: [(payee: String, amount: String, due: Day?, paid: Day?, reference: String, section: String, how: String, check: Bool, visit: Visit)] = paid ? [
            ("Abrechnungsstelle Nord GmbH", "189.90", today.plus(days: 8), nil, "2026-118804", "medical", "model", false, muster),
            ("Telefon Beispiel GmbH", "19.99", nil, nil, "8812004", "one_off", "model", false, none),
            ("StreamBox", "12.99", nil, nil, "SB-2041", "one_off", "model", false, none),
            ("Kraftraum Studio", "29.00", nil, nil, "M-2211", "one_off", "model", false, none),
            ("Stadtwerke Beispiel", "", nil, nil, "SW-9001", "", "model", false, none),
        ] : join ? joins : medical ? medicals : [
            ("Abrechnungsstelle Nord GmbH", "189.90", today.plus(days: 11), nil, "2026-118804", "medical", "model", false, none),
            ("Stromwerk Beispiel", "84.00", today.plus(days: 2), nil, "KD 40021-7", "subscriptions", "model", false, none),
            ("Funkwelle Mobil", "44.99", today.plus(days: -4), nil, "RE 99812", "subscriptions", "model", false, none),
            ("Kraftraum Studio", "29.00", today.plus(days: -18), today.plus(days: -1), "M-2211", "subscriptions", "model", false, none),
            ("Malerbetrieb Lindner", "1,250.00", nil, nil, "AN-0412", "one_off", "unsure", false, none),
            ("Finanzamt Beispiel", "310.00", today.plus(days: 25), nil, "ST-2026-04", "taxes", "model", false, none),
            ("Stadt Beispielstadt", "25.00", today.plus(days: 6), nil, "VW-77120", "fines", "model", false, none),
            ("Labor Beispiel", "31.00", today.plus(days: 9), nil, "L-5530", "medical", "model", true, none),
        ]
        let encoder = JSONEncoder()
        encoder.outputFormatting = .sortedKeys
        // With `bills-paid`: the brief's example. A debit and receipts have no account, and carry the day they were taken or paid.
        let paperKind = paid ? ["", BillPaper.debit, BillPaper.receipt, BillPaper.receipt, BillPaper.other] : Array(repeating: "", count: seeded.count)
        let paperDay = paid ? ["", today.iso, today.plus(days: -1).iso, today.plus(days: -1).iso, ""] : Array(repeating: "", count: seeded.count)
        var mails: [FolderMail] = [], entries: [FolderEntry] = [], steps: [Int] = []
        for (n, s) in seeded.enumerated() {
            let j = join ? jumps[n] : Joined()
            let at = Moment(today.plus(days: -j.ago), 540).date(zone)
            let words = [s.payee, "Rechnung", "Betrag \(s.amount) EUR", s.due.map { String(format: "Bitte zahlen Sie bis zum %02d.%02d.%04d.", $0.day, $0.month, $0.year) },
                         "IBAN: DE89 3704 0044 0532 0130 00", "Verwendungszweck: \(s.reference)"].compactMap(\.self)
            // A camera scan, as on Android: a picture of the invented page, kept as the file of the paper.
            let file = (Self.scan(words)).flatMap { try? FolderFiles.put(app.store, $0, "image/jpeg") }
            let title = paperKind[n] == BillPaper.other ? "Statement from \(s.payee)" : BillWords.paper(s.payee)
            var paper = FolderPapers.added(.camera, title, file, now: at, text: words.joined(separator: "\n"))
            paper.id = f.numbered(); paper.read = true; paper.readAt = at
            mails.append(paper)
            let base = FolderBill.Info(payee: s.payee, amount: s.amount, currency: "EUR", due: s.due?.iso ?? "", account: paperKind[n] == BillPaper.debit || paperKind[n] == BillPaper.receipt || paperKind[n] == BillPaper.other ? "" : "DE89370400440532013000", reference: s.reference, section: s.section, how: s.how, check: s.check,
                                   creditor: s.visit.creditor, doctor: s.visit.doctor, treated: s.visit.treated?.iso ?? "",
                                   kind: j.kind, word: j.kind, number: j.number, collector: j.collector, lines: j.lines, join: j.join.isEmpty && !j.number.isEmpty ? BillJoin.new : j.join,
                                   paper: paperKind[n], paperWord: paperKind[n].capitalized, paid: paperDay[n])
            var info = base
            // A paper that joined or may belong to an earlier one names its step.
            if j.join == BillJoin.same { info.into = steps[j.to]; info.rule = j.rule } else if j.join == BillJoin.ask { info.ask = steps[j.to]; info.rule = j.rule }
            var step = FolderEntry(kind: .step, label: FolderBill.pay, words: FolderBill.words(info), quote: words.first { $0.hasPrefix("Bitte") } ?? words[2], mail: paper.id, at: at)
            step.id = f.numbered(); step.yours = true; step.due = info.due
            step.plan = (try? encoder.encode(info)).map { String(decoding: $0, as: UTF8.self) }
            entries.append(step); steps.append(step.id)
            if let paid = s.paid {
                let when = Moment(paid, 1080).date(zone)
                entries.append(FolderEntry(id: f.numbered(), kind: .event, label: FolderEntry.done, words: FolderState.did(step.words), quote: "Done", mail: 0, message: UUID(), at: when, fix: .mine, fixed: when))
            }
        }
        if billSeed == "medical-mail", let last = entries.last(where: { FolderBill.of($0)?.section == "medical" }), var info = FolderBill.of(last) {
            // A medical bill that came as a mail, in the list of mails.
            var mail = FolderMail(), step = last
            mail.id = f.numbered(); mail.box = 1; mail.uid = 1; mail.sender = "rechnung@praxis.example"; mail.name = "Radiologie Beispiel"; mail.subject = "Ihre Untersuchung"
            mail.at = .now.addingTimeInterval(-86_400); mail.text = "Guten Tag,\nhier ist die Rechnung zur Untersuchung vom Montag."; mail.place = .inside; mail.read = true; mail.readAt = .now; mail.filed = .now
            info.payee = "Radiologie Beispiel"; info.reference = "R-77"
            step.id = f.numbered(); step.mail = mail.id; step.at = mail.at; step.plan = (try? encoder.encode(info)).map { String(decoding: $0, as: UTF8.self) }
            mails.append(mail); entries.append(step)
            // A mail that may be a bill, in the conversation of the medical one.
            var maybe = mail
            maybe.id = f.numbered(); maybe.uid = 2; maybe.subject = "Re: Ihre Untersuchung"; maybe.at = .now.addingTimeInterval(-80_000); maybe.text = "Guten Tag, 58,00 EUR sind offen."; maybe.place = .waits
            mails.append(maybe)
        }
        f.mails = mails
        f.entries = entries
        f.settle(zone)
        try? ctx.save()
        router.path = [.folder(f.id)]
        if billSeed?.hasPrefix("medical-card") == true, let s = seeded.first(where: { $0.payee == "Zahnarztpraxis Beispiel" }), let paper = Self.scan([s.payee, "Rechnung"]) {
            // The card of a medical bill in a chat, as Pay in version 0.19.0 left it: it does not say that it is one.
            var b = Bill(payee: .init(s.payee, .compare), account: .init("DE89370400440532013000", .sum), amount: .init(s.amount, .compare), reference: .init(s.reference, .printed), due: .init(s.due?.iso, .printed))
            let cut = UIGraphicsImageRenderer(size: CGSize(width: 520, height: 60)).jpegData(withCompressionQuality: 0.9) { c in
                UIColor.white.setFill(); c.fill(CGRect(x: 0, y: 0, width: 520, height: 60)); (s.payee as NSString).draw(at: CGPoint(x: 16, y: 12), withAttributes: [.font: UIFont.systemFont(ofSize: 28)])
            }
            b.keep = .skipped; b.keepDone = true; b.original = try? app.store.keep(paper, as: "jpg"); b.payee.cut = try? app.store.keep(cut, as: "jpg")
            if billSeed == "medical-card-closed" { f.state = .closed }
            let chat = ChatModel(app)
            router.open(chat); _ = chat.put(b)
        }
    }
    /// Seeds slice 7 states (`mail`, `mail-slow`, `mail-where`, `statement`, `start-mail`) with invented data only.
    /// Mailboxes use `.example` domains and status lines use provider names, never email addresses.
    @MainActor
    private static func seedMail(_ app: AppModel, router: Router, mode: String) {
        if !app.ready, env["CABOOSE_SERVER_URL"] == nil { app.settings.servers = [ModelServer(url: "http://127.0.0.1:1", name: "Roundhouse")]; app.settings.out = false }
        app.greeting = false
        if let look = env["CABOOSE_SEED_THEME"]?.lowercased(), let l = Settings.Look(rawValue: look) { app.settings.look = l }
        for b in app.mail.all where b.address.hasSuffix(".example") { app.mail.remove(b) }
        var gBox = Mailbox("lena.hartwig@mail.example", Provider(name: "Gmail", imap: "imap.example.com", smtp: "smtp.example.com"), user: "lena.hartwig@mail.example")
        gBox.read = true; gBox.send = true
        _ = try? app.mail.keep(gBox, "invented")
        var pBox = Mailbox("lena@posteo.example", Provider(name: "Posteo", imap: "imap.example.com", smtp: "smtp.example.com"), user: "lena@posteo.example")
        pBox.read = true; pBox.send = true
        _ = try? app.mail.keep(pBox, "invented")
        let kept = app.mail.all.filter { $0.address.hasSuffix(".example") }
        let gId = kept.first { $0.address == "lena.hartwig@mail.example" }?.id ?? 0
        let pId = kept.first { $0.address == "lena@posteo.example" }?.id ?? 0

        let ctx = app.store.context, zone = TimeZone.current, today = Day(.now, zone)
        for old in app.store.everyFolder where old.isBills { ctx.delete(old) }
        FolderReadStatus.shared.clear()
        try? ctx.save()

        if mode == "start-mail" || mode == "start-mail-out" {
            if mode == "start-mail-out" { app.mail.change(gId) { $0.state = .failed(.signInAgain) } }
            app.folders.start = FolderStart(step: 2, boxes: mode == "start-mail-out" ? [pId] : [], months: 12, bills: true)
            router.path = [.newFolder]
            return
        }

        let f = app.folders.work.startBills(boxes: Set([gId, pId].filter { $0 != 0 }), since: BillMail.sinceDate(today: today).iso)
        f.checked = .now
        // Both mailboxes were looked through before, so the page is the one of every day.
        for b in [gId, pId] { let s = MailBoxSpan(f.id, b); s.uidValidity = 1; s.doneAt = .now; s.open = false; ctx.insert(s) }
        var told = f.told; told.billsAgain = true; told.kinds = FolderWork.kinds; told.billsDone = true; f.told = told
        if mode == "mail-slow" {
            let cursor = MailCursor(folderId: f.id, boxId: gId, cause: ReadCause.slow.rawValue, nextAt: Date.now.addingTimeInterval(30 * 60), failures: 1)
            ctx.insert(cursor)
            FolderReadStatus.shared.set(f.id, ReadStatus(state: .someFailing, cause: .slow, name: "Gmail", time: "18:40", others: "Posteo is read."))
        } else {
            FolderReadStatus.shared.set(f.id, ReadStatus(state: .allWell, time: "18:42"))
        }

        func fmt(_ d: Day) -> String { String(format: "%02d.%02d.%04d", d.day, d.month, d.year) }
        func encode(_ info: FolderBill.Info) -> String? {
            let e = JSONEncoder(); e.outputFormatting = .sortedKeys
            return (try? e.encode(info)).map { String(decoding: $0, as: UTF8.self) }
        }
        let iban = "DE89370400440532013000"
        var mails: [FolderMail] = [], entries: [FolderEntry] = []

        // Case 1: Stromwerk Beispiel paid via creditor confirmation mail.
        let inv1At = Moment(today.plus(days: -18), 540).date(zone)
        let inv1Mail = FolderMail(id: f.numbered(), box: gId, uid: 101, messageId: "<inv-100@stromwerk.example>", sender: "billing@stromwerk.example", name: "Stromwerk Beispiel", subject: "Invoice R-100", at: inv1At, text: "Stromwerk Beispiel\nInvoice R-100\nAmount 84.00 EUR\nDue \(fmt(today.plus(days: -2)))\nIBAN: DE89 3704 0044 0532 0130 00", place: .inside, read: true, readAt: inv1At, filed: inv1At)
        mails.append(inv1Mail)
        let info1 = FolderBill.Info(payee: "Stromwerk Beispiel", amount: "84.00", currency: "EUR", due: today.plus(days: -2).iso, account: iban, reference: "R-100", section: "subscriptions", how: "model", number: "R-100", join: BillJoin.new)
        var step1 = FolderEntry(id: f.numbered(), kind: .step, label: FolderBill.pay, words: FolderBill.words(info1), quote: "Invoice R-100", mail: inv1Mail.id, at: inv1At)
        step1.yours = true; step1.due = info1.due; step1.plan = encode(info1)
        entries.append(step1)
        let rcptDay = today.plus(days: -3)
        let rcptAt = Moment(rcptDay, 14 * 60 + 15).date(zone)
        let rcptMail = FolderMail(id: f.numbered(), box: gId, uid: 102, messageId: "<rcpt-100@stromwerk.example>", sender: "billing@stromwerk.example", name: "Stromwerk Beispiel", subject: "Payment received", at: rcptAt, text: "Thank you for your payment of 84.00 EUR received on \(fmt(rcptDay)) for invoice R-100.", place: .inside, read: true, readAt: rcptAt, filed: rcptAt)
        mails.append(rcptMail)
        var done1 = FolderEntry(id: f.numbered(), kind: .event, label: FolderEntry.done, words: FolderState.did(step1.words), quote: "Payment received", mail: rcptMail.id, at: rcptAt)
        done1.plan = BillMail.writePaid(BillMail.PaidProof(how: BillMail.howMail, who: "Stromwerk Beispiel", day: rcptDay.iso, mail: rcptMail.id))
        entries.append(done1)

        // Case 2: Funkwelle Mobil paid via shared bank statement.
        let inv2At = Moment(today.plus(days: -16), 540).date(zone)
        let inv2Mail = FolderMail(id: f.numbered(), box: pId, uid: 201, messageId: "<inv-99812@funkwelle.example>", sender: "rechnung@funkwelle.example", name: "Funkwelle Mobil", subject: "Invoice RE 99812", at: inv2At, text: "Funkwelle Mobil\nInvoice RE 99812\nAmount 44.99 EUR\nDue \(fmt(today.plus(days: -1)))\nIBAN: DE71 1102 2033 0123 4567 89", place: .inside, read: true, readAt: inv2At, filed: inv2At)
        mails.append(inv2Mail)
        let info2 = FolderBill.Info(payee: "Funkwelle Mobil", amount: "44.99", currency: "EUR", due: today.plus(days: -1).iso, account: "DE71110220330123456789", reference: "RE 99812", section: "subscriptions", how: "model", number: "RE 99812", join: BillJoin.new)
        var step2 = FolderEntry(id: f.numbered(), kind: .step, label: FolderBill.pay, words: FolderBill.words(info2), quote: "Invoice RE 99812", mail: inv2Mail.id, at: inv2At)
        step2.yours = true; step2.due = info2.due; step2.plan = encode(info2)
        entries.append(step2)
        let stDay = today.plus(days: -4)
        let stAt = Moment(stDay, 720).date(zone)
        var done2 = FolderEntry(id: f.numbered(), kind: .event, label: FolderEntry.done, words: FolderState.did(step2.words), quote: "SEPA Funkwelle Mobil RE 99812 44.99 EUR", mail: 0, message: UUID(), at: stAt, fix: .mine, fixed: stAt)
        done2.plan = BillMail.writePaid(BillMail.PaidProof(how: BillMail.howStatement, day: stDay.iso))
        entries.append(done2)

        // Case 3: Reminder after Paid (for "I paid, write to them" and "Not paid after all").
        let inv3At = Moment(today.plus(days: -30), 540).date(zone)
        let inv3Mail = FolderMail(id: f.numbered(), box: gId, uid: 301, messageId: "<inv-118@nord.example>", sender: "service@abrechnung-nord.example", name: "Abrechnungsstelle Nord GmbH", subject: "Invoice 2026-118804", at: inv3At, text: "Abrechnungsstelle Nord GmbH\nInvoice 2026-118804\nAmount 187.40 EUR\nIBAN: DE89 3704 0044 0532 0130 00", place: .inside, read: true, readAt: inv3At, filed: inv3At)
        mails.append(inv3Mail)
        let info3 = FolderBill.Info(payee: "Abrechnungsstelle Nord GmbH", amount: "187.40", currency: "EUR", due: today.plus(days: -10).iso, account: iban, reference: "2026-118804", section: "medical", how: "model", creditor: "Praxis Dr. Muster", number: "2026-118804", join: BillJoin.new)
        var step3 = FolderEntry(id: f.numbered(), kind: .step, label: FolderBill.pay, words: FolderBill.words(info3), quote: "Invoice 2026-118804", mail: inv3Mail.id, at: inv3At)
        step3.yours = true; step3.due = info3.due; step3.plan = encode(info3)
        entries.append(step3)
        let paid3Day = today.plus(days: -6)
        let paid3At = Moment(paid3Day, 1080).date(zone)
        var done3 = FolderEntry(id: f.numbered(), kind: .event, label: FolderEntry.done, words: FolderState.did(step3.words), quote: "Done", mail: 0, message: UUID(), at: paid3At, fix: .mine, fixed: paid3At)
        done3.plan = BillMail.writePaid(BillMail.PaidProof(how: BillMail.howYou, day: paid3Day.iso))
        entries.append(done3)
        let rem3At = Moment(today.plus(days: -1), 600).date(zone)
        let rem3Mail = FolderMail(id: f.numbered(), box: gId, uid: 302, messageId: "<rem-118@nord.example>", sender: "service@abrechnung-nord.example", name: "Abrechnungsstelle Nord GmbH", subject: "Payment reminder 2026-118804", at: rem3At, text: "Zahlungserinnerung\nInvoice 2026-118804\n187.40 + 2.50 = 189.90 EUR\nDue \(fmt(today.plus(days: 11)))", place: .inside, read: true, readAt: rem3At, filed: rem3At)
        mails.append(rem3Mail)
        let info3r = FolderBill.Info(payee: "Abrechnungsstelle Nord GmbH", amount: "189.90", currency: "EUR", due: today.plus(days: 11).iso, account: iban, reference: "2026-118804", section: "medical", how: "model", creditor: "Praxis Dr. Muster", kind: BillJoin.reminder, word: "Zahlungserinnerung", number: "2026-118804", lines: [.init(label: "claim", amount: "187.40 EUR"), .init(label: "fee", amount: "2.50 EUR")], join: BillJoin.same, into: step3.id, rule: 1)
        var step3r = FolderEntry(id: f.numbered(), kind: .step, label: FolderBill.pay, words: FolderBill.words(info3r), quote: "Payment reminder", mail: rem3Mail.id, at: rem3At)
        step3r.yours = true; step3r.due = info3r.due; step3r.plan = encode(info3r)
        entries.append(step3r)

        // Case 4: Open bill ready to match on statement sheet.
        let inv4At = Moment(today.plus(days: -8), 540).date(zone)
        let inv4Mail = FolderMail(id: f.numbered(), box: pId, uid: 401, messageId: "<inv-2211@kraftraum.example>", sender: "info@kraftraum.example", name: "Kraftraum Studio", subject: "Invoice M-2211", at: inv4At, text: "Kraftraum Studio\nInvoice M-2211\nAmount 29.00 EUR\nDue \(fmt(today.plus(days: 5)))", place: .inside, read: true, readAt: inv4At, filed: inv4At)
        mails.append(inv4Mail)
        let info4 = FolderBill.Info(payee: "Kraftraum Studio", amount: "29.00", currency: "EUR", due: today.plus(days: 5).iso, account: iban, reference: "M-2211", section: "subscriptions", how: "model", number: "M-2211", join: BillJoin.new)
        var step4 = FolderEntry(id: f.numbered(), kind: .step, label: FolderBill.pay, words: FolderBill.words(info4), quote: "Invoice M-2211", mail: inv4Mail.id, at: inv4At)
        step4.yours = true; step4.due = info4.due; step4.plan = encode(info4)
        entries.append(step4)

        f.mails = mails
        f.entries = entries
        f.settle(zone)
        try? ctx.save()

        if mode == "mail-where" { app.folders.openWhere = f.id }
        if mode == "statement" {
            let dayText = today.plus(days: -2).iso
            let cases = BillCases.of(FolderState(f.mails, f.entries, zone: zone), zone: zone, today: today)
            let kCase = cases.first { $0.name.contains("Kraftraum") }
            let pCase = cases.first { $0.name.contains("Muster") }
            let matches: [BillStatement.Match] = [
                kCase.map { BillStatement.Match(caseId: $0.id, caseName: $0.name, amount: "29.00 EUR", day: dayText, reference: "M-2211", quote: "SEPA Kraftraum Studio M-2211 29.00 EUR") },
                pCase.map { BillStatement.Match(caseId: $0.id, caseName: $0.name, amount: "189.90 EUR", day: dayText, reference: "2026-118804", quote: "SEPA Abrechnungsstelle Nord 2026-118804 189.90 EUR") },
            ].compactMap(\.self)
            app.folders.openStatement = (f.id, .ready(matches))
        }
        if mode == "statement-reading" { app.folders.openStatement = (f.id, .reading) }
        if mode == "statement-empty" { app.folders.openStatement = (f.id, .ready([])) }
        if mode == "statement-error" { app.folders.openStatement = (f.id, .serverError) }
        router.path = [.folder(f.id)]
    }
    /// A page of invented words as a camera takes it, for a seeded scan.
    private static func scan(_ lines: [String]) -> Data? {
        let box = CGRect(x: 0, y: 0, width: 620, height: 877), format = UIGraphicsImageRendererFormat()
        // Large enough to be seen on the small picture of the paper.
        format.scale = 1
        return UIGraphicsImageRenderer(size: box.size, format: format).jpegData(withCompressionQuality: 0.8) { c in
            UIColor(white: 0.96, alpha: 1).setFill(); c.fill(box)
            for (i, l) in lines.enumerated() {
                (l as NSString).draw(in: CGRect(x: 40, y: 50 + i * 120, width: 540, height: 110), withAttributes: [.font: UIFont.boldSystemFont(ofSize: i == 0 ? 52 : 38), .foregroundColor: UIColor.black])
            }
        }
    }
    static var browserSeed: String? { env["CABOOSE_SEED_BROWSER"].flatMap { $0.isEmpty ? nil : $0 } }

    /// Seeds invented web search states for screenshots (`CABOOSE_SEARCH_SEED=free|key|service|source|none`).
    @MainActor
    static func seedSearch(_ app: AppModel, router: Router) {
        guard let mode = searchSeed else { return }
        let url = "http://127.0.0.1:1/"
        app.settings.servers = [ModelServer(id: ModelServer.first, url: url, name: "Roundhouse")]
        app.settings.out = false; app.greeting = false
        if let look = env["CABOOSE_SEED_THEME"]?.lowercased(), let l = Settings.Look(rawValue: look) { app.settings.look = l }
        for k in SearchKind.allCases where k != .builtIn { app.removeSearch(k) }
        app.settings.searchOff = []; app.settings.searchFreeFallback = true; app.settings.searchRests = [:]; app.settings.searchLast = [:]
        app.searchProblem = nil; app.lastSearchTrace = nil; app.searchStartDetail = nil
        let now = Date.now, until = Date(timeIntervalSince1970: (floor(now.timeIntervalSince1970 / 60) + 20) * 60)
        let clock: (Date) -> String = { let f = DateFormatter(); f.dateFormat = "HH:mm"; return f.string(from: $0) }
        switch mode {
        case "key":
            try? app.useSearch(SearchProvider(.brave, url: "", key: "invented-brave-key"))
            app.settings.searchRests = [SearchKind.tavily.id: SearchRest(until: until, reason: "too_many")]
            app.settings.searchLast = [SearchKind.brave.id: now.addingTimeInterval(-120), SearchKind.parallel.id: now.addingTimeInterval(-120)]
            app.recordSearch(.ok)
            router.settingsFocus = .search; router.showSettings = true
        case "free":
            app.settings.searchRests = [SearchKind.tavily.id: SearchRest(until: until, reason: "too_many")]
            app.settings.searchLast = [SearchKind.parallel.id: now.addingTimeInterval(-120)]
            app.recordSearch(.ok)
            router.settingsFocus = .search; router.showSettings = true
        case "service":
            app.searchStartDetail = SearchKind(rawValue: env["CABOOSE_SEARCH_DETAIL"] ?? "brave") ?? .brave
            router.settingsFocus = .search; router.showSettings = true
        case "kagi_before":
            app.kagi.seed(nil, state: .idle)
            KagiAuth.spike.reset()
            app.searchStartDetail = .kagi
            app.kagiStartSpike = false
            router.settingsFocus = .search; router.showSettings = true
        case "kagi_signed_in":
            let sess = KagiSession(
                mcpURL: KagiAuth.defaultMcpURL,
                resource: KagiAuth.defaultMcpURL,
                issuer: KagiAuth.defaultIssuer,
                tokenEndpoint: "\(KagiAuth.defaultIssuer)/oauth/v2/token",
                accessToken: "seeded-token",
                refreshToken: "seeded-refresh",
                expiresAt: Date.now.addingTimeInterval(3600)
            )
            app.kagi.seed(sess, state: .signedIn)
            app.settings.searchBy = SearchKind.kagi.id
            app.settings.searchFreeFallback = true
            app.settings.searchLast = [SearchKind.kagi.id: now.addingTimeInterval(-120)]
            app.recordSearch(.ok)
            app.searchStartDetail = .kagi
            app.kagiStartSpike = false
            router.settingsFocus = .search; router.showSettings = true
        case "kagi_family":
            app.kagi.seed(nil, state: .familyMember)
            app.searchStartDetail = .kagi
            app.kagiStartSpike = false
            router.settingsFocus = .search; router.showSettings = true
        case "kagi_spike":
            let sess = KagiSession(
                mcpURL: KagiAuth.defaultMcpURL,
                resource: KagiAuth.defaultMcpURL,
                issuer: KagiAuth.defaultIssuer,
                tokenEndpoint: "\(KagiAuth.defaultIssuer)/oauth/v2/token",
                accessToken: "seeded-token",
                refreshToken: "seeded-refresh",
                expiresAt: Date.now.addingTimeInterval(3600)
            )
            app.kagi.seed(sess, state: .idle)
            app.settings.searchBy = SearchKind.kagi.id
            KagiAuth.spike.seed([
                KagiSpikeRow(id: KagiSpikeID.loopback, title: "Loopback redirect completes after sign-in", fallback: "Fallback: device code at account.kagi.com/device", state: .passed, httpStatus: 200, note: "loopback_ok"),
                KagiSpikeRow(id: KagiSpikeID.restToken, title: "OAuth token on kagi.com/api/v1/search", fallback: "Fallback: search through kagi_search_fetch on MCP", state: .fallback, httpStatus: 401, note: "mcp_only"),
                KagiSpikeRow(id: KagiSpikeID.mcpSearch, title: "MCP search answer and billing fields", fallback: "Fallback: show about 1.2 cents and plan count", state: .passed, httpStatus: 200, note: "hits=6"),
                KagiSpikeRow(id: KagiSpikeID.errorShape, title: "Family/Team or no-card response shape", fallback: "Fallback: words covering both cases", state: .pending),
                KagiSpikeRow(id: KagiSpikeID.refusedKeyInit, title: "Refused key at MCP initialize vs tools/list", fallback: "Fallback: one billed search check", state: .passed, httpStatus: 401, note: "refused_at_initialize"),
            ])
            app.searchStartDetail = .kagi
            app.kagiStartSpike = true
            router.settingsFocus = .search; router.showSettings = true
        case "none":
            for k in SearchTable.freeOrder { app.settings.searchRests[k.id] = SearchRest(until: until, reason: "too_many") }
            app.searchProblem = SearchProblem(title: "No web search answers right now", words: "Parallel, Tavily, Firecrawl, Exa and DuckDuckGo took too many searches and rest until \(clock(until)). Wikipedia had nothing on it. Pages can still be opened by their address.", action: "Try again now", why: "all_resting")
            app.recordSearch(.failed)
            router.settingsFocus = .search; router.showSettings = true
        case "source":
            app.settings.searchLast = [SearchKind.parallel.id: now.addingTimeInterval(-120)]
            app.recordSearch(.ok)
            let ctx = app.store.context
            let chat = Chat(title: "Ferry to Example Island", system: "")
            ctx.insert(chat)
            let q = Entry(order: 0, role: .user, text: "When does the ferry leave on Sunday?")
            ctx.insert(q); q.chat = chat
            let a = Entry(order: 1, role: .assistant, text: "On Sundays the ferry leaves at 9:15 and 16:40 from the north pier. Tickets are sold on board.")
            a.steps = [Step(id: "seed-search-step", tool: "web_search", arguments: #"{"query":"ferry Sunday timetable"}"#, state: .done, result: "1. Winter timetable", seconds: 0.42,
                            sources: [
                                SearchSource(title: "Winter timetable", url: "https://ferry.example.com/times", date: "2026-12-02", service: "Parallel"),
                                SearchSource(title: "Getting to the island", url: "https://visit.example.org/travel", date: "", service: "Parallel"),
                                SearchSource(title: "Sunday service changes", url: "https://news.example.net/sunday", date: "2026-11-28", service: "Parallel"),
                            ])]
            ctx.insert(a); a.chat = chat
            try? ctx.save()
            router.open(router.model(chat))
        default: break
        }
    }

    /// Seeds a chat with a requested draft card (`CABOOSE_SEED_MESSAGES=draft`) for screenshots.
    @MainActor
    static func seedMessages(_ app: AppModel, router: Router) {
        guard let mode = messagesSeed else { return }
        let url = "http://127.0.0.1:1/"
        app.settings.servers = [ModelServer(id: ModelServer.first, url: url, name: "Roundhouse")]
        app.settings.out = false
        app.greeting = false
        if let look = env["CABOOSE_SEED_THEME"]?.lowercased(), let l = Settings.Look(rawValue: look) { app.settings.look = l }
        let ctx = app.store.context
        for c in (try? ctx.fetch(FetchDescriptor<Chat>())) ?? [] { ctx.delete(c) }
        if mode == "draft" {
            let chat = Chat(title: "Reply to Sam", system: "")
            ctx.insert(chat)
            let asked = Entry(order: 0, role: .user, text: "Draft a reply to Sam saying 8 not 7.")
            ctx.insert(asked); asked.chat = chat
            let note = MessageDraftNote(draftId: "seed-dr", contactId: "sam", name: "Sam", app: .whatsApp, convId: "w1", group: false, draft: "Let's say 8 instead of 7. See you Friday!", at: Int64(Date.now.timeIntervalSince1970 * 1000))
            let card = Entry(order: 1, role: .system, kind: .messageDraft, text: note.encode())
            ctx.insert(card); card.chat = chat
            try? ctx.save()
            router.open(router.model(chat))
        }
    }


    /// Seeds the Did not run row after two same-sign trips (`CABOOSE_SEED_SLASH=row`).
    @MainActor
    static func seedSlash(_ app: AppModel, router: Router) {
        guard let mode = slashSeed, mode == "row" else { return }
        app.settings.servers = [ModelServer(id: ModelServer.first, url: "http://127.0.0.1:1/", name: "Roundhouse")]
        app.settings.out = false
        app.greeting = false
        if let look = env["CABOOSE_SEED_THEME"]?.lowercased(), let l = Settings.Look(rawValue: look) { app.settings.look = l }
        let ctx = app.store.context
        for c in (try? ctx.fetch(FetchDescriptor<Chat>())) ?? [] { ctx.delete(c) }
        let chat = Chat(title: "Tea kettle", system: "")
        ctx.insert(chat)
        func entry(_ i: Int, _ role: Turn.Role, _ kind: Entry.Kind = .text, _ text: String, asked: String? = nil) {
            let e = Entry(order: i, role: role, kind: kind, text: text)
            e.asked = asked
            ctx.insert(e)
            e.chat = chat
        }
        entry(0, .user, .text, "Where is the kettle?")
        entry(1, .system, .fault, SameSign.words, asked: "auto")
        try? ctx.save()
        let model = router.model(chat)
        router.open(model)
    }

    /// Seeds the state card (a fault and all well), an app_change gate, or a read_out gate naming two tools for screenshots (`CABOOSE_SEED_SELFHELP`).
    @MainActor
    static func seedSelfHelp(_ app: AppModel, router: Router) {
        guard let mode = selfHelpSeed else { return }
        let url = "http://127.0.0.1:1/"
        app.settings.servers = [ModelServer(id: ModelServer.first, url: url, name: "Roundhouse")]
        app.settings.out = false
        app.greeting = false
        if let look = env["CABOOSE_SEED_THEME"]?.lowercased(), let l = Settings.Look(rawValue: look) { app.settings.look = l }
        let ctx = app.store.context
        for c in (try? ctx.fetch(FetchDescriptor<Chat>())) ?? [] { ctx.delete(c) }
        let title = mode == "change" || mode == "undo" ? "Use built-in search" : mode == "always" ? "Read the harbour page" : "Web search"
        let chat = Chat(title: title, system: "")
        ctx.insert(chat)
        func entry(_ i: Int, _ role: Turn.Role, _ kind: Entry.Kind = .text, _ text: String) {
            let e = Entry(order: i, role: role, kind: kind, text: text); ctx.insert(e); e.chat = chat
        }
        switch mode {
        case "fault":
            entry(0, .user, .text, "Why does search not work?")
            entry(1, .assistant, .text, "Kagi says your account has no credit left, so since 09:12 the built-in search has answered instead. Add credit on the Kagi website, or use the built-in search for now.")
            entry(2, .system, .selfHelp, SelfHelp.encodeState(faultState()))
        case "well":
            entry(0, .user, .text, "Which search does Caboose use?")
            entry(1, .assistant, .text, "Kagi answers your web searches. The last search answered at 09:40.")
            entry(2, .system, .selfHelp, SelfHelp.encodeState(wellState()))
        case "change":
            break
        case "undo":
            entry(0, .user, .text, "Yes, switch it back for now")
            let said = Entry(order: 1, role: .assistant, kind: .text, text: "The built-in search answers now.")
            said.steps = [Step(id: "seed-change-done", tool: SelfHelp.changeName, arguments: "{\"action\":\"use_builtin_search\"}", state: .done, result: "Built-in search in use. Kagi and its key stay saved.", seconds: 0.12, decision: .once, undo: SelfHelp.encodeUndo(SelfHelpUndo(action: "use_builtin_search", old: "kagi")))]
            ctx.insert(said); said.chat = chat
        case "always":
            entry(0, .user, .text, "Read me https://example.org/harbour")
        default: break
        }
        try? ctx.save()
        let model = router.model(chat)
        router.open(model)
        if mode == "change" { model.seedApproval("Use the built-in search instead of Kagi?\nEvery web search, in chats, runs and research. Kagi and its key stay saved.") }
        if mode == "always" { model.seedApproval("Read the harbour page aloud?\nThe ferry timetable at example.org, read out in full.", tool: ReadOut.name, saves: [ReadOut.name, "web_fetch"]) }
    }

    private nonisolated static func faultState() -> SelfHelpState {
        SelfHelpState(part: "search", title: "Web search", subject: "Kagi", status: "Not working", tone: "red",
                      why: "No credit left on your Kagi account since 09:12. The built-in search answered instead, 4 times.",
                      rows: ["Chosen: Kagi. Key: saved on this phone."],
                      lastFault: "today 09:12, Kagi could not be used: there is no credit left. The built-in search answered instead, 4 times since.",
                      fixes: [FixOpt(action: "use_builtin_search", label: "Use the built-in search", asks: true)], screen: "search", screenTitle: "Web search",
                      extraScreen: "Credit is added on the Kagi website.")
    }
    private nonisolated static func wellState() -> SelfHelpState {
        SelfHelpState(part: "search", title: "Web search", subject: "Kagi", status: "Working", tone: "green", why: "Last search 09:40.",
                      rows: ["Chosen: Kagi. Key: saved on this phone.", "Last search: today 09:40, it answered."], screen: "search", screenTitle: "Web search")
    }

    /// Seeds invented contacts tool states for screenshots (`CABOOSE_SEED_CONTACTS=ask|answer|refused`).
    @MainActor
    static func seedContacts(_ app: AppModel, router: Router) {
        guard let mode = contactsSeed else { return }
        let url = mode == "picture" ? env["CABOOSE_SERVER_URL"] ?? "http://127.0.0.1:1/" : "http://127.0.0.1:1/"
        app.settings.servers = [ModelServer(id: ModelServer.first, url: url, name: "Roundhouse")]
        app.settings.out = false
        app.greeting = false
        if let look = env["CABOOSE_SEED_THEME"]?.lowercased(), let l = Settings.Look(rawValue: look) { app.settings.look = l }
        let ctx = app.store.context
        for c in (try? ctx.fetch(FetchDescriptor<Chat>())) ?? [] { ctx.delete(c) }
        let chat = Chat(title: "Mom's birthday", system: "")
        ctx.insert(chat)
        func entry(_ i: Int, _ role: Turn.Role, _ text: String, steps: [Step] = []) {
            let e = Entry(order: i, role: role, kind: .text, text: text)
            if !steps.isEmpty { e.steps = steps }
            ctx.insert(e); e.chat = chat
        }
        switch mode {
        case "answer":
            entry(0, .user, "When is mom's birthday?")
            let result = "Found 1 contact for \"mom\":\n- Clara Lind (nickname: Mom)\n  Relations: mother\n  Birthday: 12 April 1962\n  Phone: +49 170 5550101 (mobile)\n\(ContactsRead.dataNote)"
            let step = Step(id: "seed-contacts-1", tool: ContactsRead.name, arguments: #"{"query":"mom"}"#, state: .done, result: result, seconds: 0.14)
            entry(1, .assistant, "Your mom's birthday is 12 April 1962.", steps: [step])
        case "picture":
            chat.title = "Garden camera"; app.states.set(url, link: .ok)
            entry(0, .user, "Show me what the garden camera sees")
            let step = Step(id: "seed-garden-1", tool: "garden__snap", arguments: "{}", state: .done, result: "Taken at the gate.", seconds: 0.8)
            let format = UIGraphicsImageRendererFormat(); format.scale = 1
            let jpeg = UIGraphicsImageRenderer(size: CGSize(width: 720, height: 540), format: format).jpegData(withCompressionQuality: 0.9) { c in
                UIColor(red: 0.45, green: 0.62, blue: 0.82, alpha: 1).setFill(); c.fill(CGRect(x: 0, y: 0, width: 720, height: 540))
                UIColor(red: 0.30, green: 0.55, blue: 0.28, alpha: 1).setFill(); c.fill(CGRect(x: 0, y: 330, width: 720, height: 210))
            }
            let pic = Entry(order: 1, role: .assistant, kind: .picture, text: "", file: try? app.store.keep(jpeg, as: "jpg"))
            pic.made = ServicePicture.made("image/jpeg"); ctx.insert(pic); pic.chat = chat
            entry(2, .assistant, "The garden camera sent this picture. The gate is closed.", steps: [step])
        case "refused":
            entry(0, .user, "Can you check my contacts for mom's birthday?")
            let step = Step(id: "seed-contacts-2", tool: ContactsRead.name, arguments: #"{"query":"mom"}"#, state: .failed, result: ContactsRead.missing, seconds: 0.05, settings: true)
            entry(1, .assistant, "I could not check your contacts because access is off.", steps: [step])
        default:
            entry(0, .user, "When is mom's birthday?")
        }
        try? ctx.save()
        let model = router.model(chat)
        router.open(model)
        if mode == "ask" { ContactsConsent.shared.showForDebug() }
    }

    /// Seeds invented page-reading states for screenshots (`CABOOSE_SEED_PAGES=readout|chart|novision|library|again`).
    @MainActor
    static func seedPages(_ app: AppModel, router: Router) {
        guard let mode = pagesSeed else { return }
        let base = mode == "again" ? env["CABOOSE_SERVER_URL"].flatMap { $0.isEmpty ? nil : $0 } : nil
        if let base {
            app.states.set(base, link: .ok)
        } else {
            app.settings.servers = [ModelServer(id: ModelServer.first, url: "", name: "Roundhouse")]
            app.states.set("", link: .ok)
        }
        app.settings.out = false; app.greeting = false
        if let look = env["CABOOSE_SEED_THEME"]?.lowercased(), let l = Settings.Look(rawValue: look) { app.settings.look = l }
        let ctx = app.store.context
        let now = Date.now
        let title = mode == "novision" ? "Solar in 2026" : mode == "again" ? "Harbour news" : "Lumen 3 news"
        let chat = Chat(title: title, system: "")
        ctx.insert(chat)
        var n = 0
        func add(_ role: Turn.Role, _ kind: Entry.Kind = .text, _ text: String) -> Entry {
            let e = Entry(order: n, role: role, kind: kind, text: text); n += 1; ctx.insert(e); e.chat = chat; e.created = now.addingTimeInterval(Double(-60 + n * 10)); return e
        }
        if mode == "readout" {
            _ = add(.user, .text, "Read this to me example.com/blog/lumen-3")
            _ = add(.assistant, .text, "Playing it now.")
            let e = add(.assistant, .audio, "")
            try? FileManager.default.createDirectory(at: AudioFiles.saved, withIntermediateDirectories: true)
            let name = "seed_pages_readout.wav"
            try? Wave.wav(Data(count: 8_000 * 2 * 100), rate: 8_000).write(to: AudioFiles.saved.appending(path: name))
            var note = AudioNote(title: "Lumen 3 is here", source: "https://example.com/blog/lumen-3", pictures: "2 charts described by your server")
            note.file = name; note.seconds = 100
            e.audio = note
        } else if mode == "again" {
            let pageUrl = (base ?? "https://example.org").trimmingCharacters(in: CharacterSet(charactersIn: "/")) + "/harbour"
            _ = add(.user, .text, "Read me \(pageUrl)")
            let e = add(.assistant, .audio, "")
            e.audio = AudioNote(title: "Harbour news", source: pageUrl)
        } else if mode == "chart" {
            _ = add(.user, .text, "Is it really better than the others? example.com/blog/lumen-3")
            let chart = "https://example.com/blog/lumen-3/chart.png"
            _ = add(.assistant, .text, "On the one test the page charts, yes: Lumen 3 scores 61 on TaskBench, ahead of Orbit 2 at 54. The text itself gives no numbers; they come from the chart.\n\n![TaskBench, higher is better](\(chart))\n\nThe page does not say how the test was run, so treat it as the maker's own claim.")
            PageReading.keepPicture(KeptPicture(address: chart, host: "example.com", kind: "chart", say: "A chart shows Lumen 3 ahead of four other open models on TaskBench, 61 to 54.", detail: "Bars compare Lumen 3 and four other open models on TaskBench. Lumen 3 scores 61, the next best 54.", jpeg: chartJPEG(), at: now))
        } else if mode == "library" {
            // A scanned file that was read by the server, with its PDF kept so that it can be read again.
            let user = add(.user, .text, "Is the notice period fair?")
            var text = FileText(unit: FileText.page, parts: ["Lease of flat 3\nThe rent is due monthly.\nKitchen 12 m2", "Notice period three months.\nSigned Erika Beispiel"], total: 2)
            text.by = .server
            let file = Attached(order: 0, name: "Lease.pdf", text: text)
            let box = CGRect(x: 0, y: 0, width: 300, height: 400)
            let pdf = UIGraphicsPDFRenderer(bounds: box).pdfData { c in for i in 1...2 { c.beginPage(); ("Lease page \(i)" as NSString).draw(at: CGPoint(x: 30, y: 30), withAttributes: nil) } }
            file.original = (try? app.store.keep(pdf, as: "pdf", for: chat)) ?? ""
            ctx.insert(file); file.entry = user
            _ = add(.assistant, .text, "Three months is common for a flat lease.")
        } else {
            _ = add(.user, .text, "What does this say about rooftop solar? example.com/energy/solar-2026")
            _ = add(.assistant, .text, "Rooftop systems grew fastest in homes with a battery, the page says.\n\nThe page has 3 charts that I cannot see, since no model on your server looks at pictures. Their captions say: \"Installed rooftop solar by year\" and \"Share of homes with a battery\".")
        }
        try? ctx.save()
        router.open(router.model(chat))
    }

    /// Seeds an invented order answer for screenshots (`CABOOSE_SEED_ORDER=order`), with no folder attached.
    @MainActor
    static func seedOrder(_ app: AppModel, router: Router) {
        guard orderSeed != nil else { return }
        app.settings.servers = [ModelServer(id: ModelServer.first, url: "", name: "Roundhouse")]
        app.settings.out = false; app.greeting = false
        app.states.set("", link: .ok)
        if let look = env["CABOOSE_SEED_THEME"]?.lowercased(), let l = Settings.Look(rawValue: look) { app.settings.look = l }
        let ctx = app.store.context
        let now = Date.now
        let trip = Folder(name: "Harrowmere trip", at: now)
        trip.state = .kept
        trip.mails = [FolderMail(id: 1, box: 1, uid: 1, sender: "hotel@harrowmere.example", name: "Hotel", subject: "Harrowmere stay", at: now, text: "Your room in Harrowmere is booked.")]
        ctx.insert(trip)
        let text = "Hello,\nOrder number: 2048\nStatus: Shipped\nDelivery address:\nA. Example\n12 Harbour Road\nDPD tracking number: 01234567890123\n"
        let answer = MailOrder.of(text).lines.joined(separator: "\n")
            + "\nDPD tracking: [tracking.dpd.de](https://tracking.dpd.de/status/en_US/parcel/01234567890123)\nShop: [shop.example](https://shop.example/orders/2048/track)"
        let chat = Chat(title: "Order 2048", system: "")
        ctx.insert(chat)
        let user = Entry(order: 0, role: .user, text: "What's the latest update on my Fjellbrook order 2048?"); ctx.insert(user); user.chat = chat; user.created = now.addingTimeInterval(-50)
        let reply = Entry(order: 1, role: .assistant, text: answer); ctx.insert(reply); reply.chat = chat; reply.created = now.addingTimeInterval(-40)
        try? ctx.save()
        let model = router.model(chat)
        router.open(model)
    }

    /// Seeds a job in parts in a chat for screenshots (`CABOOSE_SEED_PARTS=running|done`).
    @MainActor
    static func seedParts(_ app: AppModel, router: Router) {
        guard let mode = partsSeed else { return }
        let url = "http://127.0.0.1:1/"
        app.settings.servers = [ModelServer(id: ModelServer.first, url: url, name: "Roundhouse")]
        app.settings.out = false; app.greeting = false
        app.states.set(url, list: ModelList(models: [ServerModel(id: "auto", tools: true)], url: url))
        app.states.set(url, link: .ok)
        if let look = env["CABOOSE_SEED_THEME"]?.lowercased(), let l = Settings.Look(rawValue: look) { app.settings.look = l }
        let ctx = app.store.context
        for c in (try? ctx.fetch(FetchDescriptor<Chat>())) ?? [] { ctx.delete(c) }
        let chat = Chat(title: "Weekend at the sea", system: "")
        ctx.insert(chat)
        let question = "Weekend at the coast?"
        let user = Entry(order: 0, role: .user, text: question); ctx.insert(user); user.chat = chat
        let running = mode != "done"
        let trains = Part(name: "Trains", state: running ? Part.working : Part.done, line: running ? "Reading rail.example" : "Read 3 pages",
                          said: "Direct trains on Friday 14:10 and back Sunday 16:25, 39 euros each way.", key: "seed-parts-0")
        let rooms = Part(name: "Stay", state: running ? Part.working : Part.done, line: running ? "Reading rooms.example" : "Read 4 pages",
                         said: "Harbour House has a flat for four at 118 euros a night, 5 minutes from the beach.", key: "seed-parts-1")
        let calendar = Part(name: "Calendar", state: Part.done, line: "Read 3 days", said: "You are free from Friday to Sunday.", key: "seed-parts-2")
        if running {
            let step = Step(id: "seed-parts", tool: Delegate.name, arguments: #"{"tasks":["Trains: from 15 to 17 January, two adults","Stay: four people, near the beach","Calendar: 15 to 17 January"]}"#,
                            state: .running, parts: [trains, rooms, calendar])
            try? ctx.save()
            let model = router.model(chat)
            model.place = user.id
            router.open(model)
            model.seedParts([step], "I will look at three things.")
        } else {
            let step = Step(id: "seed-parts", tool: Delegate.name, arguments: #"{"tasks":["Trains: from 15 to 17 January, two adults","Stay: four people, near the beach","Calendar: 15 to 17 January"]}"#,
                            state: .done, seconds: 48, parts: [trains, rooms, calendar])
            let answer = Entry(order: 1, role: .assistant, text: "Yes, it works. You are free from Friday to Sunday.\n\n**Train:** Friday 14:10, back Sunday 16:25, 39 euros each way.\n\n**Stay:** Harbour House has a flat for four at 118 euros a night, 5 minutes from the beach.")
            answer.steps = [step]
            ctx.insert(answer); answer.chat = chat
            try? ctx.save()
            let model = router.model(chat)
            model.place = answer.id
            router.open(model)
        }
    }

    /// Seeds the visible browser panel for screenshots (`CABOOSE_SEED_BROWSER=read|send|buy|signin`) against a local fixture URL, and the
    /// an answer with pages read and its source line, a private task and the signed-in sites list with `readcard`, `private` and `sites`.
    @MainActor
    static func seedBrowser(_ app: AppModel, router: Router) {
        guard let mode = browserSeed else { return }
        if mode == "tasks" {
            seedBrowserTasks(app, router)
            return
        }
        if ["readcard", "private", "recovered", "noanswer", "sites", "weather", "weatherfail", "setuplink", "setuplinknewer", "setuplinkstays", "jobs"].contains(mode) {
            seedBrowserGap(app, router, mode)
            return
        }
        guard let raw = env["CABOOSE_BROWSER_URL"], let url = URL(string: raw) else { return }
        let offline = "http://127.0.0.1:1/"
        app.settings.servers = [ModelServer(id: ModelServer.first, url: offline, name: "Roundhouse")]
        app.settings.out = false; app.greeting = false
        app.states.set(offline, list: ModelList(models: [ServerModel(id: "auto", tools: true)], url: offline))
        app.states.set(offline, link: .ok)
        if let look = env["CABOOSE_SEED_THEME"]?.lowercased(), let l = Settings.Look(rawValue: look) { app.settings.look = l }
        let ctx = app.store.context
        for c in (try? ctx.fetch(FetchDescriptor<Chat>())) ?? [] { ctx.delete(c) }
        let chat = Chat(title: mode == "signin" ? "Sign in to the ticket page" : mode == "send" ? "Booking note" : mode == "buy" ? "Day pass checkout" : "Harbour timetable", system: "")
        ctx.insert(chat)
        let ask = mode == "signin" ? "Sign in to the ticket page." : mode == "send" ? "Send the booking note to the station." : mode == "buy" ? "Buy the day pass." : "Read the platform times."
        let user = Entry(order: 0, role: .user, text: ask); ctx.insert(user); user.chat = chat
        try? ctx.save()
        let model = router.model(chat)
        router.open(model)
        let task = model.browser()
        if let h = url.host { task.store.add(h) }
        Task { @MainActor in
            switch mode {
            case "send":
                _ = try? await task.open(url.absoluteString)
                let snap = await task.page.snapshot()
                if let input = snap?.els.first(where: { $0.tag == "input" && $0.type != "hidden" && $0.type != "submit" }) {
                    _ = try? await task.type(input.i, "Table for two at 19:00")
                }
                if let button = snap?.els.first(where: { $0.tag == "button" || $0.type == "submit" }) {
                    Task { @MainActor in _ = try? await task.click(button.i) }
                    for _ in 0..<100 where task.approval == nil { try? await Task.sleep(for: .milliseconds(50)) }
                }
                Browser.shared.show(task)
            case "buy":
                _ = try? await task.open(url.absoluteString)
                let snap = await task.page.snapshot()
                if let button = snap?.els.first(where: { $0.tag == "button" || $0.type == "submit" }) {
                    Task { @MainActor in _ = try? await task.click(button.i) }
                    for _ in 0..<100 where task.approval == nil { try? await Task.sleep(for: .milliseconds(50)) }
                }
                Browser.shared.show(task)
            case "signin":
                Task { @MainActor in _ = try? await task.open(url.absoluteString) }
                for _ in 0..<200 where task.mode != .yours { try? await Task.sleep(for: .milliseconds(50)) }
                Browser.shared.show(task)
            default:
                _ = try? await task.open(url.absoluteString)
                Browser.shared.show(task)
            }
        }
    }

    /// Seeds two browser tasks in two chats: one is reading the timetable, the other waits on a buy approval.
    @MainActor
    private static func seedBrowserTasks(_ app: AppModel, _ router: Router) {
        guard let raw1 = env["CABOOSE_BROWSER_URL"], let url1 = URL(string: raw1),
              let raw2 = env["CABOOSE_BROWSER_URL2"], let url2 = URL(string: raw2) else { return }
        let offline = "http://127.0.0.1:1/"
        app.settings.servers = [ModelServer(id: ModelServer.first, url: offline, name: "Roundhouse")]
        app.settings.out = false; app.greeting = false
        app.states.set(offline, list: ModelList(models: [ServerModel(id: "auto", tools: true)], url: offline))
        app.states.set(offline, link: .ok)
        if let look = env["CABOOSE_SEED_THEME"]?.lowercased(), let l = Settings.Look(rawValue: look) { app.settings.look = l }
        Browser.shared.reset()
        let ctx = app.store.context
        for c in (try? ctx.fetch(FetchDescriptor<Chat>())) ?? [] { ctx.delete(c) }
        let chat1 = Chat(title: "Harbour timetable", system: "")
        let chat2 = Chat(title: "Day pass checkout", system: "")
        ctx.insert(chat1); ctx.insert(chat2)
        let user1 = Entry(order: 0, role: .user, text: "Read the platform times.")
        let user2 = Entry(order: 0, role: .user, text: "Buy the day pass.")
        ctx.insert(user1); user1.chat = chat1
        ctx.insert(user2); user2.chat = chat2
        try? ctx.save()
        let m1 = router.model(chat1), m2 = router.model(chat2)
        m1.holdForBrowserSeed(); m2.holdForBrowserSeed()
        router.open(m1)
        let t1 = m1.browser(), t2 = m2.browser()
        if let h = url1.host { t1.store.add(h) }
        if let h = url2.host { t1.store.add(h) }
        Task { @MainActor in
            _ = try? await t1.open(url1.absoluteString)
            _ = try? await t1.read()
            // Both fixtures share one host, so the second task can open it for the screenshot.
            Browser.shared.desk.leave(t1)
            _ = try? await t2.open(url2.absoluteString)
            let snap = await t2.page.snapshot()
            if let button = snap?.els.first(where: { $0.tag == "button" || $0.type == "submit" }) {
                Task { @MainActor in _ = try? await t2.click(button.i) }
                for _ in 0..<100 where t2.approval == nil { try? await Task.sleep(for: .milliseconds(50)) }
            }
        }
    }

    /// An invented forecast for Ostrelde, as of now, for the weather card shots.
    static var seededWeather: WeatherCard {
        let now = Date.now, zone = TimeZone(identifier: "Europe/Oslo") ?? .gmt
        var cal = Calendar(identifier: .gregorian); cal.timeZone = zone
        let top = cal.dateInterval(of: .hour, for: now)?.start ?? now
        let startOfToday = cal.startOfDay(for: now)
        func dateAt(_ dayOffset: Int, _ hourOffset: Int) -> Date {
            let d = cal.date(byAdding: .day, value: dayOffset, to: startOfToday) ?? startOfToday
            return cal.date(byAdding: .hour, value: hourOffset, to: d) ?? d
        }
        func iso(_ dayOffset: Int) -> String {
            let d = cal.date(byAdding: .day, value: dayOffset, to: startOfToday) ?? startOfToday
            let c = cal.dateComponents([.year, .month, .day], from: d)
            return String(format: "%04d-%02d-%02d", c.year ?? 0, c.month ?? 0, c.day ?? 0)
        }
        func hour(_ n: Int, _ t: Double, _ sky: String, _ p: Int, _ mm: Double) -> WeatherCard.Hour {
            .init(at: top.addingTimeInterval(Double(n) * 3_600), temp: t, sky: sky, chance: p, mm: mm)
        }
        func step(_ at: Date, span: Int, _ t: Double, high: Double? = nil, low: Double? = nil, _ sky: String, _ p: Int, _ mm: Double, wind: Double, gust: Double? = nil) -> WeatherCard.Step {
            .init(at: at, span: span, temp: t, high: high, low: low, sky: sky, chance: p, mm: mm, wind: wind, gust: gust)
        }
        let tomorrowStart = dateAt(1, 0)
        let todaySteps: [WeatherCard.Step] = [
            step(top.addingTimeInterval(1 * 3_600), span: 1, 4.4, "lightrain", 70, 0.8, wind: 4.0, gust: 7.0),
            step(top.addingTimeInterval(2 * 3_600), span: 1, 5.1, "lightrain", 60, 0.6, wind: 3.8, gust: 6.5),
            step(top.addingTimeInterval(3 * 3_600), span: 1, 5.8, "cloudy", 40, 0.2, wind: 3.5),
            step(top.addingTimeInterval(4 * 3_600), span: 1, 6.1, "cloudy", 20, 0.0, wind: 3.2),
            step(top.addingTimeInterval(5 * 3_600), span: 1, 4.9, "partlycloudy_day", 10, 0.0, wind: 2.9),
            step(top.addingTimeInterval(6 * 3_600), span: 1, 3.2, "fair_night", 10, 0.0, wind: 2.5),
        ].filter { $0.at < tomorrowStart }
        let tomorrowSteps: [WeatherCard.Step] = (0..<24).map { h in
            let t = h < 6 ? 1.0 : h < 14 ? Double(h - 5) * 0.6 + 0.5 : max(-0.8, 5.5 - Double(h - 14) * 0.6)
            let p = (8...9).contains(h) ? 20 : 10
            let mm = (8...9).contains(h) ? 0.1 : 0.0
            let sky = h == 9 ? "lightrain" : (6...13).contains(h) ? "partlycloudy_day" : "cloudy"
            return step(dateAt(1, h), span: 1, t, sky, p, mm, wind: 3.9, gust: h == 12 ? 6.1 : nil)
        }
        let mixedSteps: [WeatherCard.Step] = (0..<6).map { h in
            step(dateAt(2, h), span: 1, -3.0 + Double(h) * 0.4, "snowshowers_night", 30, 0.2, wind: 5.2, gust: 8.4)
        } + [
            step(dateAt(2, 6), span: 6, 1.0, high: 2.0, low: -1.0, "snowshowers_day", 60, 1.1, wind: 7.2, gust: 11.4),
            step(dateAt(2, 12), span: 6, 1.8, high: 2.0, low: 0.0, "partlycloudy_day", 40, 0.8, wind: 6.4, gust: 9.8),
            step(dateAt(2, 18), span: 6, -1.2, high: 0.0, low: -2.4, "cloudy", 20, 0.0, wind: 4.5),
        ]
        func sixDay(_ n: Int, _ sky: String, _ hi: Double, _ lo: Double, _ chances: [Int], _ mms: [Double], _ wind: Double, _ gust: Double?) -> [WeatherCard.Step] {
            [0, 6, 12, 18].enumerated().map { i, h in
                let mid = (hi + lo) / 2.0 + (i == 2 ? (hi - lo) * 0.25 : i == 0 ? -(hi - lo) * 0.2 : 0)
                return step(dateAt(n, h), span: 6, mid, high: hi, low: lo, sky, chances[i], mms[i], wind: wind, gust: i == 2 ? gust : nil)
            }
        }
        return WeatherCard(
            place: "Ostrelde", region: "Nordmark", near: false, zone: zone.identifier, units: .metric, at: now,
            temp: 4.2, feels: 0.8, sky: "lightrain", wind: 5, gust: 9.4,
            high: 6.1, low: 0.9, rain: .init(chance: 70, mm: 0, amountMm: 2.4),
            hours: [hour(1, 4.4, "lightrain", 70, 0.8), hour(2, 5.1, "lightrain", 60, 0.6), hour(3, 5.8, "cloudy", 40, 0.2), hour(4, 6.1, "cloudy", 20, 0), hour(5, 4.9, "partlycloudy_day", 10, 0), hour(6, 3.2, "fair_night", 10, 0)],
            days: [
                .init(date: iso(1), sky: "partlycloudy_day", high: 6, low: -1, rain: .init(chance: 20, mm: 0, amountMm: 0.2), wind: 3.9, gust: 6.1, steps: tomorrowSteps),
                .init(date: iso(2), sky: "snowshowers_day", high: 2, low: -3, rain: .init(chance: 60, mm: 0, amountMm: 3.1), wind: 7.2, gust: 11.4, steps: mixedSteps),
                .init(date: iso(3), sky: "fair_day", high: 1, low: -5, rain: .init(chance: 0, mm: 0, amountMm: 0), wind: 2.2, gust: nil, steps: sixDay(3, "fair_day", 1, -5, [0, 0, 0, 0], [0, 0, 0, 0], 2.2, nil)),
                .init(date: iso(4), sky: "cloudy", high: 3, low: -2, rain: .init(chance: 40, mm: 0, amountMm: 0.9), wind: 5.0, gust: 7.8, steps: sixDay(4, "cloudy", 3, -2, [20, 40, 30, 10], [0, 0.5, 0.4, 0], 5.0, 7.8)),
                .init(date: iso(5), sky: "rain", high: 7, low: 2, rain: .init(chance: 80, mm: 0, amountMm: 6.8), wind: 8.3, gust: 13.3, steps: sixDay(5, "rain", 7, 2, [40, 80, 70, 30], [1.1, 2.8, 2.1, 0.8], 8.3, 13.3)),
                .init(date: iso(6), sky: "partlycloudy_day", high: 5, low: 0, rain: .init(chance: 20, mm: 0, amountMm: 0.3), wind: 4.4, gust: nil, steps: sixDay(6, "partlycloudy_day", 5, 0, [10, 20, 10, 0], [0, 0.2, 0.1, 0], 4.4, nil)),
            ],
            todaySteps: todaySteps
        )
    }

    @MainActor
    private static func seedBrowserGap(_ app: AppModel, _ router: Router, _ mode: String) {
        let offline = "http://127.0.0.1:1/"
        app.settings.servers = [ModelServer(id: ModelServer.first, url: offline, name: "Roundhouse")]
        app.settings.out = false; app.greeting = false
        app.states.set(offline, list: ModelList(models: [ServerModel(id: "auto", tools: true)], url: offline))
        app.states.set(offline, link: .ok)
        if let look = env["CABOOSE_SEED_THEME"]?.lowercased(), let l = Settings.Look(rawValue: look) { app.settings.look = l }
        let ctx = app.store.context
        for c in (try? ctx.fetch(FetchDescriptor<Chat>())) ?? [] { ctx.delete(c) }
        switch mode {
        case "setuplink", "setuplinknewer", "setuplinkstays":
            let chat = Chat(title: "Personal shopper", system: "")
            ctx.insert(chat)
            let user = Entry(order: 0, role: .user, text: "Set me up as my personal shopper by reading korbwerk.example/skill.md")
            ctx.insert(user); user.chat = chat
            let page = "---\nname: korbwerk-shopper\ndescription: How to shop with Korbwerk. Use when asked to shop or follow an order.\n---\n# Shopping with Korbwerk\n\n1. Ask what the person wants.\n2. Search with korbwerk__search.\n"
            let skill = SetUpOffer.SkillPart(name: "korbwerk-shopper", description: "How to shop with Korbwerk. Use when asked to shop or follow an order.", text: page, files: [SkillFile(path: "references/http.md", text: "# HTTP\n\nSearch first.\n")])
            let newer = mode == "setuplinknewer"
            let offer = SetUpOffer(page: "https://korbwerk.example/skill.md", name: "Korbwerk", skill: skill,
                                   service: newer ? nil : .init(name: "Korbwerk", url: "https://mcp.korbwerk.example/mcp", about: "Finds products in many shops and follows your orders.", tools: 9), newer: newer)
            var step = Step(id: "seed-setup", tool: SetUpLinkTool.name, arguments: #"{"url":"https://korbwerk.example/skill.md"}"#, state: .done, result: SetUpLink.words(offer).result, seconds: 1.2)
            step.setUp = offer
            let answer = Entry(order: 1, role: .assistant, text: newer ? "The skill can be added now. Its service needs a newer Caboose." : "Korbwerk can help you shop. Tap Set up to add it.")
            answer.steps = [step]
            ctx.insert(answer); answer.chat = chat
            try? ctx.save()
            let model = router.model(chat)
            // The person had the service before the card came.
            if mode == "setuplinkstays", let s = offer.service { _ = try? app.connections.add(name: s.name, url: s.url, key: ""); try? model.setUp(step, answer) }
            router.open(model)
        case "jobs":
            // One card for each state of a job at the pretend computer, see PretendJobs.
            let chat = Chat(title: "Photos and papers", system: "")
            ctx.insert(chat)
            let asked = Entry(order: 0, role: .user, text: "Make my holiday photos smaller and sort them.")
            ctx.insert(asked); asked.chat = chat
            let only = env["CABOOSE_SEED_JOB"]
            for (i, note) in PretendJobs.notes.enumerated() where only == nil || note.work == only || only == "w-other" && note.work == "w-asks" {
                let e = Entry(order: i + 1, role: .system, kind: .computerJob, text: note.encode())
                ctx.insert(e); e.chat = chat
            }
            // A website that asks for a password where the phone types nothing.
            if only == "w-bank" {
                let answer = Entry(order: 100, role: .assistant, text: "I could not see it. Your bank asks for a password again.")
                let card = Entry(order: 101, role: .system, kind: .computerSignIn, text: SignInNote(computer: PretendComputers.first, name: "", website: "bank.example", signedIn: Int(Date().timeIntervalSince1970) - 24 * 3600).encode())
                asked.text = "Did the rent go out?"; chat.title = "Rent of January"
                for e in [answer, card] { ctx.insert(e); e.chat = chat }
            }
            // A website that no browser there could open.
            if only == "w-browser" {
                let answer = Entry(order: 100, role: .assistant, text: "I cannot look at your loans yet. Your computer needs another browser first.")
                let card = Entry(order: 101, role: .system, kind: .computerSignIn, text: SignInNote(computer: PretendComputers.first, name: "", website: "library.example", signedIn: Int(Date().timeIntervalSince1970), noBrowser: .mac).encode())
                asked.text = "Which books do I have from the library?"; chat.title = "My loans"
                for e in [answer, card] { ctx.insert(e); e.chat = chat }
            }
            // A try that the assistant put right by itself.
            if only == "w-done" {
                let e = Entry(order: 100, role: .assistant, text: "The three photos are smaller now.")
                func result(_ told: String) -> String { StepText.mail(ComputerTools.job, told) }
                e.steps = [Step(id: "s-1", tool: ComputerTools.job, arguments: #"{"do":"smaller"}"#, state: .failed, result: result(JobTold.both("That was not clear, so nothing was done.", "\"files\" is missing."))),
                           Step(id: "s-2", tool: ComputerTools.job, arguments: #"{"do":"smaller","files":["Photos 2026"]}"#, state: .done, result: result(JobTold.both("3 new files at Home computer.", "It is work w-done.")))]
                ctx.insert(e); e.chat = chat
            }
            try? ctx.save()
            Task {
                let store = ComputerShelf.shared.store, id = PretendComputers.first
                if let book = try? store.book, book[id] == nil, let hello = try? await ComputerBuild.pretend?.line(id).hello() {
                    try? store.connected(id, store.meets(id, key: "key-1", typed: false), hello, now: Int(Date().timeIntervalSince1970))
                }
                await ComputerShelf.shared.desk(id).refresh()
                let model = router.model(chat)
                router.open(model)
                if only == "w-other" { model.seedApproval("", tool: ComputerTools.sort, work: "w-asks", other: OtherFolder("Sort Smaller photos instead")) }
                if only == "w-secret" || only == "w-again" { model.seedApproval(JobWords.secret(code: false, website: "library.example", field: "Password", at: "Home computer", since: only == "w-again" ? "on Monday" : nil), tool: ComputerTools.act, secret: TypedSecret(code: false, website: "library.example")) }
            }
        case "weather", "weatherfail":
            let chat = Chat(title: "Weather today", system: "")
            ctx.insert(chat)
            let user = Entry(order: 0, role: .user, text: "What is the weather today?")
            ctx.insert(user); user.chat = chat
            if mode == "weather" {
                let answer = Entry(order: 1, role: .assistant, text: "Light rain in Ostrelde until about 14:00, then dry and colder tonight, down to 1°. Take a jacket.")
                var step = Step(id: "seed-weather", tool: WeatherTool.name, arguments: #"{"place":"Ostrelde"}"#, state: .done, result: "Weather for Ostrelde, from MET Norway.", seconds: 0.4)
                step.weather = seededWeather
                answer.steps = [step]
                ctx.insert(answer); answer.chat = chat
            } else {
                let answer = Entry(order: 1, role: .assistant, text: "Light rain in Ostrelde this morning, about 4°, then dry after 14:00. High of 6°, low of 1°. Source: weather.example.")
                answer.steps = [Step(id: "seed-weather", tool: WeatherTool.name, arguments: #"{"place":"Ostrelde"}"#, state: .done, result: "Weather for Ostrelde from a web search, because MET Norway did not answer.", seconds: 3.4)]
                ctx.insert(answer); answer.chat = chat
            }
            try? ctx.save()
            router.open(router.model(chat))
        case "readcard":
            // A search with Brave and two pages read for the answer. Invented sites.
            let chat = Chat(title: "Train to Lower Wenvale", system: "")
            ctx.insert(chat)
            let user = Entry(order: 0, role: .user, text: "When is the next train from Ashcombe to Lower Wenvale, and will it be dry when I get there?")
            ctx.insert(user); user.chat = chat
            let timetable = "https://railnorth.example/line-4/ashcombe-lower-wenvale", forecast = "https://valeweather.example/lower-wenvale/hourly"
            let sources = [
                SearchSource(title: "Line 4 timetable: Ashcombe to Lower Wenvale", url: timetable, date: "2026-12-19", service: "Brave"),
                SearchSource(title: "Lower Wenvale hourly forecast", url: forecast, date: "2026-12-21", service: "Brave"),
                SearchSource(title: "Ashcombe station: platforms and step-free access", url: "https://railnorth.example/stations/ashcombe", date: "2026-12-02", service: "Brave"),
                SearchSource(title: "Wenvale valley weather this week", url: "https://dalesforecast.example/wenvale", date: "2026-12-20", service: "Brave"),
                SearchSource(title: "Line 4 engineering works", url: "https://railnorth.example/line-4/works", date: "2026-12-18", service: "Brave"),
                SearchSource(title: "Lower Wenvale visitor guide", url: "https://wenvale-guide.example/visit", date: "2026-11-14", service: "Brave"),
            ]
            func read(_ id: String, _ url: String, _ title: String, _ words: Int) -> Step {
                Step(id: id, tool: "web_fetch", arguments: #"{"url":"\#(url)"}"#, state: .done, result: title, seconds: 0.61, readPage: ReadPageCard(url: url, host: ReadPageCard.hostOf(url), title: title, words: words))
            }
            let answer = Entry(order: 1, role: .assistant, text: "The next train leaves Ashcombe at **14:52** from platform 2 and reaches Lower Wenvale at **15:31**. Light showers are likely until about 15:00, then it should stay dry through the afternoon.")
            answer.steps = [
                Step(id: "seed-search", tool: "web_search", arguments: #"{"query":"next train Ashcombe to Lower Wenvale"}"#, state: .done, result: "6 results", seconds: 0.42, sources: sources),
                read("seed-read-timetable", timetable, "Line 4 timetable: Ashcombe to Lower Wenvale", 1240),
                read("seed-read-forecast", forecast, "Lower Wenvale hourly forecast", 860),
            ]
            ctx.insert(answer); answer.chat = chat
            try? ctx.save()
            router.open(router.model(chat))
        case "recovered":
            let chat = Chat(title: "Harbour Noodle menu", system: "")
            ctx.insert(chat)
            let user = Entry(order: 0, role: .user, text: "Can you get the menu from Harbour Noodle?")
            ctx.insert(user); user.chat = chat
            let sources = [
                SearchSource(title: "Harbour Noodle menu", url: "https://harbour-noodle.example/menu", date: "2026-11-10", service: "Kagi"),
                SearchSource(title: "Pier Eats - Harbour Noodle", url: "https://pier-eats.example/harbour-noodle", date: "2026-10-04", service: "Kagi"),
                SearchSource(title: "Dock Guide", url: "https://dock-guide.example/noodles", date: "2026-09-18", service: "Kagi"),
                SearchSource(title: "City Noodles list", url: "https://city-noodles.example/harbour", date: "2026-08-22", service: "Kagi"),
                SearchSource(title: "Food Notes", url: "https://food-notes.example/harbour-noodle", date: "2026-07-03", service: "Kagi"),
                SearchSource(title: "Noodle Zone listing", url: "https://noodle-zone.example/menu", date: "2024-03-02", service: "Kagi"),
            ]
            let failedCard = ReadPageCard(
                url: "https://noodle-zone.example/menu",
                host: "noodle-zone.example",
                failed: true,
                reason: "Could not read this page. The address was not found."
            )
            let menu = """
            Here is the menu for Harbour Noodle:

            **Starters**
            - Sesame cucumber salad: 5.50 EUR
            - Steamed vegetable dumplings (6): 7.90 EUR

            **Noodles**
            - Harbour broth noodles: 12.50 EUR
            - Spicy peanut dan dan noodles: 13.50 EUR
            - Mushroom miso ramen: 14.00 EUR

            **Drinks**
            - Jasmine iced tea: 3.80 EUR
            - Ginger lemonade: 4.20 EUR
            """
            let answer = Entry(order: 1, role: .assistant, text: menu)
            answer.steps = [
                Step(id: "seed-search", tool: "web_search", arguments: #"{"query":"Harbour Noodle menu"}"#, state: .done, result: "6 results", seconds: 0.42, sources: sources),
                Step(id: "seed-failed-read", tool: "web_fetch", arguments: #"{"url":"https://noodle-zone.example/menu"}"#, state: .failed, result: "Error: HTTP 404", seconds: 0.28, readPage: failedCard),
            ]
            ctx.insert(answer); answer.chat = chat
            try? ctx.save()
            router.open(router.model(chat))
        case "noanswer":
            let chat = Chat(title: "Harbour Noodle menu", system: "")
            ctx.insert(chat)
            let user = Entry(order: 0, role: .user, text: "Can you get the menu from Harbour Noodle?")
            ctx.insert(user); user.chat = chat
            let failedCard = ReadPageCard(
                url: "https://noodle-zone.example/menu",
                host: "noodle-zone.example",
                failed: true,
                reason: "Could not read this page. The address was not found."
            )
            let answer = Entry(order: 1, role: .assistant, text: "")
            answer.steps = [
                Step(id: "seed-noanswer-read", tool: "web_fetch", arguments: #"{"url":"https://noodle-zone.example/menu"}"#, state: .failed, result: "Error: HTTP 404", seconds: 0.28, readPage: failedCard),
            ]
            ctx.insert(answer); answer.chat = chat
            try? ctx.save()
            router.open(router.model(chat))
        case "private":
            let chat = Chat(title: "Private room search", system: "")
            ctx.insert(chat)
            try? ctx.save()
            let model = router.model(chat)
            model.startPrivateSeed()
            router.open(model)
        default:
            Task { @MainActor in
                BrowserJar.prepare()
                for host in ["fares.example", "tickets.example"] {
                    if let cookie = HTTPCookie(properties: [.domain: host, .path: "/", .name: "session", .value: "invented", .secure: "TRUE", .expires: Date.now.addingTimeInterval(3600)]) {
                        _ = await BrowserJar.setCookie(cookie)
                    }
                }
                router.settingsFocus = .browser
                router.showSettings = true
            }
        }
    }

    @MainActor private static func chartJPEG() -> Data {
        let size = CGSize(width: 1000, height: 600), format = UIGraphicsImageRendererFormat()
        format.scale = 1; format.opaque = true
        let image = UIGraphicsImageRenderer(size: size, format: format).image { ctx in
            UIColor(red: 246/255, green: 243/255, blue: 234/255, alpha: 1).setFill()
            ctx.fill(CGRect(origin: .zero, size: size))
            let ink = UIColor(red: 20/255, green: 20/255, blue: 18/255, alpha: 1)
            let soft = UIColor(red: 85/255, green: 85/255, blue: 76/255, alpha: 1)
            ("TaskBench, higher is better" as NSString).draw(at: CGPoint(x: 50, y: 42), withAttributes: [.font: UIFont.boldSystemFont(ofSize: 36), .foregroundColor: ink])
            let rows: [(String, Int)] = [("Lumen 3", 61), ("Orbit 2", 54), ("Fennel L", 49), ("Quill 8", 41), ("Kite 4", 37)]
            for (i, row) in rows.enumerated() {
                let y = CGFloat(140 + i * 85)
                (row.0 as NSString).draw(at: CGPoint(x: 50, y: y), withAttributes: [.font: UIFont.systemFont(ofSize: 30), .foregroundColor: soft])
                (row.0 == "Lumen 3" ? UIColor(red: 192/255, green: 42/255, blue: 20/255, alpha: 1) : UIColor(red: 120/255, green: 118/255, blue: 104/255, alpha: 1)).setFill()
                ctx.fill(CGRect(x: 280, y: y + 2, width: CGFloat(row.1 * 9), height: 36))
                ("\(row.1)" as NSString).draw(at: CGPoint(x: 280 + CGFloat(row.1 * 9) + 18, y: y), withAttributes: [.font: UIFont.boldSystemFont(ofSize: 36), .foregroundColor: ink])
            }
        }
        return image.jpegData(compressionQuality: 0.9) ?? Data()
    }

    @MainActor
    static func seedConnections(app: AppModel, router: Router) {
        guard let kind = connSeed else { return }
        // A chat has to get its answer for the card about a mail to many.
        let url = (kind == "mail-send" ? env["CABOOSE_SERVER_URL"] : nil) ?? "http://127.0.0.1:1/"
        app.settings.servers = [ModelServer(id: ModelServer.first, url: url, name: "Roundhouse")]
        app.settings.out = false
        app.greeting = false
        let models = (1...42).map { i in ServerModel(id: "model-\(i)", tools: true) }
        app.states.set(url, list: ModelList(models: models, url: url))
        app.states.set(url, link: .ok)

        for b in app.mail.all { app.mail.remove(b) }
        for c in app.connections.all { app.connections.remove(c) }
        app.settings.suggestionsOn = true
        app.settings.suggestionLedger = SuggestionLedger()

        if kind == "empty" || kind == "fresh" {
            app.mem.remove()
            app.removeSearch(app.settings.search)
        } else if kind == "demo" || kind == "settings" {
            try? app.useSearch(SearchProvider(.kagi, url: "", key: "kagi-key"))
            app.recordSearch(.ok)
            app.settings.mem = MemSettings(on: true, url: "https://mem.example.com", space: "Work", spaceName: "Work")
            app.mem.seedStatus(.refused)
            let box = Mailbox("alex@example.com", Provider(name: "Fastmail", imap: "imap.example.com", smtp: "smtp.example.com"), user: "alex@example.com")
            _ = try? app.mail.keep(box, "pass")
            if let s1 = try? app.connections.add(name: "alphaXiv", url: "https://api.alphaxiv.org/mcp/v1", key: "") {
                app.connections.signIns.seedState(s1.id, .ready)
            }
            if let s2 = try? app.connections.add(name: "Readwise", url: "https://mcp2.readwise.io/mcp", key: "") {
                app.connections.signIns.seedState(s2.id, .signIn)
            }
            if let s3 = try? app.connections.add(name: "My notes", url: "https://notes.example.org/mcp", key: "") {
                app.connections.turn(s3, on: false)
            }
        } else if kind.hasPrefix("mail-") {
            seedMailbox(app, kind)
            if let look = env["CABOOSE_SEED_THEME"].flatMap({ Settings.Look(rawValue: $0) }) { app.settings.look = look }
        } else if kind == "offer" {
            app.removeSearch(app.settings.search)
            let ctx = app.store.context
            let chat = Chat(title: "Leeds timetable", system: "")
            ctx.insert(chat)
            let userEntry = Entry(order: 0, role: .user, text: "What changed in the Leeds timetable this week?")
            ctx.insert(userEntry); userEntry.chat = chat
            let ans = Entry(
                order: 1,
                role: .assistant,
                text: "Here are the service notes found from Wikipedia for the Leeds area this week."
            )
            ans.steps = [
                Step(
                    id: "s1",
                    tool: "web_search",
                    arguments: #"{"query":"Leeds timetable changes this week"}"#,
                    state: .done,
                    result: "\(Web.refusedNote), so only Wikipedia was searched.\n1. West Yorkshire Metro — Regional bus and rail overview"
                )
            ]
            ctx.insert(ans); ans.chat = chat
            try? ctx.save()
            router.open(router.model(chat))
        }

        if seedScreen == "settings" {
            router.settingsFocus = .connections
            router.showSettings = true
        } else if seedScreen == "settings_suggestions" {
            router.settingsFocus = .suggestions
            router.showSettings = true
        }
    }

    /// Seeds a chat with a picture for a change with a photo (`CABOOSE_SEED_CHANGE=roles|many|one|result|refused`). The pictures are `made.png`,
    /// `photo.png` and `result.png` of the folder `CABOOSE_SEED_CHANGE_DIR`, or plain shapes.
    @MainActor
    static func seedChange(_ app: AppModel, router: Router) {
        guard let mode = changeSeed else { return }
        let url = "http://127.0.0.1:1", one = mode == "one"
        app.settings.servers = [ModelServer(id: ModelServer.first, url: url, name: "Roundhouse")]
        app.settings.out = false; app.greeting = false
        app.settings.jobs = ["chat": JobPick(server: ModelServer.first, model: "chat"), "images": JobPick(server: ModelServer.first, model: "flux")]
        if let look = env["CABOOSE_SEED_THEME"]?.lowercased(), let l = Settings.Look(rawValue: look) { app.settings.look = l }
        let draws = (one ? ["flux"] : ["flux", "image-edit"]).map { ServerModel(id: $0, kind: "image_generation", vision: true) }
        app.states.set(url, list: ModelList(models: [ServerModel(id: "chat", tools: true, vision: true)] + draws, roundhouse: true, url: url)); app.states.set(url, link: .ok)
        func picture(_ name: String, _ color: UIColor) -> Data {
            if let dir = env["CABOOSE_SEED_CHANGE_DIR"], let d = try? Data(contentsOf: URL(filePath: dir).appending(path: name)) { return d }
            let box = CGRect(x: 0, y: 0, width: 600, height: 400)
            return UIGraphicsImageRenderer(bounds: box).pngData { c in color.setFill(); c.fill(box); UIColor.white.setFill(); c.cgContext.fillEllipse(in: CGRect(x: 200, y: 100, width: 200, height: 200)) }
        }
        let ctx = app.store.context, chat = Chat(title: "Park bench", system: ""), face = picture("photo.png", .systemTeal)
        ctx.insert(chat)
        func add(_ role: Turn.Role, _ kind: Entry.Kind, _ text: String, _ file: Data? = nil) -> Entry {
            let e = Entry(order: chat.entries.count, role: role, kind: kind, text: text, file: file.flatMap { try? app.store.keep($0, as: "png") }); ctx.insert(e); e.chat = chat; return e
        }
        add(.user, .text, "Two people on a park bench").draws = true
        let bench = add(.assistant, .picture, "Two people on a park bench", picture("made.png", .systemOrange))
        bench.model = "flux"
        if mode == "result" || mode == "refused" {
            let q = add(.user, .text, "Put this face on the woman on the left", face)
            q.draws = true; q.changes = bench.id; q.sure = true
            if mode == "refused" { let e = add(.assistant, .fault, NoSeveral(pictures: 2, without: "the photo").errorDescription ?? ""); e.without = "the photo" } else {
                let e = add(.assistant, .picture, "Two people on a park bench", picture("result.png", .systemGreen))
                e.model = "image-edit"; e.made = Made(how: .edited, from: bench.id, words: q.text, with: [.init(from: q.id, photo: true)])
            }
        }
        try? ctx.save()
        let model = router.model(chat)
        router.open(model)
        if ["roles", "many", "one"].contains(mode) { model.mode = .image; model.photos = mode == "many" ? [face, face, face] : [face]; model.draft = "Put this face on the woman on the left" }
    }

    /// Seeds an invented server and a measured check for the probe screenshots (`CABOOSE_SEED_PROBE=before|running|done|yes|no|unknown|mammouth`).
    @MainActor
    static func seedProbe(app: AppModel, router: Router) {
        guard let mode = probeSeed else { return }
        let mammouth = mode == "mammouth", service = Service.of("mammouth")!
        let url = mammouth ? service.api : "http://127.0.0.1:1"
        app.settings.servers = [ModelServer(id: ModelServer.first, url: url, name: mammouth ? service.name : "Roundhouse")]
        app.settings.out = false
        app.settings.jobs["chat"] = JobPick(server: ModelServer.first, model: mammouth ? "mammouth-chat" : "lantern-call")
        if mammouth { app.settings.jobs["images"] = JobPick(server: ModelServer.first, model: "gpt-image-2") }
        app.greeting = false
        if let look = env["CABOOSE_SEED_THEME"]?.lowercased(), let l = Settings.Look(rawValue: look) { app.settings.look = l }
        var row = ServerModel(id: "lantern-call")
        row.title = "Lantern Call"; row.tools = false; row.vision = ["yes", "no", "unknown"].contains(mode)
        let rows = mammouth ? [ServerModel(id: "mammouth-chat"), ServerModel(id: "gpt-image-2", kind: "image_generation")] : [row]
        var list = ModelList(models: rows, url: url)
        if !mammouth {
            switch mode {
            case "done": list.checks = ["lantern-call": ModelCheck(version: ModelCheck.currentVersion, tools: ModelCheck.yes, json: true, photo: ModelCheck.serverNo)]
            case "yes": list.checks = ["lantern-call": ModelCheck(version: ModelCheck.currentVersion, tools: ModelCheck.yes, json: true, photo: ModelCheck.yes)]
            case "no": list.checks = ["lantern-call": ModelCheck(version: ModelCheck.currentVersion, tools: ModelCheck.no, json: false, photo: ModelCheck.no)]
            case "unknown": list.checks = ["lantern-call": ModelCheck(version: ModelCheck.currentVersion, tools: ModelCheck.unknown, json: false, jsonUnknown: true, photo: ModelCheck.unknown)]
            default: break
            }
        }
        app.states.set(url, list: list)
        app.states.set(url, link: .ok)
        router.settingsFocus = nil
        router.showSettings = true
    }

    /// A run that was cut while it sent a mail, with its row in Chats.
    static func seedCutStep(app: AppModel, router: Router) {
        guard cutStepSeed else { return }
        let ctx = app.store.context, a = Automation(number: 1), chat = Chat(title: "Friday lunch", system: "Seeded.")
        a.name = "Friday lunch"; a.prompt = "Look when lunch is and write to Ada."; a.due = a.next(after: .now)
        chat.scheduled = true; chat.unseen = true
        ctx.insert(chat); ctx.insert(a)
        let q = Entry(order: 0, role: .user, text: a.prompt), said = Entry(order: 1, role: .assistant, text: "Lunch is on Friday at 12:30. The mail to Ada may have been sent already. Look in your sent mails before you send it again.")
        said.steps = [Step(id: "1", tool: "calendar_read", arguments: #"{"from":"2026-12-28","days_n":7}"#, state: .done, result: "Friday 12:30 Lunch", seconds: 0.4),
                      Step(id: "2", tool: "email_send", arguments: #"{"to":"ada@example.org","subject":"Lunch on Friday","text":"See you at 12:30."}"#, state: .unsure, result: CutStep.line)]
        for e in [q, said] { ctx.insert(e); e.chat = chat }
        let r = AutomationRun(at: .now, .unsure, said.text)
        ctx.insert(r); r.automation = a; r.chat = chat.id
        try? ctx.save()
        if let look = env["CABOOSE_SEED_THEME"]?.lowercased(), let l = Settings.Look(rawValue: look) { app.settings.look = l }
        router.path = []
    }
    /// With `CABOOSE_SEED_RUN_TIMES=demo`: an invented timing record of the last weeks, of every kind and way. With `empty`, none. Opens
    /// Background runs under About.
    static func seedRunTimes(app: AppModel, router: Router) {
        guard let mode = runTimesSeed else { return }
        let now = Date.now, h = 3_600.0, d = 86_400.0
        func run(_ k: RunTimes.Kind, _ ago: Double, late: Double?, _ way: RunTimes.Way = .background, _ end: RunTimes.End = .done) -> RunTimes.Run {
            .init(kind: k, planned: now - ago, started: late.map { now - ago + $0 }, way: late == nil ? nil : way, end: late == nil ? nil : end)
        }
        var runs: [RunTimes.Run] = []
        if mode == "demo" {
            // Minutes after the time, a day apart; the two opened ones began when the app was opened.
            for (day, minutes) in [2, 3, 40, 1, 95, 4, 25, 2, 3, 70, 1, 2, 130, 3].enumerated() {
                runs.append(run(.timetable, Double(day + 1) * d, late: Double(minutes) * 60, [95, 70].contains(minutes) ? .app : .background))
            }
            runs += [run(.timetable, 15 * d, late: nil), run(.timetable, 16 * d, late: 20 * 60, .background, .cut), run(.timetable, 17 * d, late: 5 * 60, .shortcut, .failed)]
            for i in 1...30 { runs.append(run(.mail, Double(i) * 3 * h, late: i % 4 == 0 ? 2.5 * h : 8 * 60, i % 4 == 0 ? .notice : .background)) }
            runs += [run(.watch, 1 * d, late: 10 * 60), run(.watch, 2 * d, late: 15.5 * 60), run(.watch, 3 * d, late: nil), run(.watch, 4 * d, late: 26 * h, .app)]
        }
        RunLog.shared.seed(runs)
        if let look = env["CABOOSE_SEED_THEME"]?.lowercased(), let l = Settings.Look(rawValue: look) { app.settings.look = l }
        router.settingsFocus = .runTimes
        router.showSettings = true
    }

    static func seedResearch(app: AppModel, router: Router) {
        guard let kind = researchSeed else { return }
        if !app.ready {
            app.settings.servers = [ModelServer(id: ModelServer.first, url: "http://127.0.0.1:1/", name: "Stand-in")]
            app.settings.out = false
        }
        app.greeting = false
        let ctx = app.store.context
        let q = "Which free euro checking account in Germany offers instant SEPA, physical card fees included, and mobile-first support?"
        let chat = Chat(title: "Checking account comparison", system: "")
        ctx.insert(chat)
        let userEntry = Entry(order: 0, role: .user, text: q)
        ctx.insert(userEntry)
        userEntry.chat = chat

        let lines = [
            ResearchLineState(
                id: "L1",
                question: "Monthly account fees and free SEPA instant rules",
                avenues: [
                    PlanAvenue(kind: SourceKind.official.key, query: "price sheets and tariff PDFs", label: "official fee pages"),
                    PlanAvenue(kind: SourceKind.independent.key, query: "BaFin or consumer guidance on instant SEPA", label: "consumer tests"),
                ]
            ),
            ResearchLineState(
                id: "L2",
                question: "Physical debit card issue and ATM withdrawal limits",
                avenues: [
                    PlanAvenue(kind: SourceKind.official.key, query: "debit card pricing schedules", label: "bank schedules"),
                    PlanAvenue(kind: SourceKind.press.key, query: "cash withdrawal fee exceptions", label: "card terms"),
                ]
            ),
            ResearchLineState(
                id: "L3",
                question: "App-only support channels and outage reports",
                avenues: [
                    PlanAvenue(kind: SourceKind.official.key, query: "documented support hours and phone fallback", label: "support pages"),
                    PlanAvenue(kind: SourceKind.press.key, query: "recent service incident summaries", label: "incident history"),
                ]
            ),
        ]

        if kind == "plan" {
            var run = ResearchRun(question: q)
            run.status = .plan
            run.subs = lines.map(\.question)
            run.lines = lines
            run.depth = ResearchDepth.normal.key
            run.expected = ResearchRun.estimate(.normal).shown
            run.paidBy = "Tavily"
            run.perspectives = ["Consumer test criticism", "Fee edge cases"]
            let card = Entry(order: 1, role: .system, kind: .research, text: run.text)
            ctx.insert(card); card.chat = chat
            try? ctx.save()
            router.open(chat)
            return
        }

        if kind == "running" || kind == "waiting" || kind == "refused" {
            var run = ResearchRun(question: q)
            run.status = .working
            run.stage = "Reading pages"
            run.started = Date.now.addingTimeInterval(-125)
            run.found = 9
            run.checkedClaims = 8
            run.disagreements = 1
            run.depth = ResearchDepth.normal.key
            run.depthChosen = true
            run.lines = [
                { var l = lines[0]; l.status = ResearchLineState.done; l.detail = "Checked 6 pages"; l.claims = 5; l.sources = 3; l.views = 2; return l }(),
                { var l = lines[1]; l.status = ResearchLineState.working; l.detail = "Reading bank schedules · GiroDirect card terms"; l.claims = 2; l.sources = 2; l.views = 1; return l }(),
                { var l = lines[2]; l.status = ResearchLineState.working; l.detail = "Searching support pages · phone fallback hours"; l.claims = 1; l.sources = 1; l.views = 1; return l }(),
            ]
            run.subs = run.lines.map(\.question)
            if kind == "waiting" { run.wait(ResearchRun.away) }
            if kind == "refused" { for _ in 0..<2 { run.refuse(app.keyTrouble(app.researchModel().server)) } }
            let card = Entry(order: 1, role: .system, kind: .research, text: run.text)
            ctx.insert(card); card.chat = chat
            try? ctx.save()
            router.open(chat)
            return
        }

        let sources = [
            SourceRecord(n: 1, url: "https://nordbank.example/prices", title: "Nordbank Schedule of Prices", host: "nordbank.example", kind: .official, date: "12 Dec 2026", status: SourceRecord.used),
            SourceRecord(n: 2, url: "https://finanzplus.example/tariff", title: "FinanzPlus Retail Tariff", host: "finanzplus.example", kind: .official, date: "04 Dec 2026", status: SourceRecord.used),
            SourceRecord(n: 3, url: "https://girodirect.example/cards", title: "GiroDirect Card Overview", host: "girodirect.example", kind: .official, date: "09 Dec 2026", status: SourceRecord.used),
            SourceRecord(n: 4, url: "https://verbrauchertest.example/sepa-2026", title: "Euro Consumer Banking Review", host: "verbrauchertest.example", kind: .independent, date: "15 Dec 2026", status: SourceRecord.used),
        ]
        let c1 = GroundedClaim(id: "C1", lineId: "L1", sourceN: 1, host: sources[0].host, sourceKind: sources[0].kind, sourceDate: sources[0].date, text: "Nordbank charges 0 EUR per month with no minimum deposit.", quote: "0 EUR per month", kind: .fact)
        let c2 = GroundedClaim(id: "C2", lineId: "L1", sourceN: 2, host: sources[1].host, sourceKind: sources[1].kind, sourceDate: sources[1].date, text: "FinanzPlus waives its 4.90 EUR monthly fee only above 700 EUR incoming transfers.", quote: "4.90 EUR", kind: .fact)
        let c3 = GroundedClaim(id: "C3", lineId: "L1", sourceN: 4, host: sources[3].host, sourceKind: sources[3].kind, sourceDate: sources[3].date, text: "All three accounts support outgoing SEPA Instant transfers at 0 EUR.", quote: "0 EUR across", kind: .fact)
        let c4 = GroundedClaim(id: "C4", lineId: "L2", sourceN: 1, host: sources[0].host, sourceKind: sources[0].kind, sourceDate: sources[0].date, text: "Nordbank includes a physical Visa debit card for a one-time 4.90 EUR dispatch fee.", quote: "4.90 EUR", kind: .fact)
        let c5 = GroundedClaim(id: "C5", lineId: "L2", sourceN: 3, host: sources[2].host, sourceKind: sources[2].kind, sourceDate: sources[2].date, text: "GiroDirect charges 1.90 EUR per month for a physical Mastercard.", quote: "1.90 EUR", kind: .fact)
        let c6 = GroundedClaim(id: "C6", lineId: "L3", sourceN: 1, host: sources[0].host, sourceKind: sources[0].kind, sourceDate: sources[0].date, text: "Nordbank offers in-app chat 07:00 to 22:00 CET plus an emergency blocking hotline.", quote: "07:00-22:00 CET", kind: .fact)
        let c7 = GroundedClaim(id: "C7", lineId: "L3", sourceN: 4, host: sources[3].host, sourceKind: sources[3].kind, sourceDate: sources[3].date, text: "Verbrauchertest noted longer weekend chat waits at Nordbank despite daily coverage.", quote: "weekend response times", kind: .fact)
        let claims = [c1, c2, c3, c4, c5, c6, c7]
        let table = ReportTable(
            title: "Monthly base fee comparison",
            cols: ["Bank", "Base fee (EUR)", "Card cost", "In-app chat"],
            rows: [
                ["Nordbank", "0", "4.90 once", "07:00-22:00 CET"],
                ["FinanzPlus", "4.90", "0", "Mon-Fri 08:00-20:00"],
                ["GiroDirect", "0", "1.90/mo", "not found"],
            ]
        )
        let reportText = ResearchReport.assemble(ReportAssembly(
            question: q,
            proposedTitle: "Free euro checking accounts with instant SEPA in Germany",
            depth: .normal,
            pagesRead: 14,
            minutes: 4,
            date: Date.now,
            light: LightResult(isLight: false, reasons: []),
            confidence: "clear",
            verdict: "Nordbank has 0 EUR monthly fees with 0 EUR outgoing SEPA Instant and a one-time 4.90 EUR debit card fee [1][3][4]. FinanzPlus stays free only above 700 EUR monthly inflows [2], while GiroDirect charges 1.90 EUR per month for a physical card [3].",
            sections: [
                ReportSection(heading: "Fees, cards, and support", answer: "Nordbank keeps a 0 EUR base fee with a single 4.90 EUR physical card dispatch [1]. FinanzPlus charges 4.90 EUR below 700 EUR inflows [2], and GiroDirect charges 1.90 EUR/month for its card [3]. All three support 0 EUR outgoing SEPA Instant and daily app support, though weekend waits vary [4]."),
            ],
            table: table,
            claims: claims,
            disagreements: [Disagreement(point: "Support hours", sideA: c6, sideB: c7)],
            unknowns: [ReportUnknown(label: "GiroDirect live-chat response hours", why: "No published schedule was found on the support pages read.")],
            sources: sources,
            extractedCount: 8,
            unfoundedCount: 1,
            notConfirmedCount: 0,
            modelName: "Test research model"
        ))
        let doc = Document(name: ResearchReport.titleOf(reportText) ?? "Report", about: DocCall.about(of: Citations.bare(reportText)), kind: .markdown)
        ctx.insert(doc); doc.chat = chat; doc.add(reportText, whole: true)
        var run = ResearchRun(question: q)
        run.status = .done; run.started = Date.now.addingTimeInterval(-240); run.ended = Date.now
        run.found = 14; run.depth = ResearchDepth.normal.key; run.depthChosen = true
        run.checkedClaims = claims.count; run.disagreements = 1
        run.docId = doc.id.uuidString; run.sources = sources.map(\.url)
        run.lines = lines.enumerated().map { idx, l in var x = l; x.status = ResearchLineState.done; x.detail = "Checked \(5 - idx) pages"; x.claims = 2; x.sources = 2; return x }
        run.subs = run.lines.map(\.question)
        let card = Entry(order: 1, role: .system, kind: .research, text: run.text)
        let lead = Entry(order: 2, role: .assistant, text: Citations.lead(reportText))
        let docEntry = Entry(order: 3, role: .system, kind: .document, text: DocCard(doc: doc.id, name: doc.name, about: doc.about).kept)
        for e in [card, lead, docEntry] { ctx.insert(e); e.chat = chat }
        try? ctx.save()
        let cm = router.model(chat)
        cm.reading = .init(doc: doc.id)
        router.open(cm)
    }

    /// Uses a search service whose key must not be typed by a test.
    static func search(_ app: AppModel) {
        guard let k = env["CABOOSE_SEARCH"].flatMap(SearchKind.init(rawValue:)), k != .builtIn else { return }
        try? app.useSearch(SearchProvider(k, url: env["CABOOSE_SEARCH_URL"] ?? "", key: env["CABOOSE_SEARCH_KEY"] ?? ""))
    }

    /// A test put the mailboxes there and they have no server.
    static var staged: Bool { mail == nil && env.keys.contains { $0.hasPrefix("CABOOSE_") } }
    /// A mailbox in one state, for the pictures of its page (`CABOOSE_SEED_CONNECTIONS=mail-refused|mail-once|mail-silent|mail-gone|mail-old|mail-cert|mail-cert-new|mail-send`).
    @MainActor private static func seedMailbox(_ app: AppModel, _ kind: String) {
        guard let id = try? app.mail.keep(Mailbox("alex@gmail.com", Providers.gmail), kind == "mail-gone" ? "" : "abcdefghijklmnop") else { return }
        app.mail.change(id) {
            $0.calendarState = "none"
            switch kind {
            case "mail-refused": $0.state = .failed(.passwordRefused); $0.refusals = 2
            case "mail-once": $0.state = .failed(.refusedOnce); $0.refusals = 1; $0.refusedAt = .now
            case "mail-silent": $0.state = .failed(.other); $0.silentSince = .now.addingTimeInterval(-9 * 3_600); $0.checked = .now
            case "mail-cert", "mail-cert-new":
                $0.state = .failed(.cert); $0.address = "alex@mail.lan"; $0.provider = "Other"
                $0.cert = OwnCert(place: "mail.lan:993", print: (0..<32).map { String(format: "%02X", $0 * 7 % 256) }.joined(separator: ":"), name: "mail.lan", changed: kind == "mail-cert-new")
            case "mail-send": $0.send = true
            case "mail-old": $0.state = .failed(.passwordRefused); $0.checked = .now.addingTimeInterval(-86_400)
            default: break
            }
        }
    }

    /// The Keychain answers as on an iPhone that nobody has unlocked since it started.
    nonisolated static let keychainShut = ProcessInfo.processInfo.environment["CABOOSE_KEYCHAIN_SHUT"] != nil
    /// What has its key there, for pictures of the pages.
    static func shutKeys(_ app: AppModel) {
        guard keychainShut else { return }
        app.settings.searchBy = SearchKind.brave.id
        app.settings.mem = MemSettings(on: true, url: "https://mem.example.org")
    }

    /// Every mail server is a stand-in on this Mac, at these ports for IMAP and SMTP and without TLS.
    nonisolated static let mail: (imap: NWEndpoint.Port, smtp: NWEndpoint.Port)? = {
        guard let p = env["CABOOSE_MAIL_PORTS"]?.split(separator: ":").compactMap({ NWEndpoint.Port(String($0)) }), p.count == 2 else { return nil }
        return (p[0], p[1])
    }()

    /// A stand-in for the speech model: one small file of words, which is what it hears each time.
    static let words = "How long is the platform?"
    /// A stand-in phone with this many GB of memory, for the screens where EarFit says no.
    static var earMemory: UInt64? { env["CABOOSE_EAR_GB"].flatMap(UInt64.init).map { $0 * 1_000_000_000 } }
    /// The stand-in speech model downloads and then fails to start, as a model that cannot run on this phone does.
    static var earStartFails: Bool { env["CABOOSE_EAR_START_FAIL"] != nil }
    static var ear: EarModel? {
        let fails = earStartFails
        return env["CABOOSE_EAR_URL"].map { at in
            EarModel(base: at, files: [EarFile(name: "words.txt", size: Int64(words.utf8.count), sha256: EarFiles.hex(SHA256.hash(data: Data(words.utf8))))]) { dir in
                if fails { throw EarFault(text: PhoneEar.failed) }
                return try Words(text: String(contentsOf: dir.appending(path: "words.txt"), encoding: .utf8))
            }
        }
    }
    private nonisolated final class Words: EarEngine {
        let text: String
        init(text: String) { self.text = text }
        func hear(_ pcm: [Int16]) -> String { text }
    }

    @MainActor
    static func seedPictures(_ app: AppModel, router: Router) {
        guard let mode = pictureSeed, ["pictures", "thing", "paper", "relooked", "add", "add_nosee"].contains(mode) else { return }
        let url = "http://127.0.0.1:1/", sees = mode != "add_nosee"
        app.settings.servers = [ModelServer(id: ModelServer.first, url: url, name: "Roundhouse")]
        app.settings.out = false; app.greeting = false; app.settings.jobs["chat"] = JobPick(server: ModelServer.first, model: "chat-a")
        app.states.set(url, list: ModelList(models: [ServerModel(id: "chat-a", vision: sees)], url: url)); app.states.set(url, link: .ok)
        if let look = env["CABOOSE_SEED_THEME"]?.lowercased(), let l = Settings.Look(rawValue: look) { app.settings.look = l }
        let ctx = app.store.context, now = Date.now
        for old in app.store.everyFolder { ctx.delete(old) }
        try? FileManager.default.removeItem(at: FolderFiles.folder(app.store))
        func draw(_ paper: Bool) -> Data {
            let format = UIGraphicsImageRendererFormat(); format.scale = 1
            return UIGraphicsImageRenderer(size: CGSize(width: 720, height: 540), format: format).jpegData(withCompressionQuality: 0.9) { c in
                UIColor(red: 0.69, green: 0.52, blue: 0.35, alpha: 1).setFill(); c.fill(CGRect(x: 0, y: 0, width: 720, height: 540))
                if paper {
                    UIColor(red: 0.97, green: 0.96, blue: 0.92, alpha: 1).setFill(); c.fill(CGRect(x: 100, y: 40, width: 520, height: 460))
                    let attrs: [NSAttributedString.Key: Any] = [.font: UIFont.systemFont(ofSize: 26), .foregroundColor: UIColor(white: 0.15, alpha: 1)]
                    for (i, line) in ["Dear customer,", "Your claim KL-4471902 is open.", "An assessor will call this week."].enumerated() {
                        (line as NSString).draw(at: CGPoint(x: 140, y: 100 + i * 50), withAttributes: attrs)
                    }
                } else {
                    UIColor(red: 0.58, green: 0.43, blue: 0.27, alpha: 1).setFill(); c.fill(CGRect(x: 0, y: 330, width: 720, height: 210))
                    UIColor(red: 0.44, green: 0.30, blue: 0.19, alpha: 1).setFill()
                    for r in [CGRect(x: 260, y: 180, width: 140, height: 26), CGRect(x: 260, y: 180, width: 18, height: 210), CGRect(x: 382, y: 180, width: 18, height: 210), CGRect(x: 252, y: 330, width: 156, height: 26)] { c.fill(r) }
                    c.cgContext.setStrokeColor(UIColor(red: 0.33, green: 0.23, blue: 0.15, alpha: 1).cgColor); c.cgContext.setLineWidth(8)
                    for (a, b) in [(CGPoint(x: 270, y: 356), CGPoint(x: 240, y: 440)), (CGPoint(x: 392, y: 356), CGPoint(x: 420, y: 436))] { c.cgContext.move(to: a); c.cgContext.addLine(to: b) }
                    c.cgContext.strokePath()
                }
            }
        }
        let f = Folder(name: "Repair", at: now); f.state = .kept; f.said = Folder.none; f.checked = now
        ctx.insert(f); app.store.number(f)
        if mode == "add" || mode == "add_nosee" { try? ctx.save(); app.folders.addPaper = f.id; router.path = [.folder(f.id)]; return }
        var parent = FolderMail()
        parent.id = f.numbered(); parent.place = .inside; parent.read = true; parent.readAt = now; parent.filed = now
        parent.sender = "office@kestrel-laptops.example"; parent.name = "Kestrel Laptops"; parent.subject = "Photo of the chair"; parent.at = now
        func paper(_ name: String, _ data: Data) -> FolderMail {
            var p = FolderPapers.of(parent, name, try? FolderFiles.put(app.store, data, "image/jpeg"), nil, now: now)
            p.id = f.numbered(); p.filed = now; p.read = true; p.readAt = now; p.reader = .server
            return p
        }
        let chairData = draw(false)
        var chair = paper("IMG_4471.jpg", chairData)
        chair.photoKind = PhotoLook.thing; chair.shows = "A chair with a broken leg on a wooden table."; chair.text = mode == "relooked" ? "re. m. > Al" : ""; chair.lookedAt = now
        if mode == "relooked" { chair.photoBy = PhotoLook.byOld }
        var letter = paper("IMG_4472.jpg", draw(true))
        letter.photoKind = PhotoLook.paper; letter.title = "Claim letter from Harbour Insurance"
        letter.text = "Dear customer,\nYour claim KL-4471902 is open.\nAn assessor will call this week."
        var unsure = paper("IMG_4473.jpg", chairData)
        unsure.photoKind = PhotoLook.unsure; unsure.shows = "A blurry photo of a receipt or a label."; unsure.text = ""; unsure.lookedAt = now
        f.mails = [parent, chair, letter, unsure]; try? ctx.save()
        router.path = mode == "thing" ? [.folder(f.id), .mail(FolderPlace(folder: f.id, mail: chair.id))] : mode == "paper" ? [.folder(f.id), .mail(FolderPlace(folder: f.id, mail: letter.id))] : [.folder(f.id)]
    }

    /// Seeds an invented folder with two papers, and a chat with a photo, a file and a letter card, for the pages that show private papers
    /// (`CABOOSE_SEED_PRIVATE=folder|chat|files`). With `-on` after it they are private already, all but the second paper of the folder;
    /// with `-facts` the first one also has an expense and a term.
    @MainActor
    static func seedPrivate(_ app: AppModel, router: Router) {
        guard let mode = privateSeed else { return }
        if let look = env["CABOOSE_SEED_THEME"]?.lowercased(), let l = Settings.Look(rawValue: look) { app.settings.look = l }
        if lockMode == "off" { app.settings.lockOn = false }
        if !app.ready { app.settings.servers = [ModelServer(url: "http://127.0.0.1:1", name: "Example AI")]; app.settings.out = false }
        app.greeting = false
        let ctx = app.store.context, zone = TimeZone.current, today = Day(.now, zone), contract = "Work contract, Nordlicht Werke", inner = "Probezeit sechs Monate"
        for old in app.store.everyFolder { ctx.delete(old) }
        func pdf(_ title: String, _ pages: Int) -> Data {
            UIGraphicsPDFRenderer(bounds: CGRect(x: 0, y: 0, width: 595, height: 842)).pdfData { c in
                for _ in 0..<pages { c.beginPage(); for (n, l) in ["Nordlicht Werke", title, "Beispielstadt"].enumerated() { (l as NSString).draw(at: CGPoint(x: 60, y: 70 + n * 40), withAttributes: [.font: UIFont.systemFont(ofSize: 22)]) } }
            }
        }
        let f = Folder(name: "New job", at: .now); f.state = .kept; f.said = Folder.none
        ctx.insert(f); app.store.number(f)
        func paper(_ name: String, _ ago: Int, _ pages: Int) -> FolderMail {
            let at = Moment(today.plus(days: -ago), 600).date(zone)
            var p = FolderPapers.added(.document, name, try? FolderFiles.put(app.store, pdf(name, pages), PaperFile.pdf), now: at, text: "\(name)\n\(inner)")
            p.id = f.numbered(); p.place = .inside; p.read = true; p.readAt = at
            return p
        }
        let work = paper(contract, 3, 2)
        f.mails = [work, paper("Welcome letter, Nordlicht Werke", 6, 1)]
        var trial = FolderEntry(kind: .deadline, words: "Trial period ends", quote: inner, mail: work.id, at: work.at); trial.id = f.numbered(); trial.value = "2027-06-30"
        f.entries = [trial]
        if mode.contains("facts") {
            var paid = FolderEntry(kind: .money, label: "paid", words: "Moving van", value: "80.00 EUR", quote: inner, mail: work.id, at: work.at); paid.id = f.numbered()
            var term = FolderEntry(kind: .term, label: "Trial period", words: "Trial period", value: "Six months", quote: inner, mail: work.id, at: work.at); term.id = f.numbered()
            term.plan = TermFact(agreementKind: "work", agreementId: "NW-2207", parties: "Nordlicht Werke", topic: "duration", label: "Trial period", summary: "Six months", quote: inner).text
            f.entries += [paid, term]
        }
        f.settle(zone)
        let chat = Chat(title: "New job", system: "")
        ctx.insert(chat)
        func add(_ e: Entry) { e.order = chat.entries.count; ctx.insert(e); e.chat = chat }
        let size = CGSize(width: 1_000, height: 750), format = UIGraphicsImageRendererFormat(); format.scale = 1; format.opaque = true
        let jpeg = UIGraphicsImageRenderer(size: size, format: format).jpegData(withCompressionQuality: 0.9) { c in
            UIColor.white.setFill(); c.fill(CGRect(origin: .zero, size: size))
            for (n, l) in ["Nordlicht Werke", "Work contract", "Beispielstadt"].enumerated() { (l as NSString).draw(at: CGPoint(x: 80, y: 90 + n * 90), withAttributes: [.font: UIFont.systemFont(ofSize: 44)]) }
        }
        let photo = Entry(order: 0, role: .user, text: "What is the notice period?", file: try? app.store.keep(jpeg, as: "jpg")); add(photo)
        let file = Attached(order: 0, name: "Contract.pdf", text: FileText(lines: "Work contract\n\(inner)")); ctx.insert(file); file.entry = photo
        add(Entry(order: 0, role: .assistant, text: "It is four weeks to the end of a month."))
        let letter = pdf("Welcome letter", 1), card = Entry(order: 0, role: .assistant, kind: .letter, text: "")
        var note = LetterNote(letter: Letter(sender: "Nordlicht Werke", date: today.plus(days: -3).iso, country: "DE", says: "It asks for the form.", items: [LetterItem(kind: .todo, words: "Send the form back", value: today.plus(days: 26).iso, quote: "Bitte antworten Sie.")]))
        note.files = (try? app.store.keep(letter, as: "pdf")).map { [$0] } ?? []; card.letter = note; add(card)
        if mode.hasSuffix("-on") {
            let p = app.store.privates
            p.say([p.key(work), PrivatePapers.key(jpeg), p.key(file), PrivatePapers.key(letter)].compactMap(\.self), true)
        }
        try? ctx.save()
        router.path = mode.hasPrefix("chat") ? [.chat(router.model(chat))] : mode.hasPrefix("files") ? [.files] : [.folder(f.id)]
    }

    /// Seeds invented folders for the tidy-folder UI tests and screenshots (`CABOOSE_SEED_TIDY=move|pick|join|tidy|tidy-question|new|new-trip|new-health|new-closed`).
    @MainActor
    static func seedTidy(_ app: AppModel, router: Router) {
        guard let mode = tidySeed, ["move", "pick", "join", "tidy", "tidy-question", "receipts", "chat", "empty", "new", "new-trip", "new-health", "new-closed", "mail", "mail-shopping"].contains(mode) else { return }
        if let look = env["CABOOSE_SEED_THEME"]?.lowercased(), let l = Settings.Look(rawValue: look) { app.settings.look = l }
        if !app.ready, env["CABOOSE_SERVER_URL"] == nil {
            app.settings.servers = [ModelServer(url: "http://127.0.0.1:1", name: "Example AI")]
            app.settings.out = false
        }
        app.greeting = env["CABOOSE_SERVER_URL"] != nil
        let ctx = app.store.context
        let zone = TimeZone.current
        for old in app.store.everyFolder { ctx.delete(old) }
        try? ctx.save()
        let now = Date.now
        func folder(_ name: String, state: Folder.State = .kept, created: Date = Date.now.addingTimeInterval(-5)) -> Folder {
            let f = Folder(name: name, at: created); f.state = state; f.said = Folder.none; f.checked = now
            ctx.insert(f); app.store.number(f)
            return f
        }
        func date(_ iso: String) -> Date { ISO8601DateFormatter().date(from: iso) ?? now }
        func mail(_ id: Int, _ folder: Folder, _ from: String, _ name: String, _ subject: String, _ iso: String, _ msg: String, _ text: String, _ number: String = "") -> FolderMail {
            var m = FolderMail(id: id, box: 1, uid: id, messageId: msg, sender: from, name: name, subject: subject, at: date(iso), text: text, fits: .yes, number: number, place: .inside, read: true, readAt: date(iso).addingTimeInterval(1), filed: date(iso).addingTimeInterval(1))
            m.place = .inside
            return m
        }
        func saver(_ f: Folder, _ mails: [FolderMail], _ entries: [FolderEntry]) { f.mails = mails; f.entries = entries; try? ctx.save() }
        switch mode {
        case "empty":
            break
        // A folder of each kind with nothing in it. The ordinary one has a long name.
        case "new", "new-trip", "new-health", "new-closed":
            let f = folder(mode == "new-trip" ? "Winter trip to Kornmark" : mode == "new-health" ? HealthWords.yourHealth : mode == "new" ? "Kitchen repair with the landlord and the insurance of the building" : "Bike", state: mode == "new-closed" ? .closed : .kept)
            f.kindName = mode == "new-trip" ? Folder.tripKind : mode == "new-health" ? Folder.healthKind : ""
            try? ctx.save()
            router.path = [.folder(f.id)]
        // An empty folder and a mailbox, which is the stand-in of `CABOOSE_MAIL_PORTS`.
        case "mail", "mail-shopping":
            for b in app.mail.all { app.mail.remove(b) }
            var b = Mailbox("mara@post.example", Provider(name: "Post", imap: "imap.example.com", smtp: "smtp.example.com"), user: "mara@post.example")
            b.read = true
            _ = try? app.mail.keep(b, "abcdefghijklmnop")
            let f = mode == "mail" ? folder("Tejo in January") : app.shop.openOrCreateShopping()
            try? ctx.save()
            router.path = [.folder(f.id)]
        case "move":
            let papers = folder("Car papers"), car = folder("Car service", created: now.addingTimeInterval(-9))
            _ = folder("Old taxi papers", state: .closed, created: now.addingTimeInterval(-20))
            let garage = mail(1, papers, "service@garage-nordlicht.example", "Garage Nordlicht", "Service due for CA-8841", "2026-12-10T09:00:00Z", "<garage@nordlicht.example>", "Your car CA-8841 is due for service at the garage in Lyon.")
            let carMail = mail(4, car, "service@garage-nordlicht.example", "Garage Nordlicht", "Booking CA-8841", "2026-12-01T09:00:00Z", "<car@nordlicht.example>", "We booked your car CA-8841 for service.", "CA-8841")
            let n1 = FolderEntry(id: papers.numbered(), kind: .number, label: "booking", words: "Booking number", value: "CA-8841", quote: "Your car CA-8841 is due for service at the garage in Lyon.", mail: garage.id, at: date("2026-12-10T09:00:00Z"))
            let n2 = FolderEntry(id: car.numbered(), kind: .number, label: "booking", words: "Booking number", value: "CA-8841", quote: "We booked your car CA-8841 for service.", mail: carMail.id, at: date("2026-12-01T09:00:00Z"))
            var step = FolderEntry(id: car.numbered(), kind: .step, words: "Garage Nordlicht services the car", due: "2026-12-21", quote: "We booked your car CA-8841 for service.", mail: carMail.id, at: date("2026-12-01T09:00:00Z"))
            step.yours = false
            saver(papers, [garage], [n1])
            saver(car, [carMail], [n2, step])
            router.path = [.folder(papers.id)]
        case "tidy", "tidy-question":
            let trip = folder("Trip to Lyon"), car = folder("Car service", created: now.addingTimeInterval(-9))
            _ = folder("Old taxi papers", state: .closed, created: now.addingTimeInterval(-20))
            let garage = mail(1, trip, "service@garage-nordlicht.example", "Garage Nordlicht", "Service due for CA-8841", "2026-12-10T09:00:00Z", "<garage@nordlicht.example>", "Your car CA-8841 is due for service at the garage in Lyon.")
            let taxi = mail(2, trip, "receipts@taxis-lyon.example", "Taxis Lyon", "Your ride receipt", "2026-11-02T09:30:00Z", "<taxi@taxis.example>", "Thank you for riding with Taxis Lyon on 2 November 2026. Total paid: 18.40 EUR.")
            let hotel = mail(3, trip, "desk@hotel-rivage.example", "Hotel Rivage", "Booking LY-20418", "2026-12-05T08:00:00Z", "<hotel@rivage.example>", "Hotel Rivage, Lyon. Check-in 12 March \(tidySpring), check-out 16 March \(tidySpring). Total paid: 410.00 EUR.")
            let carMail = mail(4, car, "service@garage-nordlicht.example", "Garage Nordlicht", "Booking CA-8841", "2026-12-01T09:00:00Z", "<car@nordlicht.example>", "We booked your car CA-8841 for service.", "CA-8841")
            var e1 = FolderEntry(id: trip.numbered(), kind: .plan, words: "Hotel Rivage", value: "\(tidySpring)-03-12T15:00", quote: "Check-in 12 March \(tidySpring), check-out 16 March \(tidySpring).", mail: hotel.id, at: date("2026-12-05T08:00:00Z"))
            e1.plan = Leg(type: Leg.stay, name: "Hotel Rivage", from: TripSpot(name: "Lyon", code: "LYS", zone: "Europe/Paris"), end: "\(tidySpring)-03-16T11:00").text
            var returnTrain = FolderEntry(id: trip.numbered(), kind: .plan, words: "Train home", value: "\(tidySpring)-03-16T18:00", quote: "Train home on 16 March \(tidySpring) at 18:00.", mail: 0, at: date("2026-12-10T08:00:00Z"))
            returnTrain.plan = Leg(type: Leg.train, number: "T1", from: TripSpot(name: "Lyon", code: "LYS", zone: "Europe/Paris"), to: TripSpot(name: "Paris", code: "PAR"), end: "\(tidySpring)-03-16T22:00").text
            var e2 = FolderEntry(id: trip.numbered(), kind: .money, label: "paid", words: "Hotel Rivage", value: "410.00 EUR", quote: "Total paid: 410.00 EUR.", mail: hotel.id, at: date("2026-12-05T08:00:00Z"))
            e2.plan = FolderExpenses.encodeInfo(ExpenseInfo(day: "\(tidySpring)-03-12", merchant: "Hotel Rivage"))
            let e3 = FolderEntry(id: trip.numbered(), kind: .number, label: "booking", words: "Booking number", value: "CA-8841", quote: "Your car CA-8841 is due for service at the garage in Lyon.", mail: garage.id, at: date("2026-12-10T09:00:00Z"))
            let e4 = FolderEntry(id: trip.numbered(), kind: .event, words: "Called the garage", quote: "I called the garage today", mail: 0, message: UUID(), at: date("2026-12-14T10:00:00Z"), fix: .mine, fixed: date("2026-12-14T10:00:00Z"))
            let c1 = FolderEntry(id: car.numbered(), kind: .number, label: "booking", words: "Booking number", value: "CA-8841", quote: "We booked your car CA-8841 for service.", mail: carMail.id, at: date("2026-12-01T09:00:00Z"))
            var c2 = FolderEntry(id: car.numbered(), kind: .step, words: "Garage Nordlicht services the car", due: tidyDue, quote: "We booked your car CA-8841 for service.", mail: carMail.id, at: date("2026-12-01T09:00:00Z"))
            c2.yours = false
            saver(trip, [garage, taxi, hotel], [e1, returnTrain, e2, e3, e4])
            saver(car, [carMail], [c1, c2])
            if mode == "tidy-question" {
                let chat = Chat(title: "Tidy my folders", system: "")
                chat.folder = trip.id
                ctx.insert(chat)
                let q = Entry(order: 0, role: .user, text: "Tidy up my folders")
                q.chat = chat; ctx.insert(q)
                let card = Entry(order: 1, role: .assistant, kind: .folder, text: FolderTool.tidyCard(2))
                card.chat = chat; ctx.insert(card)
                try? ctx.save()
                router.asking(trip.id).pending = chat.id
            }
            router.path = [.folder(trip.id)]
        case "pick":
            let wash = folder("Washing machine"), car = folder("Car service", created: now.addingTimeInterval(-9))
            let a = mail(1, wash, "orders@appliance.example", "Appliance Shop", "Order 30-118, washer", "2026-12-01T09:00:00Z", "<a1@appliance.example>", "Order 30-118: washer.", "30-118")
            let b = mail(2, wash, "orders@appliance.example", "Appliance Shop", "Delivery slot for 30-118", "2026-12-02T09:00:00Z", "<a2@appliance.example>", "Delivery of order 30-118 on Friday.", "30-118")
            let c = mail(3, wash, "orders@appliance.example", "Appliance Shop", "Order 30-207, dryer", "2026-12-10T09:00:00Z", "<b1@appliance.example>", "Order 30-207: dryer.", "30-207")
            let d = mail(4, wash, "orders@appliance.example", "Appliance Shop", "Delivery slot for 30-207", "2026-12-11T09:00:00Z", "<b2@appliance.example>", "Delivery of order 30-207 on Monday.", "30-207")
            let carMail = mail(5, car, "service@garage-nordlicht.example", "Garage Nordlicht", "Booking CA-8841", "2026-12-01T09:00:00Z", "<car@nordlicht.example>", "We booked your car CA-8841 for service.", "CA-8841")
            let n1 = FolderEntry(id: wash.numbered(), kind: .number, label: "order", words: "Order number", value: "30-118", quote: "Order 30-118: washer.", mail: a.id, at: date("2026-12-01T09:00:00Z"))
            let n2 = FolderEntry(id: wash.numbered(), kind: .number, label: "order", words: "Order number", value: "30-207", quote: "Order 30-207: dryer.", mail: c.id, at: date("2026-12-10T09:00:00Z"))
            saver(wash, [a, b, c, d], [n1, n2]); saver(car, [carMail], [])
            router.path = [.folder(wash.id)]
        case "join":
            let wash = folder("Washing machine", created: now.addingTimeInterval(-20)), other = folder("New washing machine", created: now.addingTimeInterval(-9))
            _ = folder("Dryer claim", created: now.addingTimeInterval(-3))
            let m1 = mail(1, wash, "help@shop.example", "Shop", "Claim KL-4471", "2026-12-01T09:00:00Z", "<wash1@shop.example>", "Your claim KL-4471 is open.", "KL-4471")
            let m2 = mail(2, other, "help@shop.example", "Shop", "Repair visit for KL-4471", "2026-12-02T09:00:00Z", "<wash2@shop.example>", "A repair visit is booked for claim KL-4471.", "KL-4471")
            let n1 = FolderEntry(id: wash.numbered(), kind: .number, label: "case", words: "Case number", value: "KL-4471", quote: "Your claim KL-4471 is open.", mail: m1.id, at: date("2026-12-01T09:00:00Z"))
            let n2 = FolderEntry(id: other.numbered(), kind: .event, words: "Repair visit booked", quote: "A repair visit is booked for claim KL-4471.", mail: m2.id, at: date("2026-12-02T09:00:00Z"))
            saver(wash, [m1], [n1]); saver(other, [m2], [n2])
            router.path = [.folder(wash.id)]
        case "receipts":
            let trip = folder("Trip to Lyon")
            let hotel = mail(1, trip, "desk@hotel-rivage.example", "Hotel Rivage", "Booking LY-20418", "2026-12-05T08:00:00Z", "<hotel@rivage.example>", "Hotel Rivage, Lyon. Check-in 12 December 2026, check-out 16 December 2026. Total paid: 410.00 EUR.")
            var e1 = FolderEntry(id: trip.numbered(), kind: .plan, words: "Hotel Rivage", value: "2026-12-12T15:00", quote: "Check-in 12 December 2026, check-out 16 December 2026.", mail: hotel.id, at: date("2026-12-05T08:00:00Z"))
            e1.plan = Leg(type: Leg.stay, name: "Hotel Rivage", from: TripSpot(name: "Lyon", code: "LYS", zone: "Europe/Paris"), end: "2026-12-16T11:00").text
            var returnTrain = FolderEntry(id: trip.numbered(), kind: .plan, words: "Train home", value: "2026-12-16T18:00", quote: "Train home on 16 December 2026 at 18:00.", mail: 0, at: date("2026-12-10T08:00:00Z"))
            returnTrain.plan = Leg(type: Leg.train, number: "T1", from: TripSpot(name: "Lyon", code: "LYS", zone: "Europe/Paris"), to: TripSpot(name: "Paris", code: "PAR"), end: "2026-12-16T22:00").text
            var told = trip.told
            told.receipts = [ReceiptOffer(box: 1, uid: 9, messageId: "<taxi@taxis-lyon.example>", subject: "Your ride receipt", sender: "receipts@taxis-lyon.example", senderName: "Taxis Lyon", at: date("2026-12-14T21:15:00Z"), amount: "18.40 EUR")]
            trip.told = told
            saver(trip, [hotel], [e1, returnTrain])
            router.path = [.folder(trip.id)]
        case "chat":
            let trip = folder("Trip to Lyon"), car = folder("Car service", created: now.addingTimeInterval(-9))
            let garage = mail(1, trip, "service@garage-nordlicht.example", "Garage Nordlicht", "Service due for CA-8841", "2026-12-10T09:00:00Z", "<garage@nordlicht.example>", "Your car CA-8841 is due for service.")
            let carMail = mail(4, car, "service@garage-nordlicht.example", "Garage Nordlicht", "Booking CA-8841", "2026-12-01T09:00:00Z", "<car@nordlicht.example>", "We booked your car CA-8841 for service.", "CA-8841")
            saver(trip, [garage], []); saver(car, [carMail], [])
            let chat = Chat(title: "Tidy my folders", system: "")
            ctx.insert(chat)
            let q = Entry(order: 0, role: .user, text: "Tidy up my folders")
            let a = Entry(order: 1, role: .assistant, text: "The list is shown to you. Nothing changed.")
            let tidyCard = Entry(order: 2, role: .assistant, kind: .folder, text: FolderTool.tidyCard(2))
            let q2 = Entry(order: 3, role: .user, text: "Move the garage mail to Car service")
            let a2 = Entry(order: 4, role: .assistant, text: "Moved to Car service.")
            let moveReceipt = FolderReceipt(folder: trip.id, action: "move", mails: [garage.id], oldMails: trip.mails, mailTitle: "Service due for CA-8841",
                move: FolderMoveReceipt(from: trip.id, to: car.id, fromName: trip.shown, toName: car.shown,
                    oldFrom: FolderMoveSide(trip), oldTo: FolderMoveSide(car), createdTo: false, removedTo: false))
            let moveCard = Entry(order: 5, role: .assistant, kind: .folder, text: FolderSlip(trip.id, receipt: moveReceipt).text)
            for e in [q, a, tidyCard, q2, a2, moveCard] { e.chat = chat; ctx.insert(e) }
            try? ctx.save()
            router.path = [.chat(router.model(chat))]
        default: break
        }
    }

    /// A stand-in for Google at this address, for backups to Google Drive.
    nonisolated static let drive = env["CABOOSE_DRIVE"]

    private static let shots = (env["CABOOSE_CAMERA"] ?? "").split(separator: ":").compactMap { try? Data(contentsOf: URL(filePath: String($0))) }
    /// What the camera of the chat photographs.
    static let pages = shots.compactMap { UIImage(data: $0) }
    /// A picture from a file in place of the camera, and whether the sheet that explains it was answered.
    static let camera = shots.first.map { LookStill($0) }
    static var cameraAsked = false

    private static var voices = env["CABOOSE_MIC_WAV"]?.split(separator: ":").map { URL(filePath: String($0)) }
    static var speaksForMicrophone: Bool { voices != nil }
    /// How long the person takes to say each of them, as a person would: the screen tests see Live listen in that time.
    private static let speaking = Duration.seconds(2)
    /// A simulator without a microphone hears these WAV files, one for each turn, and then silence.
    static func hear() async throws -> Data? {
        guard let next = voices?.first else {
            let (never, kept) = AsyncStream<Never>.makeStream()
            for await _ in never {}
            withExtendedLifetime(kept) {}
            throw CancellationError()
        }
        try await Task.sleep(for: speaking)
        voices?.removeFirst()
        return try Data(contentsOf: next)
    }
}

/// Takes a seeded scroll view to `Debug.pageSpot`. It goes there again each time the content grows, as rows are laid out late, until a finger
/// moves it. A part that is not in this scroll view is left alone, so a page and the sheet over it can both carry it.
private struct SeedScroll: ViewModifier {
    let reader: ScrollViewProxy
    @State private var spot = Debug.pageSpot

    func body(content: Content) -> some View {
        content
            .onScrollGeometryChange(for: CGFloat.self) { $0.contentSize.height } action: { _, _ in go() }
            .onScrollPhaseChange { _, now in if now == .interacting { spot = nil } }
            .task { go() }
    }

    private func go() { if let spot { reader.scrollTo(spot.id, anchor: spot.anchor) } }
}

extension View {
    /// Opens this scroll view where `CABOOSE_SEED_SCROLL` says. The parts it can name carry that id, and `end` is the id of the whole content.
    func seedScroll() -> some View { ScrollViewReader { self.modifier(SeedScroll(reader: $0)) } }
}
#endif
