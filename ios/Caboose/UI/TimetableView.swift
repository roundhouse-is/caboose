import SwiftData
import SwiftUI

extension RunState {
    var color: Color {
        switch self { case .running, .needsYou, .waiting, .next: Ink.amber; case .failed: Ink.red; case .on: Ink.green; case .paused, .done: Ink.faint }
    }
}

/// How one run stands: a lamp, its word and what comes next.
struct RunFace {
    let state: RunState, line: String
    init(_ a: Automation, _ t: Timetable, _ app: AppModel) {
        let now = t.phone.now(), chat = t.running(a)?.chat
        state = chat?.approval != nil ? .needsYou : a.state(now, next: t.next)
        let ran = a.last.map { " · ran \(When.stamp($0.at))" } ?? ""
        line = switch state {
        case .running: "Writing the answer"
        case .needsYou: "Open it to answer"
        case .waiting: "Due since \(a.due.map { When.stamp($0) } ?? "") · " + (app.link == .down ? "waits for your server" : "starts soon")
        case .failed: a.last?.text.split(separator: "\n").first.map { CalendarText.shown(String($0)) } ?? "Failed"
        case .paused: "\(a.times.label)\(ran)"
        case .done: "Once\(ran)"
        case .next, .on: a.due.map { "\(a.times.label) · next \(When.stamp($0))" } ?? a.times.label
        }
    }
    static func nextRun(_ a: Automation, done: Bool) -> String {
        if let due = a.due { return When.stamp(due) }
        if done { return "None. That time has passed." }
        return a.on ? "Not scheduled." : "None while paused."
    }
}

private func quiet(_ name: String, _ act: @escaping () -> Void) -> some View { Button(action: act) { Text(name).frame(minHeight: 48) }.buttonStyle(WordButton()) }

/// The scheduled runs.
struct TimetableView: View {
    @Environment(AppModel.self) private var app
    @Environment(Router.self) private var router
    @Environment(\.scenePhase) private var phase
    @Query(sort: \Automation.number) private var all: [Automation]
    @State private var sheet = false
    @State private var menuOpen = false
    @State private var refused = false
    @State private var turnUndo: YourTurnUndo?
    @State private var mailBanner: String?
    @State private var now = Date.now
    @State private var held = HeldDay()
    var body: some View {
        let board = router.actionsBoard()
        List {
            VStack(alignment: .leading, spacing: 10) {
                Display("Timetable", 44); Rule(heavy: true)
            }
            .padding(.trailing, 8).plainRow().listRowSeparator(.hidden)
            YourTurnSection(list: held.of(router.dayList(board, now: now), now, read: app.folders.days.known != nil), board: board, now: now, onUndo: { msg, undo in turnUndo = YourTurnUndo(message: msg, undo: undo) }, onBanner: { mailBanner = $0 })
            TimetableWatchingSection(onUndo: { msg, undo in turnUndo = YourTurnUndo(message: msg, undo: undo) })
            Stencil("Runs").padding(.top, 20).accessibilityAddTraits(.isHeader).plainRow().listRowSeparator(.hidden)
            VStack(alignment: .leading, spacing: 10) {
                if all.isEmpty {
                    Text("Nothing scheduled").voice(.strong)
                    Text("Describe a run in plain words, like “every weekday at 07:30 brief me on my day”. Caboose drafts it and shows it here first. For a plain reminder, ask in a chat.").voice(.small, Ink.soft)
                }
                if refused || !all.isEmpty {
                    Text(refused ? "Notifications are off for Caboose, so nothing comes at the time. A run starts when you open Caboose, or with Shortcuts." : "When a run is due, you get a notification. Tap it to run it now. iOS may also start it by itself, and opening Caboose does too.").voice(.small, refused ? Ink.text : Ink.soft)
                }
                if refused { OpenSettings().buttonStyle(WordButton()) }
                Button("Describe a new run") { sheet = true }.buttonStyle(OutlineButton())
            }
            .padding(.trailing, 8).plainRow().listRowSeparator(.hidden)
            ForEach(all) { a in
                NavigationLink(value: Router.Page.run(a.number)) { row(a) }.plainRow()
                    .swipeActions { Button("Delete", systemImage: "trash", role: .destructive) { router.timetable.delete(a) }.tint(Ink.button) }
            }
        }
        .dayClock($now, held)
        .listStyle(.plain).scrollContentBackground(.hidden).grounded()
        .navigationTitle("Timetable").toolbarTitleDisplayMode(.inline).toolbar {
            ToolbarItem(placement: .principal) { Text("").accessibilityHidden(true) }
            ToolbarItem(placement: .topBarTrailing) {
                Button("More", systemImage: "ellipsis.circle") { menuOpen = true }
                    .accessibilityLabel("More")
            }
        }
        .choices($menuOpen, "Timetable") {
            [Choice(label: "Watches", icon: "eye") { router.path.append(.allWatches(.all)) }]
        }
        .sheet(isPresented: $sheet) { RunSheet() }
        .safeAreaInset(edge: .top, spacing: 0) { if let mailBanner { TurnBanner(text: mailBanner) { self.mailBanner = nil } } }
        .passing { if let turnUndo { UndoBar(said: turnUndo.message, undo: { turnUndo.undo(); self.turnUndo = nil }, gone: { self.turnUndo = nil }) } }
        .onChange(of: "\(board.count):\(board.overdueCount)", initial: true) { router.actions.sync(board: board) }
        .onChange(of: router.timetable.deleted?.id, initial: true) { if let d = router.timetable.deleted { turnUndo = d; router.timetable.deleted = nil } }
        .task(id: turnUndo?.id) {
            if turnUndo != nil, (try? await Task.sleep(for: .seconds(FolderRenameSheet.undoSeconds))) != nil { turnUndo = nil }
        }
        // After the first one was added, and for those that came with a backup.
        .task(id: "\(phase) \(all.isEmpty) \(sheet)") {
            guard phase == .active, !sheet else { return }
            await router.askNoticesIfDue()
            refused = await Bell.refused()
        }
    }
    private func row(_ a: Automation) -> some View {
        let f = RunFace(a, router.timetable, app)
        return VStack(alignment: .leading, spacing: 4) {
            HStack(alignment: .firstTextBaseline, spacing: 8) { Lamp(color: f.state.color, pulse: f.state == .running).firstLine(of: .label); Stencil(f.state.word, Ink.soft) }
            Text(a.name).voice(.strong).lineLimit(2)
            Text(f.line).voice(.small, Ink.soft).lineLimit(3)
        }
        .frame(maxWidth: .infinity, minHeight: 48, alignment: .leading).accessibilityElement(children: .combine)
    }
}

/// One scheduled run: what it does, how it went, and what can be done with it.
struct RunView: View {
    let number: Int
    @Environment(AppModel.self) private var app
    @Environment(Router.self) private var router
    @Environment(\.openURL) private var browse
    @Query private var found: [Automation]
    @State private var edits = false
    @State private var how = false
    @State private var tools: [Tool]?

    init(number: Int) { self.number = number; _found = Query(filter: #Predicate { $0.number == number }) }
    private var table: Timetable { router.timetable }

    var body: some View {
        List {
            if let a = found.first {
                let f = RunFace(a, table, app), done = a.finished(table.phone.now())
                VStack(alignment: .leading, spacing: 10) {
                    Text(a.name).voice(.title).accessibilityAddTraits(.isHeader)
                    Rule(heavy: true)
                    HStack(alignment: .firstTextBaseline, spacing: 8) {
                        Lamp(color: f.state.color, pulse: f.state == .running).firstLine(of: .label)
                        VStack(alignment: .leading, spacing: 4) { Stencil(f.state.word, Ink.soft); Text(f.line).voice(.small, Ink.soft) }
                    }
                    .accessibilityElement(children: .combine)
                    if f.state == .running || f.state == .needsYou, let id = a.last?.chat, let c = app.store.chat(id.uuidString) {
                        Button("Open chat") { router.open(c) }.buttonStyle(MainButton())
                    } else { Button(f.state == .failed ? "Try again" : "Run now") { table.start(a, .person) }.buttonStyle(MainButton()) }
                    Pair {
                        Button("Edit") { edits = true }.buttonStyle(OutlineButton())
                        if !done { Button(a.on ? "Pause" : "Resume") { table.turn(a, on: !a.on) }.buttonStyle(OutlineButton()) }
                    }
                }
                .padding(.trailing, 8).plainRow().listRowSeparator(.hidden)
                fact("When", a.rhythm)
                fact("Next run", RunFace.nextRun(a, done: done))
                fact("What to do", a.prompt)
                fact("Does", RunWords.does(a.tools, tools ?? []))
                fact("Access", RunTools.access(a.tools.map { n in (tools ?? []).filter { n.contains($0.name) } }, app.settings.level, auto: app.settings.autoMode))
                exact(a)
                let runs = a.history
                Section {
                    if runs.isEmpty { Text("Has not run yet.").voice(.body, Ink.soft).padding(.vertical, 8).plainRow() }
                    ForEach(runs) { run($0) }
                } header: { Stencil(runs.count > 1 ? "Last \(runs.count) runs" : "Last run").padding(.top, 8) }
                quiet("Delete this run") { router.path.removeLast(); table.delete(a) }.plainRow().listRowSeparator(.hidden)
            }
        }
        .listStyle(.plain).scrollContentBackground(.hidden).grounded()
        .navigationTitle("Scheduled run").toolbarTitleDisplayMode(.inline).toolbar { ToolbarItem(placement: .principal) { Text("").accessibilityHidden(true) } }
        .sheet(isPresented: $edits) { RunSheet(old: found.first) }
        .task { tools = await RunTools.available(app) }
    }
    private func fact(_ name: String, _ words: String) -> some View {
        VStack(alignment: .leading, spacing: 4) { Stencil(name, Ink.soft); Text(words).voice(.body) }.padding(.vertical, 4).accessibilityElement(children: .combine).plainRow()
    }
    private func run(_ r: AutomationRun) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(r.line()).voice(.smallStrong)
            let text = CalendarText.shown(r.text)
            if !text.isEmpty { Text(text).voice(.small, Ink.soft).lineLimit(6) }
            if let c = r.chat.flatMap({ app.store.chat($0.uuidString) }), c != router.deleted { quiet("Open chat") { router.open(c) }.accessibilityLabel("Open chat of \(When.stamp(r.at))") }
        }
        .frame(maxWidth: .infinity, alignment: .leading).padding(.vertical, 4).plainRow()
    }
    /// For somebody who looks for it. Shortcuts is the only way in which iOS starts an app at a set time.
    private func exact(_ a: Automation) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            Button { how.toggle() } label: {
                HStack { Text("Start at the exact time").voice(.body); Spacer(minLength: 8); Image(systemName: how ? "chevron.up" : "chevron.down").font(.caption.bold()).foregroundStyle(Ink.soft).accessibilityHidden(true) }.frame(minHeight: 48).contentShape(.rect)
            }
            .buttonStyle(.plain).accessibilityValue(how ? "Open" : "Closed")
            if how {
                Text("Without a tap, only the Shortcuts app can start it at its time.").voice(.small, Ink.soft)
                ForEach(Array(["In Shortcuts, make an automation for Time of Day: \(a.rhythm).", "Let it run without asking.", "Add the action “Run from the timetable” and choose “\(a.name)”."].enumerated()), id: \.offset) { i, t in
                    HStack(alignment: .firstTextBaseline, spacing: 8) { Text("\(i + 1)").voice(.smallStrong, Ink.soft); Text(t).voice(.small) }.accessibilityElement(children: .combine)
                }
                quiet("Open Shortcuts") { if let u = URL(string: "shortcuts://") { browse(u) } }
            }
        }
        .plainRow()
    }
}

enum RunWords {
    /// What a run uses, by the names that a person knows. `there` is empty until they are loaded.
    static func does(_ tools: [String]?, _ there: [Tool]) -> String {
        guard let tools else { return "Any tool it finds a use for." }
        if tools.isEmpty { return "It answers from what the model knows, without tools." }
        return tools.map { n in there.first { $0.name == n }?.label ?? "\(Tools.named(n)?.label ?? ToolWords.plain(n))\(there.isEmpty ? "" : " (not available)")" }.joined(separator: ", ")
    }
}

/// Makes a scheduled run from a sentence, or changes one. Nothing is kept before the last button.
private struct RunSheet: View {
    var old: Automation?
    @Environment(AppModel.self) private var app
    @Environment(Router.self) private var router
    @Environment(\.dismiss) private var dismiss
    @State private var words = ""
    @State private var draft: RunDraft?
    @State private var tools: [Tool] = []
    @State private var note = ""
    @State private var job: Task<Void, Never>?
    @State private var changes = false
    @FocusState private var field: Int?

    private var now: Date { router.timetable.phone.now() }

    var body: some View {
        NavigationStack {
            Group { if draft != nil { form } else { say } }
                .toolbar { ToolbarItem(placement: .cancellationAction) { Button("Close", systemImage: "xmark") { job?.cancel(); dismiss() }.tint(Ink.text) } }
        }
        .interactiveDismissDisabled(draft != nil)
        .task {
            if let old { draft = RunDraft(name: old.name, prompt: old.prompt, times: old.times, hour: old.hour, minute: old.minute, day: old.once, tools: old.tools.map(Set.init)) }
            tools = await RunTools.available(app)
        }
    }

    private var say: some View {
        SetupPage(title: "New run") {
            Text("Say when and what, in your own words.").voice(.body, Ink.soft)
            TextField("", text: $words, prompt: Text("Every weekday at 07:30, brief me on my day").foregroundStyle(Ink.faint), axis: .vertical).voice(.body).lineLimit(3...8).focused($field, equals: 1).padding(14).card(field == 1 ? Ink.text : Ink.edge).accessibilityLabel("What to do, and when")
            // Not at the foot: with the largest text and the keyboard no line of the field would be left.
            Button(job == nil ? "Draft it" : "Drafting", action: understand).buttonStyle(MainButton()).disabled(words.isBlank || job != nil)
        }
        .onAppear { field = 1 }
    }
    private func understand() {
        field = nil
        job = Task {
            if tools.isEmpty { tools = await RunTools.available(app) }
            let known = tools.map(\.name), said = words.trimmingCharacters(in: .whitespacesAndNewlines)
            var found: RunDraft?, why = RunDraft.lost
            do {
                found = try await RunDraft.of(RunDraft.system(known, language: app.settings.spoken), said, Set(known)) { messages in
                    var out = ""
                    for try await e in app.server.chat(ChatRequest(model: app.model(.chat), messages: messages, session: "timetable-draft", maxOut: app.budget.maxOut)) { out.collect(e) }
                    return out
                }
            } catch { why = app.told(error, "The model did not answer.") + " You can fill it in yourself." }
            job = nil
            guard !Task.isCancelled else { return }
            note = found == nil ? why : ""
            draft = found ?? RunDraft(name: RunDraft.short(said), prompt: said, times: .daily, hour: 7, minute: 30, tools: [])
        }
    }

    private var form: some View {
        let d = Binding { draft! } set: { draft = $0 }, v = d.wrappedValue
        let at = v.times == .once ? v.once(now) : v.times.next(v.hour, v.minute, after: now), gone = at.map { $0 <= now } ?? true
        return Form {
            Group {
                Section {
                    if !note.isEmpty { Text(note).voice(.body) }
                    Stencil(old == nil ? "Draft · nothing runs until you add it" : "Editing · saved when you press Save", Ink.soft)
                }
                Section { TextField("Name", text: d.name, prompt: Text("Name").foregroundStyle(Ink.faint), axis: .vertical).voice(.body).accessibilityLabel("Name") } header: { head("Name") }
                Section {
                    TextField("What to do", text: d.prompt, prompt: Text("What to do").foregroundStyle(Ink.faint), axis: .vertical).voice(.body).accessibilityLabel("What to do")
                } header: { head("What to do") } footer: { if v.placeless { foot("A run cannot see where you are. Write the name of the town into it.") } }
                Section {
                    ChoiceRow("Repeats", [(0, "Daily"), (1, "Weekdays"), (2, "Weekly"), (3, "Once")], kind(v.times)) { d.wrappedValue.times = [.daily, .weekdays, .weekly(weekday), .once][$0] }
                    if case .weekly(let n) = v.times { ChoiceRow("Day", Repeat.days.enumerated().map { ($0.offset + 1, $0.element) }, n) { d.wrappedValue.times = .weekly($0) } }
                    let time = Binding { v.once(now) ?? Calendar.current.date(bySettingHour: v.hour, minute: v.minute, second: 0, of: now) ?? now } set: { t in
                        let p = Calendar.current.dateComponents([.hour, .minute], from: t)
                        d.wrappedValue.hour = p.hour ?? 0; d.wrappedValue.minute = p.minute ?? 0
                        if v.times == .once { d.wrappedValue.day = t }
                    }
                    DatePicker(selection: time, displayedComponents: v.times == .once ? [.date, .hourAndMinute] : .hourAndMinute) { Text("Time").voice(.body) }.datePickerStyle(.row).tint(Ink.redText)
                } header: { head("When") } footer: { foot(gone ? "Never. That time has passed." : "Next run \(at.map { When.stamp($0) } ?? "")") }
                Section {
                    Text(RunWords.does(v.tools?.sorted(), tools)).voice(.body)
                    Text(RunTools.access(v.tools.map { n in tools.filter { n.contains($0.name) } }, app.settings.level, auto: app.settings.autoMode)).voice(.small, Ink.soft)
                    Button(changes ? "Close the tool list" : "Change tools") { changes.toggle() }.voice(.strong, Ink.redText)
                    if changes {
                        ForEach(tools) { t in
                            Toggle(isOn: Binding { v.tools?.contains(t.name) != false } set: { on in
                                var all = v.tools ?? Set(tools.map(\.name))
                                if on { all.insert(t.name) } else { all.remove(t.name) }
                                d.wrappedValue.tools = all
                            }) { Text(t.label).voice(.body) }.tint(Ink.green)
                        }
                    }
                } header: { head("Does") }
            }
            .listRowBackground(Ink.surface)
        }
        .settingsPage(old == nil ? "New run" : "Edit run").scrollDismissesKeyboard(.interactively)
        .safeAreaInset(edge: .bottom) { Button(old == nil ? "Add to timetable" : "Save", action: keep).buttonStyle(MainButton()).disabled(v.prompt.isBlank || gone).padding(.horizontal, 24).padding(.vertical, 10).background(Ink.ground) }
    }
    private var weekday: Int { (Calendar.current.component(.weekday, from: now) + 5) % 7 + 1 }
    private func kind(_ r: Repeat) -> Int { switch r { case .daily: 0; case .weekdays: 1; case .weekly: 2; case .once: 3 } }
    private func keep() {
        guard let draft else { return }
        let a = router.timetable.keep(draft, in: old)
        Task {
            // Nobody is there to allow it when the run needs it.
            if a.tools?.contains(CalendarRead.name) == true, CalendarRead.allowed == false, app.calendars.hasReadable(off: app.settings.calendarsOff) == false { _ = await CalendarRead.ask() }
            dismiss()
        }
    }
}
