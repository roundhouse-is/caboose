import SwiftUI

/// The reading of a picture for **Add a medicine**, then every medicine found in it to check before **Save**. What is found waits in Check
/// these when the sheet is closed before.
struct MedicineReviewSheet: View {
    let folder: Folder
    let onType: () -> Void
    let onSave: (_ keep: [(FolderEntry, MedicineInfo)], _ leave: [FolderEntry]) -> Void

    @Environment(AppModel.self) private var app
    @Environment(\.dismiss) private var dismiss
    @State private var drafts: [Draft] = []
    @State private var loaded = 0

    struct Draft: Identifiable {
        let entry: FolderEntry
        var id: Int { entry.id }
        let unsure: [String: String]
        var name: String, strength: String, perDay: String, pack: String, prescriber: String
        var asNeeded: Bool
        var began: Date
        var written: Date?
        var out = false
    }

    private static let calendar = Calendar(identifier: .gregorian)
    private static func date(_ iso: String) -> Date? {
        Day(iso).flatMap { calendar.date(from: DateComponents(year: $0.year, month: $0.month, day: $0.day, hour: 12)) }
    }

    private var read: FolderDesk.MedRead { app.folders.medRead[folder.id] ?? FolderDesk.MedRead() }
    private var kept: [Draft] { drafts.filter { !$0.out } }

    var body: some View {
        SheetPage(title: read.reading ? HealthWords.medReading : (drafts.isEmpty ? HealthWords.addMedicine : HealthWords.medReview)) {
            if read.reading {
                HStack(alignment: .firstTextBaseline, spacing: 8) { Lamp(color: Ink.amber, pulse: true); Text(HealthWords.medReading).voice(.body) }
                    .accessibilityElement(children: .combine)
                Text(HealthWords.medReadingNote).voice(.body, Ink.soft).fixedSize(horizontal: false, vertical: true)
            } else if !read.fault.isEmpty || drafts.isEmpty {
                Text(read.fault.isEmpty ? HealthWords.medNoneFound : read.fault).voice(.body).fixedSize(horizontal: false, vertical: true)
                Pair {
                    Button(HealthWords.close) { dismiss() }.buttonStyle(OutlineButton())
                    Button(HealthWords.medType) { dismiss(); onType() }.buttonStyle(MainButton())
                }
            } else {
                Text(HealthWords.medReviewNote).voice(.body, Ink.soft).fixedSize(horizontal: false, vertical: true)
                ForEach($drafts) { $d in if !d.out { card($d) } }
                Pair {
                    Button(HealthWords.cancel) { dismiss() }.buttonStyle(OutlineButton())
                    Button(HealthWords.saveMedicines(kept.count)) { save() }.buttonStyle(MainButton())
                        .disabled(kept.isEmpty || kept.contains { $0.name.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty })
                }
                .padding(.top, 4)
            }
        }
        .onAppear(perform: load)
        .onChange(of: read) { load() }
    }

    /// The medicines found in the paper, once it is read.
    private func load() {
        guard read.paper != 0, loaded != read.paper else { return }
        loaded = read.paper
        let today = Self.calendar.date(from: DateComponents(year: Day(.now, .current).year, month: Day(.now, .current).month, day: Day(.now, .current).day, hour: 12)) ?? .now
        drafts = folder.entries.filter { $0.kind == .medicine && $0.mail == read.paper && $0.doubt == .awaits && !$0.confirmed && !$0.gone }
            .sorted { $0.id < $1.id }
            .map { e in
                let info = HealthOrders.parseInfo(e)
                return Draft(entry: e, unsure: info.unsure, name: e.value, strength: e.words, perDay: info.perDay.map(HealthPhoto.shown) ?? "",
                             pack: info.pack.map(String.init) ?? "", prescriber: info.prescriber, asNeeded: info.asNeeded,
                             began: Self.date(info.began) ?? today, written: Self.date(info.written))
            }
    }

    private func card(_ d: Binding<Draft>) -> some View {
        VStack(alignment: .leading, spacing: 12) {
            field(HealthWords.fieldName, "Ramipril", d.name)
            field(HealthWords.fieldStrength, HealthWords.hintStrength, d.strength)
            unsure(d.wrappedValue, HealthPhoto.strength)
            if !d.wrappedValue.asNeeded {
                field(HealthWords.fieldPerDay, HealthWords.hintPerDay, d.perDay).keyboardType(.decimalPad)
                unsure(d.wrappedValue, HealthPhoto.perDay)
            }
            Toggle(isOn: d.asNeeded) { Text(HealthWords.fieldAsNeeded).voice(.body).fixedSize(horizontal: false, vertical: true) }
                .tint(Ink.green).frame(minHeight: 48)
            if !d.wrappedValue.asNeeded {
                field(HealthWords.fieldPack, HealthWords.hintPack, d.pack).keyboardType(.numberPad)
                unsure(d.wrappedValue, HealthPhoto.pack)
                DatePicker(HealthWords.fieldBegan, selection: d.began, displayedComponents: .date).datePickerStyle(.row).tint(Ink.redText).frame(minHeight: 48)
            }
            if !HealthOrders.parseInfo(d.wrappedValue.entry).prescriber.isEmpty {
                field(HealthWords.medPrescriber, HealthWords.medPrescriber, d.prescriber)
            }
            if let w = d.wrappedValue.written {
                DatePicker(HealthWords.medWritten, selection: Binding { w } set: { d.wrappedValue.written = $0 }, displayedComponents: .date).datePickerStyle(.row)
                    .tint(Ink.redText).frame(minHeight: 48)
            }
            if drafts.count > 1 {
                Button(HealthWords.medLeaveOut) { d.wrappedValue.out = true }.buttonStyle(WordButton(color: Ink.text))
            }
        }
        .padding(14)
        .card(Ink.edge)
    }

    @ViewBuilder private func unsure(_ d: Draft, _ field: String) -> some View {
        if let read = d.unsure[field] {
            Text(HealthWords.medCheck(read)).voice(.small, Ink.amberText).fixedSize(horizontal: false, vertical: true)
        }
    }

    private func field(_ title: String, _ hint: String, _ value: Binding<String>) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(title).voice(.smallStrong).fixedSize(horizontal: false, vertical: true)
            TextField(title, text: value, prompt: Text(hint).foregroundStyle(Ink.faint))
                .voice(.body)
                .padding(.horizontal, 12)
                .padding(.vertical, 10)
                .frame(minHeight: 48)
                .card(Ink.edge)
                .accessibilityLabel(title)
        }
    }

    private func save() {
        let keep = kept.map { d -> (FolderEntry, MedicineInfo) in
            var e = d.entry
            e.value = d.name.trimmingCharacters(in: .whitespacesAndNewlines)
            e.words = d.strength.trimmingCharacters(in: .whitespacesAndNewlines)
            var info = HealthOrders.parseInfo(d.entry)
            info.asNeeded = d.asNeeded
            info.perDay = d.asNeeded ? nil : Double(d.perDay.trimmingCharacters(in: .whitespacesAndNewlines).replacingOccurrences(of: ",", with: ".")).flatMap { $0 > 0 ? $0 : nil }
            info.pack = d.asNeeded ? nil : Int(d.pack.trimmingCharacters(in: .whitespacesAndNewlines)).flatMap { $0 > 0 ? $0 : nil }
            info.began = Day(d.began, .current).iso
            info.prescriber = d.prescriber.trimmingCharacters(in: .whitespacesAndNewlines)
            info.written = d.written.map { Day($0, .current).iso } ?? ""
            info.unsure = [:]
            return (e, info)
        }
        onSave(keep, drafts.filter(\.out).map(\.entry))
        dismiss()
    }
}
