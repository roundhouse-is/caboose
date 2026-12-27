import Foundation
import SwiftData

/// What About me does with the store and the decision model. The rules are in `AboutMe`.
struct AboutDesk {
    let context: ModelContext
    /// About me keeps nothing new and uses nothing.
    var off = false
    /// A decision model is there and answers.
    var tells = false
    var ask: @MainActor ([Question], JSON, Double) async -> Scored = { _, _, _ in .missing }
    /// The small chat model, where no decision model answers.
    var word: @MainActor (String, String) async -> DecideWord? = { _, _ in nil }

    /// What was counted and deleted, with the time in milliseconds, and where that is kept.
    var gone: [String: Int] = [:]
    var keep: @MainActor ([String: Int]) -> Void = { _ in }

    var all: [Memory] { (try? context.fetch(FetchDescriptor<Memory>(sortBy: [SortDescriptor(\.created, order: .reverse)]))) ?? [] }
    private func row(_ id: UUID) -> Memory? { all.first { $0.id == id } }
    private func chat(_ id: UUID?) -> Chat? { id.flatMap { id in try? context.fetch(FetchDescriptor<Chat>(predicate: #Predicate { $0.id == id })).first } }
    private func save() { try? context.save() }

    // MARK: What a message brings

    struct Tail { var known: [String] = [], note = "" }
    /// The part of a message's tail that is from About me. `start` is the fixed start of the chat, and `ends` is what earlier messages brought.
    func tail(_ text: String, start: String, ends: String, room: Int) async -> Tail {
        if off { return Tail(note: AboutMe.offLine(start: start, ends: ends)) }
        let all = all.map(\.thing), waiting = AboutMe.waiting(all, start: start, ends: ends)
        return Tail(known: AboutMe.along(waiting, text, fit: await fit(all, waiting, text, room), room: room).map { AboutMe.atEnd(AboutMe.words($0)) }, note: note(all, start, ends))
    }
    private func note(_ all: [AboutThing], _ start: String, _ ends: String) -> String {
        [AboutMe.onLine(ends: ends), AboutMe.goneLine(AboutMe.gone(all, start: start, ends: ends))].filter { !$0.isEmpty }.joined(separator: " ")
    }
    private func fit(_ all: [AboutThing], _ waiting: [AboutThing], _ text: String, _ room: Int) async -> [UUID: Double]? {
        // Without a decision model a chat has them in its start. One that began while there was a model gets them here.
        guard tells else { return AboutMe.start(all, room: room, tells: false).reduce(into: [:]) { $0[$1.id] = 1 } }
        // A photo without words: nobody can tell.
        if text.isBlank { return nil }
        let q = AboutMe.questions(waiting, room: room)
        if q.isEmpty { return [:] }
        return AboutMe.fitting(waiting, await ask(q, .obj(("message", .string(String(text.prefix(1_500))))), 3))
    }
    /// For a session that hears a message only after it was sent: everything that counts and is not in its start.
    func beside(start: String, ends: String, room: Int) -> String {
        if off { let l = AboutMe.offLine(start: start, ends: ends); return l.isEmpty ? "" : "\n\n" + l }
        let all = all.map(\.thing), waiting = AboutMe.waiting(all, start: start, ends: ends).filter { !AboutMe.packs($0) }, more = (waiting.filter(\.pinned) + waiting.filter { !$0.pinned }).prefix(room)
        let gone = note(all, start, ends)
        return (more.isEmpty ? "" : "\n\nAlso known about the user, use it only where it fits:\n" + more.map { "- " + AboutMe.atEnd(AboutMe.words($0)) }.joined(separator: "\n")) + (gone.isEmpty ? "" : "\n\n" + gone)
    }

    // MARK: What a chat wants to keep

    /// `text` holds the words of the new thing, or nil when nothing new is there. `offer` is what the person is asked instead.
    struct Kept { let told: String, text: String?; var offer: MemoryOffer? }
    private static let asked = "Does the user ask in this message to remember, note or save something about them?"
    private static let sure = 0.8, compared = 60, held = 6, here = "kept"

    /// A fact that the model of `id` wants to keep. `message` is what the person wrote last. With `outside` the fact may be from others: then
    /// only what the person said or asked for is kept at once.
    func learn(_ fact: String, topic: String, chat id: UUID, message: String, outside: Outside? = nil) async -> Kept {
        if off { return Kept(told: AboutMe.off, text: nil) }
        if chat(id)?.person ?? 0 != 0 { return Kept(told: AboutMe.secret, text: nil) }
        func same() -> Memory? { all.first { !$0.never && AboutMe.flat($0.text) == AboutMe.flat(fact) } }
        if let m = same() { return Kept(told: AboutMe.already + m.text, text: nil) }
        let every = all.map(\.thing).filter(\.never), turned = Array((every.filter { $0.chat == id } + every.filter { $0.chat != id }).prefix(Self.compared)), forgot = chat(id)?.forgot == true
        let guarded = !turned.isEmpty || forgot, exact = turned.first { AboutMe.flat($0.text) == AboutMe.flat(fact) }
        // What this chat asked about or kept before: the paper is read again with each message, and the model finds other words for the same.
        let offers = outside == nil ? [] : (chat(id)?.entries ?? []).filter { $0.kind == .memoryOffer }.sorted { $0.order < $1.order }.compactMap { MemoryOffer($0.text) }.suffix(Self.held)
        let held = offers + (outside == nil ? [] : all.filter { !$0.never && $0.chat == id }.prefix(Self.held).map { MemoryOffer(text: $0.text, state: Self.here) })
        let said = await judge(fact, message, turned, guarded, outside, held), own = if let outside { await theirs(fact, message, outside, said) } else { true }
        func close(_ m: AboutThing) -> Double? { said?.chance("same:\(m.id)") }
        let wants = if !guarded { false } else if let p = said?.chance("asked") { p >= Self.sure || outside != nil && Outside.theirs(said: nil, wanted: said?.chance("wanted")) == true } else { await word(Self.asked, String(message.prefix(1_500))) == .yes }
        let likest = exact ?? turned.max { (close($0) ?? -1) < (close($1) ?? -1) }
        let how: AboutMe.Same = if exact != nil { .yes } else if turned.isEmpty { .no } else if turned.allSatisfy({ close($0) != nil }) { AboutMe.same(likest.flatMap(close)) } else { await bySmall(fact, turned) }
        // While it was judged, another call may have kept the same.
        if let m = same() { return Kept(told: AboutMe.already + m.text, text: nil) }
        let verdict = AboutMe.verdict(how, asked: wants, forgot: forgot, none: turned.isEmpty, near: AboutMe.near(fact, chat: id, turned))
        if verdict == .refuse { return Kept(told: forgot && how != .yes ? AboutMe.forgot : AboutMe.refused, text: nil) }
        if !own, let outside {
            let before = held.enumerated().last { i, o in AboutMe.flat(o.text) == AboutMe.flat(fact) || said?.chance("held:\(i)").map { AboutMe.same($0) == .yes } ?? AboutMe.saidIn(fact, o.text) }?.element
            if before?.state == MemoryOffer.no { return Kept(told: AboutMe.refused, text: nil) }
            if let before, before.state == Self.here { return Kept(told: AboutMe.already + before.text, text: nil) }
            let given = AboutMe.topic(topic), kind = given == AboutMe.pack ? "" : given
            return Kept(told: AboutMe.offered(outside.from), text: nil, offer: before == nil ? MemoryOffer(text: fact, topic: kind.isEmpty ? said.map { Self.sorted($0) } ?? "" : kind, from: outside.from) : nil)
        }
        // The words of the person stand in the place of what was turned down. Where no model names it, that stays where it is.
        let old = verdict == .back && (exact != nil || said != nil) ? likest.flatMap { row($0.id) } : nil, m = old ?? Memory(text: fact, learned: true)
        if old == nil { context.insert(m) }
        m.text = fact; m.learned = true; m.created = .now; m.origin = m.id; m.pinned = false; m.never = false; m.neverAt = nil; m.chat = id; m.found = false; m.counted = ""; m.fresh = false
        let topic = AboutMe.topic(topic), named = topic == AboutMe.pack ? "" : topic, placed = named.isEmpty ? said.map { Self.sorted($0) } ?? "" : named
        if !placed.isEmpty || old == nil { m.topic = placed }
        m.said = said?.chance("said").map { $0 >= Self.sure } ?? AboutMe.saidIn(fact, message)
        save()
        return Kept(told: AboutMe.kept + fact, text: fact)
    }
    /// Whether `fact` is from the person and not from what the chat has read.
    func theirs(_ fact: String, _ message: String, _ outside: Outside) async -> Bool {
        let said = tells ? await ask(Outside.questions(fact), outside.state(message), 5) : nil
        if case .of = said { return await theirs(fact, message, outside, said) }
        return await theirs(fact, message, outside, nil)
    }
    private func theirs(_ fact: String, _ message: String, _ outside: Outside, _ said: Scored?) async -> Bool {
        if let known = Outside.theirs(said: said?.chance("said"), wanted: said?.chance("wanted")) { return known }
        return switch await word(Outside.either(fact), outside.state(message).encoded) {
        case .yes: true
        case .no, .unsure: false
        default: AboutMe.saidIn(fact, message + "\n" + outside.earlier)
        }
    }
    private func judge(_ fact: String, _ message: String, _ turned: [AboutThing], _ guarded: Bool, _ outside: Outside?, _ held: [MemoryOffer]) async -> Scored? {
        guard tells else { return nil }
        func same(_ name: String, _ text: String) -> Question { Question(name: name, words: "Do these two say the same about a person? One: \"\(text.prefix(300))\" The other: \"\(fact.prefix(300))\"") }
        var q = outside == nil ? [Question(name: "said", words: "Does the user themselves say this in their message, in whatever words or language: \"\(fact.prefix(300))\"?")] : Outside.questions(fact)
        if guarded { q.append(Question(name: "asked", words: Self.asked)) }
        q.append(Self.place("topic", fact))
        q += turned.map { same("same:\($0.id)", $0.text) } + held.enumerated().map { same("held:\($0.offset)", $0.element.text) }
        let said = await ask(q, outside?.state(message) ?? .obj(("message", .string(String(message.prefix(1_500))))), 5)
        if case .of = said { return said }
        return nil
    }
    private func bySmall(_ fact: String, _ turned: [AboutThing]) async -> AboutMe.Same {
        switch await word("Does the new fact say the same about a person as one of the old ones?", "New fact: \(fact)\nOld ones:\n" + turned.map { "- \($0.text.prefix(300))" }.joined(separator: "\n")) {
        case .yes: .yes
        case .no: .no
        case .unsure: .unsure
        default: .silent
        }
    }

    // MARK: What the person does

    /// The person wants to keep what they were asked about. Their word brings it back when it was turned down. False when nothing may be kept.
    func keep(_ o: MemoryOffer, chat id: UUID?) -> Bool {
        if off { return false }
        let old = all.first { AboutMe.flat($0.text) == AboutMe.flat(o.text) }
        if let old, !old.never { return true }
        let m = old ?? Memory(text: o.text, learned: true), topic = AboutMe.topic(o.topic)
        if old == nil { context.insert(m) }
        m.text = o.text; m.learned = true; m.created = .now; m.origin = m.id; m.pinned = false; m.never = false; m.neverAt = nil; m.chat = id; m.found = false; m.counted = ""; m.fresh = false; m.said = false
        m.topic = topic == AboutMe.pack ? "" : topic
        save()
        return true
    }

    /// The person writes a thing on the page. It takes the same one off Not for me.
    @discardableResult func add(_ text: String) -> Bool {
        let t = text.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !t.isEmpty else { return false }
        if let old = all.first(where: { AboutMe.flat($0.text) == AboutMe.flat(t) && !AboutMe.packs($0.thing) }) {
            guard old.never else { return false }
            old.text = t; old.never = false; old.neverAt = nil; if old.found { old.found = false; old.counted = "" }
        } else { context.insert(Memory(text: t, learned: false)) }
        save()
        return true
    }
    /// `text` is on the packing list of every trip from now on. Gives the thing, and what it was before when it was there already.
    func pack(_ text: String) -> (id: UUID, old: AboutThing?)? {
        let t = text.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !t.isEmpty else { return nil }
        if let m = all.first(where: { AboutMe.packs($0.thing) && AboutMe.flat($0.text) == AboutMe.flat(t) }) {
            let old = m.thing
            m.pinned = true; m.never = false; m.neverAt = nil
            save()
            return (m.id, old)
        }
        let m = Memory(text: t, learned: false)
        m.topic = AboutMe.pack; m.pinned = true
        context.insert(m)
        save()
        return (m.id, nil)
    }
    /// Undo of `pack`.
    func unpack(_ done: (id: UUID, old: AboutThing?)) {
        guard let m = row(done.id) else { return }
        if let old = done.old { m.take(old) } else { context.delete(m) }
        save()
    }
    /// The words of the person count from here on. It can move to another topic too.
    func change(_ id: UUID, _ text: String, topic: String) {
        guard let m = row(id) else { return }
        let t = text.trimmingCharacters(in: .whitespacesAndNewlines)
        if !t.isEmpty, t != m.text { m.text = t; m.learned = false; m.chat = nil; m.origin = m.id; m.said = false; m.created = .now; m.found = false; m.counted = "" }
        m.topic = topic; m.fresh = false
        save()
    }
    func set(_ id: UUID, _ l: AboutMe.Lever) { if let m = row(id) { m.take(AboutMe.set(m.thing, l, .now)); save() } }

    /// The person keeps a new one that was counted.
    func hold(_ id: UUID) { if let m = row(id) { m.fresh = false; save() } }

    /// What was counted now, see `Insights.next`.
    func take(_ found: [Insights.Finding], now: Date) {
        let n = Insights.next(found, all.map(\.thing), gone: gone.mapValues { Date(milliseconds: $0) }, now: now)
        if n.update.isEmpty, n.drop.isEmpty, n.add == nil { return }
        for t in n.update { row(t.id)?.take(t) }
        for t in n.drop { if let m = row(t.id) { context.delete(m) } }
        if let t = n.add { let m = Memory(text: t.text, learned: false); m.id = t.id; m.origin = t.id; m.take(t); context.insert(m) }
        save()
    }
    /// Nothing is counted any more. What the person set to Always stays.
    func dropFound() { for m in all where m.found && !m.never { if m.pinned { m.take(Insights.ended(m.thing)) } else { context.delete(m) } }; save() }

    /// What `back` needs: the things as they were, and which chats had already lost one.
    struct Old { var things: [(AboutThing, UUID?)] = [], forgot: [UUID: Bool] = [:] }
    func old(_ ids: [UUID]) -> Old { let ids = Set(ids); return Old(things: all.filter { ids.contains($0.id) }.map { ($0.thing, $0.origin) }) }
    /// Puts things back as they were, also those that are gone.
    func back(_ o: Old) {
        for (t, origin) in o.things {
            let m = row(t.id) ?? { let m = Memory(text: t.text, learned: t.learned); m.id = t.id; context.insert(m); return m }()
            m.take(t); m.origin = origin
        }
        for (c, on) in o.forgot { chat(c)?.forgot = on }
        let keys = Set(o.things.map(\.0.key)), left = gone.filter { !keys.contains($0.key) }
        if left.count < gone.count { keep(left) }
        save()
    }
    /// Deletes the words. Their chats note that something went, so that it does not come back from there.
    @discardableResult func delete(_ ids: [UUID]) -> Old {
        var o = old(ids)
        for (t, _) in o.things { if t.learned, let c = chat(t.chat), o.forgot[c.id] == nil { o.forgot[c.id] = c.forgot; c.forgot = true } }
        let keys = o.things.map(\.0.key).filter { !$0.isEmpty }
        if !keys.isEmpty { keep(gone.merging(keys.map { ($0, Date.now.milliseconds) }) { _, new in new }) }
        for id in ids { if let m = row(id) { context.delete(m) } }
        save()
        return o
    }
    /// Undo of the note in a chat.
    func undo(_ text: String, chat id: UUID?) {
        let same = all.filter { !$0.never && $0.text == text }
        guard let m = same.first(where: { $0.chat == id }) ?? same.first else { return }
        if m.learned { chat(id)?.forgot = true }
        delete([m.id])
    }

    // MARK: Topics

    private static func place(_ name: String, _ fact: String) -> Question {
        Question(name: name, words: "What is this fact about a person useful for? \"\(fact.prefix(300))\"", options: [
            ("travel", "Trips, getting about, tickets, places to stay"), ("food", "What they eat, drink or cook, and places to eat"), ("shopping", "Things to buy, sizes, brands, gifts"),
            ("home", "Where they live, their home and things in it"), (AboutMe.other, "Something else, or it is not clear")])
    }
    static func sorted(_ said: Scored, _ q: String = "topic") -> String { said.odds(q)?.max { $0.value < $1.value }.flatMap { $0.value >= 0.6 ? AboutMe.topic($0.key) : nil } ?? "" }
    /// Finds a topic for what has none. What the model does not place stands under Other; without an answer it is tried again the next time.
    func sort() async {
        guard !off, tells else { return }
        let due = all.filter { $0.topic.isEmpty && !$0.never }.map(\.thing)
        for at in stride(from: 0, to: due.count, by: 20) {
            let some = due[at..<min(at + 20, due.count)], said = await ask(some.map { Self.place("topic:\($0.id)", $0.text) }, .obj(("task", .string("Sort facts for a list"))), 20)
            guard case .of = said, !Task.isCancelled else { return }
            for t in some where said.odds("topic:\(t.id)") != nil {
                if let m = row(t.id), m.topic.isEmpty { let s = Self.sorted(said, "topic:\(t.id)"); m.topic = s.isEmpty ? AboutMe.other : s }
            }
            save()
        }
    }
}

extension AppModel {
    var about: AboutDesk {
        AboutDesk(context: store.context, off: settings.aboutOff, tells: tells, ask: { [self] in await decide($0, $1, seconds: $2) }, word: { [self] in
            link == .down ? nil : await server.decideWord(list?.helper ?? model(.chat), question: $0, data: $1, seconds: 8)
        }, gone: settings.aboutGone, keep: { [self] in settings.aboutGone = $0 })
    }
}
