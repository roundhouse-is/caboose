import PhotosUI
import SwiftUI
import UniformTypeIdentifiers

enum FolderAddChoice: Hashable { case bill, menu, mail, photo, event, place, expense, note }

/// Unified Add sheet on the folder page: mail (when a mailbox is configured), photo/file, event/appointment,
/// place, expense (typed or receipt photo), and note. Typed forms work offline with no model.
struct FolderAddSheet: View {
    let folder: Folder
    var initialChoice: FolderAddChoice = .menu
    var dayPrefill: Day? = nil
    var timePrefill = "", titlePrefill = ""
    var bookingForm = false
    var bookingType = Leg.train
    var onCheckStatement: (() -> Void)? = nil
    /// Opens the search for a mail of Your bills that was missed.
    var onFindMail: (() -> Void)? = nil
    let onAdded: (String, Int?) -> Void
    @Environment(AppModel.self) private var app
    @Environment(\.dismiss) private var dismiss

    @State private var step: FolderAddChoice
    @State private var fault = ""
    @State private var busy = false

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

    init(folder: Folder, initialChoice: FolderAddChoice = .menu, dayPrefill: Day? = nil, expenseDay: Day? = nil, timePrefill: String = "", titlePrefill: String = "", bookingForm: Bool = false, bookingType: String = Leg.train, onCheckStatement: (() -> Void)? = nil, onFindMail: (() -> Void)? = nil, onAdded: @escaping (String, Int?) -> Void) {
        self.folder = folder
        self.initialChoice = initialChoice
        self.dayPrefill = dayPrefill
        self.timePrefill = timePrefill
        self.titlePrefill = titlePrefill
        self.bookingForm = bookingForm
        self.bookingType = bookingType
        self.onCheckStatement = onCheckStatement; self.onFindMail = onFindMail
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
    private var hasMailbox: Bool { app.folders.mailboxes.contains(where: app.folders.usable) }

    var body: some View {
        SheetPage(title: titleText, showClose: initialChoice == .menu || initialChoice == .bill) {
            if !fault.isEmpty { NoteCard(color: Ink.amber, title: fault) }
            if cameraOff { OpenSettings() }
            switch step {
            case .bill: billBody
            case .menu: menuBody
            case .mail: mailBody
            case .photo: photoBody
            case .event: eventBody
            case .place: placeBody
            case .expense: expenseBody
            case .note: noteBody
            }
            if step != .menu, step != .bill, !busy {
                Button(initialChoice == .menu ? "Back" : "Cancel") {
                    fault = ""
                    if initialChoice == .menu { step = .menu } else { dismiss() }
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

    private var titleText: String {
        switch step {
        case .bill: "Add a bill"
        case .menu: "Add to \(folder.shown)"
        case .mail: "Add a mail"
        case .photo: "Add a photo or file"
        case .event: bookingForm ? "Add the booking" : "Add an event"
        case .place: "Add a place"
        case .expense: "Add an expense"
        case .note: "Add a note"
        }
    }

    @ViewBuilder private var menuBody: some View {
        VStack(alignment: .leading, spacing: 0) {
            if hasMailbox {
                option("A mail", "Search your mailbox and add a thread") { step = .mail }
                Rule()
            }
            if folder.isBills, let onCheckStatement {
                option("A bank statement", "Read once to mark bills paid; not kept") { dismiss(); onCheckStatement() }
                Rule()
            }
            option("A photo or file", "Camera, photos, PDF, ticket or receipt") { step = .photo }
            Rule()
            option("An event or appointment", "Add a meeting, dinner or time to a day") { step = .event }
            Rule()
            option("A place", "Save a venue, address or landmark") { step = .place }
            Rule()
            option("An expense", "Type an amount or take a receipt photo") { step = .expense }
            Rule()
            option("A note", "Write down what happened or what to remember") { step = .note }
        }
        .padding(.horizontal, 14).card()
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

    @ViewBuilder private var billBody: some View {
        if busy { HStack(spacing: 8) { Lamp(color: Ink.amber, pulse: true); Text("Putting the paper in").voice(.small, Ink.soft) } } else {
            VStack(alignment: .leading, spacing: 0) {
                if PageCamera.there { option("Scan a paper bill", "With the camera, page after page") { cameraOff = false; camera = true }; Rule() }
                option("Photo", "One you took before") { photos = true }
                Rule()
                option("File", "A PDF or a picture") { files = true }
                if hasMailbox, let onFindMail { Rule(); option("A mail", "One that Caboose missed") { dismiss(); onFindMail() } }
            }
            .padding(.horizontal, 14).card()
        }
        Text(PaperWords.add(app.readsPictures)).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
    }

    @ViewBuilder private var eventBody: some View {
        field("Title", bookingForm ? (titlePrefill.isEmpty ? "Train" : titlePrefill) : "Dinner, talk, museum", $evTitle)
        DatePicker("Day", selection: $evDay, displayedComponents: .date).datePickerStyle(.row).tint(Ink.redText).frame(minHeight: 48)
        Toggle("Add time", isOn: $evHasTime).tint(Ink.button).frame(minHeight: 48)
        if evHasTime {
            DatePicker("Time", selection: $evTime, displayedComponents: .hourAndMinute).datePickerStyle(.row).tint(Ink.redText).frame(minHeight: 48)
        }
        field("Place or address (optional)", "Rua da Rosa 99, Lisbon", $evAddress)
        Button("Save") { saveEvent() }.buttonStyle(MainButton()).disabled(evTitle.isBlank)
    }

    @ViewBuilder private var placeBody: some View {
        field("Name", "Venue, hotel or office", $placeName)
        field("Address", "Street, number, city", $placeAddress)
        Button("Save") { savePlace() }.buttonStyle(MainButton()).disabled(placeAddress.isBlank)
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
        Button("Save") { saveExpense() }.buttonStyle(MainButton()).disabled(FolderCheck.amount(expAmount) == nil || expMerchant.isBlank)
    }

    @ViewBuilder private var noteBody: some View {
        field("Note", "What happened or what to remember", $noteWords)
        Button("Save") { saveNote() }.buttonStyle(MainButton()).disabled(noteWords.isBlank)
    }

    private func field(_ name: String, _ hint: String, _ binding: Binding<String>) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(name).voice(.smallStrong)
            TextField(name, text: binding, prompt: Text(hint).foregroundStyle(Ink.faint), axis: .vertical)
                .voice(.body).lineLimit(1...4).padding(.horizontal, 12).padding(.vertical, 10).frame(minHeight: 48).card(Ink.edge).accessibilityLabel(name)
        }
    }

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
        let added = app.folders.word(folder) { $0.addTyped(folder, e) }
        dismiss()
        onAdded(bookingForm ? "Added booking" : "Added event", added.id)
    }

    private func savePlace() {
        let e = FolderEntry(kind: .number, label: "address", words: placeName.isBlank ? "Address" : MailText.line(placeName), value: MailText.line(placeAddress), quote: "", mail: 0, at: .now)
        let added = app.folders.word(folder) { $0.addTyped(folder, e) }
        dismiss()
        onAdded("Added place", added.id)
    }

    private func saveExpense() {
        guard let amt = FolderCheck.amount(expAmount) else { return }
        let val = FolderExpenses.shownAmount(amt, expCurrency)
        let dayIso = Day(expDay, .current).iso
        let merchant = MailText.line(expMerchant)
        var e = FolderEntry(kind: .money, label: "paid", words: merchant, value: val, quote: "", mail: 0, at: .now)
        e.plan = FolderExpenses.encodeInfo(ExpenseInfo(day: dayIso, merchant: merchant, paidWith: MailText.line(expPaidWith)))
        let added = app.folders.word(folder) { $0.addTyped(folder, e) }
        dismiss()
        onAdded("Added expense", added.id)
    }

    private func saveNote() {
        let e = FolderEntry(kind: .event, words: MailText.line(noteWords), quote: "", mail: 0, at: .now)
        let added = app.folders.word(folder) { $0.addTyped(folder, e) }
        dismiss()
        onAdded("Added note", added.id)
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
