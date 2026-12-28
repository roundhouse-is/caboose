import SwiftUI

/// The inside of the card that asks before something goes into the calendar: all that is on `plan`, each part of it changed with a tap. It
/// holds no argument of its own, so a change that was spoken shows here as well. Whoever shows it draws the frame, the question and the buttons.
/// The changes of `calendar_change` stand here too, as before and after.
struct EventPlanView: View {
    let plan: EventPlan
    /// The words of the lasting yes, or nil where there is none.
    var always: String?
    var onAlways: () -> Void = {}
    /// What is open, one at a time, or the card grows out of the screen.
    @State private var part: EventPart?
    @State private var refused = ""
    @State private var all = false

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            if plan.events.count == 1 { OneEvent(plan: plan, event: plan.events[0], part: $part, change: change) } else if !plan.events.isEmpty {
                let rows = all ? plan.events : plan.rows
                ForEach(rows) { e in
                    if e.id != rows.first?.id { Rule() }
                    EventPlanRow(plan: plan, event: e, part: $part, change: change)
                }
                if rows.count < plan.events.count { Button("Show all \(plan.events.count)") { all = true }.buttonStyle(WordButton(color: Ink.text)) }
            }
            ForEach(plan.steps.indices, id: \.self) { i in
                if i > 0 { Rule() }
                ChangeLines(title: plan.steps[i].was.title, words: CalendarChange.words(plan.steps[i], plan.time), checks: plan.checks(i)).accessibilityElement(children: .combine)
            }
            if !refused.isEmpty { EventNote(refused) }
            if plan.steps.isEmpty, plan.kept.isEmpty { EventNote("Every event is left out.") }
            if plan.blinded, plan.events.count != 1 || plan.events[0].fixed { Text(EventPlan.blind).voice(.small, Ink.soft) }
            if plan.open > 0, plan.events.count > 1 { Text(plan.open == 1 ? "Pick the day of 1 event first." : "Pick the days of \(plan.open) events first.").voice(.smallStrong) }
            if let first = plan.kept.first(where: { !$0.fixed }) { last(first) }
        }
        .fixedSize(horizontal: false, vertical: true).frame(maxWidth: .infinity, alignment: .leading).padding(.horizontal, 14).padding(.top, 12).padding(.bottom, plan.steps.isEmpty ? 4 : 12)
    }

    /// The calendar and the reminder, for all of them.
    @ViewBuilder private func last(_ first: PlannedEvent) -> some View {
        let into = plan.into.isEmpty ? "Your calendar" : plan.into, own = plan.own(first), name = first.reminder == nil && own == nil ? "reminder up to the calendar" : EventWords.low(plan.reminder(first)), open = part == EventPart(-1, .more)
        Rule()
        EventPartRow(text: "\(into), \(name)", detail: plan.kept.count < 2 ? "" : plan.kept.count == 2 ? "For both" : "For all \(plan.kept.count)", open: open, does: "Changes the reminder") { part = open ? nil : EventPart(-1, .more); refused = "" }
        if open {
            EventPartBox {
                Text("Reminder").voice(.small, Ink.soft)
                let now = first.reminder ?? own
                let choices = first.span.allDay ? [EventPlan.none, EventPlan.evening] : [EventPlan.none, 15, 60, EventPlan.evening]
                Wrap {
                    let same = { (a: Int?, b: Int?) in plan.minutes(a, first) == plan.minutes(b, first) }, known = { (m: Int?) in choices.contains { same($0, m) } }
                    // What the calendar gives stays there to come back to, and so does what was asked for in words.
                    if !known(own) { Chip(text: EventWords.remind(own, allDay: first.span.allDay), on: first.reminder == nil) { change(EventChange(reminder: EventPlan.own)) } }
                    if first.reminder != nil, !same(now, own), !known(now) { Chip(text: plan.reminder(first), on: true) {} }
                    ForEach(choices, id: \.self) { r in
                        Chip(text: EventWords.remind(r, allDay: first.span.allDay), on: now != nil && same(r, now)) { change(EventChange(reminder: r)) }
                    }
                }
                if let always { Button(always == "Always for this tool" ? "Always add without asking" : always, action: onAlways).buttonStyle(WordButton(color: Ink.text)) }
            }
        }
    }
    private func change(_ c: EventChange) {
        switch plan.change(c) {
        case .taken(let said): refused = ""; if !said.isEmpty { AccessibilityNotification.Announcement(said).post() }
        case .refused(let why): refused = why; AccessibilityNotification.Announcement(why).post()
        }
    }
}

extension EventPlan {
    /// The rows that are shown of a long list: the first ones and each with something to look at.
    var rows: [PlannedEvent] { events.count < 7 ? events : events.enumerated().filter { $0.offset < 4 || $0.element.waits || $0.element.clashes?.isEmpty == false }.map(\.element) }
    /// The words of the yes to `calendar_add`.
    var yes: String {
        (!kept.isEmpty && kept.allSatisfy(\.fixed) ? "Change" : "Add") + (kept.count > 1 ? " \(kept.count) events" : "")
    }
    /// Where only two lines have room: the question names the day and the start of the one new event. The rest follows below.
    var brief: String {
        guard steps.isEmpty, kept.count == 1, let e = kept.first, !e.waits, !e.fixed else { return title }
        let first = day(of: e), last = date(e.span.end)
        return "\(yes) \(name(first))" + (!e.span.allDay ? ", \(EventWords.clock(minute(e.span.start)))" : last == first ? ", all day" : " to \(name(last))") + "?"
    }
    /// "14:30 to 15:30".
    func span(_ e: PlannedEvent) -> String {
        let last = date(e.span.end), one = last == day(of: e)
        return e.span.allDay ? "All day" + (one ? "" : ", to \(name(last))") : "\(EventWords.clock(minute(e.span.start))) to \(one ? "" : name(last) + ", ")\(EventWords.clock(minute(e.span.end)))"
    }
}

private struct EventPart: Equatable {
    enum Kind { case all, day, title, time, place, more }
    let event: Int, kind: Kind
    init(_ event: Int, _ kind: Kind) { self.event = event; self.kind = kind }
}

/// One of several: whether it goes in, what it is, and with a tap all of its parts.
private struct EventPlanRow: View {
    let plan: EventPlan, event: PlannedEvent
    @Binding var part: EventPart?
    let change: (EventChange) -> Void
    @ScaledMetric(relativeTo: .body) private var box: CGFloat = 26
    var body: some View {
        let mine = part?.event == event.id
        VStack(alignment: .leading, spacing: 8) {
            HStack(spacing: 6) {
                Button { change(EventChange(event: event.id, out: !event.out)) } label: {
                    let side = min(box, 40)
                    RoundedRectangle(cornerRadius: 7).fill(event.out ? Color.clear : Ink.text).overlay { RoundedRectangle(cornerRadius: 7).strokeBorder(event.out ? Ink.edge : Ink.text, lineWidth: 2) }
                        .overlay { if !event.out { Image(systemName: "checkmark").font(.system(size: side * 0.55, weight: .bold)).foregroundStyle(Ink.ground) } }
                        .frame(width: side, height: side).frame(minWidth: 44, minHeight: 44, alignment: .leading).contentShape(.rect)
                }
                .buttonStyle(.plain).accessibilityLabel("\(event.title), \(EventWords.day(plan.day(of: event), year: 0))").accessibilityValue(event.out ? "Left out" : "Goes in").accessibilityAddTraits(.isToggle)
                // Not disabled when it is left out, since iOS then dims words that must stay readable.
                Button { if !event.out { part = mine ? nil : EventPart(event.id, .all) } } label: {
                    HStack(spacing: 8) {
                        VStack(alignment: .leading, spacing: 2) {
                            Text("\(plan.name(plan.day(of: event))), \(plan.span(event))").voice(.strong, event.out ? Ink.soft : Ink.text)
                            Text(event.title + (event.out ? ". Left out" : event.assumed && !event.fixed ? ". 1 hour is assumed" : "")).voice(.small, Ink.soft)
                            if !mine, !event.out, !event.place.isEmpty { Text(event.place).voice(.small, Ink.soft) }
                        }
                        .multilineTextAlignment(.leading).fixedSize(horizontal: false, vertical: true)
                        Spacer(minLength: 0)
                        if !event.out { EventTurn(open: mine) }
                    }
                    .frame(minHeight: 44).contentShape(.rect)
                }
                .buttonStyle(.plain).allowsHitTesting(!event.out).accessibilityValue(event.out ? "" : mine ? "Open" : "Closed").accessibilityRemoveTraits(event.out ? .isButton : [])
            }
            if !event.out { if mine { OneEvent(plan: plan, event: event, part: $part, change: change) } else { EventNotes(plan: plan, event: event, change: change) } }
        }
    }
}

/// The parts of one event.
private struct OneEvent: View {
    let plan: EventPlan, event: PlannedEvent
    @Binding var part: EventPart?
    let change: (EventChange) -> Void
    @Environment(\.dynamicTypeSize) private var type
    @Environment(\.calendar) private var phone

    var body: some View {
        if let s = event.change, event.fixed {
            ChangeLines(title: event.title, words: CalendarChange.words(s, plan.time), checks: plan.notes(event)).accessibilityElement(children: .combine)
        } else {
            VStack(alignment: .leading, spacing: 8) {
                let l = type.isAccessibilitySize ? AnyLayout(VStackLayout(alignment: .leading, spacing: 8)) : AnyLayout(HStackLayout(alignment: .top, spacing: 12))
                l {
                    EventLeaf(name: plan.name(plan.day(of: event)), spoken: EventWords.day(plan.day(of: event), year: plan.calendar.component(.year, from: plan.now)), open: on(.day)) { turn(.day) }
                    VStack(alignment: .leading, spacing: 4) {
                        Button { turn(.title) } label: {
                            HStack(spacing: 8) {
                                // Large words need the whole width, so there the pencil follows the last one.
                                (type.isAccessibilitySize ? Text("\(event.title) \(Image(systemName: "pencil"))") : Text(event.title)).voice(.title).multilineTextAlignment(.leading).fixedSize(horizontal: false, vertical: true)
                                Spacer(minLength: 0)
                                if !type.isAccessibilitySize { Image(systemName: "pencil").voice(.body, Ink.soft) }
                            }
                            .frame(minHeight: 44).contentShape(.rect)
                        }
                        .buttonStyle(.plain).accessibilityLabel("Title, \(event.title)").accessibilityHint("Changes it").accessibilityValue(on(.title) ? "Open" : "")
                        EventValue(text: plan.span(event), spoken: "\(plan.span(event)). Change the time", open: on(.time)) { turn(.time) }
                        if event.assumed { Text("1 hour is assumed").voice(.small, Ink.soft) }
                    }
                }
                if on(.title) { Write(label: "Title", start: event.title, done: { part = back }) { change(EventChange(event: event.id, title: $0)) }.id(event.hidden) }
                if on(.day) {
                    EventPartBox { DatePicker("Day", selection: day, displayedComponents: .date).datePickerStyle(.graphical).tint(Ink.button).labelsHidden().environment(\.calendar, zoned) }
                }
                EventNotes(plan: plan, event: event, change: change)
                if plan.blinded, plan.events.count == 1 { Text(EventPlan.blind).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true) }
                if on(.time) { time }
                Rule()
                EventPartRow(text: event.place.isEmpty ? "Add a place" : event.place, open: on(.place), does: event.place.isEmpty ? "" : "Changes the place") { turn(.place) }
                if on(.place) { Write(label: "Place", start: event.place, done: { part = back }) { change(EventChange(event: event.id, place: $0)) } }
                if !event.notes.isEmpty { Rule(); Text(event.notes).voice(.small).fixedSize(horizontal: false, vertical: true).padding(.vertical, 4) }
                Rule()
                Toggle(isOn: Binding(get: { event.hidden }, set: { change(EventChange(event: event.id, hidden: $0)) })) { Text("Private") }.labelsHidden().toggleStyle(EventPrivateSwitch(on: event.hidden))
            }
        }
    }
    /// One of several stays open when a part of it closes.
    private var back: EventPart? { plan.events.count > 1 ? EventPart(event.id, .all) : nil }
    private func on(_ k: EventPart.Kind) -> Bool { part == EventPart(event.id, k) }
    private func turn(_ k: EventPart.Kind) { part = on(k) ? back : EventPart(event.id, k) }
    private var zoned: Calendar { var c = phone; c.timeZone = plan.calendar.timeZone; return c }
    private var day: Binding<Date> { Binding(get: { event.span.start }, set: { change(EventChange(event: event.id, day: plan.date($0))) }) }

    private var time: some View {
        EventPartBox {
            EventTimes(allDay: event.span.allDay, start: Binding(get: { event.span.start }, set: { change(EventChange(event: event.id, start: plan.minute($0))) }), end: Binding(get: { event.span.end }, set: { change(EventChange(event: event.id, end: plan.minute($0))) }),
                       zone: plan.calendar.timeZone) { var c = $0; c.event = event.id; change(c) }
        }
    }
}

/// The start, the end and how long, each changed with a tap. `saves` stands under the clocks where those are not taken with each turn.
struct EventTimes<Saves: View>: View {
    let allDay: Bool
    @Binding var start: Date
    @Binding var end: Date
    let zone: TimeZone, change: (EventChange) -> Void
    let saves: Saves
    @Environment(\.dynamicTypeSize) private var type
    init(allDay: Bool, start: Binding<Date>, end: Binding<Date>, zone: TimeZone, change: @escaping (EventChange) -> Void, @ViewBuilder saves: () -> Saves = { EmptyView() }) {
        self.allDay = allDay; _start = start; _end = end; self.zone = zone; self.change = change; self.saves = saves()
    }
    var body: some View {
        if allDay { Button("Set a time") { change(EventChange(start: 540)) }.buttonStyle(OutlineButton()) } else {
            DatePicker(selection: $start, displayedComponents: .hourAndMinute) { Text("Starts").voice(.body) }.datePickerStyle(.row).tint(Ink.redText).frame(minHeight: 44).environment(\.timeZone, zone)
            DatePicker(selection: $end, displayedComponents: .hourAndMinute) { Text("Ends").voice(.body) }.datePickerStyle(.row).tint(Ink.redText).frame(minHeight: 44).environment(\.timeZone, zone)
            LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: 6), count: type.isAccessibilitySize ? 2 : 4), spacing: 6) {
                ForEach([-30, -15, 15, 30], id: \.self) { by in
                    let way = by < 0 ? "earlier" : "later"
                    Button { change(EventChange(by: by)) } label: {
                        VStack(spacing: 0) { Text("\(abs(by)) min").voice(.smallStrong); Text(way).voice(.small) }
                            .multilineTextAlignment(.center).frame(maxWidth: .infinity, minHeight: 48).padding(.vertical, 2).background(Ink.surface, in: .rect(cornerRadius: 10)).overlay { RoundedRectangle(cornerRadius: 10).strokeBorder(Ink.edge, lineWidth: 2) }.contentShape(.rect)
                    }
                    .buttonStyle(.plain).accessibilityLabel("\(abs(by)) minutes \(way)")
                }
            }
            saves
            Text("How long").voice(.small, Ink.soft)
            let long = Int(end.timeIntervalSince(start) / 60)
            Wrap {
                ForEach([(30, "30 min"), (60, "1 hour"), (90, "1 h 30"), (120, "2 hours")], id: \.0) { m, w in Chip(text: w, on: long == m) { change(EventChange(minutes: m)) }.accessibilityLabel(EventWords.length(m)) }
                Chip(text: "All day", on: false) { change(EventChange(allDay: true)) }
            }
        }
    }
}

/// The switch with its words, all of it one target.
struct EventPrivateSwitch: ToggleStyle {
    let on: Bool
    @Environment(\.dynamicTypeSize) private var type
    func makeBody(configuration: Configuration) -> some View {
        let does = Text(on ? "The kind and the reason stay out of your calendar" : "Calls it \"\(EventWords.appointment)\" in your calendar, without a note").voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
        // Beside the switch, large words would break in the middle.
        VStack(alignment: .leading, spacing: 2) {
            HStack(spacing: 12) {
                VStack(alignment: .leading, spacing: 2) { Text("Private").voice(.body); if !type.isAccessibilitySize { does } }
                Spacer(minLength: 0)
                Toggle("Private", isOn: configuration.$isOn).labelsHidden().toggleStyle(MonochromeSwitchStyle()).allowsHitTesting(false)
            }
            if type.isAccessibilitySize { does }
        }
        .frame(minHeight: 52).contentShape(.rect).onTapGesture { configuration.isOn.toggle() }
        .accessibilityElement(children: .combine).accessibilityAddTraits(.isToggle).accessibilityValue(on ? "On" : "Off").accessibilityAction { configuration.isOn.toggle() }
    }
}

/// What to look at before the yes. The first is a question while the day is open, with its days.
private struct EventNotes: View {
    let plan: EventPlan, event: PlannedEvent, change: (EventChange) -> Void
    var body: some View {
        if !event.fixed {
            ForEach(plan.notes(event), id: \.self) { EventNote($0) }
            if event.doubtful {
                Wrap { ForEach(event.days, id: \.self) { iso in Chip(text: plan.name(iso), on: event.picked != nil && plan.day(of: event) == iso, tall: true) { change(EventChange(event: event.id, day: iso)) } } }
            }
        }
    }
}

/// An event that is there: what changes, and what to look at.
private struct ChangeLines: View {
    let title: String, words: [String], checks: [String]
    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(title.isEmpty ? "(no title)" : title).voice(.strong)
            ForEach(words, id: \.self) { w in Text(w).voice(.small, w.contains(" before: ") || w.hasPrefix("Before: ") ? Ink.soft : Ink.text) }
            ForEach(checks, id: \.self) { n in HStack(alignment: .firstTextBaseline, spacing: 8) { Lamp(color: Ink.amber); Text(n).voice(.small) } }
        }
    }
}

/// The day like a sheet of a calendar. At the largest text it lies on its side.
struct EventLeaf: View {
    /// "Thu 4 Mar", with the year when it is another one.
    let name: String, spoken: String, open: Bool
    /// Of an event that is over or gone.
    var quiet = false
    /// Nil for one that cannot be changed.
    var tap: (() -> Void)?
    @Environment(\.dynamicTypeSize) private var type
    @ScaledMetric(relativeTo: .title3) private var big: CGFloat = 24
    @ScaledMetric(relativeTo: .subheadline) private var wide: CGFloat = 62
    private var ink: Color { quiet ? Ink.soft : Ink.text }
    var body: some View {
        let w = name.split(separator: " ").map(String.init), week = w.first ?? "", rest = w.dropFirst(2).joined(separator: " "), number = w.count > 1 ? w[1].filter(\.isNumber) : ""
        Button { tap?() } label: {
            Group {
                if type.isAccessibilitySize {
                    HStack(spacing: 0) {
                        Text(week).voice(.smallStrong, Ink.ground).padding(.horizontal, 12).frame(maxHeight: .infinity).background(ink)
                        Text("\(number) \(rest)").voice(.strong, ink).padding(.horizontal, 12).padding(.vertical, 6)
                        Spacer(minLength: 0)
                    }
                    .fixedSize(horizontal: false, vertical: true)
                } else {
                    VStack(spacing: 0) {
                        Text(week).voice(.smallStrong, Ink.ground).padding(.vertical, 2).frame(maxWidth: .infinity).background(ink)
                        Text(number).font(Face.text(big, 700)).foregroundStyle(ink).padding(.top, 2)
                        Text(rest).voice(.smallStrong, ink).multilineTextAlignment(.center).padding(.bottom, 6)
                    }
                    .frame(width: wide).fixedSize(horizontal: false, vertical: true)
                }
            }
            .frame(minHeight: 44).fixedSize(horizontal: false, vertical: true).background(open ? Ink.raised : Ink.surface).clipShape(.rect(cornerRadius: 10)).overlay { RoundedRectangle(cornerRadius: 10).strokeBorder(ink, lineWidth: 2) }.contentShape(.rect)
        }
        .buttonStyle(.plain).allowsHitTesting(tap != nil).accessibilityRemoveTraits(tap == nil ? .isButton : [])
        .accessibilityLabel("Day, \(spoken)").accessibilityHint(tap == nil ? "" : "Changes it").accessibilityValue(open ? "Open" : "")
    }
}

/// A line of the card that opens.
struct EventPartRow: View {
    let text: String
    var detail = ""
    let open: Bool, does: String, tap: () -> Void
    var body: some View {
        Button(action: tap) {
            HStack(spacing: 8) {
                VStack(alignment: .leading, spacing: 2) { Text(text).voice(.smallStrong); if !detail.isEmpty { Text(detail).voice(.small, Ink.soft) } }.multilineTextAlignment(.leading).fixedSize(horizontal: false, vertical: true)
                Spacer(minLength: 0)
                EventTurn(open: open)
            }
            .frame(minHeight: 44).contentShape(.rect)
        }
        .buttonStyle(.plain).accessibilityHint(does).accessibilityValue(open ? "Open" : "Closed")
    }
}
struct EventTurn: View {
    let open: Bool
    var body: some View { Image(systemName: open ? "chevron.down" : "chevron.right").voice(.small, Ink.soft).accessibilityHidden(true) }
}
struct EventPartBox<Content: View>: View {
    @ViewBuilder let content: Content
    var body: some View { VStack(alignment: .leading, spacing: 8) { content }.frame(maxWidth: .infinity, alignment: .leading).padding(10).background(Ink.raised, in: .rect(cornerRadius: 10)) }
}
/// Something to look at, with an amber edge.
struct EventNote: View {
    let words: String
    init(_ words: String) { self.words = words }
    var body: some View { Text(words).voice(.small).fixedSize(horizontal: false, vertical: true).padding(.leading, 12).frame(maxWidth: .infinity, alignment: .leading).overlay(alignment: .leading) { Rectangle().fill(Ink.amber).frame(width: 3) } }
}
struct EventValue: View {
    let text: String, spoken: String, open: Bool, tap: () -> Void
    var body: some View {
        Button(action: tap) {
            Text(text).voice(.strong).multilineTextAlignment(.leading).fixedSize(horizontal: false, vertical: true).padding(.horizontal, 12).padding(.vertical, 8).frame(minHeight: 44)
                .background(Ink.surface, in: .rect(cornerRadius: 10)).overlay { RoundedRectangle(cornerRadius: 10).strokeBorder(open ? Ink.text : Ink.edge, lineWidth: 2) }.contentShape(.rect)
        }
        .buttonStyle(.plain).accessibilityLabel(spoken).accessibilityValue(open ? "Open" : "")
    }
}
/// What is written counts with each letter, so a tap on the yes takes it without a Done before it.
private struct Write: View {
    let label: String, start: String, done: () -> Void, change: (String) -> Void
    @State private var words = ""
    /// What stood there when it opened. An empty title stands for it, or the last letter that was deleted would be written.
    @State private var was = ""
    @State private var ready = false
    @FocusState private var focus: Bool
    var body: some View {
        EventPartBox {
            TextField(label, text: $words, axis: .vertical).voice(.body).lineLimit(1...4).focused($focus).padding(.horizontal, 12).padding(.vertical, 10).frame(minHeight: 48).background(Ink.surface, in: .rect(cornerRadius: 10)).overlay { RoundedRectangle(cornerRadius: 10).strokeBorder(Ink.edge, lineWidth: 2) }
                .accessibilityLabel(label)
                .onChange(of: words) { _, now in
                    // The return key of a field that grows writes a line break.
                    if now.contains("\n") { words = now.replacingOccurrences(of: "\n", with: " ").trimmingCharacters(in: .whitespaces); done() } else if ready, now != start { change(label == "Title" && now.isBlank ? was : now) }
                }
            Button("Done", action: done).buttonStyle(WordButton(color: Ink.text))
        }
        .onAppear { words = start; was = start; focus = true; Task { ready = true } }
    }
}
