import SwiftUI

/// How backups stand, where they go, what is in them, and the way back. Without a place a single one goes to where the person says, with the
/// sheet of iOS for it.
struct BackupView: View {
    @Environment(AppModel.self) private var app
    @State private var size = 0
    @State private var made: BackupFolder.Made?
    @State private var saves = false
    @State private var picks = false
    @State private var key = false

    private var backups: Backups { app.backups }

    var body: some View {
        @Bindable var backups = app.backups
        let card = backups.card, needsKey = backups.state.locked && !backups.keyed
        Form {
            Group {
                // As a footer, because a row would cut the corners of the card.
                Section {} footer: {
                    VStack(alignment: .leading, spacing: 12) {
                        NoteCard(color: color(card.light), title: card.title, line: card.line)
                        if card.opensSettings { OpenSettings().buttonStyle(OutlineButton()) }
                        if backups.busy { Button("Cancel") { backups.cancel() }.buttonStyle(OutlineButton()) } else {
                            Button(needsKey ? "Set a passphrase" : "Back up now") { if needsKey { key = true } else { now() } }.buttonStyle(MainButton())
                        }
                    }
                    .listRowInsets(.init(top: 4, leading: 0, bottom: 4, trailing: 0))
                }

                PlaceSection { picks = true }.disabled(backups.busy)
                if backups.state.place != nil {
                    Section { Toggle(isOn: $backups.weekly) { Text("Every week").voice(.body) }.tint(Ink.green) } header: { head("Automatically") } footer: { foot(BackupPlan.when) }
                }
                Section {
                    Toggle(isOn: $backups.pictures) { VStack(alignment: .leading, spacing: 2) { Text("Pictures and files").voice(.body); if size > 0 { Text(BackupPlan.size(size)).voice(.small, Ink.faint) } } }.tint(Ink.green)
                    Toggle(isOn: $backups.locked) { Text("Lock with a passphrase").voice(.body) }.tint(Ink.green)
                    if backups.state.locked { NavigationLink { PassphraseView() } label: { valueRow("Passphrase", SettingsQuiet.state(backups.shut ? "Does not open now" : backups.keyed ? "Set" : "Not set")) } }
                } header: { head("What goes in") } footer: {
                    foot(backups.state.locked ? "There is no way around a forgotten passphrase. The Android app opens the same file."
                        : "Without a passphrase everybody who gets the file can read it. Left out of it: the keys of your services, \(BackupPlan.open.prefix(1).lowercased() + BackupPlan.open.dropFirst())" + (backups.state.place == .drive ? " Google and anyone who can open your Drive can read your chats and memory." : ""))
                }
                Section { RestoreRow(); if backups.drive.offered { DriveRow() } } header: { head("Restore") } footer: { foot("From a file that Caboose made on this or another phone, also on Android.") }
            }
            .listRowBackground(Ink.surface)
        }
        .settingsPage("Backup")
        .navigationDestination(isPresented: $key) { PassphraseView() }
        .onAppear { size = BackupMake.size(app) }
        // When a backup is made by itself, only a notice can say that it was not.
        .task(id: backups.rules.runs) { if backups.rules.runs { await Bell.ask() } }
        // Two sheets of Files on one view would not both open.
        .background { Color.clear.fileImporter(isPresented: $picks, allowedContentTypes: [.folder]) { r in if case .success(let url) = r { do { try backups.choose(url) } catch { backups.notSaved(error.told("That folder cannot be used. Choose another one.")) } } } }
        .fileMover(isPresented: $saves, file: made?.url) { r in
            switch r {
            case .success: if let made { backups.savedToFiles(made) }
            case .failure: backups.notSaved("It could not be saved there. Choose another place.")
            }
            BackupFolder.clear()
        } onCancellation: { BackupFolder.clear() }
    }

    private func color(_ l: BackupPlan.Card.Light) -> Color { switch l { case .grey: Ink.faint; case .green: Ink.green; case .amber: Ink.amber; case .red: Ink.red } }
    private func now() {
        if backups.state.place != nil { return backups.byHand() }
        Task { made = await backups.forFiles(); saves = made != nil }
    }
}

/// The passphrase, typed twice. The one that is kept is never shown.
private struct PassphraseView: View {
    @Environment(AppModel.self) private var app
    @Environment(\.dismiss) private var dismiss
    @Environment(\.dynamicTypeSize) private var type
    @State private var pass = ""
    @State private var again = ""
    @State private var fault = ""
    private var problem: String? { BackupKey.problem(pass, again) }
    var body: some View {
        Form {
            Section {
                SecureField("Passphrase", text: $pass, prompt: prompt("Passphrase", "Passphrase", type)).voice(.body).textContentType(.newPassword).accessibilityLabel("Passphrase")
                SecureField("The same again", text: $again, prompt: prompt("The same again", "Again", type)).voice(.body).textContentType(.newPassword).accessibilityLabel("The same again")
                Button("Save") { do { try app.backups.set(pass: pass); dismiss() } catch { fault = error.told("This iPhone did not keep the passphrase. Try again.") } }
                    .voice(.strong, problem == nil ? Ink.redText : Ink.faint).disabled(problem != nil)
            } footer: {
                VStack(alignment: .leading, spacing: 10) {
                    if !fault.isEmpty { Text(fault).voice(.small, Ink.redText) }
                    if !pass.isEmpty, let problem { foot(problem) }
                    foot("It is kept in the Keychain of this iPhone and never in a backup. If you lose it, nobody can open the backup.")
                    if app.backups.keyed { foot("New backups use it. Older backups still need the passphrase they were made with.") }
                }
            }
            .listRowBackground(Ink.surface)
        }
        .scrollDismissesKeyboard(.interactively).settingsPage("Passphrase")
    }
}

/// Where a backup is on its way in or out. Nothing stays in it.
enum BackupFolder {
    struct Made { let url: URL, header: BackupHeader, size: Int }
    private static let folder = URL.temporaryDirectory.appending(path: "backup")
    static func clear() { try? FileManager.default.removeItem(at: folder) }
    private static func empty() throws { clear(); try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true) }

    static func make(_ app: AppModel, pass: String, pictures: Bool, progress: @escaping @Sendable (Double) -> Void) async throws -> Made {
        try empty()
        let url = folder.appending(path: BackupFile.name(.now)), header = try await BackupMake.write(app, pass: pass, pictures: pictures, to: url, progress: progress)
        return Made(url: url, header: header, size: (try? url.resourceValues(forKeys: [.fileSizeKey]).fileSize) ?? 0)
    }
    /// A copy of what was picked, because the leave to read it ends and a file in a cloud drive may go.
    static func take(_ picked: URL) async throws -> URL {
        let to = try fresh()
        try await copy(picked, to)
        return to
    }
    /// An empty place for a file to restore.
    static func fresh() throws -> URL { try empty(); return folder.appending(path: "restore.cbk") }
    @concurrent private static func copy(_ from: URL, _ to: URL) async throws {
        let leave = from.startAccessingSecurityScopedResource()
        defer { if leave { from.stopAccessingSecurityScopedResource() } }
        var refused: NSError?, failed: Error?
        NSFileCoordinator().coordinate(readingItemAt: from, error: &refused) { url in
            do { try FileManager.default.copyItem(at: url, to: to); try FileManager.default.setAttributes([.protectionKey: FileProtectionType.complete], ofItemAtPath: to.path) } catch { failed = error }
        }
        if let e = refused ?? failed { throw BackupFile.full(e) ? ToolFault("This iPhone has too little free space to open the backup.") : ToolFault("That file could not be read.") }
    }
}

/// A backup that can be put back. The file waits in `BackupFolder`.
struct BackupFound: Identifiable {
    let url: URL, locked: Bool, header: BackupHeader?
    var id: URL { url }
    static func at(_ url: URL) async throws -> BackupFound { let seen = try await BackupFile.look(url); return BackupFound(url: url, locked: seen.locked, header: seen.header) }
}
extension View {
    func restores(_ found: Binding<BackupFound?>) -> some View { sheet(item: found, onDismiss: BackupFolder.clear) { RestoreView(found: $0) } }
}

/// The way to a backup, in Settings and before there is a server.
struct RestoreRow: View {
    var quiet = false
    @Environment(AppModel.self) private var app
    @State private var picks = false
    @State private var looks = false
    @State private var found: BackupFound?
    @State private var fault = ""
    @State private var asks = false
    @State private var sources = false

    var body: some View {
        Group {
            if quiet {
                Button("I used Caboose before") { if app.backups.drive.offered { sources = true } else { picks = true } }.buttonStyle(WordButton(color: Ink.text)).multilineTextAlignment(.center)
                    .choices($sources, "Restore a backup") { [Choice(label: "Choose a backup file", icon: "folder") { picks = true }, Choice(label: DriveRow.title, icon: "externaldrive.badge.icloud") { looks = true }] }
                    .drives($looks)
            } else { Button("Choose a backup file") { picks = true }.voice(.body, Ink.redText) }
        }
        .fileImporter(isPresented: $picks, allowedContentTypes: [.data]) { r in
            guard case .success(let url) = r else { return }
            Task { do { found = try await .at(BackupFolder.take(url)) } catch { BackupFolder.clear(); fault = error.told("That file could not be read."); asks = true } }
        }
        .choices($asks, fault)
        .restores($found)
    }
}

/// What is in the file, the passphrase, and what came of it.
private struct RestoreView: View {
    let found: BackupFound
    @Environment(AppModel.self) private var app
    @Environment(Router.self) private var router
    @Environment(\.dismiss) private var dismiss
    @Environment(\.dynamicTypeSize) private var type
    @State private var pass = ""
    @State private var fault = ""
    @State private var work: Task<Void, Never>?
    @State private var report: BackupReport?
    @State private var asks = false

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 18) {
                    if let report {
                        Text("Welcome back").voice(.title).accessibilityAddTraits(.isHeader)
                        NoteCard(color: Ink.green, title: report.counts)
                        Stencil("What did not come back", Ink.soft)
                        VStack(alignment: .leading, spacing: 12) { ForEach(report.missing, id: \.self) { Text($0).voice(.body).frame(maxWidth: .infinity, alignment: .leading) } }.padding(14).card(Ink.edge)
                    } else {
                        Text("Backup found").voice(.title).accessibilityAddTraits(.isHeader)
                        VStack(alignment: .leading, spacing: 4) {
                            if let h = found.header {
                                Text(h.date.formatted(date: .long, time: .shortened)).voice(.strong)
                                Text(h.counts).voice(.body)
                                let from = [h.device.flatMap { $0.isEmpty ? nil : "From \($0)" }, h.mediaIncluded == false ? "without pictures and files" : h.mediaBytes.flatMap { $0 > 0 ? "with \($0.formatted(.byteCount(style: .file))) of pictures and files" : nil }].compactMap(\.self).joined(separator: ", ")
                                if !from.isEmpty { Text(from.prefix(1).uppercased() + from.dropFirst()).voice(.small, Ink.soft) }
                            } else { Text("A locked backup of an early version. What it holds shows when it is open.").voice(.body) }
                        }
                        .padding(14).frame(maxWidth: .infinity, alignment: .leading).card(Ink.edge).accessibilityElement(children: .combine)
                        if found.locked {
                            VStack(alignment: .leading, spacing: 6) {
                                Stencil("Passphrase or key", Ink.soft)
                                SecureField("", text: $pass).textContentType(.password).submitLabel(.go).onSubmit(ask).padding(.horizontal, 16).frame(minHeight: 50).voice(.body).card(Ink.edge).accessibilityLabel("Passphrase or key")
                            }
                        }
                        if !fault.isEmpty { NoteCard(color: Ink.red, title: fault).id(fault) }
                        Text("It takes the place of the chats, documents, About me and skills on this iPhone. What you always allowed there is allowed here. Keys and addresses that are here stay.").voice(.small, Ink.soft)
                    }
                }
                .padding(20)
            }
            // A page of its own, which begins at its top.
            .id(report == nil)
            .scrollDismissesKeyboard(.interactively).grounded().navigationTitle("Restore").toolbarTitleDisplayMode(.inline)
            .toolbar { if report == nil { ToolbarItem(placement: .cancellationAction) { Button("Close", systemImage: "xmark") { dismiss() }.tint(Ink.text).disabled(work != nil) } } }
            .safeAreaInset(edge: .bottom, spacing: 0) {
                Group {
                    if report != nil { Button("Done") { dismiss() }.buttonStyle(MainButton()) } else {
                        Button(work == nil ? "Restore" : "Restoring", action: ask).buttonStyle(MainButton()).disabled(work != nil || (found.locked && pass.isEmpty))
                            .choices($asks, "Replace what is on this iPhone?", note: "It has \(here). This cannot be undone.") { [Choice(label: "Replace and restore", red: true, act: run)] }
                    }
                }
                .padding(.horizontal, 20).padding(.vertical, 12).background(Ink.ground).overlay(alignment: .top) { Rule() }
            }
        }
        .interactiveDismissDisabled(work != nil)
    }

    private var now: BackupHeader { BackupHeader(createdAt: 0, encrypted: false, chats: app.store.chats, memories: app.memories.all.count) }
    private var here: String { now.counts }
    private func ask() {
        guard work == nil, !found.locked || !pass.isEmpty else { return }
        if now.chats + now.memories + app.skills.all.count == 0 { run() } else { asks = true }
    }
    private func run() {
        fault = ""
        work = Task {
            defer { work = nil }
            do { report = try await router.restore(found.url, pass: pass) } catch { fault = error.told("The backup could not be restored. Nothing on this iPhone was changed.") }
        }
    }
}
