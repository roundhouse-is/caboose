import AVFoundation
import CoreLocation
import EventKit
import SwiftUI
import UserNotifications

enum ConnectionsFocus: Hashable {
    case connections
    case search
    case mailAdd
    case suggestions
    case browser
    case shopping
    case server
    /// The timing record of scheduled work, under About.
    case runTimes
    case whatsNew
}

private struct GroupLabel: View {
    let title: String

    var body: some View {
        Text(title.uppercased())
            .voice(.label, Ink.faint)
            .padding(.top, 6)
            .accessibilityAddTraits(.isHeader)
    }
}

private final class LocationAsker: NSObject, CLLocationManagerDelegate {
    private let manager = CLLocationManager()
    private var onDone: (() -> Void)?

    func ask(onDone: @escaping () -> Void) {
        self.onDone = onDone
        manager.delegate = self
        manager.requestWhenInUseAuthorization()
    }

    nonisolated func locationManagerDidChangeAuthorization(_ manager: CLLocationManager) {
        Task { @MainActor in
            self.onDone?()
            self.onDone = nil
        }
    }
}

/// The unified Connections section placed directly under Models in SettingsView.
struct ConnectionsSection: View {
    @Environment(AppModel.self) private var app
    @Environment(\.openURL) private var openURL
    @Environment(\.scenePhase) private var scenePhase

    var onAddMail: () -> Void = {}
    var onAddService: () -> Void = {}

    @State private var notifStatus: UNAuthorizationStatus = .notDetermined
    @State private var permTick = 0
    @State private var locationAsker: LocationAsker?

    var body: some View {
        let listLoaded = app.list?.models.isEmpty == false
        let canUseTools = app.caps.tools
        let groups = ConnRules.visibleGroups(platform: "ios", listLoaded: listLoaded, canUseTools: canUseTools)
        let rows = allRows(groups: groups, listLoaded: listLoaded, canUseTools: canUseTools)
        let needsYou = ConnRules.needsYouCount(rows)

        Form {
        Section {
            ForEach(groups, id: \.self) { group in
                GroupLabel(title: group.title)
                switch group {
                case .server:
                    EmptyView()
                case .webSearch:
                    if let row = searchRow {
                        NavigationLink { SearchView() } label: { ConnectionRowView(row: row) }
                    }
                case .memory:
                    NavigationLink { MemView() } label: { ConnectionRowView(row: memoryRow, showsAction: false) }
                case .mail:
                    if app.mail.all.isEmpty {
                        Button { onAddMail() } label: { ConnectionRowView(row: ConnRules.mailEmptyRow()) }
                    } else {
                        ForEach(app.mail.all) { box in
                            NavigationLink { MailboxView(id: box.id) } label: { ConnectionRowView(row: Self.mailRow(box, app.mail, network: app.network)) }
                        }
                        Button("Add mail") { onAddMail() }
                            .voice(.body)
                    }
                case .otherServices:
                    if let note = ConnRules.servicesDisabledNote(listLoaded: listLoaded, canUseTools: canUseTools) {
                        Text(note)
                            .voice(.small, Ink.faint)
                    } else {
                        ForEach(app.connections.all) { conn in
                            NavigationLink { ConnectionView(connection: conn) } label: { ConnectionRowView(row: serviceRow(conn)) }
                        }
                        Button("Add a service") { onAddService() }
                            .buttonStyle(MainButton()).listRowInsets(EdgeInsets(top: 8, leading: 16, bottom: 8, trailing: 16))
                    }
                case .thisPhone:
                    ForEach(phoneRows) { row in
                        Button { handlePhoneTap(row.id) } label: { ConnectionRowView(row: row) }
                    }
                }
            }
        } header: {
            ConnectionsHeaderView(needsYou: needsYou)
                .id("connections")
        } footer: {
            foot("Everything Caboose connects to. Keys and sign-ins stay on this iPhone.")
        }
        }
        .settingsPage("Connections")
        .task { await refreshNotifs() }
        .onChange(of: scenePhase) { _, now in
            if now == .active {
                permTick += 1
                Task { await refreshNotifs() }
            }
        }
    }

    private func refreshNotifs() async {
        let settings = await UNUserNotificationCenter.current().notificationSettings()
        notifStatus = settings.authorizationStatus
    }

    private var searchRow: ConnRow? {
        let kind = app.settings.search
        let hasKey = !kind.needsKey || !app.searchLogin(kind).key.isEmpty || (kind == .kagi && app.kagi.isSignedIn)
        return ConnRules.searchRow(
            kind: kind,
            hasKey: hasKey,
            shut: app.searchShut(kind),
            status: app.searchStatus,
            lastStatus: app.searchLastStatus,
            network: app.network,
            checkedAtText: ConnRules.formatTime(app.searchCheckedAt)
        )
    }

    private var memoryRow: ConnRow {
        let s = app.settings.mem
        let space = s.spaceName.isEmpty ? s.space : s.spaceName
        return ConnRules.memoryRow(
            hasUrl: !s.url.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty,
            memOn: s.on,
            shut: app.mem.shut,
            status: app.mem.status,
            lastStatus: app.mem.lastStatus,
            spaceName: space,
            network: app.network,
            checkedAtText: ConnRules.formatTime(app.mem.checkedAt),
            why: app.mem.why
        )
    }

    static func mailRow(_ box: Mailbox, _ mail: Mailboxes, network: Bool) -> ConnRow {
        let checking = mail.checking.contains(box.id)
        let state: ConnMailInputState
        let detail: String
        if !box.read && !box.send {
            state = .disabled
            detail = ""
        } else if checking {
            state = .checking
            detail = ""
        } else if box.kind == .oauth && !mail.hasCredential(box) {
            state = .needsSignIn
            detail = ""
        } else if !mail.hasCredential(box) {
            state = .failed(.passwordRefused)
            detail = MailShown(box, mail).line
        } else {
            switch box.state {
            case .ready where box.shutSince != nil, .failed(.refusedOnce):
                // Nothing for the person to do yet: Caboose tries again by itself, see MailDoor.
                state = .connected
                detail = MailShown(box, mail).line
            case .ready:
                state = .connected
                if !box.caldavCalendars.isEmpty { detail = "Mail and \(box.caldavCalendars.count == 1 ? "calendar" : "calendars")" }
                else { detail = box.send ? "Reads and sends" : "Connected" }
            case .failed(.signInAgain):
                state = .needsSignIn
                detail = ""
            case .failed(.offline):
                state = .offline
                detail = ""
            case .failed(.slow):
                state = .slow
                detail = "\(box.provider) asked Caboose to slow down."
            case .failed(.needsAppPassword):
                state = .failed(.needsAppPassword)
                detail = "\(box.provider) wants an app password."
            case .failed(.appPasswordsOff):
                state = .failed(.appPasswordsOff)
                detail = "App passwords are off for this account."
            case .failed(let kind):
                state = .failed(kind)
                detail = ""
            }
        }
        return ConnRules.mailRow(
            id: "mail:\(box.id)",
            address: box.address,
            state: state,
            lastState: .connected,
            detail: detail,
            network: network,
            checkedAtText: ConnRules.formatTime(box.checked),
            asks: CalendarDesk.ask(box) != nil
        )
    }

    private func serviceRow(_ conn: Connection) -> ConnRow {
        let st = app.connections.signIns.status(conn.id)
        let asking = app.connections.tools.asking[conn.id] != nil
        let mapped: ConnServiceInputState
        if !conn.on {
            mapped = .disabled
        } else if asking || st.state == .checking {
            mapped = .discovering
        } else {
            mapped = mapServiceState(st.state)
        }
        let lastMapped = st.lastState.map(mapServiceState) ?? .added
        return ConnRules.serviceRow(
            id: "svc:\(conn.id.uuidString)",
            name: conn.name,
            state: mapped,
            lastState: lastMapped,
            detail: st.detail,
            toolCount: app.connections.tools.lists[conn.id]?.count,
            network: app.network,
            checkedAtText: ConnRules.formatTime(st.checkedAt)
        )
    }

    private func mapServiceState(_ s: SignIns.State) -> ConnServiceInputState {
        switch s {
        case .added: .added
        case .checking: .discovering
        case .signIn: .needsSignIn
        case .ready: .connected
        case .partial: .degraded
        case .fault: .failed
        }
    }

    private var phoneRows: [ConnRow] {
        _ = permTick
        let calStatus = EKEventStore.authorizationStatus(for: .event)
        let remStatus = EKEventStore.authorizationStatus(for: .reminder)
        let locStatus = CLLocationManager().authorizationStatus
        let micStatus = AVAudioApplication.shared.recordPermission

        return [
            ConnRules.phonePermissionRow(
                id: "phone:calendar",
                name: "Calendar",
                granted: calStatus == .fullAccess,
                askedBefore: calStatus != .notDetermined,
                canAskAgain: calStatus == .notDetermined,
                allowedLine: "Allowed, to read events and add new ones",
                notAskedLine: "Asked the first time Caboose needs your calendar",
                refusedLine: "Blocked in iPhone Settings"
            ),
            ConnRules.phonePermissionRow(
                id: "phone:reminders",
                name: "Reminders",
                granted: remStatus == .fullAccess,
                askedBefore: remStatus != .notDetermined,
                canAskAgain: remStatus == .notDetermined,
                allowedLine: "Allowed, to add and check reminders",
                notAskedLine: "Asked the first time Caboose needs Reminders",
                refusedLine: "Blocked in iPhone Settings"
            ),
            ConnRules.phonePermissionRow(
                id: "phone:location",
                name: "Location",
                granted: locStatus == .authorizedWhenInUse || locStatus == .authorizedAlways,
                askedBefore: locStatus != .notDetermined,
                canAskAgain: locStatus == .notDetermined,
                allowedLine: "Allowed, to see where you are",
                notAskedLine: "Asked the first time Caboose needs it",
                refusedLine: "Blocked in iPhone Settings"
            ),
            ConnRules.phonePermissionRow(
                id: "phone:notif",
                name: "Notifications",
                granted: notifStatus == .authorized || notifStatus == .provisional || notifStatus == .ephemeral,
                askedBefore: notifStatus != .notDetermined,
                canAskAgain: notifStatus == .notDetermined,
                allowedLine: "Allowed, for timetable results",
                notAskedLine: "Asked when you add a run",
                refusedLine: "Blocked in iPhone Settings"
            ),
            ConnRules.phonePermissionRow(
                id: "phone:mic",
                name: "Microphone",
                granted: micStatus == .granted,
                askedBefore: micStatus != .undetermined,
                canAskAgain: micStatus == .undetermined,
                allowedLine: "Allowed, for dictation and Live",
                notAskedLine: "Asked the first time you dictate",
                refusedLine: "Blocked in iPhone Settings"
            ),
        ]
    }

    private func handlePhoneTap(_ id: String) {
        switch id {
        case "phone:calendar":
            if EKEventStore.authorizationStatus(for: .event) == .notDetermined {
                Task {
                    _ = try? await EKEventStore().requestFullAccessToEvents()
                    permTick += 1
                }
            } else if let url = URL(string: UIApplication.openSettingsURLString) {
                openURL(url)
            }
        case "phone:reminders":
            if EKEventStore.authorizationStatus(for: .reminder) == .notDetermined {
                Task {
                    _ = try? await EKEventStore().requestFullAccessToReminders()
                    permTick += 1
                }
            } else if let url = URL(string: UIApplication.openSettingsURLString) {
                openURL(url)
            }
        case "phone:location":
            if CLLocationManager().authorizationStatus == .notDetermined {
                let asker = LocationAsker()
                locationAsker = asker
                asker.ask {
                    permTick += 1
                    locationAsker = nil
                }
            } else if let url = URL(string: UIApplication.openSettingsURLString) {
                openURL(url)
            }
        case "phone:notif":
            if notifStatus == .notDetermined {
                Task {
                    _ = try? await UNUserNotificationCenter.current().requestAuthorization(options: [.alert, .sound, .badge])
                    await refreshNotifs()
                    permTick += 1
                }
            } else if let url = URL(string: UIApplication.openSettingsURLString) {
                openURL(url)
            }
        case "phone:mic":
            if AVAudioApplication.shared.recordPermission == .undetermined {
                Task {
                    _ = await AVAudioApplication.requestRecordPermission()
                    permTick += 1
                }
            } else if let url = URL(string: UIApplication.openSettingsURLString) {
                openURL(url)
            }
        default:
            break
        }
    }

    private func allRows(groups: [ConnGroup], listLoaded: Bool, canUseTools: Bool) -> [ConnRow] {
        var out: [ConnRow] = []
        for g in groups {
            switch g {
            case .server:
                break
            case .webSearch:
                if let r = searchRow { out.append(r) }
            case .memory:
                out.append(memoryRow)
            case .mail:
                if app.mail.all.isEmpty {
                    out.append(ConnRules.mailEmptyRow())
                } else {
                    out.append(contentsOf: app.mail.all.map { Self.mailRow($0, app.mail, network: app.network) })
                }
            case .otherServices:
                if ConnRules.servicesDisabledNote(listLoaded: listLoaded, canUseTools: canUseTools) == nil {
                    out.append(contentsOf: app.connections.all.map(serviceRow))
                }
            case .thisPhone:
                out.append(contentsOf: phoneRows)
            }
        }
        return out
    }
}
