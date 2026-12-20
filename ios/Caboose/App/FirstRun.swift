import Foundation

/// The suggestions in an empty chat: at most three, each only when its tool can work.
nonisolated enum Starters {
    static let news = "What is in the news today?"
    static let reminder = "Remind me to call the dentist at 9"
    static let plan = "Plan a dinner for four on Saturday"
    static let calendar = "What is on my calendar today?"
    static let draw = "Draw a small red train at dusk"

    struct State: Equatable {
        var listLoaded: Bool
        var fromBackup = false
        var temporary = false
        var webSearch = false
        var reminders = false
        var calendar = false
        var images = false
    }

    static func list(_ s: State) -> [String] {
        guard s.listLoaded, !s.fromBackup else { return [] }
        let planLine = s.calendar ? calendar : plan
        var all: [String] = []
        if s.webSearch { all.append(news) }
        if s.reminders, !s.temporary { all.append(reminder) }
        all.append(planLine)
        if s.images { all.append(draw) }
        return Array(all.prefix(3))
    }
}


/// The first question: the ways in front and the rest under Other ways.
nonisolated enum FirstRunChoices {
    static let other = "Other ways"
    static let planTitle = "I have an AI plan already"
    static let example = "See an example"
    static let address = "Type an address"
    static let mainLines = ["Use OpenRouter. You pay for what you use.", "On your own computers.", "With Lemonade, Ollama or LM Studio."]
    static let otherTitles = ["Continue with ChatGPT", planTitle, example, address]
    static let connectHelp = "Where do I find these?"
    static let addressIntro = "For any server that speaks the OpenAI format."
    static let addressHelp = "The address is where your server listens. Its maker often calls it the base URL."
    static let roundhouseHelp = "The address is the one you open Roundhouse with from another device. To make a key, run `rh keys mint` on a computer that runs it."
}


/// The plain reason shown before the system question, and when a line of ours comes first.
nonisolated enum PermissionTiming {
    static let mic = "To talk with Caboose, it needs the microphone."
    static let dictate = "To write down what you say, Caboose needs the microphone."
    static let calendar = "Caboose needs this to see your events. It reads them only when you or a scheduled run ask, and sends them to your server for the answer. It changes nothing."
    static let contacts = "Caboose needs this to look up people you ask about. It reads contacts on this iPhone only when you ask, and sends only the matching entries to your server for the answer. It changes nothing."
    static func ownLineFirst(allowed: Bool) -> Bool { !allowed }
}


/// Settings says nothing for what is not set up. The row stays; its state is quiet.
nonisolated enum SettingsQuiet {
    private static let unset: Set<String> = ["Off", "Not picked", "Not installed", "Not backed up", "None", "Not chosen", "Not set", "No sites", "Not used"]
    static func state(_ raw: String) -> String { unset.contains(raw) ? "" : raw }
}


/// When a list gives names but not what each model does, one short message finds which one chats.
nonisolated enum ModelProbe {
    static let word = "OK"
    struct Model: Codable, Equatable { let id: String; let text: Bool }
    struct Card: Equatable { let tone: String; let title: String; let line: String }
    struct Result: Equatable { let order: [String]; let kept: String?; let card: Card }
    struct Run { let order: [String]; let kept: String?; let refused: Bool }
    /// The card while the probe tries each model: the count in the title, the model name under it.
    static func progress(_ model: String, _ n: Int, _ count: Int) -> String { "Trying each model, \(n)\u{00A0}of\u{00A0}\(count)\n\(model)" }
    static func runningCard(_ progress: String) -> Card {
        guard let nl = progress.firstIndex(of: "\n") else { return Card(tone: "amber", title: progress.isEmpty ? "Trying each model" : progress, line: "") }
        return Card(tone: "amber", title: String(progress[..<nl]), line: String(progress[progress.index(after: nl)...]))
    }
    static func needed(list: ModelList?, asksChat: Bool) -> Bool {
        guard let list else { return false }
        return !list.kinds && !list.models.isEmpty && asksChat
    }
    static func candidates(_ list: ModelList) -> [String] { candidates(list.models.map { Model(id: $0.id, text: $0.kind == Job.chat.kind) }) }
    static func candidates(_ models: [Model]) -> [String] {
        var seen = Set<String>(), out: [String] = []
        for m in models.filter(\.text) + models.filter({ !$0.text }) { if seen.insert(m.id).inserted { out.append(m.id) } }
        return out
    }
    /// Orders the candidates and says what the probe keeps and which card it shows. The same rule on both phones.
    static func rule(models: [Model], chat: String, outcomes: [String: String]) -> Result {
        let count = models.count, label = count == 1 ? "1 model" : "\(count) models"
        if !chat.isEmpty, models.contains(where: { $0.id == chat }) {
            return Result(order: [], kept: chat, card: Card(tone: "green", title: "Connected, \(label)", line: "Chats now use \(chat)."))
        }
        var tried: [String] = []
        for id in candidates(models) {
            tried.append(id)
            switch outcomes[id] ?? "ok" {
            case "ok": return Result(order: tried, kept: id, card: Card(tone: "green", title: "Connected, \(label)", line: "Chats now use \(id)."))
            case "key_refused": return Result(order: tried, kept: nil, card: Card(tone: "red", title: "The server refused this key", line: ""))
            default: break
            }
        }
        let line = count == 1 ? "The model \(models.first?.id ?? "") did not answer. Check that the server runs it, then try again."
            : "None of the \(count) models answered. Check that the server runs a chat model, then try again."
        return Result(order: tried, kept: nil, card: Card(tone: "red", title: "No model answered", line: line))
    }
    /// Tries each model in order, with a one-word message, and keeps the first that answers. Stops at once when the key is refused.
    static func first(server: Server, models: [String], progress: @escaping @MainActor (String, Int, Int) -> Void = { _, _, _ in }) async -> Run {
        var tried: [String] = []
        let all = models.reduce(into: [String]()) { if !$0.contains($1) { $0.append($1) } }
        for (i, m) in all.enumerated() {
            tried.append(m)
            await progress(m, i + 1, all.count)
            switch await server.probe(m) {
            case .ok: return Run(order: tried, kept: m, refused: false)
            case .refused: return Run(order: tried, kept: nil, refused: true)
            case .failed: continue
            }
        }
        return Run(order: tried, kept: nil, refused: false)
    }
    static func first(server: Server, list: ModelList) async -> String? { await first(server: server, models: candidates(list)).kept }
}
