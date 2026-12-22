import UIKit
import XCTest

/// Slice 1 of waiting work: the receipt sheet, the waiting row and the waiting receipt page, both looks and text sizes.
final class WaitingShotsUITests: ScreenTest {
    private var shotsFolder: URL {
        let url = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0]
            .appending(path: "waiting-receipts-shots", directoryHint: .isDirectory)
        try? FileManager.default.createDirectory(at: url, withIntermediateDirectories: true)
        return url
    }

    private func launchSeed(_ seed: String, large: Bool, camera: String? = nil) {
        XCUIDevice.shared.appearance = .light
        app.launchEnvironment["CABOOSE_FRESH"] = "1"
        app.launchEnvironment["CABOOSE_SEED_SHOP"] = seed
        app.launchEnvironment["CABOOSE_SEED_THEME"] = "light"
        app.launchEnvironment["CABOOSE_CAMERA"] = camera
        app.launchArguments = textSize(large ? "largest" : "normal")
        app.launch()
    }

    private func photo() throws -> String {
        let box = CGRect(x: 0, y: 0, width: 1_240, height: 1_754), file = URL.temporaryDirectory.appending(path: "\(UUID().uuidString).jpg"), format = UIGraphicsImageRendererFormat()
        format.scale = 1
        try UIGraphicsImageRenderer(size: box.size, format: format).jpegData(withCompressionQuality: 0.9) { c in
            UIColor(white: 0.95, alpha: 1).setFill(); c.fill(box)
            let lines = ["Voltwerk GmbH", "Invoice VW-418833", "Desk lamp, 1 x 24.90 EUR", "Total 24.90 EUR"]
            for (i, l) in lines.enumerated() { (l as NSString).draw(at: CGPoint(x: 130, y: 150 + i * 56), withAttributes: [.font: UIFont.systemFont(ofSize: 28)]) }
        }.write(to: file)
        return file.path()
    }

    private func shot(_ name: String) {
        let data = XCUIScreen.main.screenshot().pngRepresentation
        try? data.write(to: shotsFolder.appending(path: "\(name).png"))
    }

    private func capture(large: Bool) throws {
        let size = large ? "largest" : "normal"
        let cases = [("waiting_row", "row-waits"), ("waiting_page", "waiting-page"), ("waiting_row", "receipt-sheet")]
        for (seed, tag) in cases {
            launchSeed(seed, large: large, camera: tag == "receipt-sheet" ? try photo() : nil)
            switch tag {
            case "row-waits":
                seen("Waits to be read")
            case "waiting-page":
                seen("It is kept on this phone and waits for your server.")
            default:
                seen("Add receipt or watch")
                tap("Add receipt or watch")
                tap("A receipt or invoice")
                seen("It stays on your phone. Your server gets the picture once, to read it.")
                tap("Camera")
                seen("Receipt kept")
                tap("Add receipt or watch")
                tap("A receipt or invoice")
                tap("Camera")
                seen("This receipt is here already")
                seen("Open it")
            }
            lightAndDark { look in shot("iphone-\(tag)-\(look)-\(size)") }
            app.terminate()
        }
    }

    func testWaitingShotsNormal() throws { try capture(large: false) }
    func testWaitingShotsLargest() throws { try capture(large: true) }
}
