import AuthenticationServices
import SwiftUI
import UIKit

struct KagiSearchView: View {
    @Binding var title: String
    let onBack: () -> Void

    @Environment(AppModel.self) private var app
    @Environment(\.openURL) private var openURL
    @Environment(\.webAuthenticationSession) private var web
    @Environment(\.dynamicTypeSize) private var type

    @State private var keyMode = false
    @State private var spikeMode = false
    @State private var typed = ""
    @State private var busy = false
    @State private var keyResult: (ok: Bool, words: String)?
    @FocusState private var typing: Bool

    var body: some View {
        let kagi = app.kagi
        Group {
            #if DEBUG
            if spikeMode && KagiAuth.spikeEnabled {
                KagiSpikeView { spikeMode = false }
            } else if keyMode {
                guidedKeyView
            } else {
                mainView(kagi)
            }
            #else
            if keyMode {
                guidedKeyView
            } else {
                mainView(kagi)
            }
            #endif
        }
        .onAppear {
            #if DEBUG
            if app.kagiStartSpike && KagiAuth.spikeEnabled {
                spikeMode = true
                app.kagiStartSpike = false
            }
            #endif
            updateTitle()
        }
        .onChange(of: keyMode) { updateTitle() }
        .onChange(of: spikeMode) { updateTitle() }
        .onDisappear {
            kagi.resetStatus()
            kagi.dismissSignOutNote()
        }
    }

    private func updateTitle() {
        if spikeMode { title = "Kagi spike" }
        else if keyMode { title = "Kagi key" }
        else { title = "Kagi" }
    }

    @ViewBuilder
    private func mainView(_ kagi: KagiSignIn) -> some View {
        let own = app.settings.search == .kagi
        let savedKey = app.searchLogin(.kagi).key
        let signedIn = kagi.isSignedIn

        switch kagi.state {
        case .waiting:
            SearchToneCard(tone: "amber", title: "Kagi is open in your browser", words: "When you have signed in there, this page goes on by itself.")
            Button("Open the page again") { startSignIn(kagi) }.buttonStyle(OutlineButton())
            if kagi.deviceOffered {
                Button("The browser did not come back") { Task { await kagi.startDeviceCode() } }.buttonStyle(OutlineButton())
            }
            Button("Cancel") { kagi.cancel() }.buttonStyle(WordButton(color: Ink.soft))

        case .deviceCode(let uri, let code, _):
            Text(type.isAccessibilitySize ? "No answer yet" : "The browser did not come back").voice(.strong)
            Text(type.isAccessibilitySize ? "Open this page, then type the code." : "Open this page in any browser and type the code. It works for 5 minutes.").voice(.small, Ink.soft)
            Text(uri).voice(.mono).fixedSize(horizontal: false, vertical: true)
            let spoken = "Code: " + code.map(String.init).joined(separator: ", ")
            Text(code)
                .font(Face.mono(type.isAccessibilitySize ? 22 : 26, 700))
                .tracking(2)
                .lineLimit(1)
                .minimumScaleFactor(0.5)
                .frame(maxWidth: .infinity)
                .padding(.horizontal, 12).padding(.vertical, 14)
                .overlay { RoundedRectangle(cornerRadius: 14).strokeBorder(Ink.edge, style: StrokeStyle(lineWidth: 2, dash: [6, 4])) }
                .accessibilityLabel(spoken)
            Button("Open the page") { if let u = URL(string: uri) { openURL(u) } }.buttonStyle(MainButton())
            HStack(spacing: 8) {
                Lamp(color: Ink.amber, pulse: true)
                Text("Waiting for Kagi").voice(.small, Ink.soft)
            }
            Button("Cancel") { kagi.cancel() }.buttonStyle(WordButton(color: Ink.soft))

        case .working:
            SearchToneCard(tone: "amber", title: "Signing in", words: "Checking Kagi's search tool. This sends no search.")

        case .familyMember:
            SearchToneCard(tone: "red", title: "Only the owner can sign in", words: "On a Kagi Family or Team plan, Kagi makes keys for the owner only. Ask the owner for a key.")
            Button("Use a key instead") {
                kagi.resetStatus()
                keyMode = true
            }.buttonStyle(MainButton())
            Button("Cancel") { kagi.resetStatus() }.buttonStyle(WordButton(color: Ink.soft))
            #if DEBUG
            if KagiAuth.spikeEnabled {
                Button("Kagi spike") { spikeMode = true }.buttonStyle(WordButton(color: Ink.soft)).frame(maxWidth: .infinity)
            }
            #endif

        case .noCredit:
            SearchToneCard(tone: "amber", title: "Kagi took no more searches", words: "Your limit at Kagi may be reached, or Kagi needs a card on file: Settings, API, Billing. The built-in search answers meanwhile.")
            Button("Try again") { startSignIn(kagi) }.buttonStyle(OutlineButton())
            Button("Use a key instead") {
                kagi.resetStatus()
                keyMode = true
            }.buttonStyle(WordButton())

        case .cancelled:
            SearchToneCard(tone: "amber", title: "Not signed in", words: "You came back without saying yes. Nothing was changed.")
            Button("Try again") { startSignIn(kagi) }.buttonStyle(MainButton())
            Button("Use a key instead") {
                kagi.resetStatus()
                keyMode = true
            }.buttonStyle(WordButton())

        case .clientRefused:
            SearchToneCard(tone: "red", title: "Kagi did not accept the sign-in", words: "Kagi refused this sign-in client. You can still paste a key from Kagi.")
            Button("Use a key instead") {
                kagi.resetStatus()
                keyMode = true
            }.buttonStyle(MainButton())
            Button("Try again") { startSignIn(kagi) }.buttonStyle(WordButton(color: Ink.soft))

        case .offline:
            SearchToneCard(tone: "amber", title: "No connection", words: "This phone cannot reach Kagi. Nothing was changed.")
            Button("Try again") { startSignIn(kagi) }.buttonStyle(MainButton())
            Button("Use a key instead") {
                kagi.resetStatus()
                keyMode = true
            }.buttonStyle(WordButton())

        case .failed(let t, let line):
            SearchToneCard(tone: "amber", title: t, words: line)
            idleBody(kagi, own: own, savedKey: savedKey, signedIn: signedIn)

        case .idle, .signedIn:
            idleBody(kagi, own: own, savedKey: savedKey, signedIn: signedIn)
        }
    }

    @ViewBuilder
    private func idleBody(_ kagi: KagiSignIn, own: Bool, savedKey: String, signedIn: Bool) -> some View {
        if kagi.signOutNote {
            SearchToneCard(tone: "none", title: "Signed out of Kagi", words: "The key Kagi made for you stays at Kagi. You can delete it there: Settings, API.")
        }

        if app.searchShut(.kagi) { SearchShutCard(service: "Kagi") }
        if own && (signedIn || !savedKey.isEmpty) {
            SearchToneCard(
                tone: "green",
                title: "In use",
                words: signedIn && savedKey.isEmpty
                    ? "Signed in to Kagi. Every web search in chats, Live, runs and research goes to Kagi."
                    : "Kagi key saved. Every web search in chats, Live, runs and research goes to Kagi."
            )
            KagiCostCard(
                headline: nil,
                body: "About 1.2 cents a search, billed by Kagi. A research plan says how many it makes before it starts.",
                limitLine: nil
            )
            Toggle(isOn: Binding(get: { app.settings.searchFreeFallback }, set: { app.settings.searchFreeFallback = $0 })) {
                VStack(alignment: .leading, spacing: 2) {
                    Text("When Kagi fails, use the free ones").voice(.body)
                    Text("Parallel, Tavily, Firecrawl, Exa, Wikipedia. Off: the search stops and says why.").voice(.small, Ink.soft)
                }
            }.tint(Ink.green)

            let extra = kagi.session?.extraTools ?? []
            if !extra.isEmpty {
                Stencil("Also from Kagi", Ink.soft).padding(.top, 6)
                ForEach(extra, id: \.name) { t in
                    VStack(alignment: .leading, spacing: 6) {
                        Text(t.title.isEmpty ? t.name : t.title).voice(.strong)
                        Text(t.description.isEmpty ? "Extra tool from Kagi, billed by Kagi. Uses the same sign-in. Asks first each time." : t.description).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
                    }
                    .padding(14).frame(maxWidth: .infinity, alignment: .leading).card(Ink.line)
                }
            }

            Text("If Kagi fails, the built-in search answers and Caboose says why. The sign-in stays on this phone and is never in a backup.").voice(.small, Ink.faint)

            if signedIn {
                Button("Sign out") { Task { await kagi.signOut(clearChoice: true) } }.buttonStyle(OutlineButton())
            } else {
                Button("Remove Kagi") { app.removeSearch(.kagi); onBack() }.buttonStyle(OutlineButton())
            }
            Button("Use the built-in search") {
                app.settings.searchBy = ""
                app.resetSearchStatus()
            }.buttonStyle(WordButton()).frame(maxWidth: .infinity)
        } else if signedIn || !savedKey.isEmpty {
            SearchToneCard(
                tone: "none",
                title: signedIn ? "Signed in, not in use" : "Key saved, not in use",
                words: "The built-in search is in use right now. You can switch back to Kagi first at any time."
            )
            Button("Use Kagi first") {
                app.settings.searchBy = SearchKind.kagi.id
                app.resetSearchStatus()
            }.buttonStyle(MainButton())
            if signedIn {
                Button("Sign out") { Task { await kagi.signOut(clearChoice: false) } }.buttonStyle(OutlineButton())
            } else {
                Button("Remove Kagi") { app.removeSearch(.kagi) }.buttonStyle(OutlineButton())
            }
        } else {
            KagiCostCard(
                headline: "$12 for 1,000 searches",
                body: "About 1.2 cents each. Kagi bills searches from apps apart from your Kagi plan, to the card on your Kagi account. A research report makes 10 to 30.",
                limitLine: "You can set a monthly limit at Kagi: Settings, API, Billing."
            )
            VStack(alignment: .leading, spacing: 6) {
                Stencil("What leaves the phone", Ink.soft)
                Text("The words searched for go from this phone to Kagi, never through your server. Your blocked and raised sites at Kagi apply.")
                    .voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
            }
            .padding(14).frame(maxWidth: .infinity, alignment: .leading).card(Ink.line)

            if KagiAuth.signInEnabled {
                Button("Agree and sign in with Kagi") { startSignIn(kagi) }
                    .buttonStyle(MainButton())
                    .accessibilityHint("Opens Kagi's sign-in page")
                    .padding(.top, 4)
                Button("Use a key instead") { keyMode = true; typed = ""; keyResult = nil }
                    .buttonStyle(WordButton()).frame(maxWidth: .infinity)
            } else {
                Button("Use a key") { keyMode = true; typed = ""; keyResult = nil }
                    .buttonStyle(MainButton()).padding(.top, 4)
            }
        }

        #if DEBUG
        if KagiAuth.spikeEnabled {
            Button("Kagi spike") { spikeMode = true }.buttonStyle(WordButton(color: Ink.soft)).frame(maxWidth: .infinity)
        }
        #endif
    }

    @ViewBuilder
    private var guidedKeyView: some View {
        NumberedStep(number: 1, title: "Copy your key at Kagi") {
            Text(type.isAccessibilitySize ? "Sign in, then copy the key." : "Sign in, then copy the key. On a Family or Team plan, ask its owner for one.")
                .voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
            Button(type.isAccessibilitySize ? "Open Kagi" : "Open kagi.com/api/keys") {
                if let u = URL(string: KagiAuth.keyPage) { openURL(u) }
            }.buttonStyle(OutlineButton())
        }
        NumberedStep(number: 2, title: "Bring it here") {
            Text("A key works like a password. Caboose keeps it sealed on this phone.")
                .voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
            PasteWords { verifyKey($0) }.disabled(busy)
            KeyField(text: $typed, hint: "Or type it here", label: "Kagi API key", short: "Key") { verifyKey(typed) }
            if !typed.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                Button(busy ? "Checking" : "Check this key") { verifyKey(typed) }
                    .buttonStyle(OutlineButton()).disabled(busy)
            }
        }
        if let keyResult {
            if keyResult.ok {
                SearchToneCard(tone: "green", title: keyResult.words, words: "Kagi is in use for every web search. About 1.2 cents each.")
            } else {
                let words = keyResult.words == "That does not look like a key" || keyResult.words == ServerKey.bad
                    ? "Copy it again at kagi.com/api/keys."
                    : "Make a new key at kagi.com/api/keys and paste it."
                SearchToneCard(tone: "red", title: keyResult.words, words: words)
            }
        }
        Text("The check sends no search, so it costs nothing.").voice(.small, Ink.faint)
        Button("Cancel") { keyMode = false; keyResult = nil }.buttonStyle(WordButton(color: Ink.soft))
    }

    private func startSignIn(_ kagi: KagiSignIn) {
        Task { await kagi.begin(browser: web.signIn) }
    }

    private func verifyKey(_ raw: String) {
        let candidate = ServerKey.clean(raw)
        if let why = ServerKey.problem("", candidate) { keyResult = (false, why); return }
        guard KagiAuth.looksLikeKey(candidate) else {
            keyResult = (false, "That does not look like a key")
            return
        }
        typing = false
        busy = true
        Task {
            let res = await KagiAuth.checkKey(candidate)
            switch res {
            case .accepted:
                do {
                    try app.useSearch(SearchProvider(.kagi, url: "", key: candidate))
                    app.recordSearch(.ok)
                    keyResult = (true, "Kagi took the key")
                    typed = ""
                    keyMode = false
                    onBack()
                } catch {
                    keyResult = (false, error.told("Could not keep the key"))
                }
            case .refused:
                app.recordSearch(.keyRefused)
                keyResult = (false, "Kagi did not accept the key")
            case .noCredit:
                app.recordSearch(.failed)
                keyResult = (false, "Kagi took no more searches")
            case .failed(let why, _):
                app.recordSearch(.failed)
                keyResult = (false, why)
            }
            busy = false
        }
    }
}

/// Said where a service for web search has a key or a sign-in that does not open now.
struct SearchShutCard: View {
    let service: String
    var body: some View { SearchToneCard(tone: "red", title: "The saved key did not open", words: KeyShut.words("key for \(service)")) }
}

private struct KagiCostCard: View {
    let headline: String?
    let bodyText: String
    let limitLine: String?

    init(headline: String?, body: String, limitLine: String?) {
        self.headline = headline
        self.bodyText = body
        self.limitLine = limitLine
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            Stencil("What it costs", Ink.soft)
            if let headline, !headline.isEmpty {
                Text(headline).font(Face.text(20, 800)).foregroundStyle(Ink.text).fixedSize(horizontal: false, vertical: true)
            }
            Text(bodyText).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
            if let limitLine, !limitLine.isEmpty {
                Text(limitLine).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
            }
        }
        .padding(14).frame(maxWidth: .infinity, alignment: .leading).card(Ink.line)
    }
}

#if DEBUG
private struct KagiSpikeView: View {
    let onClose: () -> Void
    @Environment(AppModel.self) private var app
    @Environment(\.webAuthenticationSession) private var web
    @State private var report = KagiAuth.spike.report
    @State private var busy = false
    @State private var note = ""

    var body: some View {
        Text("Runs against Kagi only when you tap below. Logs carry step ids and HTTP codes only, never tokens or queries.")
            .voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)

        ForEach(report.rows) { r in
            let tone: String = switch r.state {
            case .passed: "green"
            case .fallback: "amber"
            case .failed: "red"
            case .pending: "none"
            }
            let statusLine = r.state.label
                + (r.httpStatus.map { " · HTTP \($0)" } ?? "")
                + (r.note.isEmpty ? "" : " · \(r.note)")
            SearchToneCard(tone: tone, title: r.title, words: "\(statusLine)\n\(r.fallback)")
        }

        if !note.isEmpty {
            Text(note).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
        }

        if app.kagi.isSignedIn {
            Button(busy ? "Running" : "Run one MCP search") {
                busy = true
                note = ""
                Task {
                    do {
                        let hits = try await SearchProvider(.kagi, kagiBearer: { [weak app] in app?.kagi.bearer() }).hits("railway turntable")
                        note = "MCP search returned \(hits.count) results."
                    } catch let e as SearchFault {
                        note = "MCP search failed: \(e.why)."
                    } catch {
                        note = "MCP search failed."
                    }
                    report = KagiAuth.spike.report
                    busy = false
                }
            }.buttonStyle(MainButton()).disabled(busy)

            Button("Check token on REST API") {
                busy = true
                note = ""
                Task {
                    let code = await app.kagi.runSpikeRestProbe()
                    note = code.map { "REST API returned HTTP \($0)." } ?? "REST API could not be reached."
                    report = KagiAuth.spike.report
                    busy = false
                }
            }.buttonStyle(OutlineButton()).disabled(busy)

            Button("Sign out") {
                Task { await app.kagi.signOut(clearChoice: true) }
            }.buttonStyle(OutlineButton()).disabled(busy)
        } else {
            Button("Agree and sign in with Kagi") {
                Task {
                    await app.kagi.begin(browser: web.signIn)
                    report = KagiAuth.spike.report
                }
            }.buttonStyle(MainButton()).disabled(busy)
        }

        Button("Check refused key") {
            busy = true
            note = ""
            Task {
                let res = await app.kagi.runSpikeRefusedKeyProbe()
                switch res {
                case .familyMember(let stage, let code, _), .refused(let stage, let code, _): note = "Refused at \(stage) (HTTP \(code))."
                case .failed(let stage, let code, _): note = "Failed at \(stage) (HTTP \(code))."
                default: note = "Check finished."
                }
                report = KagiAuth.spike.report
                busy = false
            }
        }.buttonStyle(OutlineButton()).disabled(busy)

        Button("Copy spike report") {
            UIPasteboard.general.string = report.summaryText()
            note = "Spike report copied."
        }.buttonStyle(OutlineButton())

        Button("Reset spike") {
            KagiAuth.spike.reset()
            report = KagiAuth.spike.report
            note = ""
        }.buttonStyle(WordButton(color: Ink.soft))

        Button("Back to Kagi", action: onClose).buttonStyle(WordButton())
    }
}
#endif
