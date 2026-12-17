import SwiftUI

/// The level of each tool of the app.
struct ToolsView: View {
    @Environment(AppModel.self) private var app
    private var tools: [Tool] { Tools.listed(app.caps) }
    private func on(_ names: [String]) -> [Tool] { tools.filter { names.contains($0.name) } }
    private static let phone = ["calendar_add", CalendarRead.name, "reminder_add", "alarm_set", "timer_set", WhereTool.name, MapLink.name, NearTool.name]

    var body: some View {
        Form {
            Group {
                Section {
                    NavigationLink { SearchView() } label: {
                        HStack {
                            Text("Web search").voice(.body)
                            Spacer()
                            Text(app.settings.search.label).voice(.small, Ink.faint)
                        }
                    }
                    NavigationLink { MemView() } label: {
                        HStack {
                            Text("Memory").voice(.body)
                            Spacer()
                            Text(app.settings.mem.url.isEmpty ? "On this phone" : (app.settings.mem.on ? "Nowledge Mem" : "Off")).voice(.small, Ink.faint)
                        }
                    }
                } header: { head("In Connections") } footer: { foot("Choose what searches the web and where long-term memory lives.") }

                Section { ForEach(tools.filter { !Self.phone.contains($0.name) }) { LevelRow(tool: $0) } } header: { head("Web, memory, pictures and skills") }
                Section {
                    ForEach(on(Self.phone)) { LevelRow(tool: $0) }
                    if let read = Tools.named(CalendarRead.name), app.settings.level(read) != .off { NavigationLink { CalendarsView() } label: { Text("Calendars").voice(.body) } }
                    NavigationLink { NearView() } label: { Text("Places you are told about").voice(.body) }
                } header: { head("This iPhone") } footer: { foot("A tool that is off is not offered to the model. iOS asks its own question the first time a tool needs your calendar, reminders, alarms or location.") }
            }
            .listRowBackground(Ink.surface)
        }
        .settingsPage("What Caboose may do")
    }
}

struct LevelRow: View {
    let tool: Tool
    @Environment(AppModel.self) private var app
    @Environment(\.dynamicTypeSize) private var type
    var body: some View {
        ChoiceRow(title: tool.label, all: tool.levels.map { ($0, $0.word) }, value: app.settings.level(tool)) { app.settings.levels[tool.name] = $0 } name: {
            HStack(spacing: 14) {
                if !type.isAccessibilitySize { Image(systemName: tool.icon).foregroundStyle(Ink.soft).frame(minWidth: 26).accessibilityHidden(true) }
                Text(tool.label).voice(.body)
            }
        }
    }
}

/// Which calendars are read.
struct CalendarsView: View {
    @Environment(AppModel.self) private var app
    @Environment(\.scenePhase) private var phase
    @State private var list: [PhoneCalendar] = []
    @State private var allowed = CalendarRead.allowed
    @State private var refused = false
    @State private var adding = false

    private func toggle(_ key: String) -> Binding<Bool> {
        Binding { !app.settings.calendarsOff.contains(key) } set: { on in
            if on { app.settings.calendarsOff.remove(key) } else { app.settings.calendarsOff.insert(key) }
        }
    }

    var body: some View {
        Form {
            Group {
                if allowed {
                    Section {
                        ForEach(list) { c in
                            Toggle(isOn: toggle(c.id)) {
                                VStack(alignment: .leading, spacing: 2) { Text(c.name).voice(.body); if !c.account.isEmpty, c.account != c.name { Text(c.account).voice(.small, Ink.faint) } }
                            }
                            .tint(Ink.green)
                        }
                        if list.isEmpty { Text("This iPhone has no calendar to show.").voice(.body, Ink.soft) }
                    } footer: { foot("Caboose reads only the calendars that are on here, and only when an answer needs them.") }
                } else {
                    Section {
                        Text(refused ? "iOS did not allow it. In the Settings app, open Calendars under Caboose and pick Full Access." : "iOS has not allowed Caboose to read the calendar yet.").voice(.body)
                        if refused { OpenSettings().voice(.strong, Ink.redText) }
                        else { Button("Allow") { Task { let ok = await CalendarRead.ask(); refused = !ok; await load() } }.voice(.strong, Ink.redText) }
                    }
                }
            }
            .listRowBackground(Ink.surface)
            if !app.calendars.entries.isEmpty || !app.calendars.protonEntries.isEmpty {
                Section {
                    ForEach(app.calendars.entries, id: \.key) { r in
                        Toggle(isOn: toggle(r.key)) {
                            VStack(alignment: .leading, spacing: 2) {
                                Text(r.calendar.name).voice(.body)
                                Text((r.accountLabel.isEmpty ? "Mail account" : r.accountLabel) + (r.calendar.writable ? "" : ", read only")).voice(.small, Ink.faint)
                            }
                        }.tint(Ink.green)
                    }
                    ForEach(app.calendars.protonEntries, id: \.key) { p in
                        Toggle(isOn: toggle(p.key)) {
                            VStack(alignment: .leading, spacing: 2) {
                                Text(p.link.name).voice(.body)
                                Text(p.link.fault.isEmpty ? ProtonLink.label : p.link.fault).voice(.small, p.link.fault.isEmpty ? Ink.faint : Ink.redText)
                            }
                        }.tint(Ink.green)
                        .swipeActions { Button("Remove", systemImage: "trash", role: .destructive) { app.proton.remove(p.link.id) }.tint(Ink.button) }
                    }
                    Button("Paste calendar link") { adding = true }.voice(.body)
                } header: { head("From mail accounts and links") } footer: { foot("Read only calendars stay read only. Proton links never ask.") }
                .listRowBackground(Ink.surface)
            }
        }
        .settingsPage("Calendars")
        .sheet(isPresented: $adding) {
            NavigationStack {
                ProtonLinkForm()
                    .toolbar { ToolbarItem(placement: .cancellationAction) { Button("Close", systemImage: "xmark") { adding = false }.tint(Ink.text) } }
            }
        }
        .task { await load() }
        .onChange(of: phase) { if phase == .active { Task { await load() } } }
    }
    private func load() async { allowed = CalendarRead.allowed; list = await CalendarRead.calendars() }
}
