import SwiftUI

/// What one mailbox shows: a lamp, a line that says the same in words, and what can be done about a fault.
nonisolated struct MailShown: Equatable {
    enum Light { case green, amber, red }
    enum Act: String { case password = "Replace password", again = "Try again" }
    var light = Light.red, line: String, act: Act?

    init(_ b: Mailbox, hasPassword: Bool, checking: Bool) {
        let name = b.provider == "Other" ? "The mail server" : b.provider
        if checking { (light, line) = (.amber, "Checking the account"); return }
        guard hasPassword else { (light, line, act) = (.amber, "The password is missing. Enter it again.", .password); return }
        switch b.state {
        case .ready: (light, line) = (.green, "Connected")
        case .failed(.offline): (light, line, act) = (.amber, "No connection.", .again)
        case .failed(.slow): (light, line, act) = (.amber, "\(name) asked Caboose to slow down.", .again)
        case .failed(.passwordRefused): (line, act) = ("\(name) refused the app password. It may have been revoked.", .password)
        case .failed(.needsAppPassword): (line, act) = ("\(name) wants an app password, not your normal one.", .password)
        case .failed(.appPasswordsOff): (line, act) = ("This account does not let mail apps in with an app password. In an organisation, an administrator can allow it.", .password)
        case .failed(.cert): (line, act) = ("The server's certificate did not check out. Caboose will not connect.", .again)
        case .failed(.other), .failed(.unsure): (line, act) = ("The mail connection failed.", .again)
        }
    }
    /// What a mail does before it goes out.
    static func sending(_ level: Permission, auto: Bool, asksFound: Bool) -> String {
        if level == .auto { return "Sends without asking, as you chose below" }
        if auto { return asksFound ? "Auto mode is on: asks only for an address found in mail text" : "Auto mode is on: sends without asking" }
        return "Asks first, unless you allow it for good"
    }
}
private extension MailShown {
    var color: Color { switch light { case .green: Ink.green; case .amber: Ink.amber; case .red: Ink.red } }
    init(_ b: Mailbox, _ m: Mailboxes) { self.init(b, hasPassword: !m.password(b).isEmpty, checking: m.checking.contains(b.id)) }
}

private extension String { var trimmed: String { trimmingCharacters(in: .whitespacesAndNewlines) } }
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

/// The address first. Caboose finds the servers, helps with the password and tries it before anything is saved.
struct AddMailView: View {
    /// The mailbox that gets a new password.
    var old: Mailbox?
    /// Called with the number of a mailbox that is ready to be opened.
    var open: (Int) -> Void = { _ in }

    private enum Stage: Equatable { case address, microsoft, google(went: Bool), password, servers, working(String), failed(MailFault), allow(Int) }
    @Environment(AppModel.self) private var app
    @Environment(\.dismiss) private var dismiss
    @Environment(\.openURL) private var browse
    @State private var stage = Stage.address
    @State private var address = ""
    @State private var provider = Providers.gmail
    @State private var secret = ""
    @State private var imapPort = "993"
    @State private var smtpPort = "465"
    @State private var imap = ""
    @State private var smtp = ""
    @State private var user = ""
    @State private var bad = false
    @State private var job: Task<Void, Never>?
    @FocusState private var field: Int?

    private static let twoStep = "https://myaccount.google.com/signinoptions/two-step-verification", google = "https://myaccount.google.com/apppasswords", help = "https://support.google.com/accounts/answer/185833"
    private var there: Mailbox? { old == nil ? app.mail.find(address) : nil }
    private var isGoogle: Bool { provider.name == Providers.gmail.name }

    var body: some View {
        NavigationStack {
            Group {
                switch stage {
                case .address: start
                case .microsoft:
                    SetupPage(title: "This one cannot be added") {
                        Text("Microsoft takes no app password for mail, and it is the only way in that Caboose for iPhone has. A mailbox at another provider works.").voice(.body)
                    } foot: { Button("Use another address") { stage = .address }.buttonStyle(MainButton()) }
                case .google(let went): if went { copied } else { google }
                case .password: password
                case .servers: servers
                case .working(let line): SetupPage(title: "One moment") { NoteCard(color: Ink.amber, title: line) }
                case .failed(let why): failed(why)
                case .allow(let id):
                    SetupPage(title: "What Caboose may do") {
                        mailAddress(address).voice(.body, Ink.soft)
                        MailSwitches(id: id)
                    } foot: { Button("Done") { dismiss() }.buttonStyle(MainButton()) }
                }
            }
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    if let back { Button("Back", systemImage: "chevron.left") { move(back) }.tint(Ink.text) } else { Button("Close", systemImage: "xmark") { dismiss() }.tint(Ink.text) }
                }
            }
        }
        .onAppear {
            guard let old, address.isEmpty else { return }
            address = old.address; user = old.user; imap = old.imap; smtp = old.smtp; imapPort = "\(old.imapPort)"; smtpPort = "\(old.smtpPort)"
            provider = Providers.all.first { $0.name == old.provider } ?? Provider(name: old.provider, imap: old.imap, smtp: old.smtp, smtpPort: old.smtpPort)
            stage = ask
        }
        .onDisappear { job?.cancel() }
    }
    /// Where the password is entered.
    private var ask: Stage { isGoogle ? .google(went: false) : .password }
    private var back: Stage? {
        switch stage {
        case .address, .allow: nil
        case .google(went: true): .google(went: false)
        case .servers: .password
        case .working, .failed: isGoogle ? .google(went: true) : .password
        case .microsoft, .google, .password: old == nil ? .address : nil
        }
    }

    private var start: some View {
        SetupPage(title: "Add mail") {
            Text("Caboose can read and search this mailbox when you ask, and the text goes to your server. It asks before it sends.").voice(.body, Ink.soft)
            TextField("", text: $address, prompt: Text(verbatim: "you@example.com").foregroundStyle(Ink.faint)).keyboardType(.emailAddress).textContentType(.emailAddress).submitLabel(.next)
                .focused($field, equals: 0).entry(field == 0).accessibilityLabel("Mail address").onSubmit(find)
            if let there { NoteCard(color: Ink.green, title: "Already added", line: there.address) }
        } foot: {
            if let there { Button("Open it") { open(there.id); dismiss() }.buttonStyle(MainButton()) }
            else { Button("Continue", action: find).buttonStyle(MainButton()).disabled(!MailBuilder.valid(address.trimmed)) }
        }
    }
    private func find() {
        address = address.trimmed
        guard MailBuilder.valid(address), there == nil else { return }
        field = nil; secret = ""; bad = false; job?.cancel()
        job = Task {
            await Keyboard.away()
            guard !Task.isCancelled else { return }
            stage = .working("Looking for the mail servers")
            let r = await Providers.find(address)
            guard !Task.isCancelled else { return }
            switch r {
            case .microsoft: stage = .microsoft
            case .known(let p), .other(let p):
                provider = p; user = address; imap = p.imap; smtp = p.smtp; imapPort = "993"; smtpPort = "\(p.smtpPort)"
                stage = ask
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
            } else {
                Text("If your provider has app passwords, make one for Caboose in your account there. Otherwise use the password of the mailbox.").voice(.body, Ink.soft)
                PasteWords { secret = $0.trimmed; connect() }
                typed
                VStack(alignment: .leading, spacing: 4) { Stencil("Mail servers", Ink.soft); Text(imap).voice(.mono); if smtp != imap { Text(smtp).voice(.mono) } }
                    .padding(14).frame(maxWidth: .infinity, alignment: .leading).card().accessibilityElement(children: .combine)
                Button("Use other servers") { move(.servers) }.buttonStyle(WordButton())
            }
        } foot: { connectButton }
    }
    private var servers: some View {
        SetupPage(title: "Mail servers") {
            Text("Your mail provider's help page lists them. Both connections are encrypted.").voice(.body, Ink.soft)
            line("Server for reading, IMAP", $imap, 1); line("Its port", $imapPort, 2, .numberPad)
            line("Server for sending, SMTP", $smtp, 3); line("Its port", $smtpPort, 4, .numberPad, spoken: "Port for sending")
            line("User name", $user, 5, .emailAddress)
        } foot: { Button("Continue") { move(.password) }.buttonStyle(MainButton()).disabled([imap, smtp, user].contains { $0.isBlank } || port(imapPort) == nil || port(smtpPort) == nil) }
    }
    private func line(_ name: String, _ text: Binding<String>, _ n: Int, _ keys: UIKeyboardType = .URL, spoken: String? = nil) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            Stencil(name, Ink.soft).accessibilityHidden(true)
            TextField("", text: text).keyboardType(keys).focused($field, equals: n).entry(field == n).accessibilityLabel(spoken ?? name)
        }
    }
    /// To another page once the keyboard is gone.
    private func move(_ to: Stage) { field = nil; job?.cancel(); job = Task { await Keyboard.away(); if !Task.isCancelled { stage = to } } }
    private func port(_ s: String) -> Int? { Int(s).flatMap { (1...65_535).contains($0) ? $0 : nil } }

    // MARK: Try it

    private func connect() {
        guard !secret.isBlank else { return }
        secret = isGoogle ? AppPassword.of(secret) ?? secret.trimmed : secret
        let servers = Provider(name: provider.name, imap: imap.trimmed, smtp: smtp.trimmed, smtpPort: port(smtpPort) ?? 465)
        let box = Mailbox(address, servers, user: user.trimmed, imapPort: port(imapPort) ?? 993)
        field = nil; job?.cancel()
        job = Task {
            await Keyboard.away()
            guard !Task.isCancelled else { return }
            stage = .working("Checking the account")
            do {
                let id = try await app.mail.add(box, secret)
                secret = ""
                if old != nil { dismiss() } else { stage = .allow(id) }
            } catch is CancellationError {} catch { stage = .failed(error as? MailFault ?? MailFault(.other, error.told("The mail connection failed."))) }
        }
    }
    private func failed(_ why: MailFault) -> some View {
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
    @Environment(AppModel.self) private var app
    var body: some View {
        if let b = app.mail[id] {
            row("Read and search", "When you ask in a chat", \.read, b)
            row("Send", Tools.named(MailTools.send).map { MailShown.sending(app.settings.level($0), auto: app.settings.autoMode, asksFound: b.asksFound) } ?? "", \.send, b)
        }
    }
    private func row(_ title: String, _ line: String, _ key: WritableKeyPath<Mailbox, Bool>, _ b: Mailbox) -> some View {
        Toggle(isOn: Binding { b[keyPath: key] } set: { v in app.mail.change(id) { $0[keyPath: key] = v } }) {
            VStack(alignment: .leading, spacing: 2) { Text(title).voice(.body); Text(line).voice(.small, Ink.soft) }
        }
        .tint(Ink.green).frame(minHeight: 48)
    }
}

private struct MailboxView: View {
    let id: Int
    @Environment(AppModel.self) private var app
    @Environment(\.dismiss) private var dismiss
    @State private var removing = false
    @State private var replacing = false

    var body: some View {
        Form {
            if let b = app.mail[id] {
                let s = MailShown(b, app.mail)
                Group {
                    Section {
                        HStack(spacing: 12) {
                            Lamp(color: s.color, pulse: app.mail.checking.contains(id), size: 10)
                            VStack(alignment: .leading, spacing: 2) { mailAddress(b.address).voice(.mono); Text(s.line).voice(.small, Ink.soft) }
                        }
                        .accessibilityElement(children: .combine)
                        if let a = s.act { Button(a.rawValue) { if a == .password { replacing = true } else { Task { await app.mail.check(b) } } }.voice(.strong, Ink.redText) }
                    }
                    Section { MailSwitches(id: id) } header: { head("What Caboose may do") }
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
                    } footer: { foot("The app password is in the Keychain of this iPhone and in no backup. On another iPhone you add the mailbox again.") }
                }
                .listRowBackground(Ink.surface)
                .sheet(isPresented: $replacing) { AddMailView(old: b) }
                .task { await app.mail.check(b) }
            }
        }
        .settingsPage("Mail")
    }
}
