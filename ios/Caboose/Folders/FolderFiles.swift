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

    /// What a paper says and who read it. `by` is nil for a paper that had its words, or a pass.
    nonisolated struct Words: Equatable, Sendable { var text = "", by: PaperReader? }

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

extension FolderWork {
    private func kept(_ id: UUID) -> Folder? { store.folder(id).flatMap { $0.state == .kept ? $0 : nil } }

    /// Fetches what the mails of the folder came with and is not on the phone yet, and reads the words of each paper. What fails now is tried at
    /// the next visit. `begins` hears what it does when there is something to do. True when there are new words to read.
    func keepPapers(_ id: UUID, _ begins: (String) -> Void = { _ in }) async throws -> Bool {
        guard let f = kept(id) else { return false }
        let todo = f.mails.filter { $0.place == .inside && !$0.isPaper && $0.filed == nil }
        if !todo.isEmpty { begins("Keeping the papers on this iPhone") }
        var off = Set<Int>()
        for m in todo where !off.contains(m.box) {
            guard mail.reads(m.box) else { off.insert(m.box); continue }
            do {
                // Also for a mail that is no longer in the mailbox, which has nothing to give any more.
                if let got = try await mail.whole(m.box, m.uid), got.id == m.messageId { try await fetch(id, m, got) }
                guard let f = kept(id) else { return false }
                f.mails = f.mails.map { o in var o = o; if o.id == m.id { o.filed = now() }; return o }
                save()
            } catch {
                try Task.checkCancellation()
                if error is CocoaError { throw ToolFault("This iPhone has too little free space for the papers.") }
                off.insert(m.box)
            }
        }
        return await words(id, begins)
    }

    /// The papers of the mail `m`. One that is there already, as after a restore, gets its file back and is not read again.
    private func fetch(_ id: UUID, _ m: FolderMail, _ got: Mail) async throws {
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
            guard let d = try await mail.file(m.box, m.uid, a), let kind = FolderFiles.kind(d), !FolderFiles.logo(d, kind) else { continue }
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

    /// Reads the words of the papers on the phone. One without words has nothing to read, so it is done.
    private func words(_ id: UUID, _ begins: (String) -> Void) async -> Bool {
        var any = false
        while let f = kept(id), let p = f.mails.first(where: { $0.isPaper && $0.place == .inside && $0.filed == nil && $0.file != nil }), let file = p.file {
            begins("Reading the papers on this iPhone")
            let baseEye = await eye()
            let flag = CoveredFlag()
            let wrappedEye: (@Sendable (Data) async -> String?)? = (f.isHealth && baseEye != nil) ? { @Sendable jpeg in
                let (bytes, changed) = HealthCover.coverJpeg(jpeg)
                if changed { await flag.mark() }
                return await baseEye?(bytes)
            } : baseEye
            let said = await FolderFiles.words(FolderFiles.url(store, file), file, eye: wrappedEye), at = now()
            let wasCovered = await flag.value()
            guard let f = kept(id) else { break }
            f.mails = f.mails.map { o in
                var o = o
                if o.id == p.id { o.text = said.text; o.reader = said.by; o.filed = at; if said.text.isEmpty { o.read = true; o.readAt = at } }
                return o
            }
            if wasCovered {
                var told = f.told
                if !told.covered.contains(p.id) { told.covered.append(p.id); f.told = told }
            }
            if f.kindName == Folder.tripKind {
                _ = await TravelCodeStore.scan(url: FolderFiles.url(store, file), file: file)
            }
            save()
            any = any || !said.text.isEmpty
            if Task.isCancelled { break }
        }
        return any
    }

    /// Reads the words of one paper `paperId` on the phone (applying health code covering for health folders).
    @discardableResult func readOnePaper(_ id: UUID, paperId: Int) async -> Bool {
        guard let f = kept(id), let p = f.mails.first(where: { $0.id == paperId && $0.isPaper && $0.place == .inside }), let file = p.file else { return false }
        let baseEye = await eye()
        let flag = CoveredFlag()
        let wrappedEye: (@Sendable (Data) async -> String?)? = (f.isHealth && baseEye != nil) ? { @Sendable jpeg in
            let (bytes, changed) = HealthCover.coverJpeg(jpeg)
            if changed { await flag.mark() }
            return await baseEye?(bytes)
        } : baseEye
        let said = await FolderFiles.words(FolderFiles.url(store, file), file, eye: wrappedEye), at = now()
        let wasCovered = await flag.value()
        guard let f = kept(id) else { return false }
        f.mails = f.mails.map { o in
            var o = o
            if o.id == p.id { o.text = said.text; o.reader = said.by; o.filed = at; if said.text.isEmpty { o.read = true; o.readAt = at } }
            return o
        }
        if wasCovered {
            var told = f.told
            if !told.covered.contains(p.id) { told.covered.append(p.id); f.told = told }
        }
        if f.kindName == Folder.tripKind {
            _ = await TravelCodeStore.scan(url: FolderFiles.url(store, file), file: file)
        }
        save()
        return !said.text.isEmpty
    }

    /// The words this phone reads in the picture of paper `paperId` by itself, the second reading of its numbers. Empty when it reads nothing well.
    func phoneWords(_ id: UUID, _ paperId: Int) async -> String {
        guard let f = kept(id), let p = f.mails.first(where: { $0.id == paperId }), let file = p.file else { return "" }
        let said = await FolderFiles.words(FolderFiles.url(store, file), file, eye: nil)
        return said.by == .poor ? "" : said.text
    }

    /// The way the server reads a picture, when it has a model that can and somebody is set up. Nil sends nothing anywhere.
    private func eye() async -> (@Sendable (Data) async -> String?)? { await see?() }

    /// Reads the file of the paper `id` of the folder `folder` again with the best reader of now, and keeps the new words when the read worked.
    /// The entries made from the paper are held against the new words: one whose sentence is no longer in them becomes a check for the person,
    /// as the check of a mail marks it. Nothing is dropped. Gives what the person is told, or nil when all is well.
    func again(_ folder: UUID, _ id: Int) async -> String? {
        guard let f = kept(folder), let p = f.mails.first(where: { $0.id == id && $0.isPaper }), let file = p.file,
              FileManager.default.fileExists(atPath: FolderFiles.url(store, file).path) else { return "The file is not on this iPhone, so it cannot be read again." }
        let baseEye = await eye()
        let flag = CoveredFlag()
        let wrappedEye: (@Sendable (Data) async -> String?)? = (f.isHealth && baseEye != nil) ? { @Sendable jpeg in
            let (bytes, changed) = HealthCover.coverJpeg(jpeg)
            if changed { await flag.mark() }
            return await baseEye?(bytes)
        } : baseEye
        let said = await FolderFiles.words(FolderFiles.url(store, file), file, eye: wrappedEye)
        let wasCovered = await flag.value()
        guard let f = kept(folder) else { return "It could not be read again, so the words stay as they were." }
        if wasCovered {
            var told = f.told
            if !told.covered.contains(id) { told.covered.append(id); f.told = told; save() }
        }
        guard !said.text.isEmpty, said.by != .poor else { return "It could not be read again, so the words stay as they were." }
        f.mails = f.mails.map { o in var o = o; if o.id == id { o.text = said.text; o.reader = said.by; o.filed = now() }; return o }
        let marked = Self.recheck(f.entries, id, said.text)
        f.entries = f.entries.map { e in marked.contains(e.id) ? { var e = e; e.doubt = .compare; return e }() : e }
        save()
        return marked.isEmpty ? nil : "\(marked.count) of its entries are not in the new words. Look at them in the folder."
    }

    /// The entries of the paper `paper` that are not in its new `text`. What the person set stays, and nothing is dropped.
    static func recheck(_ entries: [FolderEntry], _ paper: Int, _ text: String) -> Set<Int> {
        Set(entries.filter { $0.mail == paper && !$0.said && !$0.posted && $0.fix == nil && $0.doubt == nil && FolderCheck.find(text, $0.quote) == nil }.map(\.id))
    }

    // MARK: What the person puts in

    /// A paper for the folder `id`: one file, or photos of its pages, which become one document. Throws why it could not be kept.
    @discardableResult func addPaper(_ id: UUID, _ how: FolderPaper, _ came: [Data], name: String = "", replace: Int = 0) async throws -> PaperSwap? {
        if came.contains(where: { $0.count > FolderPapers.most }) { throw ToolFault("This file is larger than \(FolderPapers.mostMB) MB, so it cannot be kept here.") }
        guard !came.isEmpty else { return nil }
        let kinds = came.map(FolderFiles.kind)
        var d = came[0], kind = kinds[0] ?? ""
        if came.count > 1 || ![PaperFile.pdf, PaperFile.pass, "image/png"].contains(kind) {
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
        guard let f = kept(id) else { throw ToolFault("This folder is not open any more.") }
        let inside = f.mails.filter { $0.isPaper && $0.place == .inside }.compactMap(\.file)
        if inside.contains(where: { $0.size == d.count && (try? Data(contentsOf: FolderFiles.url(store, $0))) == d }) { throw ToolFault("This paper is in the folder already.") }
        if FolderFiles.used(f.mails) + d.count > FolderPapers.room { throw ToolFault("The papers of this folder take \(FolderPapers.roomMB) MB already. Take some out to make room.") }
        let title = String(MailText.header(name).prefix(120)), at = now()
        let file: PaperFile
        do { file = try FolderFiles.put(store, d, kind, complete: f.isHealth) } catch { throw ToolFault("This iPhone has too little free space for the paper.") }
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
        guard let f = kept(id) else { throw ToolFault("This folder is not open any more.") }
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
        guard let f = kept(id) else { throw ToolFault("This folder is not open any more.") }
        if FolderPapers.has(words: words, in: f.mails) { throw ToolFault("This paper is in the folder already.") }
        add(f, FolderPapers.added(how, String(MailText.header(name).prefix(120)), nil, now: now(), text: words))
        save()
    }

    /// Takes out for good what was taken out of the folder `f` on its page: the files, the entries, and the rows of what the person put in. One
    /// of a mail stays known without its words, so that it is not fetched again.
    func leftPapers(_ f: Folder) {
        let out = f.mails.filter { $0.isPaper && $0.place != .inside && ($0.file != nil || $0.added) }
        guard !out.isEmpty else { return }
        let ids = Set(out.map(\.id)), at = now()
        f.entries.removeAll { !$0.said && !$0.posted && ids.contains($0.mail) }
        f.mails = f.mails.compactMap { o in
            guard ids.contains(o.id) else { return o }
            if o.added { return nil }
            var o = o
            o.file = nil; o.text = ""; o.filed = at
            return o
        }
        save()
        FolderFiles.tidy(store)
    }
}

/// A paper that took the place of `old`. Undo puts `old` back and takes `fresh` out.
nonisolated struct PaperSwap: Sendable {
    let old: FolderMail, fresh: FolderMail
    var undo: [FolderMail] { var f = fresh; f.place = .out; f.byPerson = true; return [old, f] }
}
