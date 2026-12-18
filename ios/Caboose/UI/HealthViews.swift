import SwiftUI

/// The Medicines part of a health folder page.
struct HealthMedicinesPart: View {
    let folder: Folder
    let state: FolderState
    let open: Bool
    let region: String
    let onAdd: () -> Void
    let onEdit: (FolderEntry) -> Void
    let onOrder: (FolderEntry) -> Void
    let onOrdered: (FolderEntry) -> Void
    let onCollected: (FolderEntry) -> Void
    let onPractice: () -> Void

    var body: some View {
        let rows = HealthOrders.sorted(state.medicines, region: region)
        Stencil(HealthWords.medicinesTitle)
            .padding(.top, 24)
            .accessibilityAddTraits(.isHeader)
            .plainRow()
            .listRowSeparator(.hidden)

        if rows.isEmpty {
            Text(HealthWords.medicinesEmpty)
                .voice(.body, Ink.soft)
                .padding(.vertical, 8)
                .plainRow()
                .listRowSeparator(.hidden)
        } else {
            ForEach(rows) { entry in
                medicineRow(entry)
                    .plainRow()
            }
        }

        if open {
            Pair {
                Button(HealthWords.addMedicine, action: onAdd).buttonStyle(OutlineButton())
                if HealthOrders.practice(in: folder.entries) == nil {
                    Button(HealthWords.addYourPractice, action: onPractice).buttonStyle(OutlineButton())
                }
            }
            .padding(.top, 8)
            .padding(.trailing, 8)
            .plainRow()
            .listRowSeparator(.hidden)
        }

        if let p = HealthOrders.practice(in: folder.entries) {
            Button(action: onPractice) {
                HStack(spacing: 12) {
                    Image(systemName: "phone")
                        .font(.body)
                        .foregroundStyle(Ink.soft)
                        .accessibilityHidden(true)
                    Text(HealthWords.yourPracticeRow(p.entry.value, p.phone))
                        .voice(.body)
                        .multilineTextAlignment(.leading)
                        .frame(maxWidth: .infinity, alignment: .leading)
                }
                .padding(.vertical, 10)
                .frame(minHeight: 48)
                .contentShape(.rect)
            }
            .buttonStyle(.plain)
            .disabled(!open)
            .plainRow()
        }
    }

    private func medicineRow(_ e: FolderEntry) -> some View {
        let info = HealthOrders.parseInfo(e)
        let plan = HealthOrders.plan(name: e.value, info: info, region: region)
        let title = [e.value, e.words].filter { !$0.isEmpty }.joined(separator: " ")
        let subtitle = HealthOrders.rowSubtitle(info: info, plan: plan, region: region)
        let spoken = HealthOrders.spokenRow(name: e.value, strength: e.words, info: info, plan: plan, region: region)

        return VStack(alignment: .leading, spacing: 8) {
            Button { if open { onEdit(e) } } label: {
                VStack(alignment: .leading, spacing: 3) {
                    Text(title).voice(.strong)
                    Text(subtitle).voice(.body, Ink.soft)
                    if info.stage == "collect", let line = plan.line {
                        Text(line).voice(.small, Ink.soft)
                    }
                    Text(HealthWords.noConditionLinked).voice(.small, Ink.soft)
                }
                .multilineTextAlignment(.leading)
                .frame(maxWidth: .infinity, minHeight: 48, alignment: .leading)
                .contentShape(.rect)
            }
            .buttonStyle(.plain)
            .accessibilityElement(children: .combine)
            .accessibilityLabel(spoken)

            if open, plan.turnDue != nil {
                if info.stage == "collect" {
                    Button(HealthWords.collected) { onCollected(e) }
                        .buttonStyle(OutlineButton())
                        .accessibilityLabel("\(HealthWords.collected) \(e.value)")
                } else {
                    Pair {
                        Button(HealthWords.orderNow) { onOrder(e) }
                            .buttonStyle(MainButton())
                            .accessibilityLabel("\(HealthWords.orderNow): \(e.value)")
                        Button(HealthWords.iOrdered) { onOrdered(e) }
                            .buttonStyle(OutlineButton())
                            .accessibilityLabel("\(HealthWords.iOrdered): \(e.value)")
                    }
                }
            }
        }
        .padding(.vertical, 6)
        .padding(.trailing, 8)
    }
}

/// The add/edit sheet for a health medicine.
struct MedicineEditSheet: View {
    let existing: FolderEntry?
    let sourceMail: FolderMail?
    let onOpenPaper: ((FolderMail) -> Void)?
    let onDelete: (() -> Void)?
    let onSave: (_ name: String, _ strength: String, _ info: MedicineInfo) -> Void

    @Environment(\.dismiss) private var dismiss
    @State private var name: String
    @State private var strength: String
    @State private var perDay: String
    @State private var asNeeded: Bool
    @State private var pack: String
    @State private var began: Date
    @State private var needs: String
    @State private var leftToday: String

    private static let calendar = Calendar(identifier: .gregorian)

    init(
        existing: FolderEntry?,
        sourceMail: FolderMail? = nil,
        onOpenPaper: ((FolderMail) -> Void)? = nil,
        onDelete: (() -> Void)? = nil,
        onSave: @escaping (_ name: String, _ strength: String, _ info: MedicineInfo) -> Void
    ) {
        self.existing = existing
        self.sourceMail = sourceMail
        self.onOpenPaper = onOpenPaper
        self.onDelete = onDelete
        self.onSave = onSave

        let info = existing.map(HealthOrders.parseInfo) ?? MedicineInfo()
        _name = State(initialValue: existing?.value ?? "")
        _strength = State(initialValue: existing?.words ?? "")
        _perDay = State(initialValue: info.perDay.map { $0 == floor($0) ? "\(Int($0))" : "\($0)" } ?? "")
        _asNeeded = State(initialValue: info.asNeeded)
        _pack = State(initialValue: info.pack.map(String.init) ?? "")
        let d = Day(info.began) ?? Day(.now, .current)
        _began = State(initialValue: Self.calendar.date(from: DateComponents(year: d.year, month: d.month, day: d.day, hour: 12)) ?? .now)
        _needs = State(initialValue: info.needs.map(String.init) ?? "")
        _leftToday = State(initialValue: info.left.map(String.init) ?? "")
    }

    private var canSave: Bool { !name.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty }

    private var sourceLine: String? {
        guard let existing, !existing.added, !existing.said else { return nil }
        return "From the letter of \(FolderWords.day(existing.at))"
    }

    var body: some View {
        SheetPage(title: existing == nil ? HealthWords.addMedicine : existing!.value) {
            if let sourceLine {
                VStack(alignment: .leading, spacing: 4) {
                    Text(sourceLine).voice(.small, Ink.soft)
                    if let sourceMail, let onOpenPaper {
                        Button(HealthWords.openItsPaper) { dismiss(); onOpenPaper(sourceMail) }
                            .buttonStyle(WordButton(color: Ink.text))
                    }
                }
            }

            field(HealthWords.fieldName, "Ramipril", $name)
            field(HealthWords.fieldStrength, HealthWords.hintStrength, $strength)
            if !asNeeded {
                field(HealthWords.fieldPerDay, HealthWords.hintPerDay, $perDay)
                    .keyboardType(.decimalPad)
            }
            Toggle(isOn: $asNeeded) {
                Text(HealthWords.fieldAsNeeded).voice(.body)
            }
            .tint(Ink.green)
            .frame(minHeight: 48)

            if !asNeeded {
                field(HealthWords.fieldPack, HealthWords.hintPack, $pack)
                    .keyboardType(.numberPad)
                DatePicker(HealthWords.fieldBegan, selection: $began, displayedComponents: .date)
                    .tint(Ink.redText)
                    .frame(minHeight: 48)
                field(HealthWords.fieldNeeds, HealthWords.hintNeeds, $needs)
                    .keyboardType(.numberPad)
            }

            if existing != nil && !asNeeded {
                field(HealthWords.fieldPillCount, HealthWords.hintPillCount, $leftToday)
                    .keyboardType(.numberPad)
            }

            if let onDelete, existing != nil {
                Button(HealthWords.takeItOut) { dismiss(); onDelete() }
                    .buttonStyle(OutlineButton())
                    .padding(.top, 4)
            }

            Pair {
                Button(HealthWords.cancel) { dismiss() }.buttonStyle(OutlineButton())
                Button(HealthWords.save) { saveAndClose() }.buttonStyle(MainButton()).disabled(!canSave)
            }
            .padding(.top, 4)
        }
    }

    private func field(_ title: String, _ hint: String, _ value: Binding<String>) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(title).voice(.smallStrong)
            TextField(title, text: value, prompt: Text(hint).foregroundStyle(Ink.faint))
                .voice(.body)
                .padding(.horizontal, 12)
                .padding(.vertical, 10)
                .frame(minHeight: 48)
                .card(Ink.edge)
                .accessibilityLabel(title)
        }
    }

    private func saveAndClose() {
        var info = existing.map(HealthOrders.parseInfo) ?? MedicineInfo()
        info.asNeeded = asNeeded
        let normalizedPerDay = perDay.trimmingCharacters(in: .whitespacesAndNewlines).replacingOccurrences(of: ",", with: ".")
        info.perDay = asNeeded ? nil : Double(normalizedPerDay).flatMap { $0 > 0 ? $0 : nil }
        info.pack = asNeeded ? nil : Int(pack.trimmingCharacters(in: .whitespacesAndNewlines)).flatMap { $0 > 0 ? $0 : nil }
        info.began = Day(began, .current).iso
        let needsTrim = needs.trimmingCharacters(in: .whitespacesAndNewlines)
        info.needs = needsTrim.isEmpty ? nil : Int(needsTrim).flatMap { $0 >= 0 ? $0 : nil }
        let leftTrim = leftToday.trimmingCharacters(in: .whitespacesAndNewlines)
        if !asNeeded, let leftVal = Int(leftTrim), leftVal >= 0 {
            if info.left != leftVal || info.counted.isEmpty {
                info.left = leftVal
                info.counted = Day(.now, .current).iso
            }
        } else if leftTrim.isEmpty {
            info.left = nil
            info.counted = ""
        }
        onSave(
            name.trimmingCharacters(in: .whitespacesAndNewlines),
            strength.trimmingCharacters(in: .whitespacesAndNewlines),
            info
        )
        dismiss()
    }
}

/// The sheet to add or edit the person's practice name and phone number.
struct PracticeEditSheet: View {
    let existingName: String
    let existingPhone: String
    let onSave: (_ name: String, _ phone: String) -> Void

    @Environment(\.dismiss) private var dismiss
    @State private var name: String
    @State private var phone: String

    init(existingName: String, existingPhone: String, onSave: @escaping (_ name: String, _ phone: String) -> Void) {
        self.existingName = existingName
        self.existingPhone = existingPhone
        self.onSave = onSave
        _name = State(initialValue: existingName)
        _phone = State(initialValue: existingPhone)
    }

    var body: some View {
        SheetPage(title: HealthWords.addYourPractice) {
            VStack(alignment: .leading, spacing: 4) {
                Text(HealthWords.fieldPracticeName).voice(.smallStrong)
                TextField(HealthWords.fieldPracticeName, text: $name, prompt: Text("Praxis Beispiel").foregroundStyle(Ink.faint))
                    .voice(.body)
                    .padding(.horizontal, 12)
                    .padding(.vertical, 10)
                    .frame(minHeight: 48)
                    .card(Ink.edge)
                    .accessibilityLabel(HealthWords.fieldPracticeName)
            }
            VStack(alignment: .leading, spacing: 4) {
                Text(HealthWords.fieldPracticePhone).voice(.smallStrong)
                TextField(HealthWords.fieldPracticePhone, text: $phone, prompt: Text("0221 5550100").foregroundStyle(Ink.faint))
                    .voice(.body)
                    .keyboardType(.phonePad)
                    .padding(.horizontal, 12)
                    .padding(.vertical, 10)
                    .frame(minHeight: 48)
                    .card(Ink.edge)
                    .accessibilityLabel(HealthWords.fieldPracticePhone)
            }
            Pair {
                Button(HealthWords.cancel) { dismiss() }.buttonStyle(OutlineButton())
                Button(HealthWords.save) {
                    onSave(
                        name.trimmingCharacters(in: .whitespacesAndNewlines),
                        phone.trimmingCharacters(in: .whitespacesAndNewlines)
                    )
                    dismiss()
                }
                .buttonStyle(MainButton())
                .disabled(name.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
            }
            .padding(.top, 4)
        }
    }
}

/// The Order now sheet: drafted words to say/copy, optional quarterly card line in Germany, Call the practice (when dialing is available), and I ordered.
struct OrderNowSheet: View {
    let entry: FolderEntry
    let practicePhone: String
    let region: String
    let orderedThisQuarter: Bool
    let onOrdered: () -> Void

    @Environment(\.dismiss) private var dismiss
    @Environment(\.openURL) private var openURL
    @State private var copied = false

    private var telURL: URL? {
        let digits = practicePhone.filter { $0.isASCII && $0.isNumber || $0 == "+" }
        guard !digits.isEmpty else { return nil }
        return URL(string: "tel:\(digits)")
    }

    private var canDial: Bool {
        guard let telURL else { return false }
        return UIApplication.shared.canOpenURL(telURL)
    }

    var body: some View {
        let info = HealthOrders.parseInfo(entry)
        let orderWords = HealthOrders.words(
            region: region,
            name: entry.value,
            strength: entry.words,
            pack: info.pack,
            orderedThisQuarter: orderedThisQuarter
        )
        let joined = orderWords.lines.joined(separator: "\n\n")

        SheetPage(title: HealthWords.orderTitle(entry.value)) {
            VStack(alignment: .leading, spacing: 14) {
                ForEach(orderWords.lines, id: \.self) { line in
                    Text(line)
                        .voice(.lead)
                        .textSelection(.enabled)
                        .fixedSize(horizontal: false, vertical: true)
                }
            }
            .padding(16)
            .frame(maxWidth: .infinity, alignment: .leading)
            .card(Ink.edge)

            if let card = orderWords.card {
                Text(card)
                    .voice(.body, Ink.soft)
                    .fixedSize(horizontal: false, vertical: true)
            }

            Button(copied ? HealthWords.copied : HealthWords.copy) {
                UIPasteboard.general.string = joined
                copied = true
                AccessibilityNotification.Announcement(HealthWords.copied).post()
            }
            .buttonStyle(OutlineButton())

            if canDial, let telURL {
                Button(HealthWords.callThePractice) {
                    openURL(telURL)
                }
                .buttonStyle(OutlineButton())
            }

            Button(HealthWords.iOrdered) {
                onOrdered()
                dismiss()
            }
            .buttonStyle(MainButton())
        }
        .task(id: copied) {
            if copied, (try? await Task.sleep(for: .seconds(2))) != nil { copied = false }
        }
    }
}
