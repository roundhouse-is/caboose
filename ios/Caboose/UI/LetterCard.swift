import QuickLook
import SwiftUI

/// The card of a letter: what it wants, by when, and what comes next. The app draws it from words that it found on the paper itself.
struct LetterCard: View {
    let entry: Entry, note: LetterNote, chat: ChatModel
    @State private var sheet: LetterSheet?
    @State private var lands = false
    @State private var explains = false
    @State private var bellOff = false
    /// What became of the last tap, when the card does not show it by itself.
    @State private var told: String?
    @State private var looks: URL?
    /// The open pages, for the lock of the app.
    @State private var pages = UUID()
    @Environment(\.dynamicTypeSize) private var type
    @Environment(\.scenePhase) private var phase

    private var letter: Letter { note.letter }
    private var today: Day { Day(.now, .current) }
    private var done: Bool { note.doneOn != nil }
    private var doubts: Bool { letter.items.contains { !$0.sure } }
    /// With one thing to do its end is the end of the letter.
    private var several: Bool { letter.items.count(where: \.open) + (letter.owes && !letter.items.contains { $0.kind == .todo && $0.label == "pay" } ? 1 : 0) > 1 }

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            head
            VStack(alignment: .leading, spacing: 14) { if done { over } else { content } }
                .padding([.horizontal, .bottom], 14).padding(.top, 12).frame(maxWidth: .infinity, alignment: .leading)
        }
        .background(Ink.surface).clipShape(.rect(cornerRadius: 14)).overlay { RoundedRectangle(cornerRadius: 14).strokeBorder(done ? Ink.green : Ink.edge, lineWidth: 2) }
        .accessibilityElement(children: .contain)
        .sheet(item: $sheet, content: typed)
        .quickLookPreview($looks)
        .onChange(of: looks == nil) { _, closed in
            guard covered else { return }
            if closed { lock.screenLeft(pages) } else { lock.screenShowed(pages) }
        }
        // Nothing changes when the five minutes end, so the pages ask on return.
        .onChange(of: phase) { _, now in
            guard now != .background, looks != nil, covered else { return }
            lock.screenShowed(pages)
            if lock.isShut { looks = nil }
        }
        .choices($lands, Self.which) { LetterDays.rules.map { r in Choice(label: LetterSay.land(r.country)) { fix { $0.from(r.country) } } } + [Choice(label: Self.other, detail: Self.uncounted) { fix { $0.from(Self.nowhere) } }] }
    }
    private static let which = "Which country is this letter from?", other = "Another country", uncounted = "No day is counted", nowhere = "ZZ"

    private var head: some View {
        let looked = letter.items.filter { !$0.sure && $0.doubt != .new }
        let single = looked.count <= 1 && !letter.items.contains { !$0.sure && $0.kind == .money && $0.choices.count > 1 }
        let word = done ? "Done" : doubts ? (single ? "Check" : "Compare") : letter.wants ? "To do" : "Nothing to do"
        return CardHead(kind: "Letter", word: word, color: done || !letter.wants && !doubts ? Ink.green : Ink.amber)
            .padding(.horizontal, 14).padding(.vertical, 10).frame(maxWidth: .infinity, alignment: .leading)
            .accessibilityElement(children: .ignore).accessibilityLabel("Letter. \(word)").accessibilityAddTraits(.isHeader)
    }
    private var title: some View {
        VStack(alignment: .leading, spacing: 4) {
            if !letter.sender.isEmpty { Text(letter.sender).voice(.small, Ink.soft) }
            Text(done ? LetterSay.ended(letter, today) : LetterSay.title(letter, today)).voice(.title)
        }
        .accessibilityElement(children: .combine)
    }
    @ViewBuilder private var over: some View {
        title
        LetterLine(words: "Done on \(note.doneOn.flatMap { Day($0) }.map { LetterSay.date($0, today) } ?? ""). Nothing more reminds you of it.", color: Ink.green)
        Button("Not done after all") { chat.undone(entry) }.buttonStyle(BillWord(color: Ink.soft))
    }

    @ViewBuilder private var content: some View {
        title
        if let i = letter.main(today) { item(i, first: true) }
        if !letter.says.isEmpty, !letter.asked.contains(where: { $0.doubt == .compare && $0.confirmed }) { Text(letter.says).voice(.body) }
        ForEach(of(.money), id: \.self) { i in
            if i.sure {
                VStack(alignment: .leading, spacing: 2) {
                    Text(LetterSay.amount(i)).voice(.body)
                    if i.confirmed, i.doubt == .compare {
                        Button("Change amount") { fix { $0.unsure(i) } }.buttonStyle(BillWord(color: Ink.soft, wide: type.isAccessibilitySize)).accessibilityLabel("Change amount: \(LetterSay.amount(i))")
                    }
                }
            } else { doubt(i, i.value.isEmpty ? "" : LetterSay.amount(i)) }
        }
        ForEach(letter.rest(today), id: \.self) { item($0, first: false) }
        ForEach(letter.done, id: \.self) { i in
            VStack(alignment: .leading, spacing: 0) {
                LetterLine(words: "Done: \(LetterSay.what(i))", color: Ink.green)
                Button("Not done after all") { chat.undone(entry, i) }.buttonStyle(BillWord(color: Ink.soft)).accessibilityLabel("Not done after all: \(LetterSay.what(i))")
            }
        }
        if LetterSay.asksLand(letter) { asksLand }
        if case let named = of(.day), !named.isEmpty {
            LetterQuote(words: "Also on the letter: " + named.compactMap { $0.day.map { LetterSay.day($0, today) } }.joined(separator: ", "), quote: named.map { "\"\($0.quote)\"" }.joined(separator: "\n"))
        }
        ForEach(of(.contact), id: \.self) { i in
            if i.sure { Text(LetterSay.contact(i)).voice(.small).textSelection(.enabled) } else if i.doubt == .new { fresh(i) } else { doubt(i, LetterSay.contact(i)) }
        }
        if letter.talks { LetterLine(words: LetterSay.talks, color: Ink.amber) }
        if letter.cut { LetterLine(words: LetterSay.cut, color: Ink.amber) }
        steps
        state
        tools
        if explains { Text(LetterSay.how(letter)).voice(.small, Ink.soft) }
        Text(LetterSay.care).voice(.small, Ink.soft)
    }
    private func of(_ kind: LetterItem.Kind) -> [LetterItem] { letter.items.filter { $0.kind == kind } }

    // MARK: One thing on the letter

    /// A step or an appointment with its day, and the sentence it stands in.
    @ViewBuilder private func item(_ i: LetterItem, first: Bool) -> some View {
        let by = LetterSay.by(i, today)
        if !i.sure {
            doubt(i, [first ? nil : LetterSay.name(i), by, by == nil && !i.period.isEmpty ? i.period : nil].compactMap(\.self).joined(separator: ". "), dated: true)
        } else {
            let why = LetterSay.open(letter, i), undated = why != nil && letter.date.isEmpty && LetterDays.rule(letter.country) != nil
            VStack(alignment: .leading, spacing: 6) {
                LetterQuote(words: first ? "" : LetterSay.name(i), quote: "\"\(i.quote)\"", by: by, big: first)
                if !i.place.isEmpty { Text(i.place).voice(.body) }
                if i.counted { Text(LetterSay.rule(letter, i)).voice(.small, Ink.soft) }
                if let why { LetterLine(words: why, color: Ink.amber) }
                if several || i.counted || undated {
                    actionGroup {
                        if several { Button("Done") { chat.done(entry, i) }.buttonStyle(BillWord(wide: type.isAccessibilitySize)).accessibilityLabel("Done: \(LetterSay.what(i))") }
                        if i.counted, letter.countryBy != Letter.paper { Button(Self.other) { lands = true }.buttonStyle(BillWord(wide: type.isAccessibilitySize)) }
                        if i.counted { Button("Another date") { sheet = .dated }.buttonStyle(BillWord(wide: type.isAccessibilitySize)) }
                        if undated { Button("Type the date of the letter") { sheet = .dated }.buttonStyle(BillWord(wide: type.isAccessibilitySize)) }
                    }
                }
            }
        }
    }
    /// What does not agree with the words of the letter, with the sentence to compare it with.
    private func doubt(_ i: LetterItem, _ what: String, dated: Bool = false) -> some View {
        let from = LetterSteps.options(i)
        return amber {
            if !what.isEmpty { Text(what).voice(.strong) }
            Text(LetterSay.doubt(i)).voice(.small)
            ForEach(from, id: \.self) { v in
                let option = LetterSay.option(i, v, today)
                Button(i.kind == .money && from.count == 1 ? "Confirm \(option)" : option) { fix { $0.right(i, v) } }.buttonStyle(OutlineButton())
            }
            if !from.contains(i.value) {
                let right = !(i.kind == .money && i.value.isEmpty)
                let typeAmount = i.kind == .money && from.isEmpty
                if right || dated || typeAmount {
                    actionGroup {
                        if right { Button("It is right") { fix { var n = $0.right(i); n.letter = LetterCheck.counted(n.letter); return n } }.buttonStyle(BillWord(color: Ink.text, wide: type.isAccessibilitySize)) }
                        if typeAmount { Button("Type the amount") { sheet = .amount(i) }.buttonStyle(BillWord(color: Ink.text, wide: type.isAccessibilitySize)) }
                        if dated { Button("Type the day") { sheet = .day(i) }.buttonStyle(BillWord(color: Ink.text, wide: type.isAccessibilitySize)) }
                    }
                }
            }
        }
    }
    /// A contact that was not there before.
    private func fresh(_ i: LetterItem) -> some View {
        amber {
            Text(LetterSay.contact(i)).voice(.strong)
            Text(LetterSay.fresh(i)).voice(.small)
            Button("I checked it") { fix { $0.right(i) } }.buttonStyle(BillWord(color: Ink.text))
        }
    }
    private func amber(@ViewBuilder _ words: () -> some View) -> some View {
        VStack(alignment: .leading, spacing: 8, content: words).padding(12).frame(maxWidth: .infinity, alignment: .leading).card(Ink.amber, fill: Ink.amberFill)
    }
    private var asksLand: some View {
        VStack(alignment: .leading, spacing: 8) {
            Text("\(Self.which) It gives \(letter.items.first { !$0.period.isEmpty }?.period ?? "") and no day, and the rules for counting differ.").voice(.strong)
            ForEach(LetterDays.rules, id: \.country) { r in Button(LetterSay.land(r.country)) { fix { $0.from(r.country) } }.buttonStyle(OutlineButton()) }
            Button { fix { $0.from(Self.nowhere) } } label: { VStack(spacing: 2) { Text(Self.other); Text(Self.uncounted).voice(.small, Ink.soft) } }.buttonStyle(OutlineButton())
        }
    }

    // MARK: What comes next

    /// The one that brings the letter to an end comes first.
    @ViewBuilder private var steps: some View {
        let days = LetterSteps.ahead(letter, today).count
        let canPay = letter.canPay(note.pays)
        let all: [(words: String, act: () -> Void)] = (canPay ? [("Pay it", { pay() })] : [])
            + (LetterSteps.answers(letter) ? [("Write an answer", { wait(chat.answer(note)) })] : [])
            + (days > 0 ? [(days == 1 ? "Put it into the calendar" : "Put \(days) days into the calendar", { wait(chat.calendar(note)) })] : [])
        if let f = all.first { Button(f.words, action: f.act).buttonStyle(MainButton()) }
        ForEach(all.dropFirst(), id: \.words) { s in Button(s.words, action: s.act).buttonStyle(OutlineButton()) }
        if let told { Text(told).voice(.small) }
    }
    private func pay() { if chat.busy { wait(false) } else { chat.pay(entry) } }
    private func wait(_ went: Bool) { say(went ? nil : ChatModel.wait) }
    private func fix(_ f: (LetterNote) -> LetterNote) { say(chat.fix(entry, f)) }
    private func say(_ words: String?) { told = words; if let words { AccessibilityNotification.Announcement(words).post() } }

    private var times: [Day] { note.ahead(Moment(.now, .current)).compactMap { $0.time?.day }.sorted() }
    private var folder: String? { note.home.flatMap(chat.store.folder).flatMap { $0.state == .kept ? $0.shown : nil } }
    @ViewBuilder private var state: some View {
        if !times.isEmpty { Text("Reminders: \(LetterSay.list(times.map { LetterSay.date($0, today) })).").voice(.small, Ink.soft) }
        if note.kept { Text("Kept in its folder.").voice(.small, Ink.soft) }
        if bellOff { Text("Notifications are off for Caboose.").voice(.small, Ink.redText); OpenSettings().buttonStyle(BillWord()) }
    }
    @ViewBuilder private func actionGroup<Content: View>(@ViewBuilder _ content: () -> Content) -> some View {
        if type.isAccessibilitySize {
            VStack(alignment: .leading, spacing: 4) { content() }
        } else {
            Wrap(gap: 18) { content() }
        }
    }
    private var tools: some View {
        actionGroup {
            if !chat.temporary, times.isEmpty, !LetterSteps.plan(letter, Moment(.now, .current)).isEmpty { Button("Remind me") { Task { bellOff = await !chat.remindLetter(entry) } }.buttonStyle(BillWord(wide: type.isAccessibilitySize)) }
            if !chat.temporary, !note.kept, let folder { Button("Keep in \"\(folder)\"") { Task { await chat.file(entry) } }.buttonStyle(BillWord(wide: type.isAccessibilitySize)) }
            if letter.wants || !times.isEmpty { Button(several ? "All done" : "Done") { chat.done(entry) }.buttonStyle(BillWord(wide: type.isAccessibilitySize)) }
            if !note.files.isEmpty { Button("Show the letter", action: look).buttonStyle(BillWord(wide: type.isAccessibilitySize)) }
            if !explains { Button("How this was read") { explains = true }.buttonStyle(BillWord(color: Ink.soft, wide: type.isAccessibilitySize)) }
        }
    }
    private var lock: AppLock { chat.app.lock }
    /// A letter that is kept in a health folder is under the lock of the app.
    private var covered: Bool { note.kept && note.home.flatMap(chat.store.folder)?.isHealth == true }
    private func look() {
        guard covered, lock.isShut else { return open() }
        Task { if await lock.unlock() { open() } }
    }
    private func open() { looks = note.files.first.flatMap(chat.store.data).flatMap { BillFile.write($0, "Letter.pdf") } }

    @ViewBuilder private func typed(_ s: LetterSheet) -> some View {
        switch s {
        case .day(let i): LetterDay(title: "The day on the letter", day: i.day) { d in fix { $0.right(i, d.iso + i.value.dropFirst(10)) } }
        case .dated: LetterDay(title: "The date of the letter", day: FolderCheck.date(letter.date)) { d in fix { $0.dated(d.iso) } }
        case .amount(let i): LetterAmount(title: "The amount on the letter") { v in fix { $0.right(i, withCoin(i, v)) } }
        }
    }
    private func withCoin(_ i: LetterItem, _ v: String) -> String { v + (LetterSums.currencyIn(i.quote).map { " \($0)" } ?? "") }
}

/// A day that the card asks for.
private enum LetterSheet: Identifiable {
    case day(LetterItem), dated, amount(LetterItem)
    var id: String { switch self { case .day(let i): i.quote; case .dated: ""; case .amount(let i): "amount:" + i.quote } }
}

/// The amount that the card asks the person to type, as printed on the letter.
private struct LetterAmount: View {
    let title: String
    let take: (String) -> Void
    @State private var typed = ""
    @State private var wrong = ""
    @Environment(\.dismiss) private var dismiss
    var body: some View {
        SheetPage(title: title) {
            Text("Type it with the amount and currency from the letter, such as 84,30.").voice(.body, Ink.soft)
            TextField(title, text: $typed, prompt: Text("84,30").foregroundStyle(Ink.faint)).voice(.body).keyboardType(.decimalPad)
                .padding(.horizontal, 12).padding(.vertical, 10).frame(minHeight: 48).card(Ink.edge).accessibilityLabel(title)
            if !wrong.isEmpty { Text(wrong).voice(.body, Ink.redText) }
            Button("Done") {
                let clean = typed.trimmingCharacters(in: .whitespacesAndNewlines).replacingOccurrences(of: ",", with: ".")
                guard let cents = BillCheck.cents(clean), cents > 0 else { wrong = "Type it with two decimals, such as 84,30."; return }
                take(BillCheck.amount(cents: cents)); dismiss()
            }.buttonStyle(MainButton())
        }
    }
}

private struct LetterDay: View {
    let title: String, day: Day?, take: (Day) -> Void
    @State private var at = Date.now
    @Environment(\.dismiss) private var dismiss
    var body: some View {
        SheetPage(title: title) {
            DatePicker(selection: $at, displayedComponents: .date) { Text(title).voice(.body) }.datePickerStyle(.graphical).tint(Ink.redText)
            Button("Done") { take(Day(at, .current)); dismiss() }.buttonStyle(MainButton())
        }
        .onAppear { if let day { at = Moment(day, 12 * 60).date(.current) } }
    }
}

/// A sentence of the app with a lamp in front.
private struct LetterLine: View {
    let words: String, color: Color
    var body: some View {
        HStack(alignment: .firstTextBaseline, spacing: 10) { Lamp(color: color); Text(words).voice(.body).frame(maxWidth: .infinity, alignment: .leading) }.accessibilityElement(children: .combine)
    }
}

/// Words with the sentence they come from under them. A long sentence is cut until it is tapped.
private struct LetterQuote: View {
    let words: String, quote: String
    var by: String?
    var big = false
    @State private var whole = false
    @Environment(\.dynamicTypeSize) private var type
    var body: some View {
        Button { whole.toggle() } label: {
            VStack(alignment: .leading, spacing: 4) {
                if !words.isEmpty { Text(words).voice(.strong) }
                if let by { Text(by).voice(big ? .title : .body) }
                Text(quote).voice(.small, Ink.soft).lineLimit(whole ? nil : type.isAccessibilitySize ? 8 : 4)
            }
            .multilineTextAlignment(.leading).frame(maxWidth: .infinity, minHeight: 48, alignment: .leading).contentShape(.rect)
        }
        .buttonStyle(.plain).accessibilityElement(children: .combine).accessibilityHint(whole ? "Shows less of the letter" : "Shows the whole sentence")
    }
}
