import AuthenticationServices
import SwiftUI

extension WebAuthenticationSession {
    /// The page of Google, which comes back to the scheme of our client there.
    @MainActor func google(_ page: URL, _ scheme: String) async throws -> URL { try await authenticate(using: page, callback: .customScheme(scheme), additionalHeaderFields: [:]) }
}

/// Where backups go.
struct PlaceSection: View {
    let pick: () -> Void
    @Environment(AppModel.self) private var app
    @Environment(\.webAuthenticationSession) private var web
    @State private var wants = false
    @State private var asks = false

    var body: some View {
        let backups = app.backups, drive = backups.drive
        Section {
            switch backups.state.place {
            case .folder:
                ViewThatFits(in: .horizontal) {
                    HStack { Text(backups.state.folder).voice(.body).lineLimit(1); Spacer(minLength: 12); change }
                    VStack(alignment: .leading, spacing: 2) { Text(backups.state.folder).voice(.body); change }
                }
                toDrive
            case .drive:
                if drive.shut { Text("Google Drive").voice(.body) } else {
                    mail(drive.account?.email ?? "")
                    if !drive.ready { sign("Sign in again") }
                }
                Button("Disconnect") { asks = true }.voice(.body, Ink.redText)
                    .choices($asks, "Disconnect Google Drive?", note: "Caboose forgets this sign-in and stops backing up to Drive. The backups already there stay. If you also remove Caboose in your Google account, its sign-ins on your other phones end too.") {
                        [Choice(label: "Disconnect", red: true) { wants = false; backups.disconnect() }, Choice(label: "Cancel")]
                    }
            case nil:
                Button("Choose a folder", action: pick).voice(.body, Ink.redText)
                toDrive
            }
        } header: { head("Save to") } footer: {
            VStack(alignment: .leading, spacing: 10) {
                SignInState()
                switch backups.state.place {
                case .folder where !wants: foot("The newest three from this iPhone are kept.")
                case .drive: foot(drive.ready ? "In the folder \"\(DriveApi.folder)\". The newest three from this iPhone are kept." : drive.shut ? KeyShut.words("sign-in for Google Drive") : drive.account?.ended ?? "")
                default: foot(wants ? "Caboose keeps its backups in a folder of your Drive, \"\(DriveApi.folder)\". It can open only files it made itself and nothing else in your Drive." : "Once there is a place, Caboose makes a backup every week by itself.")
                }
            }
        }
        .onDisappear { drive.calm() }
    }
    @ViewBuilder private var toDrive: some View {
        let drive = app.backups.drive
        if drive.offered {
            if wants { sign("Sign in with Google") } else { Button("Google Drive") { if drive.ready { app.backups.chooseDrive() } else { wants = true } }.voice(.body, Ink.redText) }
        }
    }
    private var change: some View { Button("Change", action: pick).buttonStyle(WordButton()) }
    private func sign(_ word: String) -> some View {
        Button(word) { Task { if await app.backups.drive.signIn(web.google) { wants = false; app.backups.chooseDrive() } } }.voice(.strong, Ink.redText)
    }
}
/// An address goes on in the next line before its @ when it is too long for one.
private func mail(_ a: String) -> some View { Text(a.replacing("@", with: "\u{200B}@")).voice(.body).accessibilityLabel(a) }

private struct SignInState: View {
    @Environment(AppModel.self) private var app
    var body: some View {
        switch app.backups.drive.status {
        case .idle: EmptyView()
        case .waiting: Text("Waiting for the browser to come back.").voice(.small, Ink.soft)
        case .working: Text("Checking the account").voice(.small, Ink.soft)
        case .failed(let why): Text(why).voice(.small, Ink.redText)
        }
    }
}

/// The way to the backups in the Drive.
struct DriveRow: View {
    static let title = "Find it in Google Drive"
    @State private var looks = false
    var body: some View { Button(Self.title) { looks = true }.voice(.body, Ink.redText).drives($looks) }
}
extension View { func drives(_ looks: Binding<Bool>) -> some View { modifier(Looking(looks: looks)) } }
private struct Looking: ViewModifier {
    @Binding var looks: Bool
    @State private var next: BackupFound?
    @State private var found: BackupFound?
    func body(content: Content) -> some View {
        // One sheet after the other, because two at once do not open.
        content.sheet(isPresented: $looks) { found = next; next = nil } content: { DriveList { next = $0; looks = false } }.restores($found)
    }
}

/// Signs in, shows the backups in the Drive and fetches one. This sign-in is for looking only: where backups go is chosen on its own.
private struct DriveList: View {
    let ready: (BackupFound) -> Void
    @Environment(AppModel.self) private var app
    @Environment(\.dismiss) private var dismiss
    @Environment(\.webAuthenticationSession) private var web
    @State private var all: [DriveFile]?
    @State private var fault = ""
    @State private var tries = 0
    @State private var done = 0.0
    @State private var work: Task<Void, Never>?
    private var drive: Drive { app.backups.drive }

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 16) {
                    if let a = drive.account, drive.ready {
                        if work != nil { busy("Fetching \(Int(done * 100))%") } else if all == nil, fault.isEmpty { busy("Looking in \(a.email)") } else if let all {
                            if all.isEmpty { Text(Self.none(a.email)).voice(.body) } else {
                                Text("In the Drive of \(a.email)").voice(.small, Ink.soft)
                                ForEach(all) { f in
                                    Button { fetch(f) } label: {
                                        VStack(alignment: .leading, spacing: 2) { Text(BackupPlan.time(f.at)).voice(.strong); Text(Self.detail(f)).voice(.small, Ink.soft) }
                                            .multilineTextAlignment(.leading).padding(14).frame(maxWidth: .infinity, minHeight: 50, alignment: .leading).card(Ink.edge).contentShape(.rect)
                                    }
                                    .buttonStyle(.plain)
                                }
                            }
                        }
                        if !fault.isEmpty { NoteCard(color: Ink.red, title: fault).id(fault); Button("Try again") { tries += 1 }.buttonStyle(OutlineButton()) }
                        if work == nil { Button("Use another Google account") { sign(another: true) }.buttonStyle(WordButton()) }
                    } else {
                        Text(drive.shut ? KeyShut.words("sign-in for Google Drive") : drive.account?.ended ?? "Caboose can open only files it made itself and nothing else in your Drive.").voice(.body)
                        Button(drive.account == nil ? "Sign in with Google" : "Sign in again") { sign() }.buttonStyle(MainButton())
                    }
                    SignInState()
                }
                .padding(20).frame(maxWidth: .infinity, alignment: .leading)
            }
            .grounded().navigationTitle("Google Drive").toolbarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .cancellationAction) { Button("Close", systemImage: "xmark") { dismiss() }.tint(Ink.text) } }
        }
        .task(id: "\(drive.account?.email ?? "") \(drive.ready) \(tries)") { await look() }
        .onDisappear { work?.cancel(); drive.calm() }
    }
    private func busy(_ line: String) -> some View { HStack(spacing: 10) { Lamp(color: Ink.amber, pulse: true, size: 10); Text(line).voice(.body) }.accessibilityElement(children: .combine) }
    static func detail(_ f: DriveFile) -> String { BackupPlan.size(f.size) + (f.device.isEmpty ? "" : ", from \(f.device)") }
    static func none(_ email: String) -> String {
        "No Caboose backup found for \(email). Caboose sees only files it made itself. A backup from an Android phone may be hidden from it. Look in Drive for the folder \"\(DriveApi.folder)\", download the file and choose it here."
    }
    private static let strange = "Google Drive did not answer as expected. Try again."

    private func sign(another: Bool = false) { Task { if await drive.signIn(another: another, web.google) { tries += 1 } } }
    private func look() async {
        guard drive.ready else { return }
        fault = ""; all = nil
        do { all = try await drive.api.backups() } catch is CancellationError {} catch { fault = error.told(Self.strange) }
    }
    private func fetch(_ f: DriveFile) {
        fault = ""; done = 0
        work = Task {
            defer { work = nil }
            do {
                let to = try BackupFolder.fresh()
                try await drive.api.download(f, to: to) { done = $0 }
                ready(try await .at(to))
            } catch is CancellationError { BackupFolder.clear() } catch { BackupFolder.clear(); fault = error.told(Self.strange) }
        }
    }
}
