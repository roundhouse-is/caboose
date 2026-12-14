import CoreTransferable
import SwiftUI
import UniformTypeIdentifiers

/// Skills as the file that Android and other assistants open too.
private struct SkillsFile: Transferable {
    let name: String, all: [SkillText]
    static var transferRepresentation: some TransferRepresentation { DataRepresentation(exportedContentType: .zip) { try SkillPack.zipped($0.all) }.suggestedFileName { "\($0.name).zip" } }
    @MainActor static func share(_ word: String, _ name: String, _ all: [SkillText]) -> some View {
        ShareLink(item: SkillsFile(name: name, all: all), preview: SharePreview(name)) { Text(word).voice(.body) }
    }
}

/// The skills of this phone.
struct SkillsView: View {
    @Environment(AppModel.self) private var app
    @State private var skills: [Skill] = []
    @State private var writes = false
    @State private var picks = false
    @State private var open: Skill?
    @State private var added: Skill?
    /// Skills of a file that are still to be decided on, and what could not be used of it.
    @State private var found: [SkillText] = []
    @State private var same = false
    @State private var fault = ""
    @State private var asks = false

    var body: some View {
        Form {
            Group {
                if !skills.isEmpty {
                    Section {
                        ForEach(skills) { s in
                            NavigationLink { SkillView(skill: s) } label: {
                                HStack(spacing: 12) {
                                    Lamp(color: s.ready ? Ink.green : s.reviewed ? Ink.faint : Ink.amber, size: 10)
                                    VStack(alignment: .leading, spacing: 2) {
                                        Text(s.name).voice(.mono)
                                        Text(s.ready ? s.newest?.about ?? "" : s.reviewed ? "Off" : "Read it before Caboose can use it.").voice(.small, Ink.soft).lineLimit(3)
                                    }
                                }
                                .accessibilityElement(children: .combine)
                            }
                        }
                    }
                }
                if !app.mem.skills.isEmpty, app.mem.active {
                    Section {
                        ForEach(app.mem.skills) { s in
                            NavigationLink { MemSkillView(skill: s) } label: {
                                let here = skills.contains { $0.name == s.name }
                                HStack(spacing: 12) {
                                    Lamp(color: here ? Ink.faint : Ink.green, size: 10)
                                    VStack(alignment: .leading, spacing: 2) { Text(s.name).voice(.mono); Text(here ? "A skill with this name is on this iPhone." : s.about).voice(.small, Ink.soft).lineLimit(3) }
                                }
                                .accessibilityElement(children: .combine)
                            }
                        }
                    } header: { head("From Nowledge Mem") } footer: { foot("Read only. They are changed in your Mem.") }
                }
                Section {
                    Button("Write a skill") { writes = true }.voice(.strong, Ink.redText)
                    Button("Open a skill file") { picks = true }.voice(.body)
                    if !skills.isEmpty { SkillsFile.share("Share all skills", "caboose-skills", skills.compactMap(\.text)) }
                } footer: {
                    foot("A skill is a way of doing something that Caboose can use again. Finish a task, then say \"Make this a skill.\" A skill cannot change what Caboose may do.")
                }
            }
            .listRowBackground(Ink.surface)
        }
        .settingsPage("Skills")
        .navigationDestination(item: $open) { SkillView(skill: $0) }
        .sheet(isPresented: $writes, onDismiss: show) { SkillEditor { added = $0 } }
        .fileImporter(isPresented: $picks, allowedContentTypes: [.zip, .text, UTType(filenameExtension: "md") ?? .plainText]) { if case .success(let url) = $0 { take(url) } }
        .choices($same, "You have a skill named \(found.first?.name ?? "")", note: "Either way it is off until you have read it.") {
            guard let t = found.first else { return [] }
            return [
                Choice(label: "Replace it", detail: "The old text stays under Versions") { keep(t, over: app.skills.named(t.name)) },
                Choice(label: "Keep both", detail: "The new one is named \(app.skills.free(t.name))") { var t = t; t.name = app.skills.free(t.name); keep(t) },
            ]
        }
        .choices($asks, "Not everything could be used", note: fault)
        .onAppear(perform: load).task { await app.mem.refresh() }
    }
    private func load() { skills = app.skills.all }
    private func show() { load(); open = added; added = nil }
    private func take(_ url: URL) {
        let scoped = url.startAccessingSecurityScopedResource()
        defer { if scoped { url.stopAccessingSecurityScopedResource() } }
        do {
            let all = try SkillPack.read(url)
            found = all.compactMap(\.text)
            fault = all.flatMap { f in f.faults.map { f.folder.isEmpty ? $0.words : "\(f.folder): \($0.words)" } }.joined(separator: "\n")
        } catch { fault = error.told("This file cannot be read.") }
        next()
    }
    /// One after the other, because each can ask.
    private func next() {
        load()
        if let t = found.first { if app.skills.named(t.name) == nil { keep(t) } else { same = true } } else if !fault.isEmpty { asks = true } else { open = added; added = nil }
    }
    private func keep(_ t: SkillText, over old: Skill? = nil) {
        found.removeFirst()
        do { added = try app.skills.open(t, over: old) } catch { fault += (fault.isEmpty ? "" : "\n") + "\(t.name): \(error.told("It could not be saved."))" }
        next()
    }
}

/// One skill: what it says, whether it is used, and its older versions.
struct SkillView: View {
    let skill: Skill
    @Environment(AppModel.self) private var app
    @Environment(\.dismiss) private var dismiss
    @State private var edits = false
    @State private var deletes = false
    @State private var back: SkillVersion?
    @State private var restores = false
    @State private var fault = ""

    var body: some View {
        Form {
            Group {
                if let t = skill.text {
                    if !skill.reviewed {
                        Section {
                            Text("This skill came from a file. Read it before Caboose can use it.").voice(.body)
                            Button("I have read it. Use it.") { app.skills.allow(skill) }.voice(.strong, Ink.redText)
                        }
                    }
                    Section { Text(t.about).voice(.body).textSelection(.enabled) } header: { head("When to use it") } footer: { if t.about.count > SkillLimits.trigger { foot("A model with little room sees only the first 100 letters.") } }
                    Section { MarkdownView(text: t.body).padding(.vertical, 4) } header: { head("Steps") }
                    if !t.tools.isEmpty {
                        Section { ForEach(t.tools, id: \.self) { n in valueRow(n, words(n)) } } header: { head("Tools it names") } footer: { foot("The skill does not change what these tools may do.") }
                    }
                    if !t.files.isEmpty {
                        Section { ForEach(t.files) { f in NavigationLink { SkillFileView(file: f) } label: { Text(f.path).voice(.mono) } } } header: { head("Files") } footer: { if t.files.contains(where: { $0.kind == "SCRIPT" }) { foot("Caboose on the iPhone reads a script and does not run it.") } }
                    }
                    let notes = SkillRules.check(t).notes
                    if !notes.isEmpty { Section { ForEach(notes, id: \.words) { Text($0.words).voice(.small) } } header: { head("Good to know") } }
                }
                Section {
                    if skill.reviewed { Toggle(isOn: Binding { skill.on } set: { skill.on = $0; try? app.store.context.save() }) { Text("Use this skill").voice(.body) }.tint(Ink.green) }
                    Button("Edit") { edits = true }.voice(.body)
                    if let t = skill.text { SkillsFile.share("Share", t.name, [t]) }
                    Button("Delete") { deletes = true }.voice(.body, Ink.redText)
                }
                if skill.versions.count > 1 {
                    Section {
                        ForEach(skill.ordered) { v in
                            let line = "\(v.origin.word) \(v.created.formatted(date: .abbreviated, time: .shortened))" + (v.why.isEmpty ? "" : ". \(v.why)")
                            if v.number == skill.head { VStack(alignment: .leading, spacing: 2) { Text("v\(v.number), now").voice(.body); Text(line).voice(.small, Ink.soft) } } else {
                                Button { back = v; restores = true } label: { VStack(alignment: .leading, spacing: 2) { Text("v\(v.number)").voice(.body); Text(line).voice(.small, Ink.soft) }.frame(maxWidth: .infinity, alignment: .leading).contentShape(.rect) }
                                    .buttonStyle(.plain)
                            }
                        }
                    } header: { head("Versions") } footer: { if !fault.isEmpty { Text(fault).voice(.small, Ink.redText) } }
                }
            }
            .listRowBackground(Ink.surface)
        }
        .settingsPage(skill.name)
        .sheet(isPresented: $edits) { SkillEditor(skill: skill) { _ in } }
        .choices($deletes, "Delete \(skill.name)?", note: "Its older versions go too.") { [Choice(label: "Delete", icon: "trash", red: true) { dismiss(); app.skills.delete(skill) }] }
        .choices($restores, "Go back to v\(back?.number ?? 0)?", note: "It becomes v\(skill.head + 1). Nothing is lost.") {
            [Choice(label: "Go back") { if let back { do { try app.skills.restore(skill, back) } catch { fault = error.told("It could not be saved.") } } }]
        }
    }
    private func words(_ tool: String) -> String {
        switch SkillTurn.has(tool, mail: app.folders.tools, app.settings.level) { case .ready: "Ready"; case .off: "Off"; case .missing: "Not on this iPhone" }
    }
}
private struct SkillFileView: View {
    let file: SkillFile
    var body: some View {
        ScrollView { Text(file.text).voice(.monoSmall).textSelection(.enabled).frame(maxWidth: .infinity, alignment: .leading).padding(20) }.settingsPage(file.path)
    }
}

/// Writes a skill, or reads and saves one that the assistant proposed.
struct SkillEditor: View {
    var skill: Skill?
    var draft: SkillText?
    let saved: (Skill) -> Void
    @Environment(AppModel.self) private var app
    @Environment(\.dismiss) private var dismiss
    @State private var text = SkillText(name: "", about: "", body: "")
    @State private var fault = ""
    var body: some View {
        NavigationStack {
            Form {
                Group {
                    if skill == nil { Section { field("weekly-report", $text.name).voice(.mono).textInputAutocapitalization(.never).autocorrectionDisabled() } header: { head("Name") } footer: { foot("Lowercase letters, digits and hyphens.") } }
                    Section { field("Build the weekly report. Use when asked for a weekly update.", $text.about).voice(.body) } header: { head("When to use it") } footer: { foot("Caboose reads only this to decide. Say what it does and what you would ask.") }
                    Section { field("1. List this week's calendar events.", $text.body).voice(.body).lineLimit(6...) } header: { head("Steps") } footer: { if !fault.isEmpty { Text(fault).voice(.small, Ink.redText) } }
                }
                .listRowBackground(Ink.surface)
            }
            .settingsPage(draft != nil ? "Save this skill?" : skill == nil ? "Write a skill" : "Edit the skill")
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Close", systemImage: "xmark") { dismiss() }.tint(Ink.text) }
                ToolbarItem(placement: .confirmationAction) { Button("Save", action: save).tint(Ink.button).disabled(text.name.isEmpty || text.about.isBlank || text.body.isBlank) }
            }
        }
        .onAppear { text = draft ?? skill?.text ?? text }
    }
    private func field(_ hint: String, _ words: Binding<String>) -> some View { TextField(hint, text: words, prompt: Text(hint).foregroundStyle(Ink.faint), axis: .vertical) }
    private func save() {
        do {
            if let skill { try app.skills.save(skill, text, .edit); saved(skill) } else { saved(try app.skills.add(text)) }
            dismiss()
        } catch { fault = error.told("It could not be saved.") }
    }
}

/// A change that the assistant proposed, each place of it to keep or to leave out. The lines come from the two texts and not from the model.
struct SkillChange: View {
    let skill: Skill, text: SkillText, why: String
    @Environment(AppModel.self) private var app
    @Environment(\.dismiss) private var dismiss
    @State private var left: Set<Int> = []
    @State private var fault = ""
    var body: some View {
        let old = skill.text ?? text, diff = SkillDiff("\(old.about)\n\(old.body)", "\(text.about)\n\(text.body)")
        NavigationStack {
            Form {
                Group {
                    Section { if !why.isEmpty { Text(why).voice(.body) }; ForEach(0..<diff.changes, id: \.self) { n in
                        Toggle(isOn: Binding { !left.contains(n) } set: { if $0 { left.remove(n) } else { left.insert(n) } }) {
                            VStack(alignment: .leading, spacing: 6) {
                                ForEach(Array(diff.lines.enumerated().filter { $0.element.change == n }), id: \.offset) { _, l in
                                    HStack(alignment: .firstTextBaseline, spacing: 8) {
                                        Text(l.kind == .added ? "+" : "-").voice(.mono, l.kind == .added ? Ink.green : Ink.redText).accessibilityLabel(l.kind == .added ? "New:" : "Old:")
                                        Text(l.text.isEmpty ? " " : l.text).voice(.small, l.kind == .added ? Ink.text : Ink.soft)
                                    }
                                }
                            }
                        }
                        .tint(Ink.green)
                    } } footer: { if fault.isEmpty { foot(diff.changes == 0 ? "The skill already says this." : "Switch off what you do not want. The old text stays under Versions.") } else { Text(fault).voice(.small, Ink.redText) } }
                }
                .listRowBackground(Ink.surface)
            }
            .settingsPage("Change \(skill.name)?")
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Close", systemImage: "xmark") { dismiss() }.tint(Ink.text) }
                ToolbarItem(placement: .confirmationAction) { Button("Save") { save(diff) }.tint(Ink.button).disabled(left.count >= diff.changes) }
            }
        }
    }
    private func save(_ d: SkillDiff) {
        // The description is the first line of what was compared.
        var t = skill.text ?? text
        let all = d.text(keeping: Set(0..<d.changes).subtracting(left)), cut = all.firstIndex(of: "\n") ?? all.endIndex
        t.about = String(all[..<cut]); t.body = String(all[cut...].dropFirst())
        do { try app.skills.save(skill, t, .better, why: why); dismiss() } catch { fault = error.told("It could not be saved.") }
    }
}

/// What the assistant proposed, under its answer. Nothing is kept before a person has read it and saved.
struct SkillDraft: View {
    let text: SkillText, why: String, app: AppModel
    @State private var reads = false
    @State private var now: Skill?
    var body: some View {
        let done = now.flatMap(\.text).map { $0.about == text.about && $0.body == text.body } == true
        VStack(alignment: .leading, spacing: 6) {
            HStack(spacing: 8) { Lamp(color: done ? Ink.green : Ink.amber); Stencil(done ? "Skill saved" : now == nil ? "New skill" : "Change of a skill") }
            Text(text.name).voice(.mono)
            Text(text.about).voice(.small, Ink.soft).lineLimit(3)
            if !done { Button(now == nil ? "Read and save" : "See the change") { reads = true }.buttonStyle(WordButton()) }
        }
        .padding(14).frame(maxWidth: .infinity, alignment: .leading).card(done ? Ink.green : Ink.amber, fill: .clear)
        .sheet(isPresented: $reads, onDismiss: look) { if let now { SkillChange(skill: now, text: text, why: why) } else { SkillEditor(draft: text) { _ in } } }
        .onAppear(perform: look)
    }
    private func look() { now = app.skills.named(text.name) }
}
