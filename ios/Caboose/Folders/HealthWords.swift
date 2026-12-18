import Foundation

/// All user-facing strings for the health folder, kept in one place so `HealthTests` can check them against `health.json`'s `never.words`.
nonisolated enum HealthWords {
    // Slice 1: Your health
    static let yourHealth = "Your health"
    static let openYourHealth = "Open Your health"
    static let startSpoken = "Start Your health, a folder for medicines, letters and reports"
    static let startBody = "Keep your medicines, letters and reports in one place. Caboose reminds you to order a repeat in time."
    static func startServerLine(_ server: String) -> String {
        "Letters and papers you add are read by your server, \(server). Everything else stays on this phone."
    }
    static let back = "Back"
    static let start = "Start"

    static let medicinesTitle = "Medicines"
    static let medicinesEmpty = "Add a medicine from a letter, a photo or by hand"
    static let diagnosesTitle = "Diagnoses"
    static let diagnosesEmpty = "Diagnoses from your letters show here"

    /// Every user-facing string template/constant shown in the app, checked against `never.words`.
    static var allShown: [String] {
        [
            yourHealth,
            openYourHealth,
            startSpoken,
            startBody,
            startServerLine("Example AI"),
            back,
            start,
            medicinesTitle,
            medicinesEmpty,
            diagnosesTitle,
            diagnosesEmpty,
        ]
    }
}
