import SwiftUI

/// Monochrome switch matching Android's SwitchMark and docs/design/foundations.md.
private struct MonochromeSwitchStyle: ToggleStyle {
    @Environment(\.accessibilityReduceMotion) private var still
    @Environment(\.isEnabled) private var enabled

    func makeBody(configuration: Configuration) -> some View {
        let on = configuration.isOn
        let knob: CGFloat = on ? 20 : 14
        let trackFill = on ? (enabled ? Ink.text : Ink.soft) : Color.clear
        let border = enabled ? (on ? Ink.text : Ink.soft) : Ink.line
        let knobColor = on ? Ink.ground : (enabled ? Ink.soft : Ink.line)
        Button {
            if still { configuration.isOn.toggle() }
            else { withAnimation(.easeOut(duration: 0.16)) { configuration.isOn.toggle() } }
        } label: {
            ZStack(alignment: .leading) {
                Capsule()
                    .fill(trackFill)
                    .overlay { Capsule().strokeBorder(border, lineWidth: 2) }
                    .frame(width: 52, height: 30)
                Circle()
                    .fill(knobColor)
                    .frame(width: knob, height: knob)
                    .offset(x: on ? 27 : 8)
            }
            .frame(width: 52, height: 44)
            .contentShape(.rect)
        }
        .buttonStyle(.plain)
        .accessibilityAddTraits(.isToggle)
        .accessibilityValue(on ? "On" : "Off")
    }
}

/// The mailbox rows shared by New folder step 2, the Your shopping card and Where to look: each off until turned on.
struct MailboxRows: View {
    let boxes: [Mailbox]
    let on: Set<Int>
    let onChange: (Int, Bool) -> Void
    var usable: (Mailbox) -> Bool = { _ in true }
    var showAddress = true
    var note: ((Mailbox) -> String)? = nil
    @Environment(\.dynamicTypeSize) private var type

    private func name(_ b: Mailbox) -> String {
        MailName.of(MailName.Box(address: b.address, provider: b.provider), boxes.map { MailName.Box(address: $0.address, provider: $0.provider) })
    }

    var body: some View {
        VStack(spacing: 0) {
            ForEach(Array(boxes.enumerated()), id: \.element.id) { idx, b in
                if idx > 0 { Rule() }
                let ok = usable(b)
                let label = VStack(alignment: .leading, spacing: 2) {
                    Text(name(b)).voice(.strong).fixedSize(horizontal: false, vertical: true)
                    if showAddress { Text(WrapWords.email(b.address)).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true) }
                    if let note { Text(ok ? note(b) : "Needs you to sign in again").voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true) }
                    else if !ok { Text("Needs you to sign in again").voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true) }
                }
                .multilineTextAlignment(.leading)
                let binding = Binding(get: { ok && on.contains(b.id) }, set: { onChange(b.id, $0) })
                let spoken = "\(name(b)), \(b.address), switch, \(ok && on.contains(b.id) ? "on" : "off")"
                let toggle = Toggle(name(b), isOn: binding).labelsHidden().toggleStyle(MonochromeSwitchStyle()).disabled(!ok).fixedSize()
                Group {
                    if type.isAccessibilitySize {
                        VStack(alignment: .leading, spacing: 6) {
                            label.frame(maxWidth: .infinity, alignment: .leading)
                            toggle
                        }
                    } else {
                        HStack(alignment: .center, spacing: 12) {
                            label.frame(maxWidth: .infinity, alignment: .leading)
                            toggle
                        }
                    }
                }
                .frame(minHeight: 56)
                .padding(.horizontal, 14).padding(.vertical, 10)
                .contentShape(.rect)
                .onTapGesture { if ok { binding.wrappedValue.toggle() } }
                .accessibilityElement(children: .combine)
                .accessibilityLabel(spoken)
                .accessibilityAddTraits(.isButton)
                .accessibilityAction { if ok { binding.wrappedValue.toggle() } }
            }
        }
    }
}

/// The folder menu's sheet of mailboxes: each with its switch and its state, and one line on what is read.
struct FolderWhereToLook: View {
    static let bills = "Your server sees who wrote to you and the subjects, to find bills. Of new mails it also sees the first lines. Caboose copies invoice and payment mails to this phone, and your server reads them. It looks for new ones until you close Your bills."
    let folder: Folder
    @Environment(AppModel.self) private var app
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        let boxes = app.mail.all.filter(\.read), chosen = folder.boxIds
        let line: String = if folder.isBills {
            Self.bills
        } else if folder.isHealth {
            "Caboose copies letters from your practice and pharmacy from these mailboxes to this phone, and your server reads them. It looks for new ones until you close Your health."
        } else if app.store.shopPage(for: folder.id)?.isShopping == true {
            "Caboose copies order and shipping mails from these mailboxes to this phone, and your server reads them. It looks for new ones until you close Your shopping."
        } else {
            "Caboose copies mails from these mailboxes to this phone, and your server reads them. It looks for new ones while this folder is open."
        }
        SheetPage(title: "Where to look") {
            Text(line).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
            if boxes.isEmpty {
                Text("Caboose can look in your mail once a mailbox is connected.").voice(.body).fixedSize(horizontal: false, vertical: true)
            } else {
                MailboxRows(boxes: boxes, on: chosen, onChange: { id, on in
                    var next = folder.boxIds
                    if on { next.insert(id) } else { next.remove(id) }
                    folder.setBoxes(next)
                    try? app.store.context.save()
                    if folder.isBills {
                        app.folders.syncBillsReadStatus(folder.id)
                        if on { app.folders.look(folder.id, asked: true) }
                    }
                    app.shop.bump()
                }, note: { b in chosen.contains(b.id) ? "On" : "Off" }).card()
            }
        }
    }
}
