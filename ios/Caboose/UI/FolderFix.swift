import SwiftUI

/// What is right in place of an entry, or that it is not so at all.
struct FolderFix: View {
    let entry: FolderEntry, mail: FolderMail?, out: () -> Void, save: (FolderEntry) -> Void
    /// The booking of the entry, where it can go into the calendar.
    private let booked: Stop?
    @State private var adding: TripAdd?
    @Environment(\.dismiss) private var dismiss
    @State private var new: FolderEntry
    @State private var address: String
    @State private var expDay: Date
    @State private var expPaidWith: String

    private let plan: Leg?
    private let initialInfo: ExpenseInfo
    private var isExpense: Bool { entry.kind == .money && (entry.label == "paid" || initialInfo != ExpenseInfo()) }

    /// `mail` is under the lock though its folder is not, so its sentence goes with the lock.
    private let covered: Bool
    init(entry: FolderEntry, mail: FolderMail?, covered: Bool = false, booked: Stop? = nil, out: @escaping () -> Void, save: @escaping (FolderEntry) -> Void) {
        self.entry = entry; self.mail = mail; self.covered = covered; self.booked = booked; self.out = out; self.save = save
        let p = Leg.of(entry)
        self.plan = p
        var initial = entry
        if let p { initial.words = p.title(entry.words) }
        let info = FolderExpenses.parseInfo(entry)
        self.initialInfo = info
        _new = State(initialValue: initial)
        _address = State(initialValue: p?.from.address ?? "")
        let d = FolderCheck.date(info.day) ?? Day(entry.at, .current)
        _expDay = State(initialValue: Self.calendar.date(from: DateComponents(year: d.year, month: d.month, day: d.day, hour: 12)) ?? .now)
        _expPaidWith = State(initialValue: info.paidWith)
    }
    private var named: Bool { entry.kind == .number || entry.kind == .person }
    private var dated: Bool { entry.kind == .deadline || entry.kind == .appointment || entry.kind == .plan }

    var body: some View {
        SheetPage(title: "What is right?") {
            source
            if entry.kind == .money, entry.doubt == .compare, !initialInfo.otherAmount.isEmpty {
                VStack(alignment: .leading, spacing: 8) {
                    Text("Compare readings").voice(.strong, Ink.amberText)
                    Text("Server read \(entry.value); phone read \(initialInfo.otherAmount)").voice(.small)
                    Pair {
                        Button("Use \(entry.value)") { new.value = entry.value }.buttonStyle(OutlineButton())
                        Button("Use \(initialInfo.otherAmount)") { new.value = initialInfo.otherAmount }.buttonStyle(OutlineButton())
                    }
                }
                .padding(12).frame(maxWidth: .infinity, alignment: .leading).card(Ink.amber, fill: Ink.amberFill)
            }
            if plan != nil {
                field("Title", "Title", $new.words)
                field("Address", "Address", $address)
            } else if entry.kind == .number, new.label == "address" {
                field("Place", "Name", $new.words)
            } else if isExpense {
                field("Merchant", "Merchant", $new.words)
            } else if !named {
                field(entry.kind == .step ? "What to do" : "What it is", "Words", $new.words)
            }
            if entry.kind == .number { ChoiceRow("Kind", FolderWords.kinds + [("other", "Other")], kind) { new.label = $0 }.frame(minHeight: 48) }
            // Of another kind the number is shown by its name, which the person may know better, such as the complaint ID.
            if entry.kind == .number, kind == "other" { field("Name", "Like: Claim number", $new.words) }
            if named || entry.kind == .money { amount }
            if isExpense {
                DatePicker("Day", selection: $expDay, displayedComponents: .date).datePickerStyle(.row).tint(Ink.redText).frame(minHeight: 48)
                field("Paid with", "Card ending 4417", $expPaidWith)
            }
            if entry.kind == .step { turn; lastDay }
            if dated { day }
            Pair {
                Button("Take it out") { dismiss(); out() }.buttonStyle(OutlineButton())
                Button("Save") { dismiss(); save(tidied) }.buttonStyle(MainButton()).disabled(!whole)
            }
            .padding(.top, 4)
            Button("Cancel") { dismiss() }.buttonStyle(WordButton(color: Ink.soft))
        }
        .sheetUnderLock(item: $adding) { TripCalendar(stops: $0.stops) }
    }
    @ViewBuilder private var source: some View {
        if entry.added { Text("You added this").voice(.small, Ink.soft) }
        else if entry.said { Text(FolderWords.said(entry)).voice(.small, Ink.soft) }
        if entry.posted, !entry.quote.isBlank { Text("The letter says: \"\(entry.quote)\"").voice(.small, Ink.soft) }
        if let mail, FolderCheck.find(mail.text, entry.quote) != nil { Covered(covered: covered) { Text("The mail says: \"\(entry.quote)\"").voice(.small, Ink.soft) } shut: { EmptyView() } }
    }
    /// A model takes one for another now and then.
    private var kind: String { FolderWords.kinds.contains { $0.0 == new.label } ? new.label : "other" }
    private var amount: some View {
        let name = switch entry.kind { case .person: "Name"; case .money: "Amount"; case .number where new.label == "address": "Address"; default: "Number" }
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
        if !new.due.isEmpty { DatePicker(selection: date(new.due) { new.due = Day($0, .current).iso }, displayedComponents: .date) { Text("Last day").voice(.body) }.datePickerStyle(.row).tint(Ink.redText).frame(minHeight: 48) }
    }
    @ViewBuilder private var day: some View {
        if FolderCheck.date(new.value) == nil { Button("Choose a day") { new.value = Day(.now, .current).iso }.buttonStyle(OutlineButton()) } else {
            let time = FolderCheck.time(new.value) != nil
            DatePicker(selection: date(new.value) { new.value = Self.value($0, time: time) }, displayedComponents: time ? [.date, .hourAndMinute] : .date) { Text(time ? "Day and time" : "Day").voice(.body) }.datePickerStyle(.row).tint(Ink.redText).frame(minHeight: 48)
            if plan != nil {
                Button(time ? "No time" : "Add time") {
                    if time { new.value = String(new.value.prefix(10)) }
                    else { new.value = String(new.value.prefix(10)) + "T12:00" }
                }
                .buttonStyle(WordButton(color: Ink.soft))
            }
            // The calendar opens over this page with what stands on it, and leads back to it.
            if let booked { Button("Add to your calendar") { adding = TripAdd(stops: [booked.with(tidied)]) }.buttonStyle(OutlineButton()) }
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

    private var tidied: FolderEntry {
        var e = new
        e.words = MailText.line(e.words)
        e.value = e.value.trimmingCharacters(in: .whitespacesAndNewlines)
        if var p = plan {
            p.name = e.words.isEmpty ? p.name : e.words
            p.from.address = MailText.line(address)
            e.plan = PlanTime.of(p, was: entry.value, now: e.value, paper: mail, zone: .current).text
        } else if isExpense {
            var info = initialInfo
            info.day = Day(expDay, .current).iso
            info.merchant = e.words
            info.paidWith = MailText.line(expPaidWith)
            e.plan = FolderExpenses.encodeInfo(info)
        }
        return e
    }
    private var whole: Bool {
        switch entry.kind {
        case .money: FolderCheck.amount(new.value) != nil
        case .number, .person, .medicine, .diagnosis, .finding, .careStep, .safetyNet, .notice, .bill, .subscription, .candidate, .spend, .route: !new.value.isBlank
        case .deadline, .appointment: FolderCheck.date(new.value) != nil && !new.words.isBlank
        case .event, .step, .date, .like, .allergy, .next, .owe: !new.words.isBlank
        case .plan, .expect: FolderCheck.date(new.value) != nil
        case .stage, .item, .returns, .act, .invoice, .term, .closed: !new.value.isBlank || !new.words.isBlank
        }
    }
}
