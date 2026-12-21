import Foundation
import UIKit

/// Writes the mail about a late or missing order from the facts, with no model.
nonisolated enum OrderMailDraft {
    /// `about` is a question about food or a ride: the body says which order, and the person writes the rest.
    enum Kind: String, Sendable { case late, missing, about }

    struct Order: Equatable, Sendable {
        var shopName = ""
        var number = ""
        var ordered: Day?
        var expected: OrderWords.Expected?
        var carrier = ""
        var parcel = ""
        var delivered: Day?
        var replyTo = ""
        var sender = ""
    }

    struct Draft: Equatable, Sendable {
        var address: String
        var subject: String
        var body: String
        var note: String

        var url: URL? {
            Mailto.url(address.isEmpty ? [] : [address], subject, body)
        }
    }

    private static func address(_ raw: String) -> String {
        let t = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        if let start = t.firstIndex(of: "<"), let end = t.lastIndex(of: ">"), start < end {
            return String(t[t.index(after: start)..<end]).trimmingCharacters(in: .whitespacesAndNewlines)
        }
        return t
    }

    private static func takesNoReplies(_ email: String) -> Bool {
        guard let at = email.firstIndex(of: "@") else { return false }
        let local = String(email[..<at]).lowercased().filter { $0.isLetter || $0.isNumber }
        guard !local.isEmpty else { return false }
        for part in ["noreply", "donotreply", "donotrespond", "noresponse", "mailerdaemon", "automated"] where local.hasPrefix(part) {
            return true
        }
        return false
    }

    static func of(_ order: Order, _ kind: Kind, zone: TimeZone = .current) -> Draft {
        let reply = address(order.replyTo)
        let from = reply.isEmpty ? address(order.sender) : reply
        let takes = !from.isEmpty && takesNoReplies(from)
        let to = takes ? "" : from
        let shop = order.shopName.isEmpty ? "The shop" : order.shopName
        let note = takes ? "\(shop)'s mail came from an address that takes no replies. Add the shop's address." : ""

        let number = order.number.trimmingCharacters(in: .whitespacesAndNewlines)
        let subject = number.isEmpty ? "Order" : "Order \(number)"
        var lines: [String] = []
        let numberPart = number.isEmpty ? "" : " \(number)"
        let dayPart = order.ordered.map { " of \(ActionRules.dayText($0))" } ?? ""
        if kind == .about {
            return Draft(address: to, subject: subject, body: "Hello, I write about my order\(numberPart)\(dayPart).", note: note)
        }
        lines.append("Hello, my order\(numberPart)\(dayPart) has not arrived.")
        if kind == .missing, let delivered = order.delivered {
            if order.carrier.isEmpty {
                lines.append("It was delivered on \(ActionRules.dayText(delivered)), but I did not receive it.")
            } else {
                lines.append("\(order.carrier) says it was delivered on \(ActionRules.dayText(delivered)), but I did not receive it.")
            }
        }
        if let exp = order.expected {
            if exp.from == exp.to {
                lines.append("You expected delivery on \(ActionRules.dayText(exp.from)).")
            } else {
                lines.append("You expected delivery between \(OrderWords.spanText(exp.from, exp.to)).")
            }
        }
        let parcel = order.parcel.trimmingCharacters(in: .whitespacesAndNewlines)
        if !parcel.isEmpty {
            if order.carrier.isEmpty {
                lines.append("Parcel number \(parcel).")
            } else {
                lines.append("\(order.carrier) parcel number \(parcel).")
            }
        }
        lines.append("Please tell me where it is.")
        lines.append("Thank you.")
        return Draft(address: to, subject: subject, body: lines.joined(separator: " "), note: note)
    }

    static func order(folder: Folder, page: ShopPage, state: FolderState, zone: TimeZone = .current) -> Order {
        let summary = OrderSummary.build(folder: folder, page: page, state: state, zone: zone)
        let shopDomain = summary.shopDomain.lowercased()
        let mails = folder.mails.filter { !$0.isPaper && !$0.own && !$0.failed }
        let shopMails = mails.filter { m in
            let d = Providers.domain(m.sender).lowercased()
            return shopDomain.isEmpty || TrackLink.hostMatches(d, domain: shopDomain)
        }
        let pool = shopMails.isEmpty ? mails : shopMails
        let newest = pool.max { ($0.at, $0.id) < ($1.at, $1.id) }
        let delivered = summary.stages.first { $0.step == "delivered" }.map { Day($0.at, zone) }
        return Order(
            shopName: summary.shopName,
            number: summary.orderNumber,
            ordered: summary.orderedDay,
            expected: summary.expected,
            carrier: summary.carrier,
            parcel: summary.parcels.first?.number ?? "",
            delivered: delivered,
            replyTo: newest?.replyTo ?? "",
            sender: newest?.sender ?? ""
        )
    }

    /// Every iPhone has Mail. The simulator answers no to mailto even with it installed.
    @MainActor static var hasMailApp: Bool {
        #if targetEnvironment(simulator)
        true
        #else
        UIApplication.shared.canOpenURL(URL(string: "mailto:")!)
        #endif
    }
}
