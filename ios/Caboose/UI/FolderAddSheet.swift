import PhotosUI
import SwiftUI
import UniformTypeIdentifiers

enum FolderAddChoice: Hashable { case menu, mail, photo, event, place, expense, note
    /// What to put on a day of a trip.
    case day, stop
}

/// The one Add sheet of a folder: a list of all that can go in, and the forms behind it. With another `initialChoice` than the list it
/// opens at that form, such as from the expenses or a day of a trip. Typed forms work offline and with no model.
struct FolderAddSheet: View {
    let folder: Folder
    var initialChoice: FolderAddChoice = .menu
    var dayPrefill: Day? = nil
    var timePrefill = "", titlePrefill = ""
    var bookingForm = false
    var bookingType = Leg.train
    /// What the list offers, see `FolderAdd.rows`.
    var rows: [[FolderAdd]] = []
    /// True for a row that goes on with a sheet or a page of its own. This one closes then.
    var way: (FolderAdd) -> Bool = { _ in false }
    let onAdded: (String, Int?) -> Void
    @Environment(AppModel.self) private var app
    @Environment(\.dismiss) private var dismiss

    @State private var step: FolderAddChoice
    @ScaledMetric(relativeTo: .title3) private var icons: CGFloat = 30
    @State private var fault = ""
    @State private var busy = false
    /// Something typed went in. **Save** can still be tapped while the sheet goes down.
    @State private var saved = false

    // Paper / camera / file pickers
    @State private var camera = false
    @State private var cameraOff = false
    @State private var photos = false
    @State private var files = false
    @State private var picked: [PhotosPickerItem] = []

    // Mail search
    @State private var mailQuery = ""
    @State private var searching = false
    @State private var searchResults: [(Mailbox, Mail)]?

    // Event form
    @State private var evTitle = ""
    @State private var evDay: Date
    @State private var evHasTime = false
    @State private var evTime = Date.now
    @State private var evAddress = ""

    // Place form
    @State private var placeName = ""
    @State private var placeAddress = ""

    // Expense form
    @State private var expMerchant = ""
    @State private var expAmount = ""
    @State private var expCurrency = "EUR"
    @State private var expDay: Date
    @State private var expPaidWith = ""

    // Note form
    @State private var noteWords = ""

    init(folder: Folder, initialChoice: FolderAddChoice = .menu, dayPrefill: Day? = nil, expenseDay: Day? = nil, timePrefill: String = "", titlePrefill: String = "", bookingForm: Bool = false, bookingType: String = Leg.train, rows: [[FolderAdd]] = [], way: @escaping (FolderAdd) -> Bool = { _ in false }, onAdded: @escaping (String, Int?) -> Void) {
        self.folder = folder
        self.initialChoice = initialChoice
        self.dayPrefill = dayPrefill
        self.timePrefill = timePrefill
        self.titlePrefill = titlePrefill
        self.bookingForm = bookingForm
        self.bookingType = bookingType
        self.rows = rows; self.way = way
        self.onAdded = onAdded
        _step = State(initialValue: initialChoice)
        func noon(_ d: Day?) -> Date { d.flatMap { Self.gregorian.date(from: DateComponents(year: $0.year, month: $0.month, day: $0.day, hour: 12)) } ?? .now }
        _evDay = State(initialValue: noon(dayPrefill))
        _expDay = State(initialValue: noon(dayPrefill ?? expenseDay))
        _evTitle = State(initialValue: titlePrefill)
        let parts = timePrefill.split(separator: ":").compactMap { Int($0) }
        _evHasTime = State(initialValue: parts.count == 2)
        if parts.count == 2 { _evTime = State(initialValue: Self.gregorian.date(from: DateComponents(year: 2000, month: 1, day: 1, hour: parts[0], minute: parts[1])) ?? .now) }
    }

    private static let gregorian = Calendar(identifier: .gregorian)

    var body: some View {
        SheetPage(title: titleText, showClose: hasMenu) {
            if !fault.isEmpty { NoteCard(color: Ink.amber, title: fault) }
            if cameraOff { OpenSettings() }
            switch step {
            case .menu: menuBody
            case .mail: mailBody
            case .photo: photoBody
            case .event: eventBody
            case .place: placeBody
            case .expense: expenseBody
            case .note: noteBody
            case .day: dayBody
            case .stop: stopBody
            }
            if step != .menu, step != .day, !busy {
                Button(hasMenu ? "Back" : "Cancel") {
                    fault = ""
                    if hasMenu { step = initialChoice } else { dismiss() }
                }
                .buttonStyle(OutlineButton())
            }
        }
        .id(step)
        .modifier(PageCamera(open: $camera, take: shot, failed: { fault = "The camera did not work. Try again." }, refused: $cameraOff))
        .photosPicker(isPresented: $photos, selection: $picked, maxSelectionCount: FolderPapers.perMail, selectionBehavior: .ordered, matching: .images)
        .fileImporter(isPresented: $files, allowedContentTypes: [.pdf, .image] + [UTType(filenameExtension: "pkpass")].compactMap(\.self), onCompletion: openedFile)
        .onChange(of: picked) { tookPhotos() }
        .onChange(of: cameraOff) { if cameraOff { fault = "Caboose may not use the camera. You can allow it in Settings." } }
    }

    /// It began with a choice, so its forms lead back to that.
    private var hasMenu: Bool { initialChoice == .menu || initialChoice == .day }
    private var tripDay: Day { dayPrefill ?? Day(.now, .current) }
    private var titleText: String {
        switch step {
        case .menu: "Add to \(folder.shown)"
        case .mail: "Add a mail"
        case .photo: "Add a photo or file"
        case .event: bookingForm ? "Add the booking" : "Add an event"
        case .place: "Add a place"
        case .expense: "Add an expense"
        case .note: "Add a note"
        case .day: "Add to \(FolderTrip.on(tripDay))"
        case .stop: "A place to go"
        }
    }

    @ViewBuilder private var menuBody: some View {
        if busy {
            HStack(spacing: 8) { Lamp(color: Ink.amber, pulse: true); Text("Putting the paper in").voice(.small, Ink.soft) }.accessibilityElement(children: .combine)
        } else {
            ForEach(rows.map { $0.filter { $0 != .camera || PageCamera.there } }, id: \.self) { group in
                VStack(alignment: .leading, spacing: 0) {
                    ForEach(group) { r in
                        if r != group.first { Rule() }
                        row(r)
                    }
                }
                .padding(.horizontal, 14).card()
                if group.contains(.file) { Text(PaperWords.add(app.readsPictures)).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true) }
            }
        }
    }
    private func row(_ r: FolderAdd) -> some View {
        Button { choose(r) } label: {
            HStack(spacing: 14) {
                Image(systemName: icon(r)).font(.title3).foregroundStyle(Ink.text).frame(width: icons).accessibilityHidden(true)
                VStack(alignment: .leading, spacing: 2) { Text(r.label).voice(.strong); Text(r.note).voice(.small, Ink.soft) }
                    .fixedSize(horizontal: false, vertical: true)
            }
            .padding(.vertical, 6).frame(maxWidth: .infinity, minHeight: 54, alignment: .leading).contentShape(.rect)
        }
        .buttonStyle(.plain).accessibilityIdentifier("add-\(r.rawValue)")
    }
    private func choose(_ r: FolderAdd) {
        fault = ""
        if way(r) { dismiss(); return }
        switch r {
        case .mail: step = .mail
        case .camera: cameraOff = false; camera = true
        case .photos: photos = true
        case .file: files = true
        case .event: step = .event
        case .place: step = .place
        case .expense: step = .expense
        case .note: step = .note
        default: break
        }
    }
    private func icon(_ r: FolderAdd) -> String {
        switch r {
        case .mail: "envelope"
        case .camera: "camera"
        case .photos: "photo"
        case .file: "paperclip"
        case .files: "doc.on.doc"
        case .statement: "doc.text.magnifyingglass"
        case .medicine: "pills"
        case .doctor: "cross.case"
        case .person: "person"
        case .receipt: "doc.text"
        case .watch: "tag"
        case .idea: "gift"
        case .event: "calendar"
        case .place: "mappin.and.ellipse"
        case .expense: "eurosign.circle"
        case .note: "pencil"
        }
    }

    private func option(_ label: String, _ detail: String, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            VStack(alignment: .leading, spacing: 2) {
                Text(label).voice(.strong)
                Text(detail).voice(.small, Ink.soft)
            }
            .frame(maxWidth: .infinity, minHeight: 54, alignment: .leading).contentShape(.rect)
        }
        .buttonStyle(.plain)
    }

    @ViewBuilder private var mailBody: some View {
        TextField("Sender, subject or booking number", text: $mailQuery)
            .voice(.body).padding(.horizontal, 12).padding(.vertical, 10).frame(minHeight: 48).card(Ink.edge)
        Button("Search") { runMailSearch() }.buttonStyle(MainButton()).disabled(mailQuery.isBlank || searching || busy)
        if searching { Text("Searching your mail").voice(.small, Ink.soft) }
        if let results = searchResults {
            if results.isEmpty {
                Text("No mail matched \"\(mailQuery.trimmingCharacters(in: .whitespacesAndNewlines))\".")
                    .voice(.body, Ink.soft)
            } else {
                VStack(alignment: .leading, spacing: 0) {
                    ForEach(Array(results.enumerated()), id: \.offset) { idx, pair in
                        if idx > 0 { Rule() }
                        let (_, m) = pair
                        HStack(spacing: 8) {
                            VStack(alignment: .leading, spacing: 2) {
                                Text(m.subject.isBlank ? "No subject" : MailText.header(m.subject)).voice(.strong)
                                Text(m.name.isBlank ? m.from : m.name).voice(.small, Ink.soft)
                            }
                            .frame(maxWidth: .infinity, alignment: .leading)
                            Button("Add") { addSelectedMail(pair.0, m) }.buttonStyle(WordButton(color: Ink.redText)).disabled(busy)
                        }
                        .padding(.vertical, 8)
                    }
                }
                .padding(.horizontal, 14).card()
            }
        }
    }

    @ViewBuilder private var photoBody: some View {
        Text(PaperWords.add(app.readsPictures)).voice(.small, Ink.soft)
        if busy {
            HStack(spacing: 8) { Lamp(color: Ink.amber, pulse: true); Text("Putting the paper in").voice(.small, Ink.soft) }
        } else {
            VStack(alignment: .leading, spacing: 0) {
                if PageCamera.there {
                    option("Camera", "One page after the other") { cameraOff = false; camera = true }
                    Rule()
                }
                option("Photos", "Pages that you photographed before") { photos = true }
                Rule()
                option("File", "A PDF, a picture or a pass, up to \(FolderPapers.mostMB) MB") { files = true }
            }
            .padding(.horizontal, 14).card()
        }
    }

    @ViewBuilder private var eventBody: some View {
        field("Title", bookingForm ? (titlePrefill.isEmpty ? "Train" : titlePrefill) : "Dinner, talk, museum", $evTitle)
        DatePicker("Day", selection: $evDay, displayedComponents: .date).datePickerStyle(.row).tint(Ink.redText).frame(minHeight: 48)
        Toggle("Add time", isOn: $evHasTime).tint(Ink.button).frame(minHeight: 48)
        if evHasTime {
            DatePicker("Time", selection: $evTime, displayedComponents: .hourAndMinute).datePickerStyle(.row).tint(Ink.redText).frame(minHeight: 48)
        }
        field("Place or address (optional)", "Rua da Rosa 99, Lisbon", $evAddress)
        Button("Save") { saveEvent() }.buttonStyle(MainButton()).disabled(evTitle.isBlank || saved)
    }

    @ViewBuilder private var placeBody: some View {
        field("Name", "Venue, hotel or office", $placeName)
        field("Address", "Street, number, city", $placeAddress)
        Button("Save") { savePlace() }.buttonStyle(MainButton()).disabled(placeAddress.isBlank || saved)
    }

    private var dayBody: some View {
        VStack(alignment: .leading, spacing: 0) {
            option("A place to go", "Planned, with no notice. The time can be open.") { step = .stop }.padding(.vertical, 6)
            Rule()
            option("A booking or an appointment", "It is fixed, so a notice comes before it.") { step = .event }.padding(.vertical, 6)
        }
        .padding(.horizontal, 14).card()
    }

    /// A place to go to on a day of the trip. It rings for nothing, so its time is only "about".
    @ViewBuilder private var stopBody: some View {
        Text("Planned for \(FolderTrip.on(tripDay)), with no notice.").voice(.body).fixedSize(horizontal: false, vertical: true)
        StopForm(day: tripDay) { name, address, _, about in saveStop(name, address, about) }.disabled(saved)
    }

    @ViewBuilder private var expenseBody: some View {
        Pair {
            if PageCamera.there { Button("Take receipt photo") { cameraOff = false; camera = true }.buttonStyle(OutlineButton()) }
            Button("Pick photo") { photos = true }.buttonStyle(OutlineButton())
        }
        Rule()
        field("Merchant", "Taxi, cafe or hotel", $expMerchant)
        field("Amount", "18.50", $expAmount).keyboardType(.decimalPad)
        VStack(alignment: .leading, spacing: 4) {
            Text("Currency").voice(.smallStrong)
            Wrap {
                ForEach(["EUR", "USD", "CHF", "GBP"], id: \.self) { c in
                    Chip(text: c, on: expCurrency == c, tall: true) { expCurrency = c }
                }
            }
        }
        DatePicker("Day", selection: $expDay, displayedComponents: .date).datePickerStyle(.row).tint(Ink.redText).frame(minHeight: 48)
        field("Paid with (optional)", "Card ending 4417", $expPaidWith)
        Button("Save") { saveExpense() }.buttonStyle(MainButton()).disabled(FolderCheck.amount(expAmount) == nil || expMerchant.isBlank || saved)
    }

    @ViewBuilder private var noteBody: some View {
        field("Note", "What happened or what to remember", $noteWords)
        Button("Save") { saveNote() }.buttonStyle(MainButton()).disabled(noteWords.isBlank || saved)
    }

    private func field(_ name: String, _ hint: String, _ binding: Binding<String>) -> some View { HintField(name: name, hint: hint, text: binding) }

    // MARK: Actions

    private func runMailSearch() {
        let q = mailQuery.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !q.isEmpty else { return }
        searching = true; fault = ""
        Task {
            defer { searching = false }
            do {
                let criteria = try ImapSearch.build(text: q)
                let (found, _) = try await app.mail.desk.look([criteria], 15)
                searchResults = found.sorted { ($0.1.date ?? .distantPast) > ($1.1.date ?? .distantPast) }
            } catch { fault = app.folders.told(error) }
        }
    }

    private func addSelectedMail(_ box: Mailbox, _ mail: Mail) {
        busy = true; fault = ""
        Task {
            defer { busy = false }
            do {
                let res = try await app.folders.work.addMail(folder, box, mail)
                app.folders.word(folder) { _ in }
                let msg = switch res.status {
                case .already: "Mail is already in this folder"
                case .added: res.threadMails.isEmpty ? "Added 1 mail" : "Added 1 mail and \(res.threadMails.count) earlier in the thread"
                case .movedFromWaits: "Moved mail into folder"
                }
                dismiss()
                onAdded(msg, nil)
            } catch { fault = app.folders.told(error) }
        }
    }

    private func put(_ e: FolderEntry, _ said: String) {
        guard !saved else { return }
        saved = true
        let added = app.folders.word(folder) { $0.addTyped(folder, e) }
        dismiss()
        onAdded(said, added.id)
    }

    private func saveEvent() {
        let dayIso = Day(evDay, .current).iso
        let val: String
        if evHasTime {
            let comps = Self.gregorian.dateComponents([.hour, .minute], from: evTime)
            val = dayIso + String(format: "T%02d:%02d", comps.hour ?? 0, comps.minute ?? 0)
        } else { val = dayIso }
        let cleanTitle = MailText.line(evTitle)
        var e = FolderEntry(kind: .plan, words: cleanTitle, value: val, quote: "", mail: 0, at: .now)
        e.plan = Leg(type: bookingForm ? bookingType : Leg.other, name: cleanTitle, from: TripSpot(address: MailText.line(evAddress))).text
        put(e, bookingForm ? "Added booking" : "Added event")
    }

    private func savePlace() {
        let e = FolderEntry(kind: .number, label: "address", words: placeName.isBlank ? "Address" : MailText.line(placeName), value: MailText.line(placeAddress), quote: "", mail: 0, at: .now)
        put(e, "Added place")
    }

    private func saveStop(_ name: String, _ address: String, _ about: String) {
        let e = TripStops.entry(MailText.line(name), MailText.line(address), tripDay, about: about, at: .now)
        put(e, "Planned for \(FolderTrip.on(tripDay))")
    }

    private func saveExpense() {
        guard let amt = FolderCheck.amount(expAmount) else { return }
        let val = FolderExpenses.shownAmount(amt, expCurrency)
        let dayIso = Day(expDay, .current).iso
        let merchant = MailText.line(expMerchant)
        var e = FolderEntry(kind: .money, label: "paid", words: merchant, value: val, quote: "", mail: 0, at: .now)
        e.plan = FolderExpenses.encodeInfo(ExpenseInfo(day: dayIso, merchant: merchant, paidWith: MailText.line(expPaidWith)))
        put(e, "Added expense")
    }

    private func saveNote() {
        let e = FolderEntry(kind: .event, words: MailText.line(noteWords), quote: "", mail: 0, at: .now)
        put(e, "Added note")
    }

    private func shot(_ pages: Int, _ page: @escaping (Int) -> UIImage) {
        let l = (0..<pages).compactMap { page($0).jpegData(compressionQuality: 0.9) }
        putPaper(.camera, l)
    }

    private func tookPhotos() {
        let l = picked
        guard !l.isEmpty else { return }
        picked = []
        Task {
            var all: [Data] = []
            for p in l { if let d = try? await p.loadTransferable(type: Data.self) { all.append(d) } }
            putPaper(all.count > 1 ? .camera : .shared, all)
        }
    }

    private func openedFile(_ r: Result<URL, any Error>) {
        guard case .success(let u) = r else { return }
        let leave = u.startAccessingSecurityScopedResource()
        defer { if leave { u.stopAccessingSecurityScopedResource() } }
        let size = (try? u.resourceValues(forKeys: [.fileSizeKey]).fileSize) ?? 0
        guard size <= FolderPapers.most else { fault = "This file is larger than \(FolderPapers.mostMB) MB, so it cannot be kept here."; return }
        guard let d = try? Data(contentsOf: u) else { fault = "This file could not be opened."; return }
        putPaper(.shared, [d], name: u.lastPathComponent)
    }

    private func putPaper(_ how: FolderPaper, _ data: [Data], name: String = "") {
        guard !data.isEmpty else { return }
        busy = true; fault = ""
        Task {
            fault = await app.folders.paper(folder, how, data, name: name) ?? ""
            busy = false
            if fault.isEmpty { dismiss(); onAdded("Added paper", nil) }
        }
    }
}

/// A field with its name above it, as the Add forms have it.
struct HintField: View {
    let name: String, hint: String
    @Binding var text: String
    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(name).voice(.smallStrong)
            TextField(name, text: $text, prompt: Text(hint).foregroundStyle(Ink.faint), axis: .vertical)
                .voice(.body).lineLimit(1...4).padding(.horizontal, 12).padding(.vertical, 10).frame(minHeight: 48).card(Ink.edge).accessibilityLabel(name)
        }
    }
}
