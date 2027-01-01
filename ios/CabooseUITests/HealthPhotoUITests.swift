import XCTest

/// **Add a medicine** from a picture, with a seeded picture and a reader that answers at once (`CABOOSE_MED_READ`). Invented medicines only.
final class HealthPhotoUITests: ScreenTest {
    private let lines = ["Praxis Dr. Mira Feldkamp", "Rezept vom 02.12.2026", "Velomir 2,5 mg N2 50 St. 1-0-1", "Sortalin 20 mg N1 20 St. 0-0-1", "Dr. Mira Feldkamp"]

    private var shots: URL {
        let url = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0].appending(path: "med-photo-shots")
        try? FileManager.default.createDirectory(at: url, withIntermediateDirectories: true)
        return url
    }
    private func shot(_ name: String) {
        let image = XCUIScreen.main.screenshot()
        let a = XCTAttachment(screenshot: image); a.name = name; a.lifetime = .keepAlways; add(a)
        try? image.pngRepresentation.write(to: shots.appending(path: "\(name).png"))
    }

    /// A rich health folder, a picture of a prescription for the camera, and what the reader makes of it: the phone reads 25 mg where the
    /// server read 2,5 mg.
    private func launch(theme: String, size: String) throws {
        let box = CGRect(x: 0, y: 0, width: 1_240, height: 900), picture = URL.temporaryDirectory.appending(path: "\(UUID().uuidString).jpg"), format = UIGraphicsImageRendererFormat()
        format.scale = 1
        try UIGraphicsImageRenderer(size: box.size, format: format).jpegData(withCompressionQuality: 0.9) { c in
            UIColor.white.setFill(); c.fill(box)
            for (i, l) in lines.enumerated() { (l as NSString).draw(at: CGPoint(x: 80, y: 120 + i * 60), withAttributes: [.font: UIFont.systemFont(ofSize: 30)]) }
        }.write(to: picture)
        let page = lines.joined(separator: "\n")
        let said: [String: Any] = ["letter_date": "2026-12-02", "date_quote": lines[1], "prescriber": "Dr. Mira Feldkamp", "medicines": [
            ["name": "Velomir", "strength": "2,5 mg", "dose_words": "1-0-1", "per_day": "2", "pack": "50", "quote": lines[2]],
            ["name": "Sortalin", "strength": "20 mg", "dose_words": "0-0-1", "per_day": "1", "pack": "20", "quote": lines[3]],
        ]]
        let read = URL.temporaryDirectory.appending(path: "\(UUID().uuidString).json")
        try JSONSerialization.data(withJSONObject: ["page": page, "phone": page.replacingOccurrences(of: "2,5 mg", with: "25 mg"), "said": said]).write(to: read)
        XCUIDevice.shared.appearance = theme == "dark" ? .dark : .light
        app.launchArguments = ["-UIPreferredContentSizeCategoryName", size == "largest" ? "UICTContentSizeCategoryAccessibilityXXXL" : "UICTContentSizeCategoryL"]
        app.launchEnvironment["CABOOSE_SEED_HEALTH"] = "page"
        app.launchEnvironment["CABOOSE_SEED_THEME"] = theme
        app.launchEnvironment["CABOOSE_SEED_REGION"] = "DE"
        app.launchEnvironment["CABOOSE_LOCK"] = "off"
        app.launchEnvironment["CABOOSE_CAMERA"] = picture.path()
        app.launchEnvironment["CABOOSE_MED_READ"] = read.path()
        app.launch()
        seen("Ramipril")
    }

    /// Opens the three ways and takes the photo, which the seeded camera gives at once.
    private func photograph(_ tag: String) {
        tap("Medicines")
        tap("Add a medicine")
        seen("Take a photo"); seen("Choose a picture or file"); seen("Type it")
        shot("ios-med-choice-\(tag)")
        app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Take a photo")).firstMatch.tap()
        seen("Check what was read")
    }

    func testAPrescriptionIsReadIntoOneFormPerMedicineAndSaved() throws {
        try launch(theme: "light", size: "normal")
        photograph("light-normal")
        seen("Sortalin")
        seen("Check this on the paper. It was read as 2,5 mg.")
        shot("ios-med-review-light-normal")
        write("2.5 mg", into: app.textFields.matching(identifier: "Strength").firstMatch)
        tap("Save 2 medicines")
        XCTAssert(app.staticTexts["Check what was read"].waitForNonExistence(timeout: patience), "the review stays open")
        let row = app.staticTexts.matching(NSPredicate(format: "label CONTAINS %@", "Velomir")).firstMatch
        for _ in 0..<8 where !row.exists { app.swipeDown() }
        seen("Velomir")
        seen("Sortalin")
    }

    func testShotsAtTheLargestTextInDark() throws {
        try launch(theme: "dark", size: "largest")
        photograph("dark-largest")
        shot("ios-med-review-dark-largest")
        app.swipeUp()
        shot("ios-med-review-dark-largest-2")
        // At this size the second medicine is some screens down, and the form makes its rows as they come near.
        let second = app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@ OR value CONTAINS %@", "Sortalin", "Sortalin")).firstMatch
        seen("This pack began on")
        for _ in 0..<12 where !(second.exists && second.isHittable) { app.swipeUp() }
        XCTAssertTrue(second.isHittable, "the second medicine is out of reach")
        shot("ios-med-review-dark-largest-3")
    }
}
