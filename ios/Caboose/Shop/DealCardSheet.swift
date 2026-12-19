import SwiftUI

/// The deal / watch card showing current price, verdict, red flags, line chart history, and watch actions.
struct DealCardSheet: View {
    let watch: ShopWatch
    let deal: ShopDeal?
    let onBought: () -> Void
    let onKeepWatching: () -> Void
    let onStopWatching: () -> Void

    @Environment(\.openURL) private var openURL
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NavigationStack {
            ScrollView {
                let prices = watch.prices
                let latest = prices.last
                let points = prices.map { Verdict.Point(day: Day($0.at, .current), cents: $0.cents, deliveryCents: $0.deliveryCents) }
                let earlierDeals = (deal.map { [$0] } ?? []).map(\.cents)
                let told = deal == nil ? [] : earlierDeals.dropLast().map { $0 }
                let verdict = Verdict.of(record: points, markCents: watch.markCents, listCents: latest?.listCents ?? -1, toldCents: told)
                let shopLabel = watch.host.split(separator: ".").first.map { String($0).capitalized } ?? watch.host

                VStack(alignment: .leading, spacing: 16) {
                    Text(watch.title)
                        .voice(.title)
                        .accessibilityAddTraits(.isHeader)
                        .fixedSize(horizontal: false, vertical: true)

                    if let latest {
                        VStack(alignment: .leading, spacing: 4) {
                            Text(ShopMoney.euro(latest.totalCents))
                                .voice(.title)
                                .monospacedDigit()
                            Text(latest.deliveryCents >= 0 ? "with delivery, \(shopLabel)" : "Delivery not stated on the page")
                                .voice(.small, Ink.soft)
                                .fixedSize(horizontal: false, vertical: true)
                        }
                        .padding(14)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .card(Ink.edge)
                    }

                    if !verdict.words.isEmpty {
                        Text(verdict.words)
                            .voice(.lead)
                            .fixedSize(horizontal: false, vertical: true)
                    }

                    if !verdict.flag.isEmpty {
                        NoteCard(color: Ink.amber, title: verdict.flag)
                    }

                    if prices.count >= 2 {
                        let xs = prices.map { ActionRules.dayText(Day($0.at, .current)) }
                        let ys: [Double?] = prices.map { Double($0.totalCents) / 100.0 }
                        let chart = Card.Chart(
                            head: Card.Head(title: "Price history"),
                            kind: .line,
                            x: xs,
                            series: [Card.Series(name: shopLabel, y: ys)],
                            unit: latest?.currency ?? watch.currency
                        )
                        ChartView(chart: chart, source: "Caboose's daily checks")
                    }

                    if let at = watch.checkedAt ?? latest?.at {
                        let m = Moment(at, .current)
                        Text("\(WrapWords.host(watch.host)), \(ActionRules.timeText(m.minute))")
                            .voice(.small, Ink.soft)
                    }

                    VStack(alignment: .leading, spacing: 10) {
                        if let url = URL(string: watch.url), !watch.url.isEmpty {
                            Button("Open the shop") {
                                openURL(url)
                            }
                            .buttonStyle(MainButton())
                        }
                        Button("Bought it") {
                            onBought()
                            dismiss()
                        }
                        .buttonStyle(OutlineButton())
                        Button("Keep watching") {
                            onKeepWatching()
                            dismiss()
                        }
                        .buttonStyle(OutlineButton())
                        Button("Stop watching") {
                            onStopWatching()
                            dismiss()
                        }
                        .buttonStyle(OutlineButton())
                    }
                }
                .padding(16)
                .frame(maxWidth: .infinity, alignment: .leading)
            }
            .grounded()
            .navigationTitle(deal != nil ? "A deal" : "Watch")
            .toolbarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Close", systemImage: "xmark") { dismiss() }.tint(Ink.text)
                }
            }
        }
    }
}
