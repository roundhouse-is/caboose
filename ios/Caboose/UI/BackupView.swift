import SwiftUI

/// Makes a backup and puts one back. The file goes to and comes from where the person says, with the sheet of iOS for it.
struct BackupView: View {
    @Environment(AppModel.self) private var app
    @Environment(\.dynamicTypeSize) private var type
    @State private var pictures = true
    @State private var size = 0
    @State private var locked = true
    @State private var pass = ""
    @State private var again = ""
    @State private var work: Task<Void, Never>?
    @State private var done = 0.0
    @State private var made: BackupFolder.Made?
    @State private var saves = false
    @State private var said: (title: String, line: String, fine: Bool)?

    private var problem: String? { locked ? BackupKey.problem(pass, again) : nil }

    var body: some View {
        Form {
            Group {
                Section {
                    Toggle(isOn: $pictures) { VStack(alignment: .leading, spacing: 2) { Text("Pictures and files").voice(.body); if size > 0 { Text(size.formatted(.byteCount(style: .file))).voice(.small, Ink.faint) } } }.tint(Ink.green)
                    Toggle(isOn: $locked) { Text("Lock with a passphrase").voice(.body) }.tint(Ink.green)
                    if locked {
                        SecureField("Passphrase", text: $pass, prompt: prompt("Passphrase", "Passphrase", type)).voice(.body).textContentType(.newPassword).accessibilityLabel("Passphrase")
                        SecureField("The same again", text: $again, prompt: prompt("The same again", "Again", type)).voice(.body).textContentType(.newPassword).accessibilityLabel("The same again")
                    }
                    if work != nil { HStack(spacing: 10) { Lamp(color: Ink.amber, pulse: true); Text("Backing up \(Int(done * 100))%").voice(.small, Ink.soft) }.accessibilityElement(children: .combine) } else {
                        Button("Back up now", action: make).voice(.strong, problem == nil ? Ink.redText : Ink.faint).disabled(problem != nil)
                    }
                } header: { head("Back up") } footer: {
                    VStack(alignment: .leading, spacing: 14) {
                        // Below the button that was tapped, so it is in view at every text size. A row would cut the corners of its frame.
                        if let said { NoteCard(color: said.fine ? Ink.green : Ink.red, title: said.title, line: said.line).id(said.title).padding(.top, 8) }
                        foot(locked ? (pass.isEmpty ? nil : problem) ?? "There is no way around a forgotten passphrase. The Android app opens the same file."
                            : "Without a passphrase everybody who gets the file can read it. The keys of your services are left out of it.")
                    }
                }
                Section { RestoreRow() } header: { head("Restore") } footer: { foot("From a file that Caboose made on this or another phone, also on Android.") }
            }
            .listRowBackground(Ink.surface)
        }
        .scrollDismissesKeyboard(.interactively)
        .settingsPage("Backup")
        .onAppear { size = BackupMake.size(app) }
        .onDisappear { work?.cancel() }
        .fileMover(isPresented: $saves, file: made?.url) { r in
            switch r {
            case .success: said = ("Backup saved", made.map { "\($0.size.formatted(.byteCount(style: .file))). \($0.header.counts)" } ?? "", true); pass = ""; again = ""
            case .failure: said = ("It could not be saved there", "Choose another place.", false)
            }
            BackupFolder.clear()
        } onCancellation: { BackupFolder.clear() }
    }

    private func make() {
        said = nil; done = 0
        work = Task {
            defer { work = nil }
            do {
                made = try await BackupFolder.make(app, pass: locked ? pass : "", pictures: pictures) { p in Task { @MainActor in done = max(done, p) } }
                saves = true
            } catch is CancellationError {} catch { said = ("The backup was not made", error.told("Try again."), false) }
        }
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
        try empty()
        let to = folder.appending(path: "restore.cbk")
        try await copy(picked, to)
        return to
    }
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

/// The way to a backup file, in Settings and before there is a server.
struct RestoreRow: View {
    var quiet = false
    @State private var picks = false
    @State private var found: Found?
    @State private var fault = ""
    @State private var asks = false

    fileprivate struct Found: Identifiable { let url: URL, locked: Bool, header: BackupHeader?; var id: URL { url } }

    var body: some View {
        Group { if quiet { Button("Restore a backup") { picks = true }.buttonStyle(WordButton(color: Ink.text)).multilineTextAlignment(.center) } else { Button("Choose a backup file") { picks = true }.voice(.body, Ink.redText) } }
            .fileImporter(isPresented: $picks, allowedContentTypes: [.data]) { r in
                guard case .success(let url) = r else { return }
                Task {
                    do {
                        let file = try await BackupFolder.take(url), seen = try await BackupFile.look(file)
                        found = Found(url: file, locked: seen.locked, header: seen.header)
                    } catch { BackupFolder.clear(); fault = error.told("That file could not be read."); asks = true }
                }
            }
            .choices($asks, fault)
            .sheet(item: $found, onDismiss: BackupFolder.clear) { RestoreView(found: $0) }
    }
}

/// What is in the file, the passphrase, and what came of it.
private struct RestoreView: View {
    let found: RestoreRow.Found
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
                        Text("It takes the place of the chats, documents, memory and skills on this iPhone. Keys and addresses that are here stay.").voice(.small, Ink.soft)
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
