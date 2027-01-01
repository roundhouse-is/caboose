import Foundation

/// Makes the sound that is kept in chats, part by part into one growing file, and plays it. One for the whole app, so that it goes on when
/// the chat is left and in the background.
@Observable final class AudioDesk {
    let player = AudioPlayer()
    /// The entries whose file is being made, with how many seconds are there.
    private(set) var making: [UUID: Double] = [:]
    @ObservationIgnored private var work: [UUID: Task<Void, Never>] = [:]

    /// Where the files of a chat in `store` are.
    static func folder(_ store: Store) -> URL { store.temporary ? store.media.appending(path: "audio") : AudioFiles.saved }
    static func url(_ n: AudioNote, _ store: Store) -> URL? { n.file.isEmpty ? nil : folder(store).appending(path: n.file) }
    /// The name a copy goes out under: its title, made safe for any file system, else "Caboose audio", as on Android.
    static func shareName(_ n: AudioNote, _ file: URL) -> String { DocExport.fileName(n.title, or: "Caboose audio") + "." + file.pathExtension }
    /// The file is there to play.
    static func stored(_ n: AudioNote, _ store: Store) -> Bool { url(n, store).map { FileManager.default.fileExists(atPath: $0.path) } ?? false }

    /// Makes the sound of `parts` into a new file for `e`. With `plays` it plays from the first part and returns once that is made, else it
    /// returns when all is made. It returns the seconds there are then, and whether all parts were said. It throws when nothing could be.
    func make(_ e: Entry, _ store: Store, parts: [String], maker: SpeechMaker<Sound>, plays: Bool, speed: Double) async throws -> (seconds: Double, whole: Bool) {
        guard !store.discarded else { throw CancellationError() }
        guard var note = e.audio else { throw Speech.nothing }
        guard !parts.isEmpty else { throw Speech.nothing }
        stop(e.id)
        if let old = Self.url(note, store) { try? FileManager.default.removeItem(at: old) }
        note.file = "read_\(UUID().uuidString.lowercased()).wav"; note.seconds = 0; note.failed = false
        e.audio = note
        let wave = try GrowingWave(Self.url(note, store)!)
        let id = e.id, file = note.file, small = Self.folder(store).appending(path: (file as NSString).deletingPathExtension + ".m4a")
        making[id] = 0
        let (news, tell) = AsyncStream<Result<(Double, Bool), Error>>.makeStream()
        func save(_ seconds: Double, failed: Bool = false) {
            guard !store.discarded, var n = e.audio, n.file == file else { return }
            n.seconds = seconds; n.failed = failed; e.audio = n
            try? store.context.save()
        }
        work[id] = Task { [weak self] in
            var told = false, whole = false
            defer {
                self?.making[id] = nil; self?.work[id] = nil
                if !store.temporary { AudioFiles.trim(keep: [file, small.lastPathComponent]) }
                self?.player.grew(id)
            }
            do {
                for p in parts {
                    for s in try await maker.make(p) { try wave.add(s) }
                    try Task.checkCancellation()
                    guard wave.bytes > 0 else { continue }
                    self?.making[id] = wave.seconds; save(wave.seconds)
                    if plays, !told {
                        told = true
                        self?.play(e, store, speed: speed)
                        tell.yield(.success((wave.seconds, true)))
                    }
                    self?.player.grew(id)
                }
                try maker.check()
                whole = maker.whole
            } catch {
                // A card that was deleted is not touched again.
                if !Task.isCancelled, wave.bytes == 0 { save(0, failed: true) }
                if !told, wave.bytes == 0 { told = true; tell.yield(.failure(error)) }
            }
            if !told { tell.yield(wave.bytes > 0 ? .success((wave.seconds, whole)) : .failure(Speech.nothing)) }
            tell.finish()
            // What is kept is AAC, a tenth of the size. A player goes on in the WAV that it has open, and opens the m4a for the rest.
            guard wave.bytes > 0, !Task.isCancelled, !store.discarded else { return }
            do {
                try await AudioFiles.compress(wave.url, to: small)
                guard !Task.isCancelled, !store.discarded, var n = e.audio, n.file == file else { throw CancellationError() }
                n.file = small.lastPathComponent; e.audio = n
                try? store.context.save()
                self?.player.moved(id, to: small)
                try? FileManager.default.removeItem(at: wave.url)
            } catch { try? FileManager.default.removeItem(at: small) }
        }
        let first: Result<(Double, Bool), Error>? = await withTaskCancellationHandler {
            for await r in news { return r }
            return nil
        } onCancel: { Task { @MainActor in self.stop(id) } }
        guard let first else { throw CancellationError() }
        return try first.get()
    }


    /// Makes the sound of chunks that are resolved as the voice reaches them, so a picture look can run ahead of its place.
    func makeChunks(_ e: Entry, _ store: Store, chunks: [() async -> String], numbers: (any NumberWords)?, maker: SpeechMaker<Sound>, plays: Bool, speed: Double) async throws -> (seconds: Double, whole: Bool) {
        guard !store.discarded else { throw CancellationError() }
        guard var note = e.audio else { throw Speech.nothing }
        stop(e.id)
        if let old = Self.url(note, store) { try? FileManager.default.removeItem(at: old) }
        note.file = "read_\(UUID().uuidString.lowercased()).wav"; note.seconds = 0; note.failed = false
        e.audio = note
        let wave = try GrowingWave(Self.url(note, store)!)
        let id = e.id, file = note.file, small = Self.folder(store).appending(path: (file as NSString).deletingPathExtension + ".m4a")
        making[id] = 0
        let (news, tell) = AsyncStream<Result<(Double, Bool), Error>>.makeStream()
        func save(_ seconds: Double, failed: Bool = false) {
            guard !store.discarded, var n = e.audio, n.file == file else { return }
            n.seconds = seconds; n.failed = failed; e.audio = n
            try? store.context.save()
        }
        work[id] = Task { [weak self] in
            var told = false, whole = false, first = true, made = false
            defer {
                self?.making[id] = nil; self?.work[id] = nil
                if !store.temporary { AudioFiles.trim(keep: [file, small.lastPathComponent]) }
                self?.player.grew(id)
            }
            do {
                for chunk in chunks {
                    let spoken = Speakable.of(await chunk(), numbers)
                    if spoken.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty { continue }
                    made = true
                    let parts = Speech.parts(spoken, first: first ? min(Speech.first, Speech.part) : nil)
                    first = false
                    for p in parts {
                        for s in try await maker.make(p) { try wave.add(s) }
                        try Task.checkCancellation()
                        guard wave.bytes > 0 else { continue }
                        self?.making[id] = wave.seconds; save(wave.seconds)
                        if plays, !told {
                            told = true
                            self?.play(e, store, speed: speed)
                            tell.yield(.success((wave.seconds, true)))
                        }
                        self?.player.grew(id)
                    }
                }
                if !made { throw Speech.nothing }
                try maker.check()
                whole = maker.whole
            } catch {
                if !Task.isCancelled, wave.bytes == 0 { save(0, failed: true) }
                if !told, wave.bytes == 0 { told = true; tell.yield(.failure(error)) }
            }
            if !told { tell.yield(wave.bytes > 0 ? .success((wave.seconds, whole)) : .failure(Speech.nothing)) }
            tell.finish()
            guard wave.bytes > 0, !Task.isCancelled, !store.discarded else { return }
            do {
                try await AudioFiles.compress(wave.url, to: small)
                guard !Task.isCancelled, !store.discarded, var n = e.audio, n.file == file else { throw CancellationError() }
                n.file = small.lastPathComponent; e.audio = n
                try? store.context.save()
                self?.player.moved(id, to: small)
                try? FileManager.default.removeItem(at: wave.url)
            } catch { try? FileManager.default.removeItem(at: small) }
        }
        let first: Result<(Double, Bool), Error>? = await withTaskCancellationHandler {
            for await r in news { return r }
            return nil
        } onCancel: { Task { @MainActor in self.stop(id) } }
        guard let first else { throw CancellationError() }
        return try first.get()
    }

    /// The speed of Read aloud until somebody picks another on a card.
    @ObservationIgnored private var sped = false
    /// What the Lock Screen calls a sound of a chat, see `AppModel.playing`.
    @ObservationIgnored var title: (String, UUID?) -> String = { t, _ in t }
    /// Ends a sound of a chat when the lock shuts over that chat, see `AppModel.hush`.
    @ObservationIgnored var hush: (UUID?, @escaping () -> Void) -> Task<Void, Never>? = { _, _ in nil }
    @ObservationIgnored private var hushed: Task<Void, Never>?
    func faster(_ s: Double) { sped = true; player.faster(s) }

    func play(_ e: Entry, _ store: Store, speed: Double, from: Double? = nil) {
        guard let n = e.audio, let url = Self.url(n, store) else { return }
        let id = e.id
        if !sped { player.faster(speed) }
        player.play(id, url, title: title(n.title, e.chat?.id), from: from) { [weak self] in
            if let s = self?.making[id] { return (s, true) }
            return (e.audio?.seconds ?? 0, false)
        }
        hushed?.cancel()
        hushed = hush(e.chat?.id) { [weak self] in if self?.player.entry == id { self?.player.stop() } }
    }
    func pause() { if player.playing { player.pause() } }
    /// Ends the making of `id`, and its playing.
    func stop(_ id: UUID) {
        work[id]?.cancel(); work[id] = nil; making[id] = nil
        if player.entry == id { player.stop() }
    }
    /// The entries are deleted.
    func drop(_ entries: some Sequence<Entry>) { for e in entries where e.kind == .audio { stop(e.id) } }
}

extension Entry {
    var audio: AudioNote? {
        get { kind == .audio ? AudioNote(text) : nil }
        set { if let newValue { text = newValue.text } }
    }
}
