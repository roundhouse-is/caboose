import SwiftUI

/// The words of the result card, the same as on Android.
enum EventResultWords {
    /// The lamp of the strip on top.
    enum Lit { case good, look, off }
    /// A card of this age says that it is there before the calendar was read: it was just written.
    private static let new = 60.0

    /// The strip on top: how it stands.
    static func top(_ g: EventGroup, _ n: EventCardDesk.Now, _ now: Date) -> (String, Lit) {
        let l = g.events.map { n.looked[$0.id] }, out = g.events.count(where: \.gone), gone = l.count { $0 == .gone }, left = g.events.count - gone
        if n.held != nil { return ("Not saved yet", .look) }
        if l.contains(.blind) { return now.timeIntervalSince(g.rows[g.rows.count - 1].at) < new && out == 0 ? ("Added to your calendar", .good) : ("Caboose cannot see your calendar", .look) }
        if l.contains(.away) { return ("Your calendar cannot be read now", .look) }
        if left == 0 { return (out == g.events.count ? "Taken out of your calendar" : "Not in your calendar any more", .off) }
        if l.contains(nil), now.timeIntervalSince(g.rows[g.rows.count - 1].at) > new { return ("Looking in your calendar", .off) }
        if zip(g.events, l).allSatisfy({ $1 == .gone || over($0, $1, now) }) { return ("Over", .off) }
        return (g.events.count == 1 ? "In your calendar" : gone == 0 ? "\(left) events in your calendar" : "\(left) of \(g.events.count) events in your calendar", .good)
    }
    static func over(_ e: KeptEvent, _ l: EventLook?, _ now: Date) -> Bool {
        guard e.last.seen?.series != true, let end = l?.there?.event.end ?? e.last.seen?.end else { return false }
        return end <= now
    }
    /// What differs from what Caboose wrote last.
    static func changed(_ b: EventBack, _ t: EventLook.There, _ now: Date) -> String? {
        guard let s = b.seen else { return nil }
        var a = s, c = t.seen
        a.title = c.title; a.place = s.place.trimmingCharacters(in: .whitespacesAndNewlines); c.place = c.place.trimmingCharacters(in: .whitespacesAndNewlines)
        let l = [s.title == c.title ? "" : "\"\(CalendarRead.flat(s.title, 60))\"", EventResults.was(a, c, now, .current)].filter { !$0.isEmpty }
        return l.isEmpty ? nil : "Changed in your calendar since. It was \(l.joined(separator: ", "))."
    }
    /// An event with other people is not saved yet. `was`: see `EventResults.was`.
    static func until(_ was: String, _ guests: Int) -> String {
        let whom = guests == 1 ? "the other person" : guests == 2 ? "both" : "all \(guests)"
        let said = was.isEmpty ? "The reminder is not saved yet." : was.first!.isNumber ? "It is at \(was) until you save." : was.hasPrefix("\"") ? "It is called \(was) until you save."
            : ["at ", "without", "all day"].contains(where: was.hasPrefix) ? "It is \(was) until you save." : "It is on \(was) until you save."
        return "\(said) Your calendar may then write to \(whom)."
    }
    static func reminder(_ m: Int?, allDay: Bool) -> String { m.map { $0 == EventPlan.none ? ", no reminder" : ", reminder \(EventWords.low(EventWords.before($0, allDay: allDay)))" } ?? "" }
    static func people(_ l: [String]) -> String {
        "With " + (l.count < 2 ? l.joined() : l.count > 4 ? l.prefix(3).joined(separator: ", ") + " and \(l.count - 3) more" : l.dropLast().joined(separator: ", ") + " and " + l[l.count - 1])
    }
    static let written = "This is how it was added. It may be different by now."
}

/// The card of the event itself, as the result of an answer: how it stands now, each part changed with a tap, and one Undo.
struct EventResultView: View {
    let group: EventGroup, desk: EventCardDesk
    /// Nobody was asked.
    var auto = false
    /// The answer is still being written, so nothing can be changed yet.
    var live = false
    /// The last that Caboose wrote of each event in the chat.
    var written: [String: EventBack] = [:]
    /// "Also add to Trip", or empty.
    var folder = "", onFolder: () -> Void = {}
    /// Live says what became of it.
    var onUndo: (() -> Void)?
    @State var part = ""
    @State private var all = false
    @State private var slow = false
    @State private var now = Date.now
    @State private var looks = 0
    @Environment(\.scenePhase) private var phase
    @Environment(\.dynamicTypeSize) private var type
    @Environment(\.openURL) private var openURL
    private var n: EventCardDesk.Now { desk.now[group.id] ?? .init() }
    private var zone: TimeZone { .current }

    var body: some View {
        let (top, lit) = EventResultWords.top(group, n, now), held = n.held != nil
        VStack(alignment: .leading, spacing: 0) {
            HStack(alignment: .firstTextBaseline, spacing: 8) {
                switch lit {
                case .good: Lamp(color: Ink.green).firstLine(of: .small)
                case .look: Lamp(color: Ink.amber).firstLine(of: .small)
                case .off: Circle().strokeBorder(Ink.soft, lineWidth: 2).frame(width: 9, height: 9).firstLine(of: .small)
                }
                Text(top).voice(.smallStrong).fixedSize(horizontal: false, vertical: true)
                Spacer(minLength: 0)
            }
            .padding(.horizontal, 14).padding(.vertical, 6).background(held ? Ink.amberFill : Ink.raised).accessibilityElement(children: .combine).accessibilityAddTraits(.isHeader)
            VStack(alignment: .leading, spacing: 8) {
                if group.events.count == 1 { one(group.events[0], alone: true) } else { several }
                foot
            }
            .padding(.horizontal, 14).padding(.top, 12).padding(.bottom, 4)
        }
        .frame(maxWidth: .infinity, alignment: .leading).background(Ink.surface).clipShape(.rect(cornerRadius: 14)).overlay { RoundedRectangle(cornerRadius: 14).strokeBorder(held ? Ink.amber : Ink.line, lineWidth: 2) }
        .accessibilityElement(children: .contain).accessibilityIdentifier("event-result")
        // It never shows an old time as if it were true: it is read again each time it comes back to the screen, and when a later answer changed it.
        .task(id: Reads(rows: group.rows.map(\.id), events: group.events.map { written[$0.last.key] }, looks: looks)) { now = .now; await desk.look(group) }
        .onChange(of: phase) { if phase == .active { looks += 1 } }
        .onChange(of: top) { AccessibilityNotification.Announcement(top).post() }
        .onChange(of: n.fault?.said) { if let s = n.fault?.said { AccessibilityNotification.Announcement(s).post() } }
        .task(id: n.saving) { slow = false; if n.saving { try? await Task.sleep(for: .seconds(1)); slow = !Task.isCancelled } }
    }

    private struct Reads: Equatable { let rows: [String], events: [EventBack?], looks: Int }

    // MARK: What it knows

    private func there(_ e: KeptEvent) -> EventLook.There? { n.looked[e.id]?.there }
    private func over(_ e: KeptEvent) -> Bool { EventResultWords.over(e, n.looked[e.id], now) }
    /// As the calendar has it, or as Caboose wrote it.
    private func shown(_ e: KeptEvent) -> EventSeen? {
        if let h = n.held, h.key == e.id { return EventSeen(h.now, remind: h.remind ?? h.was.remind) }
        return there(e)?.seen ?? e.last.seen
    }
    /// Whether a tap can change it. A series is moved in words, where it is asked which days are meant.
    private func tappable(_ e: KeptEvent) -> Bool { !live && there(e)?.facts?.host.isEmpty == true && e.last.seen?.series != true && !over(e) }
    private func change(_ e: KeptEvent, _ c: EventChange) { desk.change(group, [e.id], c) }
    private func on(_ e: KeptEvent, _ p: String) -> Bool { part == "\(e.id)|\(p)" }
    private func turn(_ e: KeptEvent, _ p: String) { part = on(e, p) ? (group.events.count > 1 ? "\(e.id)|" : "") : "\(e.id)|\(p)" }
    private func shift(_ e: KeptEvent, _ t: EventLook.There) -> String? { EventResultWords.changed(written[e.last.key] ?? e.last, t, now) }

    // MARK: Several

    @ViewBuilder private var several: some View {
        let seen = group.events.map(shown), whole = seen.compactMap(\.self), alike = whole.count == seen.count ? EventResults.alike(whole, now, zone) : nil
        if let alike { Text(whole[0].title).voice(.title).fixedSize(horizontal: false, vertical: true); Text(alike).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true) }
        let rows = all || group.events.count < 7 && alike == nil ? group.events : group.events.enumerated().filter { i, e in
            i < (alike == nil ? 4 : 2) || there(e)?.clash != nil || n.fault?.key == e.id || n.held?.key == e.id || n.looked[e.id] == .gone || part.hasPrefix("\(e.id)|")
        }.map(\.element)
        ForEach(rows) { e in
            if alike != nil || e.id != rows.first?.id { Rule() }
            row(e, alike: alike != nil)
        }
        if rows.count < group.events.count { Rule(); Button("Show all \(group.events.count)") { all = true }.buttonStyle(WordButton(color: Ink.text)) }
        let open = group.events.filter(tappable)
        if open.count > 1, n.held == nil, let s = shown(open[0]) {
            Rule()
            let same = Set(open.map { shown($0)?.remind }).count == 1, into = Set(open.compactMap { shown($0)?.calendar })
            EventPartRow(text: (into.count == 1 && into.first != "" ? into.first! : "Your calendar") + (same ? EventResultWords.reminder(s.remind, allDay: s.allDay) : ", different reminders"), detail: "For all \(open.count)", open: part == "more", does: "Changes the reminder") { part = part == "more" ? "" : "more" }
            if part == "more" { EventPartBox { reminders(s) { desk.change(group, open.map(\.id), $0) } } }
        }
    }
    @ViewBuilder private func row(_ e: KeptEvent, alike: Bool) -> some View {
        let s = shown(e), mine = part.hasPrefix("\(e.id)|"), gone = n.looked[e.id] == .gone
        let day = s.map { EventResults.name(EventResults.first($0, zone), now, zone) } ?? "", time = s.map { EventWords.low(EventResults.span($0, now, zone)) } ?? ""
        let under = [alike ? "" : s?.title ?? e.last.title, e.gone ? "Taken out" : gone ? "Not in your calendar any more" : ""].filter { !$0.isEmpty }.joined(separator: ". ")
        Button { part = mine ? "" : "\(e.id)|" } label: {
            HStack(spacing: 8) {
                VStack(alignment: .leading, spacing: 2) {
                    Text(alike ? day : [day, time].filter { !$0.isEmpty }.joined(separator: ", ")).voice(.strong, gone ? Ink.soft : Ink.text)
                    if !under.isEmpty { Text(under).voice(.small, Ink.soft) }
                    if !mine, let c = there(e)?.clash { Text(c).voice(.small, Ink.soft) }
                }
                .multilineTextAlignment(.leading).fixedSize(horizontal: false, vertical: true)
                Spacer(minLength: 0)
                EventTurn(open: mine)
            }
            .frame(minHeight: 48).contentShape(.rect)
        }
        .buttonStyle(.plain).accessibilityValue(mine ? "Open" : "Closed")
        if mine { VStack(alignment: .leading, spacing: 8) { one(e, alone: false) } } else if n.fault?.key == e.id { fault(e) }
    }

    // MARK: One

    @ViewBuilder private func one(_ e: KeptEvent, alone: Bool) -> some View {
        if let s = shown(e) {
            let look = n.looked[e.id], yes = tappable(e), quiet = look == .gone || over(e), first = EventResults.first(s, zone), span = EventResults.span(s, now, zone), ink = quiet ? Ink.soft : Ink.text
            let l = type.isAccessibilitySize ? AnyLayout(VStackLayout(alignment: .leading, spacing: 8)) : AnyLayout(HStackLayout(alignment: .top, spacing: 12))
            l {
                EventLeaf(name: EventResults.name(first, now, zone), spoken: EventWords.day(first.iso, year: Day(now, zone).year), open: on(e, "day"), quiet: quiet, tap: yes ? { turn(e, "day") } : nil)
                VStack(alignment: .leading, spacing: 4) {
                    if yes {
                        Button { turn(e, "title") } label: {
                            HStack(spacing: 8) {
                                // Large words need the whole width, so there the pencil follows the last one.
                                (type.isAccessibilitySize ? Text("\(s.title) \(Image(systemName: "pencil"))") : Text(s.title)).voice(.title).multilineTextAlignment(.leading).fixedSize(horizontal: false, vertical: true)
                                Spacer(minLength: 0)
                                if !type.isAccessibilitySize { Image(systemName: "pencil").voice(.body, Ink.soft) }
                            }
                            .frame(minHeight: 44).contentShape(.rect)
                        }
                        .buttonStyle(.plain).accessibilityLabel("Title, \(s.title)").accessibilityHint("Changes it").accessibilityValue(on(e, "title") ? "Open" : "")
                        EventValue(text: span, spoken: "\(span). Change the time", open: on(e, "time")) { turn(e, "time") }
                    } else {
                        Text(s.title.isEmpty ? "(no title)" : s.title).voice(.title, ink).fixedSize(horizontal: false, vertical: true).padding(.top, 6)
                        Text(span).voice(.strong, ink).fixedSize(horizontal: false, vertical: true)
                    }
                    if e.last.seen?.series == true { Text("Every day of the series").voice(.small, Ink.soft) }
                }
            }
            if on(e, "title") { EventEditField(label: "Title", start: s.title) { t in turn(e, "title"); if !t.isBlank, t != s.title { change(e, EventChange(title: t)) } } }
            if on(e, "day") {
                EventPartBox { DatePicker("Day", selection: Binding(get: { s.begin }, set: { d in let day = Day(d, zone); if day != first { turn(e, "day"); change(e, EventChange(day: day.iso)) } }), displayedComponents: .date).datePickerStyle(.graphical).tint(Ink.button).labelsHidden() }
            }
            if on(e, "time") { EventPartBox { EventTimeDraft(seen: s, zone: zone) { change(e, $0) } }.id([s.begin, s.end]) }
            notes(e, s)
            if !s.place.isEmpty || yes { Rule(); place(e, s, yes: yes, quiet: quiet) }
            let people = there(e)?.event.event.people ?? []
            if !people.isEmpty { Rule(); Text(EventResultWords.people(people)).voice(.smallStrong).fixedSize(horizontal: false, vertical: true).padding(.vertical, 8) }
            if n.held?.key == e.id { held(people.count) } else if yes { more(e, s, alone: alone) } else if look == .gone, s.end > now, e.last.seen != nil, !live, !(e.gone && undoes) {
                Button("Add it again") { desk.again(group, e) }.buttonStyle(OutlineButton()).disabled(n.saving).padding(.bottom, 8)
            } else if let t = there(e), !live {
                Rule()
                HStack { Spacer(minLength: 0); Button("Open in calendar") { open(t.event.begin) }.buttonStyle(WordButton()) }
            }
            if look == .blind, alone, !live, EventResultWords.top(group, n, now).1 == .look { allow }
        } else { Text(e.last.title.isEmpty ? "An event" : e.last.title).voice(.title).fixedSize(horizontal: false, vertical: true) }
    }
    @ViewBuilder private var allow: some View {
        Button("Allow calendar") {
            Task {
                if await CalendarRead.ask() { looks += 1 } else if let u = URL(string: UIApplication.openSettingsURLString) { openURL(u) }
            }
        }
        .buttonStyle(OutlineButton()).padding(.bottom, 8)
    }
    @ViewBuilder private func place(_ e: KeptEvent, _ s: EventSeen, yes: Bool, quiet: Bool) -> some View {
        let link = s.place.hasPrefix("http"), url = link ? URL(string: s.place) : MapLink.directions(s.place, "")
        let words = Text(s.place.isEmpty ? "Add a place" : s.place).voice(.smallStrong, quiet ? Ink.soft : Ink.text).multilineTextAlignment(.leading).fixedSize(horizontal: false, vertical: true).frame(maxWidth: .infinity, minHeight: 44, alignment: .leading)
        let l = type.isAccessibilitySize ? AnyLayout(VStackLayout(alignment: .leading, spacing: 0)) : AnyLayout(HStackLayout(spacing: 8))
        l {
            if yes { Button { turn(e, "place") } label: { words.contentShape(.rect) }.buttonStyle(.plain).accessibilityHint(s.place.isEmpty ? "" : "Changes the place") } else { words }
            if !s.place.isEmpty, !quiet, let url { Button(link ? "Open link" : "Directions") { openURL(url) }.buttonStyle(WordButton()).accessibilityLabel(link ? "Open the link of the event" : "Directions to \(s.place), opens your maps") }
        }
        if on(e, "place") { EventEditField(label: "Place", start: s.place) { t in turn(e, "place"); if t.trimmingCharacters(in: .whitespaces) != s.place { change(e, EventChange(place: t)) } } }
    }
    @ViewBuilder private func more(_ e: KeptEvent, _ s: EventSeen, alone: Bool) -> some View {
        Rule()
        EventPartRow(text: (s.calendar.isEmpty ? "Your calendar" : s.calendar) + EventResultWords.reminder(s.remind, allDay: s.allDay), open: on(e, "more"), does: "Reminder and more") { turn(e, "more") }
        if on(e, "more") {
            EventPartBox {
                reminders(s) { change(e, $0) }
                let hidden = s.title == EventWords.appointment && s.notes.isEmpty
                if !hidden || EventResults.open(e) != nil { Toggle(isOn: Binding(get: { hidden }, set: { change(e, EventChange(hidden: $0)) })) { Text("Private") }.labelsHidden().toggleStyle(EventPrivateSwitch(on: hidden)) }
                if !s.notes.isEmpty { Text(s.notes).voice(.small).fixedSize(horizontal: false, vertical: true) }
                Button("Open in calendar") { open(s.begin) }.buttonStyle(WordButton(color: Ink.text))
                if !alone || !fresh || e.first.how != .added { Button("Take it out") { turn(e, "more"); desk.takeOut(group, e.id) }.buttonStyle(WordButton()).accessibilityLabel("Take \(s.title) out of your calendar") }
            }
        }
    }
    private func open(_ d: Date) { if let u = URL(string: "calshow:\(Int(d.timeIntervalSinceReferenceDate))") { openURL(u) } }
    private func held(_ people: Int) -> some View {
        let l = type.isAccessibilitySize ? AnyLayout(VStackLayout(spacing: 8)) : AnyLayout(HStackLayout(spacing: 8))
        return l {
            Button("Leave it") { desk.leave(group) }.buttonStyle(OutlineButton())
            Button(people == 0 ? "Save" : "Save and tell \(people)") { desk.send(group) }.buttonStyle(OutlineButton(fill: true)).disabled(n.saving)
        }
        .padding(.bottom, 8)
    }

    /// What to look at, each with an amber edge.
    @ViewBuilder private func notes(_ e: KeptEvent, _ s: EventSeen) -> some View {
        let look = n.looked[e.id]
        fault(e)
        if look == .away || look == .blind && EventResultWords.top(group, n, now).1 == .look { EventNote(EventResultWords.written) }
        if let t = look?.there {
            if let h = n.held, h.key == e.id {
                EventNote(EventResultWords.until(EventResults.was(h.was.seen, s, now, zone), h.was.facts?.guests ?? 0))
            } else {
                if let host = t.facts?.host, !host.isEmpty { EventNote("\(CalendarRead.flat(host, 60)) invited you. Only they can change it.") }
                if !over(e) {
                    if let moved = shift(e, t) { EventNote(moved) } else if let says = e.says {
                        // The model stayed with its own time, and the person decides with one tap.
                        EventNote(says)
                        if let from = e.last.better?.first, tappable(e) { Button("Make it \(EventWords.clock(from))") { change(e, EventChange(start: from, end: e.last.better?.dropFirst().first)) }.buttonStyle(WordButton()) }
                    }
                    if let c = t.clash { EventNote(c) }
                }
            }
        }
    }
    @ViewBuilder private func fault(_ e: KeptEvent) -> some View { if let f = n.fault, f.key == e.id { EventNote(f.said) } }

    @ViewBuilder private func reminders(_ s: EventSeen, _ set: @escaping (EventChange) -> Void) -> some View {
        Text("Reminder").voice(.small, Ink.soft)
        let choices = s.allDay ? [EventPlan.none, EventPlan.evening] : [EventPlan.none, 15, 60, EventPlan.evening]
        let minutes = { (r: Int) in (try? EventResults.after(s.event, EventChange(reminder: r)))?.remind }
        Wrap {
            if let m = s.remind, !choices.contains(where: { minutes($0) == m }) { Chip(text: EventWords.remind(m, allDay: s.allDay), on: true) {} }
            ForEach(choices, id: \.self) { r in
                let same = minutes(r) == s.remind
                Chip(text: EventWords.remind(r, allDay: s.allDay), on: same) { if !same { set(EventChange(reminder: r)) } }
            }
        }
    }

    // MARK: The foot

    private var fresh: Bool { EventResults.fresh(group.rows[group.rows.count - 1], now, zone) }
    /// Whether Undo stands on the card: on the day of the act, while the calendar still has what Caboose wrote.
    private var undoes: Bool {
        guard !live, fresh, !group.events.contains(where: { over($0) && !$0.gone }) else { return false }
        guard group.events.count == 1 else { return true }
        let e = group.events[0]
        return !(!e.gone && n.looked[e.id] == .gone) && there(e).flatMap { shift(e, $0) } == nil
    }
    @ViewBuilder private var foot: some View {
        if n.held == nil {
            if !folder.isEmpty { Rule(); Button(folder, action: onFolder).buttonStyle(WordButton(color: Ink.text)) }
            let again = n.fault?.again
            if undoes || again != nil || slow || live {
                Rule()
                let many = !group.tapped && group.events.count > 1
                HStack(alignment: .firstTextBaseline, spacing: 8) {
                    Text(slow ? "Saving" : again != nil ? "" : EventResults.did(group, auto: auto, now, zone)).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
                    Spacer(minLength: 0)
                    if let again { Button("Try again", action: again).buttonStyle(WordButton()) } else if undoes {
                        Button(many ? "Undo all" : "Undo") { if let onUndo { onUndo() } else { desk.undo(group) } }.buttonStyle(WordButton()).disabled(n.saving)
                            .accessibilityLabel(group.tapped ? "Undo the last change" : many ? "Undo all, take back what was done to your calendar" : "Undo, take back what was done to your calendar")
                    }
                }
                .frame(minHeight: 44)
            }
        }
    }
}

/// The clocks turn through many times before the right one, so they are saved with a tap of their own.
private struct EventTimeDraft: View {
    let seen: EventSeen, zone: TimeZone, change: (EventChange) -> Void
    @State private var start: Date
    @State private var end: Date
    init(seen: EventSeen, zone: TimeZone, change: @escaping (EventChange) -> Void) { self.seen = seen; self.zone = zone; self.change = change; start = seen.begin; end = seen.end }
    var body: some View {
        EventTimes(allDay: seen.allDay, start: Binding(get: { start }, set: { end += $0.timeIntervalSince(start); start = $0 }), end: $end, zone: zone, change: change) {
            if start != seen.begin || end != seen.end {
                Button("Save") {
                    let a = Moment(start, zone).minute, b = Moment(end, zone).minute, long = end.timeIntervalSince(start) == seen.end.timeIntervalSince(seen.begin)
                    change(EventChange(start: start == seen.begin ? nil : a, end: long ? nil : b))
                }
                .buttonStyle(OutlineButton())
            }
        }
    }
}

/// Words of an event that is there already are saved when they are done, and not with each letter.
private struct EventEditField: View {
    let label: String, start: String, done: (String) -> Void
    @State private var words = ""
    @FocusState private var focus: Bool
    var body: some View {
        EventPartBox {
            TextField(label, text: $words, axis: .vertical).voice(.body).lineLimit(1...4).focused($focus).padding(.horizontal, 12).padding(.vertical, 10).frame(minHeight: 48).background(Ink.surface, in: .rect(cornerRadius: 10)).overlay { RoundedRectangle(cornerRadius: 10).strokeBorder(Ink.edge, lineWidth: 2) }
                .accessibilityLabel(label)
                // The return key of a field that grows writes a line break.
                .onChange(of: words) { _, now in if now.contains("\n") { words = now.replacingOccurrences(of: "\n", with: " ").trimmingCharacters(in: .whitespaces); done(words) } }
            Button("Save") { done(words) }.buttonStyle(OutlineButton())
        }
        .onAppear { words = start; focus = true }
    }
}
