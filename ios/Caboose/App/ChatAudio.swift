import Foundation

/// `read_out`, `clip_make` and **Keep as audio**: the app fetches the words itself, speaks them into a file that grows part by part and
/// keeps that as a card in the chat. See docs/design/read-to-me.md.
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
        Task { await remake(e) { _ = try await self.make(e, answer.text, server: false, plays: true) } }
    }
    /// **Make it again**: the words are read from the source again, because a page can have changed.
    func remakeAudio(_ e: Entry) {
        guard let n = e.audio else { return }
        Task {
            await remake(e) {
                if n.clip { _ = try await self.make(e, n.words, server: true, plays: false); return }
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
            let p = try await app.page(url)
            guard !p.text.isBlank else { throw ToolFault("the page has no words to read. It may need a sign-in or be drawn by a script.") }
            return (ReadOut.title(p.title, or: URL(string: p.url)?.host() ?? url), p.text, nil)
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
