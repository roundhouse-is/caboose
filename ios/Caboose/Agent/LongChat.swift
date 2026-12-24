import Foundation

/// The summary that stands for the older part of a long chat, see docs/architecture/context-engine.md. The rules are those of the Android app.
nonisolated enum Summary {
    private static let line = "\n\nKept as it was:\n", files = "Files attached to this chat (read them with \(DocRead.name)): ", documents = "Documents of this chat (read them with \(DocRead.name)): "
    private static let most = 12
    /// Characters of one message that the summary is made from.
    private static let each = 1_200

    /// The system message as it is sent. It depends only on what is stored, so it stays the same bytes until the summary changes.
    static func system(_ written: String, _ summary: String) -> String { summary.isEmpty ? written : "\(written)\n\nEarlier in this chat:\n\(summary)" }

    /// `text` by a model, and the names that must not be put into other words. They stand below a fixed line and are written anew each time.
    static func join(_ text: String, files: [String], documents: [String]) -> String {
        func names(_ head: String, _ l: [String]) -> String? { l.isEmpty ? nil : head + l.reduce(into: [String]()) { if !$0.contains($1) { $0.append($1) } }.suffix(most).joined(separator: ", ") }
        let body = text.replacingOccurrences(of: line.trimmingCharacters(in: .newlines), with: "").trimmingCharacters(in: .whitespacesAndNewlines)
        let kept = [names(Self.files, files), names(Self.documents, documents)].compactMap(\.self)
        return kept.isEmpty ? body : body + line + kept.joined(separator: "\n")
    }
    /// Only what a model wrote, which is all that the next summary is made from.
    static func text(_ summary: String) -> String { summary.range(of: line, options: .backwards).map { String(summary[..<$0.lowerBound]) } ?? summary }

    static func said(_ t: Turn) -> String {
        if t.drawn { return "Assistant: [drew a picture] \(t.text.prefix(each))" }
        let said = t.role == .user ? LiveText.shown(t.text) : t.text
        return (t.role == .user ? "User: " : t.another.map { "Assistant, another model (\($0)): " } ?? "Assistant: ") + (t.photo != nil ? "[with a photo] " : "") + said.prefix(each)
    }
    /// Approvals are named so that the summary leaves them out: they are settings and not a part of the chat.
    static func request(_ words: Int, soFar: String, _ new: String) -> String {
        "Update the running summary of this conversation in at most \(words) words. Keep facts, decisions, names, numbers, open tasks and the user's preferences. "
            + "Write a day as its date, never as today or tomorrow. Leave out which tools the user allowed or refused. No preamble.\n\n" + (soFar.isBlank ? "" : "Summary so far:\n\(soFar)\n\n") + "New messages:\n\(new)"
    }
    /// `lines` in pieces of about `tokens` each, so that a long chat also fits a model with a small window. One piece when nobody knows its window.
    static func portions(_ lines: [String], _ tokens: Int) -> [String] {
        guard tokens > 0 else { return [lines.joined(separator: "\n")] }
        var out: [[String]] = [], left = 0
        for l in lines {
            let n = Budget.tokens(l)
            if out.isEmpty || n > left { out.append([l]); left = tokens - n } else { out[out.count - 1].append(l); left -= n }
        }
        return out.map { $0.joined(separator: "\n") }
    }
}

/// What a model showed about itself on one server. Kept for a week, without a word of a chat.
nonisolated struct Learned: Codable, Equatable {
    /// How much it can read at once, after a chat that was too long for it.
    private var window = 0, windowUntil = Date.distantPast
    private var reads: [ReadSpeed.Seen] = [], readsUntil = Date.distantPast
    /// What its chat template adds to a request with tools, see `ToolRoom`. Optional, so that notes from before it still decode.
    private var over: Int?, overUntil: Date?
    private static let week = 7 * 86_400.0, least = 2_048

    /// The limit that the error named, else three quarters of what was sent, and never more than was known.
    mutating func refused(named: Int?, sent: Int, known: Int, now: Date = .now) {
        let w = max(named ?? sent * 3 / 4, Self.least)
        window = known > 0 ? min(w, known) : w; windowUntil = now + Self.week
    }
    mutating func read(_ s: ReadSpeed.Seen, now: Date = .now) { reads = (reads(now) + [s]).suffix(ReadSpeed.keeps); readsUntil = now + Self.week }

    /// 0 when nobody knows. The window of a loaded model is what it got, so an older refusal says nothing: somebody may have given it more room since.
    func window(_ m: ServerModel?, now: Date = .now) -> Int {
        let said = m?.window ?? 0, own = now > windowUntil ? 0 : window
        return m?.loaded == true && said > 0 ? said : said > 0 && own > 0 ? min(said, own) : max(said, own)
    }
    func reads(_ now: Date = .now) -> [ReadSpeed.Seen] { now > readsUntil ? [] : reads }
    /// Nil while no answer of this model was counted.
    func overhead(_ now: Date = .now) -> Int? { overUntil.map { now > $0 } == false ? over : nil }
    mutating func counted(real: Int, est: Int, now: Date = .now) { over = ToolRoom.learn(overhead(now), real: real, est: est); overUntil = now + Self.week }
}

/// How long a model takes to read a chat that its server has no longer in its cache. Nothing else says it: not the name of the model, its
/// window or the kind of server. It decides only when a chat is summed up.
nonisolated enum ReadSpeed {
    /// One request: the milliseconds to the first word, with `tokens` to read. `told`: the server said how much it had in its cache, so `tokens`
    /// is what it really read.
    struct Seen: Codable, Equatable {
        var tokens: Int, ms: Int, told: Bool
        /// What is read in the longest wait that is all right now and then, a minute.
        fileprivate var inTime: Int { tokens * 60_000 / max(ms, 1) }
    }
    static let keeps = 4
    /// Below this many milliseconds nobody is bothered. Fewer tokens are mostly the way there and back.
    private static let slow = 20_000, least = 4_000, enough = 2

    /// Where a chat is summed up, `usual` when nothing is known. `most` is all that the window allows, `least` holds however slow the reading is.
    static func point(_ seen: [Seen], usual: Int, least: Int, most: Int) -> Int {
        // A queue, a model that has to be loaded or long thinking make one answer late. Nothing makes it early, so the quickest counts.
        guard seen.count >= enough, let quickest = seen.map(\.inTime).max() else { return usual }
        if quickest < usual { return seen.allSatisfy { $0.ms >= slow } ? max(quickest, min(least, usual)) : usual }
        // Without a word about the cache a quick answer may have come out of it.
        let told = seen.filter(\.told).map(\.inTime)
        return max(usual, min(most, told.count >= enough ? told.max()! : usual))
    }
    static func seen(_ u: Usage, ms: Int) -> Seen? { u.prompt - u.cached >= least && ms > 0 ? Seen(tokens: u.prompt - u.cached, ms: ms, told: u.told) : nil }

    /// `backend`, with a look at how long each request was read.
    struct Timed: ChatBackend {
        let backend: ChatBackend, note: @MainActor (Seen) -> Void
        func chat(_ request: ChatRequest) -> AsyncThrowingStream<ChatEvent, Error> {
            AsyncThrowingStream { out in
                let task = Task {
                    let start = ContinuousClock.now
                    var first: Int?, usage: Usage?
                    do {
                        for try await e in backend.chat(request) {
                            // Some servers say it twice, and only once with the part from the cache.
                            if case .usage(let u) = e { if usage?.told != true { usage = u } } else if first == nil { if case .done = e {} else { first = Int((ContinuousClock.now - start) / .milliseconds(1)) } }
                            out.yield(e)
                        }
                        if let usage, let first, let s = ReadSpeed.seen(usage, ms: first) { await note(s) }
                        out.finish()
                    } catch { out.finish(throwing: error) }
                }
                out.onTermination = { _ in task.cancel() }
            }
        }
    }
}
