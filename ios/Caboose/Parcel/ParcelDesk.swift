import CoreGraphics
import Foundation
import Synchronization
import UIKit
import UserNotifications

/// The parcels with their pictures by name, for the locked backup.
nonisolated struct ParcelCopy: Codable, Sendable { var parcels: [Parcel], pictures: [String: String]? }

/// A picture with a code in it, and what the reader of the phone read there. `poor`: too small or too blurred to be shown to a scanner as it is.
nonisolated struct CodePicture: Sendable { let bytes: Data, value: String, format: String, raw: Data, poor: Bool }

/// Finds the code for the pick-up among the pictures of a mail, on the phone and without a model.
nonisolated enum ParcelCode {
    private static let small = 240, digits = Finder(#"\d{6,}"#)
    private static func link(_ v: String) -> Bool { v.lowercased().hasPrefix("http") }

    /// The code of the pictures `l`: the one that holds the number, else one that is no address, else an address with a long number in it. A link to an app or a site is none.
    @concurrent static func readAll(_ l: [Data]) async -> [CodePicture] { l.compactMap(read) }
    static func pick(from l: [CodePicture], number: String, onlyNamed: Bool = false) -> CodePicture? {
        func named(_ c: CodePicture) -> Bool { !number.isEmpty && ParcelRead.flat(c.value).localizedCaseInsensitiveContains(number) }
        func rank(_ c: CodePicture) -> Int { named(c) ? 0 : link(c.value) ? 2 : 1 }
        return l.filter { (!link($0.value) || digits.hit($0.value)) && (!onlyNamed || named($0)) }.enumerated().min { (rank($0.element), $0.offset) < (rank($1.element), $1.offset) }?.element
    }
    @concurrent static func pick(_ l: [Data], number: String) async -> CodePicture? { pick(from: await readAll(l), number: number) }

    static func read(_ bytes: Data) -> CodePicture? {
        guard let source = CGImageSourceCreateWithData(bytes as CFData, nil),
              let image = CGImageSourceCreateThumbnailAtIndex(source, 0, [kCGImageSourceCreateThumbnailFromImageAlways: true, kCGImageSourceThumbnailMaxPixelSize: 2_400, kCGImageSourceCreateThumbnailWithTransform: true] as CFDictionary) else { return nil }
        let w = image.width, h = image.height
        // A small code without a white edge is read when it is larger and has one.
        let by = min(w, h) < 400 ? 3 : 1, edge = 24
        guard let ctx = CGContext(data: nil, width: w * by + 2 * edge, height: h * by + 2 * edge, bitsPerComponent: 8, bytesPerRow: 0, space: CGColorSpaceCreateDeviceRGB(), bitmapInfo: CGImageAlphaInfo.noneSkipLast.rawValue) else { return nil }
        ctx.setFillColor(CGColor(gray: 1, alpha: 1)); ctx.fill(CGRect(x: 0, y: 0, width: w * by + 2 * edge, height: h * by + 2 * edge))
        ctx.interpolationQuality = .none
        ctx.draw(image, in: CGRect(x: edge, y: edge, width: w * by, height: h * by))
        guard let on = ctx.makeImage(), case let hits = TravelCodeScanner.scan(image: on, all: true), let hit = hits.first else { return nil }
        // With two codes in one picture nobody can say which is meant, so the picture is shown as it is.
        let square = hit.format == TravelCodeFormat.qr || hit.format == TravelCodeFormat.aztec
        return CodePicture(bytes: bytes, value: hits.map(\.value).joined(separator: " "), format: hit.format, raw: hits.count == 1 ? hit.raw : Data(), poor: square && hits.count == 1 && (hit.blurry || min(w, h) < small))
    }
}

/// The one picture that a mail only links to.
nonisolated enum ParcelLink {
    private static let most = 2_000_000, steps = 5

    /// Whether the way from `from` to `to` is followed. Another host would learn of the phone too, so that takes a tap.
    static func follows(_ from: String, _ to: String, tapped: Bool) -> Bool {
        guard let a = URL(string: from)?.host()?.lowercased(), let u = URL(string: to), let b = u.host()?.lowercased() else { return false }
        return u.scheme?.lowercased() == "https" && (tapped || a == b)
    }
    private final class Way: NSObject, URLSessionTaskDelegate {
        let tapped: Bool
        private let count = Mutex(0)
        init(_ tapped: Bool) { self.tapped = tapped }
        func urlSession(_ session: URLSession, task: URLSessionTask, willPerformHTTPRedirection r: HTTPURLResponse, newRequest n: URLRequest, completionHandler: @escaping @Sendable (URLRequest?) -> Void) {
            let step = count.withLock { $0 += 1; return $0 }
            completionHandler(step < ParcelLink.steps && ParcelLink.follows(r.url?.absoluteString ?? "", n.url?.absoluteString ?? "", tapped: tapped) ? n : nil)
        }
    }
    /// Loads `url`. Only over https, without a cookie or a name of the person. A test puts its own `types`.
    @concurrent static func load(_ url: String, tapped: Bool, types: [AnyClass]? = nil) async -> Data? {
        guard let u = URL(string: url), u.scheme?.lowercased() == "https" else { return nil }
        let c = URLSessionConfiguration.ephemeral
        c.httpShouldSetCookies = false; c.httpCookieAcceptPolicy = .never; c.timeoutIntervalForRequest = 20; c.timeoutIntervalForResource = 20
        if let types { c.protocolClasses = types }
        let session = URLSession(configuration: c, delegate: Way(tapped), delegateQueue: nil)
        defer { session.finishTasksAndInvalidate() }
        var r = URLRequest(url: u)
        r.setValue("image/*", forHTTPHeaderField: "Accept")
        guard let (bytes, answer) = try? await session.bytes(for: r), (answer as? HTTPURLResponse)?.statusCode == 200, answer.expectedContentLength <= Int64(most) else { return nil }
        var out = Data()
        do { for try await b in bytes { out.append(b); if out.count > most { return nil } } } catch { return nil }
        return out
    }
}

/// The parcels of the phone, where they are found, and what they say. They lie in the app's own files beside the store, with the pictures of
/// their codes, and nothing of them is logged.
@Observable final class ParcelDesk {
    nonisolated struct Open: Identifiable, Equatable { let id: String; var code = false, mail = false }
    struct Order { let id: String, number: String, parcel: String, shop: String }

    @ObservationIgnored unowned let app: AppModel
    private(set) var all: [Parcel]
    /// The parcel whose page is open, and whether its code or its newest mail is. A notice, a row and the card open it.
    var open: Open?
    @ObservationIgnored private var undo: (id: String, act: () -> Void)?
    /// A test puts its own mailboxes, server and network.
    @ObservationIgnored var boxes: [(box: Mailbox, server: MailBackend)]?
    @ObservationIgnored var ask: ((String, String) async throws -> String)?
    /// Loads the one picture at an address. The second value says that the person tapped for it.
    @ObservationIgnored var fetch: (String, Bool) async -> Data? = { await ParcelLink.load($0, tapped: $1) }
    @ObservationIgnored private var looking = false

    init(_ app: AppModel) {
        self.app = app
        all = (try? Data(contentsOf: Self.folder(app.store).appending(path: "parcels.json"))).flatMap { try? JSONDecoder().decode([Parcel].self, from: $0) } ?? []
    }
    private static func folder(_ store: Store) -> URL { store.home.appending(path: "parcels") }
    private var folder: URL { Self.folder(app.store) }
    var zone: TimeZone { .current }
    var region: String { Locale.current.region?.identifier ?? "" }
    var now: Moment { Moment(app.folders.now(), zone) }
    private var stamp: Int { Int(Date.now.timeIntervalSince1970 * 1000) }
    func one(_ id: String) -> Parcel? { all.first { $0.id == id } }
    func picture(_ p: Parcel) -> Data? { p.picture.isEmpty ? nil : try? Data(contentsOf: folder.appending(path: p.picture)) }

    /// Changes the parcels and brings the lists, the widget and the notices in line.
    func change(quiet: Bool = false, _ by: ([Parcel]) -> [Parcel]) {
        let l = by(all)
        guard l != all else { return }
        all = l
        try? FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        try? JSONEncoder().encode(l).write(to: folder.appending(path: "parcels.json"), options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication])
        let held = Set(l.map(\.picture) + ["parcels.json"])
        for f in (try? FileManager.default.contentsOfDirectory(atPath: folder.path)) ?? [] where !held.contains(f) { try? FileManager.default.removeItem(at: folder.appending(path: f)) }
        guard !quiet else { return }
        AheadBell.home(app, app.folders.now())
        PlannedNotices.soon()
    }
    private func store(_ c: CodePicture) -> String {
        let name = UUID().uuidString
        try? FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        try? c.bytes.write(to: folder.appending(path: name), options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication])
        return name
    }
    private static func with(_ p: Parcel, _ name: String, _ c: CodePicture) -> Parcel {
        var p = p
        p.picture = name; p.raw = c.raw.base64EncodedString(); p.format = c.format; p.poor = c.poor; p.link = ""
        return p
    }

    /// Keeps the parcel of one mail with its code, see `ParcelJoin.add`.
    func keep(_ p: Parcel, _ code: CodePicture?) {
        let name = code.map(store), new = code.map { Self.with(p, name!, $0) } ?? p
        change { ParcelJoin.tidy(ParcelJoin.add($0, new) { UUID().uuidString }, now: stamp) }
        // What nobody took is of no use.
        if let name, !all.contains(where: { $0.picture == name }) { try? FileManager.default.removeItem(at: folder.appending(path: name)) }
    }

    /// What the person says of a parcel. The returned step takes it back.
    @discardableResult func say(_ id: String, _ state: String) -> (() -> Void)? {
        guard let was = one(id) else { return nil }
        change { $0.map { p in var p = p; if p.id == id { p.state = state; p.stateAt = stamp; p.mine = true }; return p } }
        var order: (() -> Void)?
        // Another parcel of the same order that still waits: the order is not there as a whole.
        let more = all.contains { $0.id != id && !was.order.isEmpty && $0.order == was.order && $0.state == Parcel.waiting && !$0.unsure }
        if state == Parcel.picked, !more, let f = UUID(uuidString: was.order), let folder = app.store.folder(f), app.store.shopPage(for: f)?.receivedAt == nil {
            order = app.shop.markReceived(folder)
        }
        let back = { [weak self] in
            order?()
            self?.change { $0.map { p in var p = p; if p.id == id { p.state = was.state; p.stateAt = was.stateAt; p.mine = was.mine }; return p } }
        }
        undo = (id, back)
        return back
    }
    /// The person says that a parcel of an unknown sender is real. From then on it is one like any other. The returned step takes it back.
    @discardableResult func real(_ id: String) -> (() -> Void)? {
        guard let was = one(id), was.unsure, was.state == Parcel.waiting else { return nil }
        change { $0.map { p in var p = p; if p.id == id { p.real = true }; return p } }
        if undo?.id == id { undo = nil }
        return { [weak self] in
            self?.change { $0.map { p in var p = p; if p.id == id, p.state == Parcel.waiting, !p.mine, p.trust == Parcel.unsure { p.real = was.real }; return p } }
        }
    }
    /// The person has the whole `order`, so nothing of it waits any more. The returned step takes that back.
    @discardableResult func received(_ order: UUID, at: Date) -> () -> Void {
        let was = all.filter { $0.order == order.uuidString && $0.state == Parcel.waiting && !$0.unsure }
        let ids = Set(was.map(\.id))
        change { $0.map { p in
            var p = p
            if ids.contains(p.id) { p.state = Parcel.picked; p.stateAt = Int(at.timeIntervalSince1970 * 1000); p.mine = true }
            return p
        } }
        if let undo, ids.contains(undo.id) { self.undo = nil }
        return { [weak self] in self?.put(was) }
    }
    /// The `order` that was received at `at` is not here: the parcels that this closed wait again. The returned step takes that back.
    func notHere(_ order: UUID, at: Date) -> () -> Void {
        // Picked up on a parcel comes a moment before the order is received by it.
        let ms = Int(at.timeIntervalSince1970 * 1000)
        let was = all.filter { $0.order == order.uuidString && $0.state == Parcel.picked && $0.mine && (ms - 10_000...ms).contains($0.stateAt) }
        let ids = Set(was.map(\.id))
        put(was.map { p in var p = p; p.state = Parcel.waiting; p.stateAt = 0; p.mine = false; return p })
        if let undo, ids.contains(undo.id) { self.undo = nil }
        return { [weak self] in self?.put(was) }
    }
    /// Gives the parcels of `was` their states back.
    private func put(_ was: [Parcel]) {
        change { $0.map { p in
            guard let o = was.first(where: { $0.id == p.id }) else { return p }
            var p = p; p.state = o.state; p.stateAt = o.stateAt; p.mine = o.mine
            return p
        } }
    }
    /// Takes back what the person said, also after a restart.
    func back(_ id: String) {
        if let undo, undo.id == id { self.undo = nil; return undo.act() }
        guard let was = one(id) else { return }
        if was.state == Parcel.waiting, !was.mine, was.real, was.trust == Parcel.unsure {
            change { $0.map { p in var p = p; if p.id == id, p.state == Parcel.waiting, !p.mine, p.real, p.trust == Parcel.unsure { p.real = false }; return p } }
            return
        }
        guard was.mine else { return }
        change { $0.map { p in var p = p; if p.id == id { p.state = Parcel.waiting; p.stateAt = 0; p.mine = false }; return p } }
        // Received is taken back too, when it was this parcel that made it so.
        if was.state == Parcel.picked, let f = UUID(uuidString: was.order), let page = app.store.shopPage(for: f), let at = page.receivedAt, at.timeIntervalSince1970 * 1000 >= Double(was.stateAt) - 1 {
            page.receivedAt = nil
            try? app.store.context.save(); app.shop.bump()
        }
    }

    // MARK: A picture that the mail only links to

    /// Loads the linked code of `id`, as the person asked. False when it did not load or holds no code.
    func getCode(_ id: String) async -> Bool {
        guard let p = one(id) else { return false }
        if p.link.isEmpty { return !p.picture.isEmpty }
        guard let d = await fetch(p.link, true), let c = await ParcelCode.pick([d], number: p.number), one(id) != nil else { return false }
        let name = store(c)
        change { $0.map { $0.id == id ? Self.with($0, name, c) : $0 } }
        return true
    }

    // MARK: Orders

    /// The kept orders, each with its order number, its parcel number and the domain of its shop.
    func orders() -> [Order] {
        guard let (shopping, _) = app.store.shoppingFolder() else { return [] }
        return app.store.orderPages(parent: shopping.id).filter { $0.0.state == .kept }.map { f, page in
            Order(id: f.id.uuidString, number: page.number, parcel: ParcelRead.flat(ShopLook.piece(f, page).parcel), shop: page.shop.lowercased())
        }
    }
    /// Joins parcels to orders whose mail brought the number only later.
    func relink() {
        let orders = orders()
        change { $0.map { p in
            guard p.order.isEmpty, !p.number.isEmpty, let o = orders.first(where: { $0.parcel == p.number }) else { return p }
            var p = p
            p.order = o.id; if p.trust == Parcel.likely, !p.relay.isEmpty { p.trust = Parcel.mask }
            return p
        } }
    }

    // MARK: The backup

    /// `codes`: the number that both apps give the folder of an order in a backup.
    func copy() -> ParcelCopy {
        let code = Dictionary(app.store.shelf.map { ($0.id.uuidString, $0.code) }, uniquingKeysWith: { a, _ in a })
        return ParcelCopy(parcels: all.map { p in var p = p; p.order = code[p.order].flatMap { $0 == 0 ? nil : "\($0)" } ?? ""; return p },
                          pictures: Dictionary(all.compactMap { p in picture(p).map { (p.picture, $0.base64EncodedString()) } }, uniquingKeysWith: { a, _ in a }))
    }
    func replace(_ c: ParcelCopy, _ folders: [Folder]) {
        let ids = Dictionary(folders.map { ("\($0.code)", $0.id.uuidString) }, uniquingKeysWith: { a, _ in a }), name = Finder("^[A-Za-z0-9-]{1,64}$")
        let new = c.parcels.map { p in var p = p; p.order = ids[p.order] ?? ""; if !name.hit(p.picture) || c.pictures?[p.picture] == nil { p.picture = "" }; return p }
        change { _ in new }
        for p in new where !p.picture.isEmpty { if let d = c.pictures?[p.picture].flatMap({ Data(base64Encoded: $0) }) { try? d.write(to: folder.appending(path: p.picture), options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication]) } }
    }
}

// MARK: The look

extension ParcelDesk {
    /// How far the first look goes back. No shop keeps a parcel much longer.
    private static let firstDays = 14, keepDealt: TimeInterval = 21 * 86_400, lastKey = "parcel.look.boxes", dealtKey = "parcel.look.dealt"

    /// Looks for mails that say a parcel waits, in every mailbox that may be read, with or without Your shopping. Each mailbox has its own last
    /// look, which counts only when all its mails were read. So one that needs a sign-in or cannot be reached was not looked at, and one that is new
    /// here is looked at as far back as a parcel is kept.
    func look(services: [ParcelService] = ParcelServices.all) async {
        #if DEBUG
        // A test put the mailboxes there. A look would go to the real server of the provider and change the state that the test is about.
        if boxes == nil, Debug.staged { return }
        #endif
        guard !looking, boxes != nil || app.ready && app.shop.hasMailbox else { return }
        looking = true
        defer { looking = false }
        let start = app.folders.now(), all = boxes?.map(\.box) ?? app.mail.all, known = Set(all.map { "\($0.id)" })
        func kept(_ k: String) -> [String: Double] { app.defaults.dictionary(forKey: k) as? [String: Double] ?? [:] }
        var last = kept(Self.lastKey).filter { known.contains($0.key) }, dealt = kept(Self.dealtKey).filter { start.timeIntervalSince1970 - $0.value < Self.keepDealt }
        func deal(_ l: [String]) { for k in l { dealt[k] = start.timeIntervalSince1970 }; app.defaults.set(dealt, forKey: Self.dealtKey) }
        var ask = ask, orders: [Order]?
        for box in all {
            let server = boxes?.first { $0.box.id == box.id }?.server
            guard server != nil || app.mail.desk.reads(box.id) else { continue }
            let since = last["\(box.id)"].map { ShopLook.since(last: Date(timeIntervalSince1970: $0)) } ?? Day(start, zone).plus(days: -Self.firstDays).iso
            let before = Set(dealt.keys)
            var heads: [(mail: Mail, place: String)] = []
            do {
                func read(_ s: MailBackend) async throws {
                    var uids = Set<Int>(), validity = 0
                    for t in ParcelRead.terms { let r = try await s.uids(try ImapSearch.build(text: t, after: since)); validity = r.validity; uids.formUnion(r.uids) }
                    // Of a mail that was dealt with nothing is fetched again.
                    let place = { (uid: Int) in "\(box.id):\(validity):\(uid)" }
                    let new = uids.filter { !before.contains(place($0)) }.sorted(by: >).prefix(200)
                    if !new.isEmpty { heads = try await s.starts(Array(new)).map { ($0, place($0.uid)) } }
                }
                if let server { try await server.session { try await read($0) } } else { try await app.mail.desk.session(box.id) { try await read($0) } }
            } catch { if Task.isCancelled { return }; continue }
            for (head, place) in heads.sorted(by: { ($0.mail.date ?? .distantPast) < ($1.mail.date ?? .distantPast) }) {
                let h = FolderWork.row(box, head)
                if h.own || h.failed || dealt[Self.key(h)] != nil { deal([place]); continue }
                if ask == nil { ask = (try? await app.folders.shortModel())?.ask }
                guard !Task.isCancelled, let ask else { return }
                do {
                    guard let mail = try await (server ?? app.mail.desk.open(box)).get(all: true, head.uid) else { deal([place]); continue }
                    let row = FolderWork.row(box, mail), input = ParcelRead.input(sender: row.sender, subject: row.subject, sent: Moment(row.at, zone).iso, text: row.text, linked: mail.parsed.linked.prefix(12).map(\.near))
                    let (a, twice) = try await Self.answer(row.text + "\n" + row.subject, input, ask)
                    let l = orders ?? self.orders()
                    orders = l
                    if let a { await take(box, mail, row, a, l, services, twice: twice) }
                    // The server was there. Without an answer that can be read the mail is no parcel.
                    deal([place, Self.key(row)])
                } catch { return }
            }
            last["\(box.id)"] = start.timeIntervalSince1970
            app.defaults.set(last, forKey: Self.lastKey)
        }
        relink()
    }
    /// What the model says of one mail, and whether a second look agrees that its parcel is gone. When that finds the parcel still there, the mail
    /// is read once more, since a reminder that was taken for the end of a parcel would lose it.
    static func answer(_ text: String, _ input: String, _ ask: (String, String) async throws -> String) async throws -> (JSON?, Bool) {
        func one(_ system: String) async throws -> JSON? {
            if let a = parse(try await ask(system, input)) { return a }
            return parse(try await ask(system, input))
        }
        guard let a = try await one(ParcelRead.ask) else { return (nil, false) }
        guard ParcelRead.closes(a) else { return (a, false) }
        let now = ParcelRead.now(text, try await one(ParcelRead.check))
        if now == "waits", let b = try await one(ParcelRead.ask), ParcelRead.waits(b) { return (b, false) }
        return (a, !now.isEmpty && now == ParcelRead.said(a))
    }
    private static func key(_ m: FolderMail) -> String { m.messageId.isBlank ? "\(m.box):\(m.uid)" : m.messageId }
    private static func parse(_ s: String) -> JSON? {
        guard let a = s.firstIndex(of: "{"), let b = s.lastIndex(of: "}"), a < b, let j = JSON.parse(String(s[a...b])), j.fields != nil else { return nil }
        return j
    }

    /// Keeps what `answer` says of the mail `m`, as far as the mail and its sender bear it out.
    func take(_ box: Mailbox, _ mail: Mail, _ m: FolderMail, _ answer: JSON, _ orders: [Order], _ services: [ParcelService] = ParcelServices.all, twice: Bool = false) async {
        let atMs = Int(m.at.timeIntervalSince1970 * 1000)
        let accepted = ParcelRead.acceptEntries(m.text + "\n" + m.subject, sender: m.sender, at: atMs, answer, zone: zone, services: services, name: m.name, twice: twice)
        guard !accepted.isEmpty else { return }
        let records = [ParcelMail(account: "\(m.box)", box: "all", uid: m.uid, messageId: m.messageId, at: atMs, sender: m.sender, name: m.name, subject: m.subject)]
        let own = app.mail.all.map { $0.address.lowercased() }, many = accepted.count > 1
        let codes = many && !mail.parsed.pictures.isEmpty ? await ParcelCode.readAll(mail.parsed.pictures) : []
        let linked = Array(mail.parsed.linked.prefix(12))
        var fetched: [String: Data?] = [:]
        for entry in accepted {
            var p = entry.parcel
            let byNumber = orders.first { !p.number.isEmpty && $0.parcel == p.number }
            let order = byNumber ?? (entry.order.isEmpty ? nil : orders.first { $0.number == entry.order })
            let who = Self.sender(box, mail, m, p, orders, fits: byNumber != nil, own: own, services)
            guard who.trust != Parcel.failed else { continue }
            p.order = order?.id ?? ""; p.trust = who.trust; p.relay = who.relay; p.poses = who.poses; p.silent = who.silent; p.forwarded = who.forwarded
            p.mails = records
            if p.state != Parcel.waiting || p.kind == Parcel.neighbour { keep(p, nil); continue }
            let inside = many ? ParcelCode.pick(from: codes, number: p.number, onlyNamed: true) : await ParcelCode.pick(mail.parsed.pictures, number: p.number)
            let n = entry.picture
            let link = inside == nil && (1...max(1, linked.count)).contains(n) && !linked.isEmpty ? linked[n - 1].url : ""
            // Loading a picture tells its site the address of the phone. Through a mask that is what the person hides, so it waits for a tap.
            var got = inside, shownLink = link
            if !link.isEmpty, who.trust == Parcel.checked, who.relay.isEmpty {
                let d: Data?
                if let cached = fetched[link] { d = cached } else { d = await fetch(link, false); fetched.updateValue(d, forKey: link) }
                if let d, let read = await ParcelCode.pick([d], number: p.number) {
                    let flat = ParcelRead.flat(read.value), others = many ? accepted.map(\.parcel.number).filter { !$0.isEmpty && $0 != p.number } : []
                    if many, p.number.isEmpty || !flat.localizedCaseInsensitiveContains(p.number), others.contains(where: { flat.localizedCaseInsensitiveContains($0) }) { shownLink = ""; got = nil }
                    else { got = read }
                }
            }
            p.link = got == nil ? shownLink : ""
            keep(p, got)
        }
    }

    struct Who { var trust = "", relay = "", poses = false, silent = false, forwarded = false }
    /// Who sent the mail `m`, by its headers and not by its words, see `ParcelTrust`.
    static func sender(_ box: Mailbox, _ mail: Mail, _ m: FolderMail, _ p: Parcel, _ orders: [Order], fits: Bool, own: [String], _ services: [ParcelService]) -> Who {
        let relay = Relay.through(mail.parsed, address: box.address, provider: box.provider)
        // A mail that somebody sent on is judged by the sender it names, which no provider can confirm.
        let orig = relay == nil ? Forwarded.read(subject: MailText.header(mail.subject), text: mail.parsed.text).sender : ""
        let forwarded = relay == nil && (!orig.isEmpty || m.sender.lowercased() != mail.from.lowercased())
        let host = Providers.domain(orig.isEmpty ? m.sender : orig), known = ParcelServices.of(host: host, services)
        let named = ParcelServices.named(p.carrier, services), poses = named != nil && known?.market != true && known?.name != named?.name
        let silent = forwarded ? own.contains(mail.from.lowercased()) : !mail.parsed.trace.contains { $0.name == "authentication-results" }
        let trust = ParcelTrust.of(failed: m.failed, proven: !forwarded && relay == nil && !host.isEmpty && Relay.proven(mail.parsed.trace, [host], address: box.address, provider: box.provider), known: known != nil,
                                   ours: !host.isEmpty && orders.contains { !$0.shop.isEmpty && TrackLink.hostMatches(host, domain: $0.shop) }, relay: relay != nil, relayProven: relay?.checked == true,
                                   fits: fits, poses: poses, silent: silent, asks: p.asks)
        return Who(trust: trust, relay: relay?.name ?? "", poses: poses, silent: silent && !forwarded && trust == Parcel.likely, forwarded: forwarded)
    }
}

// MARK: The lists

extension ParcelDesk {
    /// How long the row that an order made of the carrier's words stays when they name no day.
    private static let oldDays = 14

    /// The parcels in Your turn.
    static func rows(_ all: [Parcel], _ now: Moment, _ region: String, _ zone: TimeZone) -> [ActionInput] {
        all.compactMap { p in
            let phase = ParcelPlan.phase(p, now, region, zone)
            // What a mail asks for stands in red on the page of its order.
            if phase == ParcelPlan.gone || p.unsure && !p.asks.isEmpty && !p.order.isEmpty { return nil }
            return ActionInput(id: "pickup:\(p.id)", kind: .pickup, title: ParcelPlan.title(p, phase), fromKind: "Parcel", fromName: ParcelPlan.detail(p, now, region, zone), at: Int64(p.at),
                               primaryButton: phase == ParcelPlan.unsure ? "Look" : phase == ParcelPlan.ask || p.kind == Parcel.neighbour ? "Picked up" : ParcelPlan.show(p),
                               target: .pickup(id: p.id, last: phase == ParcelPlan.last, unsure: phase == ParcelPlan.unsure))
        }
    }
    func rows() -> [ActionInput] { Self.rows(all, now, region, zone) }

    /// What the home screen says on the last day of a parcel, until the place closes. It never says where or from whom.
    func glances() -> [TurnBadge.Next] {
        all.filter { $0.state == Parcel.waiting && !$0.unsure }.compactMap { p in
            guard let go = ParcelPlan.goDay(p, region, zone) else { return nil }
            let end = ParcelPlan.open(p, go, region)?.map(\.to).max().map { Moment(go, $0) } ?? Moment(go.plus(days: 1), 0)
            return TurnBadge.Next(words: "Pick up a parcel", from: Moment(go, 0).date(zone), until: end.date(zone))
        }.sorted { $0.until < $1.until }
    }

    /// True while the row that an order `folder` makes of the carrier's words may stand: no parcel has it, and its day is not over.
    static func old(_ all: [Parcel], _ folder: UUID, _ numbers: [String], due: Day?, at: Date, today: Day, _ zone: TimeZone) -> Bool {
        let numbers = numbers.map(ParcelRead.flat)
        return !all.contains { $0.order == folder.uuidString || !$0.number.isEmpty && numbers.contains($0.number) } && today <= due?.plus(days: 1) ?? Day(at, zone).plus(days: oldDays)
    }
}

// MARK: The notices

/// The notices of `ParcelPlan`, two at most for each parcel. iOS rings them at their time without Caboose, see `PlannedNotices`.
enum ParcelBell {
    nonisolated static let front = "parcel:", done = "parceldone:", code = "parcel code", picked = "parcel picked", undo = "parcel undo"
    private static let kind = "parcel", number = "parcelnumber", said = "parcelsaid"
    /// One that could not ring in time still says what it has to for this long.
    private static let late: TimeInterval = 3 * 3_600

    static var kinds: [UNNotificationCategory] {
        func one(_ id: String, _ l: [UNNotificationAction], _ hidden: String) -> UNNotificationCategory { UNNotificationCategory(identifier: id, actions: l, intentIdentifiers: [], hiddenPreviewsBodyPlaceholder: hidden) }
        func button(_ id: String, _ t: String, opens: Bool = false) -> UNNotificationAction { UNNotificationAction(identifier: id, title: t, options: opens ? [.authenticationRequired, .foreground] : .authenticationRequired) }
        let hidden = "A parcel to pick up. Unlock to see where"
        return [one(kind, [button(code, "Show code", opens: true), button(picked, "Picked up")], hidden), one(number, [button(code, "Show number", opens: true), button(picked, "Picked up")], hidden), one(said, [button(undo, "Undo")], "Picked up")]
    }
    nonisolated static func mine(_ id: String) -> Bool { id.hasPrefix(front) || id.hasPrefix(done) }
    nonisolated static func parcel(_ id: String) -> String { id.split(separator: ":").last.map(String.init) ?? "" }
    nonisolated private static func id(_ p: Parcel, _ n: ParcelPlan.Notice) -> String { "\(front)\(n.kind):\(p.id)" }
    nonisolated private static func mark(_ n: ParcelPlan.Notice) -> String { "\(n.kind) \(n.at.iso)" }

    private static func content(_ p: Parcel, _ at: Moment, _ d: ParcelDesk, named: Bool) -> UNMutableNotificationContent {
        let s = ParcelPlan.said(p, at, d.region, d.zone), c = UNMutableNotificationContent()
        c.title = named ? s.title : s.lockedTitle; c.body = named ? NoticeText.plain(s.text) : s.lockedText
        c.sound = .default; c.categoryIdentifier = ParcelPlan.show(p) == "Show code" ? kind : number; c.threadIdentifier = front + p.id
        return c
    }
    /// What is still to come.
    static func planned(_ d: ParcelDesk, named: Bool, now: Date) -> [Planned] {
        let here = Moment(now, d.zone)
        return d.all.flatMap { p in
            ParcelPlan.notices(p, d.region, d.zone).filter { n in n.at > here && !p.told.contains { $0.hasPrefix(n.key) && $0.dropFirst(n.kind.count + 1) <= here.iso } }.map { Planned(id: id(p, $0), at: $0.at.date(d.zone), content: content(p, $0.at, d, named: named)) }
        }
    }
    /// Remembers what iOS has now, so that it is not said a second time.
    static func planned(_ ids: Set<String>, _ d: ParcelDesk) {
        d.change(quiet: true) { $0.map { p in
            let new = ParcelPlan.notices(p, d.region, d.zone).filter { ids.contains(id(p, $0)) }.map(mark).filter { !p.told.contains($0) }
            guard !new.isEmpty else { return p }
            var p = p
            p.told += new
            return p
        } }
    }
    /// Takes away what is over, and says at once what was due before the mail was read.
    static func stand(_ d: ParcelDesk, named: Bool, now: Date) async {
        let center = Notices.center, here = Moment(now, d.zone), waiting = Set(d.all.filter { $0.state == Parcel.waiting }.map(\.id))
        center.drop(shown: (await center.shown() ?? []).filter { $0.hasPrefix(front) && !waiting.contains(parcel($0)) })
        for p in d.all where [ParcelPlan.waiting, ParcelPlan.last].contains(ParcelPlan.phase(p, here, d.region, d.zone)) {
            for n in ParcelPlan.notices(p, d.region, d.zone) where n.at <= here && now.timeIntervalSince(n.at.date(d.zone)) < late && !p.told.contains(where: { $0.hasPrefix(n.key) }) {
                guard await center.add(UNNotificationRequest(identifier: id(p, n), content: content(p, here, d, named: named), trigger: nil)) else { continue }
                d.change(quiet: true) { $0.map { x in var x = x; if x.id == p.id { x.told.append(mark(n)) }; return x } }
            }
        }
    }
    /// A tap on a notice or a button of it. Gives what is to be opened.
    static func did(_ act: String, _ notice: String, _ d: ParcelDesk) async -> ParcelDesk.Open? {
        let id = parcel(notice)
        switch act {
        case picked:
            guard d.say(id, Parcel.picked) != nil else { return nil }
            let c = UNMutableNotificationContent()
            c.title = "Picked up"; c.categoryIdentifier = said; c.interruptionLevel = .passive
            _ = await Notices.center.add(UNNotificationRequest(identifier: done + id, content: c, trigger: nil))
            return nil
        case undo: d.back(id); return nil
        case UNNotificationDismissActionIdentifier: return nil
        default: return d.one(id) == nil ? nil : .init(id: id, code: act == code)
        }
    }
}
