import SwiftUI

/// Extracts structured order facts from a folder's mails and entries.
nonisolated struct OrderSummary: Sendable {
    var shopName: String
    /// False when no mail named the shop: the row then says how it was paid instead, never the sender.
    var shopKnown: Bool
    var paidWith: String
    /// The shop a mail named, or empty.
    var named: String { shopKnown ? shopName : "" }
    var shopDomain: String
    var orderNumber: String
    var orderedAt: Date?
    var orderedDay: Day?
    var items: [FolderEntry]
    var paidEntry: FolderEntry?
    var address: String
    var carrier: String
    var parcels: [(number: String, carrier: String, track: TrackLink.Result)]
    var expected: OrderWords.Expected?
    var oldExpected: OrderWords.Expected?
    var returnsEntry: FolderEntry?
    var step: OrderStep.Result
    var reachedDates: [String: Date]
    var reachedSources: [String: String]
    var stageMailId: Int
    var hasAskWarning: Bool
    var arrivedDay: Day?
    var senderDomains: [String]
    var firstItemName: String
    var sentences: String
    var returnUrl: String
    var isDeliveredOrReceived: Bool
    var invoicePaper: FolderMail?
    var invoiceLink: String?
    var stages: [OrderStep.Stage]
    var actEntries: [FolderEntry]
    var isReceipt: Bool
    /// What the timeline keeps: only lines that the facts above do not already show.
    var timeline: [FolderEntry]
    var asked: Bool

    private static let onPage: Set<FolderEntry.Kind> = [.stage, .item, .money, .expect, .returns, .invoice, .number, .person]

    /// The second line of an order row: the shop and the step, or without a shop how it was paid. Shared cases: `orderRow`.
    static func rowLine(shop: String, step: String, paidWith: String) -> String {
        if !shop.isEmpty { return [shop, step].filter { !$0.isEmpty }.joined(separator: ", ") }
        return paidWith.isEmpty ? step : "Paid with \(paidWith)"
    }

    static func newLines(_ entries: [FolderEntry]) -> [FolderEntry] {
        entries.filter { !onPage.contains($0.kind) }
    }

    static func build(folder: Folder, page: ShopPage, state: FolderState, now: Date = .now, zone: TimeZone = .current) -> OrderSummary {
        let mails = state.inside
        let allEntries = state.given.filter { !$0.gone }
        let sureEntries = allEntries.filter { $0.sure }
        let hasAsk = allEntries.contains { $0.doubt == .new }

        let shopDomain = page.shop.isEmpty ? (mails.first.map { Providers.domain($0.sender) } ?? "") : page.shop
        let namedShop: String = {
            guard let colon = folder.shown.firstIndex(of: ":") else { return "" }
            let prefix = String(folder.shown[..<colon]).trimmingCharacters(in: .whitespaces)
            return prefix == ShopName.unknown || prefix.contains("@") ? "" : prefix
        }()
        let shopName = namedShop.isEmpty ? "the shop" : namedShop

        let orderNumber = page.number.isEmpty
            ? (sureEntries.first { $0.kind == .number && $0.label == "order" }?.value ?? "")
            : page.number

        let items = sureEntries.filter { $0.kind == .item }
        let firstItemName = items.first?.words ?? {
            if let colon = folder.shown.firstIndex(of: ":") {
                return String(folder.shown[folder.shown.index(after: colon)...]).trimmingCharacters(in: .whitespaces)
            }
            return folder.shown
        }()

        let paidEntry = sureEntries.filter { $0.kind == .money && $0.label == "paid" }.max { $0.at < $1.at }
        let address = sureEntries.filter { $0.kind == .number && $0.label == "address" }.max { $0.at < $1.at }?.value ?? ""

        let trackingEntries = sureEntries.filter { $0.kind == .number && $0.label == "tracking" }
        var seenParcels: Set<String> = []
        let uniqueTracking = trackingEntries.filter { seenParcels.insert($0.value).inserted }
        let carrierName = uniqueTracking.first?.who ?? uniqueTracking.compactMap(\.who).first ?? ""

        let senderDomains = Array(Set(
            ([shopDomain] + mails.filter { !$0.own && !$0.failed }.map { Providers.domain($0.sender) })
                .filter { !$0.isEmpty }
        ))
        let mailLinks = mails.filter { !$0.own && !$0.failed }.flatMap { MailOrderLinks.extract(from: $0.text) }

        let parcels: [(number: String, carrier: String, track: TrackLink.Result)] = uniqueTracking.map { t in
            let cName = t.who ?? carrierName
            let link = TrackLink.of(links: mailLinks, senderDomains: senderDomains, carrier: cName, parcel: t.value, order: orderNumber)
            return (number: t.value, carrier: cName, track: link)
        }

        let stages: [OrderStep.Stage] = sureEntries.filter { $0.kind == .stage }.map { e in
            let m = mails.first { $0.id == e.mail }
            let senderDom = m.map { Providers.domain($0.sender).lowercased() } ?? ""
            let isCarrier = !shopDomain.isEmpty && !senderDom.isEmpty && !TrackLink.hostMatches(senderDom, domain: shopDomain)
            let amt = e.value == "refunded" ? (paidEntry?.value ?? "") : ""
            return OrderStep.Stage(
                step: e.value,
                at: e.at,
                from: isCarrier ? "carrier" : "shop",
                words: e.quote,
                amount: amt,
                mailId: e.mail
            )
        }

        var reachedDates: [String: Date] = [:]
        var reachedSources: [String: String] = [:]
        for s in stages.sorted(by: { $0.at < $1.at }) where OrderStep.six.contains(s.step) {
            if reachedDates[s.step] == nil {
                reachedDates[s.step] = s.at
                reachedSources[s.step] = s.from == "carrier" && !carrierName.isEmpty ? "\(carrierName)'s mail" : "\(shopName)'s mail"
            }
        }

        let step = OrderStep.of(stages: stages, receivedAt: page.receivedAt, shop: shopName, carrier: carrierName, zone: zone)
        let orderedAt = stages.first { $0.step == "ordered" }?.at ?? mails.map(\.at).min()
        let orderedDay = orderedAt.map { Day($0, zone) }

        let expects = sureEntries.filter { $0.kind == .expect }.sorted { ($0.at, $0.id) < ($1.at, $1.id) }
        func toExpected(_ e: FolderEntry) -> OrderWords.Expected? {
            guard let from = Day(e.value) else { return nil }
            let to = Day(e.due) ?? from
            let m = mails.first { $0.id == e.mail }
            let dom = m.map { Providers.domain($0.sender).lowercased() } ?? ""
            let by = !shopDomain.isEmpty && !dom.isEmpty && !TrackLink.hostMatches(dom, domain: shopDomain) && !carrierName.isEmpty ? carrierName : shopName
            return OrderWords.Expected(from: from, to: to, by: by)
        }
        let expected = expects.last.flatMap(toExpected)
        let oldExpected = expects.count >= 2 ? toExpected(expects[expects.count - 2]) : nil

        let returnsEntry = sureEntries.filter { $0.kind == .returns }.sorted { ($0.at, $0.id) < ($1.at, $1.id) }.last
        let isReceipt = folder.isReceiptOrder
        let arrivedDay: Day? = {
            if let r = page.receivedAt { return Day(r, zone) }
            if let d = stages.first(where: { $0.step == "delivered" || $0.step == "received" })?.at { return Day(d, zone) }
            return nil
        }()

        let returnUrl = mailLinks.first { raw in
            guard let host = URLComponents(string: raw)?.host?.lowercased() else { return false }
            let onShop = !shopDomain.isEmpty && TrackLink.hostMatches(host, domain: shopDomain)
            return onShop && raw.lowercased().contains("return")
        } ?? ""

        let isDeliveredOrReceived = step.step == "delivered" || step.step == "received"
        let own = OrderWords.of(
            shop: shopName,
            carrier: carrierName,
            step: step.step,
            stageAt: step.stageAt,
            expected: expected,
            arrived: arrivedDay,
            lastReturnDay: nil,
            zone: zone
        )
        let written = folder.said.trimmingCharacters(in: .whitespacesAndNewlines)
        let sentences = written.isEmpty ? own : written
        func invoiceWord(_ s: String) -> Bool {
            let l = s.lowercased()
            return l.contains("invoice") || l.contains("rechnung") || l.contains("receipt")
        }
        let invoicePaper = state.papers.first { p in
            let isPDF = p.file?.kind == PaperFile.pdf || p.subject.lowercased().hasSuffix(".pdf")
            guard isPDF else { return false }
            return invoiceWord(p.subject) || invoiceWord(String(p.text.prefix(600)))
        }
        let invoiceLink = sureEntries.filter { $0.kind == .invoice && $0.label == "link" }.max { ($0.at, $0.id) < ($1.at, $1.id) }?.value
        let actEntries = sureEntries.filter { $0.kind == .act }.sorted { ($0.at, $0.id) < ($1.at, $1.id) }

        return OrderSummary(
            shopName: shopName,
            shopKnown: !namedShop.isEmpty,
            paidWith: paidEntry?.words.trimmingCharacters(in: .whitespaces) ?? "",
            shopDomain: shopDomain,
            orderNumber: orderNumber,
            orderedAt: orderedAt,
            orderedDay: orderedDay,
            items: items,
            paidEntry: paidEntry,
            address: address,
            carrier: carrierName,
            parcels: parcels,
            expected: expected,
            oldExpected: oldExpected,
            returnsEntry: returnsEntry,
            step: step,
            reachedDates: reachedDates,
            reachedSources: reachedSources,
            stageMailId: step.mailId,
            hasAskWarning: hasAsk,
            arrivedDay: arrivedDay,
            senderDomains: senderDomains,
            firstItemName: firstItemName,
            sentences: sentences,
            returnUrl: returnUrl,
            isDeliveredOrReceived: isDeliveredOrReceived,
            invoicePaper: invoicePaper,
            invoiceLink: invoiceLink,
            stages: stages,
            actEntries: actEntries,
            isReceipt: isReceipt,
            timeline: newLines(state.timeline),
            asked: page.lateAt != nil
        )
    }
}

/// Extracts http/https links from plain mail text without touching anything else.
nonisolated enum MailOrderLinks {
    private static let pattern = Finder(#"https?://[^\s<>"')\]}>]+"#)
    static func extract(from text: String) -> [String] {
        pattern.groups(text).compactMap { $0[0]?.trimmingCharacters(in: CharacterSet(charactersIn: ".,;:")) }
    }
}

/// One all-day calendar event across every day the shop expected the parcel.
nonisolated enum OrderCalendar {
    static func stops(_ s: OrderSummary) -> [Stop] {
        guard let exp = s.expected else { return [] }
        let title = "Parcel from \(s.shopName)"
        let entry = FolderEntry(kind: .appointment, words: title, value: exp.from.iso, quote: "", mail: 0, at: .now)
        let leg = Leg(type: Leg.other, name: title, end: exp.to > exp.from ? exp.to.iso : "")
        return [Stop(entry: entry, leg: leg, start: exp.from.iso)]
    }
}

/// The order page view rendered above Timeline, Papers and Mails on an order folder page.
struct ShopOrderPart: View {
    let folder: Folder
    let page: ShopPage
    let state: FolderState
    let open: Bool
    var onOpenMail: (Int, String) -> Void
    var onNotAnOrder: () -> Void
    var onOpenReturnChat: (Folder) -> Void = { _ in }
    var onOpenFolder: (UUID) -> Void = { _ in }
    var onOpenPaper: (FolderMail) -> Void = { _ in }
    var returnInfo: (line: String, source: String, lastDay: Day?)? = nil

    @Environment(AppModel.self) private var app
    @Environment(\.openURL) private var openURL
    @Environment(\.dynamicTypeSize) private var type
    @State private var copied = ""
    @State private var showCalendar = false
    @State private var watchingItem: ItemWatch?
    private struct ItemWatch: Identifiable {
        let id = UUID()
        let link: String
        let order: AddWatchSheet.OrderStart
    }

    var body: some View {
        let _ = app.shop.revision
        let summary = OrderSummary.build(folder: folder, page: page, state: state)
        let sentences = summary.sentences

        VStack(alignment: .leading, spacing: 14) {
            if let tid = page.trackId, let tracked = app.store.folder(tid), tracked.state != .removed {
                VStack(alignment: .leading, spacing: 4) {
                    Text("Kept as its own folder too: \(tracked.shown)")
                        .voice(.small, Ink.soft)
                        .fixedSize(horizontal: false, vertical: true)
                    Button("Open the folder") { onOpenFolder(tid) }
                        .buttonStyle(WordButton(color: Ink.redText))
                        .frame(minHeight: 44)
                }
                .padding(.horizontal, 14)
                .padding(.vertical, 6)
                .frame(maxWidth: .infinity, alignment: .leading)
                .card(Ink.edge)
            }

            if summary.hasAskWarning {
                VStack(alignment: .leading, spacing: 6) {
                    Text("New. Check it").voice(.strong, Ink.redText)
                    Text("Your order with \(summary.shopName) asks for nothing more. Check on \(summary.carrier.isEmpty ? summary.shopName : summary.carrier)'s own page.")
                        .voice(.body)
                        .fixedSize(horizontal: false, vertical: true)
                }
                .padding(14)
                .frame(maxWidth: .infinity, alignment: .leading)
                .card(Ink.red)
                .accessibilityElement(children: .combine)
            }

            if let foundAt = page.foundAt {
                VStack(alignment: .leading, spacing: 8) {
                    Text("New: \(summary.shopName) order, from a mail of \(ActionRules.dayText(Day(foundAt, .current)))")
                        .voice(.body)
                        .fixedSize(horizontal: false, vertical: true)
                    if open {
                        Button("Not an order", action: onNotAnOrder)
                            .buttonStyle(OutlineButton())
                    }
                }
                .padding(14)
                .frame(maxWidth: .infinity, alignment: .leading)
                .card(Ink.edge)
            }

            Text(sentences)
                .voice(.lead)
                .fixedSize(horizontal: false, vertical: true)

            if open, page.lateAt != nil {
                HStack(alignment: .center, spacing: 12) {
                    Text("Marked as asked")
                        .voice(.small, Ink.ground)
                        .fixedSize(horizontal: false, vertical: true)
                        .frame(maxWidth: .infinity, alignment: .leading)
                    Button("Undo") { app.shop.clearAsked(folder) }
                        .buttonStyle(WordButton(color: Ink.ground))
                        .frame(minHeight: 44)
                }
                .padding(.horizontal, 14)
                .background(Ink.text, in: .rect(cornerRadius: 14))
                .accessibilityElement(children: .contain)
            }

            stepCard(summary)
            actionButtons(summary)
            if !summary.isReceipt { sixSteps(summary) }
            detailsList(summary)
        }
        .task(id: copied) {
            if !copied.isEmpty, (try? await Task.sleep(for: .seconds(2))) != nil {
                copied = ""
            }
        }
        .sheet(isPresented: $showCalendar) {
            TripCalendar(stops: OrderCalendar.stops(summary))
        }
        .sheet(item: $watchingItem) { req in
            AddWatchSheet(initialLink: req.link, orderStart: req.order) { d in
                _ = app.shop.addWatch(from: d)
            }
        }
    }

    private func stepCard(_ s: OrderSummary) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            Text(s.step.label).voice(.strong)
            if !s.step.words.isEmpty {
                Text("\u{201C}\(s.step.words)\u{201D}")
                    .voice(.body)
                    .fixedSize(horizontal: false, vertical: true)
            }
            if !s.step.line.isEmpty {
                Text(s.step.line).voice(.small, Ink.soft)
            } else if let at = s.step.stageAt {
                let who = s.step.from == "carrier" && !s.carrier.isEmpty ? s.carrier : s.shopName
                let m = Moment(at, .current)
                Text("\(who)'s mail, \(ActionRules.dayText(m.day)) \(ActionRules.timeText(m.minute))")
                    .voice(.small, Ink.soft)
            }
            if s.stageMailId > 0 {
                Button("Open the mail") {
                    onOpenMail(s.stageMailId, s.step.words)
                }
                .buttonStyle(WordButton(color: Ink.text))
                .frame(minHeight: 44)
            }
            let late = OrderLate.of(
                shop: s.shopName,
                expected: s.expected,
                stages: s.stages,
                receivedAt: page.receivedAt,
                lateAt: page.lateAt,
                today: Day(.now, .current)
            )
            if !late.line.isEmpty {
                Text(late.line)
                    .voice(.small, Ink.soft)
                    .fixedSize(horizontal: false, vertical: true)
            }
        }
        .padding(14)
        .frame(maxWidth: .infinity, alignment: .leading)
        .card()
    }

    @ViewBuilder private func actionButtons(_ s: OrderSummary) -> some View {
        let trackable = s.parcels.enumerated().compactMap { idx, p -> (Int, String)? in
            p.track.url.isEmpty ? nil : (idx, p.track.url)
        }
        let showHaveIt = open && page.receivedAt == nil && s.step.step != "received" && !OrderStep.terminal.contains(s.step.step)
        if !trackable.isEmpty || showHaveIt {
            if type.isAccessibilitySize || trackable.count > 1 {
                VStack(alignment: .leading, spacing: 10) {
                    ForEach(Array(trackable.enumerated()), id: \.offset) { pos, item in
                        let label = trackable.count == 1 ? "Track the parcel" : "Track parcel \(pos + 1) of \(trackable.count)"
                        Button(label) {
                            if let url = URL(string: item.1) { openURL(url) }
                        }
                        .buttonStyle(MainButton())
                    }
                    if showHaveIt {
                        Button("I have it") { app.shop.markReceived(folder) }
                            .buttonStyle(trackable.isEmpty ? AnyOrderStyle(MainButton()) : AnyOrderStyle(OutlineButton()))
                    }
                }
            } else {
                Pair {
                    if let first = trackable.first {
                        Button("Track the parcel") {
                            if let url = URL(string: first.1) { openURL(url) }
                        }
                        .buttonStyle(MainButton())
                    }
                    if showHaveIt {
                        Button("I have it") { app.shop.markReceived(folder) }
                            .buttonStyle(trackable.isEmpty ? AnyOrderStyle(MainButton()) : AnyOrderStyle(OutlineButton()))
                    }
                }
            }
        }
    }

    private func sixSteps(_ s: OrderSummary) -> some View {
        let rows = OrderStep.stepStates(reached: s.step.reached)
        return VStack(alignment: .leading, spacing: 8) {
            Stencil("Steps", Ink.soft).accessibilityAddTraits(.isHeader)
            VStack(alignment: .leading, spacing: 0) {
                ForEach(Array(rows.enumerated()), id: \.element.key) { idx, row in
                    if idx > 0 { Rule() }
                    let key = row.key
                    let hit = row.state == .reached
                    let name = OrderStep.stepName(key)
                    let dateText = s.reachedDates[key].map { ActionRules.dayText(Day($0, .current)) } ?? ""
                    let src = s.reachedSources[key] ?? ""
                    let detail: String = {
                        switch row.state {
                        case .reached: [dateText, src].filter { !$0.isEmpty }.joined(separator: ", ")
                        case .noMail: "no mail about it"
                        case .notYet: "not yet"
                        }
                    }()
                    let spoken = "Step \(idx + 1) of 6, \(name), \(detail)."
                    HStack(alignment: .firstTextBaseline, spacing: 10) {
                        Lamp(color: hit ? Ink.green : Ink.line)
                        VStack(alignment: .leading, spacing: 2) {
                            Text(name).voice(.strong, hit ? Ink.text : Ink.soft)
                            Text(detail).voice(.small, row.state == .noMail ? Ink.faint : Ink.soft)
                        }
                        .frame(maxWidth: .infinity, alignment: .leading)
                    }
                    .padding(.horizontal, 14)
                    .padding(.vertical, 10)
                    .accessibilityElement(children: .ignore)
                    .accessibilityLabel(spoken)
                }
            }
            .card(Ink.edge)
        }
    }

    private func openWatch(for item: FolderEntry, in s: OrderSummary) {
        let domain = s.shopDomain.lowercased()
        let links = state.mails.filter { !$0.own && !$0.failed && !$0.isPaper }.flatMap { MailOrderLinks.extract(from: $0.text) }
        let own = links.first { l in
            guard !domain.isEmpty, let h = URLComponents(string: l)?.host?.lowercased() else { return false }
            return h == domain || h.hasSuffix(".\(domain)")
        } ?? ""
        let raw = (item.words + " " + item.quote).lowercased()
        let unit: String = {
            if let m = raw.firstMatch(of: /(pairs?|pieces?|packs?)/) { return String(m.1).hasSuffix("s") ? String(m.1.dropLast()) : String(m.1) }
            return ""
        }()
        let ord = AddWatchSheet.OrderStart(orderId: folder.id, name: item.words, qty: max(1, Int(item.label) ?? 1), totalCents: ShopMoney.parseCents(item.value) ?? -1, unit: unit)
        watchingItem = ItemWatch(link: own, order: ord)
    }

    private func detailsList(_ s: OrderSummary) -> some View {
        VStack(alignment: .leading, spacing: 0) {
            detailRow("Shop", s.isReceipt ? s.shopName : "\(s.shopName), \(WrapWords.host(s.shopDomain))")
            if !s.orderNumber.isEmpty {
                Rule()
                copyRow("Order number", s.orderNumber, spoken: "Copy order number")
            }
            if let d = s.orderedDay, !s.isReceipt {
                Rule()
                detailRow("Ordered", ActionRules.dayText(d))
            }
            if !s.items.isEmpty {
                Rule()
                VStack(alignment: .leading, spacing: 0) {
                    Text("Items").voice(.small, Ink.soft).padding(.horizontal, 14).padding(.top, 10)
                    ForEach(s.items) { item in
                        let text = [item.words, item.label, ShopMoney.display(item.value)].filter { !$0.isEmpty }.joined(separator: ", ")
                        HStack(alignment: .center, spacing: 8) {
                            Text(text).voice(.body).fixedSize(horizontal: false, vertical: true).frame(maxWidth: .infinity, alignment: .leading)
                            Menu {
                                Button("Watch its price") { openWatch(for: item, in: s) }
                            } label: {
                                Image(systemName: "ellipsis").font(.system(size: 17, weight: .bold)).frame(width: 44, height: 44).contentShape(.rect)
                            }
                            .accessibilityLabel("More for \(item.words)")
                        }
                        .padding(.horizontal, 14).padding(.vertical, 6)
                    }
                    Spacer().frame(height: 8)
                }
            }
            if let paid = s.paidEntry {
                Rule()
                let paidDay = s.isReceipt ? (s.arrivedDay ?? Day(paid.at, .current)) : Day(paid.at, .current)
                let day = ActionRules.dayText(paidDay)
                let price = s.isReceipt ? ShopMoney.display(paid.value) : "\(ShopMoney.display(paid.value)) with delivery"
                let parts = [price, paid.words, day].filter { !$0.isEmpty }
                detailRow("Paid", parts.joined(separator: ", "))
            }
            if !s.address.isEmpty, !s.isReceipt {
                Rule()
                detailRow(s.isDeliveredOrReceived ? "Delivered to" : "Ships to", s.address)
            }
            if !s.isReceipt {
                Rule()
                if let first = s.parcels.first {
                    copyRow("Carrier", "\(first.carrier.isEmpty ? s.carrier : first.carrier), parcel number \(first.number)", copyValue: first.number, spoken: "Copy parcel number")
                } else {
                    detailRow("Carrier", "\(s.shopName) has not named a carrier yet")
                }
                Rule()
                expectedRow(s)
            }
            if s.isReceipt {
                Rule()
                detailRow("Return", "Bought in the shop: the shop's own return rules")
            } else if let ret = returnInfo, !ret.line.isEmpty {
                Rule()
                returnRow(ret)
            }
            if let paper = s.invoicePaper {
                Rule()
                VStack(alignment: .leading, spacing: 4) {
                    detailRow("Invoice", paper.subject)
                    Button("Open") { onOpenPaper(paper) }
                        .buttonStyle(WordButton(color: Ink.redText))
                        .frame(minHeight: 44)
                        .padding(.horizontal, 14)
                        .padding(.bottom, 8)
                }
            } else if let link = s.invoiceLink, let url = URL(string: link) {
                Rule()
                VStack(alignment: .leading, spacing: 4) {
                    detailRow("Invoice", "\(s.shopName) keeps the invoice in your account")
                    Button("Open \(s.shopName)'s order page") { openURL(url) }
                        .buttonStyle(WordButton(color: Ink.redText))
                        .frame(minHeight: 44)
                        .padding(.horizontal, 14)
                        .padding(.bottom, 8)
                }
            }
        }
        .card(Ink.edge)
    }

    @ViewBuilder private func detailRow(_ label: String, _ value: String) -> some View {
        let content = Group {
            if type.isAccessibilitySize {
                VStack(alignment: .leading, spacing: 4) {
                    Text(label).voice(.small, Ink.soft)
                    Text(value).voice(.body).fixedSize(horizontal: false, vertical: true)
                }
            } else {
                HStack(alignment: .top, spacing: 12) {
                    Text(label).voice(.small, Ink.soft).frame(width: 112, alignment: .leading)
                    Text(value).voice(.body).frame(maxWidth: .infinity, alignment: .leading).fixedSize(horizontal: false, vertical: true)
                }
            }
        }
        content.padding(14).frame(maxWidth: .infinity, alignment: .leading)
    }

    private func copyRow(_ label: String, _ shown: String, copyValue: String? = nil, spoken: String) -> some View {
        let val = copyValue ?? shown
        let isCopied = copied == val
        return Button {
            UIPasteboard.general.string = val
            copied = val
            AccessibilityNotification.Announcement("Copied").post()
        } label: {
            Group {
                if type.isAccessibilitySize {
                    VStack(alignment: .leading, spacing: 4) {
                        Text(label).voice(.small, Ink.soft)
                        Text(shown).voice(.body).fixedSize(horizontal: false, vertical: true)
                        Text(isCopied ? "Copied" : "Tap to copy").voice(.small, Ink.faint)
                    }
                } else {
                    HStack(alignment: .top, spacing: 12) {
                        Text(label).voice(.small, Ink.soft).frame(width: 112, alignment: .leading)
                        VStack(alignment: .leading, spacing: 2) {
                            Text(shown).voice(.body).fixedSize(horizontal: false, vertical: true)
                            Text(isCopied ? "Copied" : "Tap to copy").voice(.small, Ink.faint)
                        }
                        .frame(maxWidth: .infinity, alignment: .leading)
                    }
                }
            }
            .multilineTextAlignment(.leading)
            .padding(14)
            .frame(maxWidth: .infinity, minHeight: 48, alignment: .leading)
            .contentShape(.rect)
        }
        .buttonStyle(.plain)
        .accessibilityLabel("\(label): \(shown)")
        .accessibilityHint(spoken)
    }

    @ViewBuilder private func expectedRow(_ s: OrderSummary) -> some View {
        if let exp = s.expected {
            let text = exp.from == exp.to
                ? "\(ActionRules.dayText(exp.from)), \(exp.by)'s words"
                : "\(OrderWords.spanText(exp.from, exp.to).replacingOccurrences(of: " and ", with: " to ")), \(exp.by)'s words"
            VStack(alignment: .leading, spacing: 4) {
                detailRow("Expected", text)
                if let old = s.oldExpected, old.from != exp.from || old.to != exp.to {
                    Text(OrderWords.spanText(old.from, old.to).replacingOccurrences(of: " and ", with: " to "))
                        .strikethrough()
                        .voice(.small, Ink.soft)
                        .padding(.horizontal, 14)
                        .padding(.bottom, 10)
                }
                if canAddToCalendar(s) {
                    Button("Add to calendar") { showCalendar = true }
                        .buttonStyle(WordButton(color: Ink.redText))
                        .frame(minHeight: 44)
                        .padding(.horizontal, 14)
                        .padding(.bottom, 8)
                }
            }
        } else {
            detailRow("Expected", "No delivery day given yet")
        }
    }

    private func canAddToCalendar(_ s: OrderSummary) -> Bool {
        guard open, page.receivedAt == nil, !s.isDeliveredOrReceived, !OrderStep.terminal.contains(s.step.step), s.expected != nil else { return false }
        let toolOn = Tools.named(EventPlan.name).map { app.settings.level($0) != .off } == true
        return toolOn && app.calendarOffer.write
    }

    private func returnRow(_ ret: (line: String, source: String, lastDay: Day?)) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            detailRow("Return", ret.source.isEmpty ? ret.line : "\(ret.line), \(ret.source)")
            if open, ret.lastDay != nil, page.keepingAt == nil {
                Button("Keeping it") { app.shop.markKeeping(folder) }
                    .buttonStyle(OutlineButton())
                    .padding(.horizontal, 14)
                    .padding(.bottom, 12)
            }
        }
    }
}

private struct AnyOrderStyle: ButtonStyle {
    private let render: (Configuration) -> AnyView
    init<S: ButtonStyle>(_ style: S) {
        render = { AnyView(style.makeBody(configuration: $0)) }
    }
    func makeBody(configuration: Configuration) -> some View {
        render(configuration)
    }
}
