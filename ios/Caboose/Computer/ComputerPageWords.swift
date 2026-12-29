import Foundation

/// The words on the pages of "Your computer". The Android app says the same, held by `computer/pages.json`.
nonisolated enum ComputerPageWords {
    static let title = "Your computer", all = "Your computers", connect = "Connect a computer"
    static let hold = "Hold this phone to the square on your computer"
    static let holdHow = "Open Caboose on the computer. It shows the square."
    static let holdCamera = "Caboose looks through the camera only on this page."
    static let otherCode = "That is another code. Look for the square that Caboose shows on the computer."
    static let cameraAsk = "The square is read with the camera. There is no other way to connect."
    static let cameraAllow = "Allow the camera"
    static let cameraOff = "Caboose may not use the camera. Without it this phone cannot connect to a computer."
    static let cameraBroken = "The camera does not open. Another app may be using it."
    static let openSettings = "Open settings"
    static let asking = "Asking the computer"
    static let compare = "Compare with the words on the computer"
    static let compareHow = "Are they the same? Then say yes on the computer. If not, say no on the computer."
    /// The value in Settings before there is a computer.
    static let needs = "Needs Caboose on your computer"
    /// The value when this phone or the computer has to be updated first. Its page says which.
    static let needsUpdate = "Needs an update"
    static let needsHow = "For this, Caboose has to be on your computer too."
    static let finished = "Done", removeOld = "Remove the old one", keepBoth = "Keep both", failed = "That did not work.", disconnecting = "Disconnecting"
    static let later = "Later", stop = "Stop", done = "Continue", connected = "Connected", notConnected = "Not connected", scanNew = "Scan a new code"
    static let lost = "The connection to a computer was damaged on this phone and is gone. Connect it again."
    static let unread = "Your computers cannot be read right now."
    static let unreadHow = "Nothing is lost. Close Caboose and open it again."
    static let ready = "Ready", folders = "Folders", addComputer = "Add another computer", disconnect = "Disconnect", stay = "Stay", deleteNow = "Delete now", connectAgain = "Connect again"
    static let tryAgain = "Try again"
    static let own = "Caboose's folder"
    static let asks = "Before Caboose changes anything in one of your folders, it asks. In its own it does not."
    /// The page of a phone in the app there has a button with these words.
    static let addThereHow = "Open Caboose there, then this phone, then Folders or Add a folder."
    // The labels of the app there, word for word.
    static let allFiles = "All my files"
    private static let switchIt = "switch on \(allFiles) under More of this computer"
    /// Behind `addThereHow`, which is the smaller step.
    static let allFilesThere = "Or \(switchIt). Then this phone can open any file there."
    static let allFilesHow = "Find any file and open it here"
    static let allFilesSeen = "Only you see what is found. The AI of Caboose does not."
    static let search = "Search"
    static let addThere = "Add folders at the computer.", noFolders = "No folders yet"
    static let noFoldersHow = "Caboose sees nothing of the computer but the folders that you add there."
    static let stopShowing = "Stop showing this folder"
    static let stopShowingHow = "Caboose does not see it any more. The files stay where they are. To show it again, choose it at the computer."
    static let stopIt = "Stop showing"
    static let find = "Find a file", more = "Show more", empty = "Nothing in here", nothingFound = "No file with that name"
    /// From this many files on a folder can be searched.
    static let findFrom = 200

    static let keepOpen = "Keep Caboose open until the file is here."
    static let mobileYes = "Use mobile data", notNow = "Not now"
    static let emptyFile = "This file is empty.", noView = "Caboose cannot show this kind of file."
    /// The person picks the place, as for every file that leaves an app of the iPhone. Android keeps it in Files of the app.
    static let keep = "Save to Files", textCut = "This is only the beginning. Save or share the file to have all of it."
    static let dotName = "The Files app does not list names that start with a dot."
    static let share = "Share", askAbout = "Ask about it"

    /// The phone calls only addresses at home. Away from there nobody was removed.
    private static let way = "If you use a tunnel such as Tailscale, turn it on at both."
    private static let away = "It may be asleep or off. Is this phone in the same Wi-Fi? \(way)"

    struct Line: Equatable, Sendable { let title: String; var rest = "" }

    /// Why there may be more than what was found.
    static func notAll(_ why: ComputerNotAll) -> String {
        switch why {
        case .time: "There may be more. Search again to look further."
        case .place: "Not everything could be searched."
        case .tooMany: "These are the newest. More words find fewer."
        }
    }
    static func searching(_ name: String) -> String { "Searching \(name)" }
    /// Where a found file lies, and its size.
    static func detail(_ f: ComputerFoundFile) -> String { (f.place + [size(f.bytes)]).joined(separator: " / ") }
    /// What the phone asks for with face, finger or code.
    static func confirm(_ f: ComputerFoundFile, _ name: String) -> Line {
        let place = f.place.map { ComputerText.clean($0, ComputerText.name) }.joined(separator: " / ")
        return Line(title: "Open \(ComputerFileRules.name(f.name))", rest: "It comes from \(place.isEmpty ? "" : "\(place) on ")\(name) to this phone. After this, files open for 5 minutes without asking.")
    }
    static let noLock = Line(title: "This phone needs a code for this.", rest: "Files are opened with your face, finger or code. Set that up in the settings of the phone.")

    static func fetching(_ name: String) -> String { "Fetching it from \(name)" }
    static func from(_ name: String) -> String { "From \(name)" }
    static func kept(_ name: String) -> String { "Kept as \(name)" }
    static func far(_ done: Int64, _ total: Int64) -> String { "\(size(done)) of \(size(total))" }
    static func mobile(_ bytes: Int64) -> Line { Line(title: "You are on mobile data.", rest: "Fetching this takes \(size(bytes)).") }

    /// Why a file is not here.
    static func not(_ why: ComputerFetch.Why, _ given: String, now: Int, zone: TimeZone = .current) -> Line {
        switch why {
        case .there(.tooLarge): Line(title: "\(given) does not send a file this large.", rest: "The limit is on the computer, not on this phone.")
        case .there(let s): said(s, given, now: now, zone: zone) ?? Line(title: failed)
        case .brokeOff(let done, let total): Line(title: "The connection broke off.", rest: "\(far(done, total)) is here. It goes on from there.")
        case .noSpaceHere(let bytes): Line(title: "This phone has no space for this.", rest: "The file has \(size(bytes)). Make room and try again.")
        case .damaged: Line(title: "The file arrived damaged.", rest: "Nothing of it was kept. Try again.")
        case .notWritten: Line(title: "This phone could not store the file.", rest: "Try again.")
        }
    }

    static func waiting(_ name: String) -> String { "Waiting for the yes at \(name)" }
    static func replaces(_ known: String) -> String { "You have \(known) here already. It stays one computer." }
    /// After connecting again brought another computer than the one of before.
    static func old(_ name: String) -> Line { Line(title: "Remove the old one?", rest: "\(name) is still on this phone from before. If it is a computer that you still use, keep both.") }
    static func connected(_ name: String) -> String { "This phone is connected to \(name)." }
    static func also(_ names: [String]) -> String {
        switch names.count {
        case 0: ""
        case 1: "\(names[0]) is connected there too."
        default: "\(names.dropLast().joined(separator: ", ")) and \(names[names.count - 1]) are connected there too."
        }
    }
    static func asking(_ name: String) -> String { "Asking \(name)" }

    /// For `ComputerNotVerified`. The line cannot tell one cause from the other, so both are said.
    private static let time = "A clock may be wrong, or another computer answered. Check that the time is right on both."
    static func notChecked(_ given: String) -> Line { Line(title: "\(given) could not be checked.", rest: "\(time) This phone keeps trying.") }

    static func not(_ why: NotConnected) -> Line {
        switch why {
        case .usedByAnother: Line(title: "This code no longer works.", rest: "It was used, or its time ran out. Show a new one at the computer. If a phone is connected there that you do not know, take it out.")
        case .codeOver: Line(title: "This code no longer works.", rest: "The computer shows a new one.")
        case .noSuchComputer: Line(title: "The computer cannot be reached.", rest: "Is it on, and is this phone in the same Wi-Fi? \(way)")
        case .notChecked: Line(title: "The computer could not be checked.", rest: time)
        case .saidNo: Line(title: "Somebody at the computer said no.", rest: "Nothing was connected.")
        case .notLetIn: Line(title: "The computer did not let this phone in.", rest: "Nothing was connected.")
        case .tooManyTries: Line(title: "Too many tries.", rest: "Ask for a new code at the computer.")
        case .updatePhone: Line(title: "Update Caboose on this phone first.", rest: "The computer has a newer one.")
        case .updateComputer: Line(title: "Update Caboose on the computer first.", rest: "This phone has a newer one.")
        case .lost: Line(title: "The computer stopped answering.", rest: "Nothing was connected. If the computer asks about a phone, say no.")
        case .brokeOff: Line(title: "The connection broke off.", rest: "Look at the computer. If it asks about a phone, say no.")
        case .notKept: Line(title: "This phone could not store the connection.", rest: "Nothing was connected. Is there room on this phone?")
        case .other: Line(title: "Something went wrong.", rest: "Nothing was connected. Try again.")
        }
    }

    /// For a question of the computer that waits for this phone, which this version cannot answer. An older computer asks the phone about each
    /// new folder. Now what is chosen there counts, and nothing on this phone says yes in the name of the person.
    static func question(_ about: ComputerAskAbout, _ given: String) -> Line {
        switch about {
        case .addFolder: Line(title: "\(given) waits for a yes to a new folder.", rest: "This version of Caboose does not ask about that any more. Update Caboose on the computer, then add the folder there again.")
        case .useService: Line(title: "\(given) asks something that this version does not know.", rest: "Update Caboose, or answer at the computer.")
        }
    }

    /// Nil when all is well. Nothing here is about the AI of the computer.
    static func top(_ standing: Standing, _ given: String, last: Int, now: Int, zone: TimeZone = .current) -> Line? {
        let asOf = last > 0 ? "This is how it was at \(ComputerWords.clock(last, now, zone))." : ""
        func with(_ words: String) -> String { asOf.isEmpty ? words : "\(words) \(asOf)" }
        switch standing {
        case .noNetwork: return Line(title: "This phone is offline.", rest: asOf)
        case .away: return Line(title: "\(given) cannot be reached.", rest: with(away))
        case .off: return Line(title: "Caboose is switched off on \(given).", rest: with("Somebody there closed it."))
        case .paused(let until): return Line(title: paused(until, given, now, zone))
        case .waiting: return Line(title: "\(given) has not let this phone in yet.", rest: "Somebody there has to say yes.")
        case .connectAgain: return Line(title: "This phone has lost its key for \(given).", rest: "Connect it again.")
        case .keyShut: return Line(title: "The key for \(given) does not open right now.", rest: "Try again in a moment.")
        default: return nil
        }
    }
    private static func paused(_ until: Int?, _ given: String, _ now: Int, _ zone: TimeZone) -> String { until.map { "\(given) is paused until \(ComputerWords.clock($0, now, zone))." } ?? "\(given) is paused." }

    /// For a computer that does not know this phone any more. Nil for every other.
    static func gone(_ standing: Standing, _ given: String, zone: TimeZone = .current) -> Line? {
        switch standing {
        case .removed(let until): Line(title: "This phone was removed at \(given). Your chats are all here.", rest: until.map { "Somebody there can put it back until \(ComputerWords.day($0, zone)). It is connected again by itself then." } ?? "Connect it again.")
        case .visitOver: Line(title: "\(given) no longer answers this phone. Your chats are all here.")
        case .off(uninstalled: true): Line(title: "Caboose was removed from \(given). Your chats are all here.")
        default: nil
        }
    }

    private static func number(_ n: Int) -> String { n.formatted(.number.locale(Locale(identifier: "en_US"))) }
    static func files(_ n: Int) -> String { n == 0 ? "Empty" : n == 1 ? "1 file" : "\(number(n)) files" }
    static func own(_ things: Int) -> String { "What Caboose made for you. " + (things == 0 ? "Nothing yet" : things == 1 ? "1 thing" : "\(number(things)) things") }
    static func notThere(_ since: Int?, now: Int, zone: TimeZone = .current) -> String { since.map { "Not there since \(ComputerWords.clock($0, now, zone))" } ?? "Not there now" }
    /// The number of files of one that is not there is not known, so it is not shown.
    static func detail(_ f: SharedFolder, now: Int, zone: TimeZone = .current) -> String { f.away.map { notThere($0.since, now: now, zone: zone) } ?? files(f.files) }

    /// The row that leads to the folders.
    static func foldersRow(own has: Bool, folders: Int) -> String { !has ? folders == 0 ? "None yet" : "\(folders)" : folders == 0 ? own : "\(own) and \(folders) more" }

    static func size(_ bytes: Int64) -> String {
        func parts(_ unit: Int64) -> String { String(format: "%.1f", locale: Locale(identifier: "en_US_POSIX"), Double(bytes) / Double(unit)) }
        return bytes >= 1 << 30 ? "\(parts(1 << 30)) GB" : bytes >= 1 << 20 ? "\(parts(1 << 20)) MB" : "\((bytes + 1023) / 1024) KB"
    }

    /// Nil when there is nothing to say.
    static func said(_ said: ComputerDesk.Said, _ given: String, now: Int, zone: TimeZone = .current) -> Line? {
        switch said {
        case .done, .page, .ready, .found: nil
        case .notSwitchedOn: Line(title: "\(allFiles) is not switched on for this phone.", rest: "Add the folder at \(given) with Add a folder, or \(switchIt).")
        case .tooOld: Line(title: "What was found is too old by now.", rest: "Go back and search again.")
        case .notConfirmed: Line(title: "You did not confirm it.", rest: "Nothing was fetched.")
        case .removed: Line(title: "This phone was removed at \(given).", rest: "Connect it again.")
        case .noSpaceThere: Line(title: "\(given) has no space for this.", rest: "Make room on its disk and try again.")
        case .notAllowed: Line(title: "This phone may not see this folder any more.", rest: "To show it again, choose it at \(given).")
        case .folderAway(let since): Line(title: "This folder is not there now.", rest: (since.map { "Not there since \(ComputerWords.clock($0, now, zone)). " } ?? "") + "It may be on a disk that is not plugged in. It shows up again by itself.")
        case .notThere: Line(title: "This is gone or was moved.", rest: "Go back to see what is there now.")
        case .paused(let until): Line(title: paused(until, given, now, zone))
        case .later(let seconds): Line(title: "\(given) answers later.", rest: seconds.map { "It is busy, for \(ComputerWords.about($0))." } ?? "It is busy right now.")
        case .tooLarge: Line(title: "This is too large to send to \(given).", rest: "Nothing was sent.")
        case .notReached: Line(title: "\(given) cannot be reached.", rest: away)
        case .notChecked: notChecked(given)
        case .failed: Line(title: failed)
        }
    }

    /// Why a question has no answer, or not all of it.
    static func notAnswered(_ why: ComputerDesk.Said, _ refusal: Refusal?, had: Bool = false, _ given: String, now: Int, zone: TimeZone = .current) -> Line {
        let broke = switch why { case .notReached, .later: true; default: false }
        if had {
            let title = if refusal == nil, broke { "The line to \(ComputerWords.name(given)) broke." }
                else if refusal?.why == .expired || refusal?.why == .notFound { "The answer is not at \(ComputerWords.name(given)) any more." }
                else { notAnswered(why, refusal, given, now: now, zone: zone).title.replacing(" You can ask again.", with: "") }
            return Line(title: title, rest: "It may have the question already. You can ask again.")
        }
        if let refusal, let words = ComputerWords.notAnswered(refusal.why, name: given) { return Line(title: words) }
        // The others speak of a file.
        let plain = switch why { case .removed, .tooLarge, .paused, .later, .notReached, .notChecked: true; default: false }
        return (plain ? said(why, given, now: now, zone: zone) : nil) ?? Line(title: failed)
    }

    static let useChats = "Use it for my chats", stopChats = "Stop using it for chats"
    /// Whether the chats of this phone go there. Only the person decides that.
    static func chats(_ used: Bool, _ given: String, after: String = "") -> Line {
        used ? Line(title: "\(given) answers your chats.", rest: "A question waits here while \(given) cannot answer." + (after.isEmpty ? "" : " When you stop, \(chatsGo(after, small: true))")) : Line(title: "\(given) can answer your chats.", rest: "They go there once you say so.")
    }

    /// Before the chats leave a computer.
    static func chatsGo(_ after: String, small: Bool = false) -> String { (small ? "your" : "Your") + " chats go to \(after), and so does a question that waits." }

    /// The value of one computer in Settings and in the list of all. Blank until it was asked.
    @MainActor static func setting(_ view: ComputerDesk.View, network: Bool, now: Int) -> ComputerWords.Setting {
        guard view.reach != .asking, let stands = view.standing(network: network, now: now)?.worker else { return .init(value: "") }
        if view.reach == .updatePhone || view.reach == .updateComputer, stands != .noNetwork { return .init(value: needsUpdate, amber: true) }
        return view.reach == .failed && stands == .ready ? .init(value: "Something went wrong") : ComputerWords.setting([stands])
    }

    static func disconnect(_ name: String) -> String { "Disconnect from \(name)?" }
    static func disconnectHow(reached: Bool) -> String {
        reached ? "It forgets which folders this phone may see. The files stay." : "It cannot be reached right now, so take this phone out there too. The files stay."
    }
    static func notTold(_ name: String) -> String { "Disconnected here. \(name) could not be told: take this phone out there too." }

    /// The names of all computers, so that no two look the same. A kind of computer or a number comes behind one that is there twice.
    static func names(_ computers: [KnownComputer]) -> [String] { names(computers.map { ($0.name, $0.state?.computer.system) }) }
    static func names(_ computers: [(name: String?, system: ComputerSystem?)]) -> [String] {
        let plain = computers.map { ComputerWords.name($0.name) }
        let kinds = computers.indices.map { i in
            guard plain.count(where: { $0 == plain[i] }) > 1, let system = computers[i].system else { return plain[i] }
            return "\(plain[i]), \(kind(system))"
        }
        return kinds.indices.map { i in kinds.count { $0 == kinds[i] } < 2 ? kinds[i] : "\(kinds[i]) \(kinds.prefix(i + 1).count { $0 == kinds[i] })" }
    }
    private static func kind(_ system: ComputerSystem) -> String { switch system { case .linux: "Linux"; case .mac: "Mac"; case .windows: "Windows" } }
}

nonisolated extension Standing {
    /// How it stands without its AI: a computer that can work is ready, whatever its AI does.
    var worker: Standing { switch self { case .noAi, .gettingReady, .noRoom, .switchedOff, .busy: .ready; default: self } }
}
