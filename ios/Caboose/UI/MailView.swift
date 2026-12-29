import AuthenticationServices
import SwiftUI
import UIKit

/// What one mailbox shows: a lamp, a line that says the same in words, and what can be done about a fault.
nonisolated struct MailShown: Equatable {
    enum Light { case green, amber, red }
    enum Act: String { case password = "Replace password", signIn = "Sign in", again = "Try again" }
    var light = Light.red, line: String, act: Act?
    /// What is stored may still be good, so it can also be tried again.
    var again: Bool { silent || light == .red && act == .password }
    private var silent = false
    private static let clock = words("HH:mm"), dayClock = words("EEE d MMM HH:mm")
    private static func words(_ format: String) -> DateFormatter { let f = DateFormatter(); f.locale = Locale(identifier: "en_US_POSIX"); f.dateFormat = format; return f }

    /// `network`: the iPhone has one. A mailbox that did not answer then is said so, and "No connection" is only for an iPhone that has none.
    init(_ b: Mailbox, hasPassword: Bool, checking: Bool, network: Bool = true) {
        let name = b.provider == "Other" ? "The mail server" : b.provider
        if checking { (light, line) = (.amber, "Checking the account"); return }
        guard hasPassword else {
            if b.kind == .oauth {
                (light, line, act) = (.amber, "The sign-in is missing. Sign in again.", .signIn)
            } else {
                (light, line, act) = (.amber, "The password is missing. Enter it again.", .password)
            }
            return
        }
        if b.shutSince != nil { (light, line, act) = (.amber, "This iPhone cannot open the saved password just now. Caboose tries again.", .again); return }
        if let since = b.silent {
            // Some servers never say that a password is wrong, so nobody knows whether it is.
            let hint = b.kind == .oauth ? "sign in again" : "try a new password", at = Self.time(since)
            (light, line, act, silent) = (.amber, "\(name) has not answered since \(at). Caboose tries again. If this lasts, \(hint).", b.kind == .oauth ? .signIn : .password, true)
            return
        }
        switch b.state {
        case .ready: (light, line) = (.green, "Connected")
        case .failed(.refusedOnce): (light, line, act) = (.amber, "\(name) did not let Caboose in just now. Caboose tries again soon.", .again)
        case .failed(.offline): (light, line, act) = (.amber, network ? "\(name) did not answer. Caboose tries again." : "No connection.", .again)
        case .failed(.slow): (light, line, act) = (.amber, "\(name) asked Caboose to slow down.", .again)
        case .failed(.signInAgain):
            (light, line, act) = (.amber, b.signInNote.isEmpty ? "\(name) needs you to sign in again." : b.signInNote, .signIn)
        case .failed(.passwordRefused): (line, act) = ("\(name) refused the app password. It may have been revoked.", .password)
        case .failed(.needsAppPassword): (line, act) = ("\(name) wants an app password, not your normal one.", .password)
        case .failed(.appPasswordsOff): (line, act) = ("This account does not let mail apps in with an app password. In an organisation, an administrator can allow it.", .password)
        case .failed(.cert) where b.cert != nil: (light, line) = (.amber, b.cert?.row ?? "")
        case .failed(.cert): (line, act) = ("The server's certificate did not check out. Caboose will not connect.", .again)
        case .failed(.other), .failed(.unsure), .failed(.locked), .failed(.notConnected), .failed(.noSearch):
            (light, line, act) = (.amber, "The mail server did not do what Caboose asked. Caboose tries again.", .again)
        }
    }
    private static func time(_ d: Date) -> String { (Calendar.current.isDateInToday(d) ? clock : dayClock).string(from: d) }
    /// What the page of a mailbox says while its calendar server does not take the password.
    static func calendarRefused(_ since: Date) -> String { "The calendar server has refused the app password since \(time(since)). If this lasts, use one that is allowed for calendars too." }
    /// What a mail does before it goes out.
    static func sending(_ level: Permission, auto: Bool, asksFound: Bool) -> String {
        if level == .auto { return "Sends without asking, as you chose below" }
        if auto { return asksFound ? "Auto mode is on: asks only for an address found in mail text" : "Auto mode is on: sends without asking" }
        return "Asks first, unless you allow it for good"
    }
}
extension MailShown {
    var color: Color { switch light { case .green: Ink.green; case .amber: Ink.amber; case .red: Ink.red } }
    init(_ b: Mailbox, _ m: Mailboxes) { self.init(b, hasPassword: m.hasCredential(b), checking: m.checking.contains(b.id), network: m.network()) }
}

/// An address that goes on in the next line before its @ when it is too long for one, and not in the middle of a word.
private func mailAddress(_ a: String) -> some View { Text(a.replacing("@", with: "\u{200B}@")).accessibilityLabel(a) }

/// The mailboxes among the services.
struct MailSection: View {
    @Environment(AppModel.self) private var app
    @State private var adding = false
    @State private var open: Mailbox?
    @State private var added: Mailbox?

    var body: some View {
        Section {
            ForEach(app.mail.all) { b in
                let s = MailShown(b, app.mail)
                NavigationLink { MailboxView(id: b.id) } label: {
                    HStack(spacing: 12) {
                        Lamp(color: s.color, pulse: app.mail.checking.contains(b.id), size: 10)
                        VStack(alignment: .leading, spacing: 2) { Text(b.address).voice(.body); Text(s.line).voice(.small, Ink.soft) }
                    }
                    .accessibilityElement(children: .combine)
                }
            }
            Button(app.mail.all.isEmpty ? "Add mail" : "Add another mailbox") { adding = true }.voice(.strong, Ink.redText)
                .sheet(isPresented: $adding, onDismiss: { open = added; added = nil }) { AddMailView { added = app.mail[$0] } }
                .navigationDestination(item: $open) { MailboxView(id: $0.id) }
        } header: { head("Mail") } footer: {
            if app.mail.all.isEmpty { foot("Find, read and answer mail from a chat. It asks before it sends.") }
        }
        .listRowBackground(Ink.surface)
    }
}

// MARK: Add

/// A new mailbox that is half added. iOS may close Caboose while the person is in Safari or Gmail for the password, so it is kept in the
/// app's own defaults, which Caboose's backup leaves out, until the mailbox is added or the setup is closed. Never the password.
struct MailDraft: Codable, Equatable {
    var stage: String, address: String, provider: String
    var imap = "", smtp = "", imapPort = "993", smtpPort = "465", user = "", starttls = false
    /// Hosts that the domain named, see `MailAsk`. Without them a return to the setup would forget to ask.
    var named: [String]?
    static let key = "mailDraft"
    @MainActor static func load(_ app: AppModel) -> MailDraft? { app.kept(key) }
    @MainActor static func clear(_ app: AppModel) { app.forget(key) }
}

/// The address first. Caboose finds the service, helps with the sign-in or password and tries it before anything is saved.
struct AddMailView: View {
    /// The mailbox that gets a new password or sign-in.
    var old: Mailbox?
    /// Pre-enables "Allow sending" when upgrading a Microsoft account's scopes.
    var requestSend = false
    /// Debug seed for screenshot capture (`address:<email>`, `microsoft:<email>` or `allow:<email>` of a seeded mailbox).
    var seed: String? = nil
    /// Called with the number of a mailbox that is ready to be opened.
    var open: (Int) -> Void = { _ in }

    private enum Stage: Equatable { case address, microsoft, google(went: Bool), password, servers, proton, working(String), failed(MailFault), allow(Int) }
    @Environment(AppModel.self) private var app
    @Environment(\.dismiss) private var dismiss
    @Environment(\.openURL) private var browse
    @Environment(\.webAuthenticationSession) private var web
    @Environment(\.dynamicTypeSize) private var type
    @Environment(\.scenePhase) private var phase
    @State private var stage = Stage.address
    @State private var address = ""
    @State private var provider = Providers.gmail
    @State private var secret = ""
    @State private var imapPort = "993"
    @State private var smtpPort = "465"
    @State private var imap = ""
    @State private var smtp = ""
    @State private var user = ""
    /// Hosts that the domain named, those the person agreed to, and whether the question about them is open.
    @State private var named: [String] = []
    @State private var agreed: Set<String> = []
    @State private var asking = false
    @State private var trusted: [String: String] = [:]
    @State private var bad = false
    @State private var job: Task<Void, Never>?
    @State private var lookedUp: (address: String, route: Providers.Route)?
    @State private var allowSend = false
    @State private var lookingAt = ""
    @State private var ownClientId = ""
    @State private var tenant = ""
    @State private var showClient = false
    @State private var showAdmin = false
    @State private var signIn = MailSignIn()
    @FocusState private var field: Int?

    private static let twoStep = "https://myaccount.google.com/signinoptions/two-step-verification", google = "https://myaccount.google.com/apppasswords", help = "https://support.google.com/accounts/answer/185833"
    private var there: Mailbox? { old == nil ? app.mail.find(address) : nil }
    private var isGoogle: Bool { provider.name == Providers.gmail.name }
    private var trimmedAddress: String { address.trimmed }
    private var effectiveRoute: Providers.Route? {
        guard MailBuilder.valid(trimmedAddress) else { return nil }
        if let r = Providers.route(trimmedAddress) { return r }
        if let lookedUp, lookedUp.address.caseInsensitiveCompare(trimmedAddress) == .orderedSame { return lookedUp.route }
        return nil
    }
    private var isMicrosoftDomain: Bool { Providers.microsoft.contains(Providers.domain(trimmedAddress)) }

    var body: some View {
        NavigationStack {
            Group {
                switch stage {
                case .address: start
                case .microsoft: microsoft
                case .google(let went): if went { copied } else { google }
                case .password: password
                case .servers: servers
                case .proton: ProtonLinkForm()
                case .working(let line): SetupPage(title: "One moment") { NoteCard(color: Ink.amber, title: line) }
                case .failed(let why): failed(why)
                case .allow(let id):
                    let ask = app.mail[id].flatMap(CalendarDesk.ask)
                    SetupPage(title: "What Caboose may do") {
                        mailAddress(address).voice(.body, Ink.soft)
                        MailSwitches(id: id)
                        CalendarQuestion(id: id, ask: ask, lookingAt: $lookingAt)
                    } foot: {
                        // One main button on a page: while the question is open it is the one of the question.
                        if ask == nil { Button("Done") { dismiss() }.buttonStyle(MainButton()) } else { Button("Done") { dismiss() }.buttonStyle(OutlineButton()) }
                    }
                }
            }
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    if let back { Button("Back", systemImage: "chevron.left") { move(back) }.tint(Ink.text) } else { Button("Close", systemImage: "xmark") { dismiss() }.tint(Ink.text) }
                }
            }
        }
        .onAppear {
            if let old, address.isEmpty {
                address = old.address; user = old.user; imap = old.imap; smtp = old.smtp; imapPort = "\(old.imapPort)"; smtpPort = "\(old.smtpPort)"
                if old.kind == .oauth {
                    provider = MailOAuth.outlook
                    let token = app.mail.oauthToken(old)
                    allowSend = requestSend || old.send
                    ownClientId = (token?.clientId == MailOAuth.msClient ? "" : token?.clientId) ?? ""
                    tenant = (token?.tenant == "common" ? "" : token?.tenant) ?? ""
                    stage = .microsoft
                } else {
                    provider = Providers.all.first { $0.name == old.provider } ?? Provider(name: old.provider, imap: old.imap, smtp: old.smtp, imapPort: old.imapPort, smtpPort: old.smtpPort, starttls: old.startTLS)
                    stage = ask
                }
                return
            }
            if old == nil, seed == nil, address.isEmpty, let d = MailDraft.load(app) { resume(d); return }
            if let seed, address.isEmpty {
                if seed.hasPrefix("address:") {
                    address = String(seed.dropFirst("address:".count))
                    stage = .address
                } else if seed.hasPrefix("microsoft:") {
                    address = String(seed.dropFirst("microsoft:".count))
                    provider = MailOAuth.outlook
                    stage = .microsoft
                } else if seed.hasPrefix("allow:"), let b = app.mail.find(String(seed.dropFirst("allow:".count))) {
                    address = b.address
                    stage = .allow(b.id)
                }
            }
        }
        .onChange(of: draft) { if let draft { if draft.address.trimmed.isEmpty { MailDraft.clear(app) } else { app.keep(draft, MailDraft.key) } } }
        .onChange(of: stage) { if case .allow = stage { MailDraft.clear(app) } }
        // Closed by the person. While Caboose is away, iOS takes the sheet down with the app, and the setup is kept for the return.
        .onDisappear { job?.cancel(); if phase == .active { MailDraft.clear(app) } }
    }

    /// What is kept of this setup. Nil while it works or has failed, which keep the step before, and for a mailbox that is already there.
    private var draft: MailDraft? {
        guard old == nil, seed == nil else { return nil }
        let at: String
        switch stage {
        case .address: at = "address"
        case .microsoft: at = "microsoft"
        case .google(let went): at = went ? "went" : "google"
        case .password: at = "password"
        case .servers: at = "servers"
        case .proton: at = "proton"
        case .working, .failed, .allow: return nil
        }
        return MailDraft(stage: at, address: address, provider: provider.name, imap: imap, smtp: smtp, imapPort: imapPort, smtpPort: smtpPort, user: user, starttls: provider.starttls, named: named)
    }
    private func resume(_ d: MailDraft) {
        address = d.address; imap = d.imap; smtp = d.smtp; imapPort = d.imapPort; smtpPort = d.smtpPort; user = d.user
        // A setup that the last release kept does not say who named the servers.
        named = d.named ?? MailAsk.named(Provider(name: d.provider, imap: d.imap, smtp: d.smtp), MailBuilder.host(Providers.domain(d.address)))
        provider = ([MailOAuth.outlook] + Providers.all).first { $0.name == d.provider }
            ?? Provider(name: d.provider, imap: d.imap, smtp: d.smtp, imapPort: Int(d.imapPort) ?? 993, smtpPort: Int(d.smtpPort) ?? 465, starttls: d.starttls)
        stage = switch d.stage {
        case "microsoft": .microsoft
        case "google": .google(went: false)
        case "went": .google(went: true)
        case "password": .password
        case "servers": .servers
        case "proton": .proton
        default: .address
        }
    }
    /// Where the password is entered.
    private var ask: Stage { isGoogle ? .google(went: false) : .password }
    private var back: Stage? {
        switch stage {
        case .address, .allow: nil
        case .google(went: true): .google(went: false)
        case .servers: .password
        case .proton: .address
        case .working, .failed: isGoogle ? .google(went: true) : .password
        case .microsoft: old == nil ? .address : nil
        case .google, .password: old == nil ? .address : nil
        }
    }

    private var start: some View {
        SetupPage(title: "Add an account") {
            if !type.isAccessibilitySize {
                Text("Caboose can read and search this account when you ask, and the text goes to your server. It asks before it sends.").voice(.body, Ink.soft)
            }
            if !type.isAccessibilitySize { Stencil("Your address", Ink.soft) }
            TextField("", text: $address, prompt: Text(verbatim: "you@example.com").foregroundStyle(Ink.faint), axis: .vertical)
                .lineLimit(1...10)
                .keyboardType(.emailAddress).textContentType(.emailAddress).autocapitalization(.none).autocorrectionDisabled()
                .submitLabel(.next).focused($field, equals: 0)
                .voice(.mono).textInputAutocapitalization(.never)
                .padding(.horizontal, 16).padding(.vertical, 12).frame(minHeight: 50, alignment: .leading)
                .card(field == 0 ? Ink.text : Ink.edge)
                .accessibilityLabel("Mail address")
                .onChange(of: address) {
                    let cleaned = address.replacing("\n", with: "")
                    if cleaned != address {
                        address = cleaned
                        addressAction()
                        return
                    }
                    if let lookedUp, lookedUp.address.caseInsensitiveCompare(address.trimmed) != .orderedSame {
                        self.lookedUp = nil
                    }
                }
            if let there {
                NoteCard(color: Ink.green, title: "Already added", line: there.address)
            } else if let route = effectiveRoute {
                serviceBox(route)
            }
        } foot: {
            if let there {
                Button("Open it") { open(there.id); dismiss() }.buttonStyle(MainButton())
            } else {
                switch effectiveRoute {
                case .unsupported(let u):
                    if u.name == "Proton" { Button("Paste calendar link") { stage = .proton }.buttonStyle(MainButton()) }
                case .microsoft:
                    Button("Sign in with Microsoft") { openMicrosoft() }.buttonStyle(MainButton())
                case .known(let p):
                    Button("Continue") { openKnown(p) }.buttonStyle(MainButton())
                case .other, nil:
                    Button("Continue", action: find).buttonStyle(MainButton()).disabled(!MailBuilder.valid(trimmedAddress))
                }
            }
        }
    }

    @ViewBuilder private func serviceBox(_ route: Providers.Route) -> some View {
        let fromRecords = lookedUp?.address.caseInsensitiveCompare(trimmedAddress) == .orderedSame
        switch route {
        case .known(let p):
            let note = fromRecords
                ? "Found from the mail records of \(Providers.domain(trimmedAddress))."
                : p.name == Providers.gmail.name
                    ? "App password made only for Caboose."
                    : "One app password, made on \(p.name)'s own page."
            serviceCard(
                title: p.name,
                mailYes: true,
                mailLine: type.isAccessibilitySize ? "Mail" : "Mail: read, search, send with your OK",
                note: type.isAccessibilitySize ? nil : note,
                spoken: "\(p.name). Mail: read, search, send with your OK."
            )
        case .microsoft:
            let title = isMicrosoftDomain ? "Outlook" : "Microsoft 365"
            let note = fromRecords
                ? "Found from the mail records of \(Providers.domain(trimmedAddress)). One sign-in with Microsoft."
                : "One sign-in with Microsoft."
            serviceCard(
                title: title,
                mailYes: true,
                mailLine: type.isAccessibilitySize ? "Mail" : "Mail: read, search, send with your OK",
                note: type.isAccessibilitySize ? nil : note,
                spoken: "\(title). Mail: read, search, send with your OK."
            )
        case .unsupported(let u):
            let proton = u.name == "Proton"
            serviceCard(
                title: u.name,
                mailYes: false,
                mailLine: "Mail: \(u.reason)" + (proton ? "\nCalendar: read, by the link you share from Proton" : ""),
                note: proton ? "In Proton Calendar on the web: the calendar's menu, Share, Share with anyone, then copy the link." : nil,
                spoken: "\(u.name). Mail cannot be reached from a phone. \(u.reason)" + (proton ? " A calendar can be read by its link." : "")
            )
        case .other:
            EmptyView()
        }
    }

    private func serviceCard(title: String, mailYes: Bool, mailLine: String, note: String?, spoken: String) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            Text(title).voice(.strong)
            HStack(alignment: .firstTextBaseline, spacing: 8) {
                Image(systemName: mailYes ? "checkmark" : "xmark")
                    .font(.body.weight(.bold))
                    .foregroundStyle(mailYes ? Ink.green : Ink.faint)
                    .accessibilityHidden(true)
                Text(mailLine).voice(.small).fixedSize(horizontal: false, vertical: true)
            }
            if let note {
                Text(note).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
            }
        }
        .padding(14).frame(maxWidth: .infinity, alignment: .leading).card()
        .accessibilityElement(children: .combine).accessibilityLabel(spoken)
    }

    private func addressAction() {
        if let there { open(there.id); dismiss(); return }
        switch effectiveRoute {
        case .unsupported: break
        case .microsoft: openMicrosoft()
        case .known(let p): openKnown(p)
        case .other, nil: find()
        }
    }

    private func openMicrosoft() {
        address = trimmedAddress
        guard MailBuilder.valid(address), there == nil else { return }
        provider = MailOAuth.outlook
        signIn.reset(); showAdmin = false
        move(.microsoft)
    }

    private func openKnown(_ p: Provider) {
        address = trimmedAddress
        guard MailBuilder.valid(address), there == nil else { return }
        provider = p; user = address; imap = p.imap; smtp = p.smtp; imapPort = "\(p.imapPort)"; smtpPort = "\(p.smtpPort)"
        secret = ""; bad = false; named = []; asking = false
        move(ask)
    }

    private func find() {
        address = trimmedAddress
        guard MailBuilder.valid(address), there == nil else { return }
        field = nil; secret = ""; bad = false; named = []; asking = false; job?.cancel()
        job = Task {
            await Keyboard.away()
            guard !Task.isCancelled else { return }
            stage = .working("Looking for the mail servers")
            let r = await Providers.find(address)
            guard !Task.isCancelled else { return }
            switch r {
            case .microsoft, .unsupported:
                lookedUp = (address, r)
                stage = .address
            case .known(let p):
                lookedUp = (address, r)
                if Providers.route(address) == nil {
                    stage = .address
                } else {
                    provider = p; user = address; imap = p.imap; smtp = p.smtp; imapPort = "\(p.imapPort)"; smtpPort = "\(p.smtpPort)"
                    stage = ask
                }
            case .other(let p):
                named = MailAsk.named(p, MailBuilder.host(Providers.domain(address)))
                provider = p; user = address; imap = p.imap; smtp = p.smtp; imapPort = "\(p.imapPort)"; smtpPort = "\(p.smtpPort)"
                stage = ask
            }
        }
    }

    // MARK: Microsoft

    private var microsoft: some View {
        SetupPage(title: "Sign in with Microsoft") {
            mailAddress(address).voice(.mono, Ink.soft)
            Text("Caboose asks Microsoft for permission to read your mail. It asks to send mail only if you switch on sending below.")
                .voice(.body, Ink.soft).fixedSize(horizontal: false, vertical: true)
            if type.isAccessibilitySize {
                VStack(alignment: .leading, spacing: 6) {
                    Text("Allow sending").voice(.strong).fixedSize(horizontal: false, vertical: true)
                    Text("Asks you before each mail").voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
                    Toggle("Allow sending", isOn: $allowSend).labelsHidden().tint(Ink.green)
                }
                .padding(14).frame(maxWidth: .infinity, alignment: .leading).card()
                .accessibilityElement(children: .combine)
            } else {
                Toggle(isOn: $allowSend) {
                    VStack(alignment: .leading, spacing: 2) {
                        Text("Allow sending").voice(.strong)
                        Text("Asks you before each mail").voice(.small, Ink.soft)
                    }
                }
                .tint(Ink.green).padding(14).card()
            }

            switch signIn.status {
            case .waiting:
                NoteCard(color: Ink.amber, title: "Waiting for the browser to come back")
            case .working:
                NoteCard(color: Ink.amber, title: "Checking the account")
            case .failed(let line):
                NoteCard(color: Ink.red, title: "Not connected", line: line)
            case .needsAdmin:
                EmptyView()
            case .idle, .done:
                EmptyView()
            }

            if showAdmin || signIn.status == .needsAdmin {
                AdminApprovalCard(
                    clientId: MailOAuth.clientId(ownClientId),
                    tenant: tenant,
                    address: address,
                    send: allowSend
                )
            } else if MailAdminApproval.possible(address: address),
                      signIn.status == .waiting || (signIn.status != .idle && signIn.status != .working) {
                Button("Microsoft asks for an administrator") { showAdmin = true }.buttonStyle(WordButton())
            }

            if showClient || !ownClientId.isEmpty || !tenant.isEmpty {
                VStack(alignment: .leading, spacing: 10) {
                    Button {
                        if ownClientId.isEmpty && tenant.isEmpty { showClient = false }
                    } label: {
                        HStack(spacing: 6) {
                            Text("Other ways to sign in").voice(.small, Ink.soft)
                            Image(systemName: "chevron.up").font(.caption).foregroundStyle(Ink.soft)
                        }
                        .frame(minHeight: 44, alignment: .leading)
                    }
                    .buttonStyle(.plain)
                    VStack(alignment: .leading, spacing: 10) {
                        Text("For organisations whose IT requires their own app registration. Most people do not need this.")
                            .voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
                        line("Client id (blank for built-in)", $ownClientId, 10, .asciiCapable)
                        line("Tenant (blank for common)", $tenant, 11, .asciiCapable)
                        Text("App registration with a mobile and desktop redirect, public client flows on, and no secret. Redirect: \(MailOAuth.redirectMs).")
                            .voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
                    }
                    .padding(14).frame(maxWidth: .infinity, alignment: .leading).card()
                }
            } else {
                Button { showClient = true } label: {
                    HStack(spacing: 6) {
                        Text("Other ways to sign in").voice(.small, Ink.soft)
                        Image(systemName: "chevron.down").font(.caption).foregroundStyle(Ink.soft)
                    }
                    .frame(minHeight: 44, alignment: .leading)
                }
                .buttonStyle(.plain)
            }
        } foot: {
            Button("Sign in with Microsoft") { startMicrosoftSignIn() }
                .buttonStyle(MainButton())
                .disabled(signIn.status == .working)
        }
    }

    private func startMicrosoftSignIn() {
        field = nil; job?.cancel()
        job = Task {
            await Keyboard.away()
            guard !Task.isCancelled else { return }
            if let id = await signIn.run(
                address: address,
                send: allowSend,
                ownClientId: ownClientId,
                tenant: tenant,
                mailboxes: app.mail,
                old: old,
                browser: web.signIn
            ) {
                if old != nil { dismiss() } else { stage = .allow(id) }
            }
        }
    }

    // MARK: Google

    private var google: some View {
        SetupPage(title: "A password for Caboose") {
            Text("Google makes a password only for Caboose, an app password. You can delete it any time. When you change your Google password it ends, and you make a new one here.").voice(.body, Ink.soft)
            NumberedStep(number: 1, title: "Check 2-Step Verification") {
                Text("Google gives app passwords only when it is on. Not sure? Look first.").voice(.small)
                Button("Open 2-Step Verification") { go(Self.twoStep) }.buttonStyle(OutlineButton())
            }
            NumberedStep(number: 2, title: "Make the password") {
                Text("Sign in to Google as \(address). Type Caboose as the name, tap Create, copy the 16 letters and come back.").voice(.small)
                Button("Open Google app passwords") { go(Self.google); stage = .google(went: true) }.buttonStyle(MainButton())
            }
            NoAppPasswords { go(Self.twoStep) }
        } foot: { Button("I have one already") { stage = .google(went: true) }.buttonStyle(WordButton(color: Ink.soft)) }
    }
    private var copied: some View {
        SetupPage(title: "Have you copied it?") {
            Text("Caboose looks at the clipboard only when you tap.").voice(.body, Ink.soft)
            PasteWords { t in if let p = AppPassword.of(t) { secret = p; connect() } else { bad = true } }
            if bad { NoteCard(color: Ink.red, title: "That is not an app password", line: "Google shows 16 letters. Copy all of them, then tap again.") }
            typed
            Button("Open Google again") { go(Self.google) }.buttonStyle(OutlineButton())
            NoAppPasswords { go(Self.twoStep) }
        } foot: { connectButton }
    }
    private var typed: some View { KeyField(text: $secret, hint: "Or type it here", label: "App password", short: "Password", go: connect).onChange(of: secret) { bad = false } }
    /// There from the start, because one that comes while somebody types would cover the field in large text.
    private var connectButton: some View { Button("Connect", action: connect).buttonStyle(MainButton()).disabled(secret.isEmpty) }

    // MARK: Others

    private var password: some View {
        SetupPage(title: "The password") {
            if let page = URL(string: provider.page), !provider.page.isEmpty {
                Text("\(provider.name) needs an app password, a password made only for Caboose. Your normal one does not work here.").voice(.body, Ink.soft)
                NumberedStep(number: 1, title: "Make it at \(provider.name)") {
                    Text(provider.how).voice(.small)
                    Button("Open \(provider.name)") { browse(page) }.buttonStyle(OutlineButton())
                }
                NumberedStep(number: 2, title: "Bring it here") { PasteWords { secret = $0.trimmed; connect() }; typed }
            } else if asking, let sure {
                PasswordQuestion(title: sure.title, line: sure.line) { asking = false } yes: { agreed.formUnion(sure.hosts); asking = false; connect() }
            } else {
                Text("If your provider has app passwords, make one for Caboose in your account there. Otherwise use the password of the mailbox.").voice(.body, Ink.soft)
                PasteWords { secret = $0.trimmed; connect() }
                typed
                VStack(alignment: .leading, spacing: 4) { Stencil("Mail servers", Ink.soft); Text("\(imap):\(imapPort)").voice(.mono); Text("\(smtp):\(smtpPort)").voice(.mono) }
                    .padding(14).frame(maxWidth: .infinity, alignment: .leading).card().accessibilityElement(children: .combine)
                Button("Use other servers") { move(.servers) }.buttonStyle(WordButton())
            }
        } foot: { if !asking || sure == nil { connectButton } }
    }
    private var sure: MailAsk? { MailAsk.of(address, use: [imap, smtp], named: named, agreed: agreed) }
    private var servers: some View {
        SetupPage(title: "Mail servers") {
            Text("Your mail provider's help page lists them. Both connections are encrypted. The certificate of a server in your own network is shown to you first.").voice(.body, Ink.soft)
            line("Server for reading, IMAP", $imap, 1); line("Its port", $imapPort, 2, .numberPad)
            line("Server for sending, SMTP", $smtp, 3); line("Its port", $smtpPort, 4, .numberPad, spoken: "Port for sending")
            line("User name", $user, 5, .emailAddress)
        } foot: { Button("Continue") { move(.password) }.buttonStyle(MainButton()).disabled([imap, smtp, user].contains { $0.isBlank } || port(imapPort) == nil || port(smtpPort) == nil) }
    }
    private func line(_ name: String, _ text: Binding<String>, _ n: Int, _ keys: UIKeyboardType = .URL, spoken: String? = nil) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            Stencil(name, Ink.soft).accessibilityHidden(true)
            TextField("", text: text).keyboardType(keys).autocapitalization(.none).autocorrectionDisabled().focused($field, equals: n).entry(field == n).accessibilityLabel(spoken ?? name)
        }
    }
    /// To another page once the keyboard is gone.
    private func move(_ to: Stage) { field = nil; job?.cancel(); job = Task { await Keyboard.away(); if !Task.isCancelled { stage = to } } }
    private func port(_ s: String) -> Int? { Int(s).flatMap { (1...65_535).contains($0) ? $0 : nil } }

    // MARK: Try it

    private func connect() {
        guard !secret.isBlank else { return }
        if sure != nil { asking = true; move(.password); return }
        secret = isGoogle ? AppPassword.of(secret) ?? secret.trimmed : secret
        let servers = Provider(name: provider.name, imap: imap.trimmed, smtp: smtp.trimmed, imapPort: port(imapPort) ?? 993, smtpPort: port(smtpPort) ?? 465)
        var box = Mailbox(address, servers, user: user.trimmed, imapPort: port(imapPort) ?? 993)
        box.certs = (old?.certs ?? [:]).merging(trusted) { $1 }
        field = nil; job?.cancel()
        job = Task {
            await Keyboard.away()
            guard !Task.isCancelled else { return }
            stage = .working("Checking the account")
            do {
                let id = try await app.mail.add(box, secret)
                secret = ""
                await app.calendars.discover(id)
                if old != nil { dismiss() } else { stage = .allow(id) }
            } catch is CancellationError {} catch { stage = .failed(error as? MailFault ?? MailFault(.other, error.told("The mail connection failed."))) }
        }
    }
    @ViewBuilder private func failed(_ why: MailFault) -> some View {
        if let c = why.cert {
            SetupPage(title: "Your mail server") { CertQuestion(cert: c, no: { move(ask) }) { trusted[c.place] = c.print; connect() } }
        } else { fault(why) }
    }
    private func fault(_ why: MailFault) -> some View {
        SetupPage(title: "Not connected") {
            NoteCard(color: Ink.red, title: why.told(""), line: why.kind == .passwordRefused ? "Copy all of it, or make a new one." : provider.page.isEmpty && !isGoogle && !why.refused ? "Check the names of the mail servers too." : "")
            if why.refused, isGoogle { NoAppPasswords { go(Self.twoStep) }; Button("Google's help") { go(Self.help) }.buttonStyle(OutlineButton()) }
        } foot: {
            Button("Try again") { if !why.refused { connect() } else { secret = ""; stage = isGoogle ? .google(went: true) : .password } }.buttonStyle(MainButton())
            if provider.page.isEmpty, !isGoogle { Button("Use other servers") { move(.servers) }.buttonStyle(WordButton(color: Ink.soft)) }
        }
    }
    private func go(_ page: String) { if let u = URL(string: page) { browse(u) } }
}

private struct AdminApprovalCard: View {
    let clientId: String, tenant: String, address: String, send: Bool
    var body: some View {
        let text = MailAdminApproval.message(clientId: clientId, tenant: tenant, address: address, send: send)
        VStack(alignment: .leading, spacing: 10) {
            Text("Your organisation has to approve Caboose").voice(.strong)
            Text("Only an administrator there can do it. Send them this message. Caboose sends nothing by itself.").voice(.small, Ink.soft)
            Text(text).voice(.small).textSelection(.enabled).padding(12).frame(maxWidth: .infinity, alignment: .leading).background(Ink.ground, in: .rect(cornerRadius: 10))
            ShareLink(item: text, subject: Text(MailAdminApproval.subject)) {
                Label("Share message", systemImage: "square.and.arrow.up").frame(maxWidth: .infinity)
            }
            .buttonStyle(MainButton())
            Button("Copy message") { UIPasteboard.general.string = text }.buttonStyle(OutlineButton())
            Text("When they have approved it, come back and sign in again.").voice(.small, Ink.soft)
        }
        .padding(14).frame(maxWidth: .infinity, alignment: .leading).card(Ink.amber)
    }
}

/// What to do when Google's page has no app passwords. Folded, because most people do not need it.
private struct NoAppPasswords: View {
    let twoStep: () -> Void
    @State private var open = false
    var body: some View {
        if !open { Button("Google does not offer app passwords") { open = true }.buttonStyle(WordButton()) } else {
            VStack(alignment: .leading, spacing: 12) {
                each("2-Step Verification is off", "Google gives app passwords only when it is on. Turn it on, then open app passwords again. If it uses only security keys, add another way, such as a prompt on your phone.")
                Button("Open 2-Step Verification", action: twoStep).buttonStyle(WordButton())
                each("A work or school account", "An administrator decides. Ask them to allow app passwords and IMAP for your account.")
                each("Advanced Protection", "Google gives no app passwords while it is on. Keep it on and add another mailbox. It protects more than mail in Caboose is worth.")
            }
            .padding(14).frame(maxWidth: .infinity, alignment: .leading).card()
        }
    }
    private func each(_ title: String, _ line: String) -> some View { VStack(alignment: .leading, spacing: 3) { Text(title).voice(.strong); Text(line).voice(.small, Ink.soft) }.accessibilityElement(children: .combine) }
}

// MARK: One mailbox

private struct MailSwitches: View {
    let id: Int
    var onNeedsSendSignIn: () -> Void = {}
    @Environment(AppModel.self) private var app
    var body: some View {
        if let b = app.mail[id] {
            row("Read and search", "When you ask in a chat", \.read, b)
            Toggle(isOn: Binding { b.send } set: { v in
                if v, b.kind == .oauth, !MailOAuth.covers(granted: app.mail.oauthToken(b)?.scope ?? "", send: true) {
                    onNeedsSendSignIn()
                } else {
                    app.mail.change(id) { $0.send = v }
                }
            }) {
                VStack(alignment: .leading, spacing: 2) {
                    Text("Send").voice(.body)
                    Text(Tools.named(MailTools.send).map { MailShown.sending(app.settings.level($0), auto: app.settings.autoMode, asksFound: b.asksFound) } ?? "").voice(.small, Ink.soft)
                }
            }
            .tint(Ink.green).frame(minHeight: 48)
        }
    }
    private func row(_ title: String, _ line: String, _ key: WritableKeyPath<Mailbox, Bool>, _ b: Mailbox) -> some View {
        Toggle(isOn: Binding { b[keyPath: key] } set: { v in app.mail.change(id) { $0[keyPath: key] = v } }) {
            VStack(alignment: .leading, spacing: 2) { Text(title).voice(.body); Text(line).voice(.small, Ink.soft) }
        }
        .tint(Ink.green).frame(minHeight: 48)
    }
}

/// Whether the login of a mailbox may go to another host. After a yes `lookingAt` names it until the search there has ended.
private struct CalendarQuestion: View {
    let id: Int, ask: CalendarAsk?
    @Binding var lookingAt: String
    @Environment(AppModel.self) private var app
    var body: some View {
        if !lookingAt.isEmpty {
            HStack(spacing: 12) { Lamp(color: Ink.amber, pulse: true, size: 10); Text(WrapWords.hostBreaks("Looking for calendars at \(lookingAt)")).voice(.body) }.accessibilityElement(children: .combine)
        } else if let ask {
            PasswordQuestion(title: ask.title, line: ask.line) { Task { await app.calendars.answer(id, ask.place, yes: false) } }
                yes: { Task { lookingAt = ask.place; await app.calendars.answer(id, ask.place, yes: true); lookingAt = "" } }
        }
    }
}

/// Whether the mail password may go to a host that the person did not name.
private struct PasswordQuestion: View {
    let title: String, line: String, no: () -> Void, yes: () -> Void
    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            Text(WrapWords.hostBreaks(title)).voice(.strong).accessibilityLabel(title)
            Text(WrapWords.hostBreaks(line)).voice(.small, Ink.soft).accessibilityLabel(line)
            ActionPair { Button("No", action: no).buttonStyle(OutlineButton()) } main: { Button("Send password", action: yes).buttonStyle(MainButton()) }
        }
        .fixedSize(horizontal: false, vertical: true).padding(.vertical, 6)
    }
}

/// Whether to trust the certificate of a mail server at home. Without `no` it stays until the person says yes.
struct CertQuestion: View {
    let cert: OwnCert
    var no: (() -> Void)?
    let yes: () -> Void
    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            Text(cert.title).voice(.strong).accessibilityAddTraits(.isHeader)
            Text(WrapWords.hostBreaks(cert.line)).voice(.small, Ink.soft).accessibilityLabel(cert.line)
            if !cert.name.isEmpty { fact("Name in the certificate", Text(WrapWords.hostBreaks(cert.name)), cert.name) }
            fact("Fingerprint, SHA-256", Text(cert.print.replacing(":", with: ":\u{200B}")), cert.print.replacing(":", with: " "))
            if let no { ActionPair { Button("No", action: no).buttonStyle(OutlineButton()) } main: { Button("Trust it", action: yes).buttonStyle(MainButton()) } }
            else { Button("Trust this certificate", action: yes).buttonStyle(MainButton()) }
        }
        .fixedSize(horizontal: false, vertical: true).padding(.vertical, 6)
    }
    private func fact(_ name: String, _ value: Text, _ spoken: String) -> some View {
        VStack(alignment: .leading, spacing: 2) { Text(name).voice(.small, Ink.soft); value.voice(.mono) }
            .accessibilityElement(children: .ignore).accessibilityLabel("\(name), \(spoken)")
    }
}

struct MailboxView: View {
    let id: Int
    @Environment(AppModel.self) private var app
    @Environment(\.dismiss) private var dismiss
    @State private var removing = false
    @State private var replacing = false
    @State private var upgradingSend = false
    /// The host that is being looked at after a yes.
    @State private var lookingAt = ""
    @State private var tryingCalendar = false

    var body: some View {
        Form {
            if let b = app.mail[id] {
                let s = MailShown(b, app.mail)
                Group {
                    Section {
                        HStack(spacing: 12) {
                            Lamp(color: s.color, pulse: app.mail.checking.contains(id), size: 10)
                            VStack(alignment: .leading, spacing: 2) { mailAddress(b.address).voice(.mono); Text(s.line).voice(.small, Ink.soft)
                                if s.again, let at = b.checked { Text("Last tried \(Date.now.timeIntervalSince(at) < 60 ? "just now" : app.shAt(at))").voice(.small, Ink.soft) } }
                        }
                        .accessibilityElement(children: .combine)
                        if s.again { Button("Try again") { Task { await app.mail.check(b) } }.voice(.strong, Ink.redText) }
                        if let a = s.act {
                            Button(a.rawValue) {
                                if a == .password || a == .signIn {
                                    upgradingSend = false
                                    replacing = true
                                } else {
                                    Task { await app.mail.check(b) }
                                }
                            }.voice(.strong, Ink.redText)
                        }
                    }
                    if let c = b.cert, b.state == .failed(.cert), !app.mail.checking.contains(id) { Section { CertQuestion(cert: c) { Task { await app.mail.trust(id, c) } } } }
                    Section {
                        MailSwitches(id: id) {
                            upgradingSend = true
                            replacing = true
                        }
                    } header: { head("What Caboose may do") }
                    let ask = CalendarDesk.ask(b)
                    // While the mailbox itself needs the person, a new try of the calendar could not go out.
                    let refused = app.mail.works(b) && !app.mail.justRefused(b) ? CalendarDesk.refused(b) : nil
                    if !b.caldavCalendars.isEmpty || !b.calendarNote.isEmpty || ask != nil || !lookingAt.isEmpty || refused != nil {
                        Section {
                            if ask != nil || !lookingAt.isEmpty {
                                CalendarQuestion(id: id, ask: ask, lookingAt: $lookingAt)
                            } else if tryingCalendar {
                                HStack(spacing: 12) { Lamp(color: Ink.amber, pulse: true, size: 10); Text("Trying the calendar server again").voice(.body) }.accessibilityElement(children: .combine)
                            } else if let refused {
                                VStack(alignment: .leading, spacing: 2) {
                                    Text(MailShown.calendarRefused(refused.since)).voice(.small)
                                    // Without it a second refusal looks as if the tap had done nothing.
                                    Text("Last tried \(Date.now.timeIntervalSince(refused.last) < 60 ? "just now" : app.shAt(refused.last))").voice(.small, Ink.soft)
                                }
                                .accessibilityElement(children: .combine)
                                Button("Try again") { Task { tryingCalendar = true; await app.calendars.tryAgain(id); tryingCalendar = false } }.voice(.strong, Ink.redText)
                            } else if b.caldavCalendars.isEmpty, !b.calendarNote.isEmpty {
                                Text(b.calendarNote).voice(.small, Ink.redText)
                            }
                            ForEach(b.caldavCalendars) { c in
                                let key = CalendarDesk.calendarKey(b.id, c.id)
                                Toggle(isOn: Binding { !app.settings.calendarsOff.contains(key) } set: { on in
                                    if on { app.settings.calendarsOff.remove(key) } else { app.settings.calendarsOff.insert(key) }
                                }) {
                                    VStack(alignment: .leading, spacing: 2) {
                                        Text(c.name).voice(.body)
                                        Text(c.writable ? "Through this account" : "Shared with you, read only").voice(.small, Ink.soft)
                                    }
                                }.tint(Ink.green)
                            }
                        } header: { head("Calendar") } footer: {
                            if !b.caldavCalendars.isEmpty {
                                foot(b.caldavCalendars.contains(where: \.writable) ? "Adding events asks you first. Caboose picks the calendar and names it in the question." : "This account's calendars are read only.")
                            }
                        }
                    }
                    if b.read || b.send { Section {
                        ForEach(MailTools.all.filter { $0.name == MailTools.send ? b.send : b.read }) { LevelRow(tool: $0) }
                        if b.send {
                            Toggle(isOn: Binding { b.asksFound } set: { v in app.mail.change(id) { $0.asksFound = v } }) {
                                VStack(alignment: .leading, spacing: 2) { Text("Ask about addresses from mail").voice(.body); Text("In auto mode, still ask before sending to an address that appeared only in mail text.").voice(.small, Ink.soft) }
                            }
                            .tint(Ink.green)
                        }
                    } header: { head("Approvals") } footer: { if app.mail.all.count > 1 { foot("The choices for searching, reading, drafting and sending count for all your mailboxes.") } } }
                    Section {
                        Button("Remove this mailbox") { removing = true }.voice(.body, Ink.redText)
                            .choices($removing, "Remove \(b.address) from this iPhone?", note: "Nothing in the mailbox is touched.") { [Choice(label: "Remove", red: true) { dismiss(); app.mail.remove(b) }] }
                    } footer: {
                        foot(b.kind == .oauth
                             ? "The Microsoft sign-in is in the Keychain of this iPhone and in no backup. On another iPhone you sign in again."
                             : "The app password is in the Keychain of this iPhone and in no backup. On another iPhone you add the mailbox again.")
                    }
                }
                .listRowBackground(Ink.surface)
                .sheet(isPresented: $replacing) { AddMailView(old: b, requestSend: upgradingSend) }
                .task {
                    #if DEBUG
                    if Debug.calendarSeed != nil || Debug.connSeed?.hasPrefix("mail-cert") == true { return }
                    #endif
                    await app.mail.visit(id)
                    #if DEBUG
                    // A seeded mailbox has no calendar server, and a look for one would go to the real one of its provider.
                    if Debug.connSeed != nil { return }
                    #endif
                    if let b = app.mail[id], CalendarDesk.due(b, now: .now) { await app.calendars.discover(id) }
                }
            }
        }
        .settingsPage("Mail")
    }
}
