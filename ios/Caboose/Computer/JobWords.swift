import Foundation

/// The words of a job at the computer, for its card and for the model. The Android app says the same, held by `computer/jobs.json`.
nonisolated enum JobWords {
    struct Question {
        let title: String, lines: [String], rows: [String]
        /// The folder once more, for beside the buttons where large text moves the title out of sight.
        var at = ""
    }

    private static let undo = "You can undo it for 7 days."
    static let noPaying = "Caboose never buys or pays."
    /// Above a card that comes after a yes.
    static let changed = "It changed after the last yes, so Caboose asks again."
    static let fill = "Fill it in"
    /// A name for a control that the page gives none.
    private static let nameless = "something without a name"

    static func files(_ n: Int) -> String { count(n, "file") }
    private static func count(_ n: Int, _ one: String) -> String { n == 1 ? "1 \(one)" : "\(n) \(one)s" }
    private static func was(_ n: Int) -> String { n == 1 ? "was" : "were" }
    static func file(_ pick: ComputerPick) -> String { last(pick.shown) }
    private static func last(_ path: String) -> String { path.split(separator: "/", omittingEmptySubsequences: false).last.map(String.init) ?? path }

    static func website(_ address: String) -> String {
        let rest = address.range(of: "://").map { String(address[$0.upperBound...]) } ?? address
        let host = String(rest.prefix { $0 != "/" && $0 != "?" })
        return host.hasPrefix("www.") ? String(host.dropFirst(4)) : host
    }
    private static func same(_ a: String, _ b: String) -> Bool {
        let x = website(a).lowercased(), y = website(b).lowercased()
        return x == y || x.hasSuffix(".\(y)") || y.hasSuffix(".\(x)")
    }

    /// The card that takes a password or a code: the website, the field, the computer. `since`: the day when the person signed in there before, or at the website `above` it.
    static func secret(code: Bool, website: String, field: String, at: String, since: String? = nil, above: String? = nil) -> String {
        ["Type the \(code ? "code" : "password") for \(website)",
         code ? nil : since.map { "You signed in \(above.map { "to \($0)" } ?? "there") \($0). Now the page asks for a password." },
         "It goes into \(field.isBlank ? "one field" : "the field \(label(field))") of that page at \(at), and nowhere else.",
         "Caboose does not keep it, and the AI does not see it."].compactMap(\.self).joined(separator: "\n")
    }

    /// What it is about, the same from the start to the end.
    static func title(_ note: JobNote) -> String {
        if let press = note.press { return "Press \(label(press.label))" }
        let folder = note.folder ?? ""
        return switch note.what {
        case .job(let w): title(w.job, w.from.count)
        case .put: "New files into \(folder)"
        case .sort(let w): "Sort \(folder) by \(w.by.rawValue)"
        case nil: "A job at \(ComputerWords.name(note.name))"
        }
    }

    private static func label(_ given: String) -> String { given.isBlank ? nameless : "\u{201C}\(ComputerText.clean(given, ComputerText.name))\u{201D}" }

    private static func title(_ job: ComputerJob, _ n: Int) -> String {
        switch job {
        case .smallerPhotos: n == 1 ? "A smaller copy of 1 photo" : "Smaller copies of \(n) photos"
        case .turnPhotos: n == 1 ? "A turned copy of 1 photo" : "Turned copies of \(n) photos"
        case .photosTo(let j): "\(count(n, "photo")) as \(j.format.uppercased())"
        case .joinPdfs: "One PDF from \(count(n, "PDF"))"
        case .splitPdf(let j): j.pages.count == 1 ? "A new PDF from pages \(j.pages[0])" : "\(j.pages.count) new PDFs from 1 PDF"
        case .zip: "A zip of \(files(n))"
        case .unzip: "Unpack \(count(n, "zip"))"
        }
    }

    /// `named` is the folder of the note. For a folder inside another one the computer gives the name of the one it sorts, and not of the one around it.
    static func question(_ card: ComputerOkCard, named: String = "") -> Question {
        var folder = "", around = "", site = "", page = ""
        switch card.place {
        case .folder(let p):
            let inside = p.inside ?? "", within = "\(inside) in "
            let same = named.range(of: within, options: [.caseInsensitive, .anchored])
            // Without the folder around it the card says only what it knows, and never a folder twice.
            let known = inside.split(separator: "/").last.map(String.init) == p.name ? "" : p.name
            let root = p.folder == JobArgs.own ? JobArgs.ours : inside.isEmpty ? p.name : same.map { String(named[$0.upperBound...]) } ?? known
            folder = inside.isEmpty ? root : inside; around = inside.isEmpty || root.isEmpty ? "" : ", inside \(root)"
        case .website(let p): site = p.website; page = website(p.address)
        }
        let rows = card.items.map(\.title).filter { !$0.isBlank }
        switch card.deed {
        case .press:
            let means = card.items.first?.title ?? "", sum = card.items.first?.note
            // The computer names the website that the press leads to, and the page that it is on.
            let given = page.isEmpty ? site : page, away = !site.isEmpty && !same(given, site)
            return Question(title: "Press \(label(card.thing)) on \(away ? given : site)?", lines: [
                away ? "This goes to \(site), another website." : "",
                means.isBlank ? "Caboose does not know what it does." : "What it should do: \(means)",
                sum.map { "This page shows \($0). \(noPaying)" } ?? "",
                "A press cannot be taken back."].filter { !$0.isEmpty }, rows: [])
        case .move: return Question(title: "Move \(files(card.count)) into \(count(card.folders ?? 1, "folder")) in \(folder)\(around)?", lines: ["Nothing is deleted. \(undo)"], rows: some(rows, card.count), at: "In \(folder)\(around)")
        case .put: return Question(title: "Put \(files(card.count)) into \(folder)?", lines: ["The files that are there stay as they are. \(undo)"], rows: some(rows, card.count), at: "Into \(folder)")
        case .delete: return Question(title: "Delete \(files(card.count)) in \(folder)?", lines: [undo], rows: some(rows, card.count), at: "In \(folder)")
        case .copy, .undo: return Question(title: "Go on with \(files(card.count)) in \(folder)?", lines: [undo], rows: some(rows, card.count), at: "In \(folder)")
        }
    }

    /// The word on the button.
    static func yes(_ card: ComputerOkCard) -> String { switch card.deed { case .press: "Press it"; case .move: "Move them"; case .put: "Put them there"; case .delete: "Delete them"; case .copy, .undo: "Go on" } }

    private static let most = 5
    private static func some(_ names: [String], _ all: Int) -> [String] {
        let shown = Array(names.prefix(all == most + 1 ? all : most))
        return shown.isEmpty || all <= shown.count ? shown : shown + ["and \(all - shown.count) more"]
    }
    static func names(_ files: [ComputerItem], _ all: Int) -> [String] { some(files.map { "\(ComputerText.clean($0.name, ComputerText.file)), \(ComputerPageWords.size($0.bytes))" }, all) }
    static func notDone(_ tried: ComputerTried?) -> [String] {
        guard let tried, tried.failed > 0 else { return [] }
        return some(tried.files.map { "\(file($0.file)): \(ComputerWords.notDone($0.why))" }, tried.failed)
    }

    /// What the new files will not have. Empty when nothing is lost, or when it is no question.
    static func loses(_ note: JobNote) -> String {
        guard case .job(let what)? = note.what else { return "" }
        let general: String
        switch what.job {
        case .joinPdfs, .splitPdf: general = ComputerWords.beforeAPdf
        case .smallerPhotos, .turnPhotos, .photosTo: general = ComputerWords.beforeAPhoto
        case .zip, .unzip: return ""
        }
        return note.loses.map { $0.isEmpty ? "" : left($0) } ?? general
    }

    /// What of the old files is not in the new ones.
    static func left(_ words: [String]?) -> String {
        let names = LeftBehind.read(words).map { switch $0 {
        case .chapters: "chapters"; case .attachments: "attachments"; case .formFields: "form fields"; case .readingMarks: "marks for reading aloud"
        case .signatures: "digital signatures"; case .media: "films and sounds"; case .otherPictures: "further pictures in one photo"
        case .motion: "the short film of a photo"; case .somethingElse: "something else"
        } }
        guard let last = names.last else { return "" }
        return "Not in the new files: \(names.count == 1 ? last : names.dropLast().joined(separator: ", ") + " and " + last). The old files still have it."
    }

    /// Empty when it was not taken back.
    static func undone(_ note: JobNote) -> String { switch note.undone { case nil: ""; case 0?: "Everything is back."; case 1?: "It was taken back, but 1 file could not go back."; case let n?: "It was taken back, but \(n) files could not go back." } }

    static func going(_ at: String) -> String { "\(at) works on it." }

    static func ended(_ work: ComputerWork, _ note: JobNote, _ end: ComputerOutcome, _ at: String) -> String {
        if note.yes == false { return "You said no, so nothing was done." }
        if note.press != nil || work.kind == .act { return "It was pressed." }
        if case .put? = note.what { return ComputerWords.put(end) }
        if case .sort? = note.what { let n = end.moved ?? 0; return n == 0 ? "There was nothing to sort." : "\(files(n)) went into \(count(end.folders ?? 1, "folder"))." }
        if end.count == 0 { return "No new file was made." }
        // The names of the first 20 come with their sizes, so with more nobody knows how large all are.
        let now = end.files.count == end.count ? end.files.reduce(0) { $0 + $1.bytes } : nil
        var sizes = ""
        if let before = end.bytesBefore, let now, now < before { sizes = " \(ComputerPageWords.size(now)) instead of \(ComputerPageWords.size(before))." }
        return "\(count(end.count, "new file")) at \(at).\(sizes) Your old files stay as they are."
    }

    static func stopped(_ note: JobNote, _ end: ComputerWorkStateStoppedInner, _ at: String) -> String {
        if note.yes == false, end.count == 0 { return "You said no, so nothing was done." }
        let far = end.count == 0 ? " Nothing was done." : " \(files(end.count)) \(was(end.count)) done" + (end.open > 0 ? ", \(end.open) \(was(end.open)) not." : ".")
        return (end.there ? "Somebody stopped it at \(at)." : "You stopped it.") + far
    }

    static func tried(_ work: ComputerWork) -> String { work.tried.flatMap { $0.failed > 0 ? "\($0.failed) of \(files($0.asked)) did not work." : nil } ?? "" }

    /// Nothing happened, and that is worth a word.
    static func nothing(_ note: JobNote) -> String {
        if note.press != nil { return "Nothing was pressed." }
        if case .job? = note.what { return "Your files stay as they are." }
        return "Nothing was moved."
    }

    /// Why it did not begin, or why nothing came of it. `system`: what the computer runs on, where that is known.
    static func why(_ why: ComputerWhy, _ at: String, website: Bool = false, system: ComputerSystem? = nil, files: Bool = false) -> String {
        if website, why == .notAllowed || why == .notFound { return "This website is not added for this phone. Add it at \(at), under Websites." }
        return switch why {
        case .notAllowed, .notFound: "This phone may not see that at \(at) any more."
        case .tooMany: "That is too much for one job. It can take 500 files."
        case .endsNotSeen: "Too many jobs are open at \(at). Try again in a moment."
        case .paused: "\(at) is paused."
        case .busy, .gettingReady, .noRoom: "\(at) is busy right now."
        case .stoppedThere: "Somebody stopped it at \(at)."
        case .expired: "Nobody answered in time."
        case .updateComputer, .callNotKnown: "Caboose on \(at) is too old for this. Update it there."
        case .updatePhone: "Caboose on this phone is too old for this."
        case .removed, .phoneNotKnown, .notLetInYet, .visitOver: "This phone is not connected to \(at) any more."
        case .unclear: website ? "Nobody knows what came of the press. Look at the page before you press again." : files ? "Nobody knows whether the files were changed before the computer stopped. Look in the folder before you try again." : "Nobody knows whether the command ran before the computer stopped. Check before you try again."
        case .noBrowser: "\(ComputerWebsites.noneAt(at)) \(ComputerWebsites.worksWith(system))"
        case .money: "This is a bank or a payment service. Add it at \(at), under Websites, and open it by its address. Caboose only reads there."
        case .homeNetwork: "This is in the network at home. Add it at \(at), under Websites, and open it by its address."
        case .noWebsite: "This is no address of a website."
        case .noPage: "There is no page to read."
        case .unreachable: "The website did not answer."
        case .elsewhere: "It leads to another website. That needs a press, or a new sign-in at \(at)."
        case .couldChange: "Opening it could change something, so it needs a press with your OK."
        case .noLink: "This is no link."
        case .nothingOpen: "The page was closed. It has to be opened again."
        case .noWayBack: "There is no page before this one."
        case .tooManyPages: "Caboose has looked at many pages in a row. Try again in a while."
        case .signsIn: "Somebody signs in to a website at \(at) right now."
        case .order: "This step orders or pays. \(noPaying) You can do it yourself."
        case .secret: "Caboose types no password, code or card number by itself. You can do it at \(at)."
        case .onlyLooking: "This is a bank or a payment service. Caboose only reads there, whatever you allow."
        case .notThisThing: "This cannot be done with that part of the page."
        case .changed: "It changed in the meantime."
        default: ComputerWords.notDone(why)
        }
    }
}
