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

    private static func app(_ d: UserDefaults, _ version: String, news: [WhatsNew.Release] = WhatsNew.here, now: Date = .now) throws -> AppModel {
        AppModel(store: try Store.temporary(), defaults: d, secrets: Secrets(saved: false), version: version, news: news, now: { now })
    }
    private static func empty() -> UserDefaults { UserDefaults(suiteName: "whats-new-\(UUID().uuidString)")! }
    private static let sampleStart = Date(timeIntervalSince1970: 1_800_000_000)
    private static func sampleNews(app: String) throws -> [WhatsNew.Release] {
        WhatsNew.shown(WhatsNew.read(try Self.doc().text), app: app, phone: "iPhone")
    }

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

    @Test func windowHelpersKeepStartExpireAndResetPerVersion() throws {
        let shown = try Self.sampleNews(app: "2.10.0")
        let t0 = Self.sampleStart
        let first = WhatsNew.window(.empty, due: true, app: "2.10.0", now: t0)
        #expect(first == WhatsNew.Window(version: "2.10.0", until: t0.timeIntervalSince1970 + WhatsNew.lifetime))
        #expect(WhatsNew.showsLine(shown, seen: "2.9.0", window: first, app: "2.10.0", now: t0))
        #expect(WhatsNew.showsLine(shown, seen: "2.9.0", window: first, app: "2.10.0", now: t0.addingTimeInterval(WhatsNew.lifetime - 1)))

        let restarted = WhatsNew.window(first, due: true, app: "2.10.0", now: t0.addingTimeInterval(2 * 86_400))
        #expect(restarted == first)

        let atExpiry = t0.addingTimeInterval(WhatsNew.lifetime)
        #expect(!WhatsNew.showsLine(shown, seen: "2.9.0", window: first, app: "2.10.0", now: atExpiry))
        #expect(!WhatsNew.showsLine(shown, seen: "2.9.0", window: first, app: "2.10.0", now: atExpiry.addingTimeInterval(86_400)))
        #expect(WhatsNew.window(first, due: true, app: "2.10.0", now: atExpiry.addingTimeInterval(86_400)) == first)

        let next = WhatsNew.window(first, due: true, app: "2.11.0", now: atExpiry.addingTimeInterval(86_400))
        #expect(next == WhatsNew.Window(version: "2.11.0", until: atExpiry.addingTimeInterval(86_400).timeIntervalSince1970 + WhatsNew.lifetime))
        #expect(WhatsNew.window(first, due: false, app: "2.10.0", now: t0) == .empty)
        #expect(WhatsNew.window(first, due: false, app: "2.11.0", now: t0) == .empty)
        #expect(WhatsNew.window(first, due: false, app: "2.9.0", now: atExpiry.addingTimeInterval(86_400)) == first)
        #expect(!WhatsNew.showsLine(shown, seen: "2.9.0", window: first, app: "2.11.0", now: t0))
    }

    @Test func appStartsWindowOnceKeepsItAcrossRestartsExpiresAndRenewsPerVersion() throws {
        let d = Self.empty()
        let news = try Self.sampleNews(app: "2.10.0")
        let t0 = Self.sampleStart
        let expectedUntil = t0.timeIntervalSince1970 + WhatsNew.lifetime

        // Seed an older installed app that has already seen 2.8.0.
        let initial = try Self.app(d, "2.8.0", news: try Self.sampleNews(app: "2.8.0"), now: t0)
        initial.settings.servers = [ModelServer(url: "http://127.0.0.1:1", name: "Kite")]
        #expect(initial.newsWindow == .empty)
        #expect(d.object(forKey: WhatsNew.untilKey) == nil && d.object(forKey: WhatsNew.versionKey) == nil)

        // Update to 2.10.0: init does not start the window before first display on Chats.
        let first = try Self.app(d, "2.10.0", news: news, now: t0)
        #expect(first.newsWindow == .empty)
        #expect(d.object(forKey: WhatsNew.untilKey) == nil && d.object(forKey: WhatsNew.versionKey) == nil)
        #expect(first.syncNewsWindow(now: t0))
        #expect(first.newsWindow == WhatsNew.Window(version: "2.10.0", until: expectedUntil))
        #expect(d.double(forKey: WhatsNew.untilKey) == expectedUntil)
        #expect(d.string(forKey: WhatsNew.versionKey) == "2.10.0")

        // Same-version restart 3 days later keeps the exact absolute expiry.
        let t3 = t0.addingTimeInterval(3 * 86_400)
        let restart = try Self.app(d, "2.10.0", news: news, now: t3)
        #expect(restart.newsWindow == WhatsNew.Window(version: "2.10.0", until: expectedUntil))
        #expect(d.double(forKey: WhatsNew.untilKey) == expectedUntil)
        #expect(restart.syncNewsWindow(now: t3))

        // At expiry and after a later same-version restart, the line hides and the window does not reset.
        let t7 = t0.addingTimeInterval(WhatsNew.lifetime)
        #expect(!restart.syncNewsWindow(now: t7))
        let afterExpiry = try Self.app(d, "2.10.0", news: news, now: t7.addingTimeInterval(86_400))
        #expect(afterExpiry.newsWindow == WhatsNew.Window(version: "2.10.0", until: expectedUntil))
        #expect(!afterExpiry.syncNewsWindow(now: t7.addingTimeInterval(86_400)))

        // Next version with new items keeps the stored window on init and starts a fresh 7-day window on first display.
        let t10 = t0.addingTimeInterval(10 * 86_400)
        let nextNews = [WhatsNew.Release(version: "2.11.0", date: "10 March 2031", new: ["A brighter tail."])] + news
        let nextApp = try Self.app(d, "2.11.0", news: nextNews, now: t10)
        let nextUntil = t10.timeIntervalSince1970 + WhatsNew.lifetime
        #expect(nextApp.newsWindow == WhatsNew.Window(version: "2.10.0", until: expectedUntil))
        #expect(nextApp.syncNewsWindow(now: t10))
        #expect(nextApp.newsWindow == WhatsNew.Window(version: "2.11.0", until: nextUntil))
        #expect(d.double(forKey: WhatsNew.untilKey) == nextUntil)
        #expect(d.string(forKey: WhatsNew.versionKey) == "2.11.0")
    }

    @Test func backgroundInitDoesNotConsumeWindowBeforeFirstDisplay() throws {
        let d = Self.empty()
        let news = try Self.sampleNews(app: "2.10.0")
        let t0 = Self.sampleStart
        let seed = try Self.app(d, "2.8.0", news: try Self.sampleNews(app: "2.8.0"), now: t0)
        seed.settings.servers = [ModelServer(url: "http://127.0.0.1:1", name: "Kite")]

        let woke = try Self.app(d, "2.10.0", news: news, now: t0)
        #expect(woke.newsWindow == .empty)
        #expect(d.object(forKey: WhatsNew.untilKey) == nil && d.object(forKey: WhatsNew.versionKey) == nil)

        let t8 = t0.addingTimeInterval(8 * 86_400)
        let expectedUntil = t8.timeIntervalSince1970 + WhatsNew.lifetime
        #expect(woke.syncNewsWindow(now: t8))
        #expect(woke.newsWindow == WhatsNew.Window(version: "2.10.0", until: expectedUntil))
    }

    @Test func downgradeAfterExpiryKeepsNewerWindowAndOlderMarkSeenPreservesIt() throws {
        let d = Self.empty()
        let olderNews = [WhatsNew.Release(version: "2.9.0", date: "1 March 2031", fixed: ["Small repair."])]
        let newerNews = [WhatsNew.Release(version: "2.10.0", date: "2 March 2031", new: ["A brighter tail."])] + olderNews
        let t0 = Self.sampleStart
        let expectedUntil = t0.timeIntervalSince1970 + WhatsNew.lifetime

        let seed = try Self.app(d, "2.9.0", news: olderNews, now: t0)
        seed.settings.servers = [ModelServer(url: "http://127.0.0.1:1", name: "Kite")]

        // Start 2.10.0 window on first display and let it expire.
        let newer = try Self.app(d, "2.10.0", news: newerNews, now: t0)
        #expect(newer.syncNewsWindow(now: t0))
        let t8 = t0.addingTimeInterval(8 * 86_400)
        #expect(!newer.syncNewsWindow(now: t8))
        #expect(newer.newsWindow == WhatsNew.Window(version: "2.10.0", until: expectedUntil))

        // Running older 2.9.0 where !due or marking 2.9.0 seen must keep the expired 2.10.0 window.
        let older = try Self.app(d, "2.9.0", news: olderNews, now: t8)
        #expect(!older.syncNewsWindow(now: t8))
        #expect(older.newsWindow == WhatsNew.Window(version: "2.10.0", until: expectedUntil))
        #expect(d.double(forKey: WhatsNew.untilKey) == expectedUntil)
        #expect(d.string(forKey: WhatsNew.versionKey) == "2.10.0")

        older.markNewsSeen(version: "2.9.0")
        #expect(older.newsWindow == WhatsNew.Window(version: "2.10.0", until: expectedUntil))
        #expect(d.double(forKey: WhatsNew.untilKey) == expectedUntil)
        #expect(d.string(forKey: WhatsNew.versionKey) == "2.10.0")

        // Returning to 2.10.0 stays expired without starting a fresh 7-day window.
        let returned = try Self.app(d, "2.10.0", news: newerNews, now: t8.addingTimeInterval(3_600))
        #expect(returned.newsWindow == WhatsNew.Window(version: "2.10.0", until: expectedUntil))
        #expect(!returned.syncNewsWindow(now: t8.addingTimeInterval(3_600)))

        // Marking the current version seen clears the window.
        returned.markNewsSeen(version: "2.10.0")
        #expect(returned.newsWindow == .empty)
        #expect(d.object(forKey: WhatsNew.untilKey) == nil && d.object(forKey: WhatsNew.versionKey) == nil)
    }

    @Test func malformedWindowPrefsAndHelperEdgeCasesHideLine() throws {
        let news = [WhatsNew.Release(version: "2.10.0", date: "2 March 2031", new: ["A brighter tail."])]
        let t0 = Self.sampleStart
        let validUntil = t0.timeIntervalSince1970 + WhatsNew.lifetime
        let validWindow = WhatsNew.Window(version: "2.10.0", until: validUntil)

        let badPairs: [(String?, Double?)] = [
            ("2.10.0", .infinity),
            ("2.10.0", -.infinity),
            ("2.10.0", .nan),
            ("2.10.0", -100),
            ("2.10.0", 0),
            ("", validUntil),
            ("2.10.0", nil),
            (nil, validUntil),
        ]
        for (version, until) in badPairs {
            let d = Self.empty()
            if let version { d.set(version, forKey: WhatsNew.versionKey) }
            if let until { d.set(until, forKey: WhatsNew.untilKey) }
            let rawWindow = WhatsNew.Window(version: version ?? "", until: until ?? 0)
            #expect(rawWindow.isEmpty)
            #expect(!WhatsNew.showsLine(news, seen: "2.8.0", window: rawWindow, app: "2.10.0", now: t0))
            let app = try Self.app(d, "2.10.0", news: news, now: t0)
            #expect(app.newsWindow == .empty)
            #expect(d.object(forKey: WhatsNew.untilKey) == nil && d.object(forKey: WhatsNew.versionKey) == nil)
            #expect(!WhatsNew.showsLine(news, seen: "2.8.0", window: app.newsWindow, app: "2.10.0", now: t0))
            #expect(WhatsNew.window(rawWindow, due: false, app: "2.10.0", now: t0) == .empty)
            #expect(WhatsNew.window(rawWindow, due: true, app: "2.10.0", now: t0) == validWindow)
        }

        // Empty app never starts a window and never shows a line; non-finite or too-early dates never start or show.
        #expect(WhatsNew.window(.empty, due: true, app: "", now: t0) == .empty)
        #expect(WhatsNew.window(validWindow, due: true, app: "", now: t0) == .empty)
        #expect(WhatsNew.window(validWindow, due: false, app: "", now: t0) == validWindow)
        #expect(WhatsNew.window(.empty, due: true, app: "2.10.0", now: Date(timeIntervalSince1970: .nan)) == .empty)
        #expect(WhatsNew.window(.empty, due: true, app: "2.10.0", now: Date(timeIntervalSince1970: .infinity)) == .empty)
        #expect(WhatsNew.window(.empty, due: true, app: "2.10.0", now: Date(timeIntervalSince1970: -.infinity)) == .empty)
        #expect(WhatsNew.window(.empty, due: true, app: "2.10.0", now: Date(timeIntervalSince1970: -10 * 86_400)) == .empty)

        #expect(!WhatsNew.showsLine(news, seen: "2.8.0", window: validWindow, app: "", now: t0))
        #expect(!WhatsNew.showsLine(news, seen: "2.8.0", window: WhatsNew.Window(version: "", until: validUntil), app: "", now: t0))
        #expect(!WhatsNew.showsLine(news, seen: "2.8.0", window: validWindow, app: "2.10.0", now: Date(timeIntervalSince1970: .nan)))
        #expect(!WhatsNew.showsLine(news, seen: "2.8.0", window: validWindow, app: "2.10.0", now: Date(timeIntervalSince1970: .infinity)))
        #expect(!WhatsNew.showsLine(news, seen: "2.8.0", window: validWindow, app: "2.10.0", now: Date(timeIntervalSince1970: -.infinity)))
    }

    @Test func markNewsSeenClearsWindowAndPreventsReopen() throws {
        let d = Self.empty()
        let news = try Self.sampleNews(app: "2.10.0")
        let t0 = Self.sampleStart
        let seed = try Self.app(d, "2.8.0", news: try Self.sampleNews(app: "2.8.0"), now: t0)
        seed.settings.servers = [ModelServer(url: "http://127.0.0.1:1", name: "Kite")]

        let app = try Self.app(d, "2.10.0", news: news, now: t0)
        #expect(app.syncNewsWindow(now: t0))
        app.markNewsSeen()
        #expect(app.settings.newsSeen == "2.10.0")
        #expect(app.newsWindow == .empty)
        #expect(d.object(forKey: WhatsNew.untilKey) == nil && d.object(forKey: WhatsNew.versionKey) == nil)
        #expect(!app.syncNewsWindow(now: t0))

        let reopened = try Self.app(d, "2.10.0", news: news, now: t0.addingTimeInterval(60))
        #expect(reopened.newsWindow == .empty)
        #expect(!reopened.syncNewsWindow(now: t0.addingTimeInterval(60)))
    }

    @Test func chatNavigationDoesNotClearLineOrWindow() throws {
        let d = Self.empty()
        let news = try Self.sampleNews(app: "2.10.0")
        let t0 = Self.sampleStart
        let seed = try Self.app(d, "2.8.0", news: try Self.sampleNews(app: "2.8.0"), now: t0)
        seed.settings.servers = [ModelServer(url: "http://127.0.0.1:1", name: "Kite")]

        let app = try Self.app(d, "2.10.0", news: news, now: t0)
        #expect(app.syncNewsWindow(now: t0))
        let beforeWindow = app.newsWindow
        #expect(!beforeWindow.isEmpty)
        let router = Router(app)
        let chat = Chat(title: "Kite notes", system: "")
        app.store.context.insert(chat)
        try app.store.context.save()

        router.open(chat)
        #expect(!router.path.isEmpty)
        router.path = []

        #expect(app.settings.newsSeen == "2.8.0")
        #expect(app.newsWindow == beforeWindow)
        #expect(d.double(forKey: WhatsNew.untilKey) == beforeWindow.until)
        #expect(d.string(forKey: WhatsNew.versionKey) == "2.10.0")
        #expect(app.syncNewsWindow(now: t0.addingTimeInterval(3_600)))
    }

    @Test func backupRestoreDoesNotCarryExpiryWindow() async throws {
        let encodedSettings = try #require(JSONSerialization.jsonObject(with: JSONEncoder().encode(Settings())) as? [String: Any])
        #expect(encodedSettings[WhatsNew.untilKey] == nil)
        #expect(encodedSettings[WhatsNew.versionKey] == nil)

        let t0 = Self.sampleStart
        let sourceDefaults = Self.empty()
        let sourceSeed = try Self.app(sourceDefaults, "2.8.0", news: try Self.sampleNews(app: "2.8.0"), now: t0)
        sourceSeed.settings.servers = [ModelServer(url: "http://127.0.0.1:1", name: "Kite")]
        let source = try Self.app(sourceDefaults, "2.10.0", news: try Self.sampleNews(app: "2.10.0"), now: t0)
        #expect(source.syncNewsWindow(now: t0))
        #expect(!source.newsWindow.isEmpty)

        let file = FileManager.default.temporaryDirectory.appending(path: "whats-new-backup-\(UUID().uuidString).cbk")
        defer { try? FileManager.default.removeItem(at: file) }
        _ = try await BackupMake.write(source, pass: "", pictures: false, to: file)

        let targetDefaults = Self.empty()
        let targetSeed = try Self.app(targetDefaults, "2.8.0", news: try Self.sampleNews(app: "2.8.0"), now: t0)
        targetSeed.settings.servers = [ModelServer(url: "http://127.0.0.1:1", name: "Kite")]
        let target = try Self.app(targetDefaults, "2.10.0", news: try Self.sampleNews(app: "2.10.0"), now: t0.addingTimeInterval(2 * 86_400))
        #expect(target.syncNewsWindow(now: t0.addingTimeInterval(2 * 86_400)))
        let targetWindow = target.newsWindow
        #expect(targetWindow != source.newsWindow)

        _ = try await BackupRestore.run(target, file, pass: "")
        #expect(target.newsWindow == targetWindow)
        #expect(targetDefaults.double(forKey: WhatsNew.untilKey) == targetWindow.until)
        #expect(targetDefaults.string(forKey: WhatsNew.versionKey) == targetWindow.version)

        let cleanDefaults = Self.empty()
        let clean = try Self.app(cleanDefaults, "2.10.0", news: try Self.sampleNews(app: "2.10.0"), now: t0)
        #expect(clean.newsWindow == .empty)
        _ = try await BackupRestore.run(clean, file, pass: "")
        #expect(clean.newsWindow == .empty)
        #expect(cleanDefaults.object(forKey: WhatsNew.untilKey) == nil && cleanDefaults.object(forKey: WhatsNew.versionKey) == nil)
    }
}
