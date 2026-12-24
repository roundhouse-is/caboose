import Foundation
import UIKit

nonisolated struct KagiExtraTool: Codable, Equatable, Sendable {
    var name: String
    var title: String = ""
    var description: String = ""
}

nonisolated struct KagiSession: Codable, Equatable, CustomStringConvertible, Sendable {
    var mcpURL: String
    var resource: String
    var issuer: String
    var tokenEndpoint: String
    var revocationEndpoint: String?
    var accessToken: String = ""
    var refreshToken: String = ""
    var expiresAt: Date?
    var scope: String = ""
    var extraTools: [KagiExtraTool] = []
    var quiet: Bool = false

    var signedIn: Bool { !accessToken.isEmpty || !refreshToken.isEmpty }
    var description: String { "KagiSession(redacted)" }
}

/// Manages Kagi OAuth sign-in, Keychain token storage, single-flight refresh, device code fallback, and sign-out.
@Observable final class KagiSignIn {
    enum State: Equatable {
        case idle, waiting
        case deviceCode(uri: String, code: String, expiresAt: Date)
        case working, signedIn, familyMember, noCredit, cancelled, clientRefused, offline
        case failed(String, String)
    }

    private static let keyName = "session"
    private static let earlySeconds: TimeInterval = 60

    private(set) var state: State = .idle
    private(set) var session: KagiSession?
    private(set) var lost: Bool = false
    /// There is a sign-in, and the Keychain does not give it now.
    private(set) var shut = false
    private(set) var signOutNote: Bool = false

    private weak var app: AppModel?
    private var lastDiscovery: KagiAuth.Discovery?
    private var deviceTask: Task<Void, Never>?
    private var refreshing: Task<String?, Error>?
    private var onSearchBy: ((String) -> Void)?

    var isSignedIn: Bool { session?.signedIn == true }
    var deviceOffered: Bool { lastDiscovery?.deviceAuthorizationEndpoint != nil }

    private let keychain: (String, Keychain.Drawer) -> Keychain.Found, write: (String, String, Keychain.Drawer) throws -> Void
    /// The Keychain did not take what `session` is now. Kagi may have dropped the token before it, so it is written again before the next use.
    private var late = false

    init(app: AppModel? = nil, onSearchBy: ((String) -> Void)? = nil, keychain: @escaping (String, Keychain.Drawer) -> Keychain.Found = { Keychain.look($0, in: $1) },
         write: @escaping (String, String, Keychain.Drawer) throws -> Void = { try Keychain.save($0, for: $1, in: $2) }) {
        self.app = app
        self.onSearchBy = onSearchBy
        self.keychain = keychain
        self.write = write
        load()
    }

    private func load() {
        let found = keychain(Self.keyName, .kagi)
        shut = found == .notNow
        guard case .text(let raw) = found else { return }
        session = try? JSONDecoder().decode(KagiSession.self, from: Data(raw.utf8))
        lost = session.map { !$0.signedIn && !$0.quiet } ?? false
    }
    func reopen() { if shut { load() } else if late { saveSession(session) } }

    private func saveSession(_ s: KagiSession?) {
        late = false
        guard let s else {
            Keychain.remove(Self.keyName, in: .kagi)
            return
        }
        guard let data = try? JSONEncoder().encode(s) else { return }
        do { try write(String(decoding: data, as: UTF8.self), Self.keyName, .kagi) } catch { late = true }
    }

    private func setSearchBy(_ id: String) {
        if let onSearchBy { onSearchBy(id) }
        else { app?.settings.searchBy = id; app?.resetSearchStatus() }
    }

    func begin(mcpURL: String = KagiAuth.mcpURL, browser: @escaping (URL) async throws -> URL) async {
        guard state != .waiting, state != .working else { return }
        deviceTask?.cancel(); deviceTask = nil
        signOutNote = false
        state = .working

        let discovery: KagiAuth.Discovery
        do {
            discovery = try await KagiAuth.discover(mcpURL)
        } catch let e as OAuthFault {
            state = e.kind == .network ? .offline : .failed("Not signed in", e.message)
            return
        } catch {
            state = .failed("Not signed in", "Could not start Kagi sign-in.")
            return
        }
        lastDiscovery = discovery

        guard let way = await Loopback.open(host: KagiAuth.home, path: KagiAuth.path) else {
            if discovery.deviceAuthorizationEndpoint != nil {
                await startDeviceCodeInternal(discovery)
            } else {
                state = .failed("Not signed in", "This iPhone did not let Caboose wait for the browser. Use a key instead.")
            }
            return
        }

        state = .waiting
        let woken = NotificationCenter.default.addObserver(forName: UIApplication.willEnterForegroundNotification, object: nil, queue: .main) { _ in
            Task { await way.reopen() }
        }
        defer {
            NotificationCenter.default.removeObserver(woken)
            way.close()
        }

        let verifier = PKCE.word(32)
        let pkceState = PKCE.word(24)
        let challenge = PKCE.challenge(verifier)
        guard let page = KagiAuth.authorizationURL(discovery, redirectURI: way.callback, challenge: challenge, state: pkceState) else {
            state = .failed("Not signed in", "Kagi's sign-in page address is not valid.")
            return
        }

        let back: URL
        do {
            back = try await browser(page)
        } catch {
            state = SignInPage.cancelled(error) ? .cancelled : .failed("Not signed in", SignInPage.shut)
            return
        }

        switch KagiAuth.Reply.of(back, state: pkceState, issuer: discovery.issuer) {
        case .stranger:
            #if DEBUG
            KagiAuth.spike.record(KagiSpikeID.loopback, state: .failed, note: "stranger_state")
            #endif
            state = .failed("Not signed in", "The answer did not belong to this sign-in, so it was not used. Nothing was changed.")
        case .denied:
            #if DEBUG
            KagiAuth.spike.record(KagiSpikeID.loopback, state: .passed, note: "cancelled")
            #endif
            state = .cancelled
        case .refused(let code):
            #if DEBUG
            KagiAuth.spike.record(KagiSpikeID.loopback, state: .failed, note: "auth_\(code)")
            #endif
            state = .clientRefused
        case .code(let code):
            state = .working
            await finishWithCode(discovery, code: code, verifier: verifier, redirectURI: way.callback)
        }
    }

    private func finishWithCode(_ d: KagiAuth.Discovery, code: String, verifier: String, redirectURI: String) async {
        do {
            let (httpStatus, grant) = try await KagiAuth.exchange(d, code: code, verifier: verifier, redirectURI: redirectURI)
            #if DEBUG
            KagiAuth.spike.record(KagiSpikeID.loopback, state: .passed, httpStatus: httpStatus, note: "loopback_ok")
            #endif
            await finishWithGrant(d, grant: grant)
        } catch let e as OAuthFault {
            #if DEBUG
            KagiAuth.spike.record(KagiSpikeID.loopback, state: .failed, note: e.fine.isEmpty ? "exchange_failed" : e.fine)
            #endif
            if e.kind == .network { state = .offline }
            else if e.fine == "invalid_client" || e.fine == "unauthorized_client" { state = .clientRefused }
            else { state = .failed("Not signed in", e.message) }
        } catch {
            state = .failed("Not signed in", "Could not finish Kagi sign-in.")
        }
    }

    private func finishWithGrant(_ d: KagiAuth.Discovery, grant: Grant) async {
        switch await KagiAuth.checkMcpAccess(token: grant.access, mcp: d.mcpURL) {
        case .ok(_, _, _, let extra):
            let saved = KagiSession(
                mcpURL: d.mcpURL,
                resource: d.resource,
                issuer: d.issuer,
                tokenEndpoint: d.tokenEndpoint,
                revocationEndpoint: d.revocationEndpoint,
                accessToken: grant.access,
                refreshToken: grant.refresh,
                expiresAt: grant.seconds > 0 ? Date.now.addingTimeInterval(TimeInterval(grant.seconds)) : nil,
                scope: grant.scope.isEmpty ? d.scope : grant.scope,
                extraTools: extra.map { KagiExtraTool(name: $0.name, title: $0.title, description: $0.description) },
                quiet: false
            )
            saveSession(saved)
            session = saved
            lost = false; shut = false
            setSearchBy(SearchKind.kagi.id)
            state = .signedIn
        // The new sign-in was never kept, so one from before stays and goes on working.
        case .refused(let stage, let httpStatus, let safeCode):
            #if DEBUG
            let tag = "refused_\(stage)_\(safeCode)".trimmingCharacters(in: CharacterSet(charactersIn: "_"))
            KagiAuth.spike.record(KagiSpikeID.errorShape, state: .passed, httpStatus: httpStatus, note: tag)
            #endif
            state = .failed("Not signed in", "Kagi did not accept the new sign-in. Try again.")
        case .familyMember(let stage, let httpStatus, let safeCode):
            #if DEBUG
            let tag = "family_\(stage)_\(safeCode)".trimmingCharacters(in: CharacterSet(charactersIn: "_"))
            KagiAuth.spike.record(KagiSpikeID.errorShape, state: .passed, httpStatus: httpStatus, note: tag)
            #endif
            state = .familyMember
        case .noCredit(let stage, let httpStatus):
            #if DEBUG
            KagiAuth.spike.record(KagiSpikeID.errorShape, state: .passed, httpStatus: httpStatus, note: "nocredit_\(stage)")
            #endif
            state = .noCredit
        case .failed(let stage, let httpStatus, let why):
            #if DEBUG
            KagiAuth.spike.record(KagiSpikeID.errorShape, state: .failed, httpStatus: httpStatus > 0 ? httpStatus : nil, note: "check_\(stage)")
            #endif
            state = why == "No connection" ? .offline : .failed("Not signed in", why)
        }
    }

    func startDeviceCode(mcpURL: String = KagiAuth.mcpURL) async {
        deviceTask?.cancel(); deviceTask = nil
        state = .working
        let d: KagiAuth.Discovery
        if let cached = lastDiscovery {
            d = cached
        } else {
            do {
                d = try await KagiAuth.discover(mcpURL)
                lastDiscovery = d
            } catch let e as OAuthFault {
                state = e.kind == .network ? .offline : .failed("Not signed in", e.message)
                return
            } catch {
                state = .failed("Not signed in", "Could not reach Kagi.")
                return
            }
        }
        await startDeviceCodeInternal(d)
    }

    private func startDeviceCodeInternal(_ d: KagiAuth.Discovery) async {
        guard d.deviceAuthorizationEndpoint != nil else {
            state = .failed("Not signed in", "Kagi did not offer a device code. Use a key instead.")
            return
        }
        let grant: KagiAuth.DeviceGrant
        do {
            grant = try await KagiAuth.startDeviceCode(d)
        } catch let e as OAuthFault {
            state = e.kind == .network ? .offline : .failed("Not signed in", e.message)
            return
        } catch {
            state = .failed("Not signed in", "Could not get a device code.")
            return
        }
        let deadline = Date.now.addingTimeInterval(TimeInterval(grant.expiresInSec))
        state = .deviceCode(uri: grant.verificationURI, code: grant.userCode, expiresAt: deadline)
        deviceTask = Task {
            var waitSec = grant.intervalSec
            while Date.now < deadline, !Task.isCancelled {
                try? await Task.sleep(for: .seconds(waitSec))
                if Task.isCancelled { return }
                switch await KagiAuth.pollDeviceCode(d, deviceCode: grant.deviceCode) {
                case .pending: break
                case .slowDown: waitSec += 5
                case .expired:
                    state = .failed("Code expired", "The 5-minute code expired. Try again.")
                    return
                case .denied:
                    state = .cancelled
                    return
                case .ready(let tokens):
                    #if DEBUG
                    KagiAuth.spike.record(KagiSpikeID.loopback, state: .fallback, httpStatus: 200, note: "device_code_ok")
                    #endif
                    state = .working
                    await finishWithGrant(d, grant: tokens)
                    return
                case .failed(let code, _):
                    state = .failed("Not signed in", "Kagi refused the code (\(code)).")
                    return
                }
            }
            if !Task.isCancelled {
                state = .failed("Code expired", "The 5-minute code expired. Try again.")
            }
        }
    }

    func cancel() {
        deviceTask?.cancel(); deviceTask = nil
        state = .idle
    }

    func resetStatus() {
        switch state {
        case .waiting, .working, .deviceCode: break
        default: state = .idle
        }
    }

    func dismissSignOutNote() { signOutNote = false }

    func dismissLost() {
        if var s = session, !s.signedIn {
            s.quiet = true
            saveSession(s)
            session = s
        }
        lost = false
    }

    func signOut(clearChoice: Bool = true) async {
        deviceTask?.cancel(); deviceTask = nil
        let cur = session
        saveSession(nil)
        session = nil; shut = false
        lost = false
        if let cur, !cur.refreshToken.isEmpty {
            _ = await KagiAuth.revoke(cur.revocationEndpoint, refreshToken: cur.refreshToken)
        }
        if clearChoice, app?.settings.search == .kagi { setSearchBy("") }
        else if clearChoice, onSearchBy != nil { setSearchBy("") }
        signOutNote = true
        state = .idle
    }

    func bearerIfSignedIn() -> Bearer? {
        guard isSignedIn || shut else { return nil }
        return bearer()
    }

    func bearer() -> Bearer {
        Bearer(
            token: { [weak self] rejected in
                guard let self else { return nil }
                return try await self.accessToken(rejected: rejected)
            },
            refused: { [weak self] in
                Task { @MainActor in self?.lose("Kagi did not accept the sign-in.", renews: true) }
            }
        )
    }

    /// `renews`: two refusals can be a bad hour of Kagi. What renews the sign-in stays, so that the next search tries it by itself.
    private func lose(_ why: String, renews: Bool = false) {
        if var s = session {
            s.accessToken = ""
            if !renews { s.refreshToken = "" }
            s.expiresAt = nil
            s.quiet = false
            saveSession(s)
            session = s
        }
        lost = true
        state = .failed("Kagi signed out", why)
    }

    private func accessToken(rejected: String?) async throws -> String? {
        if let t = refreshing { return try await t.value }
        let task = Task<String?, Error> {
            reopen()
            if shut { throw KeyShut("sign-in for Kagi") }
            guard let s = session else { return nil }
            guard s.signedIn else { throw MCPFault.signIn }
            let fresh = !s.accessToken.isEmpty && s.accessToken != rejected && (s.expiresAt == nil || s.expiresAt!.addingTimeInterval(-Self.earlySeconds) > .now)
            if fresh { return s.accessToken }
            guard !s.refreshToken.isEmpty else {
                lose("Kagi signed out. Sign in again.")
                throw MCPFault.signIn
            }
            do {
                let (_, grant) = try await KagiAuth.refresh(tokenEndpoint: s.tokenEndpoint, resource: s.resource, refreshToken: s.refreshToken)
                var updated = s
                updated.accessToken = grant.access
                if !grant.refresh.isEmpty { updated.refreshToken = grant.refresh }
                updated.expiresAt = grant.seconds > 0 ? Date.now.addingTimeInterval(TimeInterval(grant.seconds)) : nil
                if !grant.scope.isEmpty { updated.scope = grant.scope }
                updated.quiet = false
                saveSession(updated)
                session = updated
                if lost { lost = false; resetStatus() }
                return updated.accessToken
            } catch let e as OAuthFault {
                if e.kind == .grant || e.kind == .client {
                    lose("Kagi signed out. Sign in again.")
                    throw MCPFault.signIn
                }
                if e.kind == .network, !s.accessToken.isEmpty, s.accessToken != rejected, s.expiresAt == nil || s.expiresAt! > .now {
                    return s.accessToken
                }
                throw MCPFault(e.message)
            }
        }
        refreshing = task
        defer { refreshing = nil }
        return try await task.value
    }

    #if DEBUG
    func runSpikeRestProbe() async -> Int? {
        guard let token = try? await accessToken(rejected: nil) else { return nil }
        let code = await KagiAuth.probeRestWithToken(token)
        if let code {
            let st: SpikeRowState = (200..<300).contains(code) ? .passed : .fallback
            let note = (200..<300).contains(code) ? "rest_accepted" : "mcp_only"
            KagiAuth.spike.record(KagiSpikeID.restToken, state: st, httpStatus: code, note: note)
        } else {
            KagiAuth.spike.record(KagiSpikeID.restToken, state: .failed, note: "network")
        }
        return code
    }

    func runSpikeRefusedKeyProbe() async -> KagiAuth.McpCheck {
        let res = await KagiAuth.probeRefusedKeyInit()
        switch res {
        case .familyMember(let stage, let code, _), .refused(let stage, let code, _):
            KagiAuth.spike.record(KagiSpikeID.refusedKeyInit, state: .passed, httpStatus: code, note: "refused_at_\(stage)")
        case .failed(let stage, let code, _):
            KagiAuth.spike.record(KagiSpikeID.refusedKeyInit, state: .fallback, httpStatus: code > 0 ? code : nil, note: "failed_at_\(stage)")
        default:
            KagiAuth.spike.record(KagiSpikeID.refusedKeyInit, state: .fallback, note: "unexpected_ok")
        }
        return res
    }

    func seed(_ s: KagiSession?, state: State, lost: Bool = false, signOutNote: Bool = false) {
        deviceTask?.cancel(); deviceTask = nil
        saveSession(s)
        self.session = s
        self.lost = lost
        self.signOutNote = signOutNote
        self.state = state
    }
    #endif
}
