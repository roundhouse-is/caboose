import SwiftUI

/// What a day of the trip page does with a plan. See docs/design/day-plan.md.
struct DayActs {
    let folder: Folder
    /// Makes a plan of the day in the sheet of the message box, from the words of the person. Nil where no model can.
    let make: ((Day, String) -> Void)?
    let clear: (Day) -> Void, change: (String, [Int: StopMark]) -> Void
}

extension TripStops.DayPlan {
    fileprivate var weekday: String { String(FolderTrip.on(day).prefix { $0 != " " }) }
    fileprivate func over(_ now: Date) -> Bool { day < Day(now, Zones.of(zone) ?? .current) }
}

/// What stands over the lines of a planned day: what no longer fits, or rain at a stop outside.
struct DayPlanNews: View {
    let plan: TripStops.DayPlan, now: Date, acts: TripActs
    var body: some View {
        if let day = acts.day, !plan.over(now) {
            let held = DayMaker.held(plan), broken = held.isEmpty ? [] : DayMaker.broken(plan)
            if !broken.isEmpty {
                VStack(alignment: .leading, spacing: 6) {
                    Text("The plan does not fit any more").voice(.strong)
                    ForEach(broken, id: \.stop.id) { x in Text("\(x.stop.name): \(x.why.prefix(1).lowercased() + x.why.dropFirst())").voice(.body) }
                    if let make = day.make { Button("Plan it again") { make(plan.day, "") }.buttonStyle(OutlineButton()).accessibilityLabel("Plan \(plan.weekday) again") }
                }
                .fixedSize(horizontal: false, vertical: true).padding(14).frame(maxWidth: .infinity, alignment: .leading).card(Ink.amber)
            } else if held.contains(where: \.stand.outside) { RainPart(plan: plan, now: now, day: day) }
        }
    }
}

private struct RainPart: View {
    let plan: TripStops.DayPlan, now: Date, day: DayActs
    @Environment(AppModel.self) private var app
    @State private var wet: (hours: Set<Int>, asOf: String)?
    @State private var left = ""
    private var spot: Spot? { plan.places.lazy.compactMap(\.into).first ?? plan.begin }
    private struct Key: Equatable { let day: Day, spot: Spot?, hour: Int }
    var body: some View {
        let at = DayDesk.clock(plan, now)
        VStack(spacing: 0) {
            if let wet, let r = DayMaker.rain(plan, wet.hours, now: at), left != "\(r.stop.id) \(r.hour)" { panel(r, wet.asOf) }
        }
        .task(id: Key(day: plan.day, spot: spot, hour: at.map { $0 / 60 } ?? -1)) {
            guard let spot else { return }
            let hours = await DayDesk(app).wet(spot, plan.zone, plan.day)
            wet = (hours, FolderTrip.shown(Moment(.now, .current).minute))
        }
    }
    private func panel(_ r: DayMaker.Rain, _ asOf: String) -> some View {
        let names = Dictionary(plan.items.compactMap(\.stop).map { ($0.id, $0) }) { a, _ in a }
        return VStack(alignment: .leading, spacing: 8) {
            Text("Rain from \(FolderTrip.shown(r.hour * 60)) at \(r.stop.name)").voice(.strong)
            Text(r.times.isEmpty ? "No other time of the day keeps that stop dry." : "This way it stays dry: " + r.times.sorted { $0.value < $1.value }.map { "\(names[$0.key]?.name ?? "") about \($0.value)" }.joined(separator: ", ") + ".").voice(.body)
            Text("As of \(asOf), data from MET Norway").voice(.small, Ink.soft)
            ButtonPairView {
                Button("Leave it") { left = "\(r.stop.id) \(r.hour)" }.buttonStyle(OutlineButton()).accessibilityLabel("Leave the plan as it is")
                if !r.times.isEmpty {
                    Button("Change the plan") {
                        day.change("The plan is changed", r.times.reduce(into: [:]) { l, x in if var m = names[x.key]?.mark { m.about = x.value; l[x.key] = m } })
                    }
                    .buttonStyle(OutlineButton())
                }
            }
        }
        .fixedSize(horizontal: false, vertical: true).padding(14).frame(maxWidth: .infinity, alignment: .leading).card()
    }
}

/// What stands under the lines of a day: a long drive, and the way to a plan or out of one.
struct DayPlanPart: View {
    let plan: TripStops.DayPlan, now: Date, acts: TripActs, town: String, stops: [Stop]
    @Environment(\.openURL) private var open
    @State private var asking = false
    var body: some View {
        if !plan.over(now) {
            let long = DayMaker.drives(plan)
            VStack(alignment: .leading, spacing: 8) {
                ForEach(Array(long.enumerated()), id: \.offset) { _, x in Text("The drive to \(x.name) is about \(x.km) km, with no stop planned on it.").voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true) }
                // Nothing is known of a range or of a free point, so the line only opens the maps app.
                if !long.isEmpty, DayMaker.electric(plan, stops), let u = MapLink.search("EV charging station" + (town.isEmpty ? "" : " \(town)")) {
                    Button("Charging points on the map") { open(MapLink.app(u)) }.buttonStyle(WordButton(color: Ink.text)).accessibilityLabel("Charging points on the map, in the maps app")
                }
                if let day = acts.day { make(day) }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
        }
    }
    @ViewBuilder private func make(_ day: DayActs) -> some View {
        if !DayMaker.held(plan).isEmpty {
            Button("Clear the plan of \(plan.weekday)") { day.clear(plan.day) }.buttonStyle(WordButton(color: Ink.soft))
        } else if let make = day.make {
            let gap = DayMaker.gap(DayMaker.frame(plan, DayWish(), now: DayDesk.clock(plan, now)), booked: plan.items.contains { $0.row != nil })
            if !gap.isEmpty {
                if !plan.items.isEmpty { Text(gap).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true) }
                Button("Plan this day") { asking = true }.buttonStyle(OutlineButton()).accessibilityLabel("Plan \(FolderTrip.on(plan.day))")
                    .sheetUnderLock(isPresented: $asking) { WishSheet(folder: day.folder, plan: plan) { w in asking = false; make(plan.day, w) } }
            }
        }
    }
}

/// What the person wants of a day, and what a plan goes by, one line each with where it comes from.
private struct WishSheet: View {
    let folder: Folder, plan: TripStops.DayPlan, onMake: (String) -> Void
    @Environment(AppModel.self) private var app
    @Environment(\.dynamicTypeSize) private var large
    @State private var wish = ""
    @State private var today: [String] = []
    /// The line that is changed, "+" for a new one.
    @State private var changing: String?
    @State private var words = ""
    private struct Goes { let words: String, from: String; var memory: AboutThing? }
    private var known: [Goes] {
        let by = plan.driven.contains(true) ? Goes(words: "By car", from: "From your booking") : plan.last.map { Goes(words: $0.words, from: "As you went last") }
            ?? Goes(words: "On foot, and further by public transport", from: "Unless you say otherwise")
        return [by] + DayDesk.lines(app).map { Goes(words: DayDesk.words($0), from: "From About me", memory: $0) } + DayDesk.notes(folder).map { Goes(words: $0, from: "Said for this trip") }
    }
    var body: some View {
        let known = known, all = known + today.map { Goes(words: $0, from: "Only for this day") }
        SheetPage(title: "Plan \(FolderTrip.on(plan.day).prefix { $0 != " " })") {
            VStack(alignment: .leading, spacing: 4) {
                HintField(name: "What would you like to do?", hint: "Coast, a short walk, lunch somewhere nice", text: $wish)
                Text("You can leave this empty.").voice(.small, Ink.soft)
            }
            Button("Make a plan") { onMake(([wish.trimmingCharacters(in: .whitespacesAndNewlines)] + today).filter { !$0.isEmpty }.joined(separator: ". ")) }.buttonStyle(MainButton())
            Text("Caboose plans with this").voice(.strong).padding(.top, 8).accessibilityAddTraits(.isHeader)
            VStack(alignment: .leading, spacing: 0) {
                ForEach(Array(all.enumerated()), id: \.offset) { i, g in
                    if i > 0 { Rule() }
                    // Beside the button a long word would break in two at the largest text.
                    (large.isAccessibilitySize ? AnyLayout(VStackLayout(alignment: .leading, spacing: 2)) : AnyLayout(HStackLayout(spacing: 8))) {
                        VStack(alignment: .leading, spacing: 2) { Text(g.words).voice(.body); Text(g.from).voice(.small, Ink.soft) }.fixedSize(horizontal: false, vertical: true).frame(maxWidth: .infinity, alignment: .leading)
                        Button("Change") { changing = g.words; words = i == 0 ? "" : g.words }.buttonStyle(WordButton()).fixedSize().accessibilityLabel("Change \(g.words)")
                    }
                    .padding(.vertical, 8)
                }
            }
            .padding(.horizontal, 14).card()
            if let from = changing { change(from, known.first { $0.words == from }?.memory) } else {
                Button("Add something") { changing = "+"; words = "" }.buttonStyle(WordButton()).accessibilityLabel("Add something that a plan goes by")
            }
        }
    }
    private func change(_ from: String, _ old: AboutThing?) -> some View {
        let said = words.trimmingCharacters(in: .whitespacesAndNewlines)
        func done(_ keep: () -> Void) { today.removeAll { $0 == from }; keep(); changing = nil; words = "" }
        return VStack(alignment: .leading, spacing: 8) {
            Text(from == "+" ? "What should a plan go by?" : "Instead of \"\(from)\"").voice(.strong).fixedSize(horizontal: false, vertical: true)
            HintField(name: "What a plan goes by", hint: "No walks over 1 km", text: $words)
            Group {
                Button("Only for this day") { done { today.append(said) } }
                Button("For this trip") { done { app.folders.work.goesBy(folder, said, from) } }
                Button("For every trip") { done { DayDesk.always(app, old, said) } }
            }
            .buttonStyle(OutlineButton()).disabled(said.isEmpty)
            Text("For every trip, it is kept in About me.").voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
            Button("Cancel") { changing = nil; words = "" }.buttonStyle(WordButton(color: Ink.soft))
        }
        .padding(14).frame(maxWidth: .infinity, alignment: .leading).card()
    }
}

/// The plan of a day in a chat: a proposal with its sources, a plan that is used, or why there is none.
struct DayPlanCard: View {
    let card: PlanCard, live: Bool, onTap: (PlanCard.State) -> Void
    @Environment(\.openURL) private var open
    @Environment(Router.self) private var router
    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            Text(card.title).voice(.title).accessibilityAddTraits(.isHeader)
            if card.missing != nil {
                Text(card.why).voice(.body)
                if card.missing == .search { Button("Web search") { router.settingsFocus = .search; router.showSettings = true }.buttonStyle(OutlineButton()).accessibilityLabel("Open the settings of the web search") }
            } else {
                ForEach(Array(card.changes.enumerated()), id: \.offset) { _, c in Text(c).voice(.body) }
                if card.state == .newer { Text("A newer plan took its place.").voice(.small, Ink.soft) } else { plan }
            }
        }
        .fixedSize(horizontal: false, vertical: true).padding(14).frame(maxWidth: .infinity, alignment: .leading)
        .card(card.state == .open && live && card.missing == nil ? Ink.edge : Ink.line)
    }
    @ViewBuilder private var plan: some View {
        let small = card.state != .open
        ForEach(Array(card.lines.enumerated()), id: \.offset) { _, x in
            VStack(alignment: .leading, spacing: 2) {
                if !x.way.isEmpty { Text(x.way).voice(.small, Ink.soft) }
                Text("\(x.time)  \(x.name)".trimmingCharacters(in: .whitespaces) + (x.booked ? ", booked" : "")).voice(x.booked ? .body : .strong)
                if !small {
                    ForEach(Array(x.said.enumerated()), id: \.offset) { _, s in Text(s).voice(.small) }
                    if let u = URL(string: x.url), !x.url.isEmpty { Button("Open its page") { open(u) }.buttonStyle(WordButton()).accessibilityLabel("Open the page of \(x.name)") }
                }
            }
        }
        if !card.sum.isEmpty { Text(card.sum).voice(.body) }
        ForEach(Array(card.notes.enumerated()), id: \.offset) { _, n in Text(n).voice(.small) }
        if !small, !card.left.isEmpty {
            VStack(alignment: .leading, spacing: 2) {
                Text("Left out").voice(.smallStrong, Ink.soft)
                ForEach(Array(card.left.enumerated()), id: \.offset) { _, l in Text("\(l.name): \(l.why.prefix(1).lowercased() + l.why.dropFirst())").voice(.small) }
            }
        }
        switch card.state {
        case .used:
            Text("On the day. Nothing is booked, and nothing rings.").voice(.small, Ink.soft)
            if live { Button("Undo") { onTap(.back) }.buttonStyle(OutlineButton()).accessibilityLabel("Undo, take the plan of \(card.named) back") }
        case .left: Text("Not used.").voice(.small, Ink.soft)
        case .back: Text("Taken back. The day is as it was before.").voice(.small, Ink.soft)
        case .open where live:
            ActionPair { Button("Not this") { onTap(.left) }.buttonStyle(OutlineButton()).accessibilityLabel("Do not use this plan") } main: { Button("Use this plan") { onTap(.used) }.buttonStyle(MainButton()) }
            Text("Want it different? Write it below, for example \"start later\".").voice(.small, Ink.soft)
        default: EmptyView()
        }
    }
}

/// The first card while something planned comes before the next booking. `booked` opens the card of that.
struct PlannedNext<Booked: View>: View {
    let plan: TripStops.DayPlan, item: TripStops.Item, stop: PlannedStop, town: String, skip: ((FolderEntry) -> Void)?, booked: MomentCard.Card?
    @ViewBuilder let bookedCard: () -> Booked
    @Environment(\.openURL) private var open
    @State private var opened = false
    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            VStack(alignment: .leading, spacing: 6) {
                Stencil("Next, planned", Ink.text).dynamicTypeSize(...DynamicTypeSize.accessibility1)
                Text("about \(stop.mark.about)").font(.largeTitle).fontWeight(.heavy).foregroundStyle(Ink.text)
                Text(stop.name).voice(.title)
                if let w = item.way { Text("Leave about \(FolderTrip.shown(max(item.at / 60 - w.minutes, 0))). \(w.words).").voice(.body) }
                if !stop.address.isEmpty { Text(stop.address).voice(.body) }
                StopSource(stop: stop, day: plan.day)
                ActionPair {
                    if let skip { Button("Skip it") { skip(stop.entry) }.buttonStyle(OutlineButton()).accessibilityLabel("Skip \(stop.name)") }
                } main: {
                    if let u = MapLink.directions(TripStops.search(stop, town), item.way?.by.rawValue ?? "") { Button("Directions") { open(MapLink.app(u)) }.buttonStyle(MainButton()).accessibilityLabel("Directions to \(stop.name)") }
                }
                .padding(.top, 4)
            }
            .fixedSize(horizontal: false, vertical: true).padding(14)
            if let booked {
                Rule()
                Button { opened = true } label: {
                    VStack(alignment: .leading, spacing: 2) {
                        Text("Booked next").voice(.small, Ink.soft)
                        Text([booked.time ?? "", booked.title].filter { !$0.isBlank }.joined(separator: "  ")).voice(.strong).multilineTextAlignment(.leading)
                    }
                    .fixedSize(horizontal: false, vertical: true).padding(14).frame(maxWidth: .infinity, minHeight: 48, alignment: .leading).contentShape(.rect)
                }
                .buttonStyle(.plain).accessibilityHint("Opens the booking")
                .sheetUnderLock(isPresented: $opened) { SheetPage(title: booked.title) { bookedCard() } }
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading).card(Ink.edge)
    }
}

/// When a planned place is open and who says so. Nothing for a stop that the person put there.
struct StopSource: View {
    let stop: PlannedStop, day: Day
    var body: some View {
        if stop.mark.made {
            VStack(alignment: .leading, spacing: 3) {
                Text(PlanCard.hours(stop.mark.hours, stop.mark.site, day, stop.mark.holiday)).voice(.small)
                if stop.mark.meal { Text(PlanCard.meal).voice(.small, Ink.soft) }
            }
            .fixedSize(horizontal: false, vertical: true)
        }
    }
}
