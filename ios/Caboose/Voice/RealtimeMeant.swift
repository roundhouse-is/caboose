import Foundation

/// What words said during a look-up are for it: they only call it off, they name what is wanted instead, they ask for
/// more, or they are nothing to the assistant.
nonisolated enum Meant: String, Sendable { case off, instead, more, nothing }

/// What the person means who speaks while `ask` still looks something up. The decision model says it, else the chat model. Without a clear
/// answer in time it is one more question: the first is still answered, and the new words after it. The same words in both apps, see
/// `realtime.json`.
nonisolated enum RealtimeMeant {
    static let question = Question(
        name: "meant",
        words: "A voice assistant is still looking up what the person asked, see \"asked\". Meanwhile the microphone heard the words in \"said\". What are they?",
        options: [
            ("off", "The person calls the look-up off: it should stop, or is not needed any more"),
            ("wrong", "The person says that the request was wrong or misheard, and what they meant"),
            ("more", "The person has another question or task for the assistant, about the same or about something else"),
            ("nothing", "A remark, a filler, thanks, or words to somebody else, with no request to the assistant"),
        ]
    )
    /// The chance from which a look-up is off, and from which words are dropped. A look-up that ends by
    /// mistake loses its answer, and one that goes on by mistake only says more than was wanted, so the first is higher.
    static let offAt = 0.75, nothingAt = 0.5
    /// The chance from which words that end a look-up say what is wanted instead.
    static let wrongAt = 0.4
    static let isOff = "The assistant is busy with \"asked\". The person now says \"said\". Is \"said\" a wish to stop or drop the first request, such as \"Stop\", \"Never mind\" or \"No, I meant the other one\"? Answer no when it is one more question or task, or a remark."
    static let isInstead = "The assistant was busy with \"asked\" and is told to drop it by \"said\". Does \"said\" also name what the person wants instead, such as \"No, I meant the other one\"? Answer no when it only stops, such as \"Stop\" or \"Never mind\"."
    static let isNothing = "The assistant is busy with \"asked\". The microphone now hears \"said\". Is \"said\" something that needs no answer and no action, such as a remark, a filler, thanks or words to another person? Answer no when it is a question or a task."

    static func ask(_ asked: String, _ said: String, decide: ([Question], JSON, Double) async -> Scored, word: (String, String, Double) async -> DecideWord?) async -> Meant {
        if said.isBlank { return .nothing }
        let state = JSON.obj(("asked", .string(String(asked.prefix(1_500)))), ("said", .string(String(said.prefix(1_500)))))
        let got = await decide([question], state, RealtimeOwes.seconds)
        switch got {
        case .of:
            let p = got.odds(question.name) ?? [:]
            if (p["off"] ?? 0) + (p["wrong"] ?? 0) >= offAt { return (p["wrong"] ?? 0) >= wrongAt ? .instead : .off }
            return (p["nothing"] ?? 0) >= nothingAt ? .nothing : .more
        case .silent: return .more
        case .missing, .unread:
            if await word(isOff, state.encoded, RealtimeOwes.wordSeconds) == .yes {
                return await word(isInstead, state.encoded, RealtimeOwes.wordSeconds) == .no ? .off : .instead
            }
            return await word(isNothing, state.encoded, RealtimeOwes.wordSeconds) == .yes ? .nothing : .more
        }
    }
}
