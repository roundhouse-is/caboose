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
    static let addMedicine = "Add a medicine"
    static let addYourPractice = "Add your practice"
    static func yourPracticeRow(_ name: String, _ phone: String) -> String {
        phone.isEmpty ? "Your practice: \(name)" : "Your practice: \(name), \(phone)"
    }
    static let orderNow = "Order now"
    static let iOrdered = "I ordered"
    static let collected = "Collected"
    static let markedAsOrdered = "Marked as ordered"
    static let markedAsCollected = "Collected"
    static let asNeeded = "As needed"
    static let addPackSize = "Add the pack size to get an order day"
    static let addPerDay = "Add how many a day to get an order day"
    static func orderByLine(_ day: String) -> String { "Order by \(day)" }
    static func collectByLine(_ day: String) -> String { "Collect by \(day)" }
    static func redeemByLine(_ day: String) -> String { "Redeem by \(day)" }
    static let redeemLineDE = "Take your card to the pharmacy, or use your E-Rezept app."
    static let cardLineDE = "If you have not been to the practice this quarter, they may ask you to bring your card."
    static let noConditionLinked = "No condition linked"
    static let linkIt = "Link it"
    static let copy = "Copy"
    static let copied = "Copied"
    static let callThePractice = "Call the practice"
    static func orderTitle(_ name: String) -> String { "Order \(name)" }
    static func orderAction(_ name: String) -> String { "Order \(name)" }
    static func collectAction(_ name: String) -> String { "Collect \(name)" }
    static func redeemAction(_ name: String) -> String { "Redeem \(name)" }

    static let fieldName = "Name"
    static let fieldStrength = "Strength"
    static let hintStrength = "Like: 5 mg"
    static let fieldPerDay = "How many a day"
    static let hintPerDay = "Like: 1 or 0.5"
    static let fieldAsNeeded = "Only when needed"
    static let fieldPack = "In a full pack"
    static let hintPack = "Like: 28"
    static let fieldBegan = "This pack began on"
    static let fieldNeeds = "Days your practice needs"
    static let hintNeeds = "5 working days if you leave it empty"
    static let fieldPillCount = "Pill count"
    static let hintPillCount = "Left today"
    static let takeItOut = "Take it out"
    static let cancel = "Cancel"
    static let save = "Save"
    static let openItsPaper = "Open its paper"
    static let fieldPracticeName = "Name of your practice"
    static let fieldPracticePhone = "Phone number"
    static let reminderTitle = "Reminder"
    static let reminderLockedBody = "Unlock to read it"
    static let reminderPlain = "Reminder from Caboose"
    static let later = "Later"

    static let diagnosesTitle = "Diagnoses"
    static let diagnosesEmpty = "Diagnoses from your letters show here"

    // Slice 3: Reading papers
    static let checkTheseTitle = "Check these"
    static let checkTheseIntro = "Read from your papers. Keep what is right."
    static let keep = "Keep"
    static let notRight = "Not right"
    static let markAsChronic = "Mark as chronic"
    static let notChronic = "Not chronic"
    static let explainTheLetter = "Explain the letter"
    static let chronicByYou = "Chronic, marked by you"
    static func chronicByLetter(_ date: String) -> String { "Chronic, the letter of \(date) says" }
    static let linkedByYou = "Linked by you"
    static func linkedInLetter(_ date: String) -> String { "Linked in the letter of \(date)" }
    static func translationPrefix(_ text: String) -> String { "Translation: \(text)" }
    static func againFrom(_ name: String, _ date: String) -> String { "\(name) again, from the letter of \(date)" }
    static func forConditionLine(_ words: String, _ link: String) -> String { "For: \(words). \(link)" }
    static let medicinesLabel = "Medicines"
    static let linkConditionTitle = "Link condition"
    static let noLinkedDiagnoses = "No kept diagnoses yet"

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
            addMedicine,
            addYourPractice,
            yourPracticeRow("Praxis Beispiel", "0221 5550100"),
            orderNow,
            iOrdered,
            collected,
            markedAsOrdered,
            asNeeded,
            addPackSize,
            addPerDay,
            orderByLine("Mon 14 Dec"),
            collectByLine("Mon 21 Dec"),
            redeemByLine("Mon 21 Dec"),
            redeemLineDE,
            cardLineDE,
            noConditionLinked,
            linkIt,
            copy,
            copied,
            callThePractice,
            orderTitle("Ramipril"),
            orderAction("Ramipril"),
            collectAction("Ramipril"),
            redeemAction("Ramipril"),
            fieldName,
            fieldStrength,
            hintStrength,
            fieldPerDay,
            hintPerDay,
            fieldAsNeeded,
            fieldPack,
            hintPack,
            fieldBegan,
            fieldNeeds,
            hintNeeds,
            fieldPillCount,
            hintPillCount,
            takeItOut,
            cancel,
            save,
            openItsPaper,
            fieldPracticeName,
            fieldPracticePhone,
            reminderTitle,
            reminderLockedBody,
            reminderPlain,
            later,
            diagnosesTitle,
            diagnosesEmpty,
            checkTheseTitle,
            checkTheseIntro,
            keep,
            notRight,
            markAsChronic,
            notChronic,
            explainTheLetter,
            chronicByYou,
            chronicByLetter("3 Nov 2026"),
            linkedByYou,
            linkedInLetter("3 Nov 2026"),
            translationPrefix("High blood pressure"),
            againFrom("Ramipril", "3 Nov 2026"),
            forConditionLine("Arterielle Hypertonie", linkedInLetter("3 Nov 2026")),
            medicinesLabel,
            linkConditionTitle,
            noLinkedDiagnoses,
        ]
    }
}
