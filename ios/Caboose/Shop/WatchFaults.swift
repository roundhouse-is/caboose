import SwiftUI

/// The words of Add a watch when it ends without a draft, over the shops it found, and of a watch read in the browser. As on Android.
nonisolated enum WatchFaults {
    /// What the person can do next. `opened`: they are on the page in Caboose's browser, maybe to pass a check there. When they come
    /// back, the same session reads it again.
    enum Next: Equatable, Sendable { case none, again, link, open, opened }

    static let errand = Errand(what: "Do what the page asks, then go back.", back: "Back to the watch")
    static let browserWhere = "Where Caboose looks: this page, in its browser, when you open Your shopping, once a day at most"
    static func browserChecked(_ clock: String) -> String { "Checked \(clock) in Caboose's browser. It looks again when you open Your shopping, once a day at most." }

    /// The line over the shops found by name, with the range of their prices. Doubts stand below, for the person to tick.
    static func found(_ cents: [Int], _ name: String) -> String {
        guard let low = cents.min(), let high = cents.max() else { return "Caboose found prices, but is not sure they are for \(name). Tick the ones to watch." }
        let range = low < high ? ", from \(ShopMoney.euro(low)) to \(ShopMoney.euro(high))" : ""
        return "Caboose found \(cents.count == 1 ? "1 shop" : "\(cents.count) shops") with a price for \(name)\(range). Untick any that is not the same product."
    }

    static func name(_ fault: ShopCheck.PageFault, _ name: String) -> String {
        switch fault {
        case .search: "The web search does not answer right now. Nothing was read."
        case .noPrice: "Caboose found no shop with a price for \(name)."
        case .server: "Turn on web search to start from a product's name."
        default: "Could not open this page."
        }
    }

    static func link(_ fault: ShopCheck.PageFault) -> String {
        switch fault {
        case .gone: "This page says it is no longer listed."
        case .noPrice: "Caboose cannot read a price on this page, also not in its browser."
        case .same: "That shop is already watched here."
        default: "Caboose could not read this page, also not in its browser."
        }
    }

    static func next(isLink: Bool, _ fault: ShopCheck.PageFault) -> Next {
        if isLink { return fault == .gone || fault == .same ? .none : .open }
        return fault == .search ? .again : fault == .noPrice ? .link : .none
    }

    static func hint(_ next: Next) -> String? {
        switch next {
        case .link: "Paste the link of the product page at a shop, and Caboose watches that page."
        case .open: "If the page asks you to show you are a person, open it in Caboose's browser and do that once. When you come back, Caboose reads it again."
        default: nil
        }
    }
}

/// One shop of a draft, with its price and a tick.
struct ShopPickRow: View {
    let host: String, cents: Int, deliveryCents: Int
    var out = false
    @Binding var on: Bool

    var body: some View {
        Button { on.toggle() } label: {
            HStack(alignment: .top, spacing: 10) {
                Image(systemName: on ? "checkmark.square.fill" : "square").foregroundStyle(Ink.text).accessibilityHidden(true)
                VStack(alignment: .leading, spacing: 2) {
                    Text("\(ShopMoney.euro(cents)) at \(host)" + (deliveryCents < 0 ? ", delivery not stated" : "")).voice(.strong).multilineTextAlignment(.leading)
                    if deliveryCents == 0 { Text("Free delivery").voice(.small, Ink.soft) }
                    else if deliveryCents > 0 { Text("Delivery: \(ShopMoney.euro(deliveryCents))").voice(.small, Ink.soft) }
                    if out { Text("Out of stock today").voice(.small, Ink.soft) }
                }
            }
            .frame(maxWidth: .infinity, minHeight: 48, alignment: .leading).contentShape(.rect)
        }.buttonStyle(.plain).accessibilityValue(on ? "On" : "Off").accessibilityAddTraits(.isToggle)
    }
}
