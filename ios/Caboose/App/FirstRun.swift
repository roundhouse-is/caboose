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
    static func needed(list: ModelList?, asksChat: Bool) -> Bool {
        guard let list else { return false }
        return !list.kinds && !list.models.isEmpty && asksChat
    }
    static func candidates(_ list: ModelList) -> [String] {
        var seen = Set<String>(), out: [String] = []
        for m in list.models { if seen.insert(m.id).inserted { out.append(m.id) } }
        return out
    }
    /// Tries each model in order, with a one-word message, and keeps the first that answers. Nil when none does.
    static func first(server: Server, models: [String]) async -> String? {
        for m in models { if await server.test(m) == nil { return m } }
        return nil
    }
}
