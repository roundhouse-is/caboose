import Foundation
import SwiftData

/// Round 2e.3: the doctors tool in a chat. Fixed text, a plan card the person starts, then the same research as Find a doctor.
nonisolated enum DoctorTool {
    static let name = "doctors"
    static let kindArg = "A kind of doctor the user named in words, like dermatologist. Never a complaint or symptom."
    static let placeArg = "A town or postcode the user gave, or here."
    static let languagesArg = "Languages the user named, with commas between them. Optional."

    static let schema: JSON = .obj(
        ("type", .string("object")),
        ("properties", .obj(
            ("kind", .obj(("type", .string("string")), ("description", .string(kindArg)))),
            ("place", .obj(("type", .string("string")), ("description", .string(placeArg)))),
            ("languages", .obj(("type", .string("string")), ("description", .string(languagesArg))))
        )),
        ("required", .array([.string("kind")]))
    )

    static let tool = Tool(name: name, label: "Find a doctor", icon: "stethoscope", description: HealthWords.doctorsTool, usual: .auto, parameters: [], schema: schema) { a, c in
        try await c.doctors(a)
    }

    /// Joins only with a health folder and web search, and stays once the chat carried it.
    static func available(hasHealthFolder: Bool, hasWebSearch: Bool, carried: Bool) -> Bool {
        carried || (hasHealthFolder && hasWebSearch)
    }

    static func checkKind(_ kind: String) -> String? {
        kind.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ? HealthWords.doctorToolRefusal : nil
    }

    static func planSummary(region: String, insurance: String, languages: [String]) -> String {
        let reg = region.trimmingCharacters(in: .whitespacesAndNewlines).uppercased()
        let ins: String
        switch insurance.trimmingCharacters(in: .whitespacesAndNewlines).lowercased() {
        case "public": ins = "Public insurance"
        case "nhs": ins = "NHS"
        case "private": ins = "Private insurance"
        case "self_pay": ins = "Self-pay"
        default: ins = reg == "DE" ? "Public insurance" : ["GB", "UK"].contains(reg) ? "NHS" : ""
        }
        let langs = languages.map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }.filter { !$0.isEmpty }.joined(separator: ", ")
        return [langs, ins, "Within 10 km"].filter { !$0.isEmpty }.joined(separator: ". ") + "."
    }

    struct ChatState: Codable, Equatable, Sendable {
        var kind = ""
        var place = ""
        var languages: [String] = []
        var region = "DE"
        var insurance = ""
        var custom = ""
        /// plan | running | done | no_results | failed
        var status = DoctorTool.plan
        var line = ""
        var cards: [DoctorFind.CandidateInfo] = []
        var message = ""

        func encode() -> String {
            let e = JSONEncoder()
            e.outputFormatting = [.sortedKeys]
            return (try? e.encode(self)).map { String(decoding: $0, as: UTF8.self) } ?? "{}"
        }

        static func decode(_ raw: String) -> ChatState {
            guard let d = raw.data(using: .utf8) else { return ChatState() }
            return (try? JSONDecoder().decode(ChatState.self, from: d)) ?? ChatState()
        }
    }

    static let plan = "plan", running = "running", done = "done", noResults = "no_results", failed = "failed"

    @MainActor static func healthFolders(_ app: AppModel) -> [Folder] {
        app.store.folders.filter(\.isHealth).sorted { a, b in
            (a.name == HealthWords.yourHealth ? 0 : 1) < (b.name == HealthWords.yourHealth ? 0 : 1)
        }
    }

    @MainActor static func searchOn(_ app: AppModel) -> Bool {
        app.caps.tools && Tools.named("web_search").map { app.settings.level($0) != .off } == true
    }

    @MainActor static func eligible(_ app: AppModel) -> Bool {
        !healthFolders(app).isEmpty && searchOn(app)
    }

}
