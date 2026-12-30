import XCTest

/// Shots of the approved bills and shopping design (#462-#467) using invented merchants and data only.
/// Covers light and dark appearances at normal and largest text sizes.
final class BillsDesignShotsUITests: BillsWalk {
    override var album: String { "bills-design-shots" }

    private func billsDesign(_ size: String) {
        tag = size
        open("page-design", "To pay next")
        shot("design-bills-home")
        bring(any("Recurring"))
        shot("design-bills-recurring")

        // Nordtel series detail.
        open("page-design", "Recurring")
        tap("Nordtel GmbH", then: "2 distinct invoices")
        shot("design-nordtel-series")

        // Looma AI duplicate receipt compare sheet.
        open("page-design", "Have a look")
        tap("2 receipts?", then: "Are these the same payment?")
        shot("design-looma-compare")

        // All bills clean category shelves + uncategorised Korsak Systems with Look up.
        open("page-design", "To pay next")
        bring(any("All bills"))
        tap("All bills", then: "Phone & internet")
        shot("design-all-bills")
        bring(any("Korsak Systems"))
        shot("design-all-bills-uncategorised")

        // Bills settings with Resolve new merchants automatically toggle.
        open("page-design", "To pay next")
        bring(any("Mail checked"))
        tap("Mail checked", then: "Resolve new merchants automatically")
        shot("design-bills-settings")
    }

    private func shoppingDesign(_ size: String) {
        tag = size
        app.terminate()
        XCUIDevice.shared.appearance = .light
        app.launchArguments = textSize(size == "large" ? "largest" : "normal")
        app.launchEnvironment["CABOOSE_FRESH"] = "1"
        app.launchEnvironment["CABOOSE_SEED_THEME"] = "light"
        app.launchEnvironment["CABOOSE_SEED_SHOP"] = "calm_shopping"
        app.launch()
        XCTAssert(any("Orders").waitForExistence(timeout: patience))
        XCTAssert(!any("Nothing watched yet").exists, "empty Watching card should stay hidden")
        XCTAssert(!any("No gift ideas yet").exists, "empty Gift lists card should stay hidden")
        shot("design-shopping-home")

        tap("December:", then: "Ride to Uferweg 7")
        shot("design-food-rides-list")

        app.terminate()
        app.launchEnvironment["CABOOSE_SEED_SHOP"] = "hopride_detail"
        app.launch()
        XCTAssert(any("Total breakdown").waitForExistence(timeout: patience))
        shot("design-hopride-detail")
    }

    func testBillsDesignNormal() { billsDesign("normal") }
    func testBillsDesignLargest() { billsDesign("large") }
    func testShoppingDesignNormal() { shoppingDesign("normal") }
    func testShoppingDesignLargest() { shoppingDesign("large") }
}
