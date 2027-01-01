import Foundation

/// The page a report is about. Only a name from this list can go along, so the title of a folder or a chat never does. The list of both
/// phones is in `reports.json`.
nonisolated enum ReportPlace: String, CaseIterable, Identifiable, Sendable {
    case chats = "Chats", chat = "A chat", live = "Live", turn = "Your turn", run = "A scheduled run", files = "Files", aboutMe = "About me"
    case folders = "Folders", newFolder = "New folder", folder = "A folder", trip = "A trip", bills = "Your bills", bill = "A bill"
    case health = "Your health", people = "Your people", shopping = "Your shopping", order = "An order", watch = "A price watch", mail = "A mail or a paper"
    case server = "Server", computer = "Your computer", connections = "Connections", search = "Web search", mayDo = "What Caboose may do", lock = "Lock"
    case instructions = "Your instructions", voice = "Voice", look = "Look", backup = "Backup", skills = "Skills", suggestions = "Suggestions"
    case browser = "Browser", news = "What's new", about = "About"

    var id: String { "\(self)" }
    init?(id: String) { guard let p = Self.allCases.first(where: { $0.id == id }) else { return nil }; self = p }
    /// A folder, by its kind and its part in Your shopping.
    init(kind: String, shop: String) {
        self = switch (shop, kind) {
        case ("shopping", _): .shopping
        case ("order", _): .order
        case (_, Folder.tripKind): .trip
        case (_, Folder.bills): .bills
        case (_, Folder.healthKind): .health
        case (_, Folder.people): .people
        default: .folder
        }
    }
}

/// The pages the person was on last, the newest first. They are not saved, and only a report reads them.
enum LastPages {
    private(set) static var list: [ReportPlace] = []
    nonisolated static func visited(_ list: [ReportPlace], _ now: ReportPlace) -> [ReportPlace] { Array(([now] + list.filter { $0 != now }).prefix(5)) }
    static func at(_ p: ReportPlace) { list = visited(list, p) }
}

extension Router {
    /// The page under every sheet.
    var place: ReportPlace {
        if live != nil { return .live }
        return switch path.last {
        case nil: .chats
        case .chat: .chat
        case .form: .chat
        case .files: .files
        case .timetable: .turn
        case .run: .run
        case .watch: .watch
        case .allWatches, .standingWatch: .watch
        case .mail: .mail
        case .newFolder: .newFolder
        case .bill: .bill
        case .bills, .billSeries: .bills
        case .people: .people
        case .pack: .trip
        case .folders, .tidy(nil): .folders
        case .folder(let id), .work(let id), .tidy(.some(let id)): ReportPlace(kind: app.store.folder(id)?.kindName ?? "", shop: app.store.shopPage(for: id)?.role ?? "")
        case .health(let p): ReportPlace(kind: app.store.folder(p.folder)?.kindName ?? "", shop: app.store.shopPage(for: p.folder)?.role ?? "")
        }
    }
}
