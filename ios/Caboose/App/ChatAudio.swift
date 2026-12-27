import Foundation

/// `read_out`, `clip_make` and **Keep as audio**: the app fetches the words itself, speaks them into a file that grows part by part and
/// keeps that as a card in the chat. See docs/design/read-to-me.md.
/// One picture of a page whose look may already be done when the voice reaches it.
@MainActor private final class PageGate {
    let picture: Web.Picture
    var look: PictureLook?
    var done = false
    var task: Task<PictureLook?, Never>?
    init(_ picture: Web.Picture) { self.picture = picture }
}

@MainActor private struct PageWords {
    var title: String, text: String, cardLine: String
    var chunks: [() async -> String]
}

extension ChatModel {
    func audio(_ a: AudioAsk) async throws -> String {
        switch a {
        case .clip(let text):
            try Clip.check(text)
            guard app.caps.speak else { throw Clip.noModel }
            let e = put(audio: AudioNote(title: ReadOut.title(text, or: "Clip"), words: text))
            return Clip.made(whole: try await make(e, text, server: true, plays: false).whole)
        case .read(let source):
            guard let s = ReadSource.of(source) else { throw ReadOut.unnamed }
            guard !app.speakers.isEmpty else { throw ReadOut.noVoice }
            if case .web(let url) = s {
                let plan = try await pagePlan(url)
                guard !Speakable.of(plan.text).isBlank || !plan.chunks.isEmpty else { throw ReadOut.nothing(in: plan.title) }
                let e = put(audio: AudioNote(title: plan.title, source: source, pictures: plan.cardLine.isEmpty ? nil : plan.cardLine))
                _ = try await makePage(e, plan, plays: true)
                return ReadOut.playing(plan.title, chars: plan.text.utf16.count)
            }
            let w = try await words(of: s)
            guard !Speakable.of(w.text).isBlank else { throw ReadOut.nothing(in: w.title) }
            let e = put(audio: AudioNote(title: w.title, source: source, answer: w.answer))
            _ = try await make(e, w.text, server: false, plays: true)
            return ReadOut.playing(w.title, chars: w.text.utf16.count)
        }
    }

    /// **Keep as audio** in the menu of an answer.
    func keepAudio(_ answer: Entry) {
        let e = put(audio: AudioNote(title: ReadOut.title(ofAnswer: answer.text), source: ReadSource.answerWord, answer: answer.id))
        Task { await remake(e) { _ = try await self.make(e, CardsAside.with(answer.text, CardsAside.aloud(answer.steps, answer.text, locked: self.app.lock.isShut)), server: false, plays: true) } }
    }
    /// **Make it again**: the words are read from the source again, because a page can have changed.
    func remakeAudio(_ e: Entry) {
        guard let n = e.audio else { return }
        Task {
            await remake(e) {
                if n.clip { _ = try await self.make(e, n.words, server: true, plays: false); return }
                if case .web(let url) = ReadSource.of(n.source) ?? .answer {
                    let plan = try await self.pagePlan(url)
                    if var now = e.audio { now.pictures = plan.cardLine.isEmpty ? nil : plan.cardLine; e.audio = now }
                    _ = try await self.makePage(e, plan, plays: true); return
                }
                let w = try await self.words(of: ReadSource.of(n.source) ?? .answer, answer: n.answer)
                _ = try await self.make(e, w.text, server: false, plays: true)
            }
        }
    }
    private func remake(_ e: Entry, _ work: () async throws -> Void) async {
        do { try await work() } catch is CancellationError {} catch {
            hint = error.told(ReadOut.failed)
            if var n = e.audio, n.file.isEmpty || !AudioDesk.stored(n, store) { n.failed = true; e.audio = n; try? store.context.save() }
        }
    }

    /// The words of a source and their title. The newest answer is the one before this turn, unless `answer` names one.
    private func words(of s: ReadSource, answer: UUID? = nil) async throws -> (title: String, text: String, answer: UUID?) {
        switch s {
        case .web(let url):
            let plan = try await pagePlan(url)
            guard !Speakable.of(plan.text).isBlank || !plan.chunks.isEmpty else { throw ToolFault("the page has no words to read. It may need a sign-in or be drawn by a script.") }
            return (plan.title, plan.text, nil)
        case .file(let name):
            guard let chat else { throw ToolFault("No file is attached to this chat.") }
            let all = DocRead.sources(chat), w = try DocRead.whole(all, name)
            return (ReadOut.title(all.first { $0.name.lowercased() == name.lowercased() }?.name ?? name, or: name), w.text, nil)
        case .answer:
            let e = answer.flatMap { id in entries.first { $0.id == id } } ?? entries.last { $0.role == .assistant && $0.kind == .text && !$0.text.isBlank }
            guard let e, !e.text.isBlank else { throw ReadOut.noAnswer }
            return (ReadOut.title(ofAnswer: e.text), e.text, e.id)
        }
    }

    /// The words of a page and the pictures that begin to be looked at ahead of the voice.
    private func pagePlan(_ url: String) async throws -> PageWords {
        let p: Web.Page
        do { p = try await app.page(url) } catch let e as PageUnread { throw ReadPageFault(url: url, status: 0, detail: e.why) } catch let e as PageAnswered { throw ReadPageFault(url: url, status: e.status, detail: e.errorDescription ?? "") }
        let title = ReadOut.title(p.title, or: URL(string: p.url)?.host() ?? url)
        let full = ((p.title.isEmpty ? "" : "# \(p.title)\n\n") + (p.doubt ? "\(PageReading.doubtSpoken)\n\n" : p.paid ? "\(PageReading.paidSpoken)\n\n" : "") + p.text).trimmingCharacters(in: .whitespacesAndNewlines)
        guard !p.pictures.isEmpty else { return PageWords(title: title, text: full, cardLine: "", chunks: [{ full }]) }
        let host = PageReading.host
        let caps = host?.caps() ?? Caps()
        let avail = PageReading.visionAvail(caps)
        let picks = PageReading.chosen(p.pictures, p.text, nil)
        var gates: [String: PageGate] = [:]
        var launched: [PageGate] = []
        if !picks.isEmpty, avail != .no, let host {
            let model = host.looker()
            var tasks: [Task<PictureLook?, Never>] = []
            for (i, pic) in picks.prefix(PagePictures.limit).enumerated() {
                let g = PageGate(pic); gates[pic.address] = g
                let prior = i >= PagePictures.atOnce ? tasks[i - PagePictures.atOnce] : nil
                let t = Task { @MainActor in
                    if let prior { _ = await prior.value }
                    let look = await PageReading.lookOne(host, p, pic, model)
                    g.look = look; g.done = true
                    return look
                }
                g.task = t; tasks.append(t); launched.append(g)
            }
        }
        let line: String
        if avail == .no { line = PageReading.cardLine([], p.pictures.count, .no, 0) }
        else if !launched.isEmpty { line = "\(launched.count) \(launched.count == 1 ? "picture" : "pictures") described by your server" }
        else { line = "" }
        let byAddress = Dictionary(uniqueKeysWithValues: p.pictures.map { ($0.address, $0) })
        var chunks: [() async -> String] = []
        var words: [String] = []
        func flush() {
            let t = words.joined(separator: "\n").trimmingCharacters(in: .whitespacesAndNewlines)
            words = []
            if !t.isEmpty { chunks.append({ t }) }
        }
        let md = try! NSRegularExpression(pattern: #"^\s*!\[[^\]]*\]\(([^\s)]+)\)\s*$"#)
        for line in full.components(separatedBy: "\n") {
            let ns = line as NSString
            if let m = md.firstMatch(in: line, range: NSRange(location: 0, length: ns.length)) {
                let addr = ns.substring(with: m.range(at: 1))
                guard let pic = byAddress[addr] else { words.append(line); continue }
                flush()
                if let gate = gates[addr] {
                    chunks.append({ @MainActor in
                        let look: PictureLook? = gate.done ? gate.look : nil
                        return PagePictures.speech(gate.picture, look)
                    })
                } else {
                    chunks.append({ PagePictures.speech(pic, nil) })
                }
            } else { words.append(line) }
        }
        flush()
        return PageWords(title: title, text: full, cardLine: line, chunks: chunks)
    }

    private func makePage(_ e: Entry, _ plan: PageWords, plays: Bool) async throws -> (seconds: Double, whole: Bool) {
        let own = app.phone.own, language = PhoneVoices.language(of: String(Speakable.of(plan.text).prefix(4_000)), question: "", own: own)
        let voice = app.voice
        let numbers = LocalNumbers.of(language, own: own)
        let maker = app.voiceMaker({ _ in language }) {}
        do { return try await app.audio.makeChunks(e, store, chunks: plan.chunks, numbers: numbers, maker: maker, plays: plays, speed: app.settings.speed) }
        catch is CancellationError { throw CancellationError() }
        catch { throw ToolFault(Speech.why(error, voice: voice)) }
    }

    /// Speaks `text` into the file of `e`. A clip is spoken by the server only, in larger parts, since nobody waits for its first one.
    private func make(_ e: Entry, _ text: String, server: Bool, plays: Bool) async throws -> (seconds: Double, whole: Bool) {
        let own = app.phone.own, language = PhoneVoices.language(of: String(Speakable.of(text).prefix(4_000)), question: "", own: own)
        let words = Speakable.of(text, LocalNumbers.of(language, own: own))
        let parts = server ? Speech.parts(words, max: Speech.part, first: Speech.part) : Speech.parts(words)
        guard !parts.isEmpty else { throw Speech.nothing }
        let voice = app.voice
        let maker = server ? SpeechMaker(voice: voice) { [app] in try await app.speak($0, voice: voice) } : app.voiceMaker({ _ in language }) {}
        do { return try await app.audio.make(e, store, parts: parts, maker: maker, plays: plays, speed: app.settings.speed) }
        catch is CancellationError { throw CancellationError() }
        catch { throw ToolFault(Speech.why(error, voice: voice)) }
    }
}
