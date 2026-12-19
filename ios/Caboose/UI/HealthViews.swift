import SwiftUI

/// The Check these part of a health folder page, hidden when empty.
struct HealthCheckPart: View {
    let folder: Folder
    let state: FolderState
    let onKeep: (FolderEntry) -> Void
    let onNotRight: (FolderEntry) -> Void
    let onOpenPaper: (FolderMail) -> Void

    private var waiting: [FolderEntry] {
        folder.entries.filter {
            !$0.gone && ($0.kind == .medicine || $0.kind == .diagnosis) && $0.doubt == .awaits && !$0.confirmed
        }
    }

    var body: some View {
        if !waiting.isEmpty {
            Stencil(HealthWords.checkTheseTitle)
                .fixedSize(horizontal: false, vertical: true)
                .padding(.top, 24)
                .accessibilityAddTraits(.isHeader)
                .plainRow()
                .listRowSeparator(.hidden)

            Text(HealthWords.checkTheseIntro)
                .voice(.small, Ink.soft)
                .fixedSize(horizontal: false, vertical: true)
                .padding(.bottom, 4)
                .plainRow()
                .listRowSeparator(.hidden)

            ForEach(waiting) { entry in
                checkRow(entry)
                    .plainRow()
            }
        }
    }

    private func rowTitle(_ e: FolderEntry) -> String {
        if e.kind == .medicine {
            let matchesKept = state.medicines.contains {
                $0.id != e.id && $0.value.trimmingCharacters(in: .whitespacesAndNewlines).lowercased() == e.value.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
            }
            if matchesKept {
                return HealthWords.againFrom(e.value, HealthRead.shortDate(Day(e.at, .current)))
            }
            let info = HealthOrders.parseInfo(e)
            let name = [e.value, e.words].filter { !$0.isEmpty }.joined(separator: " ")
            if info.asNeeded { return "\(name), \(HealthWords.asNeeded.lowercased())" }
            if let pd = info.perDay {
                let pdText = pd == floor(pd) ? "\(Int(pd))" : "\(pd)"
                return "\(name), \(pdText) a day"
            }
            return name
        } else {
            let info = HealthRead.parseInfo(e)
            let cert = HealthRead.certaintyText(info.certainty)
            return [e.value, info.code, cert].filter { !$0.isEmpty }.joined(separator: ", ")
        }
    }

    private func checkRow(_ e: FolderEntry) -> some View {
        let paper = state.mail(e)
        return VStack(alignment: .leading, spacing: 8) {
            VStack(alignment: .leading, spacing: 3) {
                Text(rowTitle(e)).voice(.strong)
                    .fixedSize(horizontal: false, vertical: true)
                if e.kind == .diagnosis, !e.words.isBlank {
                    Text(HealthWords.translationPrefix(e.words)).voice(.small, Ink.soft)
                        .fixedSize(horizontal: false, vertical: true)
                }
                if let paper {
                    Text(FolderWords.subject(paper)).voice(.small, Ink.soft)
                        .fixedSize(horizontal: false, vertical: true)
                }
            }
            .multilineTextAlignment(.leading)
            Wrap(gap: 10) {
                Button(HealthWords.keep) { onKeep(e) }
                    .buttonStyle(OutlineButton())
                    .accessibilityLabel("\(HealthWords.keep): \(e.value)")
                Button(HealthWords.notRight) { onNotRight(e) }
                    .buttonStyle(OutlineButton())
                    .accessibilityLabel("\(HealthWords.notRight): \(e.value)")
                if let paper {
                    Button(HealthWords.openItsPaper) { onOpenPaper(paper) }
                        .buttonStyle(WordButton(color: Ink.text))
                        .accessibilityLabel("\(HealthWords.openItsPaper): \(e.value)")
                }
            }
        }
        .padding(.vertical, 8)
        .padding(.trailing, 8)
    }
}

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
    let onLink: (FolderEntry) -> Void

    var body: some View {
        let closed = HealthOrders.closed(folder.entries)
        let rows = HealthOrders.sorted(state.medicines, region: region, closed: closed)
        Stencil(HealthWords.medicinesTitle)
            .fixedSize(horizontal: false, vertical: true)
            .padding(.top, 24)
            .accessibilityAddTraits(.isHeader)
            .plainRow()
            .listRowSeparator(.hidden)

        if rows.isEmpty {
            Text(HealthWords.medicinesEmpty)
                .voice(.body, Ink.soft)
                .fixedSize(horizontal: false, vertical: true)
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
                HStack(alignment: .top, spacing: 12) {
                    Image(systemName: "phone")
                        .font(.body)
                        .foregroundStyle(Ink.soft)
                        .accessibilityHidden(true)
                    Text(HealthWords.yourPracticeRow(p.entry.value, p.phone))
                        .voice(.body)
                        .multilineTextAlignment(.leading)
                        .fixedSize(horizontal: false, vertical: true)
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
        let closed = HealthOrders.closed(folder.entries)
        let info = HealthOrders.parseInfo(e)
        let plan = HealthOrders.plan(name: e.value, info: info, region: region, closed: closed)
        let title = [e.value, e.words].filter { !$0.isEmpty }.joined(separator: " ")
        let subtitle = HealthOrders.rowSubtitle(info: info, plan: plan, region: region, closed: closed)
        let spoken = HealthOrders.spokenRow(name: e.value, strength: e.words, info: info, plan: plan, region: region)
        let past = plan.turnDue.map { $0 < Day(.now, .current) } ?? false

        return VStack(alignment: .leading, spacing: 8) {
            Button { if open { onEdit(e) } } label: {
                VStack(alignment: .leading, spacing: 3) {
                    Text(title).voice(.strong)
                        .fixedSize(horizontal: false, vertical: true)
                    Text(subtitle).voice(.body, past ? Ink.redText : Ink.soft)
                        .fontWeight(past ? .bold : .regular)
                        .fixedSize(horizontal: false, vertical: true)
                    if info.stage == "collect", let line = plan.line {
                        Text(line).voice(.small, Ink.soft)
                            .fixedSize(horizontal: false, vertical: true)
                    }
                    if let linkText = linkedText(info) {
                        Text(linkText).voice(.small, Ink.soft)
                            .fixedSize(horizontal: false, vertical: true)
                    } else {
                        Text(HealthWords.noConditionLinked).voice(.small, Ink.soft)
                            .fixedSize(horizontal: false, vertical: true)
                    }
                }
                .multilineTextAlignment(.leading)
                .frame(maxWidth: .infinity, minHeight: 48, alignment: .leading)
                .contentShape(.rect)
            }
            .buttonStyle(.plain)
            .accessibilityElement(children: .combine)
            .accessibilityLabel(spoken)

            if open, linkedText(info) == nil, !state.diagnoses.isEmpty {
                Button(HealthWords.linkIt) { onLink(e) }
                    .buttonStyle(WordButton(color: Ink.text))
                    .accessibilityLabel("\(HealthWords.linkIt): \(e.value)")
            }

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

    private func linkedText(_ info: MedicineInfo) -> String? {
        guard let link = info.links.first,
              let diag = state.diagnoses.first(where: { $0.id == link.diagnosis }) else { return nil }
        return HealthWords.forConditionLine(diag.value, HealthRead.linkLine(by: link.by, date: link.day))
    }
}

/// The Diagnoses part of a health folder page.
struct HealthDiagnosesPart: View {
    let state: FolderState
    let onTap: (HealthRead.DiagnosisRow) -> Void

    var body: some View {
        let rows = HealthRead.diagnosisRows(state.diagnoses)
        Stencil(HealthWords.diagnosesTitle)
            .fixedSize(horizontal: false, vertical: true)
            .padding(.top, 24)
            .accessibilityAddTraits(.isHeader)
            .plainRow()
            .listRowSeparator(.hidden)
            .id(HealthWords.diagnosesTitle)

        if rows.isEmpty {
            Text(HealthWords.diagnosesEmpty)
                .voice(.body, Ink.soft)
                .fixedSize(horizontal: false, vertical: true)
                .padding(.vertical, 8)
                .plainRow()
                .listRowSeparator(.hidden)
        } else {
            ForEach(rows) { row in
                diagnosisRow(row)
                    .plainRow()
            }
        }
    }

    private func linkedMedicines(for row: HealthRead.DiagnosisRow) -> [String] {
        let ids = Set(row.entries.map(\.id))
        return state.medicines.filter { med in
            HealthOrders.parseInfo(med).links.contains { ids.contains($0.diagnosis) }
        }.map(\.value)
    }

    private func diagnosisRow(_ row: HealthRead.DiagnosisRow) -> some View {
        let meds = linkedMedicines(for: row)
        return Button { onTap(row) } label: {
            VStack(alignment: .leading, spacing: 3) {
                Text(row.words).voice(.strong)
                    .fixedSize(horizontal: false, vertical: true)
                if !row.translation.isBlank {
                    Text(HealthWords.translationPrefix(row.translation)).voice(.body, Ink.soft)
                        .fixedSize(horizontal: false, vertical: true)
                }
                if !row.status.isBlank {
                    Text(row.status).voice(.small, Ink.soft)
                        .fixedSize(horizontal: false, vertical: true)
                }
                if let timeline = row.timeline {
                    Text(timeline).voice(.small, Ink.soft)
                        .fixedSize(horizontal: false, vertical: true)
                }
                if !meds.isEmpty {
                    Text("\(HealthWords.medicinesLabel): \(meds.joined(separator: ", "))").voice(.small, Ink.soft)
                        .fixedSize(horizontal: false, vertical: true)
                }
            }
            .multilineTextAlignment(.leading)
            .frame(maxWidth: .infinity, minHeight: 48, alignment: .leading)
            .padding(.vertical, 8)
            .padding(.trailing, 8)
            .contentShape(.rect)
        }
        .buttonStyle(.plain)
        .accessibilityElement(children: .combine)
    }
}

/// Detail sheet for a diagnosis row: chronic toggle (only when not letter-marked), Open its paper, and optional Explain the letter.
struct DiagnosisDetailSheet: View {
    let row: HealthRead.DiagnosisRow
    let sourceMail: FolderMail?
    let linkedMedicines: [String]
    let open: Bool
    let onToggleChronic: () -> Void
    let onOpenPaper: (FolderMail) -> Void
    let onExplain: ((FolderMail) -> Void)?

    @Environment(\.dismiss) private var dismiss

    var body: some View {
        SheetPage(title: row.words) {
            if !row.translation.isBlank {
                Text(HealthWords.translationPrefix(row.translation)).voice(.body, Ink.soft)
                    .fixedSize(horizontal: false, vertical: true)
            }
            if !row.code.isBlank {
                Text(row.code).voice(.small, Ink.soft)
                    .fixedSize(horizontal: false, vertical: true)
            }
            if !row.status.isBlank {
                Text(row.status).voice(.body)
                    .fixedSize(horizontal: false, vertical: true)
            }
            if let timeline = row.timeline {
                Text(timeline).voice(.small, Ink.soft)
                    .fixedSize(horizontal: false, vertical: true)
            }
            if !linkedMedicines.isEmpty {
                Text("\(HealthWords.medicinesLabel): \(linkedMedicines.joined(separator: ", "))").voice(.small, Ink.soft)
                    .fixedSize(horizontal: false, vertical: true)
            }

            if open, row.chronic != "letter" {
                Button(row.chronic == "person" ? HealthWords.notChronic : HealthWords.markAsChronic) {
                    onToggleChronic()
                    dismiss()
                }
                .buttonStyle(OutlineButton())
            }

            if let sourceMail {
                Button(HealthWords.openItsPaper) {
                    dismiss()
                    onOpenPaper(sourceMail)
                }
                .buttonStyle(OutlineButton())

                if let onExplain {
                    Button(HealthWords.explainTheLetter) {
                        dismiss()
                        onExplain(sourceMail)
                    }
                    .buttonStyle(MainButton())
                }
            }
        }
    }
}

/// Single-choice sheet to link a medicine to a kept diagnosis.
struct LinkDiagnosisSheet: View {
    let medicine: FolderEntry
    let diagnoses: [FolderEntry]
    let onPick: (FolderEntry) -> Void

    @Environment(\.dismiss) private var dismiss

    var body: some View {
        SheetPage(title: HealthWords.linkConditionTitle) {
            if diagnoses.isEmpty {
                Text(HealthWords.noLinkedDiagnoses).voice(.body, Ink.soft)
                    .fixedSize(horizontal: false, vertical: true)
            } else {
                ForEach(diagnoses) { diag in
                    Button {
                        onPick(diag)
                        dismiss()
                    } label: {
                        VStack(alignment: .leading, spacing: 2) {
                            Text(diag.value).voice(.strong)
                                .fixedSize(horizontal: false, vertical: true)
                            if !diag.words.isBlank {
                                Text(HealthWords.translationPrefix(diag.words)).voice(.small, Ink.soft)
                                    .fixedSize(horizontal: false, vertical: true)
                            }
                        }
                        .multilineTextAlignment(.leading)
                        .frame(maxWidth: .infinity, minHeight: 48, alignment: .leading)
                        .padding(.horizontal, 12)
                        .padding(.vertical, 8)
                        .card(Ink.edge)
                        .contentShape(.rect)
                    }
                    .buttonStyle(.plain)
                }
            }
            Button(HealthWords.cancel) { dismiss() }.buttonStyle(OutlineButton())
        }
    }
}

/// Fixed outlined card under the newest answer of an Explain chat, never generated by the model.
struct ExplainCallCard: View {
    let ref: ExplainRef
    let region: String
    @Environment(Router.self) private var router
    @Environment(\.openURL) private var openURL
    @Environment(\.dynamicTypeSize) private var type

    var body: some View {
        let rows = HealthWords.callCard(region: region)
        VStack(alignment: .leading, spacing: 12) {
            Stencil(HealthWords.whomToCall, Ink.text)
                .fixedSize(horizontal: false, vertical: true)
                .accessibilityAddTraits(.isHeader)

            VStack(alignment: .leading, spacing: 10) {
                ForEach(rows, id: \.self) { row in
                    callRow(row)
                }
            }

            Rule()

            Text(HealthWords.explainNote)
                .voice(.small, Ink.soft)
                .fixedSize(horizontal: false, vertical: true)

            Button(HealthWords.openTheReport) {
                router.path.append(.mail(FolderPlace(folder: ref.folder, mail: ref.mail)))
            }
            .buttonStyle(OutlineButton())
        }
        .padding(14)
        .frame(maxWidth: .infinity, alignment: .leading)
        .card(Ink.edge)
    }

    @ViewBuilder private func callRow(_ row: CallRow) -> some View {
        let layout = type.isAccessibilitySize
            ? AnyLayout(VStackLayout(alignment: .leading, spacing: 6))
            : AnyLayout(HStackLayout(alignment: .center, spacing: 12))
        layout {
            Text(row.label)
                .voice(.body)
                .frame(maxWidth: .infinity, alignment: .leading)
                .fixedSize(horizontal: false, vertical: true)
            if let phone = row.phone {
                let url = URL(string: "tel:\(phone)")
                if let url, UIApplication.shared.canOpenURL(url) {
                    Button(HealthWords.callNumber(phone)) { openURL(url) }
                        .buttonStyle(OutlineButton())
                } else {
                    Text(phone)
                        .voice(.strong)
                        .fixedSize(horizontal: false, vertical: true)
                        .accessibilityLabel("\(row.label), \(phone)")
                }
            }
        }
    }
}

/// The add/edit sheet for a health medicine.
struct MedicineEditSheet: View {
    let existing: FolderEntry?
    let sourceMail: FolderMail?
    let linkedLabel: String?
    let onLink: (() -> Void)?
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
        linkedLabel: String? = nil,
        onLink: (() -> Void)? = nil,
        onOpenPaper: ((FolderMail) -> Void)? = nil,
        onDelete: (() -> Void)? = nil,
        onSave: @escaping (_ name: String, _ strength: String, _ info: MedicineInfo) -> Void
    ) {
        self.existing = existing
        self.sourceMail = sourceMail
        self.linkedLabel = linkedLabel
        self.onLink = onLink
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
        SheetPage(title: existing == nil ? HealthWords.addMedicine : (existing!.value.isBlank ? HealthWords.medicinesTitle : existing!.value)) {
            if let sourceLine {
                VStack(alignment: .leading, spacing: 4) {
                    Text(sourceLine).voice(.small, Ink.soft)
                        .fixedSize(horizontal: false, vertical: true)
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
                    .fixedSize(horizontal: false, vertical: true)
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

            if existing != nil {
                VStack(alignment: .leading, spacing: 4) {
                    Text(linkedLabel ?? HealthWords.noConditionLinked).voice(.small, Ink.soft)
                        .fixedSize(horizontal: false, vertical: true)
                    if let onLink {
                        Button(HealthWords.linkIt) { dismiss(); onLink() }
                            .buttonStyle(WordButton(color: Ink.text))
                    }
                }
            }

            if let onDelete, existing != nil {
                Button(HealthWords.takeItOut) { dismiss(); onDelete() }
                    .buttonStyle(OutlineButton())
                    .padding(.top, 4)
            }

            Pair {
                Button(HealthWords.cancel) { dismiss() }.buttonStyle(OutlineButton())
                Button(existing == nil ? HealthWords.save : HealthWords.saveChanges) { saveAndClose() }.buttonStyle(MainButton()).disabled(!canSave)
            }
            .padding(.top, 4)
        }
    }

    private func field(_ title: String, _ hint: String, _ value: Binding<String>) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(title).voice(.smallStrong)
                .fixedSize(horizontal: false, vertical: true)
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

/// The practice part between Medicines and Diagnoses, hidden when no practice is kept.
struct HealthPracticePart: View {
    let folder: Folder
    let state: FolderState
    let open: Bool
    let onChangePage: () -> Void
    let onNotRight: (FolderEntry) -> Void
    let onRemind: (FolderEntry) -> Void

    @Environment(\.openURL) private var openURL
    @State private var pastOpen = false

    private var practice: FolderEntry? {
        folder.entries.first { $0.kind == .person && $0.label == "practice" && !$0.gone }
    }

    private func failDayText(_ ms: Int64) -> String {
        let f = DateFormatter(); f.locale = Locale(identifier: "en_US_POSIX"); f.dateFormat = "EEE d MMM"
        return f.string(from: Date(timeIntervalSince1970: Double(ms) / 1000))
    }

    private func timeText(_ ms: Int64) -> String {
        let f = DateFormatter(); f.locale = Locale(identifier: "en_US_POSIX"); f.dateFormat = "HH:mm"
        return f.string(from: Date(timeIntervalSince1970: Double(ms) / 1000))
    }

    var body: some View {
        if let practice {
            let info = HealthOrders.parsePractice(practice)
            let today = Day(.now, .current)
            let current = HealthPage.currentNotices(folder.entries, today: today)
            let past = HealthPage.pastNotices(folder.entries, today: today)
            Stencil(HealthWords.practicePart)
                .fixedSize(horizontal: false, vertical: true)
                .padding(.top, 24)
                .accessibilityAddTraits(.isHeader)
                .plainRow()
                .listRowSeparator(.hidden)
            VStack(alignment: .leading, spacing: 4) {
                Text(practice.value).voice(.strong)
                if info.fault == HealthPage.robots {
                    Text(HealthWords.robotsRefused).voice(.body, Ink.amberText)
                    if open { Button(HealthWords.changeThePage) { onChangePage() }.buttonStyle(OutlineButton()) }
                } else if !info.fault.isEmpty {
                    Text(HealthWords.pageFailLine(info.faultSince > 0 ? failDayText(info.faultSince) : ""))
                        .voice(.body, Ink.amberText)
                    if open { Button(HealthWords.changeThePage) { onChangePage() }.buttonStyle(WordButton(color: Ink.text)) }
                } else if info.checked > 0 {
                    Text(HealthWords.pageReadLine(timeText(info.checked))).voice(.small, Ink.soft)
                }
            }
            .padding(.vertical, 8)
            .padding(.trailing, 8)
            .plainRow()
            .listRowSeparator(.hidden)
            if info.fault != HealthPage.robots {
                ForEach(current) { e in
                    let n = HealthOrders.parseNotice(e)
                    let seen = dayMonth(n.seen)
                    VStack(alignment: .leading, spacing: 8) {
                        Text(HealthPage.noticeTitle(e)).voice(.strong).fixedSize(horizontal: false, vertical: true)
                        Text(HealthWords.noticeSeen(seen)).voice(.small, Ink.soft)
                        if open {
                            Wrap(gap: 10) {
                                if n.kind == "offer" {
                                    Button(HealthWords.remindMe) { onRemind(e) }.buttonStyle(OutlineButton())
                                }
                                Button(HealthWords.notRight) { onNotRight(e) }.buttonStyle(OutlineButton())
                                if !info.page.isEmpty {
                                    Button(HealthWords.openThePage) {
                                        if let u = URL(string: info.page) { openURL(u) }
                                    }.buttonStyle(OutlineButton())
                                }
                            }
                        }
                    }
                    .padding(.vertical, 8).padding(.trailing, 8)
                    .plainRow().listRowSeparator(.hidden)
                }
                if !past.isEmpty {
                    Button {
                        pastOpen.toggle()
                    } label: {
                        Text("\(HealthWords.past), \(past.count)").voice(.body).frame(maxWidth: .infinity, minHeight: 48, alignment: .leading).contentShape(.rect)
                    }
                    .buttonStyle(.plain)
                    .plainRow().listRowSeparator(.hidden)
                    if pastOpen {
                        ForEach(past) { e in
                            let n = HealthOrders.parseNotice(e)
                            let seen = dayMonth(n.seen)
                            VStack(alignment: .leading, spacing: 6) {
                                Text(HealthPage.noticeTitle(e)).voice(.strong)
                                Text(HealthWords.noticeSeen(seen)).voice(.small, Ink.soft)
                                if open {
                                    Wrap(gap: 10) {
                                        Button(HealthWords.notRight) { onNotRight(e) }.buttonStyle(OutlineButton())
                                        if !info.page.isEmpty {
                                            Button(HealthWords.openThePage) {
                                                if let u = URL(string: info.page) { openURL(u) }
                                            }.buttonStyle(OutlineButton())
                                        }
                                    }
                                }
                            }
                            .padding(.vertical, 6).padding(.trailing, 8)
                            .plainRow().listRowSeparator(.hidden)
                        }
                    }
                }
            }
        }
    }
}

private func dayMonth(_ iso: String) -> String {
    guard let d = Day(iso) else { return iso }
    let f = DateFormatter(); f.locale = Locale(identifier: "en_US_POSIX"); f.dateFormat = "d MMM"
    return f.string(from: Moment(d, 0).date(.current))
}
/// The sheet to add, find or edit the person's practice, its page and its phone number.
struct PracticeEditSheet: View {
    let existingName: String
    let existingPhone: String
    let existingInfo: PracticeInfo
    let canSearch: Bool
    let onFind: (String, String?) async throws -> [HealthCheck.PracticeHit]
    let onPreview: (HealthCheck.PracticeHit) async throws -> HealthPage.Preview
    let onUsePage: (String, String, PracticeInfo, HealthCheck.PracticeHit, HealthPage.Preview) async -> Void
    let onSave: (String, PracticeInfo) -> Void
    let seededHits: [HealthCheck.PracticeHit]

    @Environment(\.dismiss) private var dismiss
    @State private var name: String
    @State private var phone: String
    @State private var pageText: String
    @State private var info: PracticeInfo
    @State private var hits: [HealthCheck.PracticeHit]
    @State private var preview: HealthPage.Preview?
    @State private var anotherWay = false
    @State private var busy = false
    @State private var fault = ""

    init(
        existingName: String,
        existingPhone: String,
        existingInfo: PracticeInfo = PracticeInfo(),
        canSearch: Bool = true,
        seededHits: [HealthCheck.PracticeHit] = [],
        onFind: @escaping (String, String?) async throws -> [HealthCheck.PracticeHit],
        onPreview: @escaping (HealthCheck.PracticeHit) async throws -> HealthPage.Preview,
        onUsePage: @escaping (String, String, PracticeInfo, HealthCheck.PracticeHit, HealthPage.Preview) async -> Void,
        onSave: @escaping (String, PracticeInfo) -> Void
    ) {
        self.existingName = existingName
        self.existingPhone = existingPhone
        self.existingInfo = existingInfo
        self.canSearch = canSearch
        self.onFind = onFind
        self.onPreview = onPreview
        self.onUsePage = onUsePage
        self.onSave = onSave
        self.seededHits = seededHits
        _name = State(initialValue: existingName)
        _phone = State(initialValue: existingPhone.isEmpty ? existingInfo.phone : existingPhone)
        _pageText = State(initialValue: existingInfo.page)
        _info = State(initialValue: existingInfo)
        _hits = State(initialValue: seededHits)
    }

    private func runSearch() {
        guard !name.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty, !busy else { return }
        busy = true; fault = ""
        Task {
            do {
                let got = try await onFind(name.trimmingCharacters(in: .whitespacesAndNewlines), nil)
                await MainActor.run {
                    hits = got
                    if got.isEmpty { fault = HealthWords.noPractices }
                    busy = false
                }
            } catch {
                await MainActor.run { fault = (error as? LocalizedError)?.errorDescription ?? error.localizedDescription; busy = false }
            }
        }
    }

    private func pick(_ hit: HealthCheck.PracticeHit) {
        guard !busy else { return }
        busy = true; fault = ""
        Task {
            do {
                let got = try await onPreview(hit)
                await MainActor.run { preview = got; anotherWay = false; hits = []; busy = false }
            } catch {
                await MainActor.run { fault = (error as? LocalizedError)?.errorDescription ?? error.localizedDescription; busy = false }
            }
        }
    }

    private func confirmPage() {
        guard let pv = preview, !busy else { return }
        busy = true; fault = ""
        Task {
            let n = name.trimmingCharacters(in: .whitespacesAndNewlines), p = phone.trimmingCharacters(in: .whitespacesAndNewlines)
            await onUsePage(n, p, info, pv.hit, pv)
            await MainActor.run {
                info.page = pv.page; info.site = pv.hit.site; info.title = pv.title
                if info.minute == 0 { info.minute = HealthPage.minute(info) }
                preview = nil; busy = false
            }
        }
    }

    var body: some View {
        SheetPage(title: HealthWords.addYourPractice) {
            field(HealthWords.fieldPracticeName, "Praxis Beispiel", $name, label: HealthWords.fieldPracticeName)
            if canSearch {
                Button(HealthWords.findIt) { runSearch() }
                    .buttonStyle(OutlineButton())
                    .disabled(name.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty || busy)
            } else {
                field(HealthWords.itsPage, HealthWords.itsPageHint, $pageText, label: HealthWords.itsPage)
            }
            if !fault.isEmpty { Text(fault).voice(.body, Ink.amberText).fixedSize(horizontal: false, vertical: true) }
            if !hits.isEmpty {
                VStack(alignment: .leading, spacing: 0) {
                    ForEach(Array(hits.enumerated()), id: \.offset) { i, h in
                        if i > 0 { Rule() }
                        HStack(alignment: .center, spacing: 8) {
                            VStack(alignment: .leading, spacing: 2) {
                                Text(h.name).voice(.strong).fixedSize(horizontal: false, vertical: true)
                                if !h.address.isEmpty { Text(h.address).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true) }
                            }
                            Spacer(minLength: 0)
                            Button(HealthWords.thisOne) { pick(h) }
                                .buttonStyle(WordButton(color: Ink.text))
                                .accessibilityLabel("\(HealthWords.thisOne) \(h.name)")
                        }
                        .padding(14)
                    }
                }
                .card(Ink.edge)
                Button(HealthWords.noneOfThese) { hits = [] }.buttonStyle(OutlineButton())
            }
            if let pv = preview {
                VStack(alignment: .leading, spacing: 8) {
                    Stencil(HealthWords.wouldReadPage)
                    Text(pv.title).voice(.strong).fixedSize(horizontal: false, vertical: true)
                    Text(pv.page).voice(.monoSmall, Ink.soft).fixedSize(horizontal: false, vertical: true)
                    if !pv.wayQuote.isEmpty || !pv.ways.isEmpty {
                        Stencil(HealthWords.practicePageHow)
                        if !pv.wayQuote.isEmpty { Text(pv.wayQuote).voice(.body).fixedSize(horizontal: false, vertical: true) }
                        if !pv.ways.isEmpty { Text(pv.ways.map(HealthWords.wayLabel).joined(separator: ", ")).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true) }
                        Button(HealthWords.anotherWay) { anotherWay.toggle() }
                            .buttonStyle(WordButton(color: Ink.text))
                        if anotherWay {
                            let codes = ["phone", "form", "app"] + ((!pv.mail.isEmpty || pv.ways.contains("mail")) ? ["mail"] : []) + ["in_person"]
                            VStack(alignment: .leading, spacing: 8) {
                                ForEach(codes, id: \.self) { code in
                                    Button(HealthWords.wayLabel(code)) {
                                        preview?.ways = [code]
                                        anotherWay = false
                                    }
                                    .buttonStyle(OutlineButton())
                                }
                            }
                        }
                    }
                    Pair {
                        Button(HealthWords.notThisPage) { preview = nil; anotherWay = false }.buttonStyle(OutlineButton())
                        Button(HealthWords.useThisPage) { confirmPage() }.buttonStyle(MainButton())
                    }
                }
                .padding(14).frame(maxWidth: .infinity, alignment: .leading).card(Ink.edge)
            } else if !info.page.isEmpty {
                VStack(alignment: .leading, spacing: 6) {
                    Stencil(HealthWords.wouldReadPage)
                    Text(info.title.isEmpty ? info.page : info.title).voice(.strong).fixedSize(horizontal: false, vertical: true)
                    Text(info.page).voice(.monoSmall, Ink.soft).fixedSize(horizontal: false, vertical: true)
                    if !info.wayQuote.isEmpty || !info.ways.isEmpty {
                        Stencil(HealthWords.practicePageHow)
                        if !info.wayQuote.isEmpty { Text(info.wayQuote).voice(.body).fixedSize(horizontal: false, vertical: true) }
                        if !info.ways.isEmpty { Text(info.ways.map(HealthWords.wayLabel).joined(separator: ", ")).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true) }
                        Button(HealthWords.anotherWay) { anotherWay.toggle() }
                            .buttonStyle(WordButton(color: Ink.text))
                        if anotherWay {
                            let codes = ["phone", "form", "app"] + ((!info.mail.isEmpty || info.ways.contains("mail")) ? ["mail"] : []) + ["in_person"]
                            VStack(alignment: .leading, spacing: 8) {
                                ForEach(codes, id: \.self) { code in
                                    Button(HealthWords.wayLabel(code)) {
                                        info.ways = [code]
                                        anotherWay = false
                                    }
                                    .buttonStyle(OutlineButton())
                                }
                            }
                        }
                    }
                }
                .padding(14).frame(maxWidth: .infinity, alignment: .leading).card(Ink.edge)
            }
            field(HealthWords.fieldPracticePhone, "0221 5550100", $phone, label: HealthWords.fieldPracticePhone, phone: true)
            if info.phoneFromPage { Text(HealthWords.fromItsWebPage).voice(.small, Ink.soft) }
            Pair {
                Button(HealthWords.cancel) { dismiss() }.buttonStyle(OutlineButton())
                Button(HealthWords.save) {
                    var next = info
                    next.phone = phone.trimmingCharacters(in: .whitespacesAndNewlines)
                    if !canSearch {
                        let raw = pageText.trimmingCharacters(in: .whitespacesAndNewlines)
                        let p = raw.isEmpty ? "" : (raw.hasPrefix("http://") || raw.hasPrefix("https://") ? raw : "https://\(raw)")
                        if p != info.page { next.site = ""; next.title = "" }
                        next.page = p
                    }
                    onSave(name.trimmingCharacters(in: .whitespacesAndNewlines), next)
                    dismiss()
                }
                .buttonStyle(MainButton())
                .disabled(name.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
            }
            .padding(.top, 4)
        }
        .onChange(of: existingInfo) { _, new in
            info = new
            if phone.isEmpty { phone = new.phone }
            if !new.page.isEmpty { pageText = new.page }
        }
    }

    private func field(_ title: String, _ hint: String, _ text: Binding<String>, label: String, phone: Bool = false) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(title).voice(.smallStrong).fixedSize(horizontal: false, vertical: true)
            TextField(title, text: text, prompt: Text(hint).foregroundStyle(Ink.faint))
                .voice(.body)
                .keyboardType(phone ? .phonePad : .default)
                .padding(.horizontal, 12)
                .padding(.vertical, 10)
                .frame(minHeight: 48)
                .card(Ink.edge)
                .accessibilityLabel(label)
        }
    }
}

/// The Order now sheet: drafted words to say/copy, the quarterly card line in Germany, and Copy, Call and I ordered in a sticky footer.
struct OrderNowSheet: View {
    let entry: FolderEntry
    let practicePhone: String
    let region: String
    let orderedThisQuarter: Bool
    let onOrdered: () -> Void

    @Environment(\.dismiss) private var dismiss
    @Environment(\.openURL) private var openURL
    @State private var copied = false
    @State private var more = false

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
        let words = orderWords.lines.joined(separator: "\n\n")
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 12) {
                    if more {
                        Text(words)
                            .voice(.lead)
                            .textSelection(.enabled)
                            .fixedSize(horizontal: false, vertical: true)
                            .padding(16)
                            .frame(maxWidth: .infinity, alignment: .leading)
                            .card(Ink.edge)
                    } else {
                        Text(words)
                            .voice(.lead)
                            .textSelection(.enabled)
                            .lineLimit(3)
                            .fixedSize(horizontal: false, vertical: true)
                            .padding(16)
                            .frame(maxWidth: .infinity, alignment: .leading)
                            .card(Ink.edge)
                    }
                    if !more {
                        Button(HealthWords.more) { more = true }
                            .buttonStyle(WordButton(color: Ink.text))
                    } else {
                        Button(HealthWords.less) { more = false }
                            .buttonStyle(WordButton(color: Ink.text))
                    }
                    if let card = orderWords.card {
                        Text(card)
                            .voice(.body, Ink.soft)
                            .fixedSize(horizontal: false, vertical: true)
                    }
                }
                .padding(20).frame(maxWidth: .infinity, alignment: .leading)
            }
            .scrollDismissesKeyboard(.interactively).grounded()
            .navigationTitle(HealthWords.orderTitle(entry.value)).toolbarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .cancellationAction) { Button("Close", systemImage: "xmark") { dismiss() }.tint(Ink.text) } }
            .safeAreaInset(edge: .bottom, spacing: 0) {
                VStack(spacing: 8) {
                    HStack(spacing: 8) {
                        Button(copied ? HealthWords.copied : HealthWords.copy) {
                            UIPasteboard.general.string = joined
                            copied = true
                            AccessibilityNotification.Announcement(HealthWords.copied).post()
                        }
                        .buttonStyle(OutlineButton())
                        if canDial, let telURL {
                            Button(HealthWords.callThePractice) { openURL(telURL) }
                                .buttonStyle(OutlineButton())
                        }
                    }
                    Button(HealthWords.iOrdered) {
                        onOrdered()
                        dismiss()
                    }
                    .buttonStyle(MainButton())
                }
                .padding(.horizontal, 16).padding(.vertical, 12)
                .background(Ink.ground).overlay(alignment: .top) { Rule() }
            }
        }
        .task(id: copied) {
            if copied, (try? await Task.sleep(for: .seconds(2))) != nil { copied = false }
        }
    }
}
