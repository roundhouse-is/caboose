import SwiftUI

/// Words of a watch that has no price to show. As on Android.
nonisolated enum WatchFaults {
    static let errand = Errand(what: "Do what the page asks, then go back.", back: "Back to the watch")
    static let hint = "If the page asks you to show you are a person, open it in Caboose's browser and do that once. When you come back, Caboose reads it again."
    static let full = "10 are watched here already. Take one out first."
    static let same = "That page is already watched here."
    static let nameOff = "Web search is off. With a link, Caboose reads that page."
    static let refused = "The web search does not answer right now. A link works."
    static let unsure = "Caboose is not sure that what it found fits. Look at it above."
    static let onlyOpen = "These sites ask apps not to check them by themselves. Caboose looks when you open Your shopping."
    static func none(_ name: String) -> String { "No new shop with a price found for \(name)." }

    static func link(_ fault: ShopCheck.PageFault) -> String {
        switch fault {
        case .gone: "This page says it is no longer listed."
        case .many: "This page shows many offers, not one product. Open the one you mean and share its link."
        case .noPrice: "Caboose cannot read a price on this page, also not in its browser."
        default: "Caboose could not read this page, also not in its browser."
        }
    }

    /// Why the price of a watched page is not of today.
    @MainActor static func page(_ w: ShopWatch, zone: TimeZone = .current) -> String {
        let since = w.faultSince.map { " since \(ActionRules.dayText(Day($0, zone)))" } ?? ""
        return switch w.fault {
        case "robots": "Its site asks apps not to check it by themselves. Caboose looks when you open Your shopping."
        case "noprice": "Could not find the price on this page\(since)"
        case "many": "This page shows many offers now, not one product\(since)"
        case "used": "This page sells a used one now\(since)"
        case "answered": "The shop's page did not answer\(since)"
        case "server": "Waiting for your server to read this page\(since)"
        case "gone": "No longer listed\(since)"
        default: ""
        }
    }

    /// The line of a watch that watches no page yet.
    @MainActor static func row(_ s: WatchState, searchOn: Bool) -> String {
        switch s.shows(live: false, searchOn: searchOn) {
        case .broad: "Very wide words. Tap to make them more exact."
        case .off: "Web search is off"
        case .silent: "The web search does not answer. Caboose tries again."
        case .doubt: s.doubts.count == 1 ? "1 find to look at" : "\(s.doubts.count) finds to look at"
        case .link: link(ShopCheck.PageFault(word: s.watch.fault))
        default: "No shop with a price yet"
        }
    }
}

/// One shop of a draft, with its price and a tick.
struct ShopPickRow: View {
    let host: String, cents: Int, deliveryCents: Int
    @Binding var on: Bool

    var body: some View {
        Button { on.toggle() } label: {
            HStack(alignment: .top, spacing: 10) {
                Image(systemName: on ? "checkmark.square.fill" : "square").foregroundStyle(Ink.text).accessibilityHidden(true)
                VStack(alignment: .leading, spacing: 2) {
                    Text("\(ShopMoney.euro(cents)) at \(host)" + (deliveryCents < 0 ? ", delivery not stated" : "")).voice(.strong).multilineTextAlignment(.leading)
                    if deliveryCents == 0 { Text("Free delivery").voice(.small, Ink.soft) }
                    else if deliveryCents > 0 { Text("Delivery: \(ShopMoney.euro(deliveryCents))").voice(.small, Ink.soft) }
                }
            }
            .frame(maxWidth: .infinity, minHeight: 48, alignment: .leading).contentShape(.rect)
        }.buttonStyle(.plain).accessibilityValue(on ? "On" : "Off").accessibilityAddTraits(.isToggle)
    }
}
