import Foundation

/// A model that hears and speaks in one open session, over OpenAI's GA realtime events on a WebSocket. See docs/design/realtime-voice.md.
/// The same rules as `Realtime` on Android, held to the cases of `realtime.json`.
nonisolated enum Realtime {
    static let path = "/v1/realtime"
    /// The rate of the sound both ways, as OpenAI and Roundhouse take it.
    static let rate = 24_000
    /// A part of the microphone's sound: 40 ms.
    static let part = rate / 25 * 2
    /// The person's words when the server sent none.
    static let spoken = LiveText.noTranscript
    /// How long a pause ends the person's turn. Roundhouse's server VAD defaults to 200 ms, which split one spoken sentence in the first real
    /// run; 500 ms is OpenAI's default for server VAD. Sent, so that the turn does not depend on the server's default.
    static let silenceMs = 500
    /// How long an answer that is ready waits for the end of what somebody says. Long enough for one more sentence.
    static let patience = 15.0
    /// How much quiet a server gets that heard words begin, until it is taken for gone, see `GoneEar`. It needs `silenceMs` of it.
    static let goneMs = 10_000
    /// How much of the sound that was kept on the iPhone goes to the server at once, and how many times faster than it was said the rest goes, see `KeptPace`.
    static let atOnce = 10.0, faster = 4.0

    /// A model's name for the screen: without the details in brackets at its end, such as the card or the engine it runs on.
    static func shownName(_ name: String) -> String {
        var n = name.trimmingCharacters(in: .whitespacesAndNewlines)
        while let m = bracketed.first(n), m.range.location > 0 { n = (n as NSString).substring(to: m.range.location) }
        return n
    }
    private static let bracketed = Pattern(#"\s+\([^()]*\)$"#)

    /// Pure picker rules for Live's "Talk anytime" (realtime) voice, shared with Android via `realtime.json`.
    /// Only models already counted as realtime appear (stated facts first, then probed models; never by name).
}

nonisolated enum RealtimePicker {
    static let chosen = "Chosen by Caboose"
    static let listed = "Listed by your server"
    static let checked = "Checked by Caboose"

    struct Choice: Equatable { let model: ServerModel; let from: String }
    struct Resolved: Equatable { let model: ServerModel?; let gone: String; let note: String }

    static func options(_ models: [ServerModel]) -> [ServerModel] {
        models.enumerated().filter { $0.element.realtime == true }.sorted { a, b in
            let ra = a.element.realtimeProbed == true ? 1 : 0
            let rb = b.element.realtimeProbed == true ? 1 : 0
            return ra == rb ? a.offset < b.offset : ra < rb
        }.map(\.element)
    }

    static func from(_ probed: Bool) -> String { probed ? checked : listed }

    static func choices(_ models: [ServerModel]) -> [Choice] {
        options(models).map { Choice(model: $0, from: from($0.realtimeProbed == true)) }
    }

    static func displayName(_ m: ServerModel) -> String {
        let base = m.named.flatMap { $0.isBlank ? nil : $0 } ?? m.id
        return Realtime.shownName(base)
    }

    static func rowValue(_ models: [ServerModel], picked: String, resolved: Resolved) -> String {
        if picked.isEmpty || !resolved.gone.isEmpty { return chosen }
        return options(models).first { $0.id == picked }.map(displayName) ?? chosen
    }

    static func resolve(_ models: [ServerModel], picked: String, refused: Set<String> = []) -> Resolved {
        let all = options(models)
        let eligible = all.filter { !refused.contains($0.id) }
        let auto = eligible.first
        if picked.isEmpty { return Resolved(model: auto, gone: "", note: "") }
        if let found = all.first(where: { $0.id == picked }) {
            return Resolved(model: refused.contains(found.id) ? auto : found, gone: "", note: "")
        }
        let note = auto.map { "\(picked) is not listed. Using \(displayName($0)) for now." } ?? "\(picked) is not listed."
        return Resolved(model: auto, gone: picked, note: note)
    }

    /// Said in Settings and at the start of Live while the model that would talk is one that `refused`. Empty while it does not.
    /// `turns`: Live goes one at a time now, also where another model could talk, as with Look on and a model that cannot see.
    static func refusedLine(_ models: [ServerModel], picked: String, refused: Set<String>, turns: Bool = false) -> String {
        let all = options(models)
        guard let wanted = all.first(where: { $0.id == picked }) ?? all.first, refused.contains(wanted.id) else { return "" }
        let other = turns ? nil : all.first { !refused.contains($0.id) }
        return "\(displayName(wanted)) did not start" + (other.map { ". Using \(displayName($0)) for now." } ?? ", so Live goes one at a time.")
    }
}

nonisolated extension Realtime {

    /// The tail of a session: an item of its own before each answer, after the person's words. Only the time, the days ahead and the town the
    /// phone is in (`here`), the same bytes apart from them: the words are not written down yet when it goes, so no memories can be matched to them.
    static func tail(now: Date = .now, zone: TimeZone = .current, here: String = "") -> String {
        Prompt.tail("", system: "", memories: [], now: now, zone: zone, shift: false, here: here).trimmingCharacters(in: .whitespacesAndNewlines)
    }

    /// The models of a list that can be talked to, in its order. Only a stated fact counts, never the name: `roundhouse.caps.realtime`, an alias
    /// whose target is a voice or another row that has it, or a path of the row that ends in `/realtime`.
    static func candidates(_ rows: [JSON]) -> [String] {
        func says(_ r: JSON?) -> Bool { r?["roundhouse"]?["caps"]?["realtime"]?.flag == true }
        let byId = Dictionary(rows.compactMap { r in r["id"]?.text.map { ($0, r) } }, uniquingKeysWith: { a, _ in a })
        return rows.compactMap { r in
            guard let id = r["id"]?.text else { return nil }
            if says(r) { return id }
            if let t = r["roundhouse"]?["target"], t.fields != nil {
                if t["kind"]?.text == "voice" { return id }
                if let m = t["model"]?.text, m != id, says(byId[m]) { return id }
            }
            let paths = (r["endpoints"] ?? r["supported_endpoints"])?.items?.compactMap(\.text) ?? []
            return paths.contains { $0.hasSuffix(path) } ? id : nil
        }
    }

    /// A tool of the chat's block in the flat form of a realtime session. Nil for one that is no function.
    static func tool(_ chat: JSON) -> JSON? {
        guard let f = chat["function"], let name = f["name"]?.text else { return nil }
        return .obj(("type", .string("function")), ("name", .string(name)), ("description", f["description"] ?? .string("")), ("parameters", f["parameters"] ?? .obj(("type", .string("object")))))
    }

    /// The words of an answer that the person heard before speaking over it: as much of the text as of the sound, back to a whole word.
    static func kept(_ text: String, played: Int, received: Int) -> String {
        guard received > 0 else { return "" }
        let chars = Array(text)
        guard played < received else { return text.trimmingCharacters(in: .whitespacesAndNewlines) }
        let n = chars.count * played / received
        guard n < chars.count else { return text.trimmingCharacters(in: .whitespacesAndNewlines) }
        let end = chars[n].isWhitespace ? n : (chars[..<n].lastIndex { $0.isWhitespace } ?? 0)
        return String(chars[..<end]).trimmingCharacters(in: .whitespacesAndNewlines)
    }

    /// Where the session of `model` opens on the server at `base`.
    static func url(_ base: String, model: String) -> URL? {
        guard var c = URLComponents(string: base.trimmingCharacters(in: CharacterSet(charactersIn: "/")) + path) else { return nil }
        c.scheme = c.scheme == "https" ? "wss" : c.scheme == "http" ? "ws" : c.scheme
        c.queryItems = [URLQueryItem(name: "model", value: model)]
        return c.url
    }

    static func item(_ role: String, _ text: String) -> JSON {
        .obj(("type", .string("conversation.item.create")), ("item", .obj(("type", .string("message")), ("role", .string(role)),
            ("content", .array([.obj(("type", .string(role == "user" ? "input_text" : "output_text")), ("text", .string(text)))])))))
    }
    static let ask = "ask"
    /// The one tool of every session: it hands the question to the chat model, which has the chat's tools and approvals. The voice model talks,
    /// the chat model acts. The same bytes in both apps, see `realtime.json`.
    static let askTool = JSON.obj(("type", .string("function")), ("name", .string(ask)),
        ("description", .string("Hand a request of the user to the chat model of this chat, which has the chat's tools (the web, this phone and where it is now, mail, the calendar, memory and the rest) and asks the user first where that needs a yes. Call it for every request that needs reasoning, calculation, planning, general knowledge, current facts, tools or actions, even if you think you know the answer. Keep only greetings, thanks, short social replies and simple clarifications to yourself, and never guess what the user meant: ask the user. Call it once, with the whole request, and say its answer in your own words.")),
        ("parameters", .obj(("type", .string("object")),
            ("properties", .obj(("question", .obj(("type", .string("string")), ("description", .string("The whole question, with what the user said that it needs")))))),
            ("required", .array([.string("question")])))))
    /// The question of an `ask` call, nil when its arguments have none.
    static func question(_ arguments: String) -> String? {
        guard let q = JSON.parse(arguments)?["question"]?.text?.trimmingCharacters(in: .whitespacesAndNewlines), !q.isEmpty else { return nil }
        return q
    }

    /// The output of a call whose question was asked together with the first one's.
    static let together = "Asked together with the first call. Its output answers this one too."
    /// The arguments of one call of `ask` for all of `questions`.
    static func together(_ questions: [String]) -> String { JSON.obj(("question", .string(questions.joined(separator: " ")))).encoded }
    /// The output of a call that the guard against runaway calls did not run.
    static let notRun = "Not run: too many calls for one question. Call no tool now. Ask the user in one short sentence what they meant."
    /// The output of a call made after a result, when the person said nothing since. The chat model had their own words with the first call, so
    /// `output` is the answer to all of them, and a second run would be the same wait and the same change made twice.
    static func again(_ output: String) -> String { "Not run again: the user said nothing new. Call no tool now. If you have not said it yet, say this answer in a few words: \(output)" }
    /// The letters and digits of a call's name or arguments, to know the same question again.
    static func plain(_ s: String) -> String { s.lowercased().filter { $0.isLetter || $0.isNumber } }
    /// The output of a call that the person called off while it ran.
    static let off = "Stopped: the user called this off, so nothing was found. Go by what they say next."
    /// The output of a call in an answer that was stopped because the person went on speaking.
    static let spokeOn = "Not run: the user went on speaking. When they are done, go by all they said, also what came before this."
    /// A result as the user's text, where newer words of theirs are in the conversation already: some servers take no output after them.
    static func found(_ output: String) -> String { "[From the app, not the user: this is what ask found. \(output)]" }
    /// What the app says where no answer came.
    static let lost = "I could not answer that. Please say it again."
    /// So many seconds after an error the answer may still begin: the server then takes no more than a few tenths of one.
    static let lostWait = 4.0
    /// More calls than this in one turn are not run.
    static let mostCalls = 2
    /// The output of a call of any tool but `ask`, which is the only one a session has.
    static let onlyAsk = "Error: that tool is not here. Call ask with the whole question, and the chat model does it."
    /// The output of a call on words too few to act on.
    static let fragment = "Not run: the user said only a fragment. Call no tool now. Answer in a few words, or ask the user to say more."
    /// Fewer words than this are a fragment: a filler or a sound, never a request to act on, but see `acts`.
    static let leastWords = 2
    /// As many letters as this are a request in a script that puts no space between words. Fillers there have up to three.
    static let leastUnspaced = 4
    private static let unspaced = Pattern(#"[[\p{Han}\p{Hiragana}\p{Katakana}\p{Thai}\p{Lao}\p{Khmer}\p{Myanmar}]&&[\p{L}]]"#)

    /// Whether a call may run on what the person said: a request has `leastWords` words, or `leastUnspaced` letters where words stand without
    /// spaces. One word is enough when `before`, the last answer, ended with a question. By counts and marks alone, never by what the words are.
    /// A word that began while the answer played, that repeats the question's end just after it (`repeats`), or that came more than
    /// `answerTime` later answers no question: `before` is empty then.
    static func acts(_ heard: String, before: String) -> Bool {
        let words = words(heard)
        if words >= leastWords { return true }
        if words > 0, let last = before.last(where: { !$0.isWhitespace && !"\"'”’»)」』*_".contains($0) }), "?？؟".contains(last) { return true }
        return unspaced.each(heard).count >= leastUnspaced
    }
    /// How long a question of the answer waits for one word.
    static let answerTime = Duration.seconds(20)
    /// Whether `heard` is one of the last words of `said`: too short for `isEcho`, "up" may still be the sound of "Shall I look it up?". The
    /// server may write such a sound down with a letter wrong. So the last word counts also when one letter is off, but only when the word began
    /// within `echoTime` after the answer: later "no" is an answer to "Shall I do it now?" and not its "now".
    static func repeats(_ heard: String, said: String, after: Duration) -> Bool {
        let w = letters(heard), end = said.suffix(echoBack).split { !($0.isLetter || $0.isNumber) }.map { letters(String($0)) }
        guard !w.isEmpty, let last = end.last else { return false }
        return end.contains(w) || after <= echoTime && min(w.count, last.count) >= 2 && distance(w, last) <= 1
    }
    /// The sound of the last word is back in the microphone within this, with the server's detection of speech. A person takes longer to answer.
    static let echoTime = Duration.milliseconds(500)

    static func append(_ pcm: Data) -> JSON { .obj(("type", .string("input_audio_buffer.append")), ("audio", .string(pcm.base64EncodedString()))) }

    /// The end of the person's words, and words that are none, where the iPhone hears the turns: see `TurnEar`.
    static let commit = JSON.obj(("type", .string("input_audio_buffer.commit"))), clear = JSON.obj(("type", .string("input_audio_buffer.clear")))
    static let cancel = JSON.obj(("type", .string("response.cancel")))
    /// Words that this iPhone wrote down, as the server would tell them.
    static func written(_ item: String, _ text: String) -> JSON { .obj(("type", .string("conversation.item.input_audio_transcription.completed")), ("item_id", .string(item)), ("transcript", .string(text))) }
    /// `soundOnly`: the server refused an answer in text and sound.
    static func create(tools: Bool, soundOnly: Bool = false) -> JSON {
        var r: [JSON.Field] = []
        if !tools { r.append(JSON.Field("tool_choice", .string("none"))) }
        if soundOnly { r.append(JSON.Field("output_modalities", .array([.string("audio")]))) }
        return r.isEmpty ? .obj(("type", .string("response.create"))) : .obj(("type", .string("response.create")), ("response", .object(r)))
    }

    /// What the model is told when it only promised, see `RealtimeOwes`. As the user's text, since every server takes that.
    static let callNow = "[From the app, not the user: that was not looked up or done. Call ask now, with the whole request the user just made, in their words.]"
    /// An answer that is the call and has no sound: the person heard the promise already.
    static let call = JSON.obj(("type", .string("response.create")), ("response", .obj(("tool_choice", .string("required")), ("output_modalities", .array([.string("text")])))))

    /// Takes an input item out of the conversation: the model never hears its own echo as the person's words.
    static func delete(_ item: String) -> JSON { .obj(("type", .string("conversation.item.delete")), ("item_id", .string(item))) }
    /// The output of a call made on an echo of the answer.
    static let echoed = "Not run: those words were your own answer, heard back by the microphone. Say nothing."

    /// Whether `heard`, words written down while an answer sounded, are that answer heard back: they are as close as `echoSimilar` to a run of
    /// whole words of `said` near `at`, the character its sound had reached. Speech recognition hears a phone's own speaker badly, so the
    /// owner's first run wrote "Staan is a" as "Stand.", "Stat," and "San is a": the match is by edit distance, not by equal words. Short words
    /// match some word of any answer by chance, so only the words around where the sound was count, and fewer than `echoLetters` letters never
    /// do. The same rule as `RtWire.echo` on Android, held to the `echo` cases of `realtime.json`.
    static func isEcho(_ heard: String, said: String, at: Int) -> Bool { closeness(heard, said: said, at: at) >= echoSimilar }

    /// What words heard while an answer sounded are.
    enum Heard: String { case echo, maybe, person }
    /// Words that started while an answer sounded. `over`: the guard let the microphone through over that answer, so its sound reached the
    /// server, and words that are short or close to it only weakly may still be its echo: on the owner's phone "…not provided in the
    /// conversation" came back as "In the name.", 0.56 close. They are `.maybe`, held as echo and never a turn: nothing is cut for them. A
    /// person who says less than a turn over the answer is heard by the guard, or taps. Held to the `heard` cases of `realtime.json`.
    static func heard(_ heard: String, said: String, at: Int, over: Bool) -> Heard {
        let c = closeness(heard, said: said, at: at)
        if c >= echoSimilar { return .echo }
        if over, c >= echoWeak || !isTurn(heard) { return .maybe }
        return .person
    }
    /// Enough words to stop an answer: `leastWords` words, as for a call, and `turnLetters` letters, more than any echo the owner's phone wrote down.
    static func isTurn(_ heard: String) -> Bool { words(heard) >= leastWords && letters(heard).count >= turnLetters }
    static func words(_ s: String) -> Int { s.split(whereSeparator: \.isWhitespace).filter { $0.contains { $0.isLetter || $0.isNumber } }.count }

    /// How close `heard` is to the closest run of whole words of `said` near `at`, 1 being the same letters. 0 for fewer than `echoLetters`
    /// letters or nothing said. The window reaches `echoBack` characters before `at` and `echoAhead` after it, plus the letters of `heard`,
    /// since the words of an item run on from where its speech started.
    static func closeness(_ heard: String, said: String, at: Int) -> Double {
        let p = letters(heard)
        let chars = Array(said)
        guard p.count >= echoLetters, !said.isBlank else { return 0 }
        let from = max(0, at - echoBack - p.count), to = min(max(at + echoAhead + p.count, from), chars.count)
        // Whole words: the window grows to the word boundaries on both sides.
        var a = from, b = to
        while a > 0, chars[a - 1].isLetter || chars[a - 1].isNumber { a -= 1 }
        while b < chars.count, chars[b].isLetter || chars[b].isNumber { b += 1 }
        let words = String(chars[a..<b]).split { !($0.isLetter || $0.isNumber) }.map { letters(String($0)) }.filter { !$0.isEmpty }
        var best = 0.0
        for i in words.indices {
            var run: [Character] = []
            for j in i..<words.count {
                run += words[j]
                best = max(best, 1 - Double(distance(p, run)) / Double(max(p.count, run.count)))
                if run.count > 2 * p.count { break }
            }
        }
        return best
    }
    /// At least this close, 1 being the same letters: the owner's echoes were 0.6 to 0.75 close, chance matches near the sound rarer.
    static let echoSimilar = 0.6
    /// At least this close, over an answer the guard let through, the words may be its echo. The owner's "In the name." was 0.56; the person's
    /// own words reach it by chance about once in 30 near an answer's sound (measured on invented answers and interjections).
    static let echoWeak = 0.5
    /// Fewer letters than this are never taken for an echo.
    static let echoLetters = 4
    /// Fewer letters than this over an answer are no turn: the owner's echoes had 4 to 9.
    static let turnLetters = 10
    /// How far before and after the sound's place the words count, in characters. Back: about 3 s of speech, since `speech_started` comes after
    /// the server's VAD, the network and the guard's hold, and the answer's words can run ahead of its sound. Ahead: about 1 s, and the heard
    /// words' own length is added.
    static let echoBack = 45, echoAhead = 15

    /// Whether `a` says nothing that `b` did not: nearly the same letters, and the same words. One other word, such as another hour or a "not",
    /// can be all that matters, however close the letters are.
    static func same(_ a: String, _ b: String) -> Bool {
        func words(_ s: String) -> Set<String> { Set(s.split { !($0.isLetter || $0.isNumber) }.map { String(letters(String($0))) }) }
        return closeness(a, said: b, at: b.count) >= 0.9 && words(a) == words(b)
    }

    static func letters(_ s: String) -> [Character] { s.filter { $0.isLetter || $0.isNumber }.lowercased().map { $0 } }
    /// Levenshtein distance.
    private static func distance(_ a: [Character], _ b: [Character]) -> Int {
        var prev = Array(0...b.count)
        for i in 1...max(1, a.count) where !a.isEmpty {
            var cur = [i] + Array(repeating: 0, count: b.count)
            for j in stride(from: 1, through: b.count, by: 1) { cur[j] = min(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + (a[i - 1] == b[j - 1] ? 0 : 1)) }
            prev = cur
        }
        return prev[b.count]
    }
}

/// One talk in a realtime session, without sound or socket: what comes from the server and from the player goes in, and what to send and do
/// comes out. Pure, so that both apps can be held to the same cases.
nonisolated struct RealtimeTalk {
    struct Config {
        var instructions: String, tools: [JSON], history: [(role: String, text: String)]
        var rate = Realtime.rate, maxRounds = 3
        /// The model that writes down what the person says, when the server has one for this job.
        var transcribe: String?
        /// The server stops an answer by itself when it hears speech. False over the loudspeaker, where `EchoGuard` and the echo rule decide: an
        /// echo must not cut the answer the person listens to. Set when the session opens and not changed in it, so its first event stays the
        /// same bytes; a headset that comes later needs no change, since the app then cuts on speech by itself.
        var interrupt = true
    }
    /// `written`: the model wrote it into its words, so its name is as it wrote it. `person`: set when the app had the model make the call, to
    /// what the person said, blank when nobody wrote it down, see `Unasked`.
    struct Call: Equatable { var id: String, name: String, arguments: String, output: String?, written = false, person: String? = nil }
    /// `key`: its first input item, by which a transcript that comes after it was saved finds it, see `Effect.reheard`. `app`: the answer is that of `Effect.say`.
    struct Turn: Equatable { var user: String, assistant: String, calls: [Call], cut: Bool, key = "", app = false }
    /// `interrupt`: the person tapped to speak over the answer, where the iPhone cannot hear them over it. `sounding`, told just before
    /// `speech_started`: the answer's sound may still be in the room over the loudspeaker, so words that start then may be its echo. From
    /// `EchoGuard`: `loud`, it let the microphone through over the answer, which is turned down, not stopped, until it is known whose sound it
    /// is; `confirmed`, it heard a voice clearly louder than the echo for long enough, and the answer stops; `quiet`, it closed again without
    /// hearing the person.
    /// `since`, told just before `speech_started`: how long ago the last answer ended.
    /// `owes`: whether the answer of `Effect.judge` number `of` still owes the person a look-up.
    /// `weighed`: what the words of `Effect.weigh` number `of` are for the look-up they were said in.
    /// `unanswered`: the time of `Effect.wait` number `of` is over.
    /// Where the iPhone hears the turns (`own`) or keeps the words (`holds`), see `TurnEar`: `spoke`, the person began to speak; `sound`, what they say; `ended`, its end.
    enum Input { case server(JSON), played(ms: Int), playedAll, results([(id: String, output: String)]), tail(String), interrupt, cancelCalls, sounding(Bool), since(Duration), loud, confirmed, quiet, spoke, sound(Data), ended(real: Bool), enough, owes(of: Int, Bool), weighed(of: Int, Meant), unanswered(of: Int) }
    enum Effect: Equatable {
        /// `reheard`: what the person said in the saved turn `key` was written down only after it was saved, and is `user` now. `duck`: turn
        /// the answer down to `EchoGuard.duck`, or back up.
        case send(JSON), ready, tail, play(Data), stop, duck(Bool), calls([Call]), turn(Turn), reheard(key: String, user: String), failed(String)
        /// `sound`: the person's sound to send, where the iPhone hears the turns. `write`: the server writes nothing down, and this is what the
        /// person said as input item `id`, for an ear of the iPhone.
        case sound(Data), write(id: String, Data)
        /// The model answered without a call: does the answer only promise what `ask` does? `Input.owes` has to follow, in time, see `RealtimeOwes`.
        /// `claims`: only whether it says that something was done, since the model calls by itself.
        case judge(of: Int, person: String, answer: String, claims: Bool)
        /// `weigh`: the person said this while the calls ran or were answered. `Input.weighed` may follow, see `RealtimeMeant`; without it the
        /// words are one more question. `halt`: the calls that run now are not wanted any more.
        case weigh(of: Int, calls: [Call], Data), halt
        /// `say`: the model ended its turn without a word, so the app says this with a voice of its own, or the person would wait for good. `wait`:
        /// the server told of an error while an answer is awaited, and does not say whether that still comes: `Input.unanswered` has to follow
        /// after `Realtime.lostWait`.
        case say(String), wait(of: Int)
    }

    /// [items]: the input items of the turn in the order they were heard, [words] what the server wrote down of each.
    private struct Open {
        var items: [String] = [], words: [String: String] = [:], said = "", calls: [Call] = [], responded = false, cut = false
        /// Where the words of the response that is made now start in `said`.
        var from = 0
        /// Calls made in the turn, those since the last spoken words, and whether the guard against runaway calls stopped them.
        var made = 0, quiet = 0, stopped = false
        /// The newest calls that ran took the person's words along.
        var told = false
        /// Input items whose transcript came, or failed.
        var written: Set<String> = []
        /// The model was told to call `ask` after all. Once in a turn.
        var nudged = false
        /// `app`: the words are the app's own, see `Effect.say`. `sounds`: the answer that is made now has sound. `off`: the person or the server
        /// called the answer off, so nothing is missing where it has no words.
        var app = false, sounds = false, off = false
        /// The answer before this turn, which its words may reply to, once `lastSaid` is that of the turn itself.
        var before: String?
        /// The answer without the calls the model wrote into it.
        var shown: String { TextCalls.lift(said).text }
        /// What was heard of the answer: the rounds before the newest whole, of the newest as much as `kept` says.
        func heardOf(_ kept: (String) -> String) -> String {
            let at = min(from, said.count)
            return [TextCalls.lift(String(said.prefix(at))).text, kept(TextCalls.lift(String(said.dropFirst(at))).text)]
                .map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }.filter { !$0.isEmpty }.joined(separator: " ")
        }
        var user: String? { user(items) }
        func user(_ some: [String]) -> String? {
            let all = some.compactMap { words[$0]?.trimmingCharacters(in: .whitespacesAndNewlines) }.filter { !$0.isEmpty }
            return all.isEmpty ? nil : all.joined(separator: " ")
        }
        mutating func heard(_ id: String, _ text: String) { if !items.contains(id) { items.append(id) }; words[id] = text }
    }

    let config: Config
    private(set) var ready = false
    /// What the person says now, and what the answer says so far, for the captions.
    private(set) var heard = ""
    private(set) var said = ""
    /// A tool call waits for its result.
    private(set) var asking = false
    /// The words that are being answered, for the screen: what the person says while calls run is answered only after them, so it waits.
    var question: String { asking ? turn?.user(working) ?? "" : heard }
    /// The input items that the calls which wait or run now were made for, also those whose words are not written down yet.
    private var working: [String] = []
    private var updating = false, active: String?, cancelled: Set<String> = []
    private var turn: Open?, cutting: Open?
    /// Saved turns by their input items: a transcript that comes for one later goes to it and starts no turn.
    private var savedItems: [String: Open] = [:]
    /// The server answers by itself when it hears the end of speech. Else the app asks for each answer, after the tail.
    private var auto = true
    /// `due`: the tail is asked for, and an answer follows it. `owed`: an answer is due once the one that is made or cancelled now is done.
    private var due = false, owed = false, writtenCalls = 0
    /// Calls that wait for the person's words to be written down, see `release`.
    private var held: [Call]?
    private var audioItem: String?, received = 0, played = 0, playedAll = false, answerDone = false, rounds = 0
    /// `lastSaid`: the newest answer the person heard, as saved, which words heard just after it may echo.
    private var sounding = false, lastSaid = "", since = Duration.zero
    /// Input items that do not answer the last question, see `Realtime.acts`: they came late, or may be the question's own words.
    private var apart: Set<String> = []
    /// Input items that started while the answer sounded, with the answer's words and the character its sound had reached. Their words are
    /// not the person's until they are known not to be its echo: they show nowhere, and nothing is asked or played for them.
    /// `over`: the guard let sound through over the answer before the item started, so short or weakly close words may be its echo.
    /// `during`: the answer still played then. `after`: from the end of the answer to the item's start.
    private var suspects: [String: (said: String, at: Int, over: Bool, during: Bool, after: Duration)] = [:]
    /// `ducked`: the answer is turned down. `guardOpen`: the guard is open and has not decided. `heardOver`, `personOver`: the guard let
    /// sound through over the answer that is made now, and heard the person in it.
    private var ducked = false, guardOpen = false, heardOver = false, personOver = false
    /// What the echo rule decided, in numbers only, for the debug log.
    private var noted: [String] = []
    /// The echo rule's numbers since the last call, never words.
    mutating func notes() -> [String] { defer { noted = [] }; return noted }
    /// `deferred`: an answer waits for the words of a suspect item. `heldSound`: the sound of an answer to suspect words only, played if
    /// they are the person's, else dropped. `dropped`: responses to an echo, of which what still comes is ignored.
    private var deferred = false, heldSound: [Data] = [], dropped: Set<String> = []
    /// Words heard while an answer still plays or is made, which may be its echo: a turn only once they are known to be the person's.
    private var pending: Open?

    /// The refusal of a session that hears no turns and does not take them from the iPhone either.
    static let turnsOff = "turn_detection_off"
    /// The refusal of a session that states no sound for its answers.
    static let noSound = "no_sound_out"

    /// The server states that it hears no turns, so the iPhone does: it sends only what the person says, and says where that ends.
    private(set) var own = false
    /// The server writes down what the person says.
    private var writes: Bool
    /// The rate the server states for its sound, where the iPhone hears the turns.
    private var outRate: Int
    /// The person speaks now.
    private var speaking = false
    /// The server hears them speak now. A server that is asked for an answer meanwhile ends the half-said words there, and each such end would
    /// ask for one more answer. `stops`: it says where the speech ends.
    private(set) var listens = false
    private var stops = false
    /// What the person said while calls ran or their results were told, each with its number. A turn of its own once that answer was heard.
    private var kept: [(of: Int, parts: [Data], over: Bool)] = [], weighed = 0
    /// The calls whose results are looked up or told.
    private var sought: [Call] = []
    /// `ripe`: the results are here, and their answer waits until the person has said what they say now. `telling`: that answer is asked for
    /// and has not begun, where the server hears the turns. `between`: the server heard words while calls waited, and takes no results after
    /// them, see `Realtime.found`. `late`: the kept words went to the server just now. They are older than the answer before them, so they
    /// neither echo nor answer it.
    private(set) var ripe = false, telling = false, between = false, late = false
    /// The person's sound stays on the iPhone and comes in as `spoke`, `sound` and `ended`: a server takes no results after newer words.
    var holds: Bool { asking || !kept.isEmpty }
    /// The person says something now that stays on the iPhone.
    var speaks: Bool { speaking && !kept.isEmpty }
    /// How many times that was no speech after all, so that no `weigh` came of it.
    private(set) var noises = 0
    /// The sound since the last end of words, and that of the ends the server has not taken yet.
    /// `first` of those that go in together, for which one answer is asked.
    private var spoken = Data(), ends: [(pcm: Data, first: Bool)] = []
    /// The server refused an end of those that went in with the newest one it answered to, which cost an answer already.
    private var refused = false
    /// The server took an end of words once, and made an answer once.
    private var took = false, answered = false
    /// An error came that may have been for another event than the one it was taken for, so an answer that was given up may still come.
    private var doubt = false
    /// The code of the error that cost the last answer, empty once the next one begins.
    private(set) var lost = ""
    /// An answer was lost, and none came whole since. A second one ends the session.
    private var missed = false
    /// `asked`: an answer is asked for and not begun. `revoked`: it is not wanted any more, and is cancelled once it begins.
    private var asked = false, revoked = false, askedTools = true
    /// A cancel can come before the answer is really made and is lost then: it goes once more with the first of what still comes.
    private var insist = false
    /// The server takes text with the sound; whether it can shorten an answer, and that it was asked to and may say no.
    private var both = true, shortens = true, shortening = false

    /// The number of the last `Effect.wait`, whether it still counts, and the code of its error.
    private var lastWait = 0, doubted = false, lostCode = ""
    /// What `Effect.say` asked for may still sound.
    private var sayingOwn = false

    /// The answer of the turn is judged, and the number of that question. The turn is saved once it is known what follows.
    /// `unsent`: the question waits until the person's words are written down.
    private var judging = false, judged = 0, unsent = false
    /// Turns in which the model called by itself, since an answer last owed a look-up. After `trusted` of them its plain answers are
    /// taken as they are. One that says something was done is still judged.
    private var byItself = 0
    private static let trusted = 3
    /// `nudging`: the call that was left out is asked for and has not begun. `silent`: the response that makes it, whose words nobody hears.
    /// `nudges`: false once the server refused to be told to call.
    private var nudging = false, silent: String?, nudges = true

    init(_ config: Config) { self.config = config; writes = config.transcribe != nil; outRate = config.rate }

    /// Whether the person hears an answer now, or one is made.
    var answering: Bool { active != nil || audioItem != nil && !playedAll }

    var update: JSON {
        let rate = JSON.int(config.rate), format = JSON.obj(("type", .string("audio/pcm")), ("rate", rate))
        // The app asks for each answer itself, so that the time goes in after the person's words and before the answer.
        var turns: [(String, JSON)] = [("type", .string("server_vad")), ("silence_duration_ms", .int(Realtime.silenceMs)), ("create_response", .bool(false))]
        // Over the loudspeaker the app decides what stops an answer, see `Config.interrupt`.
        if !config.interrupt { turns.append(("interrupt_response", .bool(false))) }
        var input: [(String, JSON)] = [("format", format)]
        if !own { input.append(("turn_detection", .object(turns.map { JSON.Field($0.0, $0.1) }))) }
        if !own, let t = config.transcribe { input.append(("transcription", .obj(("model", .string(t))))) }
        // Some servers take no answers as items, so the chat goes in the instructions. One that hears no turns writes its words down only
        // as text beside the sound, so both are asked for, unless it refused that. It is not told of tools the voice model does not have.
        var session: [(String, JSON)] = [("type", .string("realtime")), ("instructions", .string((own ? Prompt.withoutTools(config.instructions) : config.instructions) + LiveText.earlier(config.history))),
            ("output_modalities", .array((own && both ? [.string("text")] : []) + [.string("audio")])),
            ("audio", .obj(("input", .object(input.map { JSON.Field($0.0, $0.1) })), ("output", .obj(("format", format)))))]
        if !config.tools.isEmpty { session += [("tools", .array(config.tools)), ("tool_choice", .string("auto"))] }
        return .obj(("type", .string("session.update")), ("session", .object(session.map { JSON.Field($0.0, $0.1) })))
    }

    mutating func take(_ input: Input) -> [Effect] {
        let out = step(input)
        return out.contains { if case .failed = $0 { true } else { false } } ? out : out + next()
    }

    private mutating func step(_ input: Input) -> [Effect] {
        switch input {
        case .server(let e): return server(e)
        case .played(let ms): played = ms; return []
        case .playedAll:
            playedAll = true; sayingOwn = false
            return answerDone && !judging ? finish() : []
        case .owes(let of, let on): return judging && of == judged ? owes(on) : []
        case .weighed(let of, let meant): return weighed(of, meant)
        case .unanswered(let of): return doubted && of == lastWait ? unanswered() : []
        case .results(let all):
            var out: [Effect] = []
            for r in all {
                // Those of a look-up that was called off come too late.
                guard asking, let i = turn?.calls.lastIndex(where: { $0.id == r.id && $0.output == nil }), let c = turn?.calls[i] else { continue }
                out += answer(c, [r.output, r.output.contains(DoneCheck.onCard) ? nil : MovedTimes.misheard(c.arguments, r.output)].compactMap(\.self).joined(separator: "\n"))
                turn?.calls[i].output = r.output
            }
            guard !out.isEmpty else { return [] }
            asking = false
            // The person heard this already.
            if let t = turn, t.nudged, all.allSatisfy({ Realtime.same($0.output, t.shown) }) { return out + endTurn() }
            // They say something now. The answer comes when they are done, and before one to that.
            if speaking || listens { ripe = true; return out }
            return out + tell()
        case .tail(let text):
            guard ready else { return [] }
            var out: [Effect] = text.isBlank || !auto && !due ? [] : [.send(Realtime.item("user", text))]
            if due { due = false; out += create(tools: true) }
            return out
        case .spoke: return spoke()
        // Somebody has spoken into an answer that is ready for `Realtime.patience`. A television would keep it back for ever, so it is told now.
        case .enough: return ripe && !listens ? tell() : []
        case .sound(let pcm):
            guard speaking else { return [] }
            if !kept.isEmpty { kept[kept.count - 1].parts.append(pcm); return [] }
            return [send(pcm)]
        case .ended(let real): return speaking ? ended(real) : []
        case .interrupt:
            if sayingOwn { return hush() }
            if let out = cut() { return out }
            guard !asking, judging || nudging else { return [] }
            if own, asked { revoke() }
            return finish()
        case .cancelCalls:
            guard asking else { return [] }
            var out: [Effect] = [.halt]
            for c in turn?.calls ?? [] where c.output == nil { out += answer(c, Realtime.off) }
            turn?.calls.removeAll { $0.output == nil }
            asking = false; held = nil; turn?.off = true; ripe = false
            return out + endTurn()
        case .sounding(let on): sounding = on; return []
        case .since(let time): since = time; return []
        case .loud:
            heardOver = true; guardOpen = true
            guard audioItem != nil, !playedAll, !ducked else { return [] }
            ducked = true
            return [.duck(true)]
        case .confirmed:
            guardOpen = false; personOver = true
            for k in suspects.keys { suspects[k]?.over = false }
            return hush() + (cut() ?? []) + relax()
        case .quiet: guardOpen = false; return relax()
        }
    }

    private mutating func send(_ pcm: Data) -> Effect { if own, !writes { spoken.append(pcm) }; return .sound(pcm) }
    private mutating func commit(_ first: Bool = true) -> Effect { ends.append((spoken, first)); spoken = Data(); return .send(Realtime.commit) }
    private mutating func create(tools: Bool) -> [Effect] {
        asked = true; askedTools = tools; doubted = false
        return hush() + [.send(Realtime.create(tools: tools, soundOnly: own && !both))]
    }
    /// The app's own words stop for the person, and for a newer answer.
    private mutating func hush() -> [Effect] { defer { sayingOwn = false }; return sayingOwn ? [.stop] : [] }

    /// An error came, and then no answer: the turn ends with what is known, see `missing`.
    private mutating func unanswered() -> [Effect] {
        doubted = false; telling = false; asked = false; active = nil
        guard turn != nil else { return [] }
        turn?.responded = true
        return endTurn() + lose(lostCode)
    }

    /// The person began to speak: the answer that sounds stops, and one that has not begun waits until they have said it all.
    private mutating func spoke() -> [Effect] {
        speaking = true
        if holds || !own {
            // An answer that has not sounded yet plays: these may be no words to the assistant.
            let over = audioItem != nil && received > 0 ? cut() : nil
            weighed += 1; kept.append((weighed, [], over != nil))
            return over ?? []
        }
        return goesOn()
    }

    /// New words of the person. They join those whose answer is not asked for, has not begun, or was not heard yet, and one answer is for all of
    /// them. After an answer they heard, or a call that ran, they are a turn of their own.
    private mutating func goesOn() -> [Effect] {
        if due { due = false; owed = true; return [] }
        if ripe { return [] }
        // A call that was left out is no answer to wait for: the new words go first.
        let before = asked && !nudging
        if asked, !auto { revoke(); owed = before }
        if let out = cut(joins: true) {
            if turn == nil { turn = Open(); resetAnswer(); heard = "" }
            said = ""
            return out
        }
        guard !before, turn?.responded != false else { return [] }
        let out = finish()
        turn = Open(); resetAnswer(); heard = ""; said = ""
        return out
    }

    /// The answer that was asked for and has not begun is not wanted.
    private mutating func revoke() {
        asked = false; revoked = true; nudging = false; telling = false
        if active == Self.guarded { active = nil; turn?.stopped = false; turn?.made = 0; turn?.quiet = 0 }
    }

    private mutating func ended(_ real: Bool) -> [Effect] {
        speaking = false
        if let k = kept.last {
            if !real { kept.removeLast(); noises += 1 }
            return (real ? [.weigh(of: k.of, calls: sought, k.parts.reduce(Data(), +))] : []) + (ripe && !listens ? tell() : [])
        }
        if real { owed = false; return [commit()] }
        // The sound may be in the conversation already. No answer is asked for it, but the one it held up is.
        spoken = Data()
        let again = owed
        owed = false
        return [.send(Realtime.clear)] + (again ? ask() : [])
    }

    /// What the person said during a look-up is known. Words that are nothing to the assistant are dropped. A look-up they call off ends without
    /// an answer, and the words get none either, unless they say what is wanted instead.
    private mutating func weighed(_ of: Int, _ meant: Meant) -> [Effect] {
        guard meant != .more, let at = kept.firstIndex(where: { $0.of == of }) else { return [] }
        if meant == .nothing { if !kept[at].over { kept.remove(at: at) }; return [] }
        // What they asked before that is off too.
        kept.removeFirst(meant == .off ? at + 1 : at)
        let untold = ripe
        ripe = false
        guard asking else { if untold { turn?.off = true; return endTurn() }; return cut() ?? [] }
        var out: [Effect] = [.halt]
        for c in turn?.calls ?? [] where c.output == nil { out += answer(c, Realtime.off) }
        turn?.calls.removeAll { $0.output == nil }
        asking = false; held = nil; turn?.off = true
        return out + endTurn()
    }

    /// The words kept during a look-up go to the server as the next turn, once the answer before them was heard or stopped.
    private mutating func next() -> [Effect] {
        // A turn that the server began on a sound and never ended is no turn to wait for.
        let open = turn.map { $0.responded || !$0.items.isEmpty || !$0.calls.isEmpty } == true
        guard !kept.isEmpty, !speaking, !open, cancelled.isEmpty, active == nil, !asked, !revoked else { return [] }
        var out: [Effect] = [], first = true
        let all = kept
        kept = []; late = !own; heard = ""; said = ""
        for k in all {
            out += k.parts.map { send($0) }
            // A server that hears the turns finds the end of these words only in the quiet after them.
            out.append(own ? commit(first) : .sound(Data(count: config.rate * 2 * Realtime.silenceMs / 1000)))
            first = false
        }
        return out
    }

    /// The answer to the results.
    private mutating func tell() -> [Effect] { ripe = false; telling = !own; return create(tools: rounds < config.maxRounds) }

    /// What the server gets for a call. One that the model only wrote is no call there, and some servers refuse to be told of it: its result goes
    /// as text.
    private func answer(_ c: Call, _ output: String) -> [Effect] {
        if between || c.written { return [.send(Realtime.item("user", Realtime.found(output)))] }
        return [.send(.obj(("type", .string("conversation.item.create")), ("item", .obj(("type", .string("function_call_output")), ("call_id", .string(c.id)), ("output", .string(output))))))]
    }

    /// An error while the iPhone hears the turns. It does not say which event it answers, but the server takes them in order. Only one
    /// that lasts, see `RealtimeProbeRules.no`, says that the server cannot do what was never done here before. One that passes ends the
    /// session where no words went in yet, with its own code, and else costs one answer. The second answer in a row that is lost ends it
    /// too, see `lose`.
    private mutating func wrong(_ e: JSON) -> [Effect] {
        let code = RealtimeProbeRules.code(e), no = RealtimeProbeRules.no(0, code)
        doubt = true
        if shortening { shortening = false; shortens = false; return [] }
        if !ends.isEmpty {
            let first = ends.removeFirst().first, told = refused && !first
            refused = true
            guard took else { return [.failed(no == .day ? Self.turnsOff : code)] }
            var out: [Effect] = []
            // The turn has an answer or calls already, and nothing is left that would bring it to its end.
            if turn?.responded == true, ends.isEmpty, !asked, !due, active == nil, !asking { answerDone = true; if audioItem == nil || playedAll { out = finish() } }
            return out + (told ? [] : lose(code))
        }
        if revoked {
            revoked = false
            guard owed, !speaking else { return [] }
            owed = false
            return ask()
        }
        guard asked else { return [] }
        if !answered, no != .passes {
            if both, no == .day { both = false; return create(tools: askedTools) }
            return [.failed(code)]
        }
        asked = false; active = nil; answerDone = true
        return (audioItem == nil || playedAll || missed ? finish() : []) + lose(code)
    }

    /// A turn got no answer. A server that goes on like that would leave the person without a word for good, so the loop takes over.
    private mutating func lose(_ code: String) -> [Effect] { defer { lost = code; missed = true }; return missed ? [.failed(code)] : [] }

    /// Where the iPhone hears the turns: nil when the answer `id` that begins now was asked for and still is. One that nobody asked for comes
    /// from a model that answers while it listens and needs the sound of the room all the time, which this way does not send. After an answer
    /// that was asked for, or an error, it is one too many: it is dropped, and the talk goes on.
    private mutating func unwanted(_ id: String) -> [Effect]? {
        if revoked { revoked = false; cancelled.insert(id); insist = own; return [.send(Realtime.cancel)] }
        if !asked, answered || doubt {
            if active != nil { dropped.insert(id); return [] }
            cancelled.insert(id); insist = true
            return [.send(Realtime.cancel)]
        }
        guard asked else { return [.failed(Self.turnsOff)] }
        asked = false; answered = true
        return nil
    }

    private mutating func server(_ e: JSON) -> [Effect] {
        let type = e["type"]?.text ?? "", response = e["response_id"]?.text
        if let response, cancelled.contains(response), type != "response.done" { defer { insist = false }; return insist ? [.send(Realtime.cancel)] : [] }
        if let rid = response ?? e["response"]?["id"]?.text, dropped.contains(rid) { if type == "response.done" { dropped.remove(rid) }; return [] }
        if let silent, response == silent, type != "response.done" { return [] }
        if response != nil || e["response"] != nil { doubted = false }
        // One that passes, such as a busy server, says nothing about the next time.
        if type == "error", nudging { nudging = false; nudges = RealtimeProbeRules.no(0, RealtimeProbeRules.code(e)) == .passes; asked = false; return endTurn() }
        switch type {
        case "error":
            if ready {
                if own { return wrong(e) }
                if e["error"]?["message"]?.text?.lowercased().contains("conversation.item.truncate") == true {
                    shortening = false; shortens = false; return []
                }
                // It may be for the answer that was asked for, which nobody should wait for then, or for something before it, and the answer still comes.
                var out: [Effect] = []
                if telling || asked || active != nil { doubted = true; lostCode = RealtimeProbeRules.code(e); lastWait += 1; out = [.wait(of: lastWait)] }
                asked = false
                guard revoked else { return out }
                revoked = false
                guard owed else { return out }
                owed = false
                return out + ask()
            }
            if own, both, RealtimeProbeRules.no(0, RealtimeProbeRules.code(e)) == .day { both = false; return [.send(update)] }
            return [.failed(RealtimeProbeRules.code(e))]
        case "session.created":
            guard !updating else { return [] }
            updating = true
            return [.send(update)]
        case "session.updated":
            guard updating, !ready else { return [] }
            let audio = e["session"]?["audio"]
            if !own, audio?["input"]?["turn_detection"] == .null {
                // Such a session states the sound that it makes. One without any would answer in text that nobody hears.
                guard let sound = audio?["output"], sound.fields != nil else { return [.failed(Self.noSound)] }
                own = true; auto = false; writes = writes && audio?["input"]?["transcription"]?.fields != nil
                if let r = sound["format"]?["rate"]?.count, r > 0 { outRate = r }
                return [.send(update)]
            }
            ready = true
            if own { return [.ready] }
            // A server that does not say that it waits to be asked answers by itself: then the tail goes in before the person speaks.
            auto = e["session"]?["audio"]?["input"]?["turn_detection"]?["create_response"]?.flag != false
            return [.ready] + (auto ? [.tail] : [])
        case "input_audio_buffer.speech_stopped": stops = true; listens = false; return []
        case "conversation.item.truncated": shortening = false; return []
        case "input_audio_buffer.speech_started":
            guard !own else { return [] }
            let id = e["item_id"]?.text ?? ""
            listens = true
            if late { late = false; sounding = false; apart.insert(id) }
            if since > Realtime.answerTime { apart.insert(id) }
            let after = since
            since = .zero
            if sounding, writes, !id.isEmpty {
                let playing = audioItem != nil && !playedAll ? turn.map { t in TextCalls.lift(String(t.said.dropFirst(min(t.from, t.said.count)))).text } : nil
                let ms = received * 1000 / (config.rate * 2), text = playing ?? lastSaid
                let at = playing == nil ? text.count : ms <= 0 ? 0 : text.count * min(played, ms) / ms
                if !text.isBlank { suspects[id] = (text, at, heardOver && !personOver, playing != nil, after) }
            }
            sounding = false
            // Words that may be an echo of the answer that plays do not stop it: their transcript does, or the guard, see `Input.confirmed`.
            if suspects[id] != nil, active != nil || audioItem != nil && !playedAll {
                var p = pending ?? Open()
                if !p.items.contains(id) { p.items.append(id) }
                pending = p
                return []
            }
            // Without a transcript only the guard can tell the person from the echo it let through: the answer plays on, turned down.
            if !writes, ducked, !personOver { return [] }
            if asking { if suspects[id] == nil { heard = ""; said = "" }; return [] }
            // The captions stay until the words are known to be the person's.
            let shown = (heard, said)
            let out = goesOn()
            if suspects[id] != nil { (heard, said) = shown }
            return out
        case "input_audio_buffer.committed":
            let id = e["item_id"]?.text ?? ""
            if !stops { listens = false }
            if pending?.items.contains(id) == true { return [] }
            if asking { between = true }
            var out: [Effect] = []
            if own {
                shortening = false; took = true
                if !ends.isEmpty { let end = ends.removeFirst(); if end.first { refused = false }; if !writes, !end.pcm.isEmpty { out.append(.write(id: id, end.pcm)) } }
            }
            if cutting?.items.contains(id) == true || turn?.items.contains(id) == true { return out + ask() }
            if turn == nil { turn = Open() }
            turn?.items.append(id)
            return out + ask()
        case "conversation.item.input_audio_transcription.delta":
            let id = e["item_id"]?.text ?? ""
            guard savedItems[id] == nil, suspects[id] == nil else { return [] }
            let delta = e["delta"]?.text ?? ""
            heard += delta
            if var c = cutting, c.items.contains(id) { c.heard(id, (c.words[id] ?? "") + delta); cutting = c }
            else if var t = turn { t.heard(id, (t.words[id] ?? "") + delta); turn = t }
            return []
        case "conversation.item.input_audio_transcription.completed":
            let id = e["item_id"]?.text ?? ""
            let words = (e["transcript"]?.text ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
            if let s = suspects.removeValue(forKey: id) {
                let v = Realtime.heard(words, said: s.said, at: s.at, over: s.over)
                noted.append(String(format: "heard close=%.2f letters=%d words=%d over=%@ %@", Realtime.closeness(words, said: s.said, at: s.at), Realtime.letters(words).count, Realtime.words(words), s.over ? "true" : "false", v.rawValue))
                if v != .person { return echoed(id) + relax() }
                if s.during || Realtime.repeats(words, said: s.said, after: s.after) { apart.insert(id) }
            }
            if var old = savedItems[id] {
                guard !words.isEmpty, old.words[id] != words else { return [] }
                old.heard(id, words)
                for i in old.items { savedItems[i] = old }
                return [.reheard(key: old.items.first ?? id, user: old.user ?? Realtime.spoken)]
            }
            if cutting?.items.contains(id) == true { cutting?.heard(id, words); cutting?.written.insert(id); return [] }
            if pending?.items.contains(id) == true { pending?.heard(id, words); pending?.written.insert(id); return resolved() }
            if turn == nil { turn = Open() }
            turn?.heard(id, words); turn?.written.insert(id)
            heard = turn?.user ?? words
            return (held != nil && !unheard ? release(held ?? []) : []) + resolved() + judge()
        case "conversation.item.input_audio_transcription.failed":
            let id = e["item_id"]?.text ?? ""
            // Words that could not be written down cannot be told from an echo: they are the person's, as without the rule, unless the guard let
            // the answer's sound through before them: then nothing confirms the person, and they go as echo.
            if suspects.removeValue(forKey: id)?.over == true { noted.append("heard failed over=true maybe"); return echoed(id) + relax() }
            if pending?.items.contains(id) == true { pending?.written.insert(id) }
            else if cutting?.items.contains(id) == true { cutting?.written.insert(id) } else { turn?.written.insert(id) }
            return (held != nil && !unheard ? release(held ?? []) : []) + resolved() + judge()
        case "response.created":
            if own || revoked, let out = unwanted(e["response"]?["id"]?.text ?? "") { return out }
            asked = false
            // One that answers by itself does so at the end of the words.
            if auto { listens = false }
            if nudging {
                nudging = false
                let id = e["response"]?["id"]?.text ?? ""
                // The person spoke on meanwhile.
                guard turn?.nudged == true else { cancelled.insert(id); insist = own; return [.send(Realtime.cancel)] }
                silent = id; active = id
                return []
            }
            lost = ""; telling = false
            // A server that answers by itself made an answer for words heard over the last one: they become the turn, and the turn before is
            // saved whole, its sound still playing.
            var out: [Effect] = []
            heardOver = false; personOver = false
            if let p = pending, turn == nil || active == nil && answerDone {
                if let t = turn { out += saved(t); answerDone = false; rounds = 0; asking = false; judging = false } else { resetAnswer() }
                turn = p; pending = nil
            }
            if turn == nil { turn = Open(); resetAnswer() }
            turn?.responded = true; turn?.sounds = false
            // The words of the next round are a sentence of their own.
            if var t = turn {
                if let last = t.said.last, !last.isWhitespace { t.said += " " }
                t.from = t.said.count
                turn = t
            }
            active = e["response"]?["id"]?.text ?? ""
            return out
        case "response.output_item.added":
            guard e["item"]?["type"]?.text == "message" else { return [] }
            audioItem = e["item"]?["id"]?.text; received = 0; played = 0; playedAll = false
            return []
        case "response.output_audio.delta", "response.audio.delta":
            guard let d = e["delta"]?.text, let raw = Data(base64Encoded: d), !raw.isEmpty else { return [] }
            let pcm = Pcm.resample(raw, from: Double(outRate), to: Double(config.rate))
            received += pcm.count; playedAll = false; turn?.sounds = true
            if suspectOnly { heldSound.append(pcm); return [] }
            return [.play(pcm)]
        case "response.output_audio_transcript.delta", "response.audio_transcript.delta", "response.output_text.delta", "response.text.delta":
            turn?.said += e["delta"]?.text ?? ""
            // What the model says to words that may be its own voice is never shown.
            if !suspectOnly { said = turn?.shown ?? said }
            return []
        case "response.done":
            var out = done(e["response"])
            if owed, active == nil, cancelled.isEmpty, !asking { owed = false; out += ask() }
            return out
        default:
            return []
        }
    }

    private mutating func done(_ r: JSON?) -> [Effect] {
        let id = r?["id"]?.text ?? ""
        if cancelled.remove(id) != nil {
            // A call without an output counts as made for the model, which then asks for the newest words only.
            let open = own ? [] : Self.calls(r).flatMap { answer($0, Realtime.spokeOn) }
            guard let c = cutting else { return open }
            cutting = nil
            return saved(c) + open
        }
        if active == id || active == "" { active = nil }
        if r?["status"]?.text == "cancelled" { turn?.off = true }
        // An answer without any sound has nothing to wait for.
        if received == 0 { audioItem = nil }
        let nudge = silent != nil && silent == id
        if nudge { silent = nil }
        let broke = r?["status"]?.text == "failed" && !nudge
        if !broke { missed = false }
        let made = Self.calls(r)
        var calls = r?["status"]?.text == "cancelled" ? made : made + written(made)
        if !calls.isEmpty, r?["status"]?.text != "cancelled", turn != nil {
            let others = together(&calls)
            if let out = runaway(calls) { return others + out }
            if !nudge, turn?.made == calls.count { byItself += 1 }
            turn?.calls += calls; rounds += 1; asking = true; sought = calls; between = false; working = turn?.items ?? []
            // The calls wait until the person's words are written down, to know whether they asked for anything.
            if unheard { held = calls; return others }
            return others + release(calls)
        }
        if nudge { return endTurn() }
        answerDone = true
        if nudges, !config.tools.isEmpty, let t = turn, t.made == 0, !t.nudged, !suspectOnly, r?["status"]?.text == "completed" {
            let answer = t.shown.trimmingCharacters(in: .whitespacesAndNewlines)
            if !answer.isEmpty { judging = true; judged += 1; turn?.before = lastSaid; lastSaid = answer; unsent = true; return judge() }
        }
        return (audioItem == nil || playedAll || broke && missed ? finish() : []) + (broke ? lose(RealtimeProbeRules.code(r?["status_details"] ?? .null)) : [])
    }

    private static func calls(_ r: JSON?) -> [Call] {
        (r?["output"]?.items ?? []).filter { $0["type"]?.text == "function_call" }.map {
            Call(id: $0["call_id"]?.text ?? "", name: $0["name"]?.text ?? "", arguments: $0["arguments"]?.text ?? "{}", output: nil)
        }
    }

    /// Asks whether the answer owes a look-up, once the person's words are written down where the server does that.
    private mutating func judge() -> [Effect] {
        guard judging, unsent, !unheard, let t = turn else { return [] }
        unsent = false
        return [.judge(of: judged, person: t.user ?? "", answer: t.shown.trimmingCharacters(in: .whitespacesAndNewlines), claims: byItself >= Self.trusted)]
    }

    /// The answer was judged. One that only promises gets the call it left out: the same `ask`, with the same gate, as if the model had made it.
    private mutating func owes(_ on: Bool) -> [Effect] {
        judging = false
        if on { byItself = 0 }
        guard on, active == nil, !speaking, !listens, !due else { return endTurn() }
        turn?.nudged = true; nudging = true; answerDone = false
        if own { asked = true; askedTools = true }
        return [.send(Realtime.item("user", Realtime.callNow)), .send(Realtime.call)]
    }
    /// Nothing more comes in this turn: it is saved, or at the end of its sound.
    private mutating func endTurn() -> [Effect] { answerDone = true; return audioItem == nil || playedAll ? finish() : [] }

    /// The server writes down what the person said, and some of the turn's words are not written yet.
    private var unheard: Bool { writes && turn.map { t in t.items.contains { !t.written.contains($0) } } == true }

    /// Runs the calls, unless the person's words are a fragment, such as one filler word: a reply in speech may answer that, a tool may not,
    /// see `Realtime.acts`. Without a transcript there is nothing to count, and the calls run.
    private mutating func release(_ calls: [Call]) -> [Effect] {
        held = nil
        let asked = turn?.items.contains { apart.contains($0) && turn?.words[$0]?.isBlank == false } == true ? "" : turn?.before ?? lastSaid
        guard writes, let turn, !Realtime.acts(turn.user ?? "", before: asked) else {
            let person = turn?.user
            turn?.told = person != nil
            guard turn?.nudged == true else { return [.calls(calls)] }
            return [.calls(calls.map { var c = $0; c.person = person ?? ""; return c })]
        }
        self.turn?.calls.removeAll { c in calls.contains { $0.id == c.id } }
        asking = false
        return refuse(calls, Realtime.fragment)
    }

    /// The person said several things with pauses between, and the model asks for each by itself. The chat model gets their words with every
    /// call, so it is asked once with all the questions, or it would do each thing twice.
    private func together(_ calls: inout [Call]) -> [Effect] {
        guard calls.count > 1, let t = turn, !t.stopped, t.items.count(where: { !working.contains($0) }) > 1, calls.allSatisfy({ Realtime.plain($0.name) == Realtime.ask }) else { return [] }
        let questions = calls.compactMap { Realtime.question($0.arguments) }
        guard questions.count == calls.count else { return [] }
        let others = calls.dropFirst().flatMap { answer($0, Realtime.together) }
        calls = [calls[0]]
        calls[0].arguments = Realtime.together(questions)
        return others
    }

    /// The guard against runaway calls, by counts alone: a second call with no spoken words since the one before, or more than `mostCalls` in a
    /// turn, is not run. The model is told so and asked once for an answer without tools, which asks the person what they meant. After a result,
    /// with no new words of the person, the model gets that result again, see `Realtime.again`.
    private mutating func runaway(_ calls: [Call]) -> [Effect]? {
        guard var t = turn else { return nil }
        let spoke = !TextCalls.lift(String(t.said.dropFirst(min(t.from, t.said.count)))).text.isBlank
        // The person said more since the last call, so this one is for that.
        if t.made > 0, t.items.contains(where: { !working.contains($0) }) { t.quiet = 0; t.made = 0 }
        if t.made > 0, let known = known(t, calls) { return refuse(calls, Realtime.again(known)) }
        t.quiet = (spoke ? 0 : t.quiet) + calls.count; t.made += calls.count
        turn = t
        guard t.stopped || t.quiet >= 2 || t.made > Realtime.mostCalls else { return nil }
        return refuse(calls, Realtime.notRun)
    }

    /// The newest result of the turn, when it answers `calls` too: the chat model had the person's words, or it is the same question. A fault is
    /// asked again.
    private func known(_ t: Open, _ calls: [Call]) -> String? {
        guard let last = t.calls.last, let output = last.output, !output.hasPrefix("Error:"), (calls + [last]).allSatisfy({ Realtime.plain($0.name) == Realtime.ask }) else { return nil }
        let same = calls.allSatisfy { Realtime.plain($0.arguments) == Realtime.plain(last.arguments) }
        return t.told || same ? output : nil
    }

    /// Every call the server has needs an output, also one that is not run. Then one answer without tools.
    private mutating func refuse(_ calls: [Call], _ why: String) -> [Effect] {
        var out: [Effect] = []
        // One that was only written needs none, and after this no answer follows that could use it.
        for c in calls where turn?.stopped != true || !c.written { out += answer(c, why) }
        if turn?.stopped == false {
            turn?.stopped = true; active = Self.guarded
            return out + create(tools: false)
        }
        // Once stopped, this answer is the last of the turn.
        answerDone = true
        return out + (audioItem == nil || playedAll ? finish() : [])
    }
    /// Stands for the answer the guard asked for, until the server names it.
    private static let guarded = "guard"

    /// Where the app asks for each answer: the tail first, then the answer, once nothing else is made or waits.
    private mutating func ask() -> [Effect] {
        // The answer after the calls' results hears these words too.
        guard !auto, !due, !asking else { return [] }
        // Every end of words goes before the answer is asked for, so that answer is for all of them.
        if own, asked || active != nil { return [] }
        if speaking || listens || revoked { owed = true; return [] }
        // Words that may be the answer's echo are answered only once they are known to be the person's.
        if turn?.items.contains(where: { suspects[$0] != nil }) == true { deferred = true; return [] }
        if active != nil || !cancelled.isEmpty || asked { owed = true; return [] }
        owed = false
        if ripe { return tell() }
        due = true
        return [.tail]
    }

    /// The calls the model wrote into the words of this response, as calls to run. One that it also made, in this response or earlier in the
    /// turn, with the same name and arguments, is not run twice.
    private mutating func written(_ made: [Call]) -> [Call] {
        guard let t = turn else { return [] }
        let all = made + t.calls
        return TextCalls.lift(String(t.said.dropFirst(min(t.from, t.said.count)))).calls.filter { w in !all.contains { Self.same($0, w) } }.map { w in
            writtenCalls += 1
            return Call(id: "call_text_\(writtenCalls)", name: w.name, arguments: w.arguments.encoded, output: nil, written: true)
        }
    }
    private static func same(_ c: Call, _ w: WrittenCall) -> Bool {
        func key(_ s: String) -> String { String(s.lowercased().filter { ($0.isLetter || $0.isNumber) && $0.isASCII }) }
        func flat(_ j: JSON) -> [String: String] {
            Dictionary((j.fields ?? []).map { f in (f.key, f.value.text.map { $0.trimmingCharacters(in: .whitespacesAndNewlines) } ?? f.value.encoded) }, uniquingKeysWith: { a, _ in a })
        }
        guard let args = JSON.parse(c.arguments), args.fields != nil else { return false }
        return key(c.name) == key(w.name) && flat(args) == flat(w.arguments)
    }

    /// A suspect item was found to be the person's, or could not be judged: what waited for it goes on.
    private mutating func resolved() -> [Effect] {
        var out = promote()
        guard !suspectOnly else { return out }
        out += heldSound.map { Effect.play($0) }
        heldSound = []
        said = turn?.shown ?? said
        if deferred, turn.map({ t in !t.items.contains { suspects[$0] != nil } }) ?? true { deferred = false; out += ask() }
        return out
    }
    /// The answer goes back up once the guard is closed and no words it let through wait to be judged.
    private mutating func relax() -> [Effect] {
        guard ducked, !guardOpen, !suspects.values.contains(where: \.over) else { return [] }
        ducked = false
        return [.duck(false)]
    }
    /// Words heard over the answer that are the person's: the answer stops now, as on a tap, and they are answered.
    private mutating func promote() -> [Effect] {
        guard let p = pending, !p.items.contains(where: { suspects[$0] != nil }) else { return [] }
        pending = nil
        guard !p.items.isEmpty else { return [] }
        var out = cut(joins: true) ?? (judging || nudging ? finish() : [])
        if var t = turn {
            for i in p.items { t.heard(i, p.words[i] ?? ""); if p.written.contains(i) { t.written.insert(i) } }
            turn = t
        } else { turn = p }
        heard = turn?.user ?? heard
        out += ask()
        return out
    }

    /// The turn is only words that may be an echo.
    private var suspectOnly: Bool {
        guard let t = turn, !t.items.isEmpty else { return false }
        return t.items.allSatisfy { suspects[$0] != nil }
    }

    /// Input item `id` was the answer heard back. It leaves the conversation, and a turn that was only it is dropped with all it started: its
    /// answer is cancelled and not played, its calls are not run, and nothing is saved.
    private mutating func echoed(_ id: String) -> [Effect] {
        var out: [Effect] = [.send(Realtime.delete(id))]
        if pending?.items.contains(id) == true {
            pending?.items.removeAll { $0 == id }; pending?.words[id] = nil; pending?.written.remove(id)
            if pending?.items.isEmpty == true { pending = nil; return out }
            return out + resolved()
        }
        if cutting?.items.contains(id) == true { cutting?.items.removeAll { $0 == id }; cutting?.words[id] = nil; cutting?.written.remove(id); return out + resolved() }
        guard var t = turn, t.items.contains(id) else { return out }
        t.items.removeAll { $0 == id }; t.words[id] = nil; t.written.remove(id)
        turn = t
        if !t.items.isEmpty { return out + (held != nil && !unheard ? release(held ?? []) : []) + resolved() }
        if let a = active { out.append(.send(.obj(("type", .string("response.cancel"))))); dropped.insert(a); active = nil }
        for c in held ?? [] {
            out.append(.send(.obj(("type", .string("conversation.item.create")), ("item", .obj(("type", .string("function_call_output")), ("call_id", .string(c.id)), ("output", .string(Realtime.echoed)))))))
        }
        if !heldSound.isEmpty || audioItem != nil && !playedAll { out.append(.stop) }
        held = nil; heldSound = []; deferred = false; owed = false
        turn = nil; resetAnswer()
        return out
    }

    /// Stops the answer that plays or is made, and keeps what was heard of it. Nil when there was none. `joins`: the person goes on speaking, so a
    /// turn of whose answer they heard no word stays open for the new ones.
    private mutating func cut(joins: Bool = false) -> [Effect]? {
        // The answer was heard whole, and only the call that nobody hears is made.
        if let a = active, a == silent, audioItem == nil || playedAll, !asking {
            insist = own; cancelled.insert(a); active = nil; silent = nil
            return [.send(Realtime.cancel)] + finish()
        }
        guard let t = turn, t.responded, !asking, answering else { return nil }
        var out: [Effect] = [.stop]
        if ducked { ducked = false; out.append(.duck(false)) }
        if active == Self.guarded { revoke() }
        if let i = audioItem, shortens { shortening = own; out.append(.send(.obj(("type", .string("conversation.item.truncate")), ("item_id", .string(i)), ("content_index", .int(0)), ("audio_end_ms", .int(played))))) }
        // Where nothing is made now, no end of it comes to save the turn at.
        let idle = own && active == nil
        if let a = active { missed = false; out.append(.send(Realtime.cancel)); insist = own; cancelled.insert(a); active = nil }
        var cut = t
        let (played, received) = (played, received * 1000 / (config.rate * 2))
        cut.cut = true; cut.said = t.heardOf { Realtime.kept($0, played: played, received: received) }
        // Where the server writes no words of its own, only the time says whether something was heard.
        if joins, t.made == 0, !t.nudged, cut.said.isEmpty, audioItem == nil || played == 0 || !t.shown.isBlank {
            if judging { lastSaid = t.before ?? ""; turn?.before = nil }
            turn?.said = ""; turn?.from = 0; turn?.responded = false
            resetAnswer(); unsent = false
            return out
        }
        let done = answerDone
        turn = nil; resetAnswer()
        if done || idle { out += saved(cut) } else { cutting = cut }
        return out
    }

    /// The session ends. A turn that is still answered is kept with the words the person heard, and one cut by speaking over it as it was.
    mutating func close() -> [Effect] {
        var out: [Effect] = []
        if let c = cutting { cutting = nil; out += saved(c) }
        guard var t = turn, t.responded || !t.calls.isEmpty else { turn = nil; return out }
        // Only the call that nobody hears is made: what was said was heard whole.
        let calling = nudging || silent != nil
        if !answerDone && !calling || audioItem != nil && !playedAll {
            t.cut = true
            let (played, received) = (played, received * 1000 / (config.rate * 2))
            if audioItem != nil { t.said = t.heardOf { Realtime.kept($0, played: played, received: received) } }
        }
        turn = nil; resetAnswer()
        return out + saved(t)
    }

    /// Saves the turn that was answered, once its answer is made and heard.
    private mutating func finish() -> [Effect] {
        guard var t = turn else { return [] }
        turn = nil; resetAnswer()
        let words = missing(&t)
        return saved(t, words)
    }
    /// What the app says itself: the result that is known, or that there was no answer. A turn that ended without a word left the person waiting for
    /// good. An answer with sound and no transcript has words, and what was called off, or the person who speaks now, needs none.
    private mutating func missing(_ t: inout Open) -> [Effect] {
        guard t.responded || !t.calls.isEmpty, !t.cut, !t.off, !speaking, !listens, kept.isEmpty, t.shown.isBlank, !t.sounds || !t.said.isBlank else { return [] }
        let words = t.calls.last { Realtime.plain($0.name) == Realtime.ask && $0.output?.hasPrefix("Error:") == false }?.output ?? Realtime.lost
        t.said = words; t.from = 0; t.app = true; sayingOwn = true
        return [.say(words)]
    }
    private mutating func resetAnswer() { audioItem = nil; received = 0; played = 0; playedAll = false; answerDone = false; rounds = 0; asking = false; judging = false }
    private mutating func saved(_ t: Open, _ words: [Effect] = []) -> [Effect] {
        for i in t.items { savedItems[i] = t }
        let answer = t.shown.trimmingCharacters(in: .whitespacesAndNewlines)
        lastSaid = answer
        let up: [Effect] = ducked ? [.duck(false)] : []
        ducked = false
        return up + words + [.turn(Turn(user: t.user ?? Realtime.spoken, assistant: answer, calls: t.calls, cut: t.cut, key: t.items.first ?? "", app: t.app))] + (auto ? [.tail] : [])
    }
}
