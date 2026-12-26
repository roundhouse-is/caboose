import SwiftUI

/// A state card in the chat, drawn by the app from the same report that `app_status` returned.
struct StateCardView: View {
    let state: SelfHelpState?
    let chat: ChatModel
    @Environment(AppModel.self) private var app
    @Environment(Router.self) private var router
    @Environment(\.openURL) private var openURL
    @Environment(\.dynamicTypeSize) private var type
    @State private var asking: FixOpt?

    var body: some View {
        if let state {
            let card = SelfHelp.card(state)
            let edge: Color = card.tone == "red" ? Ink.red : card.tone == "amber" ? Ink.amber : card.tone == "green" ? Ink.green : Ink.line
            let fill: Color = card.tone == "red" ? Ink.red.opacity(0.12) : card.tone == "amber" ? Ink.amberFill : card.tone == "green" ? Ink.greenFill : Ink.surface
            let lamp: Color = card.tone == "red" ? Ink.red : card.tone == "amber" ? Ink.amber : card.tone == "green" ? Ink.green : Ink.faint
            let fix = state.fixes.first
            let open = fix != nil ? card.buttons.dropFirst().first : card.buttons.first
            VStack(alignment: .leading, spacing: 8) {
                HStack(spacing: 8) { Lamp(color: lamp, size: 10); Stencil(card.head, Ink.soft) }
                if !card.state.isEmpty { Text(card.state).voice(.strong) }
                if !card.jobs.isEmpty {
                    VStack(alignment: .leading, spacing: 4) {
                        ForEach(Array(card.jobs.enumerated()), id: \.offset) { _, row in
                            let label = row.first ?? "", detail = row.dropFirst().first ?? ""
                            if type.isAccessibilitySize { VStack(alignment: .leading, spacing: 1) { Text(label).voice(.smallStrong); Text(detail).voice(.small) } }
                            else { HStack(alignment: .firstTextBaseline, spacing: 10) { Text(label).voice(.smallStrong).frame(width: 92, alignment: .leading); Text(detail).voice(.small).frame(maxWidth: .infinity, alignment: .leading) } }
                        }
                    }
                }
                if !card.why.isEmpty { Text(card.why).voice(.body).fixedSize(horizontal: false, vertical: true) }
                if !card.buttons.isEmpty {
                    if type.isAccessibilitySize {
                        VStack(spacing: 8) {
                            if let fix, card.buttons.first == fix.label { Button(fix.label) { tapped(fix) }.buttonStyle(MainButton()) }
                            if let open { Button(open) { to(state.screen) }.buttonStyle(OutlineButton()) }
                        }
                    } else {
                        Wrap {
                            if let fix, card.buttons.first == fix.label { Button(fix.label) { tapped(fix) }.buttonStyle(MainButton()) }
                            if let open { Button(open) { to(state.screen) }.buttonStyle(OutlineButton()) }
                        }
                    }
                }
                Text("From Caboose, as it is now").voice(.small, Ink.soft)
            }
            .padding(14).frame(maxWidth: .infinity, alignment: .leading)
            .background(fill, in: .rect(cornerRadius: 14)).overlay { RoundedRectangle(cornerRadius: 14).strokeBorder(edge, lineWidth: 2) }
            .accessibilityElement(children: .contain)
            .accessibilityLabel([card.head, card.state, card.why].filter { !$0.isEmpty }.joined(separator: ". "))
            .alert(item: Binding(get: { asking }, set: { asking = $0 })) { f in
                Alert(title: Text(f.label), message: Text(f.action == "download_ear" ? "This downloads a file to the phone." : "This costs one search on your account."),
                      primaryButton: .default(Text("Allow once")) { run(f) }, secondaryButton: .cancel(Text("Not now")))
            }
        }
    }

    private func tapped(_ f: FixOpt) { if f.confirms(auto: app.settings.autoMode) { asking = f } else { run(f) } }

    private func run(_ f: FixOpt) {
        var o: [JSON.Field] = [.init("action", .string(f.action))]
        if !f.target.isEmpty { o.append(.init("target", .string(f.target))) }
        guard let a = Arguments(JSON.object(o).encoded) else { return }
        Task { _ = await app.selfHelpChange(a, a.json, personText: "") }
    }

    private func to(_ screen: String) {
        chat.watchSettings(SelfHelp.parts(forScreen: screen))
        if screen.hasPrefix("run:") {
            if let n = Int(screen.dropFirst(4)) { router.path = [.timetable, .run(n)] }
            return
        }
        switch screen {
        case "timetable": router.path = [.timetable]
        case "phone": if let u = URL(string: UIApplication.openSettingsURLString) { openURL(u) }
        case "models": router.settingsFocus = nil; router.showSettings = true
        case "search": router.settingsFocus = .search; router.showSettings = true
        case "memory", "services", "tools": router.settingsFocus = .connections; router.showSettings = true
        default:
            if screen.hasPrefix("mail:") { router.settingsFocus = .connections; router.showSettings = true }
            else { router.settingsFocus = nil; router.showSettings = true }
        }
    }
}

extension FixOpt: Identifiable { public var id: String { action + target } }
