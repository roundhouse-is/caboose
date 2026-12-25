import Foundation
import Synchronization
import Testing
@testable import Caboose

/// The cases of DriveTest on Android.
@MainActor final class DriveTests {
    private let web: StandIn, google: DriveStandIn, secrets = Secrets(saved: false), drive: Drive, folder = URL.temporaryDirectory.appending(path: "drive-\(UUID().uuidString)")
    nonisolated(unsafe) private let carrier: DriveSend
    private static let bytes = Data((0..<700_000).map { UInt8(truncatingIfNeeded: $0 &* 2_654_435_761 >> 13) })
    private var bytes: Data { Self.bytes }
    private var kept: DriveUpload?
    private var file: URL { folder.appending(path: "b.cbk") }
    private final class Clock { var now = Date(timeIntervalSince1970: 1_000_000), pauses = 0 }
    private let clock = Clock()

    /// The page of the stand-in says yes at once, and what it leads to is the end of the sheet.
    static func browser(_ page: URL, _ scheme: String) async throws -> URL {
        final class Stop: NSObject, URLSessionTaskDelegate { func urlSession(_ s: URLSession, task: URLSessionTask, willPerformHTTPRedirection r: HTTPURLResponse, newRequest: URLRequest, completionHandler: @escaping (URLRequest?) -> Void) { completionHandler(nil) } }
        let (_, r) = try await URLSession.shared.data(from: page, delegate: Stop())
        let to = try #require((r as? HTTPURLResponse)?.value(forHTTPHeaderField: "Location"))
        #expect(to.hasPrefix(scheme + ":/oauth?"))
        return try #require(URL(string: to))
    }

    init() async throws {
        web = try StandIn(); google = DriveStandIn(web)
        let c = clock
        carrier = DriveSend(.ephemeral)
        drive = Drive(secrets, hosts: DriveHosts(standIn: web.url), client: "1-a.apps.googleusercontent.com", carrier: carrier) { c.now }
        drive.pause = { _ in c.pauses += 1 }
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        try bytes.write(to: file)
        #expect(await drive.signIn(Self.browser))
        google.forget()
    }
    deinit { carrier.invalidate(); try? FileManager.default.removeItem(at: folder) }

    private func up(_ at: TimeInterval = 50) async throws -> DriveUpload { DriveUpload(name: "caboose-\(Int(at)).cbk", size: bytes.count, md5: try await DriveApi.md5(file), at: Date(timeIntervalSince1970: at), counts: "c", print: "p", byHand: true) }
    @discardableResult private func keep(_ u: DriveUpload? = nil, progress: @escaping (Int) -> Void = { _ in }) async throws -> DriveFile {
        let u = if let u { u } else { try await up() }
        return try await DriveKeeper(api: drive.api, phone: "this") { self.kept = $0 }.keep(file, u, in: try await drive.api.home(), progress: progress)
    }
    private func fault(_ f: () async throws -> Void) async -> DriveFault? { do { try await f(); return nil } catch { return error as? DriveFault } }

    // MARK: Sending

    @Test func aBackupArrivesWholeInTheAppsFolder() async throws {
        var seen: [Int] = []
        let f = try await keep { seen.append($0) }
        #expect(google.stored(f.id) == bytes && f.device == "iPhone" && f.at == Date(timeIntervalSince1970: 50) && f.phone == "this" && seen.last == bytes.count && kept == nil)
        try await keep(up(60))
        #expect(google.files.count(where: \.folder) == 1)
    }
    @Test func anUploadThatBrokeGoesOnWhereItStopped() async throws {
        google.cut = 262_144
        let f = try await keep()
        #expect(google.puts.suffix(2) == ["*/700000", "262144-699999/700000"] && google.stored(f.id) == bytes && clock.pauses == 1)
        #expect(!FileManager.default.fileExists(atPath: folder.appending(path: "rest.cbk").path))
    }
    @Test func anUploadGoesOnAfterTheAppWasClosed() async throws {
        google.first = { $0.hasPrefix("PUT") ? .init(pieces: [], silent: true) : nil }
        #expect(await fault { try await self.keep() }?.kind == .offline)
        #expect(clock.pauses == DriveApi.tries - 1, "it gives up after a while")
        let was = try #require(kept)
        google.first = nil; google.arrived(524_288, of: bytes); google.forget()
        try await keep(was)
        #expect(google.puts == ["*/700000", "524288-699999/700000"] && google.sessions.count == 1)
    }
    @Test func anUploadThatHadArrivedIsNotSentAgain() async throws {
        try await keep()
        var u = try await up()
        u.session = "\(web.url)/upload/\(google.sessions.keys.first!)"; google.forget()
        try await keep(u)
        #expect(google.puts == ["*/700000"] && google.names.count == 1)
    }
    @Test func anUploadThatIsOverBeginsAgain() async throws {
        var u = try await up()
        google.open("old"); u.session = "\(web.url)/upload/old"
        try await keep(u)
        #expect(google.names == ["caboose-50.cbk"])
    }
    @Test func aServerThatTakesNothingDoesNotLoopForEver() async throws {
        google.first = { $0.hasPrefix("PUT") ? .init(code: 308, type: "text/plain", pieces: []) : nil }
        #expect(await fault { try await self.keep() }?.kind == .busy)
    }
    @Test func anUploadAddressOnAnotherHostIsRefused() async throws {
        google.first = { $0.hasPrefix("POST /upload") ? .init(headers: ["Location": "https://elsewhere.example/session"], pieces: []) : nil }
        #expect(await fault { try await self.keep() }?.kind == .refused)
    }
    /// Red while one in about 50 of such tasks ended without an answer and the person read the code 0.
    @Test func anUploadThatIsSentOnToAnotherHostSaysTheRealCode() async throws {
        let paths = ["/one", "/two"], to = ["/two", "http://localhost:9/there"]
        for (path, to) in zip(paths, to) { web.on(path) { _ in .init(code: 307, headers: ["Location": to], pieces: []) } }
        var r = URLRequest(url: try #require(URL(string: web.url + "/one")))
        r.httpMethod = "PUT"
        let small = folder.appending(path: "small")
        try Data([1, 2, 3]).write(to: small)
        for n in 0..<300 {
            let a = try await carrier.put(r, n.isMultiple(of: 2) ? small : file) { _ in }
            #expect(DriveFault.of(a.code, a.data).message == "Google Drive refused the request (307).")
        }
    }
    /// The session of iOS that goes on without the app. The simulator has it, but never ends the app for it.
    @Test func theSessionInTheBackgroundSendsTheSame() async throws {
        let c = URLSessionConfiguration.background(withIdentifier: "test-\(UUID().uuidString)")
        c.sessionSendsLaunchEvents = false
        let carrier = DriveSend(c)
        defer { carrier.invalidate() }
        let d = Drive(secrets, hosts: drive.hosts, client: drive.client, carrier: carrier) { [clock] in clock.now }
        d.pause = { _ in }
        let f = try await DriveKeeper(api: d.api, phone: "this") { _ in }.keep(file, up(), in: d.api.home())
        #expect(google.stored(f.id) == bytes)
    }
    @Test func aStalledUploadAndStalledSettleDoNotWaitForever() async throws {
        let up = try await up()
        let session = try await drive.api.begin(up, in: try await drive.api.home(), device: "iPhone", phone: "this")
        let path = try #require(URL(string: session)?.path)
        web.hold(path)
        defer { web.release(path) }

        var req = URLRequest(url: try #require(URL(string: session)))
        req.httpMethod = "PUT"
        req.setValue("bytes 0-\(bytes.count - 1)/\(bytes.count)", forHTTPHeaderField: "Content-Range")
        req.setValue("application/octet-stream", forHTTPHeaderField: "Content-Type")

        let stalled = DriveSend(.ephemeral, quiet: .milliseconds(250))
        defer { stalled.invalidate() }
        let putError = try await done("stalled put") {
            await self.fault { _ = try await stalled.put(req, self.file) { _ in } }
        }
        #expect(putError?.kind == .offline)

        let stuck = Stuck()
        let hung = DriveSend(.ephemeral, quiet: .milliseconds(250), allTasks: { await stuck.here(); return [] })
        defer { hung.invalidate(); stuck.free() }
        try await done("stalled settle") {
            await hung.settle(try #require(URL(string: session))) { _ in }
        }

        let before = web.waiting(path)
        let inv = DriveSend(.ephemeral, quiet: .seconds(600))
        defer { inv.invalidate() }
        let pending = Task { () -> Bool in
            do { _ = try await inv.put(req, self.file) { _ in }; return false }
            catch { return true }
        }
        try await until { self.web.waiting(path) == before + 1 }
        inv.invalidate()
        #expect(try await done("invalidated put") { await pending.value })
    }

    // MARK: What stays

    private func four() { for i in 1...4 { google.add("old\(i)", at: i, phone: "this") } }
    @Test func theNewestThreeOfThisPhoneStay() async throws {
        four(); google.add("other1", at: 1, phone: "another")
        try await keep()
        #expect(google.names == ["old4", "old3", "other1", "caboose-50.cbk"])
    }
    @Test func aBackupThatFailedDeletesNothing() async throws {
        four()
        google.first = { $0.hasPrefix("PUT") ? DriveStandIn.error(403, "storageQuotaExceeded") : nil }
        #expect(await fault { try await self.keep() }?.kind == .full)
        #expect(google.names.count == 4 && !google.log.contains { $0.hasPrefix("DELETE") } && clock.pauses == 0)
    }
    @Test func aDamagedUploadIsRemovedAndTheOldOnesStay() async throws {
        four(); google.damage = true
        #expect(await fault { try await self.keep() }?.kind == .damaged)
        #expect(google.names == ["old1", "old2", "old3", "old4"])
    }
    @Test func aClockThatWentBackDoesNotDeleteTheNewBackup() {
        func f(_ n: Int) -> DriveFile { DriveFile(id: "\(n)", at: Date(timeIntervalSince1970: Double(n)), phone: "p") }
        #expect(DriveKeeper.old([f(1)] + (10...13).map(f), kept: f(1), phone: "p").map(\.id) == ["11", "10"])
    }
    @Test func onlyAFreshUploadWithTheSameSettingsGoesOn() async throws {
        var u = try await up(0)
        u.session = "s"
        func on(_ hours: Double, _ byHand: Bool = false, size: Int? = nil, print: String = "p") -> Bool { u.goesOn(size ?? u.size, print, byHand: byHand, now: Date(timeIntervalSince1970: hours * 3_600)) }
        #expect(on(23) && !on(25) && on(0.5, true) && !on(2, true) && !on(1, print: "other") && !on(1, size: 5))
        u.session = ""; #expect(!on(1))
        let s = BackupState(); var open = s, bare = s
        open.locked = false; bare.pictures = false
        #expect(Set([Backups.print(s, "a"), Backups.print(open, "a"), Backups.print(bare, "a"), Backups.print(s, "b")]).count == 4)
    }

    // MARK: Fetching

    @Test func aBackupComesBackAsItWas() async throws {
        let f = try await keep(), to = folder.appending(path: "back"), all = try await drive.api.backups()
        let broke = Mutex(false)
        google.first = { c in c.hasPrefix("GET /drive/v3/files/") && broke.withLock { let was = $0; $0 = true; return !was } ? .json(503, "") : nil }
        try await drive.api.download(try #require(all.first), to: to) { _ in }
        #expect(all.map(\.id) == [f.id] && (try? Data(contentsOf: to)) == bytes && clock.pauses == 1)
        var other = f
        other.md5 = "0"
        #expect(await fault { try await self.drive.api.download(other, to: to) { _ in } }?.kind == .damaged)
        #expect(!FileManager.default.fileExists(atPath: to.path))
    }

    // MARK: Signing in

    @Test func theSignInAsksForTheAppsOwnFilesOnly() throws {
        let u = try #require(Drive.page(DriveHosts(), "1-a.apps.googleusercontent.com", challenge: "c", state: "s")), q = Dictionary(uniqueKeysWithValues: URLComponents(url: u, resolvingAgainstBaseURL: false)!.queryItems!.map { ($0.name, $0.value) })
        #expect(u.host() == "accounts.google.com" && q["scope"] == "https://www.googleapis.com/auth/drive.file" && q["code_challenge_method"] == "S256" && q["access_type"] == "offline")
        #expect(q["redirect_uri"] == "com.googleusercontent.apps.1-a:/oauth" && q["client_secret"] == nil && q["include_granted_scopes"] == nil)
        #expect(drive.account?.email == "sam@example.com" && drive.ready)
    }
    @Test func withoutAClientDriveIsHiddenAndAnAccountKeepsItsOwn() {
        #expect(!Drive(Secrets(saved: false), client: "").offered)
        let d = Drive(secrets, client: "")
        #expect(d.offered && d.account?.client == "1-a.apps.googleusercontent.com")
    }
    @Test func aSignInWithoutThePermissionOrWithAnotherStateIsRefused() async {
        drive.disconnect(); google.scope = "openid"
        #expect(await !drive.signIn(Self.browser)); #expect(drive.status == .failed(DriveFault.noScope) && drive.account == nil)
        #expect(await !drive.signIn { _, s in URL(string: "\(s):/oauth?code=abc&state=other")! }); #expect(drive.account == nil)
        #expect(await !drive.signIn { _, _ in throw CancellationError() }); #expect(drive.status == .failed("Sign-in was cancelled."))
    }
    @Test func anEndedTokenIsRenewedOnceForMany() async throws {
        clock.now += 3_599
        async let a = drive.api.email(), b = drive.api.email()
        _ = try await (a, b)
        #expect(google.forms.count == 1 && google.forms[0].contains("client_id=1-a.apps.googleusercontent.com") && drive.account?.refresh == "refresh-1")
    }
    @Test func aTokenThatGoogleTurnsDownEarlyIsRenewedOnce() async throws {
        google.token = "other"
        #expect(try await drive.api.email() == "sam@example.com" && google.forms.count == 1)
        google.first = { $0.hasSuffix("about") ? DriveStandIn.error(401, "authError") : nil }
        #expect(await fault { _ = try await self.drive.api.email() }?.kind == .signIn)
        #expect(google.forms.count == 2)
    }
    @Test func aSignInThatEndedKeepsTheNameAndSaysWhy() async {
        clock.now += 3_600; google.renewal = { .json(400, #"{"error":"invalid_grant"}"#) }
        #expect(await fault { _ = try await self.drive.api.email() } == DriveFault(.signIn, Drive.ended))
        #expect(drive.account?.email == "sam@example.com" && drive.account?.refresh == "" && !drive.ready)
        google.forget(); _ = await fault { _ = try await self.drive.api.email() }
        #expect(google.forms.isEmpty, "a dead sign-in is not tried again")
    }
    @Test func aRenewalThatCannotReachGoogleEndsNothing() async {
        clock.now += 3_600; google.renewal = { .json(503, "") }
        #expect(await fault { _ = try await self.drive.api.email() }?.kind == .offline)
        #expect(drive.ready && drive.account?.refresh == "refresh-1")
    }
    @Test func aRenewalDoesNotUndoADisconnect() async throws {
        clock.now += 3_600; web.hold("/token")
        let t = Task { await fault { _ = try await self.drive.api.email() } }
        try await until { self.web.waiting("/token") == 1 }
        drive.disconnect(); web.release("/token")
        _ = await t.value
        #expect(drive.account == nil && secrets[.drive].isEmpty)
    }
    @Test func nothingSecretIsPrinted() async throws {
        var u = try await up()
        u.session = "https://session-1"
        let shown = "\(drive.account!) \(u)"
        #expect(["refresh-1", google.token, "session-1", "sam@example.com"].allSatisfy { !shown.contains($0) })
    }

    // MARK: Faults

    /// The Android app runs the same cases.
    @Test func eachFailureHasItsOwnWordsAndOnlyOneThatPassesIsTriedAgain() throws {
        let url = try #require(Bundle(for: DriveTests.self).url(forResource: "drive-faults", withExtension: "json"))
        for c in try #require(JSON.parse(String(contentsOf: url, encoding: .utf8))?.items) {
            let answer = c["answer"]?.text ?? "", f = DriveFault.of(try #require(c["code"]?.count), Data(answer.utf8))
            #expect(f.kind.rawValue == c["fault"]?.text && f.message == c["line"]?.text?.replacing("your phone", with: "your iPhone") && f.kind.passes == (c["again"] == .bool(true)), "\(answer)")
        }
        #expect(DriveFault.Kind.allCases.filter(\.passes) == [.offline, .busy])
    }
    @Test func noNetworkIsSaidAsThat() async {
        web.sleep(true)
        #expect(await fault { _ = try await self.drive.api.email() }?.message == DriveFault.line(.offline))
    }
}
