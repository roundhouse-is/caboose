import XCTest

/// The visible browser panel: reading a page, a send approval and the person's sign-in, light and dark, normal and largest text.
final class BrowserShotsUITests: ScreenTest {
    private func pages() {
        server.on("/browser/read") { _ in .init(type: "text/html; charset=utf-8", pieces: [Data("""
        <!doctype html><html><head><meta name="viewport" content="width=device-width,initial-scale=1"><title>Harbour timetable</title>
        <style>body{font-family:-apple-system,sans-serif;margin:0;padding:20px;background:#fff;color:#1c1c19}h1{font-size:26px;margin:0 0 6px}.lead{color:#57574e;margin:0 0 14px}
        .card{border:1px solid #dedacb;border-radius:12px;padding:12px 14px;margin:14px 0}.row{display:flex;justify-content:space-between;padding:7px 0;border-bottom:1px solid #eee}
        .row:last-child{border:0}.btn{display:inline-block;background:#d6341d;color:#fff;padding:10px 16px;border-radius:20px;text-decoration:none;margin-top:6px}</style></head>
        <body><h1>Harbour timetable</h1><p class="lead">Saturday trains from the north pier</p>
        <div class="card"><div class="row"><b>09:15</b><span>Harbour to Old Town</span></div>
        <div class="row"><b>10:40</b><span>Harbour to Old Town</span></div>
        <div class="row"><b>12:05</b><span>Harbour to Old Town</span></div></div>
        <a class="btn" href="/browser/next">Sunday times</a></body></html>
        """.utf8)]) }
        server.on("/browser/form") { _ in .init(type: "text/html; charset=utf-8", pieces: [Data("""
        <!doctype html><html><head><meta name="viewport" content="width=device-width,initial-scale=1"><title>Booking note</title>
        <style>body{font-family:-apple-system,sans-serif;margin:0;padding:20px;background:#fff;color:#1c1c19}h1{font-size:26px;margin:0 0 6px}.lead{color:#57574e;margin:0 0 14px}
        label{display:block;font-weight:600;margin:12px 0 4px}input{width:100%;box-sizing:border-box;font-size:17px;padding:10px 12px;border:1px solid #b9b7a9;border-radius:10px}
        button{margin-top:16px;background:#d6341d;color:#fff;border:0;border-radius:22px;padding:12px 20px;font-size:17px;font-weight:700}</style></head>
        <body><h1>Booking note</h1><p class="lead">Add a note for the ticket desk</p>
        <form action="/browser/sent" method="post"><label for="note">Note</label><input id="note" name="note" value="">
        <button type="submit">Send message</button></form></body></html>
        """.utf8)]) }
        server.on("/browser/sent") { _ in .init(type: "text/html; charset=utf-8", pieces: [Data("<title>Sent</title><body><p>Your note was sent.</p></body>".utf8)]) }
        server.on("/browser/buy") { _ in .init(type: "text/html; charset=utf-8", pieces: [Data("""
        <!doctype html><html><head><meta name="viewport" content="width=device-width,initial-scale=1"><title>Checkout</title>
        <style>body{font-family:-apple-system,sans-serif;margin:0;padding:20px;background:#fff;color:#1c1c19}h1{font-size:26px;margin:0 0 6px}.lead{color:#57574e;margin:0 0 14px}
        .card{border:1px solid #dedacb;border-radius:12px;padding:12px 14px;margin:14px 0}.row{display:flex;justify-content:space-between;padding:7px 0;border-bottom:1px solid #eee}
        .row:last-child{border:0}button{margin-top:16px;background:#d6341d;color:#fff;border:0;border-radius:22px;padding:12px 20px;font-size:17px;font-weight:700}</style></head>
        <body><h1>Checkout</h1><p class="lead">Harbour Railway</p>
        <form action="/browser/paid" method="post"><div class="card"><div class="row"><span>1 x Day pass, Line 4</span></div>
        <div class="row"><b>Total 9.50 EUR</b></div></div>
        <button type="submit">Place order</button></form></body></html>
        """.utf8)]) }
        server.on("/browser/paid") { _ in .init(type: "text/html; charset=utf-8", pieces: [Data("<title>Paid</title><body><p>Order placed.</p></body>".utf8)]) }
        server.on("/browser/login") { _ in .init(type: "text/html; charset=utf-8", pieces: [Data("""
        <!doctype html><html><head><meta name="viewport" content="width=device-width,initial-scale=1"><title>Sign in</title>
        <style>body{font-family:-apple-system,sans-serif;margin:0;padding:20px;background:#fff;color:#1c1c19}h1{font-size:26px;margin:0 0 6px}.lead{color:#57574e;margin:0 0 14px}
        label{display:block;font-weight:600;margin:12px 0 4px}input{width:100%;box-sizing:border-box;font-size:17px;padding:10px 12px;border:1px solid #b9b7a9;border-radius:10px}
        button{margin-top:16px;background:#d6341d;color:#fff;border:0;border-radius:22px;padding:12px 20px;font-size:17px;font-weight:700}.small{color:#57574e;font-size:14px;margin-top:12px}</style></head>
        <body><h1>Sign in</h1><p class="lead">Ticket desk account</p>
        <form action="/browser/home" method="post"><label for="email">Email</label><input id="email" name="email" autocomplete="username">
        <label for="password">Password</label><input id="password" type="password" name="password">
        <button type="submit">Sign in</button></form><p class="small">Your password stays on this iPhone.</p></body></html>
        """.utf8)]) }
    }

    private func shot(_ name: String) {
        let image = XCUIScreen.main.screenshot()
        let a = XCTAttachment(screenshot: image)
        a.name = name
        a.lifetime = .keepAlways
        add(a)
        if let dir = ProcessInfo.processInfo.environment["SHOTS_DIR"] {
            let url = URL(filePath: dir, directoryHint: .isDirectory)
            try? FileManager.default.createDirectory(at: url, withIntermediateDirectories: true)
            try? image.pngRepresentation.write(to: url.appending(path: "\(name).png"))
        }
    }

    private func launchTasks(theme: String, size: String) {
        app.terminate()
        app.launchArguments = ["-UIPreferredContentSizeCategoryName", size == "largest" ? "UICTContentSizeCategoryAccessibilityXXXL" : "UICTContentSizeCategoryL"]
        app.launchEnvironment["CABOOSE_FRESH"] = "1"
        app.launchEnvironment["CABOOSE_SEED_BROWSER"] = "tasks"
        app.launchEnvironment["CABOOSE_BROWSER_URL"] = "\(server.url)/browser/read"
        app.launchEnvironment["CABOOSE_BROWSER_URL2"] = "\(server.url)/browser/buy"
        app.launchEnvironment["CABOOSE_SEED_THEME"] = theme
        app.launch()
    }

    private func run(theme: String, size: String) {
        XCUIDevice.shared.appearance = theme == "dark" ? .dark : .light
        let type = size == "largest" ? "UICTContentSizeCategoryAccessibilityXXXL" : "UICTContentSizeCategoryL"
        pages()
        let all: [(String, String, String)] = [
            ("read", "read", "Harbour timetable"),
            ("send", "form", "Send this on 127.0.0.1?"),
            ("buy", "buy", "Buy this on 127.0.0.1?"),
            ("signin", "login", "YOUR TURN: SIGN IN"),
        ]
        for (tag, path, ready) in all {
            app.terminate()
            app.launchArguments = ["-UIPreferredContentSizeCategoryName", type]
            app.launchEnvironment["CABOOSE_FRESH"] = "1"
            app.launchEnvironment["CABOOSE_SEED_BROWSER"] = tag
            app.launchEnvironment["CABOOSE_BROWSER_URL"] = "\(server.url)/browser/\(path)"
            app.launchEnvironment["CABOOSE_SEED_THEME"] = theme
            app.launch()
            seen(ready)
            if tag != "signin" { _ = app.buttons["Stop Caboose"].waitForExistence(timeout: patience) }
            shot("browser-\(size)-\(theme)-\(tag)")
        }
        let cards: [(String, String)] = [("readcard", "Departures and fares, Line 4"), ("private", "No saved sign-ins. Nothing is kept after."), ("sites", "fares.example")]
        for (tag, ready) in cards {
            app.terminate()
            app.launchArguments = ["-UIPreferredContentSizeCategoryName", type]
            app.launchEnvironment["CABOOSE_FRESH"] = "1"
            app.launchEnvironment.removeValue(forKey: "CABOOSE_BROWSER_URL")
            app.launchEnvironment.removeValue(forKey: "CABOOSE_BROWSER_URL2")
            app.launchEnvironment["CABOOSE_SEED_BROWSER"] = tag
            app.launchEnvironment["CABOOSE_SEED_THEME"] = theme
            app.launch()
            seen(ready)
            if tag == "sites" { seen("Clear all sign-ins") }
            shot("browser-\(size)-\(theme)-\(tag)")
        }
        // Two tasks in two chats, one reading and one waiting on a buy approval, then the switcher list.
        launchTasks(theme: theme, size: size)
        seen("Harbour timetable")
        seen("1 more browser task")
        shot("browser-\(size)-\(theme)-tasks")
        tap("Open")
        seen("Step 2.")
        seen("Browser tasks")
        shot("browser-\(size)-\(theme)-panel-tasks")
        tap("Browser tasks")
        seen("Browser tasks")
        seen("Day pass checkout")
        seen("Buy this on 127.0.0.1?")
        seen("Stop all")
        shot("browser-\(size)-\(theme)-switcher")
    }

    func testLightNormal() { run(theme: "light", size: "normal") }
    func testDarkNormal() { run(theme: "dark", size: "normal") }
    func testLightLargest() { run(theme: "light", size: "largest") }
    func testDarkLargest() { run(theme: "dark", size: "largest") }

    /// At the largest text the approval card scrolls, so Allow once can be reached and tapped.
    func testAllowOnceAtLargestText() {
        pages()
        app.launchArguments = ["-UIPreferredContentSizeCategoryName", "UICTContentSizeCategoryAccessibilityXXXL"]
        app.launchEnvironment["CABOOSE_FRESH"] = "1"
        app.launchEnvironment["CABOOSE_SEED_BROWSER"] = "send"
        app.launchEnvironment["CABOOSE_BROWSER_URL"] = "\(server.url)/browser/form"
        app.launch()
        seen("SEND - NEEDS YOUR OK")
        seen("Send this on 127.0.0.1?")
        let allow = app.buttons["Allow once"]
        for _ in 0..<8 where !(allow.exists && allow.isHittable) { app.swipeUp() }
        XCTAssertTrue(allow.exists && allow.isHittable, "Allow once is not reachable")
        allow.tap()
        XCTAssertTrue(allow.waitForNonExistence(timeout: patience))
    }

    /// Copy link on the read card copies the address and says so.
    func testReadCardCopyLink() {
        app.launchArguments = ["-UIPreferredContentSizeCategoryName", "UICTContentSizeCategoryL"]
        app.launchEnvironment["CABOOSE_FRESH"] = "1"
        app.launchEnvironment["CABOOSE_SEED_BROWSER"] = "readcard"
        app.launch()
        seen("Departures and fares, Line 4")
        seen("Open a page")
        XCTAssertFalse(app.staticTexts["browser.open"].exists)
        seen("Open in browser")
        tap("Copy link")
        seen("Copied")
    }

    /// The panel switches to another task, and Stop all ends every task.
    func testSwitcherSwitchesAndStopsAll() {
        pages()
        launchTasks(theme: "light", size: "normal")
        seen("Harbour timetable")
        seen("1 more browser task")
        tap("Open")
        seen("Step 2.")
        seen("Browser tasks")
        tap("Browser tasks")
        seen("Browser tasks")
        seen("Day pass checkout")
        app.buttons["Open Day pass checkout"].tap()
        seen("Buy this on 127.0.0.1?")
        seen("Stop Caboose")
        tap("Browser tasks")
        seen("Browser tasks")
        tap("Stop all")
        seen("Stopped. Nothing more will be done.")
        XCTAssertFalse(app.buttons["Stop Caboose"].exists)
    }

    /// Shots of the recovered menu failure (closed and expanded steps) and the no-answer failure card across themes and text sizes.
    func testQuietFailures() {
        for (theme, size) in [("light", "normal"), ("dark", "normal"), ("light", "largest"), ("dark", "largest")] {
            XCUIDevice.shared.appearance = theme == "dark" ? .dark : .light
            let type = size == "largest" ? "UICTContentSizeCategoryAccessibilityXXXL" : "UICTContentSizeCategoryL"

            app.terminate()
            app.launchArguments = ["-UIPreferredContentSizeCategoryName", type]
            app.launchEnvironment["CABOOSE_FRESH"] = "1"
            app.launchEnvironment["CABOOSE_SEED_BROWSER"] = "recovered"
            app.launchEnvironment["CABOOSE_SEED_THEME"] = theme
            app.launch()
            seen("Searched with Kagi, 6 results")
            XCTAssertFalse(app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", "Read a page, failed")).firstMatch.exists)
            sleep(1)
            shot("ios-menu-\(theme)-\(size)")
            let trail = app.buttons["2 steps, 1 failed"]
            for _ in 0..<8 where !(trail.exists && trail.isHittable) { app.swipeDown() }
            XCTAssertTrue(trail.exists && trail.isHittable, "2 steps, 1 failed not reachable")
            trail.tap()
            seen("noodle-zone.example")
            seen("Could not read this page. The address was not found.")
            seen("Open in browser")
            seen("Copy link")
            sleep(1)
            shot("ios-menu-open-\(theme)-\(size)")
            if size == "largest" {
                let copyBtn = app.buttons["Copy link"]
                for _ in 0..<8 where !(copyBtn.exists && copyBtn.isHittable) { app.swipeUp() }
                XCTAssertTrue(copyBtn.exists && copyBtn.isHittable, "Copy link not reachable in expanded step")
                sleep(1)
                shot("ios-menu-open-actions-\(theme)-\(size)")
            }

            app.terminate()
            app.launchArguments = ["-UIPreferredContentSizeCategoryName", type]
            app.launchEnvironment["CABOOSE_FRESH"] = "1"
            app.launchEnvironment["CABOOSE_SEED_BROWSER"] = "noanswer"
            app.launchEnvironment["CABOOSE_SEED_THEME"] = theme
            app.launch()
            seen("Read a page, failed")
            seen("noodle-zone.example")
            seen("Could not read this page. The address was not found.")
            seen("Open in browser")
            seen("Copy link")
            sleep(1)
            shot("ios-noanswer-\(theme)-\(size)")
            if size == "largest" {
                app.swipeUp()
                let copyBtn = app.buttons["Copy link"]
                for _ in 0..<4 where !(copyBtn.exists && copyBtn.isHittable) { app.swipeUp() }
                XCTAssertTrue(copyBtn.exists && copyBtn.isHittable, "Copy link not reachable on failure card")
                sleep(1)
                shot("ios-noanswer-buttons-\(theme)-\(size)")
            }
        }
    }

    /// The red Stop on the panel ends the task at once, while the page stays.
    func testStopEndsTheTaskInThePanel() {
        pages()
        app.launchArguments = ["-UIPreferredContentSizeCategoryName", "UICTContentSizeCategoryL"]
        app.launchEnvironment["CABOOSE_FRESH"] = "1"
        app.launchEnvironment["CABOOSE_SEED_BROWSER"] = "signin"
        app.launchEnvironment["CABOOSE_BROWSER_URL"] = "\(server.url)/browser/login"
        app.launch()
        seen("YOUR TURN: SIGN IN")
        tap("Stop Caboose")
        seen("Stopped. Nothing more will be done.")
        XCTAssertFalse(app.buttons["Stop Caboose"].exists)
        seen("Back to the chat")
    }
}
