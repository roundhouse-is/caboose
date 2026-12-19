import SwiftUI

/// The frame on top of a trip: where, when and who, each with where it comes from. See "Each part of the frame" in
/// docs/design/trip-folder.md.
struct TripFrameLine: View {
    let frame: TripFrame, today: Day, open: Bool
    /// Stops that a booking brought in, with their receipt, until the page is left.
    let receipts: [(key: String, words: String)]
    let undo: (String) -> Void, change: () -> Void, answer: (TripAsk, Bool) -> Void
    @Environment(\.dynamicTypeSize) private var type

    private var heard: String {
        let soon = frame.soon(today)
        return [frame.places.isEmpty ? "Trip to a place not known yet" : "Trip to \(frame.places)", frame.heard, soon].filter { !$0.isEmpty }.joined(separator: ", ") + "." + (frame.days.isEmpty ? "" : " \(frame.days).")
    }

    var body: some View {
        let held = frame.stops.filter { !$0.cancelled }, soon = frame.soon(today), big = type.isAccessibilitySize
        VStack(alignment: .leading, spacing: 6) {
            VStack(alignment: .leading, spacing: 4) {
                Stencil("Your trip", Ink.soft)
                // At the largest text each stop has a line of its own, so no name is broken.
                if held.count > 1 && big { ForEach(Array(held.enumerated()), id: \.offset) { _, t in Text(t.place).voice(.title) } }
                else { Text(frame.places.isEmpty ? "Where to is not known yet" : frame.places).voice(.title) }
                if !frame.spoken.isEmpty {
                    if big, let a = frame.first, let b = frame.last, a != b, !frame.month { Text(TripFrame.short(a) + " to").voice(.body); Text(TripFrame.short(b)).voice(.body) }
                    else { Text(frame.spoken).voice(.body) }
                } else { Text("The days are not known yet").voice(.body) }
                if !soon.isEmpty { Text(soon.prefix(1).uppercased() + String(soon.dropFirst())).voice(.body) }
                if !frame.days.isEmpty { Text(frame.days).voice(.small, Ink.soft) }
            }
            .fixedSize(horizontal: false, vertical: true)
            .accessibilityElement(children: .ignore).accessibilityLabel(heard)
            ForEach(frame.stops.filter(\.cancelled), id: \.key) { t in
                Text("\(t.place). All bookings here are cancelled").voice(.body, Ink.soft).strikethrough().fixedSize(horizontal: false, vertical: true)
            }
            if !frame.who.isEmpty { Text(frame.whoLine).voice(.body).fixedSize(horizontal: false, vertical: true) }
            if open {
                ForEach(receipts, id: \.key) { r in
                    Text(r.words).voice(.body).fixedSize(horizontal: false, vertical: true).padding(.top, 4)
                    Button("Undo") { undo(r.key) }.buttonStyle(WordButton(color: Ink.redText)).frame(minHeight: 48).accessibilityLabel("Undo: \(r.words)")
                }
            }
            ForEach(frame.compare, id: \.self) { c in Text("Compare. \(c.words)").voice(.body, Ink.amberText).fixedSize(horizontal: false, vertical: true).padding(.top, 4) }
            if open {
                ForEach(frame.asks, id: \.self) { a in
                    Text(a.words).voice(.body).fixedSize(horizontal: false, vertical: true).padding(.top, 4)
                    Pair {
                        Button("No") { answer(a, false) }.buttonStyle(OutlineButton())
                        Button("Yes") { answer(a, true) }.buttonStyle(MainButton())
                    }
                }
                Button("Change", action: change).buttonStyle(WordButton(color: Ink.redText)).frame(minHeight: 48).accessibilityLabel("Change the trip")
            }
        }
        .padding(14).frame(maxWidth: .infinity, alignment: .leading).card()
    }
}

/// What is right?: the stops with their days, the days of the trip and who travels. What the person sets here stays.
struct TripFrameSheet: View {
    let frame: TripFrame, data: TripData, today: Day
    let save: (TripData) -> Void
    @Environment(\.dismiss) private var dismiss
    @Environment(\.dynamicTypeSize) private var type

    /// One stop as the sheet edits it. `key` is the stop of the bookings it was, empty for one of the person or the line.
    private struct Edit: Identifiable { let id = UUID(); var place: String, from: String, to: String, source: String, key = "", touched = false }
    @State private var edits: [Edit] = []
    @State private var dropped: [String] = []
    @State private var first = ""
    @State private var last = ""
    @State private var who = ""
    @State private var town = ""
    @State private var townFrom = ""
    @State private var townTo = ""
    @State private var ready = false

    private static let calendar: Calendar = { var c = Calendar(identifier: .gregorian); c.timeZone = .current; return c }()
    private func date(_ value: String, _ fallback: Day?, _ set: @escaping (String) -> Void) -> Binding<Date> {
        let d = FolderCheck.date(value) ?? fallback ?? today
        return Binding { Self.calendar.date(from: DateComponents(year: d.year, month: d.month, day: d.day, hour: 12)) ?? .now } set: { set(Day($0, .current).iso) }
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
    /// At the largest text the label stands above the day, so neither is broken into letters.
    @ViewBuilder private func picker(_ label: String, _ value: String, _ fallback: Day?, _ set: @escaping (String) -> Void) -> some View {
        if type.isAccessibilitySize {
            VStack(alignment: .leading, spacing: 4) {
                Text(label).voice(.body).fixedSize(horizontal: false, vertical: true).accessibilityHidden(true)
                DatePicker(label, selection: date(value, fallback, set), displayedComponents: .date).labelsHidden().tint(Ink.redText).frame(minHeight: 48)
            }
        } else {
            DatePicker(selection: date(value, fallback, set), displayedComponents: .date) { Text(label).voice(.body) }.tint(Ink.redText).frame(minHeight: 48)
        }
    }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 10) {
                Text("What is right?").voice(.title).accessibilityAddTraits(.isHeader)
                Stencil("Stops").accessibilityAddTraits(.isHeader)
                if edits.isEmpty { Text("No stop yet. Add the towns where you stay.").voice(.body) }
                ForEach($edits) { $e in
                    VStack(alignment: .leading, spacing: 4) {
                        Text(e.place).voice(.strong)
                        Text(days(e.from, e.to)).voice(.body)
                        Text(e.touched ? TripFrame.set : e.source == TripStated.line ? TripFrame.fromLine : e.source == TripStated.mine ? TripFrame.set : e.source).voice(.small, Ink.soft)
                        picker("First night", e.from, frame.first) { e.from = $0; e.touched = true; if e.to <= $0 { e.to = "" } }
                        picker("Leaves on", e.to, FolderCheck.date(e.from)?.plus(days: 1)) { e.to = $0; e.touched = true }
                        Button("Take out") { let key = e.key; edits.removeAll { $0.id == e.id }; if !key.isEmpty { dropped.append(key) } }
                            .buttonStyle(WordButton(color: Ink.redText)).frame(minHeight: 48).accessibilityLabel("Take out \(e.place)")
                    }
                    .fixedSize(horizontal: false, vertical: true)
                    .padding(12).frame(maxWidth: .infinity, alignment: .leading).card()
                }
                Stencil("Add a stop").accessibilityAddTraits(.isHeader).padding(.top, 8)
                field("Town", $town)
                picker("First night", townFrom, frame.first) { townFrom = $0 }
                picker("Leaves on", townTo, FolderCheck.date(townFrom)?.plus(days: 1)) { townTo = $0 }
                Button("Add the stop") {
                    edits.append(Edit(place: town.trimmingCharacters(in: .whitespacesAndNewlines), from: townFrom, to: townTo > townFrom ? townTo : "", source: TripStated.mine))
                    town = ""; townFrom = ""; townTo = ""
                }.buttonStyle(OutlineButton()).disabled(town.isBlank)
                Stencil("Days of the trip").accessibilityAddTraits(.isHeader).padding(.top, 8)
                Text(first.isEmpty ? "\(frame.spoken.isEmpty ? "Not known yet" : frame.spoken). \(frame.days)" : "\(days(first, last)). \(TripFrame.set)").voice(.body).fixedSize(horizontal: false, vertical: true)
                picker("First day", first, frame.first) { first = $0; if last < $0 { last = $0 } }
                picker("Last day", last, frame.last) { last = $0; if first.isEmpty { first = frame.first?.iso ?? $0 } }
                if !first.isEmpty { Button("Take the days from the bookings") { first = ""; last = "" }.buttonStyle(WordButton(color: Ink.redText)).frame(minHeight: 48) }
                Stencil("Who travels").accessibilityAddTraits(.isHeader).padding(.top, 8)
                field("Who travels", $who, prompt: "Names, with a comma between them")
                Pair {
                    Button("Save") { done() }.buttonStyle(MainButton())
                    Button("Cancel") { dismiss() }.buttonStyle(OutlineButton())
                }
                .padding(.top, 4)
            }
            .padding(.horizontal, 20).padding(.top, 20).padding(.bottom, 16).frame(maxWidth: .infinity, alignment: .leading)
        }
        .scrollDismissesKeyboard(.interactively).grounded()
        .presentationDetents([.large])
        .presentationDragIndicator(.visible)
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
        let named = edits.filter { $0.key.isEmpty || $0.touched }.map { TripStated(place: $0.place, from: $0.from, to: $0.to, source: $0.source == TripStated.line && !$0.touched ? TripStated.line : TripStated.mine) }
        let names = who.split(separator: ",").map { $0.trimmingCharacters(in: .whitespaces) }.filter { !$0.isEmpty }
        var d = data
        d.stops = named; d.from = first; d.to = first.isEmpty ? "" : (last.isEmpty ? first : last)
        d.who = names == frame.who && data.who.isEmpty ? [] : names
        var gone = dropped + edits.filter { $0.touched && !$0.key.isEmpty }.map(\.key)
        gone = gone.reduce(into: []) { if !$0.contains($1) { $0.append($1) } }
        d.dropped = gone
        save(d)
        dismiss()
    }
}
