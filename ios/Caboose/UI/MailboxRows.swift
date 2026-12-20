import SwiftUI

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
                    if showAddress { Text(b.address.replacingOccurrences(of: "@", with: "@\u{200B}")).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true) }
                    if let note { Text(ok ? note(b) : "Needs you to sign in again").voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true) }
                    else if !ok { Text("Needs you to sign in again").voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true) }
                }
                .multilineTextAlignment(.leading)
                let binding = Binding(get: { ok && on.contains(b.id) }, set: { onChange(b.id, $0) })
                let spoken = "\(name(b)), \(b.address), switch, \(ok && on.contains(b.id) ? "on" : "off")"
                HStack(alignment: .center, spacing: 12) {
                    label.frame(maxWidth: .infinity, alignment: .leading)
                    Toggle(name(b), isOn: binding).labelsHidden().tint(Ink.green).disabled(!ok).fixedSize()
                }
                .frame(minHeight: 56)
                .padding(.horizontal, 14).padding(.vertical, 10)
                .accessibilityElement(children: .combine)
                .accessibilityLabel(spoken)
            }
        }
    }
}

/// The folder menu's sheet of mailboxes: each with its switch and its state, and one line on what is read.
struct FolderWhereToLook: View {
    let folder: Folder
    @Environment(AppModel.self) private var app
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        let boxes = app.mail.all.filter(\.read), chosen = folder.boxIds
        let line: String = if folder.isHealth {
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
                    app.shop.bump()
                }, note: { b in chosen.contains(b.id) ? "On" : "Off" }).card(Ink.edge)
            }
        }
    }
}
