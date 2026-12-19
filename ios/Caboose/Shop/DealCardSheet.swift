import SwiftUI

/// The deal / watch card showing current price, verdict, red flags, line chart history, shops, alert questions and watch actions.
struct DealCardSheet: View {
    let watch: ShopWatch
    let deal: ShopDeal?
    let onBought: () -> Void
    let onKeepWatching: () -> Void
    let onStopWatching: () -> Void

    @Environment(AppModel.self) private var app
    @Environment(\.openURL) private var openURL
    @Environment(\.dismiss) private var dismiss
    @State private var addShop = false

    private func hostLabel(_ w: ShopWatch) -> String {
        w.host.split(separator: ".").first.map { String($0).capitalized } ?? w.host
    }
    private func line(_ p: ShopPrice, _ watch: ShopWatch) -> String {
        let price = ShopMoney.euro(p.totalCents)
        if p.source == "mail" { return "\(price), from the alert mail, \(ActionRules.timeText(Moment(p.at, .current).minute))" }
        if p.source == "same" { return "\(price), unchanged, \(ActionRules.timeText(Moment(watch.checkedAt ?? p.at, .current).minute))" }
        return "\(price), checked \(ActionRules.timeText(Moment(watch.checkedAt ?? p.at, .current).minute))"
    }

    var body: some View {
        let _ = app.shop.revision
        let groupKey = watch.groupId ?? watch.id
        let group = app.store.allShopWatches.filter { $0.id == groupKey || $0.groupId == groupKey }.sorted { $0.createdAt < $1.createdAt }
        let ids = Set(group.isEmpty ? [watch.id] : group.map(\.id))
        let best = group.min { a, b in
            (a.latestPrice?.totalCents ?? Int.max) < (b.latestPrice?.totalCents ?? Int.max)
        } ?? watch
        let prices = best.prices
        let latest = prices.last
        let points = prices.map { Verdict.Point(day: Day($0.at, .current), cents: $0.cents, deliveryCents: $0.deliveryCents, source: $0.source) }
        let existing = app.store.shopDeals(for: best.id)
        let piece = app.shop.orderPiece(best.orderId)
        let verdict = Verdict.of(record: points, markCents: best.markCents, listCents: latest?.listCents ?? -1, toldCents: existing.map(\.cents),
            stated30Cents: latest?.stated30Cents ?? -1, pieces: best.pieces, unit: best.unit,
            orderTotalCents: piece?.totalCents ?? -1, orderPieces: piece?.qty ?? 1, orderDay: piece?.day.iso ?? "")
        let alerts = app.store.allShopAlerts.filter { (($0.watchId.map { ids.contains($0) } ?? false) && $0.state != "no") }
        let mailAlert = latest?.source == "mail" ? alerts.first { $0.state == "yes" && $0.at == latest?.at } : nil
        let asked = alerts.filter { $0.state == "asked" }
        let shopLabel = hostLabel(best)
        let modelOnly = !prices.isEmpty && prices.allSatisfy { $0.source == "model" }

        return NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 16) {
                    Text(best.title).voice(.title).accessibilityAddTraits(.isHeader).fixedSize(horizontal: false, vertical: true)

                    if let latest {
                        VStack(alignment: .leading, spacing: 4) {
                            Text(ShopMoney.euro(latest.totalCents)).voice(.title).monospacedDigit()
                            Text(latest.deliveryCents >= 0 ? "with delivery, \(shopLabel)" : "Delivery not stated on the page")
                                .voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
                        }
                        .padding(14).frame(maxWidth: .infinity, alignment: .leading).card(Ink.edge)
                    }
                    if modelOnly { Text("Price read from the page's words").voice(.small, Ink.soft) }
                    if let mailAlert, let latest {
                        Text("Found in a price alert mail from \(mailAlert.sender) at \(ActionRules.timeText(Moment(mailAlert.at, .current).minute)). Caboose has not seen it on the shop's page yet.")
                            .voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
                    } else if let latest, latest.source == "mail", let mailAlert {
                        Text("Found in a price alert mail from \(mailAlert.sender) at \(ActionRules.timeText(Moment(latest.at, .current).minute)). Caboose has not seen it on the shop's page yet.")
                            .voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
                    }
                    if !verdict.words.isEmpty { Text(verdict.words).voice(.lead).fixedSize(horizontal: false, vertical: true) }
                    if !verdict.flag.isEmpty { NoteCard(color: Ink.amber, title: verdict.flag) }

                    ForEach(asked) { alert in
                        VStack(alignment: .leading, spacing: 8) {
                            Text("Is this price alert from \((alert.sender.split(separator: "@").last.map(String.init) ?? alert.sender)) about your watch?").voice(.strong).fixedSize(horizontal: false, vertical: true)
                            Text("\"\(alert.title)\"").voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
                            Pair {
                                Button("No") { Task { await app.shop.answerAlert(alert, yes: false) } }.buttonStyle(OutlineButton())
                                Button("Yes") { Task { await app.shop.answerAlert(alert, yes: true) } }.buttonStyle(MainButton())
                            }
                        }
                        .padding(14).frame(maxWidth: .infinity, alignment: .leading)
                        .background(Ink.amberFill, in: .rect(cornerRadius: 12)).overlay { RoundedRectangle(cornerRadius: 12).strokeBorder(Ink.amber, lineWidth: 2) }
                    }

                    if prices.count >= 2, let last = prices.last {
                        let xs = prices.map { ActionRules.dayText(Day($0.at, .current)) }
                        let ys: [Double?] = prices.map { Double($0.totalCents) / 100.0 }
                        let ref = last.stated30Cents >= 0 ? Double(last.stated30Cents) / 100.0 : nil
                        let pointsText = zip(xs, prices).map { "\($0) \(ShopMoney.euro($1.totalCents))" }.joined(separator: ", ")
                        let alt = "Price since \(xs.first ?? ""). " + (ref != nil ? "The shop's lowest price of the last 30 days, \(ShopMoney.euro(last.stated30Cents)). " : "") + "Today \(ShopMoney.euro(last.totalCents)). \(pointsText)."
                        let chart = Card.Chart(
                            head: Card.Head(title: "Price history", alt: alt),
                            kind: .line, x: xs, series: [Card.Series(name: shopLabel, y: ys)],
                            unit: last.currency, reference: ref
                        )
                        ChartView(chart: chart, source: "Caboose's daily checks")
                    }

                    if let last = prices.last, last.stated30Cents >= 0 {
                        Text("The shop's own lowest price of the last 30 days was \(ShopMoney.euro(last.stated30Cents))").voice(.small, Ink.soft)
                    }

                    if group.count > 1 || best.orderId != nil {
                        VStack(alignment: .leading, spacing: 0) {
                            ForEach(Array(group.enumerated()), id: \.element.id) { idx, g in
                                if idx > 0 { Rule() }
                                VStack(alignment: .leading, spacing: 2) {
                                    Text(hostLabel(g)).voice(.strong)
                                    Text(g.latestPrice.map { line($0, g) } ?? "No price yet").voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
                                }.padding(.vertical, 8).frame(maxWidth: .infinity, alignment: .leading)
                            }
                        }.card(Ink.edge)
                        Button("Add a shop") { addShop = true }.buttonStyle(WordButton(color: Ink.text)).frame(minHeight: 44)
                    } else if let at = best.checkedAt ?? latest?.at {
                        let m = Moment(at, .current)
                        Text("Checked \(WrapWords.host(best.host)), \(ActionRules.timeText(m.minute))").voice(.small, Ink.soft)
                    }

                    VStack(alignment: .leading, spacing: 10) {
                        if let url = URL(string: best.url), !best.url.isEmpty {
                            Button("Open the shop") { openURL(url) }.buttonStyle(MainButton())
                        }
                        Button("Bought it") { onBought(); dismiss() }.buttonStyle(OutlineButton())
                        Button("Keep watching") { onKeepWatching(); dismiss() }.buttonStyle(OutlineButton())
                        Button("Stop watching") { onStopWatching(); dismiss() }.buttonStyle(OutlineButton())
                    }
                }
                .padding(16).frame(maxWidth: .infinity, alignment: .leading)
            }
            .grounded()
            .navigationTitle(deal != nil ? "A deal" : "Watch")
            .toolbarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Close", systemImage: "xmark") { dismiss() }.tint(Ink.text) }
            }
            .sheet(isPresented: $addShop) {
                AddWatchSheet(initialLink: "", groupId: groupKey) { _ in }
            }
        }
    }
}
