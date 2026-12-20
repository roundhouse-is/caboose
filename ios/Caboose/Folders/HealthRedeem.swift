import Foundation

/// Germany E-Rezept redeem state on iPhone.
enum HealthRedeem {
    static let gematikURL = URL(string: "https://erezept.gematik.de/open")!

    struct IOSChoice: Equatable {
        let state: IOSState
        var key: String { state.rawValue }
        let button: String?
        let line: String
    }

    enum IOSState: String, Equatable {
        case ask, app, card
    }

    static func ios(saved: String) -> IOSChoice {
        switch saved.trimmingCharacters(in: .whitespacesAndNewlines) {
        case "app":
            IOSChoice(state: .app, button: HealthWords.openERezeptApp, line: "")
        case "card":
            IOSChoice(state: .card, button: nil, line: HealthWords.takeCardOnly)
        default:
            IOSChoice(state: .ask, button: nil, line: HealthWords.redeemAsk)
        }
    }

    static func choiceLabel(saved: String) -> String {
        switch saved.trimmingCharacters(in: .whitespacesAndNewlines) {
        case "app": HealthWords.eRezeptAppName
        case "card": HealthWords.withYourCard
        default: HealthWords.notSet
        }
    }
}
