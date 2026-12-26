import Foundation

struct SettingsEntry: Equatable, Identifiable {
    let id: String
    let title: String
    let value: String
    let amber: Bool

    init(_ id: String, _ title: String, _ value: String = "", amber: Bool = false) {
        self.id = id; self.title = title; self.value = value; self.amber = amber
    }
}

struct SettingsResult: Equatable {
    let top: [SettingsEntry]
    let more: [SettingsEntry]
    let moreValue: String
    let moreAmber: Bool
}

/// What the rows of Settings show, from the caps of the server and the state of the phone. The same rule on both phones.
struct SettingsRows {
    struct Input: Decodable {
        let platform: String
        let hasServer: Bool
        let server: String
        let connectionsNeed: Int
        let tools: Bool
        let autoMode: Bool
        let instructionsSet: Bool
        let voice: Bool
        let voiceLine: String
        let look: String
        let backup: String
        let healthFolder: Bool
        let lockState: String
        let skills: Bool
        let suggestions: Bool
        let browser: Bool
        let bank: Bool
        let replyHelp: Bool
        let calls: Bool
        let callsNeed: Bool
        let screenControl: Bool
        let python: Bool
        let about: Bool
        /// The version of the app, nil when it cannot say what is new in it.
        var version: String?
        /// "Your computer". Nil where this app does not have it, see `ComputerSwitch`.
        var computer: String?, computerAmber: Bool?
    }

    private static func connectionValue(_ n: Int) -> String {
        if n <= 0 { return "All on" }
        return n == 1 ? "1 needs you" : "\(n) need you"
    }
    private static func needValue(_ n: Int) -> String {
        if n <= 0 { return "" }
        return n == 1 ? "1 needs you" : "\(n) need you"
    }

    static func result(_ i: Input) -> SettingsResult {
        let android = i.platform != "iphone"
        var more: [SettingsEntry] = []
        if i.skills { more.append(SettingsEntry("skills", "Skills")) }
        if i.suggestions { more.append(SettingsEntry("suggestions", "Suggestions")) }
        more.append(SettingsEntry("shopping", "Your shopping"))
        if i.browser { more.append(SettingsEntry("browser", "Browser")) }
        if android && i.bank { more.append(SettingsEntry("bank", "Bank app")) }
        if android && i.replyHelp { more.append(SettingsEntry("replyHelp", "Reply help")) }
        if android && i.calls { more.append(SettingsEntry("calls", "Calls", i.callsNeed ? "Needs you" : "")) }
        if android && i.screenControl { more.append(SettingsEntry("screenControl", "Control this screen")) }
        if android && i.python { more.append(SettingsEntry("python", "Run code")) }
        if !i.healthFolder { more.append(SettingsEntry("lock", "Lock", i.lockState)) }
        if let v = i.version { more.append(SettingsEntry("whats-new", "What's new", v)) }
        if i.about { more.append(SettingsEntry("about", "About")) }
        let moreNeeds = android && i.calls && i.callsNeed ? 1 : 0
        let moreValue: String
        if moreNeeds > 0 { moreValue = needValue(moreNeeds) }
        else if more.isEmpty { moreValue = "" }
        else if more.count == 1 { moreValue = more[0].title }
        else if more.count == 2 { moreValue = "\(more[0].title) and \(more[1].title)" }
        else { moreValue = "\(more[0].title), \(more[1].title) and \(more.count - 2)\u{00A0}more" }
        var top: [SettingsEntry] = []
        top.append(SettingsEntry("server", "Server", i.hasServer ? i.server : "Not set up"))
        if let computer = i.computer { top.append(SettingsEntry("computer", ComputerPageWords.title, computer, amber: i.computerAmber == true)) }
        top.append(SettingsEntry("connections", "Connections", connectionValue(i.connectionsNeed), amber: i.connectionsNeed > 0))
        if i.tools { top.append(SettingsEntry("may-do", "What Caboose may do", i.autoMode ? "Auto mode on" : "Asks first", amber: i.autoMode)) }
        if i.healthFolder { top.append(SettingsEntry("lock", "Lock", i.lockState)) }
        top.append(SettingsEntry("instructions", "Your instructions", i.instructionsSet ? "Set" : "None"))
        if i.voice { top.append(SettingsEntry("voice", "Voice", i.voiceLine)) }
        top.append(SettingsEntry("look", "Look", i.look))
        top.append(SettingsEntry("backup", "Backup", i.backup, amber: i.backup == "Not backed up"))
        top.append(SettingsEntry("more", "More", moreValue, amber: moreNeeds > 0))
        top.append(SettingsEntry("report", Report.row))
        return SettingsResult(top: top, more: more, moreValue: moreValue, moreAmber: moreNeeds > 0)
    }
}
