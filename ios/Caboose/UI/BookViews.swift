import SwiftUI

/// One line with an email address that breaks after "@" only when the address itself would overflow the line.
private struct EmailLine: View {
    let prefix: String
    let address: String
    var suffix = ""
    let voice: Voice
    var color: Color = Ink.text
    var underline = false
    @State private var width: CGFloat = 0

    var body: some View {
        let shown = prefix + WrapWords.emailFitted(address, width: width, voice: voice) + (suffix.isEmpty ? "" : "\u{2060}" + suffix)
        Text(shown)
            .underline(underline)
            .voice(voice, color)
            .fixedSize(horizontal: false, vertical: true)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background {
                GeometryReader { g in
                    Color.clear.onAppear { width = g.size.width }.onChange(of: g.size.width) { _, w in width = w }
                }
            }
    }
}

/// The Book sheet: the practice's own ways, the fixed words in the practice's language and the person's, and I booked.
struct BookSheet: View {
    let info: DoctorFind.CandidateInfo
    let region: String
    let referralReason: String
    let referralCode: String
    let hasMailbox: Bool
    var initialDraftOpen = false
    var initialStep = "ways"
    var initialAddReason = false
    var initialTime: String? = nil
    let onBooked: (String) -> Void

    @Environment(AppModel.self) private var app
    @Environment(\.dismiss) private var dismiss
    @Environment(\.openURL) private var openURL
    @Environment(\.dynamicTypeSize) private var type
    @State private var addReason: Bool
    @State private var step: String
    @State private var day = Date.now
    @State private var hasTime: Bool
    @State private var time: Date
    @State private var drafting = false
    @State private var busy = false
    @State private var statusLine = ""
    @State private var faultLine = ""
    @State private var copied = false
    @State private var name: String
    @State private var editingName = false
    @State private var nameInput = ""

    init(info: DoctorFind.CandidateInfo, region: String, referralReason: String, referralCode: String, hasMailbox: Bool,
         initialDraftOpen: Bool = false, initialStep: String = "ways", initialAddReason: Bool = false, initialTime: String? = nil, onBooked: @escaping (String) -> Void) {
        self.info = info; self.region = region; self.referralReason = referralReason; self.referralCode = referralCode
        self.hasMailbox = hasMailbox; self.initialDraftOpen = initialDraftOpen; self.initialStep = initialStep; self.initialAddReason = initialAddReason
        self.initialTime = initialTime
        self.onBooked = onBooked
        _addReason = State(initialValue: initialAddReason)
        _step = State(initialValue: initialStep)
        _drafting = State(initialValue: initialDraftOpen && hasMailbox)
        _hasTime = State(initialValue: initialTime != nil)
        _time = State(initialValue: BookSheet.parseTime(initialTime) ?? .now)
        _name = State(initialValue: BookSheet.ownerName())
    }

    private static func parseTime(_ raw: String?) -> Date? {
        guard let raw else { return nil }
        let parts = raw.split(separator: ":").compactMap { Int($0) }
        guard parts.count == 2 else { return nil }
        return Calendar(identifier: .gregorian).date(bySettingHour: parts[0], minute: parts[1], second: 0, of: .now)
    }

    /// iOS has no public API for the owner's me card, so the sheet starts empty and offers Edit name.
    private static func ownerName() -> String { "" }

    private var insurance: String {
        let v = info.insurance.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        if !v.isEmpty { return v }
        if region.uppercased() == "DE" { return "public" }
        if ["GB", "UK"].contains(region.uppercased()) { return "nhs" }
        return ""
    }
    private var words: HealthBooking.Words {
        let key = HealthWords.referralKindKey(info.kind)
        return HealthBooking.words(region: region, insurance: insurance, kind: key, custom: key == "other" ? info.kind : "",
                                   name: name, reason: referralReason, addReason: addReason)
    }
    private var needsName: Bool { name.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty }
    private var subjectLine: String { HealthBooking.mailSubjectLine(words) }
    private func openNameEditor() { nameInput = name; editingName = true }
    private var title: String { HealthWords.bookTitle(info.name.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ? info.practice : info.name) }
    private var phone: String { DoctorFind.phone(info) }
    private var mail: String { DoctorFind.mail(info) }
    private var hours: String { DoctorFind.hours(info) }
    private var openNow: String { DoctorFind.openNow(info) }
    private var onlineUrl: URL? { DoctorFind.bookingUrl(info, "online").flatMap(URL.init(string:)) }
    private var formUrl: URL? { DoctorFind.bookingUrl(info, "form").flatMap(URL.init(string:)) }
    private var has116: Bool { HealthBooking.can116117(region, insurance, referralCode) }
    private var telURL: URL? {
        let digits = phone.filter { $0.isASCII && ($0.isNumber || $0 == "+") }
        return digits.isEmpty ? nil : URL(string: "tel:\(digits)")
    }
    private var sender: Mailbox? { app.mail.all.first(where: { app.mail.works($0) }) }
    private var canSend: Bool {
        guard hasMailbox, let sender, sender.send else { return false }
        return Tools.named(MailTools.send).map { app.settings.level($0) != .off } ?? false
    }
    private var canDraft: Bool {
        guard hasMailbox, let sender, sender.read else { return false }
        return Tools.named(MailTools.draft).map { app.settings.level($0) != .off } ?? false
    }
    private static let timeFmt: DateFormatter = {
        let f = DateFormatter(); f.locale = Locale(identifier: "en_US_POSIX"); f.dateFormat = "HH:mm"; return f
    }()

    private func sendMail(saveOnly: Bool) {
        guard !busy, let sender else { return }
        busy = true; faultLine = ""
        Task {
            do {
                let draft = HealthBooking.mailDraft(to: mail, words: words)
                var fields: [JSON.Field] = [
                    .init("to", .string(draft.to)), .init("subject", .string(draft.subject)), .init("body", .string(draft.body)),
                    .init("account", .string(sender.address)),
                ]
                if saveOnly { fields.append(.init("mode", .string("drafts"))) }
                guard let args = Arguments(JSON.object(fields).encoded) else { throw ToolFault("That did not work.") }
                let settled = try app.mail.desk.settled(args, sends: !saveOnly)
                if saveOnly { _ = try await app.mail.desk.draft(settled.arguments) }
                else { _ = try await app.mail.desk.send(settled.arguments) }
                await MainActor.run {
                    statusLine = saveOnly ? HealthWords.draftSaved : HealthWords.mailSent
                    drafting = false; busy = false
                }
            } catch {
                await MainActor.run { faultLine = app.told(error, "That did not work."); busy = false }
            }
        }
    }

    @ViewBuilder private var bottomButtons: some View {
        if step == "when" {
            Group {
                if type.isAccessibilitySize {
                    VStack(spacing: 8) {
                        Button(HealthWords.saveAppointment) { saveBooked() }.buttonStyle(MainButton(wrap: true))
                        Button(HealthWords.back) { step = "ways" }.buttonStyle(OutlineButton(fill: true, wrap: true))
                    }
                } else {
                    ButtonPairView {
                        Button(HealthWords.back) { step = "ways" }.buttonStyle(OutlineButton(fill: true, wrap: true))
                        Button(HealthWords.saveAppointment) { saveBooked() }.buttonStyle(MainButton(wrap: true))
                    }
                }
            }
        } else {
            Group {
                if type.isAccessibilitySize {
                    VStack(spacing: 8) {
                        Button(HealthWords.iBooked) { step = "when" }.buttonStyle(MainButton(wrap: true))
                        Button(HealthWords.cancel) { dismiss() }.buttonStyle(OutlineButton(fill: true, wrap: true))
                    }
                } else {
                    ButtonPairView {
                        Button(HealthWords.cancel) { dismiss() }.buttonStyle(OutlineButton(fill: true, wrap: true))
                        Button(HealthWords.iBooked) { step = "when" }.buttonStyle(MainButton(wrap: true))
                    }
                }
            }
        }
    }

    private func saveBooked() {
        let value = HealthBooking.appointmentValue(day: Day(day, .current), time: hasTime ? Self.timeFmt.string(from: time) : "")
        onBooked(value)
        dismiss()
    }

    private func block<Content: View>(_ label: String, @ViewBuilder _ content: () -> Content) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            Rule()
            Stencil(label, Ink.soft)
            content()
        }
    }

    private var nameEditor: some View {
        VStack(alignment: .leading, spacing: 8) {
            Stencil(HealthWords.yourName, Ink.soft)
            TextField(HealthWords.yourName, text: $nameInput, prompt: Text(HealthWords.yourNameHint).foregroundStyle(Ink.faint))
                .voice(.body).padding(12).card(Ink.edge).accessibilityLabel(HealthWords.yourName)
            Text(HealthWords.nameNote).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
            if type.isAccessibilitySize {
                VStack(spacing: 8) {
                    Button(HealthWords.save) {
                        name = nameInput.trimmingCharacters(in: .whitespacesAndNewlines); editingName = false
                    }.buttonStyle(MainButton(wrap: true)).disabled(nameInput.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                    Button(HealthWords.cancel) { editingName = false }.buttonStyle(OutlineButton(fill: true, wrap: true))
                }
            } else {
                ButtonPairView {
                    Button(HealthWords.cancel) { editingName = false }.buttonStyle(OutlineButton(fill: true, wrap: true))
                    Button(HealthWords.save) {
                        name = nameInput.trimmingCharacters(in: .whitespacesAndNewlines); editingName = false
                    }.buttonStyle(MainButton(wrap: true)).disabled(nameInput.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                }
            }
        }
        .padding(14).frame(maxWidth: .infinity, alignment: .leading).card(Ink.edge)
    }

    var body: some View {
        let w = words
        let draft = HealthBooking.mailDraft(to: mail, words: w)
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 12) {
                    if editingName { nameEditor }
                    if step == "when" {
                        Stencil(HealthWords.dayLabel, Ink.soft)
                        DatePicker(HealthWords.dayLabel, selection: $day, displayedComponents: .date).labelsHidden().tint(Ink.redText).frame(minHeight: 48)
                            .environment(\.locale, Locale(identifier: "en_GB"))
                        Stencil(HealthWords.timeLabel, Ink.soft)
                        Toggle(HealthWords.addTime, isOn: $hasTime).tint(Ink.button).frame(minHeight: 48)
                        if hasTime {
                            DatePicker(HealthWords.timeLabel, selection: $time, displayedComponents: .hourAndMinute).labelsHidden().tint(Ink.redText).frame(minHeight: 48)
                                .environment(\.locale, Locale(identifier: "en_GB"))
                        }
                        if !statusLine.isEmpty { Text(statusLine).voice(.small, Ink.text) }
                        if type.isAccessibilitySize { bottomButtons.padding(.top, 8) }
                    } else if drafting {
                        VStack(alignment: .leading, spacing: 8) {
                            Stencil("Mail draft", Ink.soft)
                            EmailLine(prefix: "To: ", address: draft.to, voice: .small)
                            Text("Subject: \(subjectLine)").voice(.strong).fixedSize(horizontal: false, vertical: true)
                            Rule()
                            if let second = w.secondary {
                                Stencil(HealthWords.germanToSend, Ink.soft)
                                Text(WrapWords.tightPunctuation(draft.body)).voice(.body).fixedSize(horizontal: false, vertical: true)
                                Rule()
                                Stencil(HealthWords.englishForYou, Ink.soft)
                                Text(WrapWords.tightPunctuation(second)).voice(.body).fixedSize(horizontal: false, vertical: true)
                            } else {
                                Text(WrapWords.tightPunctuation(draft.body)).voice(.body).fixedSize(horizontal: false, vertical: true)
                            }
                            Button(needsName ? HealthWords.addName : HealthWords.editName) { openNameEditor() }
                                .buttonStyle(OutlineButton(fill: true, wrap: true))
                        }
                        .padding(14).frame(maxWidth: .infinity, alignment: .leading).card()

                        VStack(alignment: .leading, spacing: 8) {
                            Stencil(HealthWords.sendThisMail, Ink.amberText)
                            let who = info.practice.isEmpty ? draft.to : info.practice
                            if let sender {
                                EmailLine(prefix: "To \(who), from ", address: sender.address, suffix: ".", voice: .body)
                            } else {
                                Text("To \(who).").voice(.body).fixedSize(horizontal: false, vertical: true)
                            }
                            if HealthBooking.hasPlaceholder(draft.body) {
                                Text(HealthWords.nameWarning).voice(.small, Ink.amberText).fixedSize(horizontal: false, vertical: true)
                                Button(needsName ? HealthWords.addName : HealthWords.editName) { openNameEditor() }
                                    .buttonStyle(WordButton(color: Ink.text))
                            }
                            if !canSend { Text(HealthWords.mailNoSender).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true) }
                            if !faultLine.isEmpty { Text(faultLine).voice(.small, Ink.amberText).fixedSize(horizontal: false, vertical: true) }
                            if type.isAccessibilitySize {
                                VStack(spacing: 8) {
                                    if canSend {
                                        Button(HealthWords.send) { sendMail(saveOnly: false) }.buttonStyle(MainButton(wrap: true)).disabled(busy)
                                    } else if canDraft {
                                        Button(HealthWords.saveAsDraft) { sendMail(saveOnly: true) }.buttonStyle(MainButton(wrap: true)).disabled(busy)
                                    }
                                    Button(HealthWords.notNow) { drafting = false }.buttonStyle(OutlineButton(fill: true, wrap: true)).disabled(busy)
                                }
                            } else {
                                ButtonPairView {
                                    Button(HealthWords.notNow) { drafting = false }.buttonStyle(OutlineButton(fill: true, wrap: true)).disabled(busy)
                                    if canSend {
                                        Button(HealthWords.send) { sendMail(saveOnly: false) }.buttonStyle(MainButton(wrap: true)).disabled(busy)
                                    } else if canDraft {
                                        Button(HealthWords.saveAsDraft) { sendMail(saveOnly: true) }.buttonStyle(MainButton(wrap: true)).disabled(busy)
                                    }
                                }
                            }
                        }
                        .padding(14).frame(maxWidth: .infinity, alignment: .leading).card(Ink.amber, fill: Ink.amberFill)
                    } else {
                        VStack(alignment: .leading, spacing: 8) {
                            if let second = w.secondary {
                                Stencil(HealthWords.germanToSend, Ink.soft)
                                Text(WrapWords.tightPunctuation(w.primary)).voice(.strong).textSelection(.enabled).fixedSize(horizontal: false, vertical: true)
                                Rule()
                                Stencil(HealthWords.englishForYou, Ink.soft)
                                Text(WrapWords.tightPunctuation(second)).voice(.body).textSelection(.enabled).fixedSize(horizontal: false, vertical: true)
                            } else {
                                Text(WrapWords.tightPunctuation(w.primary)).voice(.lead).textSelection(.enabled).fixedSize(horizontal: false, vertical: true)
                            }
                            if needsName {
                                Rule()
                                Text(HealthWords.nameNote).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
                            }
                        }
                        .padding(type.isAccessibilitySize ? 10 : 16).frame(maxWidth: .infinity, alignment: .leading).card()
                        Wrap(gap: 10) {
                            Button(copied ? HealthWords.copied : HealthWords.copy) {
                                UIPasteboard.general.string = w.copyText
                                copied = true
                                AccessibilityNotification.Announcement(HealthWords.copied).post()
                            }
                            .buttonStyle(OutlineButton(fill: true, wrap: true))
                            if !referralReason.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                                Button(addReason ? HealthWords.removeReason : HealthWords.addReason) { addReason.toggle() }
                                    .buttonStyle(OutlineButton(fill: true, wrap: true))
                            }
                        }
                        Button(needsName ? HealthWords.addName : HealthWords.editName) { openNameEditor() }
                            .buttonStyle(OutlineButton(fill: true, wrap: true))
                        if !statusLine.isEmpty { Text(statusLine).voice(.small, Ink.text) }
                        if !faultLine.isEmpty { Text(faultLine).voice(.small, Ink.amberText) }
                        if let onlineUrl {
                            block(HealthWords.bookOnline) {
                                Text(WrapWords.tightPunctuation(w.online)).voice(.body).fixedSize(horizontal: false, vertical: true)
                                Button(HealthWords.openBooking) { openURL(onlineUrl) }.buttonStyle(OutlineButton(fill: true, wrap: true))
                            }
                        }
                        if !phone.isEmpty {
                            block(HealthWords.byPhone) {
                                if !hours.isEmpty { Text(hours).voice(.body).fixedSize(horizontal: false, vertical: true) }
                                if !openNow.isEmpty { Text(openNow).voice(.body, Ink.soft).fixedSize(horizontal: false, vertical: true) }
                                if let telURL { Button(HealthWords.callThePractice) { openURL(telURL) }.buttonStyle(OutlineButton(fill: true, wrap: true)) }
                                else { Text(phone).voice(.body) }
                            }
                        }
                        if !mail.isEmpty {
                            block(HealthWords.byMail) {
                                if hasMailbox { Button(HealthWords.writeToPractice) { drafting = true }.buttonStyle(OutlineButton(fill: true, wrap: true)) }
                                Button {
                                    UIPasteboard.general.string = mail
                                    AccessibilityNotification.Announcement(HealthWords.copied).post()
                                } label: {
                                    EmailLine(prefix: "", address: mail, voice: .body, color: Ink.redText, underline: true)
                                        .multilineTextAlignment(.leading)
                                }.buttonStyle(.plain)
                            }
                        }
                        if let formUrl {
                            block(HealthWords.bookForm) {
                                Button(HealthWords.openTheForm) { openURL(formUrl) }.buttonStyle(OutlineButton(fill: true, wrap: true))
                            }
                        }
                        if has116 {
                            block(HealthWords.title116117) {
                                Text(HealthBooking.groupCode(referralCode)).voice(.title).monospacedDigit()
                                Text(HealthWords.book116117Info).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
                                if type.isAccessibilitySize {
                                    VStack(spacing: 8) {
                                        Button(HealthWords.book116117) { if let u = URL(string: "https://www.116117.de/") { openURL(u) } }
                                            .buttonStyle(OutlineButton(fill: true, wrap: true))
                                        Button(HealthWords.copyCode) {
                                            UIPasteboard.general.string = referralCode.trimmingCharacters(in: .whitespacesAndNewlines)
                                            AccessibilityNotification.Announcement(HealthWords.copied).post()
                                        }.buttonStyle(OutlineButton(fill: true, wrap: true))
                                    }
                                } else {
                                    ButtonPairView {
                                        Button(HealthWords.copyCode) {
                                            UIPasteboard.general.string = referralCode.trimmingCharacters(in: .whitespacesAndNewlines)
                                            AccessibilityNotification.Announcement(HealthWords.copied).post()
                                        }.buttonStyle(OutlineButton(fill: true, wrap: true))
                                        Button(HealthWords.book116117) { if let u = URL(string: "https://www.116117.de/") { openURL(u) } }
                                            .buttonStyle(OutlineButton(fill: true, wrap: true))
                                    }
                                }
                            }
                        }
                        if type.isAccessibilitySize { bottomButtons.padding(.top, 8) }
                    }
                }
                .padding(type.isAccessibilitySize ? 16 : 20).frame(maxWidth: .infinity, alignment: .leading)
            }
            .scrollIndicators(.visible)
            .scrollDismissesKeyboard(.interactively).grounded()
            .navigationTitle(step == "when" ? HealthWords.whenAppointment : title).toolbarTitleDisplayMode(.inline)
            .safeAreaInset(edge: .bottom, spacing: 0) {
                if !drafting && !type.isAccessibilitySize {
                    bottomButtons.padding(.horizontal, 16).padding(.vertical, 12).background(Ink.ground).overlay(alignment: .top) { Rule() }
                }
            }
        }
        .onAppear {
            if initialDraftOpen && hasMailbox { drafting = true }
        }
        .task(id: copied) { if copied, (try? await Task.sleep(for: .seconds(2))) != nil { copied = false } }
    }
}

/// The doctors tool's card in a chat: plan with Start, running, then one card per doctor with Keep and Book.
struct DoctorChatCardRow: View {
    let entry: Entry
    let chat: ChatModel
    @Environment(AppModel.self) private var app
    @Environment(\.dynamicTypeSize) private var type
    @Environment(\.openURL) private var openURL

    private struct PickerTarget: Identifiable { let id = UUID(); let book: Bool; let info: DoctorFind.CandidateInfo }
    private struct BookTarget: Identifiable { let id = UUID(); let folder: Folder; let info: DoctorFind.CandidateInfo }

    @State private var kept: Set<String> = []
    @State private var statusLine = ""
    @State private var picker: PickerTarget?
    @State private var bookTarget: BookTarget?
    @State private var choices: [Folder] = []

    private var state: DoctorTool.ChatState { DoctorTool.ChatState.decode(entry.text) }

    private func pick(_ info: DoctorFind.CandidateInfo, book: Bool) {
        let folders = DoctorTool.healthFolders(app)
        if folders.isEmpty { return }
        if folders.count == 1 {
            if book { bookTarget = BookTarget(folder: folders[0], info: info) }
            else { keep(info, in: folders[0]) }
        } else {
            choices = folders
            picker = PickerTarget(book: book, info: info)
        }
    }

    private func keep(_ info: DoctorFind.CandidateInfo, in folder: Folder) {
        _ = app.folders.work.keepDoctor(folder, info)
        kept.insert(info.name)
        statusLine = ""
    }

    private func book(_ info: DoctorFind.CandidateInfo, in folder: Folder, value: String) {
        _ = app.folders.work.bookDoctor(folder, info, value: value)
        kept.insert(info.name)
        statusLine = HealthWords.appointmentAdded
    }

    @ViewBuilder private func bookButton(_ info: DoctorFind.CandidateInfo, blocked: Bool) -> some View {
        if blocked {
            Button(HealthWords.book) { pick(info, book: true) }.buttonStyle(OutlineButton(wrap: true))
                .accessibilityLabel("\(HealthWords.book) \(info.name)")
        } else {
            Button(HealthWords.book) { pick(info, book: true) }.buttonStyle(MainButton(wrap: true))
                .accessibilityLabel("\(HealthWords.book) \(info.name)")
        }
    }

    private func openMaps(_ info: DoctorFind.CandidateInfo) {
        let q = (info.lat != nil && info.lon != nil) ? "\(info.lat!),\(info.lon!)" : info.address
        guard !q.isEmpty else { return }
        let encoded = q.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed) ?? q
        if let u = URL(string: "http://maps.apple.com/?daddr=\(encoded)") { openURL(u) }
    }

    @ViewBuilder private func fact(_ label: String, _ value: String, flag: DoctorFind.Flag? = nil, action: (() -> Void)? = nil) -> some View {
        VStack(alignment: .leading, spacing: 2) {
            Stencil(label, Ink.soft)
            if let flag {
                HStack(alignment: .firstTextBaseline, spacing: 6) {
                    Image(systemName: "exclamationmark.triangle").foregroundStyle(Ink.redText).accessibilityHidden(true)
                    Text(value).voice(.strong, Ink.redText).fixedSize(horizontal: false, vertical: true)
                }
                if !flag.detail.isEmpty { Text(flag.detail).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true) }
            } else {
                Text(value).voice(.body).fixedSize(horizontal: false, vertical: true)
            }
            if let action { Button(HealthWords.directions, action: action).buttonStyle(WordButton(color: Ink.redText)) }
        }.frame(maxWidth: .infinity, alignment: .leading)
    }

    var body: some View {
        let s = state
        VStack(alignment: .leading, spacing: 10) {
            switch s.status {
            case DoctorTool.plan:
                Stencil(HealthWords.findDoctors, Ink.soft)
                Text(HealthWords.doctorPlanTitle(s.kind, s.place)).voice(.title)
                    .dynamicTypeSize(...DynamicTypeSize.accessibility4)
                    .fixedSize(horizontal: false, vertical: true)
                Text(DoctorTool.planSummary(region: s.region, insurance: s.insurance, languages: s.languages))
                    .voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
                Button(HealthWords.start) { chat.doctorStart(entry) }.buttonStyle(MainButton(wrap: true))
                if !statusLine.isEmpty { Text(statusLine).voice(.small, Ink.text) }
            case DoctorTool.running:
                Stencil(HealthWords.findDoctors, Ink.soft)
                HStack(spacing: 8) {
                    ProgressView().controlSize(.small).tint(Ink.soft)
                    Text(WrapWords.hostBreaks(s.line.isEmpty ? "\(HealthWords.findingDoctors)..." : s.line))
                        .voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
                }.accessibilityElement(children: .combine)
                Button(HealthWords.stopSearch) { chat.doctorStop(entry) }
                    .buttonStyle(OutlineButton(fill: true, wrap: true))
            case DoctorTool.noResults, DoctorTool.failed:
                Stencil(HealthWords.findDoctors, Ink.soft)
                Text(s.message.isEmpty ? HealthWords.findingDoctors : s.message)
                    .voice(.body, s.status == DoctorTool.failed ? Ink.amberText : Ink.text)
                    .fixedSize(horizontal: false, vertical: true)
                if s.status == DoctorTool.noResults {
                    Text(HealthWords.noResultsNext).voice(.body, Ink.soft).fixedSize(horizontal: false, vertical: true)
                }
            default:
                Stencil(HealthWords.doctorsFound(s.cards.count), Ink.soft)
                if !statusLine.isEmpty { Text(statusLine).voice(.small, Ink.text) }
                ForEach(Array(s.cards.enumerated()), id: \.offset) { i, info in
                    if i > 0 { Rule() }
                    let rows = DoctorFind.card(info)
                    let blocked = DoctorFind.isExcluded(info)
                    VStack(alignment: .leading, spacing: 8) {
                        Text(rows.who).voice(.strong).fixedSize(horizontal: false, vertical: true)
                        if !rows.register.isEmpty { Text(rows.register).voice(.small, Ink.soft) }
                        fact(HealthWords.distance, rows.distance, action: rows.distance == HealthWords.distanceUnknown ? nil : { openMaps(info) })
                        fact(HealthWords.newPatients, rows.newPatients, flag: rows.rowFlags["new_patients"])
                        fact(HealthWords.insuranceQ, rows.insurance, flag: rows.rowFlags["insurance"])
                        fact(HealthWords.languagesQ, rows.languages, flag: rows.rowFlags["languages"])
                        fact(HealthWords.howToBook, rows.booking, flag: rows.rowFlags["booking"])
                        fact(HealthWords.openHours, rows.hours, flag: rows.rowFlags["hours"])
                        VStack(alignment: .leading, spacing: 3) {
                            Stencil(HealthWords.reviews, Ink.soft)
                            if rows.reviews.first != HealthWords.noReviews { Text(HealthWords.peopleReport).voice(.small, Ink.soft) }
                            ForEach(rows.reviews, id: \.self) { Text($0).voice(.body).fixedSize(horizontal: false, vertical: true) }
                            ForEach(rows.themes, id: \.self) { Text($0).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true) }
                        }.frame(maxWidth: .infinity, alignment: .leading)
                        if !rows.flags.isEmpty || rows.flagsLine != nil {
                            VStack(alignment: .leading, spacing: 3) {
                                Stencil(HealthWords.redFlags, Ink.soft)
                                if rows.flags.isEmpty, let line = rows.flagsLine { Text(line).voice(.body).fixedSize(horizontal: false, vertical: true) }
                                else { ForEach(rows.flags, id: \.title) { f in
                                    HStack(alignment: .firstTextBaseline, spacing: 6) {
                                        Image(systemName: "exclamationmark.triangle").foregroundStyle(Ink.redText).accessibilityHidden(true)
                                        Text(f.title).voice(.smallStrong, Ink.redText).fixedSize(horizontal: false, vertical: true)
                                    }
                                    if !f.detail.isEmpty { Text(f.detail).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true) }
                                } }
                            }.frame(maxWidth: .infinity, alignment: .leading)
                        }
                        if !info.read.isEmpty, let d = Day(info.read) {
                            Text(HealthWords.readOn(HealthDates.day(d))).voice(.small, Ink.soft)
                        }
                        if kept.contains(info.name) {
                            Text(HealthWords.keptDoctor).voice(.smallStrong)
                            bookButton(info, blocked: blocked)
                        } else if type.isAccessibilitySize {
                            VStack(spacing: 8) {
                                bookButton(info, blocked: blocked)
                                Button(HealthWords.keepDoctor) { pick(info, book: false) }.buttonStyle(OutlineButton(wrap: true))
                                    .accessibilityLabel("\(HealthWords.keepDoctor) \(info.name)")
                            }
                        } else {
                            ButtonPairView {
                                Button(HealthWords.keepDoctor) { pick(info, book: false) }.buttonStyle(OutlineButton(wrap: true))
                                    .accessibilityLabel("\(HealthWords.keepDoctor) \(info.name)")
                                bookButton(info, blocked: blocked)
                            }
                        }
                    }
                }
            }
        }
        .padding(type.isAccessibilitySize ? 10 : 14).frame(maxWidth: .infinity, alignment: .leading).card()
        .sheet(item: $picker) { target in
            SheetPage(title: HealthWords.whichHealth) {
                ForEach(choices, id: \.id) { f in
                    Button(f.shown) {
                        picker = nil
                        if target.book { bookTarget = BookTarget(folder: f, info: target.info) }
                        else { keep(target.info, in: f) }
                    }.buttonStyle(OutlineButton(fill: true))
                }
            }
            .presentationDetents([.medium, .large])
        }
        .sheet(item: $bookTarget) { target in
            let ref = target.folder.entries.first(where: { $0.kind == .person && $0.label == "referral" && !$0.gone })
            BookSheet(
                info: target.info,
                region: HealthRegion.current,
                referralReason: ref?.words ?? "",
                referralCode: ref.map { HealthPeople.referralCode($0) } ?? "",
                hasMailbox: app.mail.all.contains(where: app.mail.works)
            ) { value in
                book(target.info, in: target.folder, value: value)
            }
        }
    }
}
