import Foundation
import ImageIO
import PDFKit
import UIKit

/// The papers of the folders, kept on this iPhone so that they open without a connection: PDF files, pictures and passes. What a file is, its
/// first bytes say and not its name. Their words are read here, by the reader of attached files. The files themselves never leave the phone
/// for this, only their words go to the server, like those of a mail.
enum FolderFiles {
    /// Anything smaller is a logo and no paper.
    nonisolated private static let edge = 100

    static func folder(_ store: Store) -> URL { store.home.appending(path: "folders") }
    static func url(_ store: Store, _ f: PaperFile) -> URL { folder(store).appending(path: f.name) }
    /// False when the file of `p` is gone: nothing can open it, and the words of the paper stay.
    static func there(_ store: Store, _ p: FolderMail) -> Bool { p.file.map { FileManager.default.fileExists(atPath: url(store, $0).path) } ?? true }

    /// Files made to share or to show leave the app from one temporary folder and go when the sheet returns and at each start.
    nonisolated static var shareFolder: URL { URL.temporaryDirectory.appending(path: "share") }
    nonisolated static func clearShare(_ part: String? = nil) {
        let url = part.map { shareFolder.appending(path: $0) } ?? shareFolder
        try? FileManager.default.removeItem(at: url)
    }

    /// Page pictures made to read a paper live in temporary folders named like this and go when the read ends and at each start.
    nonisolated static func clearPagePictures() {
        let tmp = URL.temporaryDirectory
        let dirs = (try? FileManager.default.contentsOfDirectory(at: tmp, includingPropertiesForKeys: nil)) ?? []
        for u in dirs where u.lastPathComponent.hasPrefix("folder-pages-") { try? FileManager.default.removeItem(at: u) }
    }

    /// The strongest protection for a health paper, or the one that works while the phone is locked until the next start raises it.
    nonisolated static func protection(complete: Bool, unlocked: Bool) -> FileProtectionType {
        complete && unlocked ? .complete : .completeUnlessOpen
    }

    /// The names of health folder files that have less than complete protection.
    nonisolated static func weaker(_ files: [(name: String, protection: FileProtectionType?)], health: Set<String>) -> [String] {
        files.filter { health.contains($0.name) && $0.protection != .complete }.map(\.name)
    }

    private nonisolated static func protection(at url: URL) -> FileProtectionType? {
        guard let attrs = try? FileManager.default.attributesOfItem(atPath: url.path), let raw = attrs[.protectionKey] else { return nil }
        if let type = raw as? FileProtectionType { return type }
        if let text = raw as? String { return FileProtectionType(rawValue: text) }
        return nil
    }

    /// At each start: raises every health folder paper to complete and clears temporary files left behind.
    static func raise(_ store: Store) {
        let health = Set(store.everyFolder.filter(\.isHealth).flatMap { $0.mails.compactMap(\.file?.name) })
        let dir = folder(store)
        let names = (try? FileManager.default.contentsOfDirectory(atPath: dir.path)) ?? []
        let items = names.map { (name: $0, protection: protection(at: dir.appending(path: $0))) }
        for name in weaker(items, health: health) {
            try? FileManager.default.setAttributes([.protectionKey: FileProtectionType.complete], ofItemAtPath: dir.appending(path: name).path)
        }
        clearPagePictures()
        clearShare()
    }

    /// A picture inside a mail from this size on is a photo that someone pasted, not a logo.
    nonisolated static let photo = 100 << 10
    /// At most this many old paper pictures are looked at again in one background pass.
    nonisolated static let relookMax = 3
    /// Whether a file of a mail may be a paper, by what the mail says of it. A picture that stands in the mail itself, with a Content-ID and not
    /// as an attachment, is a part of its looks such as a logo, unless it is as large as a photo.
    nonisolated static func paper(_ a: Parsed.Attachment) -> Bool {
        let end = (a.name as NSString).pathExtension.lowercased(), type = a.type.lowercased()
        let document = ["pdf", "pkpass"].contains(end) || type == PaperFile.pdf || type == PaperFile.pass
        let picture = ["png", "jpg", "jpeg", "webp"].contains(end) || ["image/png", "image/jpeg", "image/webp"].contains(type)
        return a.size > 0 && (document || picture && (!a.inline || a.size >= photo))
    }
    /// How much the files of `mails` take. A file that several papers share counts once.
    nonisolated static func used(_ mails: [FolderMail]) -> Int { Dictionary(mails.compactMap(\.file).map { ($0.name, $0.size) }) { a, _ in a }.values.reduce(0, +) }
    /// What `d` is, or nil for what is not kept.
    nonisolated static func kind(_ d: Data) -> String? {
        let head = d.prefix(1_024)
        if head.range(of: Data("%PDF-".utf8)) != nil { return PaperFile.pdf }
        if head.starts(with: [0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A]) { return "image/png" }
        if head.starts(with: [0xFF, 0xD8, 0xFF]) { return "image/jpeg" }
        if head.count >= 12, head.starts(with: Data("RIFF".utf8)), head.dropFirst(8).starts(with: Data("WEBP".utf8)) { return "image/webp" }
        if head.starts(with: Data("PK".utf8)), (try? Zip(d, most: FolderPapers.most))?.names.contains("pass.json") == true { return PaperFile.pass }
        return nil
    }
    nonisolated static func logo(_ d: Data, _ kind: String) -> Bool {
        guard kind.hasPrefix("image/"), let s = CGImageSourceCreateWithData(d as CFData, nil), let p = CGImageSourceCopyPropertiesAtIndex(s, 0, nil) as? [CFString: Any] else { return false }
        return max(p[kCGImagePropertyPixelWidth] as? Int ?? 0, p[kCGImagePropertyPixelHeight] as? Int ?? 0) < edge
    }

    /// Puts `d` into the folder of the papers under a name of its own. Health folders use `.completeFileProtection`, or
    /// `.completeFileProtectionUnlessOpen` while the phone is locked, raised to complete at the next start.
    static func put(_ store: Store, _ d: Data, _ kind: String, complete: Bool = false) throws -> PaperFile {
        let f = PaperFile(name: "\(UUID().uuidString.lowercased()).\(PaperFile.ends[kind] ?? "bin")", kind: kind, size: d.count)
        try FileManager.default.createDirectory(at: folder(store), withIntermediateDirectories: true)
        let type = protection(complete: complete, unlocked: UIApplication.shared.isProtectedDataAvailable)
        try d.write(to: url(store, f), options: type == .complete ? .completeFileProtection : .completeFileProtectionUnlessOpen)
        return f
    }

    /// What a paper says and who read it. `by` is nil for a paper that had its words, or a pass. `kind` is a `PhotoLook` kind for a picture.
    nonisolated struct Words: Equatable, Sendable { var text = "", by: PaperReader?, kind = "", shows = "" }

    /// What one reading gave: words, or that it could not look, or that the picture is damaged.
    nonisolated struct Reading: Sendable {
        var words = Words()
        var couldNotLook = false
        var damaged = false
        var covered = false
        var refused = false
    }

    /// How many old pictures one folder tried, and whether a look that could not happen ends the whole pass.
    nonisolated struct Relook: Sendable { var tries = 0, stopped = false }

    /// The words of a paper: from the file if it has them, else read by the server's models through `eye` when it has one that can, else on the
    /// phone. A poor read on the phone says nothing. A pass holds only codes and names that its mail has too, so it is not read.
    @concurrent nonisolated static func words(_ url: URL, _ f: PaperFile, eye: (@Sendable (Data) async -> String?)? = nil) async -> Words {
        defer { clearPagePictures() }
        if f.kind == PaperFile.pass {
            guard let d = try? Data(contentsOf: url), let p = Pass.of(d) else { return Words() }
            return Words(text: MailText.clean(p.text).trimmingCharacters(in: .whitespacesAndNewlines))
        }
        if f.kind == PaperFile.pdf { return await pdf(PDFDocument(url: url), eye) }
        guard let d = try? Data(contentsOf: url) else { return Words() }
        if f.kind.hasPrefix("image/") {
            // A picture is read as a page of its own.
            guard let photo = await PhotoPages.small(d), let pdfData = await PhotoPages.pdf([photo]) else { return Words() }
            return await pdf(PDFDocument(data: pdfData), eye)
        }
        // The reader goes by the ending, and a paper may have none in its name.
        guard let text = try? await MailFile.read(d, as: "paper.\(f.end)") else { return Words() }
        return Words(text: MailText.clean(text.parts.joined(separator: "\n\n")).trimmingCharacters(in: .whitespacesAndNewlines))
    }

    /// The payment codes on the pages of a paper. A file that cannot be opened has none.
    @concurrent nonisolated static func codes(_ url: URL, _ f: PaperFile) async -> [String] {
        guard let d = try? Data(contentsOf: url) else { return [] }
        if f.kind == PaperFile.pdf { return await BillEye.codes(of: d, most: pages) }
        guard f.kind.hasPrefix("image/"), let photo = await PhotoPages.small(d), let pdf = await PhotoPages.pdf([photo]) else { return [] }
        return await BillEye.codes(of: pdf)
    }

    /// As on Android: the first `pages` pages, and of those the words of at most `eyed` that the phone reads, since each takes some seconds.
    nonisolated static let pages = 20, eyed = 6
    @concurrent nonisolated private static func pdf(_ d: PDFDocument?, _ eye: (@Sendable (Data) async -> String?)?) async -> Words {
        guard let d, !d.isLocked else { return Words() }
        var out: [String] = [], eyes = 0, seen: [PaperReader] = []
        for i in 0..<min(d.pageCount, pages) {
            guard !Task.isCancelled, let page = d.page(at: i) else { break }
            let t = autoreleasepool { PdfText.words(page) }
            if FileText.readable(t) { out.append(t); continue }
            guard let look = await PageEye.look(page) else { out.append(""); continue }
            if let eye, let jpeg = look.jpeg, let said = await eye(jpeg) { out.append(said); seen.append(.server); continue }
            guard eyes < eyed else { out.append(""); continue }
            eyes += 1
            let got = (try? await PageEye.read(look)) ?? PageEye.Read(poor: true)
            out.append(got.text); seen.append(got.poor ? .poor : .phone)
        }
        let by: PaperReader? = seen.isEmpty ? nil : seen.allSatisfy({ $0 == .poor }) ? .poor : seen.contains(.server) ? .server : .phone
        return Words(text: MailText.clean(out.joined(separator: "\n\n")).trimmingCharacters(in: .whitespacesAndNewlines), by: by)
    }

    /// Deletes each file that no paper of a folder holds any more, whatever way it went.
    static func tidy(_ store: Store) {
        store.privates.settle()
        let held = Set(store.everyFolder.flatMap { $0.mails.compactMap(\.file?.name) })
        let there = (try? FileManager.default.contentsOfDirectory(atPath: folder(store).path)) ?? []
        for n in there where !held.contains(n) { try? FileManager.default.removeItem(at: folder(store).appending(path: n)) }
        PaperMarks.tidy(held)
        TravelCodeStore.tidy(held)
    }
}

private actor CoveredFlag {
    private var covered = false
    func mark() { covered = true }
    func value() -> Bool { covered }
}

private final class RunningPaper: @unchecked Sendable {
    private let lock = NSLock()
    private var keys = Set<String>()
    func enter(_ key: String) -> Bool { lock.withLock { keys.insert(key).inserted } }
    func leave(_ key: String) { lock.withLock { _ = keys.remove(key) } }
}
private let runningPaper = RunningPaper()

extension FolderWork {
    private func kept(_ id: UUID) -> Folder? { store.folder(id).flatMap { $0.state == .kept ? $0 : nil } }
    /// The folder that a paper goes into, or why it does not.
    private func taking(_ id: UUID) throws -> Folder {
        guard let f = kept(id) else { throw ToolFault("This folder is not open any more.") }
        if f.isPeople { throw ToolFault(People.only) }
        return f
    }

    /// Fetches what the mails of the folder came with and is not on the phone yet, and reads the words of each paper. What fails now is tried at
    /// the next visit. `begins` hears what it does when there is something to do. True when there are new words to read.
    func keepPapers(_ id: UUID, _ begins: (String) -> Void = { _ in }) async throws -> Bool {
        guard let f = kept(id) else { return false }
        let todo = f.mails.filter { $0.place == .inside && !$0.isPaper && $0.filed == nil }
        if !todo.isEmpty { begins("Keeping the papers on this iPhone") }
        // On one connection for each mailbox, so that a long list is not as many sign-ins.
        for (box, mails) in Dictionary(grouping: todo, by: \.box).sorted(by: { $0.key < $1.key }) where mail.reads(box) {
            do {
                try await mail.session(box) { server in
                    for m in mails {
                        try Task.checkCancellation()
                        // Also for a mail that is no longer in the mailbox, which has nothing to give any more.
                        if let got = try await server.get(all: true, m.uid), got.id == m.messageId { try await fetch(id, m, got, server) }
                        guard let f = kept(id) else { return }
                        f.mails = f.mails.map { o in var o = o; if o.id == m.id { o.filed = now() }; return o }
                        save()
                    }
                }
            } catch {
                try Task.checkCancellation()
                if error is CocoaError { throw ToolFault("This iPhone has too little free space for the papers.") }
            }
            guard kept(id) != nil else { return false }
        }
        // A file that came back belongs to the words that were here meanwhile.
        if !todo.isEmpty { store.privates.settle() }
        let new = await words(id, begins)
        await codes(id)
        return new
    }

    /// Keeps the codes of the boarding passes among `found`, by the paper, so a flight is known by what the airline wrote for its machines.
    func boarding(_ id: UUID, _ found: [Int: [DetectedCode]]) {
        guard let f = kept(id) else { return }
        var new = false
        f.mails = f.mails.map { m in
            guard let l = found[m.id], let codes = BoardingCode.keep(m.codes, l.map(\.value)) else { return m }
            var m = m; m.codes = codes; new = true; return m
        }
        if new { save() }
    }

    /// A trip has its papers looked at for codes when they come. In another folder only a paper with a flight is worth it: each is looked at once, after its words.
    func passes(_ id: UUID) async {
        guard let f = kept(id), !f.isBills, ![Folder.tripKind, Folder.healthKind].contains(f.kindName) else { return }
        let with = Set(f.entries.filter { $0.kind == .plan && !$0.said && !$0.gone && Leg.of($0)?.type == Leg.flight }.map(\.mail))
        for p in f.mails where with.contains(p.id) && p.isPaper && p.place == .inside && !BoardingCode.has(p) {
            guard let file = p.file, !Task.isCancelled else { continue }
            boarding(id, [p.id: await TravelCodeStore.scan(url: FolderFiles.url(store, file), file: file)])
        }
    }

    /// Looks for payment codes on the papers of Your bills, each once, on this iPhone. Also on those that were read before the app looked for them.
    func codes(_ id: UUID) async {
        guard let f = kept(id), f.isBills else { return }
        for p in f.mails where p.isPaper && p.place == .inside && p.codes == nil && p.filed != nil {
            guard let file = p.file, file.kind != PaperFile.pass, !Task.isCancelled else { continue }
            let found = await FolderFiles.codes(FolderFiles.url(store, file), file)
            guard let f = kept(id) else { return }
            f.mails = f.mails.map { old in var o = old; if o.id == p.id { o.codes = found }; return o }
            save()
        }
    }

    /// The papers of the mail `m`. One that is there already, as after a restore, gets its file back and is not read again.
    private func fetch(_ id: UUID, _ m: FolderMail, _ got: Mail, _ server: MailBackend) async throws {
        guard let f = kept(id) else { return }
        var old = f.mails.filter { $0.part == m.id }
        for (i, a) in got.parsed.attachments.filter(FolderFiles.paper).enumerated() {
            try Task.checkCancellation()
            let name = String(MailText.header(MailFile.named(a)).prefix(120)), row = old.first { $0.subject == name }
            old.removeAll { $0.id == row?.id }
            if let row, row.place != .inside || row.why != nil || row.file.map({ FileManager.default.fileExists(atPath: FolderFiles.url(store, $0).path) }) == true { continue }
            guard let f = kept(id) else { return }
            let used = FolderFiles.used(f.mails)
            let why: FolderMail.Why? = a.size > FolderPapers.most ? .big : i >= FolderPapers.perMail ? .many : used + a.size > FolderPapers.room ? .full : nil
            if let why {
                if row == nil { add(f, FolderPapers.of(m, name, nil, why, now: now())) }
                continue
            }
            guard let d = try await server.file(all: true, m.uid, a), let kind = FolderFiles.kind(d), !FolderFiles.logo(d, kind) else { continue }
            // Taken out or deleted meanwhile.
            guard let f = kept(id), f.mails.contains(where: { $0.id == m.id && $0.place == .inside }) else { return }
            // A reply that carries the same file again points to the one there is, which is not kept or read twice.
            if let same = f.mails.compactMap(\.file).first(where: { $0.size == d.count && (try? Data(contentsOf: FolderFiles.url(store, $0))) == d }) {
                if let row { f.mails = f.mails.map { o in var o = o; if o.id == row.id { o.file = same; o.filed = now(); o.read = true; o.readAt = now() }; return o } } else { add(f, FolderPapers.twin(m, name, same, now: now())) }
                save()
                continue
            }
            let file = try FolderFiles.put(store, d, kind, complete: f.isHealth)
            if let row { f.mails = f.mails.map { o in var o = o; if o.id == row.id { o.file = file }; return o } } else { add(f, FolderPapers.of(m, name, file, nil, now: now())) }
            save()
        }
    }
    private func add(_ f: Folder, _ p: FolderMail) {
        var p = p
        p.id = f.numbered()
        f.mails += [p]
    }

    private func unreadable(_ url: URL) -> Bool { !FileManager.default.fileExists(atPath: url.path) || (try? Data(contentsOf: url)) == nil }

    func readWords(_ id: UUID, _ p: FolderMail, _ file: PaperFile, relook: Bool = false, asPaper: Bool = false) async -> FolderFiles.Reading {
        let isHealth = store.folder(id)?.isHealth == true
        let url = FolderFiles.url(store, file)
        if unreadable(url) { return FolderFiles.Reading(couldNotLook: true) }
        let picture = file.kind.hasPrefix("image/") && !p.added
        if file.kind.hasPrefix("image/"), let raw = try? Data(contentsOf: url), await PhotoPages.small(raw) == nil {
            return FolderFiles.Reading(damaged: true)
        }
        let clean: (String) -> String = { MailText.clean($0).trimmingCharacters(in: .whitespacesAndNewlines) }
        if !picture || relook == false && asPaper == false && (p.photoKind == PhotoLook.thing || p.photoKind == PhotoLook.unsure) {
            if picture && !asPaper {
                let known = p.photoKind
                if known == PhotoLook.thing || known == PhotoLook.unsure {
                    return FolderFiles.Reading(words: FolderFiles.Words(text: "", by: nil, kind: known, shows: p.shows))
                }
            }
            let baseEye = await eye()
            let flag = CoveredFlag()
            let wrappedEye: (@Sendable (Data) async -> String?)? = (isHealth && baseEye != nil) ? { @Sendable jpeg in
                let (bytes, changed) = HealthCover.coverJpeg(jpeg)
                if changed { await flag.mark() }
                return await baseEye?(bytes)
            } : baseEye
            let said = await FolderFiles.words(url, file, eye: wrappedEye)
            let covered = await flag.value()
            if picture {
                let k = asPaper ? PhotoLook.paper : (p.photoKind.isEmpty ? PhotoLook.paper : p.photoKind)
                return FolderFiles.Reading(words: FolderFiles.Words(text: said.text, by: said.by, kind: k, shows: p.shows), covered: covered)
            }
            return FolderFiles.Reading(words: said, covered: covered)
        }
        let known = asPaper ? PhotoLook.paper : ((relook && (p.photoKind == PhotoLook.paper || p.photoBy == PhotoLook.byPerson)) ? PhotoLook.paper : (relook ? "" : p.photoKind))
        if known.isEmpty {
            let baseLook = await look?()
            if let baseLook {
                guard let raw = try? Data(contentsOf: url) else { return FolderFiles.Reading(couldNotLook: true) }
                guard let small = await PhotoPages.small(raw) else { return FolderFiles.Reading(damaged: true) }
                let up = await PhotoPages.upright(small)
                let sent: Data
                var covered = false
                if isHealth {
                    let (bytes, changed) = HealthCover.coverJpeg(up)
                    sent = bytes; covered = changed
                } else { sent = up }
                switch await baseLook(sent) ?? .couldNotLook {
                case .stated(let got): return FolderFiles.Reading(words: PhotoLook.words(got, clean: clean), covered: covered)
                case .plain(let text, let reader):
                    switch await PhotoLook.byWords(text, ask: pictureDocument, fromReader: reader) {
                    case .stated(let got): return FolderFiles.Reading(words: PhotoLook.words(got, clean: clean), covered: covered)
                    default: return FolderFiles.Reading(couldNotLook: true)
                    }
                case .refused: return FolderFiles.Reading(couldNotLook: true, refused: true)
                case .couldNotLook: return FolderFiles.Reading(couldNotLook: true)
                }
            }
            let phone = await FolderFiles.words(url, file, eye: nil)
            switch await PhotoLook.byWords(phone.text, ask: pictureDocument) {
            case .stated(let got):
                if got.kind == PhotoLook.paper {
                    return FolderFiles.Reading(words: FolderFiles.Words(text: phone.text, by: phone.by, kind: got.kind, shows: got.sentence))
                }
                return FolderFiles.Reading(words: PhotoLook.words(got, clean: clean))
            default: return FolderFiles.Reading(couldNotLook: true)
            }
        }
        if known == PhotoLook.thing || known == PhotoLook.unsure {
            return FolderFiles.Reading(words: FolderFiles.Words(text: "", by: nil, kind: known, shows: known == p.photoKind ? p.shows : PhotoLook.defaultSentence(known)))
        }
        let baseEye = await eye()
        let flag = CoveredFlag()
        let wrappedEye: (@Sendable (Data) async -> String?)? = (isHealth && baseEye != nil) ? { @Sendable jpeg in
            let (bytes, changed) = HealthCover.coverJpeg(jpeg)
            if changed { await flag.mark() }
            return await baseEye?(bytes)
        } : baseEye
        let said = await FolderFiles.words(url, file, eye: wrappedEye)
        return FolderFiles.Reading(words: FolderFiles.Words(text: said.text, by: said.by, kind: known, shows: p.shows), covered: await flag.value())
    }

    private func writeLook(_ f: Folder, _ row: FolderMail, expected: FolderMail, _ said: FolderFiles.Words, _ at: Date) -> Bool {
        guard let i = f.mails.firstIndex(where: { $0.id == row.id }) else { return false }
        let cur = f.mails[i]
        // Its words went to another row, or are read by it, when it was taken out meanwhile.
        guard cur.isPaper, cur.place == .inside, cur.file == row.file, cur.filed == expected.filed, cur.lookedAt == expected.lookedAt, cur.photoKind == expected.photoKind, cur.text == expected.text else { return false }
        var x = cur; x.text = said.text; x.reader = said.by; x.filed = at; x.photoKind = said.kind; x.shows = said.shows; if cur.photoBy == PhotoLook.byOld { x.photoBy = "" }; x.lookedAt = said.kind.isEmpty ? nil : at
        if said.text.isEmpty { x.read = true; x.readAt = at }
        if let file = cur.file { store.privates.reread(FolderFiles.url(store, file), Data(cur.text.utf8), Data(said.text.utf8)) }
        f.mails[i] = x
        return true
    }
    private func words(_ id: UUID, _ begins: (String) -> Void, only: Int? = nil) async -> Bool {
        var any = false, skipped = Set<Int>()
        while let f = kept(id), let p = f.mails.first(where: { $0.isPaper && $0.place == .inside && $0.filed == nil && $0.file != nil && !skipped.contains($0.id) && (only == nil || $0.id == only) }), let file = p.file {
            begins("Reading the papers on this iPhone")
            let ms = Int64(now().timeIntervalSince1970 * 1000)
            if let rest = f.told.pictureRests[file.name], rest.until > ms { skipped.insert(p.id); continue }
            let reading = await readWords(id, p, file)
            if Task.isCancelled { break }
            if reading.couldNotLook {
                if reading.refused, let fresh = kept(id) {
                    var told = fresh.told; told.pictureRests[file.name] = PhotoLook.restAfter(told.pictureRests[file.name], ms); fresh.told = told; save()
                }
                skipped.insert(p.id); continue
            }
            guard let f = kept(id) else { break }
            let said = reading.damaged ? FolderFiles.Words(text: "", by: nil, kind: PhotoLook.unsure, shows: PhotoLook.defaultSentence(PhotoLook.unsure)) : reading.words
            let at = now()
            guard writeLook(f, p, expected: p, said, at) else { skipped.insert(p.id); continue }
            if f.told.pictureRests[file.name] != nil { var told = f.told; told.pictureRests[file.name] = nil; f.told = told }
            if reading.damaged {
                save(); skipped.insert(p.id)
                if f.kindName == Folder.tripKind { boarding(id, [p.id: await TravelCodeStore.scan(url: FolderFiles.url(store, file), file: file)]) }
                continue
            }
            if reading.covered {
                var told = f.told
                if !told.covered.contains(p.id) { told.covered.append(p.id); f.told = told }
            }
            if f.kindName == Folder.tripKind { boarding(id, [p.id: await TravelCodeStore.scan(url: FolderFiles.url(store, file), file: file)]) }
            save(); any = any || !said.text.isEmpty
            if Task.isCancelled { break }
        }
        if any { store.privates.settle() }
        return any
    }
    @discardableResult func readOnePaper(_ id: UUID, paperId: Int) async -> Bool { await words(id, { _ in }, only: paperId) }
    func readAsPaper(_ id: UUID, _ paperId: Int) async -> String? {
        guard let folder = kept(id), let row = folder.mails.first(where: { $0.id == paperId }) else { return nil }
        let p = FolderPapers.speaker(row, folder.mails)
        let key = "\(id.uuidString):\(p.id)"
        guard runningPaper.enter(key) else { return nil }
        defer { runningPaper.leave(key) }
        guard p.isPaper, p.place == .inside, PhotoLook.menuAsPaper(p), let file = p.file else {
            if p.isPaper && p.place == .inside && PhotoLook.menuAsPaper(p) { return "The file is not on this iPhone, so it cannot be read again." }
            return nil
        }
        let reading = await readWords(id, p, file, asPaper: true)
        if Task.isCancelled { return "Nothing could be read in it as a paper." }
        guard let f = kept(id), let cur = f.mails.first(where: { $0.id == p.id }), cur.isPaper, cur.place == .inside,
              PhotoLook.menuAsPaper(cur), cur.lookedAt == p.lookedAt, cur.text == p.text, cur.file == file else { return nil }
        let said = reading.words
        guard !reading.couldNotLook, !reading.damaged, !said.text.isEmpty, said.by != .poor else { return "Nothing could be read in it as a paper." }
        if reading.covered, !f.told.covered.contains(cur.id) { var told = f.told; told.covered.append(cur.id); f.told = told }
        if cur.text != said.text { forgetValues(f, cur.id) }
        store.privates.reread(FolderFiles.url(store, file), Data(cur.text.utf8), Data(said.text.utf8))
        var x = cur
        x.text = said.text; x.reader = said.by; x.filed = now(); x.photoKind = PhotoLook.paper; x.shows = ""; x.lookedAt = now(); x.photoBy = PhotoLook.byPerson
        x.read = false; x.readAt = nil; x.termsAt = .distantPast; x.termsWhy = ""
        f.mails = f.mails.map { $0.id == cur.id ? x : $0 }
        if f.told.pictureRests[file.name] != nil { var told = f.told; told.pictureRests[file.name] = nil; f.told = told }
        save()
        return nil
    }

    func phoneWords(_ id: UUID, _ paperId: Int) async -> String {
        guard let f = kept(id), let p = f.mails.first(where: { $0.id == paperId }), let file = p.file else { return "" }
        let said = await FolderFiles.words(FolderFiles.url(store, file), file, eye: nil)
        return said.by == .poor ? "" : said.text
    }

    /// The paper has new words, so the health values are read from them once more, see `HealthAgain`.
    private func forgetValues(_ f: Folder, _ paper: Int) {
        guard f.told.health.contains(paper) else { return }
        var told = f.told; told.health.removeAll { $0 == paper }; f.told = told
    }
    private func eye() async -> (@Sendable (Data) async -> String?)? { await see?() }
    func again(_ folder: UUID, _ id: Int) async -> String? {
        guard let f = kept(folder), let row = f.mails.first(where: { $0.id == id && $0.isPaper }) else { return "The file is not on this iPhone, so it cannot be read again." }
        let p = FolderPapers.speaker(row, f.mails)
        guard let file = p.file, FileManager.default.fileExists(atPath: FolderFiles.url(store, file).path) else { return "The file is not on this iPhone, so it cannot be read again." }
        let reading = await readWords(folder, p, file, relook: true)
        guard let f = kept(folder) else { return "It could not be read again, so the words stay as they were." }
        if Task.isCancelled || reading.couldNotLook || reading.damaged { return "It could not be read again, so the words stay as they were." }
        let said = reading.words
        guard !said.text.isEmpty, said.by != .poor else { return "It could not be read again, so the words stay as they were." }
        guard let fresh = f.mails.first(where: { $0.id == p.id && $0.isPaper && $0.place == .inside && $0.file == file }) else { return nil }
        guard fresh.lookedAt == p.lookedAt, fresh.photoKind == p.photoKind, fresh.text == p.text, fresh.shows == p.shows else { return nil }
        if reading.covered {
            var told = f.told
            if !told.covered.contains(p.id) { told.covered.append(p.id); f.told = told }
        }
        if f.told.pictureRests[file.name] != nil { var told = f.told; told.pictureRests[file.name] = nil; f.told = told }
        guard writeLook(f, p, expected: p, said, now()) else { return nil }
        if fresh.text != said.text { forgetValues(f, p.id) }
        let ids = Set(f.mails.filter { $0.isPaper && $0.file == file }.map(\.id))
        let marked = Self.recheck(f.entries, ids, said.text)
        f.entries = f.entries.map { e in marked.contains(e.id) ? { var e = e; e.doubt = .compare; return e }() : e }
        save()
        return marked.isEmpty ? nil : "\(marked.count) of its entries are not in the new words. Look at them in the folder."
    }

    static func recheck(_ entries: [FolderEntry], _ papers: Set<Int>, _ text: String) -> Set<Int> {
        Set(entries.filter { papers.contains($0.mail) && !$0.said && !$0.posted && $0.fix == nil && $0.doubt == nil && FolderCheck.find(text, $0.quote) == nil }.map(\.id))
    }
    static func recheck(_ entries: [FolderEntry], _ paper: Int, _ text: String) -> Set<Int> { recheck(entries, [paper], text) }

    @discardableResult func addPaper(_ id: UUID, _ how: FolderPaper, _ came: [Data], name: String = "", replace: Int = 0) async throws -> PaperSwap? {
        if came.contains(where: { $0.count > FolderPapers.most }) { throw ToolFault("This file is larger than \(FolderPapers.mostMB) MB, so it cannot be kept here.") }
        guard !came.isEmpty else { return nil }
        let kinds = came.map(FolderFiles.kind)
        var d = came[0], kind = kinds[0] ?? ""
        if came.count == 1 && kind == PaperFile.pdf {
            d = PdfMetadata.strip(d, keepTitle: false)
        } else if came.count == 1 && kind == "image/png" {
            // Strip EXIF/iTXt/XMP chunks while preserving PNG format and transparency.
            guard let stripped = Pictures.stripMetadata(d, maxEdge: nil, quality: 0.9) else {
                throw ToolFault("Only PDF files, pictures and passes can be kept here.")
            }
            d = stripped
        } else if came.count > 1 || ![PaperFile.pdf, PaperFile.pass, "image/png"].contains(kind) {
            // A photo loses what its file says about the place and the device.
            var pages: [Data] = []
            for c in came {
                guard let small = await PhotoPages.small(c) else { throw ToolFault("Only PDF files, pictures and passes can be kept here.") }
                // A page that lies on its side is kept upright.
                pages.append(await PhotoPages.upright(small))
            }
            if how != .camera && pages.count == 1 { d = pages[0]; kind = "image/jpeg" } else {
                guard let pdf = await PhotoPages.pdf(pages) else { throw ToolFault("Only PDF files, pictures and passes can be kept here.") }
                d = pdf; kind = PaperFile.pdf
            }
        }
        let f = try taking(id)
        let inside = f.mails.filter { $0.isPaper && $0.place == .inside }.compactMap(\.file)
        if inside.contains(where: { $0.size == d.count && (try? Data(contentsOf: FolderFiles.url(store, $0))) == d }) { throw ToolFault("This paper is in the folder already.") }
        if FolderFiles.used(f.mails) + d.count > FolderPapers.room { throw ToolFault("The papers of this folder take \(FolderPapers.roomMB) MB already. Take some out to make room.") }
        let title = String(MailText.header(name).prefix(120)), at = now()
        let file: PaperFile
        do { file = try FolderFiles.put(store, d, kind, complete: f.isHealth) } catch { throw ToolFault("This iPhone has too little free space for the paper.") }
        store.privates.copied(came, d)
        add(f, FolderPapers.added(how, title.isBlank ? FolderPapers.name(Day(at, zone), Set(f.mails.map(\.subject))) : title, file, now: at))
        // The poor paper has nothing made from it. It leaves when the new one is there, and comes back with Undo until the page is left.
        var swap: PaperSwap?
        if let old = f.mails.first(where: { $0.id == replace }), let gone = FolderPapers.leaving(old), let fresh = f.mails.last {
            f.mails = f.mails.map { $0.id == old.id ? gone : $0 }
            swap = PaperSwap(old: old, fresh: fresh)
        }
        save()
        return swap
    }

    /// The paper of a bill card in a chat: its file when there is one, and the words it was read from. Gives its row in the folder.
    func addBill(_ id: UUID, _ pdf: Data?, text: String, name: String) throws -> Int {
        let f = try taking(id)
        let words = MailText.clean(text)
        var file: PaperFile?
        if let pdf {
            if FolderFiles.used(f.mails) + pdf.count > FolderPapers.room { throw ToolFault("The papers of this folder take \(FolderPapers.roomMB) MB already. Take some out to make room.") }
            do { file = try FolderFiles.put(store, pdf, PaperFile.pdf, complete: false) } catch { throw ToolFault("This iPhone has too little free space for the paper.") }
        } else if words.isEmpty { throw ToolFault("There are no words in it to keep.") }
        let at = now()
        add(f, FolderPapers.added(.bill, name.isBlank ? FolderPapers.name(Day(at, zone), Set(f.mails.map(\.subject))) : String(MailText.header(name).prefix(120)), file, now: at, text: words))
        save()
        return f.mails.map(\.id).max() ?? 0
    }

    /// A paper that has only words, such as a document of the app. Throws why it could not be kept.
    func addWords(_ id: UUID, _ how: FolderPaper, _ name: String, _ text: String) throws {
        let words = MailText.clean(text)
        guard !words.isEmpty else { throw ToolFault("There are no words in it to keep.") }
        let f = try taking(id)
        if FolderPapers.has(words: words, in: f.mails) { throw ToolFault("This paper is in the folder already.") }
        add(f, FolderPapers.added(how, String(MailText.header(name).prefix(120)), nil, now: now(), text: words))
        save()
    }

    /// Takes out for good what was taken out of the folder `f` on its page: the files, the entries, and the rows of what the person put in. One
    /// of a mail stays known without its words, so that it is not fetched again.
    func leftPapers(_ f: Folder) {
        let out = f.mails.filter { $0.isPaper && $0.place != .inside && ($0.file != nil || $0.added) }
        guard !out.isEmpty else { return }
        let dir = FolderFiles.folder(store)
        let candidates = store.privates.hashes(files: out.compactMap { $0.file.map { dir.appending(path: $0.name) } }, texts: out.map(\.text))
        let ids = Set(out.map(\.id)), at = now()
        f.entries.removeAll { !$0.said && !$0.posted && ids.contains($0.mail) }
        f.mails = f.mails.compactMap { o in
            guard ids.contains(o.id) else { return o }
            if o.added { return nil }
            var o = o
            o.file = nil; o.text = ""; o.codes = nil; o.filed = at
            return o
        }
        save()
        FolderFiles.tidy(store)
        store.privates.prune(candidates)
    }
}

/// A paper that took the place of `old`. Undo puts `old` back and takes `fresh` out.
nonisolated struct PaperSwap: Sendable {
    let old: FolderMail, fresh: FolderMail
    var undo: [FolderMail] { var f = fresh; f.place = .out; f.byPerson = true; return [old, f] }
}

extension FolderWork {
    /// At most this many old pictures are looked at in one background pass, see `FolderFiles.relookMax`.
    private static let relookKinds: Set<FolderEntry.Kind> = [.event, .number, .person]
    private static func protects(_ e: FolderEntry, _ told: FolderTold, _ bells: [Folder.Bell]) -> Bool {
        if e.mine || e.confirmed || !relookKinds.contains(e.kind) || FolderBill.of(e) != nil { return true }
        let s = String(e.id)
        func keys(_ l: some Sequence<String>) -> Bool { l.contains { $0.split(separator: ":").contains { $0 == s } } }
        return keys(told.said.keys) || keys(told.moved.keys) || keys(told.movedSame.keys)
            || told.replies.contains { $0.step == e.id } || told.health.contains(e.mail) || told.covered.contains(e.mail)
            || keys(bells.flatMap(\.keys))
    }
    private func oldCandidate(_ f: Folder, _ skipped: Set<Int>) -> FolderMail? {
        var byFile = Set<String>()
        let rows = f.mails.filter { m in
            m.isPaper && m.place == .inside && !m.added && m.photoKind.isEmpty && m.photoBy.isEmpty && m.lookedAt == nil && m.filed != nil && !m.text.isBlank && m.file != nil && !skipped.contains(m.id)
        }.sorted { $0.id < $1.id }
        for m in rows {
            guard let file = m.file, byFile.insert(file.name).inserted else { continue }
            guard FolderPapers.speaker(m, f.mails).id == m.id, file.kind.hasPrefix("image/") else { continue }
            let ids = Set(f.mails.filter { $0.isPaper && $0.file?.name == file.name }.map(\.id))
            let own = f.entries.filter { !$0.said && !$0.added && !$0.posted && ids.contains($0.mail) }
            if own.contains(where: { Self.protects($0, f.told, f.bells) }) { continue }
            return m
        }
        return nil
    }
    private func clearOldMark(_ id: UUID, _ rowId: Int) {
        guard let f = kept(id), let i = f.mails.firstIndex(where: { $0.id == rowId }) else { return }
        let m = f.mails[i]
        guard m.photoKind.isEmpty, m.photoBy.isEmpty, m.lookedAt != nil else { return }
        f.mails[i].lookedAt = nil
        save()
    }
    @discardableResult
    private func writeOldKind(_ f: Folder, _ pick: FolderMail, _ at: Date, _ kind: String, _ by: String, covered: Bool = false) -> Bool {
        guard let i = f.mails.firstIndex(where: { $0.id == pick.id }) else { return false }
        let cur = f.mails[i]
        guard cur.isPaper, cur.place == .inside, cur.file == pick.file, cur.photoKind.isEmpty, cur.photoBy.isEmpty, cur.lookedAt != nil, cur.text == pick.text else { return false }
        f.mails[i].photoKind = kind; f.mails[i].photoBy = by; f.mails[i].lookedAt = at
        if covered, !f.told.covered.contains(cur.id) { var t = f.told; t.covered.append(cur.id); f.told = t }
        if let file = cur.file, f.told.pictureRests[file.name] != nil { var t = f.told; t.pictureRests[file.name] = nil; f.told = t }
        save()
        return true
    }

    /// Looks at up to `most` old paper pictures of folder `id` again in the background, only when a seeing model exists. It sets only the kind,
    /// keeps words and entries, rests a refused or failed file, leaves unsure as a paper, and skips a protected picture and a locked health folder.
    func relookOld(_ id: UUID, most: Int = FolderFiles.relookMax, locked: Bool = false) async -> FolderFiles.Relook {
        guard !locked, kept(id) != nil, let baseLook = await look?() else { return .init() }
        if let ready = lookReady, await !ready() { return .init() }
        var skipped = Set<Int>(), tried = 0, stopped = false
        while tried < most {
            if Task.isCancelled { return .init(tries: tried, stopped: true) }
            guard let f = kept(id), let pick = oldCandidate(f, skipped) else { break }
            skipped.insert(pick.id)
            guard let file = pick.file else { continue }
            let key = file.name, ms = Int64(now().timeIntervalSince1970 * 1000)
            if let rest = f.told.pictureRests[key], rest.until > ms { continue }
            let at = now()
            guard let i = f.mails.firstIndex(where: { $0.id == pick.id }) else { continue }
            f.mails[i].lookedAt = at
            save()
            tried += 1
            let url = FolderFiles.url(store, file)
            enum Got { case outcome(PhotoLook.Outcome, Bool), damaged, unreadable, cancelled }
            var got = Got.unreadable
            do {
                let raw = try Data(contentsOf: url)
                if let small = await PhotoPages.small(raw) {
                    var sent = await PhotoPages.upright(small)
                    var covered = false
                    if f.isHealth {
                        let (bytes, changed) = HealthCover.coverJpeg(sent)
                        sent = bytes; covered = changed
                    }
                    got = .outcome(await baseLook(sent) ?? .couldNotLook, covered)
                } else { got = .damaged }
            } catch is CancellationError { got = .cancelled }
            catch { got = .unreadable }
            if case .cancelled = got { clearOldMark(id, pick.id); return .init(tries: tried, stopped: true) }
            if case .unreadable = got { tried -= 1; clearOldMark(id, pick.id); continue }
            if case .damaged = got { _ = writeOldKind(f, pick, at, PhotoLook.paper, ""); continue }
            guard case .outcome(let outcome, let covered) = got else { break }
            let stated: PhotoLook.Look?
            switch outcome {
            case .stated(let look): stated = look
            case .plain(let text, let reader):
                if case .stated(let look) = await PhotoLook.byWords(text, ask: pictureDocument, fromReader: reader) {
                    stated = look.kind == PhotoLook.paper ? look : PhotoLook.Look(kind: PhotoLook.paper, sentence: "", lines: [])
                } else { stated = nil }
            case .refused, .couldNotLook: stated = nil
            }
            if Task.isCancelled { clearOldMark(id, pick.id); return .init(tries: tried, stopped: true) }
            guard let stated else {
                clearOldMark(id, pick.id)
                if let fresh = kept(id) {
                    var told = fresh.told
                    told.pictureRests[key] = PhotoLook.restAfter(told.pictureRests[key], ms)
                    fresh.told = told
                    save()
                }
                if case .refused(_) = outcome { continue }
                stopped = true
                break
            }
            let kind = stated.kind == PhotoLook.unsure ? PhotoLook.paper : stated.kind
            let by = [PhotoLook.thing, PhotoLook.label].contains(stated.kind) ? PhotoLook.byOld : ""
            if let fresh = kept(id) { _ = writeOldKind(fresh, pick, at, kind, by, covered: covered) }
        }
        return .init(tries: tried, stopped: stopped)
    }

    /// Undo puts the old paper kind back and keeps the person's kind against later looks.
    @discardableResult func undoOldLook(_ id: UUID) -> Int {
        guard let f = kept(id) else { return 0 }
        var n = 0
        f.mails = f.mails.map { m in
            guard m.isPaper, m.place == .inside, m.photoBy == PhotoLook.byOld else { return m }
            var x = m; x.photoKind = ""; x.photoBy = PhotoLook.byPerson; n += 1; return x
        }
        if n > 0 { f.settle(zone); save() }
        return n
    }
}
