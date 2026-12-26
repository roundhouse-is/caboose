import CryptoKit
import Foundation
import SwiftData
import UIKit

/// Finds past chats, documents, files and memories by what they are about, where the server of the chats lists an embedding model. Each question
/// with its answers, and the start of each other text, becomes a row of numbers, and a search compares them in memory. Without such a model
/// there are no rows, and words alone decide. The rules are those of the Android app.
nonisolated enum Meanings {
    /// Characters of one text. Many home servers take no more than 512 tokens of it at once.
    static let text = 1_200
    private static let batch = 16
    /// Requests of one run. The rest waits for the next one.
    private static let requests = 10

    static func mark(_ text: String) -> String { SHA256.hash(data: Data(text.utf8)).map { String(format: "%02x", $0) }.joined() }

    /// Every text that should have a row, the first ones first. Beside the screen, with a context of its own.
    @concurrent static func texts(in container: ModelContainer, about: Bool = true) async -> [(about: Subject, words: String)] {
        let c = ModelContext(container)
        func all<T: PersistentModel>(_ p: Predicate<T>? = nil) -> [T] { (try? c.fetch(FetchDescriptor(predicate: p))) ?? [] }
        func start(_ name: String, _ words: String) -> String { String("\(name)\n\(words.prefix(text * 4).trimmingCharacters(in: .whitespacesAndNewlines))".prefix(text)) }
        let memories = (about ? all(#Predicate { !$0.never && !$0.found }) as [Memory] : []).map { (Subject(kind: .memory, id: $0.id), String($0.text.prefix(text))) }
        let papers = (all() as [Document]).filter { $0.chat != nil }.map { d in (Subject(kind: .document, id: d.id, chat: d.chat?.id), start(d.name, d.kind.words(d.newest?.text ?? ""))) }
        // A scan that nobody has read has no words.
        let files = (all(#Predicate { !$0.gone }) as [Attached]).filter { $0.entry != nil }.map { f in
            (Subject(kind: .file, id: f.id, chat: f.entry?.chat?.id), start(f.name, f.text?.parts.lazy.filter { !$0.isBlank }.prefix(20).joined(separator: "\n") ?? "")) }
        return memories + papers + files + PastChats.texts(c)
    }

    /// What a run leaves to do.
    enum Left { case nothing, more, later }

    /// Brings the rows in line with `texts`. What is gone or has changed goes, and some of what is missing is made.
    @MainActor static func pass(_ store: Store, _ texts: [(about: Subject, words: String)], _ models: [String], ask: (String, [String]) async -> Embedded) async -> Left {
        let want = Dictionary(texts.map { ($0.about.key, mark($0.words)) }) { a, _ in a }
        var light = FetchDescriptor<Meaning>(); light.propertiesToFetch = [\.key, \.model, \.mark]
        let rows = (try? store.context.fetch(light)) ?? []
        // A model that is still listed keeps the work, because numbers of two models cannot be compared.
        let kept = rows.first { models.contains($0.model) }?.model
        var good = Set<String>()
        for r in rows { if r.model == kept || models.isEmpty, want[r.key] == r.mark, good.insert(r.key).inserted {} else { store.context.delete(r) } }
        if store.context.hasChanges { store.saveMeanings() }
        let due = texts.filter { !good.contains($0.about.key) }
        if due.isEmpty || models.isEmpty { return .nothing }
        var untried = kept.map { [$0] } ?? models, works = kept != nil
        for at in stride(from: 0, to: min(due.count, batch * requests), by: batch) {
            let some = due[at..<min(at + batch, due.count)]
            asking: while true {
                let said = await ask(untried[0], some.map(\.words))
                if Task.isCancelled { return .later }
                switch said {
                case .of(let vectors):
                    works = true
                    for (t, v) in zip(some, vectors) { store.put(t.about, model: untried[0], mark: want[t.about.key] ?? "", vector: Vector.data(v)) }
                    store.saveMeanings()
                case .busy: return .later
                case .refused where !works:
                    untried.removeFirst()
                    if untried.isEmpty { return .nothing }
                    continue asking
                case .refused: break
                }
                break asking
            }
        }
        return due.count > batch * requests ? .more : .nothing
    }

    /// A question as numbers, and the model that made them and the rows.
    struct Asked: Sendable { let model: String, vector: [Float] }

    /// Rates texts against the question, by the id of their first message. A row whose text has changed does not count.
    static func rate(_ q: Asked, _ c: ModelContext) -> PastChats.Rate {
        let model = q.model, talk = Subject.Kind.talk.rawValue
        let rows = (try? c.fetch(FetchDescriptor<Meaning>(predicate: #Predicate { $0.model == model && $0.kindName == talk }))) ?? []
        let by = Dictionary(rows.map { ($0.owner, ($0.mark, Vector.alike(q.vector, Vector.of($0.vector)))) }) { a, _ in a }
        return { texts in texts.reduce(into: [:]) { out, t in if let (m, near) = by[t.key], let near, m == mark(t.value) { out[t.key] = near } } }
    }

    /// What is kept, the nearest first.
    struct Near: Equatable, Sendable { var chats: [UUID] = [], files: [UUID] = [], memories: [UUID] = [] }
    @concurrent static func near(_ q: Asked, in container: ModelContainer) async -> Near {
        let model = q.model
        let rows = (try? ModelContext(container).fetch(FetchDescriptor<Meaning>(predicate: #Predicate { $0.model == model }))) ?? []
        return rank(q.vector, rows.compactMap { r in Subject.Kind(rawValue: r.kindName).map { (Subject(kind: $0, id: r.owner, chat: r.chat), Vector.of(r.vector)) } })
    }
    /// A few words say little, and then a short text is near to all of them. So what all rows have in common is taken out first, and each kind
    /// has an order of its own.
    static func rank(_ q: [Float], _ rows: [(about: Subject, vector: [Float])]) -> Near {
        let l = rows.filter { $0.vector.count == q.count }
        var mean = [Float](repeating: 0, count: q.count)
        for r in l { for i in mean.indices { mean[i] += r.vector[i] / Float(l.count) } }
        func near(_ v: [Float]) -> Double {
            var sum = 0.0, a = 0.0, b = 0.0
            for i in v.indices { let x = Double(q[i] - mean[i]), y = Double(v[i] - mean[i]); sum += x * y; a += x * x; b += y * y }
            return a == 0 || b == 0 ? 0 : sum / (a * b).squareRoot()
        }
        return l.enumerated().map { (at: $0.offset, about: $0.element.about, near: near($0.element.vector)) }.sorted { ($1.near, $0.at) < ($0.near, $1.at) }.reduce(into: Near()) { out, r in
            switch r.about.kind {
            case .talk: if let c = r.about.chat, !out.chats.contains(c) { out.chats.append(c) }
            case .document, .file: out.files.append(r.about.id)
            case .memory: out.memories.append(r.about.id)
            }
        }
    }
    /// Of `near` the few to show below what the words found. `all` is what there is.
    static func similar<T: Identifiable>(_ near: [UUID], _ all: [T], found: [T]) -> [T] where T.ID == UUID {
        let seen = Set(found.map(\.id)), by = Dictionary(all.map { ($0.id, $0) }) { a, _ in a }
        return Array(near.lazy.filter { !seen.contains($0) }.compactMap { by[$0] }.prefix(2))
    }
}

extension AppModel {
    /// Nobody can search, so nothing is sent for it.
    private var embedders: [String] { Tools.named(PastChats.name).map { settings.level($0) == .off } == true ? [] : list?.embedders ?? [] }

    /// Nil when only words can be compared. Somebody waits for it, and the words work without it. A server may have to load the model first.
    func asked(_ words: String) async -> Meanings.Asked? {
        var one = FetchDescriptor<Meaning>(); one.fetchLimit = 1
        guard !embedders.isEmpty, let model = try? store.context.fetch(one).first?.model, embedders.contains(model),
              case .of(let v) = await server.embed([String(words.prefix(Meanings.text))], model: model, seconds: 10, intent: "interactive") else { return nil }
        return Meanings.Asked(model: model, vector: v[0])
    }
    func near(_ words: String) async -> Meanings.Near? {
        guard let q = await asked(words) else { return nil }
        return await Meanings.near(q, in: store.container)
    }
    /// One run over all that is kept.
    func learnMeanings() async -> Meanings.Left {
        let models = embedders, server = server
        // Without a model only what is gone is looked for, and there is nothing of that where nothing was made.
        if store.temporary || models.isEmpty && (try? store.context.fetchCount(FetchDescriptor<Meaning>())) == 0 { return .nothing }
        let texts = await Meanings.texts(in: store.container, about: !settings.aboutOff)
        return await Meanings.pass(store, texts, models) { await server.embed($1, model: $0, seconds: 60, intent: "background") }
    }
}

/// Runs when nothing has changed for a while, and when the app is left, because iOS gives it only a short time after that.
final class MeaningWatch {
    private let app: AppModel
    private var wait: Task<Void, Never>?, due = true, saved: NSObjectProtocol?
    /// Learning waits until the chats have been left alone for `quiet`, and what is left goes on after `next`, not at every save.
    private static let quiet = Duration.seconds(120), next = Duration.seconds(900)

    init(_ app: AppModel) {
        self.app = app
        saved = NotificationCenter.default.addObserver(forName: ModelContext.didSave, object: app.store.context, queue: nil) { [weak self] _ in MainActor.assumeIsolated { self?.changed() } }
        start(after: Self.quiet)
    }
    private func changed() { if !app.store.savesMeanings { due = true; start(after: Self.quiet) } }
    private func start(after: Duration) {
        wait?.cancel()
        wait = Task { if (try? await Task.sleep(for: after)) != nil { await run() } }
    }
    private func run() async {
        if ProcessInfo.processInfo.isLowPowerModeEnabled { return }
        switch await app.learnMeanings() {
        case .nothing: due = false
        case .more, .later: if !Task.isCancelled { start(after: Self.next) }
        }
    }
    func leave() {
        guard due else { return }
        start(after: .zero)
        let now = wait
        let grace = UIApplication.shared.beginBackgroundTask { now?.cancel() }
        Task { await now?.value; UIApplication.shared.endBackgroundTask(grace) }
    }
}
