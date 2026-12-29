import Foundation
import Synchronization

/// What the model asks for, as the computer takes it. The Android app reads the same, held by `computer/jobs.json`.
nonisolated enum JobArgs {
    /// The new files of this phone, as the contract calls their folder.
    static let own = "own"
    /// The same folder for the person and the model, as the page of the computer calls it.
    static let ours = ComputerPageWords.own
    static let most = 500
    private static let side = 1600

    enum Read: Equatable, Sendable {
        /// `folder` is the name of the folder that it is put into or sorted.
        case what(ComputerWhat, folder: String)
        case step(Int, ComputerStep)
        /// The person types it on the phone. What the model gives as text is not even looked at.
        case secret(Int)
        /// The first is for the model, which can ask again. `said` is for the person too, empty when only the call was unclear.
        case not(String, said: String = "")
    }

    static func number(_ a: Arguments, _ k: String) -> Int? {
        a.int(k) ?? Double(a.text(k)).flatMap { Int(exactly: $0.rounded(.towardZero)) }
    }
    /// The shared folder that a call is about, which can tell which computer is meant.
    static func root(_ a: Arguments) -> String {
        let first = (texts(a, "files") + texts(a, "folder")).first ?? ""
        return String(first.drop { $0 == "/" }.prefix { $0 != "/" })
    }

    private static func texts(_ a: Arguments, _ k: String) -> [String] {
        let v = a.json[k]
        return (v?.items?.compactMap(\.word) ?? [v?.word].compactMap(\.self)).map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }.filter { !$0.isEmpty }
    }
    static func bare(_ path: String) -> String { var p = path; while p.hasSuffix("/") { p.removeLast() }; return p }

    /// "Holiday/2024/a.jpg" as the folder and the path in it. A name may have a slash, so the longest one that fits counts, and of two that
    /// differ in capitals the one spelled so.
    static func pick(_ ref: String, _ folders: [SharedFolder]) -> ComputerPick? {
        var r = String(ref.trimmingCharacters(in: .whitespacesAndNewlines).drop { $0 == "/" })
        if r.hasPrefix("Caboose’s") { r = "Caboose's" + r.dropFirst(9) }
        let low = r.lowercased()
        // An older chat still has the word of the contract.
        // Of two folders of one name, the one that is asked about by its id, see `twice`.
        let fits = (folders.map { ($0.name, $0.id) } + folders.map { ($0.id, $0.id) } + [(ours, own), (own, own)]).filter { n, _ in low == n.lowercased() || low.hasPrefix(n.lowercased() + "/") }
        guard let (name, id) = fits.max(by: { ($0.0.count, r.hasPrefix($0.0) ? 1 : 0) < ($1.0.count, r.hasPrefix($1.0) ? 1 : 0) }) else { return nil }
        let rest = r.dropFirst(name.count)
        return ComputerPick(folder: id, path: String(rest.hasPrefix("/") ? rest.dropFirst() : rest))
    }

    /// What tells a folder from another of its name, for the person. The desktop will send an optional `place` of a folder later, the name of the
    /// folder that it lies in: it is shown first, here and nowhere else. `names` are some of its files, for two that hold the same.
    private static func holds(_ f: SharedFolder, _ names: [String] = []) -> String {
        JobWords.files(f.files) + (names.isEmpty ? "" : " (" + names.prefix(fileNames).map { "\"\($0)\"" }.joined(separator: ", ") + ")") + (f.away != nil ? ", not there now" : "")
    }
    /// At most so many files of a folder are named.
    static let fileNames = 2
    /// Those of `same` that only their files tell apart: another has the same count and state.
    private static func likes(_ same: [SharedFolder]) -> [SharedFolder] { same.filter { f in same.filter { holds($0) == holds(f) }.count > 1 } }
    private static func said(_ f: SharedFolder, _ same: [SharedFolder], _ names: [ComputerId: [String]]) -> String { holds(f, likes(same).contains(f) ? names[f.id] ?? [] : []) }
    /// How the model names each of `same`, which have one name: by the id. `names`: some files of each, see `alike`.
    static func apart(_ same: [SharedFolder], _ names: [ComputerId: [String]] = [:]) -> String { same.map { "\($0.id) is the one with \(said($0, same, names))" }.joined(separator: "; ") }

    /// The names of the folders that a job speaks of, in the order that it looks at them.
    static func refs(_ a: Arguments) -> [String] { a.text("do") == "put" ? [a.text("folder")] : texts(a, "files") }

    /// The folders of one name that `ref` names equally well, none where it means one folder, also when it is an id.
    static func twins(_ ref: String, _ folders: [SharedFolder]) -> [SharedFolder] {
        let r = String(ref.trimmingCharacters(in: .whitespacesAndNewlines).drop { $0 == "/" }), low = r.lowercased()
        if folders.contains(where: { low == $0.id.lowercased() || low.hasPrefix($0.id.lowercased() + "/") }) { return [] }
        func key(_ f: SharedFolder) -> Int { f.name.count * 2 + (r.hasPrefix(f.name) ? 1 : 0) }
        let fits = folders.filter { !$0.name.isEmpty && (low == $0.name.lowercased() || low.hasPrefix($0.name.lowercased() + "/")) }
        guard let top = fits.map(key).max() else { return [] }
        let same = fits.filter { key($0) == top }
        return same.count < 2 ? [] : same
    }
    /// The twins of `ref` that only some of their files can tell apart, see `twice`: the caller looks for those.
    static func alike(_ ref: String, _ folders: [SharedFolder]) -> [SharedFolder] { likes(twins(ref, folders)) }

    /// Two folders of one name, which `ref` names equally well: the first is not taken without a word. One short question shows both. The contract
    /// gives no place of a folder, so each is shown by what it holds, and by up to `fileNames` of its files where another holds the same (`names`, by
    /// the id, for those of `alike`). The person's answer is what picks one: the model then names it by its id.
    /// Nil where `ref` means one folder, also when it is an id.
    static func twice(_ ref: String, _ folders: [SharedFolder], _ names: [ComputerId: [String]] = [:]) -> Read? {
        let same = twins(ref, folders)
        if same.isEmpty { return nil }
        let which = same.map { "one with \(said($0, same, names))" }.joined(separator: same.count == 2 ? " and " : ", ")
        let count = switch same.count { case 2: "Two"; case 3: "Three"; default: "\(same.count)" }
        return .not("Ask the user which one, in one short question. Take none of them without the answer. Then call again with its id in place of the name, and a path after a slash as usual: \(apart(same, names)).",
                    said: "\(count) folders are called \(same[0].name): \(which).")
    }

    /// "Best" as "Holiday/Best", for a name alone, which is what people say. Nil when no folder in `places` has it, or more than one.
    static func within(_ name: String, _ places: [(String, [ComputerItem])]) -> String? {
        let bare = name.trimmingCharacters(in: .whitespacesAndNewlines.union(.init(charactersIn: "/")))
        let all = places.flatMap { at, items in items.filter { $0.files != nil && $0.name.caseInsensitiveCompare(bare) == .orderedSame }.map { ref(at, $0.path) } }
        return all.count == 1 ? all[0] : nil
    }

    /// `name` as it is spelled among `items`. A disk may tell capitals apart, and a model or a person does not.
    static func spelled(_ name: String, _ items: [ComputerItem]) -> String {
        if items.contains(where: { $0.name == name }) { return name }
        let same = items.filter { $0.name.caseInsensitiveCompare(name) == .orderedSame }
        return same.count == 1 ? same[0].name : name
    }

    /// The other way round, so that the model can send back what it read.
    static func ref(_ folder: String, _ path: String) -> String { path.isEmpty ? folder : "\(folder)/\(path)" }

    private static let seen = Mutex<[String: String]>([:])
    /// Where a step is written the names of the folders are known: its title says the name of a folder, see `shown`, and never its id.
    static func remember(_ folders: [SharedFolder]) { seen.withLock { m in for f in folders where !f.name.isEmpty { m[f.id.lowercased()] = f.name } } }

    /// A name that a model gave, with the word of the contract put into that of the person, and an id put into the name of its folder, or "a folder" where nobody can name it.
    static func shown(_ ref: String) -> String {
        let first = String(ref.prefix { $0 != "/" })
        if ref == own || ref.hasPrefix("\(own)/") { return ours + ref.dropFirst(own.count) }
        // An id as the computer makes it: "f-" and hex.
        guard first.lowercased().hasPrefix("f-"), first.count > 2, first.dropFirst(2).allSatisfy(\.isHexDigit) else { return ref }
        let rest = ref.dropFirst(first.count)
        return JobArgs.ref(seen.withLock { $0[first.lowercased()] } ?? "a folder", String(rest.hasPrefix("/") ? rest.dropFirst() : rest))
    }

    /// The one folder that the files of a job came from, nil when there are several.
    static func source(_ from: [ComputerPick], _ folders: [SharedFolder]) -> String? {
        let all = Set(from.map { f in ComputerPick(folder: f.folder, path: f.path.lastIndex(of: "/").map { String(f.path[..<$0]) } ?? "") })
        guard all.count == 1, let one = all.first else { return nil }
        let root = name(one.folder, folders)
        return root.isEmpty ? nil : ref(root, one.path)
    }

    /// What a person reads of a call that did not say all of it.
    private static func unclear(_ what: String) -> String { "It was not clear \(what), so nothing was done." }
    private static func takes(_ job: ComputerJob) -> String { switch job { case .joinPdfs, .splitPdf: "PDFs"; case .unzip: "zip files"; case .zip: "files"; default: "photos" } }

    private static let photos: Set = ["jpg", "jpeg", "png", "webp", "heic", "heif", "tif", "tiff", "bmp", "gif", "avif"]
    private static func ending(_ name: String) -> String { name.lastIndex(of: ".").map { name[name.index(after: $0)...].lowercased() } ?? "" }
    private static func fits(_ job: ComputerJob, _ name: String) -> Bool {
        switch job {
        case .smallerPhotos, .turnPhotos, .photosTo: photos.contains(ending(name))
        case .joinPdfs, .splitPdf: ending(name) == "pdf"
        case .unzip: ending(name) == "zip"
        case .zip: true
        }
    }

    /// Nil when it does not say which job.
    private static func job(_ a: Arguments) -> ComputerJob? {
        let name = a.text("name")
        switch a.text("do") {
        case "smaller": return .smallerPhotos(.init(side: number(a, "side").flatMap { $0 > 0 ? $0 : nil } ?? side))
        case "turn": return number(a, "degrees").flatMap { [90, 180, 270].contains($0) ? .turnPhotos(.init(degrees: $0)) : nil }
        case "jpeg", "png": return .photosTo(.init(format: a.text("do")))
        case "join": return .joinPdfs(.init(name: name.isEmpty ? "Joined" : name))
        case "split": let pages = texts(a, "pages"); return pages.isEmpty ? nil : .splitPdf(.init(pages: pages))
        case "zip": return .zip(.init(name: name.isEmpty ? "Files" : name))
        case "unzip": return .unzip
        default: return nil
        }
    }

    private static func noFolder(_ ref: String, _ folders: [SharedFolder]) -> Read {
        .not("\"\(ref)\" is in no folder that this phone sees. The folders: \((folders.map(\.name) + [ours]).joined(separator: ", ")). Look with computer_files where it is, and take no other folder in its place. The user adds a folder at the computer.", said: unclear(ref.isEmpty ? "which folder is meant" : "in which folder \"\(ref)\" is"))
    }
    private static func name(_ id: ComputerId, _ folders: [SharedFolder]) -> String { id == own ? ours : folders.first { $0.id == id }?.name ?? "" }

    /// `list` gives the files right in a folder, nil when it cannot be read.
    @MainActor static func job(_ a: Arguments, _ folders: [SharedFolder], list: (ComputerPick) async -> [ComputerItem]?) async -> Read {
        if a.text("do") == "put" {
            if let asked = twice(a.text("folder"), folders) { return asked }
            guard let to = pick(a.text("folder"), folders) else { return noFolder(a.text("folder"), folders) }
            if to.folder == own { return .not("The folders of the user: \(folders.map(\.name).joined(separator: ", ")). Ask which one, when it is not clear.", said: "New files are in \(ours) already. I can put them into one of your folders.") }
            if a.text("work").isEmpty { return .not("To put files into a folder, name the \"work\" that made them.", said: unclear("which new files are meant")) }
            let inside = bare(to.path)
            return .what(.put(.init(work: a.text("work"), folder: to.folder, inside: inside)), folder: inside.isEmpty ? name(to.folder, folders) : inside)
        }
        guard let job = job(a) else {
            switch a.text("do") {
            case "turn": return .not("\"turn\" needs \"degrees\": 90, 180 or 270 to the right.", said: unclear("how far to turn the photos"))
            case "split": return .not("\"split\" needs \"pages\", such as [\"1-3\", \"7\"].", said: unclear("which pages go into which PDF"))
            default: return .not("\"do\" is one of smaller, turn, jpeg, png, join, split, zip, unzip, put.", said: unclear("what to do with the files"))
            }
        }
        if texts(a, "files").isEmpty { return .not("\"files\" names them, as folder/path. Look with computer_files first.", said: unclear("which files are meant")) }
        var from: [ComputerPick] = []
        for ref in texts(a, "files") {
            if let asked = twice(ref, folders) { return asked }
            guard let pick = pick(ref, folders) else { return noFolder(ref, folders) }
            // A folder stands for the files right in it that the job can take.
            if !pick.path.isEmpty, !pick.path.hasSuffix("/"), pick.path.split(separator: "/").last?.contains(".") == true { from.append(pick); continue }
            guard let files = await list(ComputerPick(folder: pick.folder, path: bare(pick.path))) else { return .not("Look with computer_files.", said: "\"\(ref)\" cannot be read now, so nothing was done.") }
            from += files.filter { $0.files == nil && fits(job, $0.name) }.map { ComputerPick(folder: pick.folder, path: $0.path) }
        }
        if from.isEmpty { return .not("This job takes \(takes(job)). Look with computer_files first.", said: "No file there fits this job, so nothing was done.") }
        if from.count > most { return .not("Ask which of them, or do it in parts.", said: "These are \(from.count) files, and one job takes at most \(most). So nothing was done.") }
        if case .splitPdf = job, from.count > 1 { return .not("\"split\" takes one PDF at a time.", said: unclear("which PDF to split")) }
        return .what(.job(.init(job: job, from: from)), folder: "")
    }

    /// The folder with the old files and the one with the new ones of a job.
    struct Made: Equatable, Sendable { let old: ComputerPick, new: ComputerPick }
    /// Those of the job that the chat did last. Nil when that was something else, or it was not one folder each.
    static func made(_ notes: [JobNote]) -> Made? {
        func one(_ l: [ComputerPick]) -> ComputerPick? {
            let all = Set(l.map { p in ComputerPick(folder: p.folder, path: p.path.lastIndex(of: "/").map { String(p.path[..<$0]) } ?? "") })
            return all.count == 1 ? all.first : nil
        }
        guard let note = notes.last, case .job(let job)? = note.what, case .ended(let out)? = note.last?.state,
              let old = one(job.from), let new = one(out.files.map { ComputerPick(folder: own, path: $0.path) }), !new.path.isEmpty else { return nil }
        return Made(old: old, new: new)
    }

    /// "That folder" can be the one with the old files or the one with the new ones. When `sort` takes one of the two of `made` and the person,
    /// who `said` it, named neither, the card offers the other.
    static func other(_ sort: Read, _ made: Made?, said: String, _ folders: [SharedFolder]) -> (what: ComputerWhat, folder: String)? {
        guard case .what(.sort(let s), _) = sort, let made else { return nil }
        let named = ComputerPick(folder: s.folder, path: s.inside ?? "")
        guard let it = named == made.old ? made.new : named == made.new ? made.old : nil else { return nil }
        for p in [made.old, made.new] {
            let root = name(p.folder, folders), last = p.path.split(separator: "/").last.map(String.init) ?? root
            if root.isEmpty || said.range(of: last, options: .caseInsensitive) != nil { return nil }
        }
        let root = name(it.folder, folders)
        return (.sort(.init(folder: it.folder, inside: it.path.isEmpty ? nil : it.path, by: s.by)), it.path.isEmpty ? root : "\(it.path) in \(root)")
    }
    /// The words on the card for `other`.
    static func instead(_ other: (what: ComputerWhat, folder: String)) -> String {
        let inside: String? = if case .sort(let s) = other.what { s.inside } else { nil }
        return "Sort \(inside?.split(separator: "/").last.map(String.init) ?? other.folder) instead"
    }

    /// `inside`: this computer, called `at`, sorts more than whole folders that were added. An older one leaves out what it does not know, and would
    /// sort all of the folder. `made`: see there, so that the person hears which folder they may have meant.
    static func sort(_ a: Arguments, _ folders: [SharedFolder], inside: Bool, at: String, made: Made? = nil) -> Read {
        if let asked = twice(a.text("folder"), folders) { return asked }
        guard let to = pick(a.text("folder"), folders) else { return noFolder(a.text("folder"), folders) }
        let path = bare(to.path), root = name(to.folder, folders)
        if !inside, to.folder == own {
            let old = made.flatMap { $0.old.folder != own && $0.old.path.isEmpty ? name($0.old.folder, folders) : nil } ?? ""
            return .not("Sort no other folder in its place without a yes. The user may mean the folder that the old files are in: ask in the same short answer if that one is to be sorted. computer_job with do=put and the work that made the files puts them into a folder, when the user wants that.",
                        said: "These are new files from a job, in \(ours). \(at) sorts only a whole folder that was added to it, so they can't be sorted here. I can \(old.isEmpty ? "" : "sort \(old), where the old ones are, or ")put them into one of your folders.")
        }
        if !inside, !path.isEmpty {
            return .not("Do not sort \(root) in its place, that would move other files. The user can add \(path) as a folder of its own at the computer.",
                        said: "\(at) sorts only a whole folder that was added to it. \(path) is inside \(root), so nothing was sorted.")
        }
        guard let by = ComputerSortBy(rawValue: a.text("by")) else { return .not("\"by\" is day, month, year or kind.", said: unclear("whether to sort by day, month, year or kind")) }
        return .what(.sort(.init(folder: to.folder, inside: path.isEmpty ? nil : path, by: by)), folder: path.isEmpty ? root : "\(path) in \(root)")
    }

    static func step(_ a: Arguments) -> Read {
        guard let n = number(a, "number") else { return .not("\"number\" says which part of the page.") }
        let text = a.json["text"]?.word
        switch a.text("do") {
        case "press": return .step(n, .press(.init(means: String(a.text("means").prefix(200)))))
        case "type": return text.map { .step(n, .type(.init(text: $0))) } ?? .not("\"type\" needs \"text\".")
        case "choose": return text.map { .step(n, .choose(.init(option: $0))) } ?? .not("\"choose\" needs the option as \"text\".")
        case "secret": return .secret(n)
        case "tick": return .step(n, .tick(.init(on: a.json["on"] == nil ? true : a.yes("on"))))
        default: return .not("\"do\" is one of press, type, choose, tick, secret.")
        }
    }

    /// Which of the computers called `names` a call means that `asked` for one, by their places: the one of that name.
    /// With one computer it is that one, whatever the call says. A blank name or one that fits none counts when the person's own words, `said`, name
    /// exactly one. Else a blank name means all of them, and with a wrong one the list is empty: ask.
    static func which(_ asked: String, _ names: [String], said: String) -> [Int] {
        if names.count == 1 { return [0] }
        let same = names.indices.filter { names[$0].caseInsensitiveCompare(asked) == .orderedSame }
        if !same.isEmpty { return same }
        // The longest first, and what it took is gone: "Studio 2" does not name "Studio" too.
        var left = said, found: [Int] = []
        for i in names.indices.sorted(by: { names[$0].count > names[$1].count }) {
            let name = "(?<![\\p{L}\\p{N}])\(NSRegularExpression.escapedPattern(for: names[i]))(?![\\p{L}\\p{N}])"
            let rest = left.replacingOccurrences(of: name, with: " ", options: [.regularExpression, .caseInsensitive])
            if rest != left { found.append(i); left = rest }
        }
        return found.count == 1 ? found : asked.isEmpty ? Array(names.indices) : []
    }

    /// "library.example/loans" as the website that somebody added, and the page on it.
    static func website(_ address: String) -> (website: String, page: String?) {
        let given = address.trimmingCharacters(in: .whitespacesAndNewlines), cut = given.range(of: "://")
        let rest = cut.map { String(given[$0.upperBound...]) } ?? given
        let host = String(rest.prefix { !"/?#".contains($0) })
        return (host.lowercased(), bare(rest) == host ? nil : cut != nil ? given : "https://\(rest)")
    }
}
