import SwiftUI

/// The forecast of a weather step: now, today (or a focused future day), and on a tap the metric switch, hours, and 6 coming days
/// with inline single-open step timelines. VoiceOver reads the collapsed summary as one sentence.
struct WeatherCardView: View {
    let card: WeatherCard
    /// The steps of the answer, shown under the foot on a tap.
    var steps: [Step] = []
    /// In Live the source stands beside the time and opens nothing, and today, rain and wind share a row, so the card is lower.
    var talk = false

    @State private var more = false
    @State private var details = false
    @State private var metric: WeatherCard.Metric = .temperature
    @State private var expandedDay: String?
    @State private var showAllHours = false
    @AccessibilityFocusState private var focusedDay: String?
    @Environment(\.dynamicTypeSize) private var type
    @Environment(\.accessibilityReduceMotion) private var still
    @ScaledMetric(relativeTo: .subheadline) private var rowIconMetric: CGFloat = 18

    init(card: WeatherCard, steps: [Step] = [], talk: Bool = false) {
        self.card = card
        self.steps = steps
        self.talk = talk
        _expandedDay = State(initialValue: Self.initialExpandedDay(for: card))
    }

    private static func initialExpandedDay(for card: WeatherCard) -> String? {
        guard let d = card.focusDay, let daySteps = d.steps, !daySteps.isEmpty else { return nil }
        return d.date
    }

    private var iconSize: CGFloat { min(rowIconMetric, 27) }
    private var twelve: Bool { Weather.twelve() }

    private func animate(_ work: () -> Void) {
        withAnimation(still ? nil : .snappy(duration: 0.22), work)
    }

    var body: some View {
        let s = card.shown(seen: .now, twelve: twelve)
        VStack(alignment: .leading, spacing: 0) {
            VStack(alignment: .leading, spacing: 10) {
                head(s)
                now(s)
                if talk, !type.isAccessibilitySize {
                    WeatherThree {
                        part(s.dayLabel, s.today)
                        rainPart(s)
                        part("Wind", s.wind)
                    }
                    .padding(.vertical, 8)
                    .overlay(alignment: .top) { rule }
                } else {
                    VStack(spacing: 0) {
                        row(s.dayLabel, s.today)
                        row(s.rainLabel, s.rain)
                        row("Wind", s.wind)
                    }
                }
            }
            .accessibilityElement(children: .ignore)
            .accessibilityLabel(card.spoken(seen: .now, twelve: twelve))
            .accessibilityIdentifier("weather-card")
            Button { animate { more.toggle() } } label: {
                HStack(alignment: .firstTextBaseline) {
                    Text(s.more).voice(.strong).multilineTextAlignment(.leading)
                    Spacer(minLength: 8)
                    Image(systemName: "chevron.right").font(.caption.bold()).foregroundStyle(Ink.soft).rotationEffect(.degrees(more ? 90 : 0)).accessibilityHidden(true)
                }
                .frame(maxWidth: .infinity, minHeight: 48, alignment: .leading).contentShape(.rect)
            }
            .buttonStyle(.plain)
            .accessibilityLabel("\(s.more), \(more ? "expanded" : "collapsed")")
            .accessibilityIdentifier("weather-more")
            .overlay(alignment: .top) { rule }
            if more { coming(s) }
            if !talk {
                Button { animate { details.toggle() } } label: {
                    HStack(alignment: .firstTextBaseline, spacing: 8) {
                        Text(s.credit).voice(.small, Ink.soft)
                        Spacer(minLength: 0)
                        if !steps.isEmpty { Text(details ? "hide" : "show").voice(.small, Ink.faint).accessibilityHidden(true) }
                    }
                    .frame(maxWidth: .infinity, minHeight: 48, alignment: .leading).contentShape(.rect)
                }
                .buttonStyle(.plain)
                .disabled(steps.isEmpty)
                .accessibilityHint(steps.isEmpty ? "" : "Shows the step that read the forecast")
                .overlay(alignment: .top) { rule }
            }
            if details, !steps.isEmpty { TrackView(steps: steps, open: true).padding(.bottom, 8) }
        }
        .padding(.horizontal, 14).padding(.top, 12).padding(.bottom, talk ? 6 : 2)
        .frame(maxWidth: .infinity, alignment: .leading)
        .clipShape(.rect(cornerRadius: 14))
        .card()
        .onChange(of: card) { _, new in
            metric = .temperature
            expandedDay = Self.initialExpandedDay(for: new)
            showAllHours = false
        }
    }

    private var rule: some View { Rectangle().fill(Ink.line).frame(height: 1).accessibilityHidden(true) }

    @ViewBuilder private func head(_ s: WeatherCard.Shown) -> some View {
        let l = type.isAccessibilitySize ? AnyLayout(VStackLayout(alignment: .leading, spacing: 2)) : AnyLayout(HStackLayout(alignment: .firstTextBaseline, spacing: 8))
        l {
            Stencil(s.head, Ink.soft)
            if !type.isAccessibilitySize { Spacer(minLength: 0) }
            Text(talk ? s.source : s.asOf).voice(.small, Ink.soft)
        }
    }

    @ViewBuilder private func now(_ s: WeatherCard.Shown) -> some View {
        let heroIcon = card.focusDay != nil ? card.focusDay?.sky : card.sky
        if type.isAccessibilitySize {
            VStack(alignment: .leading, spacing: 4) {
                HStack(alignment: .center, spacing: 10) {
                    Image(systemName: Self.icon(heroIcon)).font(.system(size: 30)).symbolRenderingMode(.monochrome).foregroundStyle(Ink.text).accessibilityHidden(true)
                    Text(s.temp).voice(.display(44)).fixedSize()
                }
                if !s.sky.isEmpty { Text(s.sky).voice(.title) }
                if !s.feels.isEmpty { Text(s.feels).voice(.small, Ink.soft) }
            }
        } else {
            HStack(alignment: .center, spacing: 12) {
                Image(systemName: Self.icon(heroIcon)).font(.system(size: 30)).symbolRenderingMode(.monochrome).foregroundStyle(Ink.text).accessibilityHidden(true)
                Text(s.temp).voice(.display(44)).fixedSize()
                VStack(alignment: .leading, spacing: 2) {
                    if !s.sky.isEmpty { Text(s.sky).voice(.title) }
                    if !s.feels.isEmpty { Text(s.feels).voice(.small, Ink.soft) }
                }
            }
        }
    }

    /// A word and its number stay on one line.
    private func part(_ label: String, _ value: String) -> some View {
        VStack(alignment: .leading, spacing: 0) {
            Text(label).voice(.small, Ink.soft)
            Text(value.replacing(/(\p{L}) (?=\d)/) { "\($0.1)\u{A0}" }).voice(.strong).multilineTextAlignment(.leading)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }

    /// Live collapsed rain cell: shows chance on line 1 and amount quietly on line 2 when both exist.
    private func rainPart(_ s: WeatherCard.Shown) -> some View {
        VStack(alignment: .leading, spacing: 1) {
            Text(s.rainLabel).voice(.small, Ink.soft)
            Text(s.rainPrimary.replacing(/(\p{L}) (?=\d)/) { "\($0.1)\u{A0}" }).voice(.strong).multilineTextAlignment(.leading)
            if let sub = s.rainSecondary {
                Text(sub).voice(.small, Ink.soft).multilineTextAlignment(.leading)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }

    @ViewBuilder private func row(_ label: String, _ value: String) -> some View {
        let l = type.isAccessibilitySize ? AnyLayout(VStackLayout(alignment: .leading, spacing: 0)) : AnyLayout(HStackLayout(alignment: .firstTextBaseline, spacing: 12))
        l {
            Text(label).voice(.small, Ink.soft).frame(minWidth: type.isAccessibilitySize ? nil : 72, alignment: .leading)
            Text(value).voice(.strong)
        }
        .frame(maxWidth: .infinity, minHeight: 40, alignment: .leading)
        .overlay(alignment: .top) { rule }
    }

    // MARK: Expanded Proposal A

    @ViewBuilder private func coming(_ s: WeatherCard.Shown) -> some View {
        let bounds = card.dayBounds()
        let showLegacyNote = !card.days.isEmpty && !card.hasAnySavedSteps
        let legacyFocus = card.focusDay != nil && card.focusDay?.steps == nil
        let showTopTodaySteps = card.focusDay == nil && card.todaySteps != nil
        let showLegacyTopHours = (card.focusDay == nil && card.todaySteps == nil && !card.hours.isEmpty)
            || (legacyFocus && !(card.focusHours ?? []).isEmpty)

        VStack(alignment: .leading, spacing: 10) {
            Segmented(options: WeatherCard.Metric.allCases.map(\.rawValue), selected: metric.rawValue, idPrefix: "weather-metric") { picked in
                if let m = WeatherCard.Metric(rawValue: picked), m != metric {
                    animate { metric = m }
                }
            }
            .padding(.top, 8)

            if metric == .rain, card.isAmountOnlyRegion {
                Text("Chance not given here. Showing total amount per day.")
                    .voice(.small, Ink.faint)
                    .fixedSize(horizontal: false, vertical: true)
            }

            if showLegacyNote {
                let extra = card.hasLegacyChanceOnly ? " Amount was not stored alongside chance." : ""
                Text("Step timelines were not saved in this older forecast.\(extra)")
                    .voice(.small, Ink.faint)
                    .fixedSize(horizontal: false, vertical: true)
            }

            if showTopTodaySteps {
                let upcoming = card.nextTodaySteps
                if !upcoming.isEmpty {
                    todayStepsSection(upcoming)
                }
            } else if showLegacyTopHours {
                legacyHoursSection(s)
            }

            if !card.days.isEmpty {
                daysSection(bounds: bounds)
            }
        }
        .padding(.bottom, 10)
    }

    @ViewBuilder private func todayStepsSection(_ upcoming: [WeatherCard.Step]) -> some View {
        let hourly = upcoming.filter { WeatherCard.stepSpan($0) == 1 }
        let sixHour = upcoming.filter { WeatherCard.stepSpan($0) == 6 }
        let isMixed = !hourly.isEmpty && !sixHour.isEmpty
        let hasSix = !sixHour.isEmpty
        let bounds = card.stepBounds(upcoming, fallbackLow: card.low, fallbackHigh: card.high)
        VStack(alignment: .leading, spacing: 0) {
            Stencil(card.nextHoursHeader(upcoming), Ink.soft)
                .padding(.top, 4)
                .padding(.bottom, 4)
                .accessibilityAddTraits(.isHeader)
            ForEach(Array(hourly.enumerated()), id: \.offset) { idx, step in
                stepRow(step, bounds: bounds, showTopRule: idx > 0, reserveRangeWidth: false, track: Ink.line)
            }
            if let firstSix = sixHour.first {
                if isMixed {
                    divider(card.dividerLabel(firstSix, twelve: twelve))
                }
                ForEach(Array(sixHour.enumerated()), id: \.offset) { idx, step in
                    stepRow(step, bounds: bounds, showTopRule: idx > 0 || !isMixed, reserveRangeWidth: hasSix, track: Ink.line)
                }
                if metric == .rain, sixHour.contains(where: { $0.mm != nil }) {
                    Text("Each rain amount is the total for that 6-hour block.")
                        .voice(.small, Ink.faint)
                        .fixedSize(horizontal: false, vertical: true)
                        .padding(.top, 6)
                }
            }
        }
    }

    @ViewBuilder private func legacyHoursSection(_ s: WeatherCard.Shown) -> some View {
        let source = card.focusDay != nil ? (card.focusHours ?? []) : card.hours
        let label = card.focusDay != nil ? "\(s.dayLabel) · Hourly" : "Next hours · Hourly"
        VStack(alignment: .leading, spacing: 0) {
            Stencil(label, Ink.soft)
                .padding(.top, 4)
                .padding(.bottom, 4)
                .accessibilityAddTraits(.isHeader)
            if metric == .wind {
                Text("Hourly wind was not saved in this older forecast.")
                    .voice(.small, Ink.faint)
                    .fixedSize(horizontal: false, vertical: true)
                    .padding(.vertical, 6)
            } else {
                let minT = source.map(\.temp).min() ?? 0
                let maxT = source.map(\.temp).max() ?? 0
                let anyChance = source.contains { $0.chance != nil }
                let maxMm = source.compactMap { $0.chance == nil ? $0.mm : nil }.max() ?? 0
                ForEach(Array(source.enumerated()), id: \.offset) { idx, h in
                    let step = WeatherCard.Step(at: h.at, span: 1, temp: h.temp, high: nil, low: nil, sky: h.sky,
                                                chance: h.chance, mm: h.chance == nil ? h.mm : nil, wind: nil, gust: nil)
                    stepRow(step, bounds: (minT, maxT, anyChance, maxMm, 0, 0), showTopRule: idx > 0, reserveRangeWidth: false, track: Ink.line)
                }
            }
        }
    }

    private func daysSection(bounds: (minTemp: Double, maxTemp: Double, anyChance: Bool, maxAmount: Double, maxWind: Double)) -> some View {
        let caption: String = switch metric {
        case .temperature: "Coming days · \(card.degValue(bounds.minTemp))° to \(card.degValue(bounds.maxTemp))°"
        case .rain: bounds.anyChance ? "Coming days · chance and total" : "Coming days · total amount"
        case .wind: "Coming days · peak wind"
        }
        return VStack(alignment: .leading, spacing: 0) {
            Stencil(caption, Ink.soft)
                .padding(.top, 6)
                .padding(.bottom, 4)
                .accessibilityAddTraits(.isHeader)
            ForEach(Array(card.days.enumerated()), id: \.element.date) { idx, d in
                let isOpen = expandedDay == d.date && !(d.steps ?? []).isEmpty
                let prevIsOpen = idx > 0 && expandedDay == card.days[idx - 1].date && !(card.days[idx - 1].steps ?? []).isEmpty
                dayRow(d, idx: idx, isOpen: isOpen, prevIsOpen: prevIsOpen, bounds: bounds)
                if isOpen, let daySteps = d.steps, !daySteps.isEmpty {
                    timelinePanel(d, rawSteps: daySteps)
                }
            }
        }
    }

    @ViewBuilder private func dayRow(
        _ d: WeatherCard.Day,
        idx: Int,
        isOpen: Bool,
        prevIsOpen: Bool,
        bounds: (minTemp: Double, maxTemp: Double, anyChance: Bool, maxAmount: Double, maxWind: Double)
    ) -> some View {
        let hasSteps = !(d.steps ?? []).isEmpty
        let bar = dayBar(d, bounds: bounds)
        let content = dayRowBody(d, isOpen: isOpen, hasSteps: hasSteps, bar: bar)
            .padding(.horizontal, isOpen ? 14 : 0)
            .padding(.vertical, 8)
            .frame(maxWidth: .infinity, minHeight: 48, alignment: .leading)
            .background(isOpen ? Ink.raised : .clear)
            .padding(.horizontal, isOpen ? -14 : 0)
            .overlay(alignment: .top) {
                if isOpen {
                    Rectangle().fill(Ink.edge).frame(height: 1).accessibilityHidden(true)
                } else if idx > 0, !prevIsOpen {
                    rule
                }
            }

        if hasSteps {
            Button {
                animate {
                    if expandedDay == d.date {
                        expandedDay = nil
                        showAllHours = false
                    } else {
                        expandedDay = d.date
                        showAllHours = false
                    }
                }
            } label: {
                content.contentShape(.rect)
            }
            .buttonStyle(.plain)
            .accessibilityElement(children: .ignore)
            .accessibilityLabel(card.daySpoken(d, metric: metric))
            .accessibilityValue(isOpen ? "Expanded" : "Collapsed")
            .accessibilityAddTraits(.isButton)
            .accessibilityFocused($focusedDay, equals: d.date)
            .accessibilityIdentifier("weather-day-\(d.date)")
        } else {
            content
                .accessibilityElement(children: .ignore)
                .accessibilityLabel(card.daySpoken(d, metric: metric))
        }
    }

    @ViewBuilder private func dayRowBody(_ d: WeatherCard.Day, isOpen: Bool, hasSteps: Bool, bar: WeatherCard.BarSpan) -> some View {
        let shortName = card.shortDay(d.date)
        let skyText = dayMidText(d)
        let readout = dayReadout(d)
        if type.isAccessibilitySize {
            VStack(alignment: .leading, spacing: 4) {
                ViewThatFits(in: .horizontal) {
                    HStack(alignment: .center, spacing: 8) {
                        HStack(alignment: .center, spacing: 8) {
                            Image(systemName: Self.icon(d.sky))
                                .font(.system(size: min(iconSize, 27)))
                                .symbolRenderingMode(.monochrome)
                                .foregroundStyle(Ink.text)
                                .accessibilityHidden(true)
                            Text(shortName).voice(.strong).fixedSize(horizontal: true, vertical: false)
                        }
                        Spacer(minLength: 4)
                        HStack(alignment: .center, spacing: 6) {
                            Text(readout.headline).voice(.strong).fixedSize(horizontal: true, vertical: false)
                            if hasSteps {
                                Image(systemName: isOpen ? "chevron.up" : "chevron.right")
                                    .font(.caption.bold())
                                    .foregroundStyle(Ink.soft)
                                    .accessibilityHidden(true)
                            }
                        }
                    }
                    VStack(alignment: .leading, spacing: 2) {
                        HStack(alignment: .center, spacing: 8) {
                            Image(systemName: Self.icon(d.sky))
                                .font(.system(size: min(iconSize, 27)))
                                .symbolRenderingMode(.monochrome)
                                .foregroundStyle(Ink.text)
                                .accessibilityHidden(true)
                            Text(shortName).voice(.strong)
                            Spacer(minLength: 4)
                            if hasSteps {
                                Image(systemName: isOpen ? "chevron.up" : "chevron.right")
                                    .font(.caption.bold())
                                    .foregroundStyle(Ink.soft)
                                    .accessibilityHidden(true)
                            }
                        }
                        Text(readout.headline).voice(.strong)
                    }
                }
                if !skyText.isEmpty { Text(skyText).voice(.small, Ink.soft) }
                if let detail = readout.detail { Text(detail).voice(.small, Ink.soft) }
                MetricBar(span: bar, track: isOpen ? Ink.surface : Ink.line)
            }
        } else {
            HStack(alignment: .center, spacing: 8) {
                Image(systemName: Self.icon(d.sky))
                    .font(.system(size: iconSize))
                    .symbolRenderingMode(.monochrome)
                    .foregroundStyle(Ink.text)
                    .frame(width: iconSize + 2)
                    .accessibilityHidden(true)
                Text(shortName)
                    .voice(.smallStrong)
                    .frame(minWidth: 52, alignment: .leading)
                VStack(alignment: .leading, spacing: 3) {
                    if !skyText.isEmpty {
                        Text(skyText)
                            .captionText(weight: 400, color: Ink.soft)
                            .lineLimit(1)
                    }
                    MetricBar(span: bar, track: isOpen ? Ink.surface : Ink.line)
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                VStack(alignment: .trailing, spacing: 0) {
                    Text(readout.primary).voice(.smallStrong).monospacedDigit()
                    if let sub = readout.secondary {
                        Text(sub).captionText(weight: 400, color: Ink.soft).monospacedDigit()
                    }
                }
                .fixedSize(horizontal: true, vertical: false)
                if hasSteps {
                    Image(systemName: isOpen ? "chevron.up" : "chevron.right")
                        .font(.caption.bold())
                        .foregroundStyle(Ink.soft)
                        .frame(width: 12)
                        .accessibilityHidden(true)
                }
            }
        }
    }

    private func dayMidText(_ d: WeatherCard.Day) -> String {
        switch metric {
        case .temperature, .wind:
            guard let w = Weather.sky(d.sky), let f = w.first else { return "" }
            return f.uppercased() + w.dropFirst()
        case .rain:
            return Weather.kind(d.sky)
        }
    }

    private func dayReadout(_ d: WeatherCard.Day) -> (primary: String, secondary: String?, headline: String, detail: String?) {
        switch metric {
        case .temperature:
            let t = "\(card.degValue(d.high))° / \(card.degValue(d.low))°"
            return (t, nil, t, nil)
        case .rain:
            let amt = WeatherCard.effectiveAmount(d.rain, hasSteps: d.steps != nil)
            let pair = WeatherCard.rainPair(chance: d.rain.chance, mm: amt, units: card.units)
            if let c = d.rain.chance, amt != nil {
                return (pair.primary, pair.secondary, "\(c)%", WeatherCard.rainSummary(chance: c, mm: amt, units: card.units, labelBoth: true))
            }
            return (pair.primary, pair.secondary, pair.primary, nil)
        case .wind:
            let main = "\(card.speedValue(d.wind)) \(card.speedUnit)"
            let gust = d.gust.map { "gusts \(card.speedValue($0))" }
            return (main, gust, main, gust.map { "Gusts: \(card.speedValue(d.gust ?? 0)) \(card.speedUnit)" })
        }
    }

    private func dayBar(
        _ d: WeatherCard.Day,
        bounds: (minTemp: Double, maxTemp: Double, anyChance: Bool, maxAmount: Double, maxWind: Double)
    ) -> WeatherCard.BarSpan {
        switch metric {
        case .temperature:
            return WeatherCard.tempBar(low: d.low, high: d.high, minBound: bounds.minTemp, maxBound: bounds.maxTemp)
        case .rain:
            let amt = WeatherCard.effectiveAmount(d.rain, hasSteps: d.steps != nil)
            return WeatherCard.rainBar(chance: d.rain.chance, mm: amt, anyChance: bounds.anyChance, maxAmount: bounds.maxAmount, floorMm: 5.0)
        case .wind:
            return WeatherCard.windBar(speed: d.wind, maxSpeed: bounds.maxWind, units: card.units)
        }
    }

    private func timelinePanel(_ d: WeatherCard.Day, rawSteps: [WeatherCard.Step]) -> some View {
        let slice = card.sliceSteps(rawSteps, showAllHourly: showAllHours)
        let bounds = card.stepBounds(rawSteps, fallbackLow: d.low, fallbackHigh: d.high)
        let hasSix = !slice.sixHour.isEmpty
        let shortName = card.shortDay(d.date)
        let fullName = card.fullDay(d.date)
        let hasAnySixRainAmount = slice.sixHour.contains { $0.mm != nil }

        return VStack(alignment: .leading, spacing: 0) {
            HStack(alignment: .firstTextBaseline, spacing: 8) {
                Stencil(card.timelineHeader(d), Ink.soft)
                    .accessibilityLabel(card.timelineSpokenHeader(d))
                    .accessibilityAddTraits(.isHeader)
                Spacer(minLength: 4)
                if !type.isAccessibilitySize {
                    if !slice.isMixed, slice.hasHourlyToggle, !slice.isShowingAllHourly,
                       let first = slice.hourly.first, let last = slice.hourly.last {
                        Text("\(card.stepClock(first, twelve: twelve)) to \(card.stepClock(last, twelve: twelve))")
                            .captionText(weight: 400, color: Ink.faint)
                            .accessibilityHidden(true)
                    } else if !slice.isMixed, hasSix {
                        Text("\(slice.sixHour.count) blocks")
                            .captionText(weight: 400, color: Ink.faint)
                            .accessibilityHidden(true)
                    }
                }
            }
            .padding(.top, 4)
            .padding(.bottom, 6)

            ForEach(Array(slice.hourly.enumerated()), id: \.offset) { _, step in
                stepRow(step, bounds: bounds, showTopRule: true, reserveRangeWidth: false, track: Ink.surface)
            }

            if let firstSix = slice.firstSixHour {
                if slice.isMixed {
                    divider(card.dividerLabel(firstSix, twelve: twelve))
                }
                ForEach(Array(slice.sixHour.enumerated()), id: \.offset) { idx, step in
                    stepRow(step, bounds: bounds, showTopRule: idx > 0 || !slice.isMixed, reserveRangeWidth: hasSix, track: Ink.surface)
                }
            }

            if metric == .rain, hasSix, hasAnySixRainAmount {
                Text("Each rain amount is the total for that 6-hour block.")
                    .voice(.small, Ink.faint)
                    .fixedSize(horizontal: false, vertical: true)
                    .padding(.top, 6)
            }

            if slice.hasHourlyToggle || slice.showCollapseFooter {
                let actions = type.isAccessibilitySize
                    ? AnyLayout(VStackLayout(alignment: .leading, spacing: 0))
                    : AnyLayout(HStackLayout(alignment: .center, spacing: 12))
                actions {
                    if slice.hasHourlyToggle {
                        Button {
                            animate { showAllHours.toggle() }
                        } label: {
                            Text(slice.isShowingAllHourly ? "Show fewer hours" : "Show all \(slice.totalHourly) hours")
                                .voice(.smallStrong, Ink.text)
                                .underline()
                                .frame(minHeight: 48, alignment: .leading)
                                .contentShape(.rect)
                        }
                        .buttonStyle(.plain)
                    }
                    if !type.isAccessibilitySize { Spacer(minLength: 0) }
                    if slice.showCollapseFooter {
                        Button {
                            animate {
                                expandedDay = nil
                                showAllHours = false
                            }
                            focusedDay = d.date
                        } label: {
                            Text("Collapse \(shortName)")
                                .voice(.smallStrong, Ink.text)
                                .underline()
                                .frame(minHeight: 48, alignment: .leading)
                                .contentShape(.rect)
                        }
                        .buttonStyle(.plain)
                        .accessibilityLabel("Collapse \(fullName)")
                    }
                }
                .overlay(alignment: .top) { rule }
                .padding(.top, 4)
            }
        }
        .padding(.horizontal, 14)
        .padding(.bottom, 8)
        .background(Ink.raised)
        .padding(.horizontal, -14)
        .overlay(alignment: .bottom) {
            Rectangle().fill(Ink.edge).frame(height: 1).accessibilityHidden(true)
        }
    }

    private func divider(_ text: String) -> some View {
        Stencil(text, Ink.faint)
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(.top, 8)
            .padding(.bottom, 5)
            .overlay(alignment: .top) {
                Rectangle().fill(Ink.edge).frame(height: 2).accessibilityHidden(true)
            }
    }

    @ViewBuilder private func stepRow(
        _ step: WeatherCard.Step,
        bounds: (minTemp: Double, maxTemp: Double, anyChance: Bool, maxAmount1h: Double, maxAmount6h: Double, maxWind: Double),
        showTopRule: Bool,
        reserveRangeWidth: Bool,
        track: Color
    ) -> some View {
        let timeText = card.stepClock(step, twelve: twelve)
        let bar = stepBar(step, bounds: bounds)
        let value = stepReadout(step)

        Group {
            if type.isAccessibilitySize {
                VStack(alignment: .leading, spacing: 3) {
                    ViewThatFits(in: .horizontal) {
                        HStack(alignment: .firstTextBaseline, spacing: 8) {
                            Text(timeText).voice(.strong).monospacedDigit().fixedSize(horizontal: true, vertical: false)
                            Spacer(minLength: 4)
                            Text(value.headline).voice(.strong).monospacedDigit().fixedSize(horizontal: true, vertical: false)
                        }
                        VStack(alignment: .leading, spacing: 2) {
                            Text(timeText).voice(.strong).monospacedDigit()
                            Text(value.headline).voice(.strong).monospacedDigit()
                        }
                    }
                    if let detail = value.detail {
                        Text(detail).voice(.small, Ink.soft)
                    }
                    MetricBar(span: bar, track: track)
                }
                .padding(.vertical, 6)
            } else {
                HStack(alignment: .center, spacing: 7) {
                    Text(timeText)
                        .captionText(weight: 400, color: Ink.soft)
                        .monospacedDigit()
                        .fixedSize(horizontal: true, vertical: false)
                        .frame(minWidth: reserveRangeWidth ? (twelve ? 88 : 80) : 46, alignment: .leading)
                    Image(systemName: Self.icon(step.sky))
                        .font(.system(size: iconSize))
                        .symbolRenderingMode(.monochrome)
                        .foregroundStyle(Ink.soft)
                        .frame(width: iconSize + 2)
                        .accessibilityHidden(true)
                    MetricBar(span: bar, track: track)
                    VStack(alignment: .trailing, spacing: 0) {
                        Text(value.primary)
                            .captionText(weight: 700, color: Ink.text)
                            .monospacedDigit()
                        if let sub = value.secondary {
                            Text(sub)
                                .captionText(weight: 400, color: Ink.soft)
                                .monospacedDigit()
                        }
                    }
                    .fixedSize(horizontal: true, vertical: false)
                }
                .padding(.vertical, 5)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .overlay(alignment: .top) { if showTopRule { rule } }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(card.stepSpoken(step, metric: metric, twelve: twelve))
    }

    private func stepBar(
        _ step: WeatherCard.Step,
        bounds: (minTemp: Double, maxTemp: Double, anyChance: Bool, maxAmount1h: Double, maxAmount6h: Double, maxWind: Double)
    ) -> WeatherCard.BarSpan {
        switch metric {
        case .temperature:
            let lo = step.low ?? step.temp
            let hi = step.high ?? step.temp
            return WeatherCard.tempBar(low: lo, high: hi, minBound: bounds.minTemp, maxBound: bounds.maxTemp)
        case .rain:
            let isSix = WeatherCard.stepSpan(step) == 6
            return WeatherCard.rainBar(
                chance: step.chance,
                mm: step.mm,
                anyChance: bounds.anyChance,
                maxAmount: isSix ? bounds.maxAmount6h : bounds.maxAmount1h,
                floorMm: isSix ? 3.0 : 1.0
            )
        case .wind:
            return WeatherCard.windBar(speed: step.wind ?? 0, maxSpeed: bounds.maxWind, units: card.units)
        }
    }

    private func stepReadout(_ step: WeatherCard.Step) -> (primary: String, secondary: String?, headline: String, detail: String?) {
        switch metric {
        case .temperature:
            let main = "\(card.degValue(step.temp))°"
            let range = card.tempRange(step)
            let detail = [range, Weather.sky(step.sky).map { $0.prefix(1).uppercased() + $0.dropFirst() }].compactMap { $0 }.joined(separator: " · ")
            return (main, range, main, detail.isEmpty ? nil : detail)
        case .rain:
            let pair = WeatherCard.rainPair(chance: step.chance, mm: step.mm, units: card.units, compact: true)
            let detail = (step.chance != nil && step.mm != nil)
                ? WeatherCard.rainSummary(chance: step.chance, mm: step.mm, units: card.units, labelBoth: true)
                : nil
            return (pair.primary, pair.secondary, pair.primary, detail)
        case .wind:
            guard let w = step.wind else { return ("Not given", nil, "Not given", nil) }
            let main = "\(card.speedValue(w)) \(card.speedUnit)"
            let gust = step.gust.map { "gusts \(card.speedValue($0))" }
            return (main, gust, main, gust.map { "Gusts: \(card.speedValue(step.gust ?? 0)) \(card.speedUnit)" })
        }
    }

    /// A picture of the sky, by MET's code. It is only decoration: the words say the same.
    static func icon(_ code: String?) -> String {
        let c = code ?? "", base = String(c.split(separator: "_").first ?? ""), night = c.hasSuffix("_night")
        if base.contains("thunder") { return base.contains("snow") ? "cloud.bolt" : "cloud.bolt.rain" }
        if base.contains("snow") { return "cloud.snow" }
        if base.contains("sleet") { return "cloud.sleet" }
        if base.contains("showers") { return night ? "cloud.moon.rain" : "cloud.sun.rain" }
        if base.contains("heavyrain") { return "cloud.heavyrain" }
        if base.contains("lightrain") { return "cloud.drizzle" }
        if base.contains("rain") { return "cloud.rain" }
        switch base {
        case "clearsky": return night ? "moon.stars" : "sun.max"
        case "fair", "partlycloudy": return night ? "cloud.moon" : "cloud.sun"
        case "fog": return "cloud.fog"
        default: return "cloud"
        }
    }
}

private nonisolated struct BarFillShape: Shape {
    let span: WeatherCard.BarSpan
    func path(in rect: CGRect) -> Path {
        guard span.width > 0, rect.width > 0, rect.height > 0 else { return Path() }
        let s = max(0, min(1, span.start))
        let rawW = max(0, min(1 - s, span.width))
        let w = min(rect.width, max(rect.height, rawW * rect.width))
        let x = min(rect.minX + s * rect.width, rect.maxX - w)
        return Path(roundedRect: CGRect(x: x, y: rect.minY, width: w, height: rect.height), cornerRadius: rect.height / 2)
    }
}

private struct MetricBar: View {
    let span: WeatherCard.BarSpan
    var track: Color = Ink.line
    var body: some View {
        Capsule()
            .fill(track)
            .overlay { BarFillShape(span: span).fill(Ink.text) }
            .frame(maxWidth: .infinity)
            .frame(height: 5)
            .accessibilityHidden(true)
    }
}

/// Archivo caption text at an explicit variable-font weight, avoiding `.voice(.label).fontWeight(...)` staying ExtraBold.
private struct CaptionText: ViewModifier {
    let weight: Int
    let color: Color
    @ScaledMetric(relativeTo: .caption) private var size: CGFloat = 12
    func body(content: Content) -> some View {
        content.font(Face.text(size, weight)).foregroundStyle(color)
    }
}

private extension View {
    func captionText(weight: Int = 400, color: Color = Ink.soft) -> some View {
        modifier(CaptionText(weight: weight, color: color))
    }
}

/// Three parts side by side, the first half as wide again as the others.
private nonisolated struct WeatherThree: Layout {
    private func widths(_ w: CGFloat) -> [CGFloat] { let u = (w - 20) / 3.5; return [u * 1.5, u, u] }
    func sizeThatFits(proposal p: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        let w = p.width ?? 320
        return CGSize(width: w, height: zip(subviews, widths(w)).map { $0.sizeThatFits(ProposedViewSize(width: $1, height: nil)).height }.max() ?? 0)
    }
    func placeSubviews(in b: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        var x = b.minX
        for (s, w) in zip(subviews, widths(b.width)) { s.place(at: CGPoint(x: x, y: b.minY), proposal: ProposedViewSize(width: w, height: nil)); x += w + 10 }
    }
}
