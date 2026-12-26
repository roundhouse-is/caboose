import SwiftUI

/// The level of each tool of the app. The rows are the same groups as on Android.
struct ToolsView: View {
    @Environment(AppModel.self) private var app
    private var tools: [Tool] { Tools.listed(app.caps).filter { $0.name != "skill" } + (app.caps.tools ? ComputerTools.of("") : []) }
    private var groups: [(String, [Tool])] {
        ToolGroups.of(tools).filter { $0.1.contains { ($0.name != CalendarRead.name || app.calendarOffer.read) && ($0.name != ContactsRead.name || app.contactsOffer) } }
    }

    var body: some View {
        @Bindable var app = app
        // Two cards on the ground. A list would draw a seam across the rows in a sheet.
        ScrollView {
            VStack(alignment: .leading, spacing: 8) {
                Toggle(isOn: $app.settings.autoMode) { Text("Auto mode").voice(.body) }.tint(Ink.green)
                    .padding(.horizontal, 16).padding(.vertical, 8).frame(minHeight: 56).background(Ink.surface, in: .rect(cornerRadius: 20))
                foot("Auto mode grants every approval until you turn it off.").padding(.horizontal, 16).padding(.bottom, 16)
                VStack(spacing: 0) {
                    ForEach(Array(groups.enumerated()), id: \.element.0) { i, g in
                        if i > 0 { Rule().padding(.leading, 38) }
                        NavigationLink { ToolGroupPage(name: g.0, tools: g.1) } label: {
                            HStack(spacing: 8) {
                                GroupLevelRow(name: g.0, level: level(g.1))
                                Image(systemName: "chevron.right").font(.footnote.weight(.semibold)).foregroundStyle(Ink.faint).accessibilityHidden(true)
                            }
                            .padding(.horizontal, 16).padding(.vertical, 6)
                        }.buttonStyle(.plain)
                    }
                }
                .background(Ink.surface, in: .rect(cornerRadius: 20))
            }
            .padding(.horizontal, 16).padding(.vertical, 8)
        }
        .settingsPage("What Caboose may do")
    }
    private func level(_ list: [Tool]) -> Permission? {
        let levels = Set(list.map { app.settings.level($0) })
        return levels.count == 1 ? levels.first : nil
    }
}

/// One group of tools with the level they share, or some on and some off.
struct GroupLevelRow: View {
    let name: String
    let level: Permission?
    var body: some View {
        HStack(spacing: 10) {
            Lamp(color: level == nil ? Ink.amber : level == .off ? Ink.faint : level == .ask ? Ink.amber : Ink.green, size: 10)
            TrailingValueRow(stackedSpacing: 2) {
                Text(name).voice(.body)
            } value: {
                Text(level?.word ?? "Some on, some off").voice(.small, Ink.soft)
            }
        }
        .frame(minHeight: 44).contentShape(.rect)
    }
}

/// Some built-in tools with one level. The names and order match Android.
struct ToolGroupPage: View {
    let name: String
    let tools: [Tool]
    @Environment(AppModel.self) private var app
    @State private var each = false

    var body: some View {
        let level = levels.count == 1 ? levels.first : nil
        List {
            Section {
                ChoiceRow("All", [(Permission?.none, "Some on, some off")] + Permission.allCases.map { ($0, $0.word) }, level) { l in
                    guard let l else { return }
                    for t in tools { app.settings.levels[t.name] = l }
                }
            } footer: { foot(explanation(level)) }
            .listRowBackground(Ink.surface)
            Section {
                ForEach(tools) { tool in LevelRow(tool: tool) }
            } header: { head(tools.map(\.label).joined(separator: ", ")) }
            .listRowBackground(Ink.surface)
            let hasCalendars = ToolGroups.showsCalendars(tools) && Tools.named(CalendarRead.name).map { app.settings.level($0) != .off } == true
            if hasCalendars || name == "Look at this phone" {
                Section {
                    if hasCalendars { NavigationLink { CalendarsView() } label: { Text("Calendars").voice(.body) } }
                    if name == "Look at this phone" {
                        NavigationLink { ContactsAccessView() } label: { Text("Contacts").voice(.body) }
                        NavigationLink { NearView() } label: { Text("Places you are told about").voice(.body) }
                    }
                }
                .listRowBackground(Ink.surface)
            }
        }
        .listStyle(.grouped).scrollContentBackground(.hidden).groundedFlush()
        .settingsPage(name)
    }
    private var levels: Set<Permission> { Set(tools.map { app.settings.level($0) }) }
    private func explanation(_ level: Permission?) -> String {
        let them = tools.count == 1 ? "it" : "them"
        return switch level {
        case .some(.auto): "Caboose uses \(them) without asking."
        case .some(.ask): "Caboose asks in the chat each time."
        case .some(.off): "Caboose does not use \(them)."
        case .none: "Some are on and some are off. Each one keeps its own setting until you pick one here for all."
        }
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

/// The built-in tools as a person sees them, the same groups and names as on Android.
struct ToolGroupDef { let name: String; let names: [String] }
enum ToolGroups {
    static let builtin = [
        ToolGroupDef(name: "Search and read the web", names: ["web_search", "web_fetch", "open_url", "weather", "set_up_from_link"]),
        ToolGroupDef(name: "Use web pages", names: ["browser_open", "browser_read", "browser_click", "browser_type"]),
        ToolGroupDef(name: "Read files and calculate", names: ["document_read", "code_run"]),
        ToolGroupDef(name: "About me and past chats", names: ["memory_save", "memory_search", "chats_search", NotForMeTool.name]),
        ToolGroupDef(name: "Look at this phone", names: ["calendar_read", "contacts_read", "location_read", "trip_follow", "device_info"]),
        ToolGroupDef(name: "Do things on this phone", names: ["calendar_add", "calendar_change", "reminder_add", "alarm_set", "timer_set", "message_draft", "maps_open"]),
        ToolGroupDef(name: "Cards, documents and parts", names: ["ui_show", "document_write", "bill_read", "letter_read", "delegate", "messages_read", "messages_draft", "shop"]),
        ToolGroupDef(name: "About Caboose", names: [SelfHelp.statusName, SelfHelp.changeName]),
        ToolGroupDef(name: "Look at your computer", names: [ComputerTools.files, ComputerTools.site]),
        ToolGroupDef(name: "Do things on your computer", names: [ComputerTools.job, ComputerTools.sort, ComputerTools.act]),
    ]
    static func of(_ tools: [Tool]) -> [(String, [Tool])] {
        builtin.map { g in (g.name, tools.filter { g.names.contains($0.name) }) }.filter { !$0.1.isEmpty }
            + tools.filter { t in builtin.allSatisfy { !$0.names.contains(t.name) } }.map { ($0.label, [$0]) }
    }
    /// True when a tool group page holds calendar reading and should offer Calendars.
    static func showsCalendars(_ tools: [Tool]) -> Bool { tools.contains { $0.name == CalendarRead.name } }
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
                    let mailBoxes = app.mail.all.map { MailName.Box(address: $0.address, provider: $0.provider) }
                    Section {
                        ForEach(list) { c in
                            let source = CalendarLabels.phone(c, all: list, mailBoxes: mailBoxes)
                            Toggle(isOn: toggle(c.id)) {
                                VStack(alignment: .leading, spacing: 2) { Text(c.name).voice(.body); if !source.isEmpty { Text(source).voice(.small, Ink.faint) } }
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

/// Current iOS access state for Contacts.
struct ContactsAccessView: View {
    @Environment(\.scenePhase) private var phase
    @State private var allowed = ContactsRead.allowed
    @State private var limited = ContactsRead.limited
    @State private var refused = false

    var body: some View {
        Form {
            Section {
                if allowed && limited {
                    Text(ContactsRead.limitedNote).voice(.body)
                    OpenSettings().voice(.strong, Ink.redText)
                } else if allowed {
                    Text("Caboose can look up contacts you ask about on this iPhone. Only matching entries go to your server.").voice(.body)
                } else {
                    Text(refused || ContactsRead.status == .denied || ContactsRead.status == .restricted
                         ? "iOS did not allow it. In the Settings app, open Contacts under Caboose and allow access."
                         : "iOS has not allowed Caboose to read your contacts yet.").voice(.body)
                    if refused || ContactsRead.status == .denied || ContactsRead.status == .restricted {
                        OpenSettings().voice(.strong, Ink.redText)
                    } else {
                        Button("Allow") { Task { let ok = await ContactsRead.ask(); refused = !ok; load() } }.voice(.strong, Ink.redText)
                    }
                }
            }
            .listRowBackground(Ink.surface)
        }
        .settingsPage("Contacts")
        .onAppear(perform: load)
        .onChange(of: phase) { if phase == .active { load() } }
    }
    private func load() { allowed = ContactsRead.allowed; limited = ContactsRead.limited }
}
