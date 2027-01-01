import Foundation

/// `backup.json` of a backup, in the fields of the Android app. What is optional here has a value of its own there when it is missing. What
/// only one of the two apps knows is passed over by the other.
nonisolated struct BackupDoc: Codable, Sendable {
    struct Talk: Codable {
        var id: String, title: String, createdAt: Int, updatedAt: Int, pinned: Bool?, summary: String?, summaryUpTo: Int?
        /// A question asked from a folder page: the number of its folder in this file, and when it ended. An older file has neither.
        var folder: Int? = nil, closedAt: Int? = nil
        /// Something from it was deleted from About me, see `Chat.forgot`.
        var forgot: Bool? = nil
    }
    struct Message: Codable {
        var id: Int, conversationId: String, role: String, content: String, createdAt: Int
        var kind: String?, mediaPath: String?, toolJson: String?, model: String?, tiles: String?, made: String?, cost: Double?
        /// Pages of its files that go as pictures, which only the iPhone has.
        var shots: [String]?
    }
    struct Fact: Codable {
        var id: Int, text: String, source: String?, createdAt: Int
        /// What About me knows beside the words. A file from before it has none of these but `pinned`, which only Android wrote.
        var pinned: Bool?, never: Bool?, neverAt: Int?, topic: String?, chat: String?, said: Bool?
        /// Of a thing that was counted, see `Insights`. Its `source` is "found".
        var key: String?, counted: String?, fresh: Bool?
    }
    struct Service: Codable { var id: Int, name: String, url: String, token: String?, enabled: Bool?, permission: String? }
    /// `paths` are places that are not the usual ones, which only Android knows.
    /// `login` names a sign-in in the place of a key, `chatgpt` for a ChatGPT plan, whose `url` is then that of OpenAI.
    struct ModelServer: Codable { var id: String, name: String, url: String, keyed: Bool?, typed: [Typed]?, paths: [String: String]? = nil, login: String? = nil }
    /// The name of a model that a person typed for a job, because the server does not list it.
    struct Typed: Codable { var model: String, job: String }
    struct Pick: Codable { var server: String?, model: String? }
    struct Paper: Codable { var id: Int, conversationId: String, name: String, about: String?, kind: String, createdAt: Int, updatedAt: Int }
    struct Version: Codable { var id: Int, documentId: Int, number: Int, text: String, whole: Bool?, byUser: Bool?, createdAt: Int }
    /// A scheduled run. What it did the last time stands here as well, for a version of Android that has no list of them.
    struct Plan: Codable { var id: Int, name: String, prompt: String, kind: String, hour: Int, minute: Int, onceAt: Int?, enabled: Bool?, lastRun: Int?, lastStatus: String?, lastResult: String? }
    struct Run: Codable { var id: Int, automationId: Int, at: Int, status: String, text: String, conversationId: String? }
    /// One picture of several for one prompt.
    struct Take: Codable { var state: String?, path: String?, why: String?, seed: Int? }
    /// A notice of a letter as Android keeps it, under the number that the card names. `shownAt` is 0 before it came.
    struct Reminder: Codable { var id: Int, text: String, at: Int, shownAt: Int? }
    /// How a picture came to be: `Made`, with the number of the message that it was made from, and which of its pictures when it has several.
    struct Origin: Codable { var seed: Int?, how: String?, from: Int?, take: Int?, words: String?, unsure: Bool?, photo: Bool?, with: [Used]?
        struct Used: Codable { var from: Int, take: Int?, photo: Bool? }
    }
    /// A skill as Android keeps it. Dates are milliseconds, `allowedTools` and `extra` are JSON.
    struct SkillRow: Codable { var id: String, name: String, head: Int, enabled: Bool, pinned: Bool, source: String, trust: String, reviewedHash: String?, createdAt: Int, updatedAt: Int }
    struct SkillText: Codable { var skillId: String, v: Int, description: String, body: String, allowedTools: String, extra: String, contentHash: String, origin: String, rationale: String, createdAt: Int }
    struct SkillPart: Codable { var skillId: String, v: Int, path: String, kind: String, text: String, bytes: Int }
    /// A step under an answer.
    struct Act: Codable { var id: String, name: String, args: String?, status: String?, result: String?, ms: Int?, decision: String?, acted: Bool?, sources: [SearchSource]?, finds: [FoundLinks.Found]? }
    struct Card: Codable { var doc: Int, name: String, about: String?, version: Int?, whole: Bool?, kind: String? }
    /// A place said not for the person. `at` is milliseconds.
    struct Unsuggested: Codable {
        var id: Int?
        var name: String
        var address: String?
        var host: String?
        var phone: String?
        var reason: String?
        var at: Int
    }
    /// The folder that a chat was begun about, by its number and time as on its cards. `explains` is an Explain chat and `paper` its paper, 0 where
    /// the file has no number for it. `health` says that the chat stood under the lock. `guess`: it is the only folder about health, and no paper of
    /// it has the name in the chat, so it is only for the lock. A backup that anybody can open has none of these four, since each would sort out the
    /// chats about health.
    struct TalkFolder: Codable { var chat: String, folder: Int, createdAt: Int, explains: Bool?, paper: Int?, health: Bool?, guess: Bool? }

    var version = 1, createdAt: Int
    var conversations: [Talk], messages: [Message], memories: [Fact], automations: [Plan], servers: [Service]
    var chatModel: String, imageModel: String, sttModel: String, ttsModel: String, ttsVoice: String, ttsSpeed: Double?
    var theme: String, instructions: String
    var toolOn: [String: Bool], toolPerm: [String: String]
    var modelServers: [ModelServer]?, jobs: [String: Pick]?, searchBy: String?, searchUrls: [String: String]?, searchOff: Set<String>?, phoneSpeaks: Bool?
    /// The language the person is written to in, as a code. Empty for the phone's own, nil in a file from before there was one.
    var language: String?
    var documents: [Paper]?, documentVersions: [Version]?
    /// False when it was made before there were skills, so the ones of the phone stay.
    var skillsIncluded: Bool?, skills: [SkillRow]?, skillVersions: [SkillText]?, skillFiles: [SkillPart]?
    /// The chats that stay out of Nowledge Mem.
    var memSkip: [String]?
    /// The tools of each scheduled run. Without the last field it is from a time when `delegate` brought the web along.
    var runs: [Run]?, runTools: [String: [String]]?, runToolsForHelpers: Bool?
    var reminders: [Reminder]?
    /// Only in a locked backup. Nil in one that is not locked, and in a file from before there were any.
    var folders: FolderCopy?
    /// Only in a locked backup. Nil in an unlocked backup.
    var shop: ShopCopy?
    /// Standing watches (config, URLs, compact SHA-256 hashes, short quotes; no raw HTML). Only in a locked backup.
    var watches: WatchCopy? = nil
    /// The parcels to pick up with their codes, under the same rule as `shop`.
    var parcels: ParcelCopy?
    var suggestionsOn: Bool?
    /// About me was turned off. Nil in a file from before there was a choice.
    var aboutOff: Bool?
    /// False when About me counts nothing, and what was counted and deleted there. Nil in a file from before it counted.
    var aboutCount: Bool?, aboutGone: [String: Int]?
    var suggestionLedger: SuggestionLedger?
    /// Places said not for the person, under the same rule as `shop`.
    var notSuggested: [Unsuggested]?
    /// The folders that chats were begun about, also in a file that is not locked, which does not say which of them are about health. It
    /// holds no words. Nil in a file from before.
    var chatFolders: [TalkFolder]?
    /// What the person made private, also in a file that is not locked, because that one has files too. It holds hashes and no words. Nil in a
    /// file from before there were any.
    var privatePapers: [PrivateRow]?
    /// The private notes about people with the chats begun from them, only in a locked backup. They are in no other part of any file, so an app
    /// from before them shows none.
    var privateNotes: PrivateCopy? = nil
    /// The app that made it, since a tool can do more on one phone than on the other. Android writes none.
    var app: String?
    static let iPhone = "iphone"

    /// Of a file that has none.
    var header: BackupHeader {
        BackupHeader(createdAt: createdAt, encrypted: false, chats: conversations.count, memories: memories.count, automations: automations.count, servers: servers.count, documents: documents?.count)
    }
}

/// Where the two apps write the same thing in another way.
nonisolated enum BackupWords {
    /// The file of a picture. Android keeps the whole way to it, and only its name means something on another phone.
    static func path(_ file: String) -> String { "/media/\(file)" }
    static func file(_ path: String?) -> String? { path.flatMap { $0.hasPrefix("/") ? $0.split(separator: "/").last.map(String.init) : nil } }
    static let deleted = "deleted"

    // MARK: Pictures

    /// The tag of a question that was asked with Make a picture: how many to draw, what it was to change and whether the person picked that.
    /// `turned` is the place among the photos of the one that was picked instead.
    static func draws(_ from: Int?, sure: Bool, turned: Int? = nil) -> String {
        "mode:image:1" + (from == nil && turned ?? 0 == 0 ? "" : ":\(from ?? 0):-:\(sure ? 1 : 0)" + (turned.map { ":\($0)" } ?? ""))
    }
    static func draws(_ tag: String?) -> (from: Int?, take: Int?, sure: Bool, turned: Int?)? {
        guard let p = tag?.split(separator: ":").map(String.init), p.count >= 3, p[0] == "mode", p[1] == "image" else { return nil }
        return p.count == 6 || p.count == 7 ? (Int(p[3]), Int(p[4]), p[5] == "1", p.count == 7 ? Int(p[6]) : nil) : (nil, nil, false, nil)
    }
    /// Android writes a picture of a service with its kind alone.
    static func origin(_ m: Made, _ from: Int?, with: [BackupDoc.Origin.Used] = []) -> String {
        if let service = m.service { return "service:" + service }
        return text(BackupDoc.Origin(seed: m.seed, how: m.how.rawValue, from: from ?? 0, words: m.words, unsure: m.unsure, photo: m.photo, with: with.isEmpty ? nil : with))
    }
    /// Without the message that it came from, which has another name here.
    static func made(_ json: String?) -> (made: Made, from: Int, take: Int?, with: [BackupDoc.Origin.Used])? {
        if let json, json.hasPrefix("service:") { return (ServicePicture.made(String(json.dropFirst(8))), 0, nil, []) }
        guard let o = json.flatMap({ try? JSONDecoder().decode(BackupDoc.Origin.self, from: Data($0.utf8)) }) else { return nil }
        return (Made(seed: o.seed, how: o.how.flatMap(Made.How.init) ?? .drawn, words: o.words ?? "", unsure: o.unsure ?? false, photo: o.photo ?? false), o.from ?? 0, o.take, o.with ?? [])
    }

    /// In front of the reason of a fault: the model did not take several pictures.
    static let pictures = "pictures:"

    // MARK: Who was asked

    /// The model that was asked, and the same again for an answer that was added to another one.
    static func asked(_ tag: String?) -> (asked: String, added: Bool)? {
        guard let tag else { return nil }
        for (front, added) in [("by:", false), ("instead:", false), ("think:", true)] where tag.hasPrefix(front) { return (String(tag.dropFirst(front.count)), added) }
        return tag.hasPrefix("also:") ? tag.firstIndex(of: "|").map { (String(tag[tag.index(after: $0)...]), true) } : nil
    }
    /// `place` is the id of the server that gave the added one.
    static func tag(asked: String?, another: String?, place: String? = nil) -> String? { another.map { "also:\(place ?? "")|\($0)" } ?? asked.map { "by:\($0)" } }

    /// The id of the server that an added answer or a fault names.
    static func place(_ ref: String?) -> String? {
        for line in (ref ?? "").split(separator: "\n") {
            let l = line.replacing(/^(cut|none):/, with: "")
            if l.hasPrefix("also:"), let end = l.firstIndex(of: "|"), case let id = l[..<end].dropFirst(5), !id.isEmpty { return String(id) }
            if l.hasPrefix("service:"), case let p = l.split(separator: ":"), p.count > 2 { return String(p[2]) }
        }
        return nil
    }

    // MARK: Faults

    /// What Android keeps of a fault beside its words.
    static func fault(_ ref: String?) -> (cut: Bool, reason: String?, tag: String?) {
        guard var r = ref else { return (false, nil, nil) }
        var cut = r == "cut", tag: String?
        for (front, above) in [("cut:", true), ("none:", false)] where r.hasPrefix(front) {
            cut = above
            let parts = r.dropFirst(front.count).split(separator: "\n", maxSplits: 1).map(String.init)
            tag = parts.last; r = parts.count > 1 ? parts[0] : ""
        }
        if r.hasPrefix(pictures) { return (cut, r, tag) }
        let why = r.hasPrefix("service:") ? r.split(separator: ":").dropFirst().first.map { $0.prefix(1).lowercased() + $0.dropFirst() } : nil
        return (cut, why, tag)
    }
    static func ref(cut: Bool, reason: String?, another: String?, server: String = server, place: String? = nil) -> String? {
        if let reason, reason.hasPrefix(pictures) { return reason }
        let why = reason.map { "service:\($0.prefix(1).uppercased() + $0.dropFirst()):\(server)" }
        guard let tag = tag(asked: nil, another: another, place: place) else { return why ?? (cut ? "cut" : nil) }
        return (cut ? "cut:" : "none:") + (why.map { "\($0)\n" } ?? "") + tag
    }
    /// The server that setup makes.
    static let server = ModelServer.first

    // MARK: Steps

    static func steps(_ json: String?) -> [Step] {
        let all = json.flatMap { try? JSONDecoder().decode([BackupDoc.Act].self, from: Data($0.utf8)) } ?? []
        return all.map { a in
            let state: Step.State = switch a.status { case "done": .done; case "denied": .skipped; case "unsure": .unsure; default: .failed }
            let cut = a.name.firstIndex(of: "/")
            let tool = cut.map { Connection(name: String(a.name[..<$0]), url: "").prefix + "__" + a.name[a.name.index(after: $0)...] } ?? (a.name == "phone.open" ? "open_url" : a.name.replacing(".", with: "_", maxReplacements: 1))
            let title = cut.map { "\(ToolWords.plain(String(a.name[a.name.index(after: $0)...]))) on \(a.name[..<$0])" }
            return Step(id: a.id, tool: tool, arguments: a.args ?? "", state: state, result: a.result ?? "", seconds: Double(a.ms ?? 0) / 1000, decision: a.decision.flatMap(Step.Decision.init), title: title, sources: a.sources, finds: a.finds, acted: a.acted)
        }
    }
    static func json(_ steps: [Step]) -> String? {
        let all = steps.map { s in
            let name = if let at = s.tool.range(of: "__") { (s.title?.range(of: " on ", options: .backwards).map { String(s.title![$0.upperBound...]) } ?? String(s.tool[..<at.lowerBound])) + "/" + s.tool[at.upperBound...] } else { s.tool.replacing("_", with: ".", maxReplacements: 1) }
            return BackupDoc.Act(id: s.id, name: name, args: s.arguments, status: s.state == .done ? "done" : s.state == .skipped ? "denied" : s.state == .unsure ? "unsure" : "failed", result: s.result, ms: Int(s.seconds * 1000), decision: s.decision?.rawValue ?? "", acted: s.acted, sources: s.sources, finds: s.finds)
        }
        return all.isEmpty ? nil : text(all)
    }
    static func text(_ v: some Encodable) -> String { (try? JSONEncoder().encode(v)).map { String(decoding: $0, as: UTF8.self) } ?? "" }

    // MARK: Questions

    private static let files = Pattern(#"\n\n\[attached: ([^|\]\n]*) \| ([^|\]\n]*) \| (doc-[a-z0-9]+\.txt|deleted)(, start)?]\n"#)
    private static let head = Pattern(#"^\n\n\[attached: [^|\]\n]* \| ([^|\]\n]*)]\n"#)
    struct File { let name: String, status: String, file: String?, whole: Bool, sent: String }
    /// The typed words, the part that they are about, and the files. Android keeps all of it in one text.
    static func question(_ content: String) -> (part: String, words: String, files: [File]) {
        let t = content as NSString, marks = files.each(content)
        let found = marks.enumerated().map { i, m in
            let end = i + 1 < marks.count ? marks[i + 1].range.location : t.length, body = t.substring(with: NSRange(location: m.range.upperBound, length: end - m.range.upperBound))
            return File(name: m.groups[1], status: m.groups[2], file: m.groups[3] == deleted ? nil : m.groups[3], whole: m.groups[4].isEmpty, sent: FileMessage.head(m.groups[1], m.groups[2]) + body)
        }
        let (part, words) = Quote.split(marks.first.map { t.substring(to: $0.range.location) } ?? content)
        return (part, words, found)
    }
    /// What stands of a file in a message, from after its first line to its end. The same on Android, as a private file is known by it there.
    static func body(_ sent: String) -> String {
        let body = head.first(sent).map { (sent as NSString).substring(from: $0.range.upperBound) } ?? sent
        return body.range(of: end).map { String(body[..<$0.upperBound]) } ?? body
    }
    /// True for such a body without a word of the file, as of a scan that nobody has read.
    static func blank(_ body: String) -> Bool {
        let words = open.first(body).map { (body as NSString).substring(from: $0.range.upperBound) } ?? body
        return none.replacing(words.replacing(end, with: ""), with: "").isBlank
    }
    private static let end = "\n</attached_file>"
    private static let open = Pattern(#"<attached_file name="[^"\n]*" \w+="\d+" trust="\w+">\n?"#), none = Pattern(#"(?m)^\[(?:part|page) \d+\]\n?|\(no words (?:yet|on this (?:page|part))\)"#)
    /// `sent` as Android keeps it, with the name of the file that holds the words.
    static func sent(_ f: File) -> String {
        // What went out says itself how much of the file was read.
        let front = head.first(f.sent), status = front?.groups[1] ?? f.status, body = front.map { (f.sent as NSString).substring(from: $0.range.upperBound) } ?? f.sent
        return "\n\n[attached: \(f.name) | \(status) | \(f.file ?? deleted)\(f.whole || f.file == nil ? "" : ", start")]\n\(body)"
    }
}
