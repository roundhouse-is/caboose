import Foundation
import SwiftData

/// A saved way of doing something. What it says is in its versions, which are never changed.
@Model final class Skill {
    /// The id of the skill in a backup, in the form of Android.
    var key = ""
    var name = ""
    var head = 1
    var on = true
    var pinned = false
    var sourceName = Source.mine.rawValue
    /// The hash of the text that the person read, for a skill from outside. One that says something else now is off until it is read.
    var read: String?
    var created = Date.now
    var changed = Date.now
    @Relationship(deleteRule: .cascade, inverse: \SkillVersion.skill) var versions: [SkillVersion] = []

    /// The names are those of Android. A copy from Nowledge Mem can come with a backup.
    enum Source: String { case mine = "LOCAL", file = "IMPORT", copy = "MEM_COPY" }
    init(name: String, source: Source, at: Date) { key = Self.key(at); self.name = name; sourceName = source.rawValue; on = source == .mine; created = at; changed = at }

    var source: Source { Source(rawValue: sourceName) ?? .file }
    var ordered: [SkillVersion] { versions.sorted { $0.number > $1.number } }
    var newest: SkillVersion? { versions.first { $0.number == head } }
    var text: SkillText? { newest?.text(name) }
    var reviewed: Bool { source == .mine || read != nil && read == newest?.mark }
    /// The assistant may use it.
    var ready: Bool { on && reviewed }
    var line: SkillLine { SkillLine(name: name, about: newest?.about ?? "", pinned: pinned, changed: changed) }

    /// A ULID: the time and then chance, so that ids sort by age.
    private static func key(_ at: Date) -> String {
        let letters = Array("0123456789ABCDEFGHJKMNPQRSTVWXYZ"), t = at.milliseconds
        return String((0..<10).map { letters[(t >> (5 * (9 - $0))) & 31] } + (0..<16).map { _ in letters.randomElement()! })
    }
}

@Model final class SkillVersion {
    /// Where it came from. The names are those of Android.
    enum Origin: String { case new = "CREATE", edit = "EDIT", better = "IMPROVE", file = "IMPORT", back = "ROLLBACK"
        var word: String { switch self { case .new: "Created"; case .edit: "Edited"; case .better: "Improved"; case .file: "Imported"; case .back: "Restored" } }
    }
    var number = 1
    var about = ""
    var body = ""
    var tools: [String] = []
    var extraData = Data()
    var fileData = Data()
    /// The hash of its text.
    var mark = ""
    var originName = Origin.new.rawValue
    var why = ""
    var created = Date.now
    var skill: Skill?

    init(_ number: Int, _ t: SkillText, _ origin: Origin, why: String, at: Date) {
        self.number = number; about = t.about; body = t.body; tools = t.tools; mark = t.hash; originName = origin.rawValue; self.why = String(why.prefix(SkillLimits.why)); created = at
        extraData = (try? JSONEncoder().encode(t.extra)) ?? Data(); fileData = (try? JSONEncoder().encode(t.files)) ?? Data()
    }
    var origin: Origin { Origin(rawValue: originName) ?? .edit }
    func text(_ name: String) -> SkillText {
        SkillText(name: name, about: about, body: body, tools: tools, extra: (try? JSONDecoder().decode([SkillText.Extra].self, from: extraData)) ?? [], files: (try? JSONDecoder().decode([SkillFile].self, from: fileData)) ?? [])
    }
}

/// The skills on this phone. Every way to write one goes through the same check.
struct SkillLibrary {
    let context: ModelContext
    var now = Date.now
    private static let together = 120.0

    var all: [Skill] { (try? context.fetch(FetchDescriptor<Skill>(sortBy: [SortDescriptor(\.name)]))) ?? [] }
    func named(_ name: String) -> Skill? { all.first { $0.name == name } }
    /// What the assistant may use.
    var ready: [Skill] { all.filter(\.ready) }

    private func checked(_ t: SkillText) throws -> SkillText {
        let t = SkillRules.tidy(t)
        if let f = SkillRules.check(t).faults.first { throw f }
        return t
    }
    private func write(_ s: Skill, _ number: Int, _ t: SkillText, _ origin: SkillVersion.Origin, _ why: String) {
        let v = SkillVersion(number, t, origin, why: why, at: now)
        context.insert(v); v.skill = s
        s.head = number; s.changed = now
    }
    /// A new skill. One from outside stays off until it was read.
    @discardableResult func add(_ t: SkillText, _ source: Skill.Source = .mine, why: String = "") throws -> Skill {
        let t = try checked(t)
        if named(t.name) != nil { throw SkillFault(code: "name.exists", field: "name", words: "A skill named \(t.name) exists.") }
        if all.count >= SkillLimits.skills { throw SkillFault(code: "skill.count", field: "name", words: "At most \(SkillLimits.skills) skills.") }
        let s = Skill(name: t.name, source: source, at: now)
        context.insert(s)
        write(s, 1, t, source == .mine ? .new : .file, why)
        try context.save()
        return s
    }
    /// The next version. `read` says that the person has this text in front of them. Two edits within two minutes are one version. The first
    /// version and the newest ones stay.
    func save(_ s: Skill, _ t: SkillText, _ origin: SkillVersion.Origin, why: String = "", read: Bool = true) throws {
        var t = t
        t.name = s.name; t = try checked(t)
        let hash = t.hash, was = s.read
        guard let old = s.newest, old.mark != hash else { return }
        let joined = origin == .edit && old.origin == .edit && now.timeIntervalSince(old.created) <= Self.together, why = why.isBlank ? old.why : why
        if joined { context.delete(old); s.versions.removeAll { $0 == old } }
        write(s, joined ? old.number : s.head + 1, t, origin, why)
        // Text from outside is not the person's own any more, whoever wrote what it replaces.
        if origin == .file { s.sourceName = Skill.Source.file.rawValue }
        if s.source != .mine { if read { s.read = hash } else if hash != was { s.on = false } }
        for v in s.ordered.dropLast().dropFirst(SkillLimits.versions - 1) { context.delete(v); s.versions.removeAll { $0 == v } }
        try context.save()
    }
    /// The old text as a new version, so nothing is lost.
    func restore(_ s: Skill, _ v: SkillVersion) throws { try save(s, v.text(s.name), .back, why: "Restored v\(v.number)", read: false) }
    /// One from a file, as a new skill or as the next version of `old`. It is off until it was read.
    @discardableResult func open(_ t: SkillText, over old: Skill? = nil) throws -> Skill {
        guard let old else { return try add(t, .file) }
        try save(old, t, .file, read: false)
        return old
    }
    /// The first free name after `name`.
    func free(_ name: String) -> String {
        let taken = Set(all.map(\.name))
        return taken.contains(name) ? (2...).lazy.map { "\(name.prefix(SkillLimits.name - 4))-\($0)" }.first { !taken.contains($0) } ?? name : name
    }
    /// The person has read it.
    func allow(_ s: Skill) { s.read = s.newest?.mark; s.on = true; s.changed = now; try? context.save() }
    func delete(_ s: Skill) { context.delete(s); try? context.save() }
}
