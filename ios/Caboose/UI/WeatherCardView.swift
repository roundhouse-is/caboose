import SwiftUI

/// The forecast of a weather step: now, today, and on a tap the next hours and the coming days. VoiceOver reads the card as one sentence.
/// The foot names MET Norway and opens the step, which the chat does not show when the weather was the only step.
struct WeatherCardView: View {
    let card: WeatherCard
    /// The steps of the answer, shown under the foot on a tap.
    var steps: [Step] = []
    /// In Live the source stands beside the time and opens nothing, and today, rain and wind share a row, so the card is a third lower.
    var talk = false
    @State private var more = false
    @State private var details = false
    @Environment(\.dynamicTypeSize) private var type

    var body: some View {
        let s = card.shown(seen: .now, twelve: Weather.twelve())
        VStack(alignment: .leading, spacing: 0) {
            VStack(alignment: .leading, spacing: 10) {
                head(s)
                now(s)
                if talk, !type.isAccessibilitySize {
                    WeatherThree { part(s.dayLabel, s.today); part(s.rainLabel, s.rain); part("Wind", s.wind) }.padding(.vertical, 8).overlay(alignment: .top) { rule }
                } else {
                    VStack(spacing: 0) {
                        row(s.dayLabel, s.today)
                        row(s.rainLabel, s.rain)
                        row("Wind", s.wind)
                    }
                }
            }
            .accessibilityElement(children: .ignore)
            .accessibilityLabel(card.spoken(seen: .now, twelve: Weather.twelve()))
            .accessibilityIdentifier("weather-card")
            Button { withAnimation(.snappy(duration: 0.22)) { more.toggle() } } label: {
                HStack(alignment: .firstTextBaseline) {
                    Text(s.more).voice(.strong).multilineTextAlignment(.leading)
                    Spacer(minLength: 8)
                    Image(systemName: "chevron.right").font(.caption.bold()).foregroundStyle(Ink.soft).rotationEffect(.degrees(more ? 90 : 0))
                }
                .frame(maxWidth: .infinity, minHeight: 44, alignment: .leading).contentShape(.rect)
            }
            .buttonStyle(.plain)
            .accessibilityLabel("\(s.more), \(more ? "expanded" : "collapsed")")
            .accessibilityIdentifier("weather-more")
            .overlay(alignment: .top) { rule }
            if more { coming(s) }
            if !talk { Button { withAnimation(.snappy(duration: 0.22)) { details.toggle() } } label: {
                HStack(alignment: .firstTextBaseline, spacing: 8) {
                    Text(s.credit).voice(.small, Ink.soft)
                    Spacer(minLength: 0)
                    // Says that the foot opens something, as on Android.
                    if !steps.isEmpty { Text(details ? "hide" : "show").voice(.small, Ink.faint).accessibilityHidden(true) }
                }
                .frame(maxWidth: .infinity, minHeight: 44, alignment: .leading).contentShape(.rect)
            }
            .buttonStyle(.plain)
            .disabled(steps.isEmpty)
            .accessibilityHint(steps.isEmpty ? "" : "Shows the step that read the forecast")
            .overlay(alignment: .top) { rule } }
            if details, !steps.isEmpty { TrackView(steps: steps, open: true).padding(.bottom, 8) }
        }
        .padding(.horizontal, 14).padding(.top, 12).padding(.bottom, 2)
        .frame(maxWidth: .infinity, alignment: .leading)
        .card()
    }

    private var rule: some View { Rectangle().fill(Ink.line).frame(height: 1) }

    @ViewBuilder private func head(_ s: WeatherCard.Shown) -> some View {
        let l = type.isAccessibilitySize ? AnyLayout(VStackLayout(alignment: .leading, spacing: 2)) : AnyLayout(HStackLayout(alignment: .firstTextBaseline, spacing: 8))
        l {
            Stencil(s.head, Ink.soft)
            if !type.isAccessibilitySize { Spacer(minLength: 0) }
            Text(talk ? s.source : s.asOf).voice(.small, Ink.soft)
        }
    }

    private func now(_ s: WeatherCard.Shown) -> some View {
        HStack(alignment: .center, spacing: 12) {
            Image(systemName: Self.icon(card.focusDay != nil ? card.focusDay?.sky : card.sky)).font(.system(size: 30)).symbolRenderingMode(.monochrome).foregroundStyle(Ink.text).accessibilityHidden(true)
            Text(s.temp).voice(.display(44)).fixedSize()
            VStack(alignment: .leading, spacing: 2) {
                if !s.sky.isEmpty { Text(s.sky).voice(.title) }
                if !s.feels.isEmpty { Text(s.feels).voice(.small, Ink.soft) }
            }
        }
    }

    /// A word and its number stay on one line.
    private func part(_ label: String, _ value: String) -> some View {
        VStack(alignment: .leading, spacing: 0) { Text(label).voice(.small, Ink.soft); Text(value.replacing(/(\p{L}) (?=\d)/) { "\($0.1)\u{A0}" }).voice(.strong).multilineTextAlignment(.leading) }.frame(maxWidth: .infinity, alignment: .leading)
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

    @ViewBuilder private func coming(_ s: WeatherCard.Shown) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            if !s.hours.isEmpty {
                Stencil(s.hoursLabel, Ink.soft).padding(.top, 10)
                if type.isAccessibilitySize {
                    ForEach(Array(s.hours.enumerated()), id: \.offset) { _, h in
                        VStack(alignment: .leading, spacing: 0) {
                            Text("\(h.time)  \(h.temp)").voice(.strong)
                            Text(h.rain).voice(.small, Ink.soft)
                        }
                        .accessibilityElement(children: .combine)
                    }
                } else if s.hours.count <= 6 {
                    hourRow(s.hours)
                } else {
                    let rows = stride(from: 0, to: s.hours.count, by: 6).map { Array(s.hours[$0..<min($0 + 6, s.hours.count)]) }
                    VStack(spacing: 8) {
                        ForEach(Array(rows.enumerated()), id: \.offset) { _, row in
                            hourRow(row, pad: true)
                        }
                    }
                }
            }
            if !s.days.isEmpty {
                Stencil("Coming days", Ink.soft).padding(.top, 6)
                ForEach(s.days, id: \.day) { d in day(d) }
            }
        }
        .padding(.bottom, 10)
    }

    private func hourRow(_ row: [WeatherCard.Shown.Hour], pad: Bool = false) -> some View {
        HStack(alignment: .top, spacing: 0) {
            ForEach(Array(row.enumerated()), id: \.offset) { _, h in
                VStack(spacing: 2) {
                    Text(h.time).voice(.small, Ink.soft)
                    Text(h.temp).voice(.strong)
                    Text(h.rain).voice(.small, Ink.soft)
                }
                .frame(maxWidth: .infinity)
                .accessibilityElement(children: .combine)
            }
            if pad {
                ForEach(row.count..<6, id: \.self) { _ in
                    Color.clear.frame(maxWidth: .infinity, maxHeight: 0).accessibilityHidden(true)
                }
            }
        }
    }

    @ViewBuilder private func day(_ d: WeatherCard.Shown.Day) -> some View {
        if type.isAccessibilitySize {
            VStack(alignment: .leading, spacing: 0) {
                Text("\(d.day)  \(d.temps)").voice(.strong)
                if !d.sky.isEmpty { Text(d.sky).voice(.small) }
                Text(d.more).voice(.small, Ink.soft)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .accessibilityElement(children: .combine)
        } else {
            HStack(alignment: .firstTextBaseline, spacing: 12) {
                Text(d.day).voice(.smallStrong).frame(minWidth: 52, alignment: .leading)
                VStack(alignment: .leading, spacing: 0) {
                    if !d.sky.isEmpty { Text(d.sky).voice(.small) }
                    Text(d.more).voice(.label, Ink.soft).fontWeight(.regular)
                }
                Spacer(minLength: 4)
                Text(d.temps).voice(.smallStrong)
            }
            .accessibilityElement(children: .combine)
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
