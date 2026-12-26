import Foundation

/// What the model asks for, as the computer takes it. The Android app reads the same, held by `computer/jobs.json`.
nonisolated enum JobArgs {
    /// The new files of this phone, as the contract calls their folder.
    static let own = "own"
    static let most = 500
    private static let side = 1600

    enum Read: Equatable, Sendable {
        /// `folder` is the name of the folder that it is put into or sorted.
        case what(ComputerWhat, folder: String)
        case step(Int, ComputerStep)
        /// The person types it on the phone. What the model gives as text is not even looked at.
        case secret(Int)
        /// For the model, which can ask again.
        case not(String)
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

    /// "Holiday/2024/a.jpg" as the folder and the path in it. A name may have a slash, so the longest one that fits counts.
    static func pick(_ ref: String, _ folders: [SharedFolder]) -> ComputerPick? {
        let r = String(ref.trimmingCharacters(in: .whitespacesAndNewlines).drop { $0 == "/" }), low = r.lowercased()
        let fits = (folders.map { ($0.name, $0.id) } + [(own, own)]).filter { n, _ in low == n.lowercased() || low.hasPrefix(n.lowercased() + "/") }
        guard let (name, id) = fits.max(by: { $0.0.count < $1.0.count }) else { return nil }
        let rest = r.dropFirst(name.count)
        return ComputerPick(folder: id, path: String(rest.hasPrefix("/") ? rest.dropFirst() : rest))
    }

    /// The other way round, so that the model can send back what it read.
    static func ref(_ folder: String, _ path: String) -> String { path.isEmpty ? folder : "\(folder)/\(path)" }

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
        .not("\"\(ref)\" is in no folder that this phone sees. The folders: \(folders.map(\.name).joined(separator: ", ")). The user adds a folder at the computer.")
    }
    private static func name(_ id: ComputerId, _ folders: [SharedFolder]) -> String { folders.first { $0.id == id }?.name ?? "" }

    /// `list` gives the files right in a folder, nil when it cannot be read.
    @MainActor static func job(_ a: Arguments, _ folders: [SharedFolder], list: (ComputerPick) async -> [ComputerItem]?) async -> Read {
        if a.text("do") == "put" {
            guard let to = pick(a.text("folder"), folders), to.folder != own else { return noFolder(a.text("folder"), folders) }
            if a.text("work").isEmpty { return .not("To put files into a folder, name the \"work\" that made them.") }
            let inside = bare(to.path)
            return .what(.put(.init(work: a.text("work"), folder: to.folder, inside: inside)), folder: inside.isEmpty ? name(to.folder, folders) : inside)
        }
        guard let job = job(a) else {
            switch a.text("do") {
            case "turn": return .not("\"turn\" needs \"degrees\": 90, 180 or 270 to the right.")
            case "split": return .not("\"split\" needs \"pages\", such as [\"1-3\", \"7\"].")
            default: return .not("\"do\" is one of smaller, turn, jpeg, png, join, split, zip, unzip, put.")
            }
        }
        var from: [ComputerPick] = []
        for ref in texts(a, "files") {
            guard let pick = pick(ref, folders) else { return noFolder(ref, folders) }
            // A folder stands for the files right in it that the job can take.
            if !pick.path.isEmpty, !pick.path.hasSuffix("/"), pick.path.split(separator: "/").last?.contains(".") == true { from.append(pick); continue }
            guard let files = await list(ComputerPick(folder: pick.folder, path: bare(pick.path))) else { return .not("\"\(ref)\" cannot be read now.") }
            from += files.filter { $0.files == nil && fits(job, $0.name) }.map { ComputerPick(folder: pick.folder, path: $0.path) }
        }
        if from.isEmpty { return .not("There is no file for this job. Look with computer_files first.") }
        if from.count > most { return .not("These are \(from.count) files, and one job takes at most \(most).") }
        if case .splitPdf = job, from.count > 1 { return .not("\"split\" takes one PDF at a time.") }
        return .what(.job(.init(job: job, from: from)), folder: "")
    }

    static func sort(_ a: Arguments, _ folders: [SharedFolder]) -> Read {
        guard let to = pick(a.text("folder"), folders), to.folder != own else { return noFolder(a.text("folder"), folders) }
        if !to.path.isEmpty { return .not("Only a whole folder can be sorted, and not one inside it.") }
        guard let by = ComputerSortBy(rawValue: a.text("by")) else { return .not("\"by\" is day, month, year or kind.") }
        return .what(.sort(.init(folder: to.folder, by: by)), folder: name(to.folder, folders))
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

    /// "library.example/loans" as the website that somebody added, and the page on it.
    static func website(_ address: String) -> (website: String, page: String?) {
        let given = address.trimmingCharacters(in: .whitespacesAndNewlines), cut = given.range(of: "://")
        let rest = cut.map { String(given[$0.upperBound...]) } ?? given
        let host = String(rest.prefix { !"/?#".contains($0) })
        return (host.lowercased(), bare(rest) == host ? nil : cut != nil ? given : "https://\(rest)")
    }
}
