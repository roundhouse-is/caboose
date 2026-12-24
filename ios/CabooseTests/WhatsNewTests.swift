import Foundation
import Testing
@testable import Caboose

struct WhatsNewTests {
    private struct Doc: Decodable {
        struct Shown: Decodable { let version: String, date: String, new: [String], fixed: [String] }
        struct Read: Decodable { let id: String, phone: String, app: String, shown: [Shown] }
        struct Line: Decodable { let id: String, phone: String, app: String, had: String, line: Bool, above: String?, words: String? }
        struct Silent: Decodable { let text: String, lines: [Line] }
        struct Headings: Decodable { let text: String, shown: [Shown] }
        struct Start: Decodable { let app: String, fresh: Bool?, does: String? }
        struct Starts: Decodable { let id: String, starts: [Start], line: Bool, above: String?, words: String? }
        let text: String, reads: [Read], lines: [Line], silent: Silent, headings: Headings, starts: [Starts]
    }
    private static func doc() throws -> Doc {
        final class Here {}
        let url = try #require(Bundle(for: Here.self).url(forResource: "whats-new", withExtension: "json"))
        return try JSONDecoder().decode(Doc.self, from: Data(contentsOf: url))
    }

    @Test func theReaderFollowsTheSharedCases() throws {
        let doc = try Self.doc()
        for c in doc.reads {
            let want = c.shown.map { WhatsNew.Release(version: $0.version, date: $0.date, new: $0.new, fixed: $0.fixed) }
            #expect(WhatsNew.shown(WhatsNew.read(doc.text), app: c.app, phone: c.phone) == want, "\(c.id)")
        }
    }

    @Test func theLineAndTheRuleFollowTheSharedCases() throws {
        let doc = try Self.doc()
        for (text, lines) in [(doc.text, doc.lines), (doc.silent.text, doc.silent.lines)] {
            for c in lines {
                let shown = WhatsNew.shown(WhatsNew.read(text), app: c.app, phone: c.phone)
                #expect(WhatsNew.line(shown, seen: c.had) == c.line, "\(c.id): line")
                #expect(WhatsNew.had(shown, had: c.had) == c.above.map { WhatsNew.Had(above: $0, words: c.words ?? "") }, "\(c.id): rule")
            }
        }
    }

    @Test func aHeadingThatIsNoVersionEndsTheOneBeforeIt() throws {
        let c = try Self.doc().headings
        #expect(WhatsNew.read(c.text) == c.shown.map { WhatsNew.Release(version: $0.version, date: $0.date, new: $0.new, fixed: $0.fixed) })
    }

    /// One iPhone after another start, with what it keeps in between.
    @Test func whatTheIPhoneKeepsFollowsTheSharedCases() throws {
        let doc = try Self.doc()
        for c in doc.starts {
            let d = c.starts[0].fresh == true ? Self.empty() : try Self.updated()
            for s in c.starts {
                let app = try Self.app(d, s.app)
                if s.does == "sets_up" { app.settings.servers = [ModelServer(url: "http://127.0.0.1:1", name: "Kite")]; continue }
                if s.does != nil { app.settings.newsSeen = WhatsNew.seen(app.settings.newsSeen, app: s.app) }
                if s.does == "opens" { app.keep(.init(last: app.ran.last, before: "")) }
            }
            let last = try #require(c.starts.last).app, app = try Self.app(d, last), shown = WhatsNew.shown(WhatsNew.read(doc.text), app: last, phone: "Android")
            #expect(WhatsNew.line(shown, seen: app.settings.newsSeen) == c.line, "\(c.id): line")
            #expect(WhatsNew.had(shown, had: app.ran.before) == c.above.map { WhatsNew.Had(above: $0, words: c.words ?? "") }, "\(c.id): rule")
        }
    }

    @Test func aFileThatCannotBeReadGivesNoLineAndNoRow() throws {
        for file in [nil, URL.temporaryDirectory.appending(path: "no-such-file.md")] {
            let none = WhatsNew.from(file)
            #expect(none.isEmpty && !WhatsNew.line(none, seen: "") && WhatsNew.row(none) == nil)
        }
        #expect(WhatsNew.row(WhatsNew.here) == WhatsNew.version, "the row is there with the file")
    }

    // The file itself, as it is in the app.

    private static func file() throws -> String { try String(contentsOf: #require(Bundle.main.url(forResource: "WHATS-NEW", withExtension: "md")), encoding: .utf8) }

    /// Goes red in the release pull request until the entry of its version is written, see docs/contribution/releases.md.
    @Test func theVersionOfTheAppHasAnEntry() throws {
        #expect(WhatsNew.read(try Self.file()).contains { $0.version == WhatsNew.version }, "WHATS-NEW.md has no entry for \(WhatsNew.version)")
    }

    @Test func everyEntryIsShortOnEachPhone() throws {
        let all = WhatsNew.read(try Self.file()), newest = try #require(all.first).version
        for phone in ["Android", "iPhone"] {
            for r in WhatsNew.shown(all, app: newest, phone: phone) {
                let lines = r.new + r.fixed
                #expect(lines.count <= 6, "\(r.version) on \(phone)")
                #expect(lines.joined(separator: "\n").count <= 500, "\(r.version) on \(phone)")
            }
        }
    }

    /// What the reader does not understand, such as a heading with a mistake in it, would be missing in the app without a word.
    @Test func nothingInTheFileIsLeftOut() throws {
        let text = try Self.file(), all = WhatsNew.read(text)
        let again = "# \(WhatsNew.title)\n" + all.map { r in
            "\n## \(r.version) (\(r.date))\n" + (r.new.isEmpty && r.fixed.isEmpty ? "\n\(WhatsNew.small)\n"
                : [("New", r.new), ("Fixed", r.fixed)].filter { !$0.1.isEmpty }.map { "\n### \($0.0)\n\n" + $0.1.map { "- \($0)\n" }.joined() }.joined())
        }.joined()
        #expect(again == text)
        #expect(zip(all, all.dropFirst()).allSatisfy { WhatsNew.after($0.version, $1.version) }, "newest first")
    }

    // What the iPhone keeps, from the stored settings on.

    private static func app(_ d: UserDefaults, _ version: String) throws -> AppModel { AppModel(store: try Store.temporary(), defaults: d, secrets: Secrets(saved: false), version: version) }
    private static func empty() -> UserDefaults { UserDefaults(suiteName: "whats-new-\(UUID().uuidString)")! }

    @Test func aFirstInstallHasNoNews() throws {
        let d = Self.empty()
        #expect(try Self.app(d, "2.0.0").settings.newsSeen == "2.0.0")
        // Opened once and set up only after an update: still nothing that this person had before.
        let app = try Self.app(d, "2.1.0")
        #expect(app.settings.newsSeen == "2.1.0")
        app.settings.servers = [ModelServer(url: "http://127.0.0.1:1", name: "Kite")]
        #expect(try Self.app(d, "2.2.0").settings.newsSeen == "2.1.0", "the next update is news")
    }

    /// As 0.18.1 and older wrote it: a server, and no word of what was seen.
    private static func updated() throws -> UserDefaults {
        var o = try #require(JSONSerialization.jsonObject(with: JSONEncoder().encode(Settings().putting(ModelServer(url: "http://127.0.0.1:1", name: "Kite")))) as? [String: Any])
        o["newsSeen"] = nil
        let d = empty()
        d.set(try JSONSerialization.data(withJSONObject: o), forKey: "settings")
        return d
    }

    @Test func anAppThatHasDataAndKeptNothingWasUpdated() throws {
        let d = try Self.updated()
        let app = try Self.app(d, "2.0.0")
        #expect(app.settings.newsSeen == "")
        app.settings.autoMode = true
        #expect(try Self.app(d, "2.0.0").settings.newsSeen == "", "another change does not end the line")
        app.settings.newsSeen = "2.0.0"
        #expect(try Self.app(d, "2.0.1").settings.newsSeen == "2.0.0")
    }
}
