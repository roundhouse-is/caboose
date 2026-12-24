import Foundation
import Testing
@testable import Caboose

/// What may mark a mailbox as refused: a refused sign-in, twice with time between, and nothing else. From the answer of the server to what is stored.
@MainActor final class MailRefusedTests {
    private let server: MailStandIn, folder = URL.temporaryDirectory.appending(path: UUID().uuidString, directoryHint: .isDirectory)
    private var now = Date(timeIntervalSince1970: 1_800_000_000), found: Keychain.Found?
    private let refused = "NO [AUTHENTICATIONFAILED] Invalid credentials", minute = 60.0

    init() throws {
        server = try MailStandIn(password: "app-password", mails: ["Subject: a\n\na\n"])
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
    }
    private var logins: Int { server.commands.count { $0 == "LOGIN" } }
    private func open(_ secrets: Secrets = Secrets(saved: false)) -> Mailboxes {
        let m = Mailboxes(folder: folder, secrets: secrets, now: { self.now }), port = server.imapPort
        m.connect = { _ in try await MailSocket.plain(port) }
        return m
    }
    private func keep(_ m: Mailboxes, _ address: String = "me@example.test") throws -> Int { try m.keep(Mailbox(address, Providers.gmail), "app-password") }
    /// One look, as the folder job does it, with what it stores.
    @discardableResult private func look(_ m: Mailboxes, _ id: Int) async -> MailFault.Kind? {
        do { _ = try await m.desk.look(["ALL"], 5, only: [id]); return nil } catch {
            // A refusal goes to the model in words of its own.
            if let f = error as? MailFault { return f.kind }
            if case .failed(let k) = m[id]!.state { return k }
            return nil
        }
    }

    @Test func aNoToACommandIsNotAboutThePassword() async throws {
        let m = open(), id = try keep(m)
        for code in ["NO [SERVERBUG] Internal error", "NO [LIMIT] slow down", "NO [AUTHENTICATIONFAILED] odd, but not here", "BAD what", "NO Postfach gesperrt"] {
            for command in ["EXAMINE", "UID SEARCH", "UID FETCH"] {
                server.refuse(command, code)
                #expect(await look(m, id) != nil)
                #expect(m.works(m[id]!) && m[id]!.refusals == 0, "\(command) \(code)")
                server.heal()
                #expect(await look(m, id) == nil && m[id]!.state == .ready)
            }
        }
        server.refuse("APPEND", "NO [OVERQUOTA] full")
        _ = try? await m.desk.draft(Arguments(#"{"to":"dana@friends.example","subject":"Hi","body":"text","mode":"drafts"}"#)!)
        #expect(m[id]!.state == .failed(.slow) && m.works(m[id]!))
    }
    @Test func onlyASecondNoAtALaterTimeMarksAMailbox() async throws {
        let secrets = Secrets(saved: false), m = open(secrets), id = try keep(m)
        server.refuse("LOGIN", refused)
        #expect(await look(m, id) == .refusedOnce && m.works(m[id]!), "once is not enough")
        for _ in 0..<20 { now += minute; #expect(await look(m, id) == .refusedOnce) }
        #expect(logins == 1, "no job asks again in between")
        let again = open(secrets)
        #expect(await look(again, id) == .refusedOnce && logins == 1, "nor after a new start of the app")
        now += 15 * minute
        #expect(await look(again, id) == .passwordRefused && !again.works(again[id]!) && again[id]!.state == .failed(.passwordRefused))
        await look(again, id)
        #expect(logins == 2, "wrong password, all jobs: two sign-ins")
    }
    @Test func onceRefusedAndThenLetInLeavesNoTrace() async throws {
        let m = open(), id = try keep(m)
        server.refuse("LOGIN", refused); await look(m, id)
        server.heal(); now += 31 * minute
        #expect(await look(m, id) == nil && m[id]!.state == .ready && m[id]!.refusals == 0)
        server.refuse("LOGIN", refused)
        #expect(await look(m, id) == .refusedOnce, "the count begins again")
    }
    @Test func aServerThatIsBusyOrHangsUpHasNotRefused() async throws {
        let cases: [(String, String?)] = [("LOGIN", "NO [LIMIT] Too many connections"), ("LOGIN", "NO [UNAVAILABLE] Versuche es nachher"), ("LOGIN", "NO [INUSE] x"), ("LOGIN", "NO [CONTACTADMIN] locked"), ("LOGIN", nil),
                                          ("greeting", "* BYE [LIMIT] go"), ("greeting", "* BYE nein"), ("greeting", nil)]
        for (i, c) in cases.enumerated() {
            let m = open(), id = try keep(m, "box\(i)@example.test")
            server.refuse(c.0, c.1)
            for _ in 0..<3 { #expect(await look(m, id) != nil); now += 31 * minute }
            #expect(m.works(m[id]!) && m[id]!.refusals == 0, "\(c)")
            server.heal()
            #expect(await look(m, id) == nil, "\(c)")
        }
    }
    @Test func aServerThatHangsUpAtTheSignInIsNotAskedAgainAtOnce() async throws {
        let m = open(), id = try keep(m)
        server.refuse("LOGIN", nil)
        for _ in 0..<60 { #expect(await look(m, id) == .other); now += 2 }
        #expect(logins == 2)
    }
    @Test func jobsThatStartTogetherMakeOneSignIn() async throws {
        let m = open(), id = try keep(m)
        server.refuse("LOGIN", refused)
        let jobs = (0..<5).map { _ in Task { await look(m, id) } }
        for j in jobs { #expect(await j.value == .refusedOnce) }
        #expect(logins == 1)
    }
    /// The Keychain of a phone that has just started is shut until the person has unlocked it once.
    @Test func aPasswordThatDoesNotOpenJustNowIsTriedAgain() async throws {
        let id = try keep(open()), good = Keychain.Found.text(#"{"key":"app-password"}"#)
        found = .notNow
        let m = open(Secrets(keychain: { _ in self.found! }))
        #expect(await look(m, id) == .locked && m.works(m[id]!) && m[id]!.state == .ready && logins == 0)
        #expect(MailShown(m[id]!, m).line == "This iPhone cannot open the saved password just now. Caboose tries again.")
        now += 25 * 60 * minute
        #expect(!m.works(m[id]!) && MailShown(m[id]!, m).act == .password, "one that stays shut for a day is asked for")
        found = good
        #expect(await look(m, id) == nil && m[id]!.shutSince == nil && MailShown(m[id]!, m).light == .green, "and still comes back by itself")
    }
    @Test func aPasswordThatIsGoneAsksAtOnceInPlainWords() async throws {
        let id = try keep(open()), m = open(Secrets(keychain: { _ in .gone }))
        #expect(!m.works(m[id]!) && MailShown(m[id]!, m).line == "The password is missing. Enter it again.")
        await #expect(throws: MailFault(.notConnected, "Mail is not connected.")) { try await m.freshCredential(for: id) }
        #expect(m[id]!.state == .ready, "nothing is stored as refused")
    }
    /// The file as the version before wrote it, without the new fields.
    private func marked(_ states: [String], secrets: Secrets) throws -> Mailboxes {
        let m = open(secrets)
        for i in states.indices { _ = try keep(m, "box\(i)@example.test") }
        let file = folder.appending(path: "mail.json")
        var root = try #require(JSONSerialization.jsonObject(with: Data(contentsOf: file)) as? [String: Any]), all = try #require(root["all"] as? [[String: Any]])
        for (i, s) in states.enumerated() {
            for k in ["refusals", "refusedAt", "shutSince"] { all[i][k] = nil }
            all[i]["state"] = ["failed": ["_0": s]]; all[i]["checked"] = now.addingTimeInterval(-40 * minute).timeIntervalSinceReferenceDate
        }
        root["all"] = all
        try JSONSerialization.data(withJSONObject: root).write(to: file)
        return open(secrets)
    }
    @Test func aMailboxMarkedByTheOldVersionWorksAgainWithoutATap() async throws {
        let m = try marked(["passwordRefused", "appPasswordsOff", "other", "cert", "offline", "slow"], secrets: Secrets(saved: false))
        #expect(m.all.count { m.works($0) } == 4 && m[1]!.state == .failed(.passwordRefused))
        await m.recheck(m.all)
        #expect(m.all.allSatisfy { $0.state == .ready && m.works($0) } && logins == 6)
        await m.recheck(m.all)
        #expect(logins == 6, "once")
    }
    @Test func anOldMarkOfAWrongPasswordStaysAfterOneTry() async throws {
        let m = try marked(["passwordRefused"], secrets: Secrets(saved: false))
        server.refuse("LOGIN", refused)
        for _ in 0..<6 { await m.recheck(m.all); now += 10 * minute }
        #expect(m[1]!.state == .failed(.passwordRefused) && logins == 1, "six starts of the app")
    }
    @Test func aWrongPasswordIsNotTriedAtAnyLaterStart() async throws {
        let m = open(), id = try keep(m)
        server.refuse("LOGIN", refused); await look(m, id); now += 31 * minute; await look(m, id)
        for _ in 0..<12 { now += 40 * minute; await m.recheck(m.all) }
        #expect(logins == 2 && m[id]!.state == .failed(.passwordRefused), "it waits for the person")
    }
    @Test func aMailboxThatIsOffIsNotTriedAtTheStart() async throws {
        let m = try marked(["passwordRefused", "other", "other"], secrets: Secrets(saved: false))
        for i in 1...2 { m.change(i) { $0.read = false; $0.send = false } }
        await m.recheck(m.all)
        #expect(logins == 1 && m[1]!.state == .failed(.passwordRefused) && m[3]!.state == .ready)
    }
    /// The page asks as a job does, so opening it does not use up the tries of a good password.
    @Test func openingThePageDoesNotAskWithinTheHalfHour() async throws {
        let m = open(), id = try keep(m)
        server.refuse("LOGIN", refused); await look(m, id)
        for _ in 0..<10 { now += 2 * minute; await m.visit(id) }
        #expect(logins == 1 && m[id]!.state == .failed(.refusedOnce))
        now += 15 * minute; await m.visit(id)
        #expect(logins == 2 && m[id]!.state == .failed(.passwordRefused))
        now += 30; await m.visit(id)
        #expect(logins == 2, "less than a minute ago")
        now += minute; await m.visit(id)
        #expect(logins == 3)
    }
    /// What the person does while a try is on its way stands, whatever comes of the try.
    @Test func aTryWritesNothingOverWhatThePersonDidMeanwhile() async throws {
        for answer in [nil, refused] {
            let m = open(), port = server.imapPort
            server.heal(); if let answer { server.refuse("LOGIN", answer) }
            func during(_ id: Int, _ act: @escaping @MainActor () -> Void) async { m.connect = { _ in let w = try await MailSocket.plain(port); await act(); return w }; await m.check(m[id]!, tap: false) }
            let a = try keep(m, "a@example.test"); m.change(a) { $0.refusals = 1; $0.state = .failed(.refusedOnce) }
            await during(a) { _ = try? m.keep(Mailbox("a@example.test", Providers.gmail), "new") }
            #expect(m[a]!.state == .ready && m[a]!.refusals == 0 && m.password(m[a]!) == "new", "a new password, \(answer ?? "let in")")
            let b = try keep(m, "b@example.test")
            await during(b) { m.remove(m[b]!) }
            #expect(m[b] == nil)
            let c = try keep(m, "c@example.test")
            await during(c) { m.change(c) { $0.read = false; $0.send = false } }
            #expect(!m[c]!.read && !m[c]!.send)
        }
    }
    @Test func theListOfTheStartIsLookedAtAgainBeforeEachOne() async throws {
        let m = try marked(["other", "other"], secrets: Secrets(saved: false)), port = server.imapPort
        m.connect = { _ in let w = try await MailSocket.plain(port); await MainActor.run { m.change(2) { $0.read = false; $0.send = false } }; return w }
        await m.recheck(m.all)
        #expect(m[1]!.state == .ready && m[2]!.state == .failed(.other) && logins == 1)
    }
    /// Some servers never say that a password is wrong.
    @Test func aServerThatNeverAnswersOffersBothWaysAfterSomeHours() async throws {
        for (i, answer) in [nil, "NO [UNAVAILABLE] x", "NO [CONTACTADMIN] x"].enumerated() {
            let m = open(), id = try keep(m, "box\(i)@example.test"), began = now
            server.heal(); server.refuse("LOGIN", answer)
            while now.timeIntervalSince(began) < 180 * minute { await look(m, id); #expect(MailShown(m[id]!, m).act == .again); now += 31 * minute }
            now += 60 * minute; await look(m, id)
            let s = MailShown(m[id]!, m)
            #expect(s.light == .amber && s.act == .password && s.again && s.line.hasPrefix("Gmail has not answered since ") && !s.line.contains("refused"), "\(s.line)")
            #expect(m.works(m[id]!), "it is still tried")
            server.heal(); server.refuse("EXAMINE", "NO [SERVERBUG] x"); now += 31 * minute; await look(m, id)
            #expect(MailShown(m[id]!, m).act == .again, "it let Caboose in")
        }
    }
    @Test func anOldMarkStaysInDoubtUntilThereIsAnAnswer() async throws {
        let secrets = Secrets(saved: false), m = try marked(["passwordRefused"], secrets: secrets)
        server.refuse("greeting", nil)
        await m.recheck(m.all)
        #expect(m.works(m[1]!), "without a server it goes on as any mailbox")
        m.change(1) { $0.state = .failed(.passwordRefused); $0.checked = now }
        server.heal(); now += 2 * minute
        let next = open(secrets)
        await next.recheck(next.all)
        #expect(next[1]!.state == .ready, "stopped before the answer, and tried at the next start")
    }
    @Test func tryAgainAsksAtOnceAndSaysWhatCame() async throws {
        let m = open(), id = try keep(m)
        server.refuse("LOGIN", refused); await look(m, id); now += 31 * minute; await look(m, id)
        let shown = MailShown(m[id]!, m)
        #expect(shown.light == .red && shown.act == .password && shown.again)
        await m.check(m[id]!)
        #expect(logins == 3 && m[id]!.state == .failed(.passwordRefused))
        server.heal(); await m.check(m[id]!)
        #expect(m[id]!.state == .ready && m[id]!.refusals == 0)
    }
    @Test func aRefusedOAuthSignInGetsASecondTryToo() async throws {
        let m = open(), id = try m.keepOAuth(Mailbox("sam@outlook.com", MailOAuth.outlook), token: MailOAuthToken(access: "T", refresh: "R", expiresAt: now.addingTimeInterval(1e6), scope: "", clientId: "c", tenant: "common"))
        server.refuse("AUTHENTICATE", refused)
        #expect(await look(m, id) == .refusedOnce && m.works(m[id]!)); now += 31 * minute
        #expect(await look(m, id) == .signInAgain && !m.works(m[id]!))
    }
    /// What was just typed goes to the server without the door.
    @Test func aTypedPasswordIsWrongAtOnce() async throws {
        for no in [refused, "NO nein"] {
            server.refuse("LOGIN", no)
            let c = ImapClient(try await MailSocket.plain(server.imapPort))
            try await c.greeting()
            await #expect { try await c.login("a@b.example", "x") } throws: { ($0 as? MailFault)?.kind == .passwordRefused }
        }
        let m = open(), id = try keep(m)
        server.refuse("LOGIN", refused); await look(m, id); now += 31 * minute; await look(m, id)
        server.heal(); _ = try keep(m)
        #expect(await look(m, id) == nil && m[id]!.refusals == 0, "a new password forgets what the old one met")
    }
    @Test func aRefusalOfTheServerForSendingLeavesTheReadingAlone() throws {
        let m = open(), id = try keep(m)
        var f = MailFault.refusal(""); f.sending = true
        m.heard(m[id]!, f)
        #expect(m[id]!.state == .ready)
    }
    @Test func nothingThatIsTriedAgainIsRed() throws {
        let m = open(), id = try keep(m)
        for k in [MailFault.Kind.offline, .slow, .other, .refusedOnce] {
            m.change(id) { $0.state = .failed(k) }
            #expect(MailShown(m[id]!, m).light == .amber && MailShown(m[id]!, m).act == .again, "\(k)")
        }
    }
}
