import SwiftUI

/// What is right in place of an entry, or that it is not so at all.
struct FolderFix: View {
    let entry: FolderEntry, mail: FolderMail?, out: () -> Void, save: (FolderEntry) -> Void
    @Environment(\.dismiss) private var dismiss
    @State private var new: FolderEntry

    init(entry: FolderEntry, mail: FolderMail?, out: @escaping () -> Void, save: @escaping (FolderEntry) -> Void) {
        self.entry = entry; self.mail = mail; self.out = out; self.save = save
        _new = State(initialValue: entry)
    }
    private var named: Bool { entry.kind == .number || entry.kind == .person }
    private var dated: Bool { entry.kind == .deadline || entry.kind == .appointment || entry.kind == .plan }

    var body: some View {
        SheetPage(title: "What is right?") {
            source
            if !named, entry.kind != .plan { field(entry.kind == .step ? "What to do" : "What it is", "Words", $new.words) }
            if entry.kind == .number { ChoiceRow("Kind", FolderWords.kinds + [("other", "Other")], kind) { new.label = $0 }.frame(minHeight: 48) }
            // Of another kind the number is shown by its name, which the person may know better, such as the complaint ID.
            if entry.kind == .number, kind == "other" { field("Name", "Like: Claim number", $new.words) }
            if named || entry.kind == .money { amount }
            if entry.kind == .step { turn; lastDay }
            if dated { day }
            Pair {
                Button("Take it out") { dismiss(); out() }.buttonStyle(OutlineButton())
                Button("Save") { dismiss(); save(tidied) }.buttonStyle(MainButton()).disabled(!whole)
            }
            .padding(.top, 4)
        }
    }
    @ViewBuilder private var source: some View {
        if entry.said { Text(FolderWords.said(entry)).voice(.small, Ink.soft) }
        if entry.posted, !entry.quote.isBlank { Text("The letter says: \"\(entry.quote)\"").voice(.small, Ink.soft) }
        if let mail, FolderCheck.find(mail.text, entry.quote) != nil { Text("The mail says: \"\(entry.quote)\"").voice(.small, Ink.soft) }
    }
    /// A model takes one for another now and then.
    private var kind: String { FolderWords.kinds.contains { $0.0 == new.label } ? new.label : "other" }
    private var amount: some View {
        let name = switch entry.kind { case .person: "Name"; case .money: "Amount"; default: "Number" }
        return field(name, entry.kind == .money ? "89.00 EUR" : name, $new.value).autocorrectionDisabled()
    }
    private func field(_ name: String, _ hint: String, _ words: Binding<String>) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(name).voice(.smallStrong)
            TextField(name, text: words, prompt: Text(hint).foregroundStyle(Ink.faint), axis: .vertical).voice(.body).lineLimit(1...4).padding(.horizontal, 12).padding(.vertical, 10).frame(minHeight: 48).card(Ink.edge).accessibilityLabel(name)
        }
    }

    private var turn: some View {
        VStack(alignment: .leading, spacing: 4) {
            Text("Whose turn").voice(.smallStrong)
            Wrap { Chip(text: "Yours", on: new.yours, tall: true) { new.yours = true }; Chip(text: "Theirs", on: !new.yours, tall: true) { new.yours = false } }
        }
    }
    @ViewBuilder private var lastDay: some View {
        Toggle(isOn: Binding { !new.due.isEmpty } set: { new.due = $0 ? Day(.now, .current).iso : "" }) { Text("It has a last day").voice(.body) }.tint(Ink.button).frame(minHeight: 48)
        if !new.due.isEmpty { DatePicker(selection: date(new.due) { new.due = Day($0, .current).iso }, displayedComponents: .date) { Text("Last day").voice(.body) }.tint(Ink.redText).frame(minHeight: 48) }
    }
    @ViewBuilder private var day: some View {
        if FolderCheck.date(new.value) == nil { Button("Choose a day") { new.value = Day(.now, .current).iso }.buttonStyle(OutlineButton()) } else {
            let time = FolderCheck.time(new.value) != nil
            DatePicker(selection: date(new.value) { new.value = Self.value($0, time: time) }, displayedComponents: time ? [.date, .hourAndMinute] : .date) { Text(time ? "Day and time" : "Day").voice(.body) }.tint(Ink.redText).frame(minHeight: 48)
        }
    }
    /// The days of an entry are those of this calendar, whatever the iPhone shows.
    private static let calendar = Calendar(identifier: .gregorian)
    private func date(_ value: String, _ set: @escaping (Date) -> Void) -> Binding<Date> {
        let d = FolderCheck.date(value) ?? Day(.now, .current), t = FolderCheck.time(value)
        return Binding { Self.calendar.date(from: DateComponents(year: d.year, month: d.month, day: d.day, hour: t?.hour ?? 12, minute: t?.minute ?? 0)) ?? .now } set: { set($0) }
    }
    private static func value(_ d: Date, time: Bool) -> String {
        let p = calendar.dateComponents([.hour, .minute], from: d)
        return Day(d, .current).iso + (time ? String(format: "T%02d:%02d", p.hour ?? 0, p.minute ?? 0) : "")
    }

    private var tidied: FolderEntry { var e = new; e.words = MailText.line(e.words); e.value = e.value.trimmingCharacters(in: .whitespacesAndNewlines); return e }
    private var whole: Bool {
        switch entry.kind {
        case .money: FolderCheck.amount(new.value) != nil
        case .number, .person: !new.value.isBlank
        case .deadline, .appointment: FolderCheck.date(new.value) != nil && !new.words.isBlank
        case .event, .step: !new.words.isBlank
        case .plan: FolderCheck.date(new.value) != nil
        }
    }
}
