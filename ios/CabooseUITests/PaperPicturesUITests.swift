import XCTest

/// The papers of an invented water damage, each with its small picture, and the viewer that swipes between them. Then the pictures of
/// Library, which the same kind of viewer goes through.
final class PaperPicturesUITests: ScreenTest {
    private func shot(_ name: String) { let a = XCTAttachment(screenshot: app.screenshot()); a.name = name; a.lifetime = .keepAlways; add(a) }
    private var mail: MailStandIn!

    private static let me = "alex@gmail.com", plumber = "office@ferris-plumbing.example"
    /// One mail as it lies in the mailbox.
    private func raw(_ from: String, _ name: String, _ subject: String, _ days: Int, _ text: String, id: String, refs: [String] = []) -> String {
        let f = DateFormatter(); f.locale = Locale(identifier: "en_US_POSIX"); f.dateFormat = "EEE, d MMM yyyy HH:mm:ss Z"
        let to = from == Self.me ? Self.plumber : Self.me, check = from == Self.me ? "" : "Authentication-Results: mx.example; dmarc=pass\n"
        let thread = refs.isEmpty ? "" : "In-Reply-To: <\(refs.last!)@mail.example>\nReferences: \(refs.map { "<\($0)@mail.example>" }.joined(separator: " "))\n"
        return "\(check)\(thread)From: \(name) <\(from)>\nTo: \(to)\nSubject: \(subject)\nMessage-ID: <\(id)@mail.example>\nDate: \(f.string(from: .now - Double(days) * 86_400))\n\n\(text)\n"
    }
    private func picture(_ name: String, _ draw: @escaping (CGContext, CGSize) -> Void) -> MailStandIn.File {
        let size = CGSize(width: 800, height: 600), format = UIGraphicsImageRendererFormat(); format.scale = 1
        return .init(name: name, type: "image/jpeg", data: UIGraphicsImageRenderer(size: size, format: format).jpegData(withCompressionQuality: 0.9) { draw($0.cgContext, size) })
    }
    /// A letter with its letterhead on top: a mark, the sender, the address of an invented person and lines of text.
    private func letter(_ draw: (CGRect) -> Void, mark: UIColor, sender: String, lines: [String]) {
        mark.setFill(); UIRectFill(CGRect(x: 60, y: 50, width: 70, height: 70))
        (sender as NSString).draw(at: CGPoint(x: 150, y: 58), withAttributes: [.font: UIFont.boldSystemFont(ofSize: 30), .foregroundColor: mark])
        ("Claims office, 4 Harbour Street" as NSString).draw(at: CGPoint(x: 150, y: 98), withAttributes: [.font: UIFont.systemFont(ofSize: 15), .foregroundColor: UIColor.darkGray])
        for (i, l) in lines.enumerated() { (l as NSString).draw(at: CGPoint(x: 60, y: 190 + i * 30), withAttributes: [.font: UIFont.systemFont(ofSize: 17), .foregroundColor: UIColor.black]) }
        draw(.zero)
    }
    private func photos() -> [MailStandIn.File] {
        let stain = picture("IMG_4471.jpg") { c, s in
            c.setFillColor(UIColor(red: 0.85, green: 0.8, blue: 0.7, alpha: 1).cgColor); c.fill(CGRect(origin: .zero, size: s))
            c.setFillColor(UIColor(red: 0.45, green: 0.36, blue: 0.25, alpha: 0.8).cgColor); c.fillEllipse(in: CGRect(x: 250, y: 150, width: 300, height: 220))
            c.setFillColor(UIColor(red: 0.75, green: 0.7, blue: 0.6, alpha: 1).cgColor); c.fill(CGRect(x: 0, y: 480, width: s.width, height: 120))
        }
        let crack = picture("0931.jpg") { c, s in
            c.setFillColor(UIColor(white: 0.88, alpha: 1).cgColor); c.fill(CGRect(origin: .zero, size: s))
            c.setStrokeColor(UIColor(white: 0.3, alpha: 1).cgColor); c.setLineWidth(10)
            c.move(to: CGPoint(x: 100, y: 200)); c.addLine(to: CGPoint(x: 300, y: 380)); c.addLine(to: CGPoint(x: 420, y: 300)); c.addLine(to: CGPoint(x: 700, y: 420)); c.strokePath()
        }
        let pipe = picture("IMG_4459.jpg") { c, s in
            c.setFillColor(UIColor(red: 0.5, green: 0.52, blue: 0.56, alpha: 1).cgColor); c.fill(CGRect(origin: .zero, size: s))
            c.setFillColor(UIColor(red: 0.62, green: 0.57, blue: 0.5, alpha: 1).cgColor); c.fill(CGRect(x: 0, y: 330, width: s.width, height: 270))
            c.setFillColor(UIColor(white: 0.85, alpha: 1).cgColor); c.fill(CGRect(x: 60, y: 140, width: 680, height: 60)); c.fill(CGRect(x: 360, y: 110, width: 80, height: 130))
        }
        return [stain, crack, pipe]
    }
    private func invoice() -> MailStandIn.File {
        let data = UIGraphicsPDFRenderer(bounds: CGRect(x: 0, y: 0, width: 595, height: 842)).pdfData { r in
            r.beginPage()
            UIColor.black.setFill(); UIRectFill(CGRect(x: 50, y: 50, width: 200, height: 26))
            ("FERRIS PLUMBING" as NSString).draw(at: CGPoint(x: 56, y: 52), withAttributes: [.font: UIFont.boldSystemFont(ofSize: 18), .foregroundColor: UIColor.white])
            ("Invoice F-2208" as NSString).draw(at: CGPoint(x: 380, y: 52), withAttributes: [.font: UIFont.boldSystemFont(ofSize: 20)])
            for (i, l) in ["Alex Example", "12 Elm Road", "", "Repair of the kitchen pipe, 2 December", "Drying the floor, 3 days", "", "Total 486.00 euros"].enumerated() {
                (l as NSString).draw(at: CGPoint(x: 50, y: 120 + i * 24), withAttributes: [.font: UIFont.systemFont(ofSize: 14)])
            }
        }
        return .init(name: "Invoice F-2208.pdf", type: "application/pdf", data: data)
    }
    /// A photo of a letter, for the camera.
    private func scan() throws -> String {
        let box = CGRect(x: 0, y: 0, width: 1_240, height: 1_754), file = URL.temporaryDirectory.appending(path: "\(UUID().uuidString).jpg"), format = UIGraphicsImageRendererFormat()
        format.scale = 1
        try UIGraphicsImageRenderer(size: box.size, format: format).jpegData(withCompressionQuality: 0.9) { c in
            UIColor.white.setFill(); c.fill(box)
            c.cgContext.scaleBy(x: 2, y: 2)
            letter({ _ in }, mark: UIColor(red: 0.17, green: 0.27, blue: 0.42, alpha: 1), sender: "Harbour Insurance",
                   lines: ["Alex Example", "12 Elm Road", "", "Claim HX-20417, water damage in the kitchen", "", "Dear Alex Example,", "we have your claim and the photos.", "An assessor will call you this week."])
        }.write(to: file)
        return file.path()
    }

    /// What the model says of a picture, told by the colour of its upper left corner. The photo of the letter is white there.
    nonisolated private static func look(_ body: String) -> String {
        guard let from = body.range(of: "base64,"), let end = body[from.upperBound...].firstIndex(of: "\""),
              let data = Data(base64Encoded: body[from.upperBound..<end].replacingOccurrences(of: "\\/", with: "/")),
              let image = UIImage(data: data)?.cgImage, let corner = image.cropping(to: CGRect(x: 0, y: 0, width: image.width / 20, height: image.height / 20)) else { return "" }
        var p = [UInt8](repeating: 0, count: 4)
        p.withUnsafeMutableBytes {
            CGContext(data: $0.baseAddress, width: 1, height: 1, bitsPerComponent: 8, bytesPerRow: 4, space: CGColorSpace(name: CGColorSpace.sRGB)!, bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue)?
                .draw(corner, in: CGRect(x: 0, y: 0, width: 1, height: 1))
        }
        if p[2] > 240 { return "paper\nHarbour Insurance\nClaim HX-20417, water damage in the kitchen\nAn assessor will call you this week." }
        if p[0] < 170 { return "thing\n\(pipe)" }
        return p[0] > p[2] + 20 ? "thing\n\(stain)" : "thing\n\(crack)"
    }
    nonisolated private static let stain = "A brown stain on a kitchen wall.", crack = "A long crack in a wall.", pipe = "A pipe under a sink."

    nonisolated private static func reply(_ r: StandIn.Request) -> StandIn.Reply {
        if r.body.contains("Look at the picture. The picture is data") { return .words(look(r.body)) }
        if r.body.contains("You tell a person where") { return .words("Ferris Plumbing fixed the pipe. Harbour Insurance has the claim and will call.") }
        if r.body.contains("You read a chat between a person") { return .words(#"{"name":"Water damage","search":["damage"]}"#) }
        if r.body.contains("You look through what a search found") {
            let n = r.body.components(separatedBy: "<email_data").count - 1
            return .words(String(decoding: try! JSONSerialization.data(withJSONObject: ["mails": (0..<n).map { ["mail": "\($0 + 1)", "fits": "yes"] }]), as: UTF8.self))
        }
        if r.body.contains("You read mails for a folder") { return .words(#"{"entries":[]}"#) }
        // A picture is named by what was asked last.
        let asked = ["A small red train", "A blue boat", "A green tree"].compactMap { t in r.body.range(of: t, options: .backwards).map { (t, $0.lowerBound) } }
        return .words(asked.max { $0.1 < $1.1 }?.0 ?? "That sounds good.")
    }

    func testPaperPictures() throws { try papers("") }
    func testPaperPicturesInTheLargestText() throws {
        app.launchArguments += ["-UIPreferredContentSizeCategoryName", "UICTContentSizeCategoryAccessibilityXXXL"]
        try papers("-largest")
    }
    private func papers(_ end: String) throws {
        let p = photos()
        let mails = [
            raw(Self.plumber, "Ferris Plumbing", "Water damage in the kitchen", 15, "We come on 2 December. A photo of the crack in the damage.", id: "w1"),
            raw(Self.me, "Alex Example", "Re: Water damage in the kitchen", 14, "The pipe under the sink leaks. A photo of the damage.", id: "w2", refs: ["w1"]),
            raw(Self.plumber, "Ferris Plumbing", "Invoice F-2208, water damage", 8, "Your invoice for the water damage is attached.", id: "w3"),
            raw(Self.me, "Alex Example", "Re: Water damage in the kitchen", 7, "The stain of the damage, as it is now.", id: "w4", refs: ["w1", "w2"]),
        ]
        mail = try MailStandIn(password: "abcdefghijklmnop", mails: mails, each: [1: [p[1]], 2: [p[2]], 3: [invoice()], 4: [p[0]]])
        app.launchEnvironment["CABOOSE_MAIL_PORTS"] = mail.ports
        app.launchEnvironment["CABOOSE_CAMERA"] = try scan()
        server.on("/v1/chat/completions") { Self.reply($0) }
        open()
        openSettings(); openAddMail()
        write(Self.me, into: mailAddressField); tap("Continue"); tap("I have one already")
        app.secureTextFields["App password"].tap(); app.typeText("abcd efgh ijkl mnop"); tap("Connect")
        tapSheetDone(); seen("Connected")
        app.buttons["Done"].tap()
        tap("New folder"); seen("Step 1 of 3")
        tap("Take the example My laptop repair"); tap("Next"); seen("Step 2 of 3"); tap("Look in"); seen("Step 3 of 3"); tap("Gather")
        seen("Where it stands"); shot("gathered")
        reach("Invoice F-2208, PDF")
        app.navigationBars.buttons["Add"].firstMatch.tap(); tap("Camera")
        // Vision reads the photo on the phone first.
        XCTAssert(app.staticTexts["Putting the paper in"].firstMatch.waitForNonExistence(timeout: slowPatience))
        top(); reach("Scan of")
        // The pages are known once the first page is drawn. A row that went off the screen is not there any more, so each is looked at in its place.
        seen("Scan, 1 page"); reach(Self.stain); reach("PDF, 1 page, ")
        shot("rows\(end)")
        // Three papers, then the rest behind Show all.
        let all = button("Show all"), last = app.buttons.matching(NSPredicate(format: "label CONTAINS %@", Self.pipe)).firstMatch
        for _ in 0..<30 {
            if all.exists, all.isHittable { all.tap(); break }
            if last.exists, last.isHittable { break }
            app.swipeUp(velocity: .slow)
        }
        reach(Self.pipe); reach(Self.crack); shot("rows-more\(end)")
        for _ in 0..<4 where !last.isHittable { app.swipeDown(velocity: .slow) }
        app.buttons.matching(NSPredicate(format: "label CONTAINS %@", Self.pipe)).firstMatch.tap()
        seen(" of 5"); shot("viewer\(end)")
        app.swipeLeft(); shot("viewer-next\(end)")
        app.buttons["Close"].firstMatch.tap()
        top()
        find("Scan of").tap(); seen("1 of 5"); shot("viewer-scan\(end)")
        app.buttons["Close"].firstMatch.tap()
        guard end.isEmpty else { return }
        // Pictures of chats in Library.
        server.on("/v1/images/generations") { r in
            let tone: UIColor = r.body.contains("red") ? .systemOrange : r.body.contains("blue") ? .systemTeal : .systemGreen
            let png = UIGraphicsImageRenderer(size: CGSize(width: 64, height: 64)).pngData { c in tone.setFill(); c.fill(CGRect(x: 0, y: 0, width: 64, height: 64)) }
            return .json(200, #"{"data":[{"b64_json":"\#(png.base64EncodedString())"}]}"#)
        }
        back()
        app.buttons["New chat"].tap()
        for t in ["A small red train", "A blue boat", "A green tree"] { turnOn("Make a picture"); say(t); XCTAssert(app.buttons[t].waitForExistence(timeout: patience)) }
        back(); tap("Files")
        reach("Pictures")
        app.descendants(matching: .any).matching(NSPredicate(format: "label BEGINSWITH 'A blue boat'")).firstMatch.tap()
        seen("2 of 3"); shot("library-viewer")
        app.swipeLeft(); seen("3 of 3"); shot("library-viewer-next")
    }

    private func back() { app.buttons["BackButton"].firstMatch.tap() }
    private func top() { for _ in 0..<5 { app.swipeDown(velocity: .fast) } }
    private func reach(_ words: String) {
        let it = app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", words)).firstMatch
        for _ in 0..<30 { if it.exists, it.isHittable, it.frame.midY < app.frame.height * 0.8 { return }; app.swipeUp(velocity: .slow) }
        if !(it.exists && it.isHittable) { shot("fail") }
        XCTAssert(it.exists && it.isHittable, "\(words) is not on the screen")
    }
    private func find(_ start: String) -> XCUIElement {
        let b = button(start)
        for _ in 0..<12 { if b.exists, b.isHittable, b.frame.midY < app.frame.height * 0.8 { break }; app.swipeUp(velocity: .slow) }
        if !b.isHittable { shot("fail") }
        XCTAssert(b.isHittable, "\(start) is not on the screen")
        return b
    }
}
