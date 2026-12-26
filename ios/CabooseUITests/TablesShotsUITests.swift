import XCTest

/// Pictures of tables in an answer, light and dark, at the normal and the largest text. `TablesUiTest` on Android has the same ones. Invented data.
final class TablesShotsUITests: ScreenTest {
    private static let all = [
        ("rank", "Voltwerk has it now.\n\n| # | Shop | Data | Price | Good to know |\n|---|---|---|---|---|\n| 1 | **[Voltwerk](https://example.com/v)** | 10 GB | from 9,99 € | Ends by itself after a month, nothing to cancel |\n| 2 | Kornhaus | 40 GB | - | Opens in January, so the price is not known yet |\n| 3 | Marktfeld | n/a | 19,99 € | The contract runs for two years from the first day |"),
        ("above", "Two days, four things.\n\n| Day | From | What is on |\n|---|---|---|\n| Saturday | 9:00 | Market at the harbour, with bread, cheese and fish from the boats, and a band that plays at the gate |\n|  | 13:00 | Concert in the old hall, the doors open an hour before |\n| Sunday | 10:00 | A walk along the coast with a guide, take good shoes |\n|  | 15:00 | Cake in the garden behind the library |"),
        ("2", "The library is open on Saturday.\n\n| Day | Open |\n|---|---|\n| Monday to Friday | 9:00 to 18:30 |\n| Saturday | 10:00 to 14:00 |\n| Sunday | Closed |"),
        ("3", "Kornhaus is the cheapest. Marktfeld has it today for €36 more.\n\n| Shop | Price | Delivery |\n|---|---:|---|\n| [Voltwerk](https://example.com/v) | €749 | Tomorrow |\n| [Kornhaus](https://example.com/k) | €729 | Wed 30 Dec |\n| [Marktfeld](https://example.com/m) | €765 | Today |\n| [Boltbox](https://example.com/b) | €739 | 2 to 3 days |"),
        ("4", "For the first ferry I would take Harbour House.\n\n| Hotel | A night | Walk to the ferry | Good to know |\n|---|---|---|---|\n| **[Harbour House](https://example.com/harbour)** | 89 € | 4 min | Breakfast from 6:30, so you can eat before the first ferry |\n| [The Lantern](https://example.com/lantern) | 104 € | 9 min | Quiet rooms at the back, the front looks on the tram |\n| [Pier Rooms](https://example.com/pier) | 76 € | 15 min | No lift, and after 20:00 the key is in a box |"),
        ("6", "The 8:12 needs no change.\n\n| Leaves | Arrives | Train | Changes | Platform | Price |\n|---|---|---|---|---|---|\n| 8:12 | 10:40 | IC 412 | 0 | 3 | 38.90 € |\n| 8:42 | 11:25 | RE 7 | 1 | 7 | 24.00 € |\n| 9:12 | 11:40 | IC 414 | 0 | 3 | 1.038,90 € |"),
        ("many", "Heating makes the difference. The rest changes little.\n\n| Use | Jan | Feb | Mar | Apr | May | Jun | Jul | Aug | Sep | Oct |\n|---|---|---|---|---|---|---|---|---|---|---|\n| Heating | 412 | 371 | 298 | 164 | 61 | 0 | 0 | 0 | 48 | 170 |\n| Hot water | 96 | 88 | 94 | 90 | 87 | 82 | 80 | 81 | 85 | 91 |\n| Cooking | 31 | 28 | 33 | 30 | 29 | 27 | 26 | 28 | 30 | 31 |"),
        ("text", "Three words in the contract matter.\n\n| Term | What it means | What to do |\n|---|---|---|\n| Deposit | Money that you get back when you hand in the keys at the end | Ask for a receipt, reference `KQ7R2M` |\n| Notice | How long before you leave you have to say so |  |\n| Running costs | Water, heating and the cleaning of the stairs, see [the list](https://example.com/a) or [the law](https://example.com/b) | Compare them with last year |"),
        ("edge", "Five stops, all on foot.\n\n| Stop | Time | What is there |\n|---|---|---|\n| Kornmark | 8:15 | The harbour with its fish market and two places for breakfast |\n| Linden Hall | 9:15 | A choir sings here at noon, free of charge |\n| Mill Lane | 10:15 | Old mills along the water, the third one can be visited |\n| Tarn Lighthouse | 11:15 | A steep path, take good shoes and something to drink |\n| North Path | 12:15 | Benches with a view over the whole bay |"),
        ("long", "Ten stops, all on foot.\n\n| Stop | Time | What is there |\n|---|---|---|\n| Kornmark | 8:15 | The harbour with its fish market, a small park, a playground and two good places for breakfast |\n| Linden Hall | 9:15 | A choir sings here at noon, free of charge |\n| Mill Lane | 10:15 | Old mills along the water, the third one can be visited |\n| Tarn Lighthouse | 11:15 | A steep path, take good shoes and something to drink |\n| North Path | 12:15 | Benches with a view over the whole bay |\n| Ostrelde | 13:15 | A bakery that closes early in winter |\n| Harrowmere | 14:15 | Change here for the bus back to the harbour |\n| Tindvik | 15:15 | A small museum about ships and the people on them |\n| Ammerfeld | 16:15 | The last stop, with a warm waiting room |\n| Pier 4 | 17:15 | The ferry home, tickets on board |"),
    ]
    private func shot(_ name: String) {
        let a = XCTAttachment(screenshot: XCUIScreen.main.screenshot())
        a.name = name; a.lifetime = .keepAlways
        add(a)
    }
    /// The simulator can miss a change of its look, and then a picture would have the wrong name.
    private func isDark() -> Bool {
        var p = [UInt8](repeating: 0, count: 4)
        guard let image = XCUIScreen.main.screenshot().image.cgImage,
              let c = CGContext(data: &p, width: 1, height: 1, bitsPerComponent: 8, bytesPerRow: 4, space: CGColorSpaceCreateDeviceRGB(), bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue) else { return false }
        c.interpolationQuality = .medium
        c.draw(image, in: CGRect(x: 0, y: 0, width: 1, height: 1))
        return p[0] < 128
    }
    private func pictures(_ size: String, _ type: String) {
        defer { XCUIDevice.shared.appearance = .light }
        for (theme, look) in [("light", XCUIDevice.Appearance.light), ("dark", .dark)] {
            app.terminate()
            XCUIDevice.shared.appearance = look
            for (name, said) in Self.all {
                app.terminate()
                app.launchArguments = ["-UIPreferredContentSizeCategoryName", type]
                app.launchEnvironment["CABOOSE_SERVER_URL"] = server.url
                app.launchEnvironment["CABOOSE_SEED_CARDS"] = "answer"
                app.launchEnvironment["CABOOSE_SEED_ANSWER"] = said
                app.launch()
                let words = app.staticTexts.matching(NSPredicate(format: "label == %@", said.components(separatedBy: "\n")[0])).firstMatch
                XCTAssert(words.waitForExistence(timeout: patience), app.debugDescription)
                settled(words)
                // A change that was missed is made again, now that the app is open.
                if isDark() != (theme == "dark") {
                    XCUIDevice.shared.appearance = look == .dark ? .light : .dark; XCUIDevice.shared.appearance = look
                    let changed = expectation(for: NSPredicate { [self] _, _ in isDark() == (theme == "dark") }, evaluatedWith: nil)
                    wait(for: [changed], timeout: patience)
                }
                XCTAssertEqual(isDark(), theme == "dark", "\(name), \(theme)")
                shot("iphone-\(name)-\(theme)-\(size)")
                if size == "largest" { app.swipeDown(); shot("iphone-\(name)-up-\(theme)-\(size)") }
                else if name == "many" || name == "6" {
                    let heating = app.staticTexts.matching(NSPredicate(format: "label BEGINSWITH %@", name == "many" ? "Hot water" : "8:42")).firstMatch
                    if heating.exists { heating.swipeLeft(); shot("iphone-\(name)-aside-\(theme)-\(size)") }
                } else if name == "4" {
                    let turn = app.buttons["Show as a table"]
                    XCTAssert(turn.waitForExistence(timeout: patience)); turn.tap()
                    XCTAssert(app.buttons["Show as a list"].waitForExistence(timeout: patience)); shot("iphone-4-table-\(theme)-\(size)")
                }
            }
        }
    }
    /// The same rule in a card, and nothing of a column without a value.
    func testCard() {
        defer { XCUIDevice.shared.appearance = .light }
        let rows = #"[["Harbour House",89,"Old harbour","Breakfast from 6:30, so you can eat before the ship leaves"],["Pier Rooms",76,"",""]]"#
        for (theme, look) in [("light", XCUIDevice.Appearance.light), ("dark", .dark)] {
            XCUIDevice.shared.appearance = look
            server.add(.call("ui_show", #"{"type":"table","title":"Hotels","text":"Two of them.","cols":["Hotel","A night","Area","Good to know"],"rows":\#(rows)}"#), .words("Harbour House serves breakfast in time."))
            open(); say("Compare two hotels"); seen("Harbour House serves breakfast in time."); seen("Pier Rooms. A night: 76")
            settled(app.buttons["Show as a table"]); shot("iphone-card-\(theme)-normal")
        }
    }
    func testNormal() { pictures("normal", "UICTContentSizeCategoryL") }
    func testLargest() { pictures("largest", "UICTContentSizeCategoryAccessibilityXXXL") }
}
