import SwiftUI

/// What the parts of a trip can do. Nothing is changed in a closed folder, and the calendar is offered only while its tool is not off.
struct TripActs {
    let open: Bool, calendar: Bool
    let read: (FolderEntry) -> Void, add: ([Stop]) -> Void, close: () -> Void
    /// Opens a ticket or pass.
    var paper: (FolderMail) -> Void = { _ in }
    var fix: ((FolderEntry) -> Void)? = nil
    var addOnDay: ((Day) -> Void)? = nil
    var openChat: ((UUID) -> Void)? = nil
    /// Opens what the card says about the return of the car or the check-out that the entry books.
    var returns: (FolderEntry) -> Void = { _ in }
    /// Asks for the missing time of a booking. Nil where nothing can be changed.
    var time: ((MissingTimeOf) -> Void)? = nil
    /// Opens the page of a planned stop. Nil where nothing can be changed.
    var planned: ((TripStops.DayPlan, PlannedStop) -> Void)? = nil
    /// The plan of a day. Nil where nothing can be changed.
    var day: DayActs? = nil
    /// What the person says is right of a booking that does not agree with its paper.
    var keep: ((FolderEntry, BookingCompare.Choice) -> Void)? = nil
    var compare: CompareActs { open ? CompareActs(keep: keep, fix: fix) : CompareActs() }
}

/// The buttons of `BookingCompare`. Without `keep` only the words show.
struct CompareActs {
    var keep: ((FolderEntry, BookingCompare.Choice) -> Void)? = nil
    var fix: ((FolderEntry) -> Void)? = nil
    /// The row has **Edit** itself.
    var edits = false
}

/// What of the doubtful bookings `ids` does not agree with their papers. With `acts` in full and with the buttons that they have, else in one line.
struct CompareNotes: View {
    let state: FolderState, ids: [Int]
    var acts: CompareActs? = nil
    var body: some View {
        ForEach(state.given.filter { ids.contains($0.id) && !$0.sure }) { e in
            if let n = BookingCompare.of(e, state) {
                if let acts { CompareNote(entry: e, note: n, acts: acts) } else { Text(n.line).voice(.smallStrong, Ink.amberText).fixedSize(horizontal: false, vertical: true) }
            }
        }
    }
}

struct CompareNote: View {
    let entry: FolderEntry, note: BookingCompare.Note, acts: CompareActs
    var body: some View {
        VStack(alignment: .leading, spacing: 3) {
            ForEach(Array(note.lines.enumerated()), id: \.offset) { i, l in
                if i == 0 { Text(l).voice(.smallStrong, Ink.amberText) } else { Text(l).voice(.body) }
            }
        }
        .fixedSize(horizontal: false, vertical: true).accessibilityElement(children: .combine)
        CompareChoices(entry: entry, note: note, acts: acts)
    }
}

/// The buttons alone, for a row whose words are a button already.
private struct CompareButtons: View {
    let state: FolderState, id: Int, acts: CompareActs
    var body: some View {
        if acts.keep != nil, let e = state.given.first(where: { $0.id == id && !$0.sure }), let n = BookingCompare.of(e, state) { CompareChoices(entry: e, note: n, acts: acts).padding(.trailing, 14) }
    }
}

private struct CompareChoices: View {
    let entry: FolderEntry, note: BookingCompare.Note, acts: CompareActs
    @Environment(\.dynamicTypeSize) private var type
    /// "Keep 08:05" and "Use 08:20" fit beside one another, longer words do not.
    private var short: Bool { !type.isAccessibilitySize && note.choices.count == 2 && note.choices.allSatisfy { $0.label.count <= 12 } }
    var body: some View {
        if let keep = acts.keep, !acts.edits || !note.choices.isEmpty {
            Group { if short { Pair { buttons(keep) } } else { Wrap(gap: 8) { buttons(keep) } } }.padding(.vertical, 4)
        }
    }
    @ViewBuilder private func buttons(_ keep: @escaping (FolderEntry, BookingCompare.Choice) -> Void) -> some View {
        ForEach(Array(note.choices.enumerated()), id: \.offset) { _, c in Button(c.label) { keep(entry, c) }.buttonStyle(OutlineButton()) }
        if let fix = acts.fix, !acts.edits, !note.choices.contains(where: { $0.entry != nil }) { Button("Edit") { fix(entry) }.buttonStyle(OutlineButton()).accessibilityLabel("Edit this booking") }
    }
}

/// "Today, Friday 19 March", by the calendar of the phone.
private func named(_ d: Day, _ now: Date) -> String {
    switch Day(now, .current).days(to: d) { case 0: "Today, " + FolderTrip.on(d); case 1: "Tomorrow, " + FolderTrip.on(d); default: FolderTrip.on(d) }
}
/// "terminal 1, gate B12".
private func more(_ p: TripSpot, _ type: String) -> String {
    [p.terminal.isEmpty ? "" : "terminal \(p.terminal)", p.gate.isEmpty ? "" : type == Leg.flight ? "gate \(p.gate)" : "platform \(p.gate)"].filter { !$0.isEmpty }.joined(separator: ", ")
}
/// An old time beside the new one, with its day only when that is another one.
private func was(_ old: String, _ day: Day) -> String {
    let d = FolderCheck.date(old), t = FolderCheck.time(old).map { $0.hour * 60 + $0.minute } ?? FolderTrip.clock(old)
    return [d.flatMap { $0 != day || t == nil ? $0.short : nil }, t.map(FolderTrip.shown)].compactMap(\.self).joined(separator: ", ")
}
private func capital(_ s: String) -> String { s.prefix(1).uppercased() + s.dropFirst() }
/// "4\u{00a0}Harbour Road": a house number stays on the line of its street.
private func street(_ s: String) -> String { s.replacing(#/\b(\d{1,5}[a-zA-Z]?) /#) { "\($0.1)\u{00a0}" } }

/// The next booking as the top card: time, place, booking number in large type, bring, deposit and Call when known.
struct NextMomentCardView: View {
    let folder: Folder, card: MomentCard.Card, state: FolderState
    var onRead: (FolderEntry) -> Void = { _ in }
    var onPaper: (FolderMail) -> Void = { _ in }
    var openChat: ((UUID) -> Void)? = nil
    /// What the buttons of a doubtful booking do.
    var acts = CompareActs()
    /// The person says that it is done. Nil before its day.
    var onClose: (() -> Void)? = nil
    /// The card on top. Else it is what a row opens.
    var next = true
    /// The codes of this booking, which the card then shows itself.
    var tickets: CardTickets? = nil
    /// Not the first of the page, but the way there still counts. Nil: as `next`.
    var way: Bool? = nil
    /// Opens a new chat with these words in it, not sent.
    var ask: ((String) -> Void)? = nil
    /// Asks for the missing time. Nil where nothing can be changed.
    var time: ((MissingTimeOf) -> Void)? = nil
    /// On Chats and the Timetable: only what is needed now, and the rest is one tap away.
    var brief: Brief? = nil
    /// `leave`: "Leave by 10:55", where it is known.
    /// `onTicket` shows the ticket with this id.
    struct Brief { let now: Date, today: Day, leave: String, onOpen: () -> Void, onTicket: (String) -> Void }
    @Environment(\.openURL) private var open
    @Environment(\.dynamicTypeSize) private var type
    @Environment(AppModel.self) private var app
    @State private var leaving = LeaveState()
    /// The ticket that is kept for the short card.
    @State private var ticket: String?
    private var primary: FolderEntry? { state.given.first { $0.id == card.entryId } }
    private var mail: FolderMail? { primary.flatMap { state.mail($0) } }
    /// The papers of the codes on the card. The full screen of a ticket has Open paper.
    private var shown: Set<Int> { Set((tickets?.items ?? []).map(\.paperId)) }
    private var papers: [FolderMail] { card.papers.filter { !shown.contains($0) }.prefix(3).compactMap { id in state.papers.first { $0.id == id && FolderFiles.there(app.store, $0) } } }
    private var source: String {
        // The paper and its file are one thing, so they have one button.
        if let mail, shown.contains(mail.id) || papers.contains(where: { $0.id == mail.id }) { return "" }
        if primary?.message != nil, openChat != nil { return "Open the chat" }
        guard let primary, !primary.said, !primary.added, let mail else { return "" }
        return mail.isPaper ? "Open the paper" : "Open the mail"
    }
    private var dayLabel: String {
        guard type.isAccessibilitySize else { return named(card.day, .now) }
        return switch Day(.now, .current).days(to: card.day) {
        case 0: "Today"
        case 1: "Tomorrow"
        default: TripFrame.short(card.day)
        }
    }
    private func openSource() {
        guard let primary else { return }
        if let id = primary.message, let openChat { openChat(id) } else if let mail, mail.isPaper { onPaper(mail) } else { onRead(primary) }
    }
    var body: some View {
        let time = card.clock, elsewhere = Ahead.onPhone(card, .current), lost = card.cancelled, leads = way ?? next
        VStack(alignment: .leading, spacing: 6) {
            let eve = !lost && brief.map { card.day == $0.today.plus(days: 1) } == true
            if eve { Stencil("Tomorrow", Ink.text).dynamicTypeSize(...DynamicTypeSize.accessibility1) } else if brief == nil || lost || card.day != brief?.today { Stencil((lost ? "Cancelled: " : next ? "Next: " : "") + dayLabel, Ink.text).dynamicTypeSize(...DynamicTypeSize.accessibility1) }
            if let brief, !lost, !eve, card.timed { Stencil(DayList.until(card.at, brief.now), Ink.text).dynamicTypeSize(...DynamicTypeSize.accessibility1) }
            if !time.isEmpty { Text(time).font(.largeTitle).fontWeight(.heavy).strikethrough(lost).foregroundStyle(lost ? Ink.soft : Ink.text).fixedSize(horizontal: false, vertical: true) }
            missing
            if !card.before.isEmpty { Text("Was \(card.before)").voice(.body, Ink.soft).strikethrough().fixedSize(horizontal: false, vertical: true).accessibilityLabel("Before it was \(card.before)") }
            // The clock of the place is large. That of the iPhone stands beside it only where the two differ.
            let clocks = [brief == nil || !elsewhere.isEmpty ? card.zone : "", elsewhere]
            if !time.isEmpty, clocks.contains(where: { !$0.isEmpty }) { Text(clocks.filter { !$0.isEmpty }.joined(separator: ", ")).voice(.small).fixedSize(horizontal: false, vertical: true) }
            Text(card.title).voice(.title).fixedSize(horizontal: false, vertical: true)
            if !card.both.isEmpty { Text(card.both).voice(.title).fixedSize(horizontal: false, vertical: true) }
            if !Ahead.told(card).isEmpty { Text(Ahead.told(card)).voice(.body).fixedSize(horizontal: false, vertical: true) }
            if brief == nil { CompareNotes(state: state, ids: card.sources, acts: acts) }
            if brief == nil, let primary, let two = BookingCompare.card(card, state) { CompareNote(entry: primary, note: two, acts: acts) }
            if let brief, !brief.leave.isEmpty, !lost { Text(brief.leave).voice(.title).fixedSize(horizontal: false, vertical: true) }
            if brief == nil, leads, !lost, !leaving.isEmpty { LeaveLines(folder: folder, card: card, state: leaving) }
            // The short card at the largest text has its buttons before the details, so that the first one is on the screen.
            let early = brief != nil && type.isAccessibilitySize
            if early { buttons }
            // On its day, and at the largest text, the code and its button come before the details.
            let first = type.isAccessibilitySize || card.day == Day(app.folders.now(), .current)
            if let tickets, first { CardTicket(card: card, tickets: tickets, state: state, acts: acts) }
            if !card.way.isEmpty { Text(card.way).voice(.body).fixedSize(horizontal: false, vertical: true) }
            if !card.gateLine.isEmpty { Text(card.gateLine).voice(.body).fixedSize(horizontal: false, vertical: true) }
            if !card.coverLine.isEmpty { Text(card.coverLine).voice(.body).fixedSize(horizontal: false, vertical: true) }
            // The ticket below names its own traveller and seat.
            if tickets == nil, brief == nil || Leg.ways.contains(card.legType) { ForEach(card.people, id: \.self) { Text($0).voice(.body).fixedSize(horizontal: false, vertical: true) } }
            if !card.elsewhere.isEmpty { Text(card.elsewhere).voice(.strong).fixedSize(horizontal: false, vertical: true) }
            if !card.companyShown.isEmpty { Text(card.companyShown).voice(.strong).fixedSize(horizontal: false, vertical: true) }
            if !card.placeShown.isEmpty { Text(card.placeShown).voice(.body).fixedSize(horizontal: false, vertical: true) }
            if !card.address.isEmpty { Text(card.address).voice(.body).fixedSize(horizontal: false, vertical: true) }
            if !card.found.isEmpty, brief == nil { Text(card.found).voice(.small, Ink.text).fixedSize(horizontal: false, vertical: true) }
            if !card.booking.isEmpty {
                VStack(alignment: .leading, spacing: 1) {
                    Text("Booking number").voice(.smallStrong, Ink.soft)
                    Text(card.booking).font(.system(.largeTitle, design: .monospaced).weight(.bold)).foregroundStyle(Ink.text)
                        .fixedSize(horizontal: false, vertical: true)
                }
            }
            if !card.bring.isEmpty, brief == nil {
                VStack(alignment: .leading, spacing: 2) {
                    Text("Bring").voice(.smallStrong, Ink.soft)
                    ForEach(card.bring, id: \.self) { line in Text(line).voice(.strong).fixedSize(horizontal: false, vertical: true) }
                }
            }
            if !card.deposit.isEmpty, brief == nil {
                VStack(alignment: .leading, spacing: 2) {
                    Text("Deposit").voice(.smallStrong, Ink.soft)
                    Text(card.deposit).voice(.strong).fixedSize(horizontal: false, vertical: true)
                }
            }
            if !card.fuel.isEmpty, brief == nil {
                VStack(alignment: .leading, spacing: 2) {
                    Text("Fuel").voice(.smallStrong, Ink.soft)
                    Text(card.fuel).voice(.strong).fixedSize(horizontal: false, vertical: true)
                }
            }
            if !card.agreed.isEmpty, brief == nil {
                VStack(alignment: .leading, spacing: 2) {
                    Text("Agreed").voice(.smallStrong, Ink.soft)
                    ForEach(card.agreed, id: \.self) { Text($0).voice(.body).fixedSize(horizontal: false, vertical: true) }
                }
            }
            if !card.hours.isEmpty, brief == nil { Text("Opening hours: \(card.hours)").voice(.body).fixedSize(horizontal: false, vertical: true) }
            if !card.change.isEmpty, brief == nil || card.short { Text(card.change).voice(card.short ? .strong : .body, card.short ? Ink.amberText : Ink.text).fixedSize(horizontal: false, vertical: true) }
            if !card.after.isEmpty, brief == nil {
                Text("After that\(card.after)").voice(.body).fixedSize(horizontal: false, vertical: true)
                CompareNotes(state: state, ids: card.afterSources)
            }
            if let tickets, !first { CardTicket(card: card, tickets: tickets, state: state, acts: acts) }
            if !early { buttons }
        }
        .padding(14).frame(maxWidth: .infinity, alignment: .leading).card(lost ? Ink.red : next ? Ink.amber : Ink.edge, fill: lost ? Ink.redFill : next ? Ink.amberFill : Ink.surface)
        .dynamicTypeSize(...DynamicTypeSize.accessibility2)
        .accessibilityElement(children: .contain)
        .contentShape(.rect).onTapGesture { brief?.onOpen() }
        .leaving(brief == nil && leads && !lost ? folder : nil, card, $leaving)
        .task(id: card) { if brief != nil { ticket = lost ? nil : await TicketKept.ticket(card, folder, app) } }
    }

    @ViewBuilder private var missing: some View {
        if let ask = card.ask, !ask.says.isEmpty, let time { NoTime(ask: ask, large: true) { time(.init(id: card.entryId, type: card.legType, ask: ask)) } }
    }
    /// While boarding stands in the place of the time, the departure is only offered, and not on the short card.
    private var offer: MissingTime.Ask? { brief == nil && time != nil && card.ask?.says.isEmpty == true ? card.ask : nil }
    @ViewBuilder private var buttons: some View {
        let lost = card.cancelled
        let hasWay = !card.directions.isEmpty && !lost
        let hasCall = !card.phone.isEmpty, pass = lost ? nil : ticket
        let primarySource = lost || !hasWay && !hasCall && tickets == nil
        let phone = URL(string: "tel:" + card.phone.filter { $0.isASCII && ($0.isNumber || $0 == "+") })
        if hasWay || hasCall || !source.isEmpty || !card.map.isEmpty || !papers.isEmpty || onClose != nil || brief != nil || offer != nil {
            Wrap(gap: 8) {
                let lead: ((URL) -> Void) = { u in Task { await app.leave.follow(folder, card); open(MapLink.app(u)) } }
                let way = hasWay ? MapLink.directions(card.directions, leaving.plan?.by.maps ?? "drive") : nil
                if let brief, let pass { Button(TicketDesk.button(card)) { brief.onTicket(pass) }.buttonStyle(MainButton()) }
                if tickets == nil, pass == nil, let way {
                    Button("Directions") { lead(way) }.buttonStyle(MainButton()).accessibilityLabel("Directions to \(card.placeLine)")
                }
                if let brief, pass != nil { Button("Open", action: brief.onOpen).buttonStyle(OutlineButton()).accessibilityLabel("Open \(card.title)") } else if let brief, !hasWay { Button("Open", action: brief.onOpen).buttonStyle(MainButton()).accessibilityLabel("Open \(card.title)") }
                if hasCall, !hasWay, !lost, tickets == nil, brief == nil, let phone { Button("Call") { open(phone) }.buttonStyle(MainButton()).accessibilityLabel("Call \(card.phone)") }
                if primarySource, !source.isEmpty { Button(source, action: openSource).buttonStyle(MainButton()) }
                if let ask, !card.others.isEmpty { Button(card.others) { ask(card.question) }.buttonStyle(OutlineButton()).accessibilityHint("Opens a chat with the question") }
                if let onClose { Button(card.closing, action: onClose).buttonStyle(OutlineButton()).accessibilityLabel("\(card.closing): \(card.title)") }
                if tickets != nil || pass != nil, let way {
                    Button("Directions") { lead(way) }.buttonStyle(OutlineButton()).accessibilityLabel("Directions to \(card.placeLine)")
                }
                if brief == nil, hasCall, hasWay || lost || tickets != nil, let phone { Button("Call") { open(phone) }.buttonStyle(OutlineButton()).accessibilityLabel("Call \(card.phone)") }
                if brief == nil, !card.map.isEmpty, !lost, let u = MapLink.search(card.map) { Button("Map") { open(MapLink.app(u)) }.buttonStyle(OutlineButton()).accessibilityLabel("Map of \(card.map)") }
                if let offer { Button(MissingTime.add) { time?(.init(id: card.entryId, type: card.legType, ask: offer)) }.buttonStyle(OutlineButton()).accessibilityLabel(offer.spoken) }
                ForEach(papers) { p in
                    let short = PaperWords.button(p)
                    Button(PaperWords.open(p, among: papers)) { onPaper(p) }.buttonStyle(OutlineButton()).accessibilityLabel("Open \(short) \(p.subject)")
                }
                if !primarySource, !source.isEmpty { Button(source, action: openSource).buttonStyle(WordButton(color: Ink.soft)) }
            }.padding(.top, 4).padding(.bottom, 4)
        }
    }

    private func named(_ d: Day, _ now: Date) -> String {
        switch Day(now, .current).days(to: d) { case 0: "Today, " + FolderTrip.on(d); case 1: "Tomorrow, " + FolderTrip.on(d); default: FolderTrip.on(d) }
    }
}

/// What of today is past and nobody closed. It asks nothing: grey, and gone at midnight.
struct EarlierToday: View {
    let cards: [MomentCard.Card], close: ((MomentCard.Card) -> Void)?
    @Environment(\.dynamicTypeSize) private var type
    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            Stencil("Earlier today", Ink.soft)
            VStack(spacing: 0) {
                ForEach(Array(cards.enumerated()), id: \.offset) { i, c in
                    if i > 0 { Rectangle().fill(Ink.line).frame(height: 1).accessibilityHidden(true) }
                    let words = [c.time ?? c.times.joined(separator: " or "), c.title].filter { !$0.isEmpty }.joined(separator: " ")
                    let layout = type.isAccessibilitySize ? AnyLayout(VStackLayout(alignment: .leading, spacing: 8)) : AnyLayout(HStackLayout(spacing: 12))
                    layout {
                        Text(words).voice(.body, Ink.soft).fixedSize(horizontal: false, vertical: true).frame(maxWidth: .infinity, alignment: .leading)
                        if let close { Button(c.closing) { close(c) }.buttonStyle(OutlineButton(inline: true)).accessibilityLabel("\(c.closing): \(c.title)") }
                    }
                    .padding(.horizontal, 14).padding(.vertical, 10)
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading).card()
        }
    }
}

/// What is next on the journey, and what a change did to it. Without `showNext` the page has `NextMomentCardView` for what is next.
struct TripTop: View {
    let trip: FolderTrip, now: Date, acts: TripActs
    var showNext = true
    @Environment(\.dynamicTypeSize) private var type
    var body: some View {
        let next = trip.next(now), over = trip.over(now)
        VStack(alignment: .leading, spacing: 14) {
            if over, acts.open {
                VStack(alignment: .leading, spacing: 10) {
                    Text("This trip is over. If nothing more is to come, such as a refund, you can close the folder. It stays here to read.").voice(.body)
                    Button("Close folder", action: acts.close).buttonStyle(OutlineButton())
                }
                .padding(14).frame(maxWidth: .infinity, alignment: .leading).card()
            }
            if next.first == nil || showNext {
                if let first = next.first { ahead(first, next.dropFirst().first) } else if !over { Text(trip.said(now)).voice(.lead).fixedSize(horizontal: false, vertical: true) }
            }
            ForEach(Array(trip.tight(now).enumerated()), id: \.offset) { _, t in
                VStack(alignment: .leading, spacing: 6) {
                    Text("Less time between two parts").voice(.strong, Ink.amberText)
                    Text(t.words).voice(.body)
                    Text([t.arrives, t.leaves].map { $0.leg.title($0.entry.words) }.joined(separator: ", then ")).voice(.small, Ink.soft)
                }
                .padding(14).frame(maxWidth: .infinity, alignment: .leading).card(Ink.amber).accessibilityElement(children: .combine)
            }
        }
    }
    private func ahead(_ first: TripMoment, _ then: TripMoment?) -> some View {
        let s = first.stop, title = s.leg.title(s.entry.words)
        let zone = Zones.shown(first.words.hasPrefix("Lands") || first.words.hasPrefix("Arrives") ? s.leg.to.zone : s.leg.from.zone)
        return VStack(alignment: .leading, spacing: 6) {
            VStack(alignment: .leading, spacing: 6) {
                Stencil("Next: " + nextDay(first.day), Ink.text)
                Text(s.leg.type == Leg.car ? street(first.words) : first.words).voice(.lead).fontWeight(.bold)
                CompareNotes(state: trip.state, ids: [s.entry.id])
                if first.words.contains(where: \.isNumber), s.time != nil { Text(capital(zone)).voice(.small) }
                if s.leg.moves, !first.words.contains(title) { Text(title).voice(.body) }
                if s.leg.type == Leg.car { TripBranch(leg: s.leg, ends: first.ends) }
                if let then {
                    let day = then.day == first.day ? "" : ", " + named(then.day, now).replacing("Today", with: "today").replacing("Tomorrow", with: "tomorrow")
                    Text("After that\(day): \(then.words)").voice(.body)
                    CompareNotes(state: trip.state, ids: [then.stop.entry.id])
                }
            }
            // At the largest text the card is taller than the screen, and its lines must wrap rather than end in dots.
            .fixedSize(horizontal: false, vertical: true)
            .accessibilityElement(children: .combine)
            CompareButtons(state: trip.state, id: s.entry.id, acts: acts.compare)
            TripActions(trip: trip, stop: s, ends: first.ends, papers: trip.papers(s), opens: acts.paper, acts: acts, card: true)
        }
        .padding(.horizontal, 14).padding(.top, 14).padding(.bottom, 6).frame(maxWidth: .infinity, alignment: .leading).card(Ink.amber, fill: Ink.amberFill)
    }
    /// "Today", "Tomorrow" or the weekday, for the Next label at the largest text.
    private func nextDay(_ d: Day) -> String {
        guard type.isAccessibilitySize else { return named(d, now) }
        return switch Day(now, .current).days(to: d) {
        case 0: "Today"
        case 1: "Tomorrow"
        default: String(TripFrame.short(d).split(separator: " ").first ?? "")
        }
    }
}

/// The title of a day with its Add, as the day of a booking and a day with nothing planned have it.
private struct TripDayHead: View {
    let day: Day, acts: TripActs
    /// "20:55", or blank.
    var sunset = ""
    @Environment(\.dynamicTypeSize) private var type
    private var words: some View {
        VStack(alignment: .leading, spacing: 2) {
            Text(FolderTrip.on(day)).voice(.strong).accessibilityAddTraits(.isHeader)
            if !sunset.isEmpty { Text("Sunset \(sunset)").voice(.small, Ink.soft) }
        }
        .fixedSize(horizontal: false, vertical: true)
    }
    var body: some View {
        if acts.open, let addOnDay = acts.addOnDay {
            let layout = type.isAccessibilitySize ? AnyLayout(VStackLayout(alignment: .leading, spacing: 4)) : AnyLayout(HStackLayout(alignment: .firstTextBaseline, spacing: 8))
            layout {
                words.frame(maxWidth: .infinity, alignment: .leading)
                Button("Add") { addOnDay(day) }.buttonStyle(WordButton(color: Ink.redText)).accessibilityLabel("Add to \(FolderTrip.on(day))")
            }
        } else {
            words
        }
    }
}

/// One day of the journey: its bookings, and among them what the person plans, with the ways between and what goes to the maps app.
struct TripDayPart: View {
    let trip: FolderTrip?, plan: TripStops.DayPlan, town: String, acts: TripActs
    /// Which bookings show where they come from, so the same mail is said once on the screen.
    var showFrom: [Int: Bool] = [:]
    /// The time of the page.
    var clock: (Date) -> Date = { $0 }
    var body: some View { TimelineView(.everyMinute) { t in content(clock(t.date)) }.padding(.trailing, 8) }
    private func content(_ now: Date) -> some View {
        let day = plan.day, over = now > Moment(day.plus(days: 1), 0).date(Zones.of(plan.zone) ?? .current)
        return VStack(alignment: .leading, spacing: 8) {
            TripDayHead(day: day, acts: acts, sunset: over ? "" : plan.sunset().map(FolderTrip.shown) ?? "")
            DayPlanNews(plan: plan, now: now, acts: acts)
            VStack(alignment: .leading, spacing: 0) {
                if plan.items.isEmpty { Text("Nothing planned").voice(.body).padding(.trailing, 14).padding(.vertical, 8) }
                ForEach(Array(plan.items.enumerated()), id: \.offset) { i, x in
                    if i > 0 { Rule() }
                    if let way = x.way { Text(way.words).voice(.small).fixedSize(horizontal: false, vertical: true).padding(.trailing, 14).padding(.top, 10) }
                    if plan.planned { Text(x.stop == nil ? "Booked" : "Planned").voice(.small, Ink.soft).padding(.top, 10) }
                    if let s = x.stop { PlannedRow(plan: plan, stop: s, past: plan.past(x, now, .current), town: town, acts: acts) }
                    if let trip, let r = x.row {
                        TripStopRow(trip: trip, row: r, acts: acts, today: Day(now, .current), showFrom: showFrom[i] ?? true)
                            .id(r.ends ? AnyHashable("end-\(r.stop.entry.id)-\(day.iso)") : AnyHashable(FolderSpot.Part.entry(r.stop.entry.id)))
                    }
                }
            }
            .padding(.leading, 14).padding(.vertical, 6).frame(maxWidth: .infinity, alignment: .leading).card()
            if !over { TripRoutes(routes: plan.routes(now, .current, most: MapLink.most, town: town), day: day) }
            DayPlanPart(plan: plan, now: now, acts: acts, town: town, stops: trip?.stops ?? [])
        }
        // A list offers a long day less than it needs at the largest text, and the lines of a stop would then stand on each other.
        .fixedSize(horizontal: false, vertical: true)
    }
}

/// What is left of a day for the maps app: one button, or more where a train is between or one link does not take all.
private struct TripRoutes: View {
    let routes: [TripStops.Route], day: Day
    @Environment(\.openURL) private var open
    var body: some View {
        ForEach(Array(routes.enumerated()), id: \.offset) { _, r in
            if let u = MapLink.route(r.places, from: r.from, r.by) {
                let label = r.label(routes.count == 1)
                Button(label) { open(MapLink.app(u)) }.buttonStyle(OutlineButton()).accessibilityLabel("\(label), \(FolderTrip.on(day))")
            }
        }
    }
}

/// A place that the person plans to go to. **Edit** moves it, times it or takes it out.
private struct PlannedRow: View {
    let plan: TripStops.DayPlan, stop: PlannedStop, past: Bool, town: String, acts: TripActs
    @Environment(\.openURL) private var open
    var body: some View {
        let ink = past ? Ink.soft : Ink.text
        VStack(alignment: .leading, spacing: 0) {
            VStack(alignment: .leading, spacing: 3) {
                if stop.about != nil { Text("about \(stop.mark.about)").voice(.lead, ink).fontWeight(.bold) }
                Text(stop.name).voice(.strong, ink)
                if !stop.address.isEmpty { Text(stop.address).voice(.body, ink) }
            }
            .fixedSize(horizontal: false, vertical: true).padding(.vertical, 6).padding(.trailing, 14).frame(maxWidth: .infinity, minHeight: 48, alignment: .leading).accessibilityElement(children: .combine)
            if !past { StopSource(stop: stop, day: plan.day).padding(.trailing, 14) }
            let way = past ? nil : MapLink.directions(TripStops.search(stop, town), "")
            if way != nil || acts.planned != nil {
                Wrap(gap: 12) {
                    if let way { Button("Directions") { open(MapLink.app(way)) }.buttonStyle(WordButton(color: Ink.redText)).frame(minHeight: 48).accessibilityLabel("Directions to \(stop.name)") }
                    if let edit = acts.planned { Button("Edit") { edit(plan, stop) }.buttonStyle(WordButton(color: Ink.text)).frame(minHeight: 48).accessibilityLabel("Edit \(stop.name)") }
                }
                .padding(.trailing, 14)
            }
        }
    }
}

/// The time of a planned stop, which can stay open.
struct AboutTime: View {
    @Binding var about: String
    private static let gregorian = Calendar(identifier: .gregorian)
    var body: some View {
        Toggle("Set a time", isOn: Binding { !about.isEmpty } set: { about = $0 ? "12:00" : "" }).tint(Ink.button).frame(minHeight: 48)
        if let m = FolderTrip.clock(about) {
            DatePicker("About", selection: Binding {
                Self.gregorian.date(from: DateComponents(year: 2000, month: 1, day: 1, hour: m / 60, minute: m % 60)) ?? .now
            } set: { d in
                let c = Self.gregorian.dateComponents([.hour, .minute], from: d)
                about = FolderTrip.shown((c.hour ?? 0) * 60 + (c.minute ?? 0))
            }, displayedComponents: .hourAndMinute).datePickerStyle(.row).tint(Ink.redText).frame(minHeight: 48)
        }
    }
}

/// The day of a planned stop. The days of a trip are few, so they are a menu, which closes with the choice. A calendar takes one more tap to
/// close before **Save** works.
private struct StopDay: View {
    let days: ClosedRange<Day>
    @Binding var day: Day
    @Environment(\.dynamicTypeSize) private var type
    var body: some View {
        let n = days.lowerBound.days(to: days.upperBound)
        if n <= 31 {
            let layout = type.isAccessibilitySize ? AnyLayout(VStackLayout(alignment: .leading, spacing: 4)) : AnyLayout(HStackLayout(spacing: 8))
            layout {
                Text("Day").voice(.body).accessibilityHidden(true).frame(maxWidth: type.isAccessibilitySize ? nil : .infinity, alignment: .leading)
                Menu {
                    Picker("Day", selection: $day) { ForEach(0...n, id: \.self) { i in let d = days.lowerBound.plus(days: i); Text(FolderTrip.on(d)).tag(d) } }
                } label: {
                    HStack(spacing: 6) { Text(FolderTrip.on(day)).voice(.strong, Ink.redText).multilineTextAlignment(.leading); Image(systemName: "chevron.up.chevron.down").foregroundStyle(Ink.redText) }
                        .fixedSize(horizontal: false, vertical: true).frame(minHeight: 48).contentShape(.rect)
                }
                .accessibilityLabel("Day, \(FolderTrip.on(day))")
            }
        } else {
            DatePicker("Day", selection: Binding { Moment(day, 720).date(.current) } set: { day = Day($0, .current) }, in: Moment(days.lowerBound, 0).date(.current)...Moment(days.upperBound, 1_439).date(.current), displayedComponents: .date)
                .datePickerStyle(.row).tint(Ink.redText).frame(minHeight: 48)
        }
    }
}

/// What the person says of a planned stop: a new one, or `stop` with what it has. `days` are those it can move to; without them the day is not asked.
struct StopForm: View {
    let days: ClosedRange<Day>?, save: (_ name: String, _ address: String, _ day: Day, _ about: String) -> Void
    @State private var name: String
    @State private var address: String
    @State private var day: Day
    @State private var about: String
    init(stop: PlannedStop? = nil, day: Day, days: ClosedRange<Day>? = nil, save: @escaping (String, String, Day, String) -> Void) {
        self.days = days; self.save = save
        _name = State(initialValue: stop?.name ?? ""); _address = State(initialValue: stop?.address ?? ""); _day = State(initialValue: day); _about = State(initialValue: stop?.mark.about ?? "")
    }
    var body: some View {
        HintField(name: "Name", hint: "Lighthouse, market, viewpoint", text: $name)
        HintField(name: "Address (optional)", hint: "Street, number, town", text: $address)
        if let days { StopDay(days: days, day: $day) }
        AboutTime(about: $about)
        Button("Save") { save(name, address, day, about) }.buttonStyle(MainButton()).disabled(name.isBlank)
    }
}

/// What the person changes on a planned stop.
struct StopSheet: View {
    let stop: PlannedStop, days: ClosedRange<Day>
    /// Its place among the others and **Take it out**, each done at once and with Undo.
    var more: [Choice] = []
    let save: (String, String, Day, String) -> Void
    @Environment(\.dismiss) private var dismiss
    var body: some View {
        SheetPage(title: "Change the place") {
            StopForm(stop: stop, day: stop.day, days: days) { dismiss(); save($0, $1, $2, $3) }
            ForEach(more) { c in Button(c.label) { dismiss(); c.act() }.buttonStyle(OutlineButton()) }
        }
    }
}

/// Gaps in the folder, said once: a night without a stay, a hop without a way. A night has **I have a place**; a hop has no button yet.
struct TripGapsPanel: View {
    let gaps: [TripGap], open: Bool, hide: (TripGap) -> Void
    var missing: [TripTickets.Missing] = []
    var addMissing: ((TripTickets.Missing) -> Void)? = nil
    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            Stencil("Not booked yet", Ink.text).dynamicTypeSize(...DynamicTypeSize.accessibility1)
            ForEach(Array(gaps.enumerated()), id: \.offset) { i, g in
                if i > 0 { Rule() }
                VStack(alignment: .leading, spacing: 6) {
                    Text(TripFrameLine.nbsp(g.words)).voice(.body).fixedSize(horizontal: false, vertical: true)
                    if g.canHide, open { Button("I have a place") { hide(g) }.buttonStyle(OutlineButton()).fixedSize(horizontal: false, vertical: true).accessibilityLabel("I have a place: \(g.words)") }
                }
            }
            ForEach(Array(missing.enumerated()), id: \.offset) { i, m in
                if i > 0 || !gaps.isEmpty { Rule() }
                let words = TripTickets.line(m)
                VStack(alignment: .leading, spacing: 6) {
                    Text(TripFrameLine.nbsp(words)).voice(.body).fixedSize(horizontal: false, vertical: true)
                    if open, let addMissing { Button("Add it") { addMissing(m) }.buttonStyle(OutlineButton()).fixedSize(horizontal: false, vertical: true).accessibilityLabel("Add it: \(words)") }
                }
            }
        }
        .padding(14).frame(maxWidth: .infinity, alignment: .leading).card(Ink.amber)
    }
}

private struct TripStopRow: View {
    let trip: FolderTrip, row: TripRow, acts: TripActs, today: Day
    var showFrom = true
    /// Nobody writes the time of what is over.
    private var ask: MissingTime.Ask? { row.ends || acts.time == nil || s.day < today ? nil : MissingTime.of(s, trip.state) }
    private var s: Stop { row.stop }
    private var l: Leg { s.leg }
    var body: some View { if row.ends, l.type == Leg.car || l.type == Leg.stay, !l.cancelled { back } else { booking } }
    /// The return of a car or the check-out of a stay, which one goes and looks for: its time and one word, and a tap has the rest, with **Call**.
    private var back: some View {
        Button { acts.returns(s.entry) } label: {
            HStack(spacing: 8) {
                VStack(alignment: .leading, spacing: 2) {
                    Text([s.endTime.map(FolderTrip.shown) ?? "", l.type == Leg.stay ? "Check out" : "Return the car"].filter { !$0.isEmpty }.joined(separator: " ")).voice(.body)
                    CompareNotes(state: trip.state, ids: [s.entry.id])
                }
                .fixedSize(horizontal: false, vertical: true).frame(maxWidth: .infinity, alignment: .leading)
                Image(systemName: "chevron.right").font(.system(size: 14, weight: .semibold)).foregroundStyle(Ink.soft).accessibilityHidden(true)
            }
            .multilineTextAlignment(.leading).padding(.trailing, 14).frame(maxWidth: .infinity, minHeight: 48, alignment: .leading).contentShape(.rect)
        }
        .buttonStyle(.plain).accessibilityElement(children: .combine).accessibilityHint("Opens the time, the place and the telephone")
    }
    @ViewBuilder private var booking: some View {
        let manual = s.entry.said || s.entry.added
        VStack(alignment: .leading, spacing: 0) {
            let ask = ask, asks = { (a: MissingTime.Ask) in acts.time?(.init(id: s.entry.id, type: l.type, ask: a)) }
            if let ask, !ask.says.isEmpty { NoTime(ask: ask) { asks(ask) }.padding(.top, 8).padding(.trailing, 14) }
            Button {
                if manual { if acts.open { acts.fix?(s.entry) } }
                else { acts.read(s.entry) }
            } label: {
                words.multilineTextAlignment(.leading).padding(.trailing, 14).frame(maxWidth: .infinity, minHeight: 48, alignment: .leading).contentShape(.rect)
            }
            .buttonStyle(.plain)
            .disabled(manual && (!acts.open || acts.fix == nil))
            .accessibilityElement(children: .combine)
            .accessibilityHint(manual ? (acts.open ? "Edits this entry" : "") : "Opens its mail")
            CompareButtons(state: trip.state, id: s.entry.id, acts: CompareActs(keep: acts.compare.keep, fix: acts.compare.fix, edits: true))
            TripActions(trip: trip, stop: s, ends: row.ends, papers: row.ends || l.cancelled ? [] : trip.papers(s), acts: acts, cancelled: l.cancelled, today: today,
                        onTime: ask.flatMap { a in a.says.isEmpty ? { asks(a) } : nil }).padding(.trailing, 4)
        }
    }
    private var words: some View {
        let title = l.title(s.entry.words), stay = l.type == Leg.stay, car = l.type == Leg.car
        let time = (row.ends ? s.endTime : s.time).map(FolderTrip.shown), zone = row.ends ? Zones.shown(l.last.zone) : MissingTime.zone(s), old = row.ends || l.cancelled ? "" : s.before
        let ink = l.cancelled ? Ink.soft : Ink.text
        // Boarding is all that is known of the time, so it stands in its place.
        let boards = row.ends || l.cancelled ? nil : s.boards
        let shown = time.map { (row.ends ? "By " : stay ? "From " : "") + $0 } ?? boards.map { "Boarding \(FolderTrip.shown($0))" }
        return VStack(alignment: .leading, spacing: 3) {
            if l.cancelled { Text("Cancelled").voice(.strong, Ink.amberText) }
            if let shown {
                Wrap(gap: 8) {
                    Text(shown).voice(.lead, ink).fontWeight(.bold).strikethrough(l.cancelled)
                    if !old.isEmpty { let o = was(old, s.day); Text("Was \(o)").voice(.small, Ink.soft).strikethrough().accessibilityLabel("Was \(o)") }
                    Text(zone).voice(.small, Ink.soft)
                }
            }
            Text(row.ends ? car ? street(l.giveBack()) : "Check out: \(l.name.isEmpty ? title : l.name)" : car ? street(l.pickUp()) : stay ? "Check in: \(l.name.isEmpty ? title : l.name)" : title).voice(.strong, ink)
            CompareNotes(state: trip.state, ids: [s.entry.id], acts: CompareActs())
            if !row.ends, !s.coverLine.isEmpty { Text(s.coverLine).voice(.body) }
            if car {
                TripBranch(leg: l, ends: row.ends)
            } else if l.moves {
                let where_ = [l.from.known ? "From \(l.from.shown)" : "", more(l.from, l.type)].filter { !$0.isEmpty }.joined(separator: ", ")
                if !where_.isEmpty { Text(capital(where_)).voice(.body) }
                if !l.boards.isEmpty, boards == nil, !l.cancelled { Text("Boarding \(l.boards)").voice(.body) }
                if !l.closes.isEmpty, !l.cancelled { Text("Gate closes \(l.closes)").voice(.body) }
                if !l.cancelled { lands }
            } else if !row.ends {
                if !l.from.shown.isEmpty, l.from.shown != l.name { Text(l.from.shown).voice(.body) }
                if let t = s.endTime, !stay, !car { Text("Until \(FolderTrip.shown(t))").voice(.body) }
            }
            if !l.moves, !car { let a = row.ends && !l.last.address.isEmpty ? l.last.address : l.from.address; if !a.isEmpty { Text(a).voice(.body) } }
            if !row.ends {
                if !l.booking.isEmpty { BookingChips(booking: l.booking) }
                let who = l.people.map { p in [p.name, p.seat.isEmpty ? "" : "seat\u{00a0}\(p.seat)"].filter { !$0.isEmpty }.joined(separator: ", ") }.joined(separator: "; ")
                if !who.isEmpty { Text(who).voice(.small, Ink.soft) }
            }
            let fromText = trip.from(s)
            if showFrom, !fromText.isEmpty { Text(fromText).voice(.small, Ink.soft) }
            if s.entry.mine, !s.entry.said, !s.entry.added { Text(MissingTime.wrote(s.entry) ? MissingTime.wrote : "You wrote this").voice(.small, Ink.soft) }
        }
        .padding(.vertical, 6)
    }
    @ViewBuilder private var lands: some View {
        let word = l.type == Leg.flight ? "Lands" : "Arrives", to = [l.to.known ? "in \(l.to.shown)" : "", more(l.to, l.type)].filter { !$0.isEmpty }.joined(separator: ", ")
        if let t = s.endTime {
            let other = s.endDay.flatMap { $0 != s.day ? "\(FolderTrip.on($0)), " : nil } ?? ""
            Wrap(gap: 8) {
                Text("\(word) \(other)\(FolderTrip.shown(t)) \(to)".trimmingCharacters(in: .whitespaces)).voice(.body)
                if !s.endBefore.isEmpty { let o = was(s.endBefore, s.endDay ?? s.day); Text(o).voice(.body, Ink.soft).strikethrough().accessibilityLabel("Before it was \(o)") }
                Text(Zones.shown(l.to.zone)).voice(.small, Ink.soft)
            }
            if s.endDay == nil { Text("The mail does not say on which day.").voice(.small, Ink.soft) }
        } else if !s.endBefore.isEmpty {
            Text("The newer mail does not say when it arrives. Before the change it was \(was(s.endBefore, s.day)).").voice(.small, Ink.soft)
        } else if !to.isEmpty {
            Text("To " + (to.hasPrefix("in ") ? String(to.dropFirst(3)) : to)).voice(.body)
        }
    }
}

/// The tickets, the map and the phone of a place. The tickets open without a connection. The map and the phone are in other apps, which may
/// need one.
private struct TripActions: View {
    var trip: FolderTrip? = nil
    let stop: Stop
    var ends = false
    var papers: [FolderMail] = []
    var opens: (FolderMail) -> Void = { _ in }
    var acts: TripActs? = nil
    var cancelled = false
    /// In the NEXT card the actions are buttons; in the timetable they are words.
    var card = false
    var today: Day? = nil
    /// The time is missing, and boarding stands in its place.
    var onTime: (() -> Void)? = nil
    @Environment(\.openURL) private var open
    @Environment(\.dynamicTypeSize) private var type
    @Environment(AppModel.self) private var app
    /// The rows of the days end with **Edit**.
    private var edit: ((FolderEntry) -> Void)? { card || acts?.open != true ? nil : acts?.fix }
    private var there: [FolderMail] { papers.filter { FolderFiles.there(app.store, $0) } }
    var body: some View {
        if stop.leg.type == Leg.car { TripRentalActions(trip: trip, stop: stop, ends: ends, acts: acts, cancelled: cancelled, card: card, today: today) } else { places }
    }
    @ViewBuilder private var places: some View {
        let l = stop.leg, at = ends ? l.last : l.from
        let place = placeText(l, at)
        let canOpenChat = sHasChat && acts?.openChat != nil
        let canOpenMail = !stop.entry.said && !stop.entry.added && stop.entry.mail > 0 && acts != nil
        if !place.isEmpty || (!cancelled && !at.phone.isEmpty) || !there.isEmpty || canOpenChat || canOpenMail || edit != nil {
            if card {
                if type.isAccessibilitySize {
                    VStack(spacing: 8) { buttons(place, at, canOpenChat, canOpenMail) }.padding(.bottom, 8)
                } else {
                    ViewThatFits(in: .horizontal) {
                        HStack(spacing: 8) { buttons(place, at, canOpenChat, canOpenMail) }
                        VStack(spacing: 8) { buttons(place, at, canOpenChat, canOpenMail) }
                    }
                    .padding(.bottom, 8)
                }
            } else {
                Wrap(gap: 12) { buttons(place, at, canOpenChat, canOpenMail) }
            }
        }
    }
    /// A real button in the NEXT card, a word in the rows of the timetable.
    @ViewBuilder private func button(_ title: String, label: String? = nil, _ run: @escaping () -> Void) -> some View {
        if card {
            Button(title, action: run).buttonStyle(OutlineButton()).accessibilityLabel(label ?? title)
        } else {
            Button(title, action: run).buttonStyle(WordButton(color: Ink.text)).frame(minHeight: 48).accessibilityLabel(label ?? title)
        }
    }
    @ViewBuilder private func buttons(_ place: String, _ at: TripSpot, _ canOpenChat: Bool, _ canOpenMail: Bool) -> some View {
        ForEach(there.prefix(3)) { p in
            let short = PaperWords.button(p)
            button(PaperWords.open(p, among: there), label: "Open \(short) \(p.subject)") { (acts?.paper ?? opens)(p) }
        }
        if !place.isEmpty, let u = MapLink.search(place) { button("Map", label: "Map of \(place)") { open(MapLink.app(u)) } }
        if !cancelled, !at.phone.isEmpty, let u = URL(string: "tel:" + at.phone.filter { $0.isASCII && $0.isNumber || $0 == "+" }) {
            button("Call", label: "Call \(at.phone)") { open(u) }
        }
        if let msgId = stop.entry.message, let openChat = acts?.openChat {
            button("Open the chat") { openChat(msgId) }
        } else if canOpenMail, let acts, !there.prefix(3).contains(where: { $0.id == stop.entry.mail }) {
            button(trip?.paper(stop) == true ? "Open the paper" : "Open the mail") { acts.read(stop.entry) }
        }
        if let onTime { button(MissingTime.add, label: MissingTime.of(stop)?.spoken, onTime) }
        if let edit { button("Edit", label: MissingTime.edit(stop.leg, stop.entry.words)) { edit(stop.entry) } }
    }
    private func placeText(_ l: Leg, _ at: TripSpot) -> String {
        if cancelled { return "" }
        if l.moves {
            guard l.from.known else { return "" }
            return TripFrame.stop(l.type, at)
        }
        guard !at.address.isEmpty || !at.name.isEmpty else { return "" }
        var seen: [String] = []
        for s in [l.name, at.address.isEmpty ? at.name : at.address] where !s.isEmpty && !seen.contains(s) { seen.append(s) }
        return seen.joined(separator: ", ")
    }
    private var sHasChat: Bool { stop.entry.message != nil }
}

/// A rental's opening hours, and where its address came from when no mail gave it. The street is in the line above.
private struct TripBranch: View {
    let leg: Leg, ends: Bool
    var body: some View {
        let b = leg.branch(ends), found = RentalBranch.found(b)
        if !ends, !b.hours.isEmpty { Text("Opening hours: \(b.hours)").voice(.body).fixedSize(horizontal: false, vertical: true) }
        if !found.isEmpty { Text(found).voice(.small, Ink.text).fixedSize(horizontal: false, vertical: true) }
    }
}

/// A rental has its mail, and Directions to the branch's address as the main one. On its day also the telephone of the branch, which is in
/// Numbers before. No map of a town. In the days **Edit** comes last.
private struct TripRentalActions: View {
    let trip: FolderTrip?, stop: Stop, ends: Bool, acts: TripActs?, cancelled: Bool, card: Bool, today: Day?
    @Environment(\.openURL) private var open
    var body: some View {
        let to = cancelled ? "" : stop.leg.directions(ends), spoken = "Directions to \(stop.leg.desk(ends))"
        let chat: (() -> Void)? = stop.entry.message.flatMap { id in acts?.openChat.map { o in { o(id) } } }
        let mail: (() -> Void)? = !stop.entry.said && !stop.entry.added && stop.entry.mail > 0 ? acts.map { a in { a.read(stop.entry) } } : nil
        let source = chat != nil ? "Open the chat" : mail != nil ? (trip?.paper(stop) == true ? "Open the paper" : "Open the mail") : ""
        let go: () -> Void = { if let u = MapLink.directions(to, "drive") { open(MapLink.app(u)) } }
        if card {
            if !source.isEmpty || !to.isEmpty {
                ActionPair {
                    if let run = chat ?? mail { Button(source, action: run).buttonStyle(OutlineButton()) }
                } main: {
                    if !to.isEmpty { Button("Directions", action: go).buttonStyle(MainButton()).accessibilityLabel(spoken) }
                }
                .padding(.top, 4).padding(.bottom, 8)
            }
        } else if !source.isEmpty || !to.isEmpty || acts?.open == true {
            let phone = cancelled || today != (ends ? stop.endDay : stop.day) ? "" : stop.leg.branch(ends).phone
            Wrap(gap: 12) {
                if let run = chat ?? mail { Button(source, action: run).buttonStyle(WordButton(color: Ink.text)).frame(minHeight: 48) }
                if !to.isEmpty { Button("Directions", action: go).buttonStyle(WordButton(color: Ink.redText)).frame(minHeight: 48).accessibilityLabel(spoken) }
                if !phone.isEmpty, let u = URL(string: "tel:" + phone.filter { $0.isASCII && $0.isNumber || $0 == "+" }) {
                    Button("Call") { open(u) }.buttonStyle(WordButton(color: Ink.text)).frame(minHeight: 48).accessibilityLabel("Call \(phone)")
                }
                if let acts, acts.open, let fix = acts.fix {
                    Button("Edit") { fix(stop.entry) }.buttonStyle(WordButton(color: Ink.text)).frame(minHeight: 48).accessibilityLabel(MissingTime.edit(stop.leg, stop.entry.words))
                }
            }
        }
    }
}

/// The bookings that the page of the calendar opens with.
struct TripAdd: Identifiable {
    let id = UUID()
    let stops: [Stop]
}

/// The bookings for the calendar: what goes in, with the same checks as the calendar tool of a chat, and one yes before anything is added.
struct TripCalendar: View {
    let stops: [Stop]
    @Environment(AppModel.self) private var app
    @Environment(\.dismiss) private var dismiss
    @AccessibilityFocusState private var focus: Bool
    @State private var plan: EventPlan?
    @State private var call: Arguments?
    @State private var fault = ""
    @State private var done = ""
    @State private var out = ""
    @State private var made: [String] = []
    @State private var busy = false

    var body: some View {
        SheetPage(title: "Add to your calendar") {
            if !out.isEmpty { Text(out).voice(.body) } else if !done.isEmpty {
                Text(done).voice(.body)
                if !made.isEmpty { Button("Take them out again") { Task { await takeBack() } }.buttonStyle(OutlineButton()) }
                Button("Done") { dismiss() }.buttonStyle(MainButton())
            } else if !fault.isEmpty {
                Text(fault).voice(.body)
                Button("Close") { dismiss() }.buttonStyle(OutlineButton())
            } else if let plan {
                VStack(alignment: .leading, spacing: 0) {
                    Text(plan.title).voice(.strong).fixedSize(horizontal: false, vertical: true).accessibilityFocused($focus).padding([.horizontal, .top], 14)
                    EventPlanView(plan: plan)
                }
                .card()
                ActionPair {
                    Button("Not now") { dismiss() }.buttonStyle(OutlineButton())
                } main: {
                    Button(plan.yes) { Task { await add(plan) } }.buttonStyle(MainButton()).disabled(busy || !plan.ready)
                }
            }
        }
        .task { await look() }
    }
    private func look() async {
        guard plan == nil, let a = TripEvents.arguments(stops) else { return }
        do { let p = try EventPlan(a, there: CalendarRead.there(off: app.settings.calendarsOff)); p.into = await Phone.calendarName(); plan = p; await p.look() } catch { fault = error.localizedDescription }
    }
    private func add(_ p: EventPlan) async {
        guard let settled = p.add() else { return }
        busy = true
        defer { busy = false }
        call = settled
        do { done = try await Phone.addEvents(settled) { made = $0 } } catch { fault = error.localizedDescription }
    }
    private func takeBack() async {
        let n = made.count
        let gone = await Phone.takeBack(made, call: call)
        out = if let gone, gone.count < n { EventPlan.out(but: call.map { Phone.stays(made, gone, $0) } ?? []) } else { gone != nil ? n == 1 ? "The event is out of your calendar again." : "The \(n) events are out of your calendar again." : "Caboose may not change the calendar any more. Take them out there." }
        made = []
    }
}

/// "Booking" with its numbers as chips: a tap copies one, a hold opens its sheet. The rest of the booking's numbers are in Numbers.
private struct BookingChips: View {
    let booking: String
    @Environment(\.chipState) private var chips
    @Environment(\.numberHold) private var hold
    var body: some View {
        let all = booking.components(separatedBy: ", ").filter { !$0.isBlank }
        Wrap(gap: 6) {
            Text("Booking").voice(.small, Ink.soft)
            ForEach(all, id: \.self) { b in
                if let chips {
                    NumberChip(words: b, chips: chips).onTapGesture { chips.copy(b) }
                        .onLongPressGesture { chips.held = b; hold?(NumberHeld(words: b, kind: "Booking")) }
                } else { Text(b).voice(.small, Ink.soft) }
            }
        }
        .accessibilityElement(children: .combine).accessibilityLabel("Booking \(booking)")
        .accessibilityActions { if let chips { ForEach(all, id: \.self) { b in Button(Chips.copy(b)) { chips.copy(b) } } } }
    }
}
