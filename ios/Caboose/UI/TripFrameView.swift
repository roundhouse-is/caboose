import SwiftUI

/// The frame on top of a trip: where, when and who, each with where it comes from. See "Each part of the frame" in
/// docs/design/trip-folder.md.
struct TripFrameLine: View {
    let frame: TripFrame, today: Day, open: Bool
    /// Stops that a booking brought in, with their receipt, until the page is left.
    let receipts: [(key: String, words: String)]
    /// Which calendars were not read, and why.
    var missed: [String] = []
    /// Where in the trip it is: the line and the stop of today. Blank for a month and without days.
    var phase = TripPhase(name: "", line: "", place: "")
    let undo: (String) -> Void, change: () -> Void, answer: (TripAsk, Bool) -> Void
    @Environment(\.dynamicTypeSize) private var type

    private var heard: String {
        let line = phase.line.isEmpty ? Self.startsIn(frame.soon(today)) : phase.line
        let soon = frame.soon(today).isEmpty && phase.line.isEmpty ? "" : line.prefix(1).lowercased() + line.dropFirst() + (phase.place.isEmpty ? "" : ", \(phase.place)")
        return [frame.places.isEmpty ? "Trip to a place not known yet" : "Trip to \(frame.places)", frame.heard, soon].filter { !$0.isEmpty }.joined(separator: ", ") + "." + (frame.days.isEmpty ? "" : " \(frame.days).")
    }

    var body: some View {
        let towns = frame.towns, soon = frame.soon(today), big = type.isAccessibilitySize
        VStack(alignment: .leading, spacing: 6) {
            VStack(alignment: .leading, spacing: 4) {
                Stencil("Your trip", Ink.soft)
                // At the largest text each stop has a line of its own, so no name is broken.
                if towns.count > 1 && big { ForEach(Array(towns.enumerated()), id: \.offset) { _, t in Text(t).voice(.title) } }
                else { Text(frame.places.isEmpty ? "Where to is not known yet" : frame.places).voice(.title) }
                if !frame.spoken.isEmpty {
                    if big, let a = frame.first, let b = frame.last, a != b, !frame.month { Text(TripFrame.short(a) + " to").voice(.body); Text(TripFrame.short(b)).voice(.body) }
                    else { Text(frame.spoken).voice(.body) }
                } else { Text("The days are not known yet").voice(.body) }
                if !phase.line.isEmpty {
                    Text(phase.line).voice(.body)
                    if !phase.place.isEmpty { Text(phase.place).voice(.strong) }
                } else if !soon.isEmpty { Text(TripFrameLine.startsIn(soon)).voice(.body) }
                if !frame.days.isEmpty, !TripFrameLine.fromBooking(frame.days) { Text(TripFrameLine.nbsp(frame.days)).voice(.small) }
            }
            .fixedSize(horizontal: false, vertical: true)
            .accessibilityElement(children: .ignore).accessibilityLabel(heard)
            ForEach(frame.stops.filter(\.cancelled), id: \.key) { t in
                Text("\(t.place). All bookings here are cancelled").voice(.body, Ink.soft).strikethrough().fixedSize(horizontal: false, vertical: true)
            }
            if !frame.who.isEmpty { Text(frame.whoLine).voice(.body).fixedSize(horizontal: false, vertical: true) }
            if open, !receipts.isEmpty {
                VStack(alignment: .leading, spacing: 8) {
                    ForEach(receipts, id: \.key) { r in
                        // The note says what came in and from where once; the button names the stop it takes back.
                        let place = frame.stops.first { $0.key == r.key }?.place ?? ""
                        let label = place.isEmpty ? "Undo" : "Undo \(place)"
                        if big {
                            Text(TripFrameLine.nbsp(r.words)).voice(.body).fixedSize(horizontal: false, vertical: true)
                            Button(label) { undo(r.key) }.buttonStyle(OutlineButton()).accessibilityLabel("Undo: \(r.words)")
                        } else {
                            HStack(alignment: .center, spacing: 8) {
                                Text(TripFrameLine.nbsp(r.words)).voice(.body).fixedSize(horizontal: false, vertical: true).frame(maxWidth: .infinity, alignment: .leading)
                                Button(label) { undo(r.key) }.buttonStyle(OutlineButton(inline: true)).accessibilityLabel("Undo: \(r.words)")
                            }
                        }
                    }
                }
                .padding(.top, 6)
            }
            ForEach(frame.compare, id: \.self) { c in Text("Compare. \(c.words)").voice(.body, Ink.amberText).fixedSize(horizontal: false, vertical: true).padding(.top, 4) }
            ForEach(missed, id: \.self) { m in Text(WrapWords.hostBreaks(m)).voice(.body, Ink.amberText).fixedSize(horizontal: false, vertical: true).padding(.top, 4).accessibilityLabel(m) }
            if open {
                ForEach(frame.asks, id: \.self) { a in
                    Text(a.words).voice(.body).fixedSize(horizontal: false, vertical: true).padding(.top, 4)
                    Pair {
                        Button("No") { answer(a, false) }.buttonStyle(OutlineButton())
                        Button("Yes") { answer(a, true) }.buttonStyle(MainButton())
                    }
                }
                Button("Change the trip", action: change).buttonStyle(OutlineButton()).fixedSize(horizontal: false, vertical: true).padding(.top, 8)
            }
        }
        .padding(14).frame(maxWidth: .infinity, alignment: .leading).card()
    }

    /// "Starts in 3 days" or "Starts tomorrow"; "Day 2 of 8" as it is.
    /// A day and its month stay on one line: "mail of 4 Dec" never breaks before "Dec".
    static func nbsp(_ s: String) -> String { s.replacingOccurrences(of: #"(\d) (Jan|Feb|Mar|Apr|May|Jun|Jul|Aug|Sep|Oct|Nov|Dec)"#, with: "$1\u{00A0}$2", options: .regularExpression) }
    static func startsIn(_ soon: String) -> String { soon.hasPrefix("Day") ? soon : "Starts \(soon)" }
    /// True when the source of the frame's days is a booking whose own row already names it.
    static func fromBooking(_ s: String) -> Bool { s.contains(" mail of ") || s == "You added this" }
}

/// Change the trip: the stops with their days, the days of the trip and who travels. What the person sets here stays.
struct TripFrameSheet: View {
    let frame: TripFrame, data: TripData, today: Day
    let save: (TripData) -> Void
    @Environment(\.dismiss) private var dismiss
    @Environment(\.dynamicTypeSize) private var type

    /// One stop as the sheet edits it. `key` is the stop of the bookings it was, empty for one of the person or the line.
    private struct Edit: Identifiable { let id = UUID(); var place: String, from: String, to: String, source: String, key = "", touched = false, fault = "" }
    @State private var edits: [Edit] = []
    @State private var dropped: [String] = []
    @State private var first = ""
    @State private var last = ""
    @State private var who = ""
    @State private var town = ""
    @State private var townFrom = ""
    @State private var townTo = ""
    @State private var ready = false
    /// The day picker that is open, by its key.
    @State private var open: String?
    /// The stop the person asked to remove; it asks first.
    @State private var removing: Edit.ID?
    /// Why Add did not add the stop.
    @State private var fault = ""
    /// Why the last day was not taken: it lies before the first.
    @State private var daysFault = ""

    private static let calendar: Calendar = { var c = Calendar(identifier: .gregorian); c.timeZone = .current; return c }()
    private func date(_ value: String, _ fallback: Day?, _ set: @escaping (String) -> Void) -> Binding<Date> {
        let d = FolderCheck.date(value) ?? fallback ?? today
        return Binding { Self.calendar.date(from: DateComponents(year: d.year, month: d.month, day: d.day, hour: 12)) ?? .now } set: { set(Day($0, .current).iso) }
    }
    /// The leave day picked for an existing stop. One before arrive is refused and keeps `currentTo`.
    nonisolated static func stopLeave(from: String, day: String, currentTo: String) -> (to: String, fault: String) {
        if let problem = TripKind.stopFault(from: from, to: day) { return (currentTo, problem) }
        return (day, "")
    }
    /// The last day that the person picked. One before the first day is not taken: the field says so.
    private func setLast(_ day: String) {
        let start = first.isEmpty && !frame.month ? (frame.first?.iso ?? "") : first
        if let problem = TripKind.daysFault(first: start, last: day) { daysFault = problem; AccessibilityNotification.Announcement(problem).post(); return }
        daysFault = ""; last = day
        if first.isEmpty { first = frame.first.map { min($0.iso, day) } ?? day }
    }
    private func days(_ a: String, _ b: String) -> String {
        guard let x = FolderCheck.date(a) else { return "No days yet" }
        return TripFrame.span(x, FolderCheck.date(b) ?? x, today)
    }
    private func field(_ label: String, _ text: Binding<String>, prompt: String? = nil) -> some View {
        TextField(label, text: text, prompt: Text(prompt ?? label).foregroundStyle(Ink.faint), axis: .vertical).voice(.body)
            .lineLimit(1...4).fixedSize(horizontal: false, vertical: true).padding(.horizontal, 12).padding(.vertical, 10).frame(minHeight: 48, alignment: .leading)
            .background(Ink.surface, in: .rect(cornerRadius: 10, style: .circular))
            .overlay { RoundedRectangle(cornerRadius: 10, style: .circular).strokeBorder(Ink.edge, lineWidth: 2) }
            .accessibilityLabel(label)
    }
    /// A day as a button that says it, "Arrive Wed 23 Dec", or [unset] while it is not set, as on Android. A tap opens the calendar under
    /// it, and a pick closes it again.
    @ViewBuilder private func picker(_ key: String, _ label: String, _ unset: String, _ value: String, _ fallback: Day?, _ set: @escaping (String) -> Void) -> some View {
        let day = FolderCheck.date(value)
        VStack(alignment: .leading, spacing: 4) {
            Button(day.map { "\(label) \(TripFrame.short($0))" } ?? unset) { withAnimation { open = open == key ? nil : key } }
                .buttonStyle(OutlineButton()).fixedSize(horizontal: false, vertical: true)
            if open == key {
                DatePicker(label, selection: date(value, fallback) { set($0); open = nil }, displayedComponents: .date)
                    .datePickerStyle(.graphical).labelsHidden().tint(Ink.redText)
            }
        }
    }

    var body: some View {
        // The title scrolls with the stops so large text keeps room above Save and Cancel.
        VStack(alignment: .leading, spacing: 0) {
        ScrollView {
            VStack(alignment: .leading, spacing: 10) {
                Text("Change the trip").voice(.title).accessibilityAddTraits(.isHeader).fixedSize(horizontal: false, vertical: true)
                    .padding(.bottom, 2).frame(maxWidth: .infinity, alignment: .leading)
                Stencil("Stops").accessibilityAddTraits(.isHeader)
                if edits.isEmpty { Text("No stop yet. Add the towns where you stay.").voice(.body) }
                ForEach($edits) { $e in
                    VStack(alignment: .leading, spacing: 4) {
                        Text(e.place).voice(.strong)
                        Text(days(e.from, e.to)).voice(.body)
                        Text(TripFrameLine.nbsp(e.touched ? TripFrame.set : e.source == TripStated.line ? TripFrame.fromLine : e.source == TripStated.mine ? TripFrame.set : e.source)).voice(.small)
                        picker("a\(e.id)", "Arrive", "Set arrival", e.from, frame.first) { e.from = $0; e.touched = true; e.fault = ""; if e.to <= $0 { e.to = "" } }
                        picker("l\(e.id)", "Leave", "Set leave", e.to, FolderCheck.date(e.from)?.plus(days: 1)) {
                            let (to, problem) = Self.stopLeave(from: e.from, day: $0, currentTo: e.to)
                            e.to = to; e.fault = problem
                            if problem.isEmpty { e.touched = true } else { AccessibilityNotification.Announcement(problem).post() }
                        }
                        if !e.fault.isEmpty { Text(e.fault).voice(.body, Ink.redText).fixedSize(horizontal: false, vertical: true).accessibilityAddTraits(.updatesFrequently) }
                        Button("Remove") { removing = e.id }
                            .buttonStyle(WordButton(color: Ink.redText)).frame(minHeight: 48).accessibilityLabel("Remove \(e.place)")
                    }
                    .fixedSize(horizontal: false, vertical: true)
                    .padding(12).frame(maxWidth: .infinity, alignment: .leading).card()
                }
                Stencil("Add a stop").accessibilityAddTraits(.isHeader).padding(.top, 8)
                field("Town", $town)
                picker("new-a", "Arrive", "Set arrival", townFrom, frame.first) { townFrom = $0; fault = ""; if !townTo.isEmpty && townTo < $0 { townTo = "" } }
                // Leave starts at the day of arrival, never before it.
                picker("new-l", "Leave", "Set leave", townTo, FolderCheck.date(townFrom) ?? frame.first) { townTo = $0; fault = "" }
                if !fault.isEmpty { Text(fault).voice(.body, Ink.redText).fixedSize(horizontal: false, vertical: true).accessibilityAddTraits(.updatesFrequently) }
                Button("Add") {
                    if let problem = TripKind.stopFault(from: townFrom.isEmpty ? (frame.first?.iso ?? "") : townFrom, to: townTo) { fault = problem; AccessibilityNotification.Announcement(problem).post(); return }
                    edits.append(Edit(place: town.trimmingCharacters(in: .whitespacesAndNewlines), from: townFrom, to: townTo > townFrom ? townTo : "", source: TripStated.mine))
                    town = ""; townFrom = ""; townTo = ""; fault = ""
                }.buttonStyle(OutlineButton()).disabled(town.isBlank).accessibilityLabel("Add the stop")
                Stencil("Days of the trip").accessibilityAddTraits(.isHeader).padding(.top, 8)
                Text(TripFrameLine.nbsp(first.isEmpty ? "\(frame.spoken.isEmpty ? "Not known yet" : frame.spoken). \(frame.days)" : "\(days(first, last)). \(TripFrame.set)")).voice(.body).fixedSize(horizontal: false, vertical: true)
                picker("first", "First day", "Set the first day", first.isEmpty && !frame.month ? (frame.first?.iso ?? "") : first, frame.first) { first = $0; daysFault = ""; if last < $0 { last = $0 } }
                // The days the frame already knows show on their buttons; a month alone is not a day.
                picker("last", "Last day", "Set the last day", last.isEmpty && !frame.month ? (frame.last?.iso ?? "") : last, frame.last) { setLast($0) }
                if !daysFault.isEmpty { Text(daysFault).voice(.body, Ink.redText).fixedSize(horizontal: false, vertical: true).accessibilityAddTraits(.updatesFrequently) }
                if !first.isEmpty { Button("Take the days from the bookings") { first = ""; last = ""; daysFault = "" }.buttonStyle(WordButton(color: Ink.redText)).frame(minHeight: 48) }
                Stencil("Who travels").accessibilityAddTraits(.isHeader).padding(.top, 8)
                field("Who travels", $who, prompt: "Names, with a comma between them")
            }
            .padding(.horizontal, 20).padding(.top, 28).padding(.bottom, 16).frame(maxWidth: .infinity, alignment: .leading)
        }
        .scrollDismissesKeyboard(.interactively)
            Divider().overlay(Ink.line)
            if type.isAccessibilitySize {
                VStack(spacing: 8) {
                    Button("Save") { done() }.buttonStyle(MainButton())
                    Button("Cancel") { dismiss() }.buttonStyle(OutlineButton())
                }
                .padding(.horizontal, 20).padding(.vertical, 12)
            } else {
                Pair {
                    Button("Cancel") { dismiss() }.buttonStyle(OutlineButton())
                    Button("Save") { done() }.buttonStyle(MainButton())
                }
                .padding(.horizontal, 20).padding(.vertical, 12)
            }
        }
        .grounded()
        .presentationDetents([.large])
        .presentationDragIndicator(.visible)
        .alert(edits.first { $0.id == removing }.map { "Remove \($0.place)?" } ?? "", isPresented: Binding { removing != nil } set: { if !$0 { removing = nil } }) {
            Button("Remove", role: .destructive) {
                if let id = removing, let e = edits.first(where: { $0.id == id }) { edits.removeAll { $0.id == id }; if !e.key.isEmpty { dropped.append(e.key) } }
                removing = nil
            }
            Button("Keep it", role: .cancel) { removing = nil }
        } message: { Text("It goes out of the trip when you save.") }
        .presentationBackground(Ink.ground)
        .onAppear {
            guard !ready else { return }
            ready = true
            edits = frame.stops.filter { !$0.cancelled }.map { t in
                Edit(place: t.place, from: t.from?.iso ?? "", to: t.to?.iso ?? "", source: t.stated >= 0 ? (t.source == TripFrame.fromLine ? TripStated.line : TripStated.mine) : t.source, key: t.stated >= 0 ? "" : t.key)
            }
            dropped = data.dropped; first = data.from; last = data.to; who = frame.who.joined(separator: ", ")
        }
    }

    private func done() {
        let named = edits.filter { $0.key.isEmpty || $0.touched }.map { e -> TripStated in
            let to = TripKind.stopFault(from: e.from, to: e.to) == nil ? e.to : e.from
            return TripStated(place: e.place, from: e.from, to: to, source: e.source == TripStated.line && !e.touched ? TripStated.line : TripStated.mine)
        }
        let names = who.split(separator: ",").map { $0.trimmingCharacters(in: .whitespaces) }.filter { !$0.isEmpty }
        var d = data
        d.stops = named; d.from = first; d.to = first.isEmpty ? "" : (last.isEmpty ? first : max(first, last))
        d.who = names == frame.who && data.who.isEmpty ? [] : names
        var gone = dropped + edits.filter { $0.touched && !$0.key.isEmpty }.map(\.key)
        gone = gone.reduce(into: []) { if !$0.contains($1) { $0.append($1) } }
        d.dropped = gone
        save(d)
        dismiss()
    }
}
