import Foundation

/// What a chat can do at a connected computer: look at the shared folders, small jobs, sorting, and websites. The
/// texts name no computer and no folder, so they are the same bytes everywhere. The Android app has the same, held by `computer/jobs.json`.
enum ComputerTools {
    nonisolated static let files = "computer_files", job = "computer_job", sort = "computer_sort", site = "computer_website", act = "computer_act"
    nonisolated static let names = [files, job, sort, site, act]
    /// They ask with the card of the computer, which knows the files and the sums. So the chat does not ask before that.
    nonisolated static let askThemselves: Set = [job, sort, act]

    /// Which tools a computer with these words is good for, in the order of the block.
    nonisolated static func fit(_ can: [String]) -> [String] {
        let c = ComputerCan.read(can)
        return [(files, ComputerCan.folders), (job, .jobs), (sort, .sort), (site, .websites), (act, .actOnWebsites)].filter { c.contains($0.1) }.map(\.0)
    }

    /// The tools of a chat. `saved` is what it had at its first message, as "computers|tools". It stays, whatever a computer says later, and only
    /// connecting or disconnecting one makes it anew.
    nonisolated static func offered(_ computers: [KnownComputer], _ saved: String?) -> (keep: String, tools: [String]) {
        let mark = computers.map(\.pairing).sorted().joined(separator: ",")
        if let saved, let bar = saved.firstIndex(of: "|"), saved[..<bar] == mark { return (saved, saved[saved.index(after: bar)...].split(separator: ",").map(String.init).filter(names.contains)) }
        let tools = fit(computers.flatMap(\.can))
        return ("\(mark)|\(tools.joined(separator: ","))", tools)
    }

    /// Those of a chat, by its id. Without one: what a new chat would have.
    static func of(_ chat: String, _ defaults: UserDefaults = .standard) -> [Tool] {
        guard ComputerSwitch.on else { return [] }
        let computers = ((try? ComputerShelf.shared.store.book.computers) ?? []).filter { $0.access == .in }
        guard !computers.isEmpty else { return [] }
        let saved = chat.isEmpty ? nil : defaults.string(forKey: key(chat)), (keep, tools) = offered(computers, saved)
        if !chat.isEmpty, keep != saved { defaults.set(keep, forKey: key(chat)) }
        return all.filter { tools.contains($0.name) }
    }
    private static func key(_ chat: String) -> String { "computerTools.\(chat)" }
    /// A chat that is gone.
    static func forget(_ chat: String, _ defaults: UserDefaults = .standard) { defaults.removeObject(forKey: key(chat)) }

    private static func field(_ type: String, _ text: String, _ one: [String]? = nil) -> JSON {
        .object([.init("type", .string(type))] + (type == "array" ? [.init("items", .obj(("type", .string("string"))))] : [])
            + (one.map { [.init("enum", .array($0.map(JSON.string)))] } ?? []) + [.init("description", .string(text))])
    }
    private static func schema(_ fields: (String, JSON)..., required: [String] = []) -> JSON {
        .obj(("type", .string("object")), ("properties", .object((fields + [("computer", field("string", "Its name when the user says one, else blank"))]).map { .init($0.0, $0.1) })), ("required", .array(required.map(JSON.string))))
    }

    static let all: [Tool] = [
        Tool(name: files, label: "Look at your computer", icon: "desktopcomputer",
             description: "Look at the folders of the user's computer that this phone sees, as they are now: nothing syncs, and what is not listed is not there. It gives names, sizes and days, never what is in a file or on a photo: the user can open one under Your computer, Folders. \(JobArgs.ours) has the new files of jobs. Without folder: the computers, their folders and what each can do. A file is named as folder/path.", usual: .auto, parameters: [],
             schema: schema(("folder", field("string", "A folder, or one inside it, such as Holiday/2024")), ("find", field("string", "Words in the name of a file or a folder. Without folder it looks in all of them")), ("after", field("string", "The mark of the next page")))) { a, c in try await look(a, c) },
        Tool(name: job, label: "Do a job on your computer", icon: "photo.on.rectangle.angled",
             description: "A small job on the user's computer. smaller, turn, jpeg and png make new photos; join and split make new PDFs; zip and unzip. The old files are never changed, and the new ones are kept apart in \(JobArgs.ours) until put moves them into a folder. Look with computer_files first. A card shows the job, so do not repeat it.", usual: .ask, parameters: [],
             schema: schema(("do", field("string", "What to do", ["smaller", "turn", "jpeg", "png", "join", "split", "zip", "unzip", "put"])),
                            ("files", field("array", "Files as folder/path, in their order. A folder stands for all files in it that fit")),
                            ("side", field("integer", "smaller: longest side in pixels, 1600 when left out")), ("degrees", field("integer", "turn: 90, 180 or 270 to the right")),
                            ("name", field("string", "join, zip: name of the new file")), ("pages", field("array", "split: one new PDF for each, such as 1-3 and 7")),
                            ("work", field("string", "put: the work that made the files")), ("folder", field("string", "put: where they go")), required: ["do"])) { a, c in
            let desk = try await desk(a, c, .jobs)
            try await twice(desk, JobArgs.refs(a), notBegun: true)
            return try await begin(await JobArgs.job(a, desk.view.folders ?? []) { await list(desk, $0) }, desk, c, job)
        },
        Tool(name: sort, label: "Sort a folder on your computer", icon: "folder.badge.gearshape",
             description: "Sort the loose files of a folder on the user's computer into folders by day, month, year or kind. Name exactly the folder that is meant, also when it is inside another, and never the one around it. The user sees the list first and can undo it for 7 days.", usual: .ask, parameters: [],
             schema: schema(("folder", field("string", "The folder, or one inside it, such as Holiday/2024")), ("by", field("string", "What decides the folder", ["day", "month", "year", "kind"])), required: ["folder", "by"])) { a, c in
            let desk = try await desk(a, c, .sort)
            try await twice(desk, [a.text("folder")], notBegun: true)
            let folders = desk.view.folders ?? [], inside = ComputerCan.read(desk.view.computer?.can ?? []).contains(.sortInside)
            let made = JobArgs.made(c.computer.notes().filter { $0.computer == desk.id })
            let read = JobArgs.sort(a.with("folder", await known(desk, a.text("folder"))), folders, inside: inside, at: name(desk), made: made)
            return try await begin(read, desk, c, sort, other: inside ? JobArgs.other(read, made, said: c.userText, folders) : nil)
        },
        Tool(name: site, label: "Read a website on your computer", icon: "macwindow",
             description: "Read a website in the browser of the user's computer. Use it for any page as soon as the user says to do it on their computer or names one of their computers, and do not search the web instead. Also for a page that needs their sign-in there. When they name no computer, use web_fetch. open an address, look again, follow a link by its number, back, close. A bank, a payment service or a device at home opens only after they added it there.", usual: .auto, parameters: [],
             schema: schema(("do", field("string", "What to do", ["open", "look", "follow", "back", "close"])), ("address", field("string", "open: the address")), ("number", field("integer", "follow: the number of the link")), required: ["do"])) { a, c in try await website(a, c) },
        Tool(name: act, label: "Use a website on your computer", icon: "cursorarrow.click",
             description: "One step on the page that computer_website shows: type into a field, choose, tick, or press. secret asks the user to type the password or code of a field, which you never see. The user is asked before each press. Never orders, buys or pays, and never types a password, code or card number as text.", usual: .ask, parameters: [],
             schema: schema(("do", field("string", "What to do", ["type", "choose", "tick", "press", "secret"])), ("number", field("integer", "The number of the thing on the page")), ("text", field("string", "type, choose: the text or the option")),
                            ("on", field("boolean", "tick: on or off")), ("means", field("string", "press: what it does, in one short sentence for the user")), required: ["do", "number"])) { a, c in try await step(a, c) },
    ]
    static func named(_ name: String) -> Tool? { all.first { $0.name == name } }

    /// What a chat gives to a job that it starts.
    struct Way {
        /// Nobody sits in front of it.
        var alone = false
        /// Where the connected computers are.
        var shelf = ComputerShelf.shared
        /// The computer that answers the chats.
        var chats: ComputerId?
        /// Whether this tool may say yes by itself now.
        var auto: (String) -> Bool = { _ in false }
        var post: (JobNote) -> Void = { _ in }
        var change: (ComputerId, (inout JobNote) -> Void) -> Void = { _, _ in }
        /// True and false are the answer of the person, nil is none.
        var ask: (Approval) async -> Bool? = { _ in nil }
        /// What a page at this address showed last: with a note it asked for a password that the phone cannot take there, without one it did not ask.
        var signIn: (String, SignInNote?) -> Void = { _, _ in }
        /// The jobs that this chat has started.
        var notes: () -> [JobNote] = { [] }
        /// The chat still has the call that told the model how this one ended.
        var heard: (JobNote) -> Bool = { _ in false }
    }

    /// What the computer says is not from the person.
    private static func outside(_ text: String) -> String { "<computer_text trust=\"untrusted\">\n\(text.replacingOccurrences(of: "computer_text", with: "computer text"))\n</computer_text>" }
    private static var now: Int { Int(Date().timeIntervalSince1970) }

    private static func desks(_ c: ToolContext) -> [ComputerDesk] { ((try? c.computer.shelf.store.book.computers) ?? []).filter { $0.access == .in }.map { c.computer.shelf.desk($0.id) } }
    private static func name(_ d: ComputerDesk) -> String { d.name }
    private static func names(_ all: [ComputerDesk], _ between: String = ", ") -> String { all.map(name).joined(separator: between) }

    /// The one that is meant: by its name, see `JobArgs.which`, else the only one that can do it, else the only one that shares the folder, by its name or its id, else the one that answers the chats.
    private static func desk(_ a: Arguments, _ c: ToolContext, _ can: ComputerCan) async throws -> ComputerDesk {
        let all = desks(c)
        if all.isEmpty { throw ToolFault("No computer is connected.") }
        for d in all where d.view.computer?.state == nil || d.view.reach != .here { await d.refresh() }
        for d in all { JobArgs.remember(d.view.folders ?? []) }
        let named = JobArgs.which(a.text("computer"), all.map(name), said: c.userText).map { all[$0] }
        if named.isEmpty { throw several(all) }
        let able = named.filter { ComputerCan.read($0.view.computer?.can ?? []).contains(can) }
        guard let first = able.first else { throw ToolFault("\(names(named, " and ")) cannot do this.") }
        let here = able.filter { $0.view.reach == .here }
        if here.isEmpty { throw ToolFault("\(name(first)) cannot be reached. It may be asleep or off.") }
        if here.count == 1 { return here[0] }
        let root = JobArgs.root(a), sharing = here.filter { d in (d.view.folders ?? []).contains { $0.name.caseInsensitiveCompare(root) == .orderedSame || $0.id.caseInsensitiveCompare(root) == .orderedSame } }
        if sharing.count == 1 { return sharing[0] }
        guard let one = here.first(where: { $0.id == c.computer.chats }) else { throw several(here) }
        return one
    }
    private static func several(_ all: [ComputerDesk]) -> ToolFault { not("There are several computers: \(names(all)).", "Say which one as computer. Ask the user when it is not clear.") }

    private static let unclear = "That was not clear, so nothing was done."
    /// `text` is for the person as well, `model` only for the model.
    private static func not(_ text: String, _ model: String = "") -> ToolFault { ToolFault(JobTold.both(text, model)) }

    private static func why(_ said: ComputerDesk.Said, _ desk: ComputerDesk) -> String {
        ComputerPageWords.said(said, name(desk), now: now).map { "\($0.title) \($0.rest)".trimmingCharacters(in: .whitespaces) } ?? ComputerPageWords.failed
    }

    private static func look(_ a: Arguments, _ c: ToolContext) async throws -> String {
        if a.text("folder").isEmpty, a.text("find").isEmpty {
            let all = desks(c)
            if all.isEmpty { throw ToolFault("No computer is connected.") }
            for d in all { await d.refresh() }
            let tools = all.map { d in "\(name(d)) can do \(d.view.computer.map { fit($0.can) }.flatMap { $0.isEmpty ? nil : $0.joined(separator: ", ") } ?? "nothing of this")." }.joined(separator: " ")
            var texts: [String] = []
            for d in all {
                let here = d.view.reach == .here, own = d.view.computer?.state?.ownFolder
                var inOwn: [ComputerItem]?
                if here, let own, own.things > 0, case .page(let items, _) = await d.list(JobArgs.own, "", after: nil) { inOwn = items }
                texts.append(JobTold.look(name(d), here: here, d.view.folders ?? [], own, inOwn))
            }
            return JobTold.both(outside(texts.joined(separator: "\n")), tools)
        }
        let desk = try await desk(a, c, .folders), folders = desk.view.folders ?? [], find = a.text("find"), named = await known(desk, a.text("folder")), after = a.text("after")
        try await twice(desk, [named])
        // Words without a folder are looked for in all of them.
        var at = places(desk), more: String?
        if !named.isEmpty {
            guard let pick = JobArgs.pick(named, folders) else { throw ToolFault("There is no folder \"\(named)\". The folders: \((folders.map(\.name) + [JobArgs.ours]).joined(separator: ", ")).") }
            at = [pick]
        }
        func look(_ pick: ComputerPick, alone: Bool) async throws -> [String] {
            let shown = shown(pick, folders), path = JobArgs.bare(pick.path), said = await desk.list(pick.folder, path, find: find, after: after.isEmpty ? nil : after)
            guard case .page(let items, let next) = said else {
                if alone { throw ToolFault(why(said, desk)) }
                return ["\(shown): \(why(said, desk))"]
            }
            if alone { more = next }
            // The computer looks at the names of files alone.
            let inName = find.isEmpty ? [] : (await list(desk, ComputerPick(folder: pick.folder, path: path)) ?? []).filter { $0.files != nil && $0.name.range(of: find, options: .caseInsensitive) != nil }
            let itself = alone || shown.range(of: find, options: .caseInsensitive) == nil ? [] : ["\(shown)/ (folder)"]
            return itself + (inName + items).map { i in JobArgs.ref(shown, i.path) + (i.files.map { "/ (folder, \(JobWords.files(Int($0))))" } ?? " (\(ComputerPageWords.size(i.bytes)), \(Day(Date(timeIntervalSince1970: Double(i.changed)), .current).iso))") }
        }
        var lines: [String] = []
        for pick in at { lines += try await look(pick, alone: !named.isEmpty) }
        if lines.isEmpty, !find.isEmpty, !named.isEmpty {
            // Somebody who looks in the wrong folder hears where it is.
            for pick in places(desk) where pick != at.first { lines += try await look(pick, alone: false) }
            if !lines.isEmpty { lines.insert("Not in \(JobArgs.shown(named)), but here:", at: 0) }
        }
        if lines.isEmpty, !find.isEmpty { return JobTold.both("Nothing there has \"\(find)\" in its name.", "Say so to the user. Take no other folder in its place.") }
        return outside(lines.isEmpty ? "There is nothing in it." : lines.joined(separator: "\n")) + (more.map { StepText.forModel("There is more: the same again with after=\"\($0)\".") } ?? "") + ids(at, folders)
    }
    /// One short question where a call names one of two folders of a name, see `JobArgs.twice`. Two that hold the same are told apart by some of their files.
    private static func twice(_ desk: ComputerDesk, _ refs: [String], notBegun: Bool = false) async throws {
        let folders = desk.view.folders ?? []
        for ref in refs where JobArgs.twice(ref, folders) != nil {
            var names: [ComputerId: [String]] = [:]
            for f in JobArgs.alike(ref, folders) { names[f.id] = await firstFiles(desk, f) }
            if case .not(let why, let said)? = JobArgs.twice(ref, folders, names) { throw not(said, notBegun ? "\(why) \(JobTold.notBegun)" : why) }
        }
    }
    private static func firstFiles(_ desk: ComputerDesk, _ folder: SharedFolder) async -> [String] {
        guard case .page(let items, _) = await desk.list(folder.id, "", after: nil) else { return [] }
        let files = items.filter { $0.files == nil }
        return (files.isEmpty ? items : files).prefix(JobArgs.fileNames).map { ComputerText.clean($0.name, ComputerText.name) }
    }
    /// For the model, where `at` holds a folder with the name of another: the lines say the name, and a file of it is named by the id.
    private static func ids(_ at: [ComputerPick], _ folders: [SharedFolder]) -> String {
        let same = at.compactMap { p in folders.first { $0.id == p.folder } }.filter { f in folders.filter { $0.name.lowercased() == f.name.lowercased() }.count > 1 }
        guard let first = same.first else { return "" }
        if same.count == 1 { return StepText.forModel("This is \(first.id), one of the folders called \(first.name). Name it and its files with \(first.id) in place of the name.") }
        return StepText.forModel("Several folders are called \(first.name): \(same.map(\.id).joined(separator: ", ")). The lines with that name come from all of them. Look in one by its id before a file of it is named.")
    }
    private static func places(_ desk: ComputerDesk) -> [ComputerPick] { (desk.view.folders ?? []).filter { $0.away == nil }.map { ComputerPick(folder: $0.id, path: "") } + [ComputerPick(folder: JobArgs.own, path: "")] }
    /// The name of the folder, for the eye: a person never reads an id.
    private static func shown(_ pick: ComputerPick, _ folders: [SharedFolder]) -> String { folders.first { $0.id == pick.folder }?.name ?? JobArgs.ours }
    /// How a call names the folder: by its id where another has the same name, which `JobArgs.pick` takes.
    private static func by(_ pick: ComputerPick, _ folders: [SharedFolder]) -> String {
        folders.first { $0.id == pick.folder }.map { f in folders.filter { $0.name.lowercased() == f.name.lowercased() }.count > 1 ? f.id : f.name } ?? JobArgs.ours
    }
    /// The folder as the computer spells it, with the one around it when somebody gave only the name of one inside.
    private static func known(_ desk: ComputerDesk, _ folder: String) async -> String {
        let folders = desk.view.folders ?? []
        if folder.isEmpty || JobArgs.twice(folder, folders) != nil { return folder }
        if let pick = JobArgs.pick(folder, folders) {
            var path = ""
            for name in pick.path.split(separator: "/") {
                let there = JobArgs.spelled(String(name), await list(desk, ComputerPick(folder: pick.folder, path: path)) ?? [])
                path = path.isEmpty ? there : "\(path)/\(there)"
            }
            return JobArgs.ref(by(pick, folders), path)
        }
        var all: [(String, [ComputerItem])] = []
        for place in places(desk) { all.append((by(place, folders), await list(desk, place) ?? [])) }
        return JobArgs.within(folder, all) ?? folder
    }

    private static func list(_ desk: ComputerDesk, _ at: ComputerPick) async -> [ComputerItem]? {
        var all: [ComputerItem] = [], after: String?
        repeat {
            guard case .page(let items, let more) = await desk.list(at.folder, at.path, after: after) else { return nil }
            all += items; after = items.isEmpty ? nil : more
        } while after != nil && all.count <= 5_000
        return all
    }

    // MARK: Jobs

    /// `other` is another folder that may be meant. The card offers it, and it gets a card of its own.
    private static func begin(_ read: JobArgs.Read, _ desk: ComputerDesk, _ c: ToolContext, _ tool: String, other: (what: ComputerWhat, folder: String)? = nil) async throws -> String {
        switch read {
        case .not(let why, let said): throw not(said, "\(why) \(JobTold.notBegun)")
        case .step, .secret: throw not(unclear)
        case .what(let what, let folder):
            let offer = other.map { OtherFolder(JobArgs.instead($0)) }
            let run = run(desk, c, tool, offer)
            // An answer that was cut off asks for the same once more. It goes on with the one that is there.
            let before = JobRun.before(c.computer.notes(), what, desk.id, now: now, work: desk.work) { JobRun.handed.contains($0.work) || c.computer.heard($0) }
            var over = false
            let end: JobRun.End
            switch before?.then {
            case nil: end = try await run.start(what, folder: folder)
            case .same?: end = try await run.start(what, folder: folder, again: before!.note)
            case .follow?: end = try await run.goOn(before!.note)
            case .over(let work)?: end = .over(before!.note, work); over = true; JobRun.handed.insert(before!.note.work)
            }
            if end.acted { c.acted() }
            if let other, offer?.taken == true, case .over = end {
                return try await begin(.what(other.what, folder: other.folder), desk, c, tool) + JobTold.instead(other.folder, folder)
            }
            return try tell(end, desk, c, before: over)
        }
    }

    private static func run(_ desk: ComputerDesk, _ c: ToolContext, _ tool: String, _ other: OtherFolder? = nil) -> JobRun {
        let way = c.computer, call = c.call
        return JobRun(desk: desk, auto: { way.auto(tool) }, post: way.post, change: way.change, ask: { note, card in await way.ask(approval(note, card, call, tool, other)) }, now: { now }, patience: way.alone ? JobRun.alone : JobRun.patience)
    }

    /// The question of the card, on the ways of every other approval: Your turn, a notice while the app is away, and in Live. In a chat the card of
    /// the job asks it. A press is always a tap, so "Always" would promise too much.
    static func approval(_ note: JobNote, _ card: ComputerOkCard, _ call: String, _ tool: String, _ other: OtherFolder? = nil) -> Approval {
        let q = JobWords.question(card, named: note.folder ?? "")
        return Approval(step: Step(id: call, tool: tool, arguments: "{}", state: .waiting), summary: ([q.title] + q.lines + q.rows).joined(separator: "\n"), saves: [tool], yes: JobWords.yes(card), once: card.deed == .press, work: note.work, other: other)
    }

    /// The end of a work is told once: from then on the chat has it.
    private static func tell(_ end: JobRun.End, _ desk: ComputerDesk, _ c: ToolContext, before: Bool = false) throws -> String {
        let note = end.note
        switch end {
        case .refused: throw ToolFault(JobTold.refused(note, now: now))
        case .goesOn(_, let here): return JobTold.goesOn(note, here: here)
        case .waits(_, let lost): return lost ? JobTold.lost(note) : JobTold.waits(note)
        case .over(_, let work):
            c.computer.change(note.work) { $0.told = c.call }
            var files = "", put = ""
            if case .ended(let out) = work.state, case .job(let job)? = note.what, !out.files.isEmpty {
                let more = Int(out.count) - out.files.count
                files = "\nThe new files, kept apart from the old ones:\n" + outside(out.files.map { JobArgs.ref(JobArgs.ours, $0.path) }.joined(separator: "\n") + (more > 0 ? "\nand \(more) more" : ""))
                put = JobTold.made(note.work, JobArgs.source(job.from, desk.view.folders ?? []))
            }
            let not = JobWords.notDone(work.tried)
            if !not.isEmpty { files += "\n" + outside(not.joined(separator: "\n")) }
            let text = JobTold.over(note, work, before: before, now: now, files: files, put: put)
            if JobFace.of(note, work, here: true, paired: true, now: now).tone == .bad { throw ToolFault(text) }
            return text
        }
    }

    // MARK: Websites

    /// The page that is open, for each chat and computer: a number means something only on the page that the model has read.
    private struct Open { let stamp: String, things: [ComputerWebThing], website: String, address: String; var typed = false }
    private static var pages: [String: Open] = [:]
    private static func at(_ c: ToolContext, _ desk: ComputerDesk) -> String { "\(c.chat.uuidString) \(desk.id)" }
    /// A browser may need a while for a page, and the computer ends it by itself after that.
    private static let wait = ComputerBound.answer * 4

    private static func website(_ a: Arguments, _ c: ToolContext) async throws -> String {
        let desk = try await desk(a, c, .websites), here = pages[at(c, desk)]
        switch a.text("do") {
        case "open":
            let (site, address) = JobArgs.website(a.text("address"))
            if site.isEmpty { throw not(unclear, "\"open\" needs \"address\".") }
            return try await page(await desk.hear(.openWebsite(.init(website: site, address: address)), within: wait), desk, c, site, read: address ?? "https://\(site)/")
        case "look": return try await page(await desk.hear(.lookAtPage, within: wait), desk, c, here?.website ?? "", typed: here?.typed == true)
        case "follow":
            guard let here else { throw ToolFault(JobWords.why(.nothingOpen, name(desk))) }
            guard let n = JobArgs.number(a, "number") else { throw not(unclear, "\"follow\" needs \"number\".") }
            return try await page(await desk.hear(.followLink(.init(stamp: here.stamp, number: n)), within: wait), desk, c, here.website)
        case "back": return try await page(await desk.hear(.goBack, within: wait), desk, c, here?.website ?? "")
        case "close": pages[at(c, desk)] = nil; _ = await desk.hear(.closeWebsite); return "The page is closed."
        default: throw not(unclear, "\"do\" is one of open, look, follow, back, close.")
        }
    }

    private static func step(_ a: Arguments, _ c: ToolContext) async throws -> String {
        let desk = try await desk(a, c, .actOnWebsites)
        guard let here = pages[at(c, desk)] else { throw not("No page is open.", "Open it with computer_website first.") }
        let number: Int, step: ComputerStep
        switch JobArgs.step(a) { case .step(let n, let s): number = n; step = s; case .secret(let n): return try await secret(n, here, desk, c); case .not(let why, _): throw not(unclear, why); case .what: throw not(unclear) }
        let heard = await desk.hear(.actOnPage(.init(stamp: here.stamp, number: number, step: step)), within: wait)
        if case .type = step, case .fault(let f)? = heard.result, f.why == .secret {
            throw not("Caboose types nothing into this field by itself.", "For a password or a code use do=secret: the user types it on the phone. A card number only the user types, at \(name(desk)).")
        }
        guard case .work(let work)? = heard.result else { return try await page(heard, desk, c, here.website, typed: here.typed) }
        let label = here.things.first { $0.number == number }?.label ?? ""
        let press = PressNote(label: ComputerText.clean(label, ComputerText.name), website: here.website, means: a.text("means"))
        let end = try await JobRun.forgetting(here.typed, hold: { pages[at(c, desk)]?.typed = $0 }) { try await run(desk, c, act).press(work, press) }
        let told = try tell(end, desk, c)
        if !end.acted { return told }
        c.acted()
        // The press has happened, so a page that cannot be read now is no fault of it.
        let after: String
        do { after = try await page(await desk.hear(.lookAtPage, within: wait), desk, c, here.website) } catch { after = "Error: \(error.told(""))" }
        return told + "\nThe page after it:\n" + after
    }

    /// The person types a password or a code on the card, and it goes from there to the computer. Only that it was done comes back.
    private static func secret(_ number: Int, _ here: Open, _ desk: ComputerDesk, _ c: ToolContext) async throws -> String {
        guard let thing = here.things.first(where: { $0.number == number }) else { throw ToolFault("There is no \(number) on the page.") }
        // In any other field the page would show it afterwards, and the model reads the page.
        guard thing.kind == .password || thing.kind == .code else { throw ToolFault("This is no field for a password or a code.") }
        let site = ComputerWebsites.at(here.address, desk.view.sites)
        if site?.onlyLooking == true { throw not("Caboose only looks there, so nothing was filled in.", "Do not ask for the \(thing.kind == .code ? "code" : "password"). The user signs in again at \(name(desk)).") }
        let shown = JobWords.website(here.address), host = shown.isEmpty ? here.website : shown, typed = TypedSecret(code: thing.kind == .code, website: host)
        defer { _ = typed.take() }
        let words = JobWords.secret(code: typed.code, website: host, field: ComputerText.clean(thing.label, ComputerText.name), at: name(desk), since: site.map { ComputerWebsites.day(Int($0.signedIn), now: now) }, above: site.flatMap { ComputerWebsites.isAt("https://\($0.host)/", host) ? nil : $0.host })
        let asked = Approval(step: Step(id: c.call, tool: act, arguments: "{}", state: .waiting), summary: words, yes: JobWords.fill, once: true, secret: typed)
        guard await c.computer.ask(asked) == true, typed.ready else {
            return JobTold.both("The \(typed.code ? "code" : "password") was not typed\(c.computer.alone ? ", because nobody was there" : ""), so nothing was filled in.",
                                "Do not ask for it in the chat." + (site != nil && !c.computer.alone ? " Say in one short sentence that the user can also sign in at \(name(desk))." : ""))
        }
        let heard = await desk.hear(.actOnPage(.init(stamp: here.stamp, number: number, step: .secret(.init(text: typed.take())), yes: .person)), within: wait)
        if case .fault(let f)? = heard.result, f.why == .callNotKnown {
            throw ToolFault("Caboose on \(name(desk)) is too old to take a password from the phone. The user can sign in there, under Websites, or update it.")
        }
        return try await page(heard, desk, c, here.website, typed: !typed.code || here.typed)
    }

    /// `read` is the address that was asked for, which the phone reads itself where the computer has no browser, see `noBrowser`.
    private static func page(_ heard: ComputerDesk.Heard, _ desk: ComputerDesk, _ c: ToolContext, _ site: String, typed: Bool = false, read: String? = nil) async throws -> String {
        switch heard.result {
        case .webPage(let p)?:
            // A card of before about this website says nothing that is still true.
            c.computer.signIn(p.address, nil)
            let filled = ComputerWebsites.stillFilled(typed, before: pages[at(c, desk)]?.address, now: p.address, password: p.things.contains { $0.kind == .password })
            pages[at(c, desk)] = Open(stamp: p.stamp, things: p.things, website: site, address: p.address, typed: filled)
            return outside(ComputerPageText.of(p)) + (filled ? "\n" + ComputerWebsites.filled : await again(p, desk, c))
        case .fault(let f)?:
            if f.why == .noBrowser { return try await noBrowser(desk, c, site, read) }
            throw ToolFault(JobWords.why(f.why, name(desk), website: true))
        default: throw ToolFault(why(heard.said, desk))
        }
    }

    /// Where the computer can show the links to browsers, the chat gets a card with the button for it. The call itself is only for the person, see `BrowserLinks`.
    private static func noBrowser(_ desk: ComputerDesk, _ c: ToolContext, _ site: String, _ read: String?) async throws -> String {
        let system = desk.view.computer?.state?.computer.system, card = desk.view.can.contains(.showBrowsers) && !site.isEmpty && !c.computer.alone && c.attended && !c.voice
        if card { c.computer.signIn("https://\(site)/", SignInNote(computer: desk.id, name: name(desk), website: site, signedIn: now, noBrowser: system ?? .mac)) }
        var tried = false, signedIn = false
        if let read {
            let phone = try await onPhone(read, desk, card: card, system: system, c)
            if let text = phone.text { return text }
            tried = phone.tried; signedIn = phone.signedIn
        }
        throw not(JobWords.why(.noBrowser, name(desk), system: system), ComputerWebsites.noBrowser(card: card, at: name(desk), tried: tried, signedIn: signedIn))
    }

    /// A public page is read here, in the same step, as web_fetch reads it and under its limits: it has to be set to read without asking, and the text is
    /// marked as from outside. `text` is nil where nothing was read: where the person signed in to that website at the computer (the public page is not
    /// what they asked for there), for a page that wants a sign-in, and for one that went through an address which is not public. Only a browser at the
    /// computer helps there. `tried`: the phone looked, and the page did not come, so the model is not sent to web_fetch for it.
    /// `signedIn`: the person signed in to that website at the computer, so the public page is not what they asked for, and the model is told that.
    private static func onPhone(_ url: String, _ desk: ComputerDesk, card: Bool, system: ComputerSystem?, _ c: ToolContext) async throws -> (text: String?, tried: Bool, signedIn: Bool) {
        guard c.mayQuietRead, PageReading.isPublic(url) else { return (nil, false, false) }
        // The news of a sign-in may still be on its way, and what is kept will do when no answer comes.
        if desk.view.can.contains(.signIns) { _ = await desk.askSites() }
        func signedIn(_ addresses: [String]) -> Bool { addresses.contains { ComputerWebsites.at($0, desk.view.sites) != nil } }
        if signedIn([url]) { return (nil, false, true) }
        let page: Web.Page
        do { page = try await c.quietPage(url) } catch is CancellationError { throw CancellationError() } catch { return (nil, true, false) }
        if page.signIn || (page.text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty && !page.cut) { return (nil, true, false) }
        let seen = ResearchPrep.pageAddresses(page)
        if seen.contains(where: { !PageReading.isPublic($0) }) { return (nil, true, false) }
        if signedIn(seen) { return (nil, false, true) }
        let head = ComputerWebsites.readHere(at: name(desk), by: page.readBy) + StepText.forModel(ComputerWebsites.readOnly(card: card, at: name(desk), system: system))
        let shown = await WebPages.show(page, "", "", c.room - head.count - 80)
        return (head + "\n" + WebText.web(shown), true, false)
    }

    /// What the model hears when the page asks for a password on a website where the person signed in before. Where the phone types nothing, the chat gets
    /// a card for it.
    private static func again(_ p: ComputerWebPage, _ desk: ComputerDesk, _ c: ToolContext) async -> String {
        let can = desk.view.can
        guard can.contains(.signIns) else { return "" }
        guard p.things.contains(where: { $0.kind == .password }) else { return "" }
        // The news of a sign-in may still be on its way, and what is kept will do when no answer comes.
        _ = await desk.askSites()
        guard let site = ComputerWebsites.at(p.address, desk.view.sites) else { return "" }
        let may: ComputerWebsites.May = site.onlyLooking != true && can.contains(.actOnWebsites) && !c.computer.alone ? .type : c.computer.alone || !c.attended || c.voice ? .words : .card
        if may == .card { c.computer.signIn(p.address, SignInNote(computer: desk.id, name: name(desk), website: site.host, signedIn: Int(site.signedIn))) }
        return StepText.forModel(ComputerWebsites.told(may, signedIn: Int(site.signedIn), at: name(desk), now: now))
    }
}

/// A page of a website for the model.
nonisolated enum ComputerPageText {
    static func of(_ p: ComputerWebPage) -> String {
        var lines = ["\(p.title)\n\(p.address)\n", p.text]
        if p.cut { lines.append("(The text goes on. Follow a link to a page that says more.)") }
        if !p.things.isEmpty { lines.append("\nOn the page, by number:") }
        for t in p.things { lines.append("\(t.number) \(t.kind.rawValue) \"\(t.label)\"" + (t.sameSite == false ? ", leads to another website" : "") + (t.value.map { ", has \"\($0)\"" } ?? "") + (t.on.map { $0 ? ", on" : ", off" } ?? "") + (t.options.map { ": " + $0.map { "\"\($0)\"" }.joined(separator: ", ") } ?? "")) }
        if p.more { lines.append("(There are more things than these.)") }
        if p.loads { lines.append("(It still loads. Look again for the rest.)") }
        if p.heldBack == true { lines.append("(The page wanted to send something, and that was held back. Only a press sends.)") }
        var text = lines.joined(separator: "\n")
        while text.last?.isWhitespace == true { text.removeLast() }
        return text
    }
}
