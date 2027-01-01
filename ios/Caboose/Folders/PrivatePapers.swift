import Foundation
import SwiftData

/// What the person said about a file: private, or not private any more. It hangs on the bytes and not on a row or a name, so it holds in every
/// folder, chat and mail, see docs/design/private-papers.md. `first` is the file that this one is a copy of, made smaller or turned by Caboose,
/// and itself for any other: the word stands there and counts for all of them. Android keeps the same rows.
@Model final class PrivatePaper {
    /// SHA-256 of the bytes. Core Data has a `hash` of its own, so it is not called that here.
    var sha = ""
    /// With it a file of another size is known to be another one without reading it.
    var size = 0
    var first = ""
    /// True for private, false for not private any more, nil while the person said nothing.
    var word: Bool?
    var at = 0
    init(_ r: PrivateRow) { sha = r.hash; take(r) }
    func take(_ r: PrivateRow) { size = r.size; first = r.first; word = r.word; at = r.at }
    var row: PrivateRow { PrivateRow(hash: sha, size: size, first: first, word: word, at: at) }
}

/// The parts of the papers of one folder, or of one attached file of a chat, as they were read last, so that a mark reads only what changed since
/// then. It holds hashes and no words, stays on this iPhone, and is made again when it is missing.
@Model final class PaperIndex {
    /// The folder or the attached file.
    var owner = UUID()
    /// The `turns` of the folder that it was read at, and -1 for a file of a chat.
    var turn = 0
    /// Its `PaperParts` as JSON.
    var data = Data()
    init(_ owner: UUID, _ i: PaperParts) { self.owner = owner; turn = i.turn; data = (try? JSONEncoder().encode(i)) ?? Data() }
}
nonisolated struct PaperParts: Codable, Sendable {
    /// One paper. The bytes of `file` are read only when a known file is as long, see `PrivatePapers.parts`.
    struct Paper: Codable, Sendable { var file: String?, size = 0, words: [PrivatePapers.Key] = [] }
    static let chat = -1
    var turn = chat, papers: [Paper] = []

    /// Of the mails of a folder. A paper without a file on the phone has only its words.
    init(_ mails: [FolderMail], turn: Int, in folder: URL) {
        self.turn = turn
        papers = mails.filter { $0.isPaper && $0.file?.kind != PaperFile.pass }.map { p in
            let size = p.file.flatMap { Self.size(folder.appending(path: $0.name)) }
            return Paper(file: size == nil ? nil : p.file?.name, size: size ?? 0, words: p.text.isBlank ? [] : [PrivatePapers.key(p.text)])
        }
    }
    /// Of an attached file. Words of nothing but blank pages are no part, as many scans have them.
    init(_ a: Attached, in media: URL) {
        let size = a.original.isEmpty ? nil : Self.size(media.appending(path: a.original)), said = BackupWords.body(a.sent), empty = a.text?.parts.allSatisfy(\.isBlank) != false
        papers = [Paper(file: size == nil ? nil : a.original, size: size ?? 0, words: empty ? [] : [PrivatePapers.key(a.words)] + (said.isBlank || BackupWords.blank(said) ? [] : [PrivatePapers.key(said)]))]
    }
    private static func size(_ u: URL) -> Int? { (try? FileManager.default.attributesOfItem(atPath: u.path))?[.size] as? Int }

    /// What a look at the store found: the parts of everything in it, and the hashes of the files that may be of a marked paper, by their paths.
    struct Found: Sendable { var all: [UUID: PaperParts] = [:], hashes: [String: (stamp: String, hash: String)] = [:] }
    /// Reads what is new or changed since the last look, beside the screen and with contexts of its own, because the words of many files are long.
    /// Nil when the store cannot be read, as a part of it says nothing about the rest.
    @concurrent static func look(in container: ModelContainer, media: URL, folders: URL, marks: [PrivateRow]) async -> Found? {
        var out = Found()
        let c = ModelContext(container)
        var light = FetchDescriptor<Attached>(predicate: #Predicate { !$0.gone }); light.propertiesToFetch = [\.id]
        guard let files = try? c.fetch(light).map(\.id), let all = try? c.fetch(FetchDescriptor<Folder>()), let rows = try? c.fetch(FetchDescriptor<PaperIndex>()) else { return nil }
        let there = Set(files), turns = Dictionary(all.map { ($0.id, $0.turns) }) { a, _ in a }
        for r in rows {
            if out.all[r.owner] == nil, r.turn == chat ? there.contains(r.owner) : turns[r.owner] == r.turn, let i = try? JSONDecoder().decode(PaperParts.self, from: r.data) { out.all[r.owner] = i } else { c.delete(r) }
        }
        for f in all where out.all[f.id] == nil { let i = PaperParts(f.mails, turn: f.turns, in: folders); out.all[f.id] = i; c.insert(PaperIndex(f.id, i)) }
        try? c.save()
        let new = files.filter { out.all[$0] == nil }
        for at in stride(from: 0, to: new.count, by: 50) {
            // A context keeps the words of all that it has read.
            let read = autoreleasepool {
                let c = ModelContext(container), some = Array(new[at..<min(at + 50, new.count)])
                guard let l = try? c.fetch(FetchDescriptor<Attached>(predicate: #Predicate { some.contains($0.id) })) else { return false }
                for a in l where out.all[a.id] == nil { let i = PaperParts(a, in: media); out.all[a.id] = i; c.insert(PaperIndex(a.id, i)) }
                try? c.save()
                return true
            }
            if !read { return nil }
        }
        let by = Dictionary(marks.map { ($0.hash, $0) }) { a, _ in a }, known = marks.filter { by[$0.first]?.word != nil }, sizes = Set(known.map(\.size)), said = Set(known.map(\.hash))
        for i in out.all.values { for p in i.papers {
            guard let n = p.file, sizes.contains(p.size) || p.words.contains(where: { said.contains($0.hash) }) else { continue }
            let u = (i.turn == chat ? media : folders).appending(path: n)
            if let h = PrivatePapers.read(u) { out.hashes[u.path] = (h.stamp, h.hash) }
        } }
        return out
    }
}

/// A row of it as a backup has it, the same in both apps.
nonisolated struct PrivateRow: Codable, Equatable, Sendable {
    var hash: String, size: Int, first: String, word: Bool?, at: Int
}

/// What asks for the screen lock, held to lock.json on both phones. Pure.
nonisolated enum PaperLock {
    /// The person's word counts everywhere. Without one only a paper of a medical bill asks, in Your bills and on the cards that were made from there.
    static func asks(_ word: Bool?, medical: Bool) -> Bool { word ?? medical }

    /// What the page of a bill shows of its papers: those that are `shut`, whether one row to `unlock` stands for all of them, and whether `words` out
    /// of them show.
    struct Page: Equatable { var shut: Set<Int> = [], unlock = false, words = true }
    /// `papers` are the rows of the bill, of which those in `covered` ask, and `shut` is the lock. What Caboose read out of them shows in any case.
    static func page(_ papers: [Int], _ covered: Set<Int>, shut: Bool) -> Page {
        let hidden = shut ? covered.intersection(papers) : []
        return Page(shut: hidden, unlock: !papers.isEmpty && hidden.isSuperset(of: papers), words: hidden.isEmpty)
    }

    /// The mail of a medical bill with `papers`, each with the person's word: it asks until none of them does.
    static func mailAsks(_ papers: [Bool?]) -> Bool { papers.isEmpty || papers.contains { asks($0, medical: true) } }

    /// The rows of a folder that ask, each with the name that it shows: the bill of a medical one, and the paper's own for one that the person
    /// made private. `said` has the person's words by row.
    static func rows(_ state: FolderState, _ medical: [Int: String], _ said: [Int: Bool]) -> [Int: String] {
        var all = medical
        for p in state.papers where said[p.id] == true && all[p.id] == nil { all[p.id] = FolderPapers.title(p) ?? p.subject }
        return all
    }

    /// The rows of the phone with those of a backup, so that nothing opens that asked before. A file and its copies in either have one word, and
    /// private wins. The backup's not private counts only for what is not `filed`, in a folder of this phone, without a word here: that one may
    /// be of a medical bill, which asks because nothing was said.
    static func merge(_ here: [PrivateRow], _ came: [PrivateRow], filed: Set<String>) -> [PrivateRow] {
        var up: [String: String] = [:]
        func top(_ hash: String) -> String { var h = hash; while let n = up[h] { h = n }; return h }
        for r in here + came { let a = top(r.hash), b = top(r.first); if a != b { up[a] = b } }
        func words(_ l: [PrivateRow]) -> [String: Bool] {
            let by = Dictionary(l.map { ($0.hash, $0) }) { a, _ in a }
            return by.compactMapValues { by[$0.first]?.word }
        }
        let mine = words(here), theirs = words(came), all = Dictionary((here + came).map { ($0.hash, $0) }) { a, _ in a }
        return Dictionary(grouping: all.values.sorted { ($0.at, $0.hash) < ($1.at, $1.hash) }) { top($0.hash) }.values.flatMap { l in
            let first = (l.first { $0.first == $0.hash } ?? l[0]).hash, said = l.flatMap { [mine[$0.hash], theirs[$0.hash]] }
            let word: Bool? = said.contains(true) ? true : !said.contains(false) || l.contains { filed.contains($0.hash) && mine[$0.hash] == nil } ? nil : false
            return l.map { var r = $0; r.first = first; r.word = r.hash == first ? word : nil; return r }
        }
    }

    /// What one paper is kept as: its `file` on the phone, nil when there is none, and its `words` in each form that is kept of them.
    struct Parts: Sendable {
        let file: PrivatePapers.Key?
        let words: [PrivatePapers.Key]
        var all: [PrivatePapers.Key] { (file.map { [$0] } ?? []) + words }
    }

    /// The words that are not of one file alone, each with the files that have them: those of several of `papers` whose files have nothing to do
    /// with each other, such as two copies of a form, and private ones beside a file that was taken back, as another paper that lost its file has them.
    private static func shared(_ rows: [PrivateRow], _ papers: [Parts]) -> [String: Set<String>] {
        var owners: [String: Set<String>] = [:]
        for p in papers { if let f = p.file { for w in p.words { owners[w.hash, default: []].insert(f.hash) } } }
        let by = Dictionary(rows.map { ($0.hash, $0) }) { a, _ in a }, top = groups(rows, [], Set(owners.keys))
        return owners.filter { w, l in
            if Set(l.map(top)).count > 1 { return true }
            guard let first = by[w]?.first, by[first]?.word == true else { return false }
            return l.contains { f in by[f].map { $0.first != first && by[$0.first]?.word == false } ?? false }
        }
    }
    /// The one that stands for all that a hash is tied to. What is `apart` is tied to nothing, and those that it stood for stay together.
    private static func groups(_ rows: [PrivateRow], _ papers: [Parts], _ apart: Set<String>) -> (String) -> String {
        var up: [String: String] = [:]
        func top(_ hash: String) -> String { var h = hash; while let n = up[h] { h = n }; return h }
        func tie(_ a: String, _ b: String) { let x = top(a), y = top(b); if x != y { up[x] = y } }
        for r in rows where !apart.contains(r.hash) { tie(r.hash, apart.contains(r.first) ? "\(r.first) of others" : r.first) }
        for p in papers { let l = p.all.map(\.hash).filter { !apart.contains($0) }; for (a, b) in zip(l, l.dropFirst()) { tie(a, b) } }
        let done = up
        return { hash in var h = hash; while let n = done[h] { h = n }; return h }
    }

    /// The rows `rows` with the parts of each of `papers` tied together, so that one word counts for all of a paper, also when a part of it is
    /// gone. When two parts were told different things, private wins. Words that several files have are tied to none of them, and are private
    /// while one of those is.
    static func tie(_ rows: [PrivateRow], _ papers: [Parts], now: Int = 0) -> [PrivateRow] {
        let by = Dictionary(rows.map { ($0.hash, $0) }) { a, _ in a }, shared = shared(rows, papers), top = groups(rows, papers, Set(shared.keys))
        var all = rows, seen = Set(by.keys), words: [String: Bool] = [:]
        for k in papers.flatMap(\.all) where seen.insert(k.hash).inserted { all.append(PrivateRow(hash: k.hash, size: k.size, first: k.hash, word: nil, at: now)) }
        let tied = Dictionary(grouping: all.filter { shared[$0.hash] == nil }) { top($0.hash) }.flatMap { g, l in
            let first = (l.first { $0.first == $0.hash } ?? l[0]).hash, said = l.compactMap { by[$0.first]?.word }
            let word: Bool? = said.contains(true) ? true : said.isEmpty ? nil : false
            words[g] = word
            return l.map { var r = $0; r.first = first; r.word = r.hash == first ? word : nil; return r }
        }
        return tied + all.compactMap { r in
            guard let l = shared[r.hash] else { return nil }
            var r = r
            r.word = l.contains { words[top($0)] == true } ? true : by[r.first]?.word; r.first = r.hash
            return r
        }
    }

    /// What the rows are after the person said `private` about `keys`, and the rows as they were before for the way back.
    static func say(_ rows: [PrivateRow], _ papers: [Parts], _ keys: [PrivatePapers.Key], _ private: Bool, now: Int = 0) -> (after: [PrivateRow], before: [PrivateRow]) {
        let all = papers + keys.map { Parts(file: $0, words: []) }, before = tie(rows, all, now: now), by = Dictionary(before.map { ($0.hash, $0) }) { a, _ in a }
        let firsts = Set(keys.compactMap { by[$0.hash]?.first })
        func first(_ hash: String) -> String { by[hash]?.first ?? hash }
        // Words that another file has too take the new word, unless that other one is private.
        let told = shared(rows, all).filter { _, l in (`private` || l.count > 1) && l.contains { firsts.contains(first($0)) } && !l.contains { !firsts.contains(first($0)) && by[first($0)]?.word == true } }
        func takes(_ r: PrivateRow) -> Bool { firsts.contains(r.hash) || told[r.hash] != nil }
        return (before.map { r in var r = r; if takes(r) { r.word = `private`; r.at = now }; return r }, before.filter(takes))
    }

    /// Hashes in groups that have no user word (`word == nil` across the whole group), intersect `candidates` when given, are older than `before`
    /// when given, and have no member in `live`. Groups with any explicit word (`true` or `false`) stay per docs/design/private-papers.md.
    static func unneeded(_ rows: [PrivateRow], live: Set<String>, candidates: Set<String>? = nil, before: Int? = nil) -> Set<String> {
        guard !rows.isEmpty else { return [] }
        var up: [String: String] = [:]
        func top(_ hash: String) -> String { var h = hash; while let n = up[h] { h = n }; return h }
        for r in rows { let a = top(r.hash), b = top(r.first); if a != b { up[a] = b } }
        var out = Set<String>()
        for g in Dictionary(grouping: rows, by: { top($0.hash) }).values {
            guard g.allSatisfy({ $0.word == nil }),
                  candidates.map({ c in g.contains { c.contains($0.hash) } }) ?? true,
                  before.map({ b in g.allSatisfy { $0.at < b } }) ?? true,
                  !g.contains(where: { live.contains($0.hash) }) else { continue }
            for r in g { out.insert(r.hash) }
        }
        return out
    }
}

/// The words of the person about files, as the rest of the app asks for them and changes them. What reads them on the screen asks again after
/// each word.
@Observable final class PrivatePapers {
    nonisolated struct Key: Codable, Equatable, Sendable { let hash: String, size: Int }
    private struct Book {
        var rows: [String: PrivateRow]
        /// True when anything is private.
        var hides: Bool { sizes.values.contains { $0.contains { said($0) == true } } }
        /// The sizes of the files with a word.
        private(set) var sizes: [Int: [PrivateRow]] = [:]
        init(_ l: [PrivateRow]) {
            rows = Dictionary(l.map { ($0.hash, $0) }) { _, b in b }
            sizes = Dictionary(grouping: rows.values.filter { said($0) != nil }, by: \.size)
        }
        func said(_ r: PrivateRow) -> Bool? { rows[r.first]?.word }
    }

    @ObservationIgnored private unowned let store: Store
    @ObservationIgnored private var kept: Book?
    @ObservationIgnored private var hashes: [String: (stamp: String, hash: String)] = [:]
    /// Changes with every word.
    private(set) var turn = 0
    /// The line that a page says after a word, with the way back while there is one.
    struct Said: Identifiable { let id = UUID(); let text: String, undo: (() -> Void)? }
    var said: Said?
    /// The parts of every paper by its folder or attached file, see `PaperIndex`.
    @ObservationIgnored private var index: [UUID: PaperParts] = [:]
    /// False until `index` was read, which begins when something has a word, see `begin`. A paper of which nothing is known then asks, see `asks`.
    @ObservationIgnored private var ready = false
    /// Those that were read here while a look at the store was under way, which may have seen them as they were before.
    @ObservationIgnored private var fresh = Set<UUID>()
    @ObservationIgnored private var looking: Task<Bool, Never>?
    /// The looks that are not done.
    @ObservationIgnored private var looks = 0
    /// Reads the store, see `PaperParts.look`. A test puts its own here.
    @ObservationIgnored var read: @Sendable (ModelContainer, URL, URL, [PrivateRow]) async -> PaperParts.Found? = { await PaperParts.look(in: $0, media: $1, folders: $2, marks: $3) }
    init(_ store: Store) {
        self.store = store
        ready = (try? store.context.fetchCount(FetchDescriptor<Attached>())) == 0 && (try? store.context.fetchCount(FetchDescriptor<Folder>())) == 0
        begin()
    }

    /// Nil when the rows cannot be read, which says nothing about them.
    private var book: Book? {
        if let kept { return kept }
        kept = (try? store.context.fetch(FetchDescriptor<PrivatePaper>())).map { Book($0.map(\.row)) }
        return kept
    }
    private func write(_ change: (Book) -> [PrivateRow]) {
        guard let b = book else { return }
        let new = change(b)
        guard !new.isEmpty, let there = try? store.context.fetch(FetchDescriptor<PrivatePaper>()) else { return }
        let by = Dictionary(there.map { ($0.sha, $0) }) { a, _ in a }
        var rows = b.rows
        for r in new {
            if let old = by[r.hash] { old.take(r) } else { store.context.insert(PrivatePaper(r)) }
            rows[r.hash] = r
        }
        try? store.context.save()
        kept = Book(Array(rows.values)); turn += 1
        begin()
    }

    nonisolated static func key(_ d: Data) -> Key { Key(hash: HealthBring.sha256(d), size: d.count) }
    nonisolated static func key(_ text: String) -> Key { key(Data(text.utf8)) }
    func key(_ u: URL) -> Key? { hash(u).map { Key(hash: $0.hash, size: $0.size) } }
    private func hash(_ u: URL) -> (hash: String, size: Int)? {
        guard let r = Self.read(u, hashes[u.path]) else { return nil }
        hashes[u.path] = (r.stamp, r.hash)
        return (r.hash, r.size)
    }
    /// The hash of the file at `u`, or that of `was` when the file did not change since.
    nonisolated static func read(_ u: URL, _ was: (stamp: String, hash: String)? = nil) -> (stamp: String, hash: String, size: Int)? {
        guard let a = try? FileManager.default.attributesOfItem(atPath: u.path), let size = a[.size] as? Int else { return nil }
        let stamp = "\(size) \((a[.modificationDate] as? Date)?.timeIntervalSince1970 ?? 0)"
        if let was, was.stamp == stamp { return (stamp, was.hash, size) }
        return (try? Data(contentsOf: u)).map { (stamp, HealthBring.sha256($0), size) }
    }

    /// What the person said about the file at `u`, nil for nothing. One that cannot be read while it may be a private one counts as private.
    func word(_ u: URL) -> Bool? {
        _ = turn
        guard let b = book else { return true }
        guard !b.sizes.isEmpty, let size = (try? FileManager.default.attributesOfItem(atPath: u.path))?[.size] as? Int, let same = b.sizes[size] else { return nil }
        guard let h = hash(u)?.hash else { return same.contains { b.said($0) == true } ? true : nil }
        return b.rows[h].flatMap(b.said)
    }
    /// The same for what is not in a file of its own, such as a paper of which only the words are kept.
    func word(_ d: Data) -> Bool? {
        _ = turn
        guard let b = book else { return true }
        guard !d.isEmpty, b.sizes[d.count] != nil else { return nil }
        return b.rows[HealthBring.sha256(d)].flatMap(b.said)
    }

    /// True for a file that asks wherever it is. A medical bill in Your bills asks by itself, see `covered`, and so does its card in a chat, which says
    /// that it is `medical`.
    func asks(_ u: URL, medical: Bool = false) -> Bool { PaperLock.asks(word(u), medical: medical) }
    /// True when a picture of the chat that the document `text` shows asks, so the document asks before it leaves the app. `media` has the pictures.
    func shows(_ text: String, in media: URL) -> Bool { DocPictures.used(text).contains { asks(media.appending(path: $0)) } }
    /// An attached file of a chat is known by its PDF while that is here, and else by its words, which alone say nothing while its pages are not read.
    /// One part of it is enough, as nothing said about the PDF may be a PDF that came back.
    /// While its parts were not read, it asks when anything is private.
    func asks(_ a: Attached) -> Bool {
        _ = turn
        if let own = original(a), let said = word(own) { return said }
        guard !a.gone, let b = book else { return !a.gone }
        guard b.hides else { return false }
        begin()
        // Those of a temporary chat are in a store of their own and are never read here.
        guard let parts = index[a.id] else { return a.modelContext === store.context || word(a.words) == true }
        let words = parts.papers.flatMap(\.words)
        return words.isEmpty ? word(a.words) == true : words.contains { b.rows[$0.hash].flatMap(b.said) == true }
    }
    func key(_ a: Attached) -> Key? {
        if let u = original(a) { return key(u) }
        return a.gone || a.words.isEmpty ? nil : Self.key(a.words)
    }
    private func original(_ a: Attached) -> URL? {
        guard !a.original.isEmpty else { return nil }
        let u = store.media.appending(path: a.original)
        return FileManager.default.fileExists(atPath: u.path) ? u : nil
    }

    /// The key of the paper `p` of a folder: its file, or its words when that is not on the phone. Nil when it has neither, or is a pass, which has to
    /// open at the gate.
    func key(_ p: FolderMail) -> Key? {
        if p.file?.kind == PaperFile.pass { return nil }
        return file(p).flatMap(key) ?? (p.text.isBlank ? nil : Self.key(p.text))
    }
    private func file(_ p: FolderMail) -> URL? { p.file.map { FolderFiles.url(store, $0) }.flatMap { FileManager.default.fileExists(atPath: $0.path) ? $0 : nil } }
    func asks(_ p: FolderMail) -> Bool { PaperLock.asks(word(p), medical: false) }
    /// What the person said about its file, and about its words when that is not here or nothing was said about it yet. While the papers were not
    /// read, one without a word counts as private when anything is.
    func word(_ p: FolderMail) -> Bool? {
        guard p.isPaper, p.file?.kind != PaperFile.pass else { return nil }
        let words = p.text.isBlank ? nil : word(Data(p.text.utf8)), waits: Bool? = !ready && book?.hides != false ? true : nil
        if waits == true { begin() }
        guard let u = file(p) else { return words ?? waits }
        return word(u) ?? (words == true ? true : waits)
    }
    /// The mails and papers of `f` that ask for the lock though the folder does not, each with the name that its row shows meanwhile: those of a
    /// medical bill in Your bills, and what the person made private.
    func covered(_ f: Folder) -> [Int: String] {
        if f.isHealth { return [:] }
        let state = FolderState(f.mails, f.entries), said = said(state)
        return PaperLock.rows(state, medical(f, state, said), said)
    }
    func said(_ state: FolderState) -> [Int: Bool] { Dictionary(uniqueKeysWithValues: state.papers.compactMap { p in word(p).map { (p.id, $0) } }) }
    private func medical(_ f: Folder, _ state: FolderState, _ said: [Int: Bool]) -> [Int: String] { f.isBills ? BillCases.medical(state, zone: .current, today: Day(.now, .current), said: said) : [:] }
    /// True when it is Your health that is locked, for the words over what is open of `f`: that folder, and what belongs to a medical bill. `row` is
    /// the mail or paper that is open, and nil is the folder as a whole.
    func ofHealth(_ f: Folder, _ row: Int? = nil) -> Bool {
        if f.isHealth { return true }
        let state = FolderState(f.mails, f.entries), rows = medical(f, state, said(state))
        return row.map { rows[$0] != nil } ?? !rows.isEmpty
    }

    /// Says that the files or words `keys` are private, or not any more, and with them every other part of their papers. Gives the way back to what
    /// was said before.
    @discardableResult func say(_ keys: [Key], _ private: Bool) -> () -> Void {
        var before: [PrivateRow] = []
        refresh()
        let papers = parts(keys)
        write { b in
            let said = PaperLock.say(Array(b.rows.values), papers, keys, `private`, now: Date.now.milliseconds)
            before = said.before
            return said.after.filter { $0 != b.rows[$0.hash] }
        }
        // Another part may stand for it since then.
        return { [weak self] in self?.write { b in before.map { was in var r = b.rows[was.hash].flatMap { b.rows[$0.first] } ?? was; r.word = was.word; return r } } }
    }

    /// Keeps the parts `i` of `owner`, which are saved with what changed.
    private func put(_ owner: UUID, _ i: PaperParts) {
        index[owner] = i; fresh.insert(owner)
        for r in (try? store.context.fetch(FetchDescriptor<PaperIndex>(predicate: #Predicate { $0.owner == owner }))) ?? [] { store.context.delete(r) }
        store.context.insert(PaperIndex(owner, i))
    }
    /// Reads the parts of the attached file `a`, which is new or has other words now, and ties them.
    func know(_ a: Attached) {
        put(a.id, PaperParts(a, in: store.media))
        if ready, book?.sizes.isEmpty == false { tie(parts([])) }
    }
    /// Deletes cached `PaperIndex` rows for deleted folders or attached files without saving, so callers keep their transaction boundary.
    static func dropIndex(_ owners: [UUID], in context: ModelContext) {
        guard !owners.isEmpty else { return }
        for r in (try? context.fetch(FetchDescriptor<PaperIndex>(predicate: #Predicate { owners.contains($0.owner) }))) ?? [] { context.delete(r) }
    }
    func forgetIndex(_ owners: [UUID]) {
        guard !owners.isEmpty else { return }
        for id in owners { index[id] = nil; fresh.remove(id) }
        Self.dropIndex(owners, in: store.context)
    }
    /// Reads the folders that changed since they were read.
    private func refresh() {
        guard ready else { return }
        let all = store.everyFolder, there = Set(all.map(\.id))
        let stale = index.compactMap { id, i in i.turn != PaperParts.chat && !there.contains(id) ? id : nil }
        if !stale.isEmpty { forgetIndex(stale) }
        for f in all where index[f.id]?.turn != f.turns { put(f.id, PaperParts(f.mails, turn: f.turns, in: FolderFiles.folder(store))) }
    }
    /// Looks when that was not done or did not work out. Nobody needs it while nothing has a word.
    private func begin() { if !ready, looks == 0, book?.sizes.isEmpty == false { look() } }
    /// Reads what is new in the store without holding up the screen, and ties it. What was not read yet asks until then.
    @discardableResult private func look() -> Task<Bool, Never> {
        let before = looking, store = store, t = Task { [weak self] in _ = await before?.value; return await self?.look(in: store) ?? false }
        looking = t; looks += 1
        return t
    }
    /// Returns when the look that is under way is done.
    func looked() async { _ = await looking?.value }
    /// Looks again and returns when that is done, for what needs every tie, as a backup does.
    /// Fails when the marks cannot be read, or the papers cannot while one is private.
    func settled() async throws {
        guard let b = book else { throw Self.unread }
        if b.sizes.isEmpty {
            // What a restore brings is not known. A word that comes later looks for it.
            ready = ready && (try? store.context.fetchCount(FetchDescriptor<Attached>(predicate: #Predicate { !$0.gone }))) == index.values.count { $0.turn == PaperParts.chat }
            return
        }
        try? store.context.save()
        if await !look().value, book?.hides != false { throw Self.unread }
    }
    static let unread = ToolFault("Caboose could not check your private papers. Try again.")
    private func look(in store: Store) async -> Bool {
        defer { looks -= 1 }
        let marks = book.map { Array($0.rows.values) } ?? []
        guard let got = await read(store.container, store.media, FolderFiles.folder(store), marks) else { return false }
        let was = ready, old = Set(index.keys)
        index = got.all.merging(index.filter { fresh.contains($0.key) }) { _, new in new }
        for id in fresh { if let i = index[id] { put(id, i) } }
        fresh = []
        hashes.merge(got.hashes) { mine, _ in mine }
        ready = true
        settle()
        if !was || Set(index.keys) != old { turn += 1 }
        return true
    }

    /// A part of a paper that is hashed only when a known one is as long.
    private struct Part { let size: Int, key: () -> Key? }
    private func part(_ u: URL) -> Part? { ((try? FileManager.default.attributesOfItem(atPath: u.path))?[.size] as? Int).map { n in Part(size: n) { [weak self] in self?.key(u) } } }
    private func part(_ s: String) -> Part? { s.isBlank ? nil : Part(size: s.utf8.count) { Self.key(s) } }

    /// The papers of the folders and chats, as far as they were read, of which one part has a word or is one of `keys`, with all their parts, see
    /// `PaperLock.tie`.
    private func parts(_ keys: [Key]) -> [PaperLock.Parts] {
        guard let b = book else { return [] }
        let firsts = Set(keys.map { b.rows[$0.hash]?.first ?? $0.hash }), folders = FolderFiles.folder(store)
        var known = Set<String>(), sizes = Set<Int>(), read: [String: Key?] = [:]
        func know(_ hash: String, _ size: Int) { known.insert(hash); sizes.insert(size) }
        for k in keys { know(k.hash, k.size) }
        for r in b.rows.values where b.said(r) != nil || firsts.contains(r.first) { know(r.hash, r.size) }
        guard !known.isEmpty else { return [] }
        /// Its place is made only for one that is as long as a known one, or whose words are known.
        func file(_ p: PaperParts.Paper, _ chat: Bool) -> Key? {
            guard let n = p.file else { return nil }
            if let k = read[n] { return k }
            let k = key((chat ? store.media : folders).appending(path: n, directoryHint: .notDirectory)); read[n] = .some(k)
            return k
        }
        var left = index.values.flatMap { i in i.papers.map { (chat: i.turn == PaperParts.chat, paper: $0) } }, out: [PaperLock.Parts] = [], more = true
        while more {
            more = false
            left = left.filter { chat, paper in
                guard paper.words.contains(where: { known.contains($0.hash) }) || sizes.contains(paper.size) && file(paper, chat).map({ known.contains($0.hash) }) == true else { return true }
                let p = PaperLock.Parts(file: file(paper, chat), words: paper.words)
                out.append(p); more = true
                for k in p.all { know(k.hash, k.size) }
                return false
            }
        }
        return out
    }
    private func tie(_ papers: [PaperLock.Parts]) { write { b in PaperLock.tie(Array(b.rows.values), papers, now: Date.now.milliseconds).filter { $0 != b.rows[$0.hash] } } }
    /// Ties the parts of each paper with a word together, so that the word stays with what is left when a part is gone. Called before that can be, as
    /// for a backup, and for the words from before parts were tied. Before the store was read it begins that, and `look` ties them then.
    func settle() { begin(); if ready, book?.sizes.isEmpty == false { refresh(); tie(parts([])) } }
    /// The words of the file `u` become `new` in place of `old`, said before they are written: a backup may have the old ones, and a word that comes
    /// later counts for all.
    func reread(_ u: URL, _ old: Data, _ new: Data) {
        guard !old.isEmpty, old != new, let k = key(u) else { return }
        let words = [old, new].filter { !$0.isEmpty }.map { Self.key($0) }
        refresh()
        tie(parts(words + [k]) + [.init(file: k, words: words)])
    }

    /// Caboose made `to` out of `from`, such as a smaller photo. Said before `to` is shown, also when nobody said anything yet: a word that comes
    /// later counts for both.
    func copied(_ from: Key, _ to: Key) {
        guard from.hash != to.hash else { return }
        let now = Date.now.milliseconds
        write { b in
            let a = b.rows[from.hash], c = b.rows[to.hash]
            // A copy from before there were rows may have a word already.
            if a == nil, let c { return [PrivateRow(hash: from.hash, size: from.size, first: c.first, word: nil, at: now)] }
            guard var c else {
                let source = a == nil ? [PrivateRow(hash: from.hash, size: from.size, first: from.hash, word: nil, at: now)] : []
                return source + [PrivateRow(hash: to.hash, size: to.size, first: a?.first ?? from.hash, word: nil, at: now)]
            }
            guard b.said(c) == nil, let a, b.said(a) != nil else { return [] }
            c.first = a.first
            return [c]
        }
    }
    /// The same for `to` out of several files, such as the pages of one document: private when one of them is.
    func copied(_ from: [Data], _ to: Data) {
        if from.count == 1 { copied(Self.key(from[0]), Self.key(to)) } else if from.contains(where: { word($0) == true }) { say([Self.key(to)], true) }
    }

    var all: [PrivateRow] { ((try? store.context.fetch(FetchDescriptor<PrivatePaper>())) ?? []).map(\.row).sorted { ($0.at, $0.hash) < ($1.at, $1.hash) } }
    /// Reads the store again, after a restore that did not work out.
    func reread() { kept = nil; index = [:]; ready = false; turn += 1; begin() }
    /// The rows of a backup, before anything of it is on the phone, see `PaperLock.merge`. The restore saves them with the rest, or none of it.
    func merge(_ came: [PrivateRow]) throws {
        settle()
        let here = try store.context.fetch(FetchDescriptor<PrivatePaper>()).map(\.row)
        replace(PaperLock.merge(here, came, filed: came.contains { $0.word == false } ? filed(Set((here + came).map(\.size))) : []))
    }
    /// What the papers in the folders of this phone are known by, their files and their words, of those that are as long as one of `sizes`.
    private func filed(_ sizes: Set<Int>) -> Set<String> {
        Set(store.everyFolder.flatMap(\.mails).filter(\.isPaper).flatMap { p in [file(p).flatMap(part), part(p.text)].compactMap { x in x.flatMap { sizes.contains($0.size) ? $0.key()?.hash : nil } } })
    }
    func replace(_ l: [PrivateRow]) {
        for r in (try? store.context.fetch(FetchDescriptor<PrivatePaper>())) ?? [] { store.context.delete(r) }
        for r in l { store.context.insert(PrivatePaper(r)) }
        kept = Book(l); turn += 1
        begin()
    }

    /// Hashes of `files`, `texts` and `data` that match any unmarked group (`word == nil` across the whole group). Used before deleting owning data.
    func hashes(files: [URL], texts: [String] = [], data: [Data] = []) -> Set<String> {
        guard let b = book, !b.rows.isEmpty else { return [] }
        let maybe = PaperLock.unneeded(Array(b.rows.values), live: [])
        guard !maybe.isEmpty else { return [] }
        let sizes = Set(maybe.compactMap { b.rows[$0]?.size })
        var out = Set<String>()
        for u in files {
            guard let size = (try? FileManager.default.attributesOfItem(atPath: u.path))?[.size] as? Int, sizes.contains(size), let h = hash(u)?.hash else { continue }
            out.insert(h)
        }
        for s in texts where !s.isBlank {
            let d = Data(s.utf8)
            if sizes.contains(d.count) { out.insert(HealthBring.sha256(d)) }
        }
        for d in data where !d.isEmpty && sizes.contains(d.count) { out.insert(HealthBring.sha256(d)) }
        return out
    }
    func hashes(of folder: Folder) -> Set<String> {
        let dir = FolderFiles.folder(store)
        let papers = folder.mails.filter(\.isPaper)
        return hashes(files: papers.compactMap { $0.file.map { dir.appending(path: $0.name) } }, texts: papers.map(\.text))
    }
    func hashes(of attached: [Attached]) -> Set<String> {
        let live = attached.filter { !$0.gone }
        let files = live.flatMap { a in (a.original.isEmpty ? [] : [store.media.appending(path: a.original)]) + a.shots.map { store.media.appending(path: $0) } }
        let texts = live.map { BackupWords.body($0.sent) }.filter { !BackupWords.blank($0) }
        return hashes(files: files, texts: texts, data: live.map(\.words))
    }
    private func names(of e: Entry) -> [String] {
        var out: [String] = []
        if let f = e.file { out.append(f) }
        out.append(contentsOf: e.bill?.files ?? [])
        out.append(contentsOf: e.form?.files ?? [])
        out.append(contentsOf: e.letter?.media ?? [])
        return out
    }
    func hashes(of entries: [Entry]) -> Set<String> {
        let files = entries.flatMap { names(of: $0).map { store.media.appending(path: $0) } }
        return hashes(files: files).union(hashes(of: entries.flatMap(\.files)))
    }
    func hashes(of waiting: [Waiting]) -> Set<String> {
        let files = waiting.flatMap { w in w.photos.map { store.media.appending(path: $0) } }
        return hashes(files: files).union(hashes(of: waiting.flatMap(\.files)))
    }
    /// Hashes of live files and texts whose byte length is in `sizes`, across folders (all states for Undo), chats, waiting messages and documents.
    private func liveHashes(for sizes: Set<Int>) -> Set<String> {
        guard !sizes.isEmpty else { return [] }
        let ctx = store.context
        var out = Set<String>()
        func addFile(_ u: URL) {
            guard let size = (try? FileManager.default.attributesOfItem(atPath: u.path))?[.size] as? Int, sizes.contains(size), let h = hash(u)?.hash else { return }
            out.insert(h)
        }
        func addText(_ s: String) {
            guard !s.isBlank else { return }
            let d = Data(s.utf8)
            if sizes.contains(d.count) { out.insert(HealthBring.sha256(d)) }
        }
        func addData(_ d: Data) { if !d.isEmpty && sizes.contains(d.count) { out.insert(HealthBring.sha256(d)) } }
        let foldersDir = FolderFiles.folder(store)
        for f in store.everyFolder where !f.isDeleted {
            for m in f.mails where m.isPaper {
                if let file = m.file { addFile(foldersDir.appending(path: file.name)) }
                addText(m.text)
            }
        }
        for e in ((try? ctx.fetch(FetchDescriptor<Entry>())) ?? []) where !e.isDeleted {
            for n in names(of: e) { addFile(store.media.appending(path: n)) }
        }
        for w in ((try? ctx.fetch(FetchDescriptor<Waiting>())) ?? []) where !w.isDeleted {
            for n in w.photos { addFile(store.media.appending(path: n)) }
        }
        for a in ((try? ctx.fetch(FetchDescriptor<Attached>())) ?? []) where !a.isDeleted && !a.gone && a.entry?.isDeleted != true && a.waiting?.isDeleted != true {
            if !a.original.isEmpty { addFile(store.media.appending(path: a.original)) }
            for n in a.shots { addFile(store.media.appending(path: n)) }
            addData(a.words)
            let body = BackupWords.body(a.sent)
            if !BackupWords.blank(body) { addText(body) }
        }
        for v in ((try? ctx.fetch(FetchDescriptor<DocVersion>())) ?? []) where !v.isDeleted && v.document?.isDeleted != true {
            for n in DocPictures.used(v.text) { addFile(store.media.appending(path: n)) }
        }
        return out
    }
    /// Deletes rows from groups with no user word (`word == nil` across the group) and no live owner.
    /// Pass `candidates` when deleting specific data so fresh rows are dropped right away; pass `before` on background sweeps to spare in-flight drafts.
    func prune(_ candidates: Set<String>? = nil, before: Int? = nil, save: Bool = true) {
        if let candidates, candidates.isEmpty { return }
        guard let b = book, !b.rows.isEmpty else { return }
        let all = Array(b.rows.values)
        let maybe = PaperLock.unneeded(all, live: [], candidates: candidates, before: before)
        guard !maybe.isEmpty else { return }
        let sizes = Set(maybe.compactMap { b.rows[$0]?.size })
        let live = liveHashes(for: sizes)
        let drop = PaperLock.unneeded(all, live: live, candidates: candidates, before: before)
        guard !drop.isEmpty, let there = try? store.context.fetch(FetchDescriptor<PrivatePaper>()) else { return }
        var rows = b.rows
        for r in there where drop.contains(r.sha) { store.context.delete(r); rows[r.sha] = nil }
        if save { try? store.context.save() }
        kept = Book(Array(rows.values)); turn += 1
    }
}
