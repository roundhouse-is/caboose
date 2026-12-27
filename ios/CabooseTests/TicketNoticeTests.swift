import CoreImage.CIFilterBuiltins
import Foundation
import Testing
import UIKit
import UserNotifications
@testable import Caboose

/// **Show ticket** in the time to go, from the stored folder with a picture of a ticket to the notice that iOS has. Invented data and codes.
@MainActor @Suite(.serialized) final class TicketNoticeTests {
    let kept = KeptNotices(), before = Notices.center, defaults = UserDefaults(suiteName: "ticket-\(UUID().uuidString)")!, store: Store, zone = TimeZone.current
    let app: AppModel, router: Router
    private let secret = "INVENTED-CODE-4471"
    private var files: [String] = []

    init() async throws {
        Notices.center = kept; store = try Store.temporary()
        app = AppModel(store: store, defaults: defaults); router = Router(app)
        app.settings.servers = [ModelServer(url: "http://127.0.0.1:1", name: "Example AI")]
        app.position.coords = { _ in nil }
        router.takeWishes()
        await RunBell.plan([], keep: [])
    }
    isolated deinit {
        Notices.center = before
        for f in files { try? FileManager.default.removeItem(at: manifest(f)) }
    }

    private func manifest(_ name: String) -> URL { TravelCodeStore.cacheDir.appending(path: "\(name).json") }
    private func at(_ t: String) -> Date { When.date("2027-02-09T\(t)", zone: zone)! }
    private func train(notCovered: Bool = false) -> Leg {
        var l = Leg(type: Leg.train, number: "ICE 9903", booking: "700100200300", from: TripSpot(name: "Ammerfeld Hbf", address: "Bahnhofsplatz 1, Ammerfeld"), to: TripSpot(name: "Nordhafen Hbf"), end: "2027-02-09T17:52")
        l.notCovered = notCovered
        return l
    }
    /// A picture with one invented code.
    private func picture() throws -> Data {
        let f = CIFilter.qrCodeGenerator(); f.message = Data(secret.utf8); f.correctionLevel = "M"
        let image = try #require(f.outputImage), code = try #require(CIContext().createCGImage(image, from: image.extent)), format = UIGraphicsImageRendererFormat()
        format.scale = 1
        return UIGraphicsImageRenderer(size: CGSize(width: 600, height: 600), format: format).pngData { c in
            UIColor.white.setFill(); c.fill(CGRect(x: 0, y: 0, width: 600, height: 600))
            c.cgContext.interpolationQuality = .none
            c.cgContext.draw(code, in: CGRect(x: 100, y: 100, width: 400, height: 400))
        }
    }
    /// A trip with the picture of a ticket and the train that was read in it.
    private func trip(_ leg: Leg) throws -> (folder: Folder, file: PaperFile) {
        let f = Folder(name: "Trip to Nordhafen", at: at("00:00") - 9 * 86_400), old = at("00:00") - 9 * 86_400
        f.state = .kept; f.kindName = Folder.tripKind; f.said = Folder.none
        store.context.insert(f); store.number(f)
        let file = try FolderFiles.put(store, try picture(), "image/png")
        files.append(file.name)
        var m = FolderPapers.added(.shared, "ticket.png", file, now: old, text: "Ticket")
        m.id = f.numbered(); m.place = .inside; m.read = true; m.readAt = old
        f.mails = [m]
        f.entries = [FolderEntry(id: f.numbered(), kind: .plan, words: "Train to Nordhafen", value: "2027-02-09T13:14", quote: "13:14", mail: m.id, at: old, plan: leg.text)]
        try store.context.save()
        return (f, file)
    }
    private func scan(_ file: PaperFile) async -> Int { await TravelCodeStore.scan(url: FolderFiles.url(store, file), file: file).count }
    /// iOS shows by itself what is due until `t`. Then Caboose looks.
    @discardableResult private func goes(to t: String) async -> [UNNotificationRequest] {
        let rang = kept.ring(until: at(t)).filter { $0.identifier.hasPrefix(AheadBell.front) }
        app.folders.now = { [clock = at(t)] in clock }
        await PlannedNotices.fit()
        await app.leave.work?.value
        return rang
    }
    private func actions(_ r: UNNotificationRequest) -> [UNNotificationAction] { AheadBell.kinds.first { $0.identifier == r.content.categoryIdentifier }?.actions ?? [] }

    @Test func aTrainWithAKeptCodeHasShowTicketWhichOpensItsFullScreen() async throws {
        let (f, file) = try trip(train())
        #expect(await scan(file) == 1)
        await goes(to: "08:00")
        let go = try #require(await goes(to: "12:44").last), buttons = actions(go), paper = f.mails[0].id
        #expect(buttons.map(\.title) == ["On board", "Show ticket"])
        #expect(buttons.last?.options == [.authenticationRequired, .foreground], "the unlock comes first")
        #expect(go.content.title == "Train at 13:14", "a locked iPhone says what and when")
        #expect(AheadBell.kinds.first { $0.identifier == go.content.categoryIdentifier }?.hiddenPreviewsBodyPlaceholder == "Unlock to see where")
        let hidden = !"\(go.content.title) \(go.content.body) \(go.content.userInfo)".contains(secret)
        #expect(hidden, "nothing of the code")

        // Each tap opens it, also with the page open, and the notice stays for the ride.
        for _ in 0..<2 {
            await Router.did(AheadBell.ticket, booking: AheadBell.Info(go.content.userInfo))
            #expect(router.path.last == .folder(f.id) && router.spot == FolderSpot(folder: f.id, about: "ticket:\(paper):0:0"))
            router.spot = nil
        }
        #expect(kept.posted.last.map { actions($0).map(\.title) } == ["On board", "Show ticket"])
    }

    @Test func aCodeThatIsNotKeptIsNotReadForTheNotice() async throws {
        let (_, file) = try trip(train())
        await goes(to: "08:00")
        let go = try #require(await goes(to: "12:44").last)
        #expect(actions(go).map(\.title) == ["On board", "Directions"])
        #expect(!FileManager.default.fileExists(atPath: manifest(file.name).path), "no file was scanned")
        // It is read while the notice stands, which then says so.
        #expect(await scan(file) == 1)
        await goes(to: "12:46")
        #expect(kept.posted.last.map { actions($0).map(\.title) } == ["On board", "Show ticket"])
        try FileManager.default.removeItem(at: FolderFiles.url(store, file))
        await goes(to: "12:48")
        #expect(kept.posted.last.map { actions($0).map(\.title) } == ["On board", "Directions"], "the file is gone")
    }

    /// The page can be the first to read the code, while the notice stands.
    @Test func aCodeThatThePageReadsFirstBringsShowTicket() async throws {
        let (f, _) = try trip(train())
        await goes(to: "08:00")
        #expect(await goes(to: "12:44").last.map { actions($0).map(\.title) } == ["On board", "Directions"])
        var shown = 0
        await TicketKept.read(f.mails, store) { shown = $0.values.joined().count }
        #expect(shown == 1)
        #expect(kept.posted.last.map { actions($0).map(\.title) } == ["On board", "Show ticket"])
        let before = kept.posted.count
        await TicketKept.read(f.mails, store) { _ in }
        #expect(kept.posted.count == before, "a code that was kept changes nothing")
    }

    /// The full screen may show another ticket by then, after a swipe. A new identity opens it anew at the ticket of the notice.
    @Test func eachTapOnTheNoticeOpensTheFullScreenAnew() {
        #expect(FolderPage.OpenPass(ticket: "1:0:0").id != FolderPage.OpenPass(ticket: "1:0:0").id)
    }

    /// A train without a ticket is nothing to leave for. When the person says that the ticket stands, its notice comes.
    @Test func aTicketThatAMailCancelsHasNoTimeToGo() async throws {
        let (f, file) = try trip(train()), paper = f.mails[0]
        #expect(await scan(file) == 1)
        var m = FolderMail(id: f.numbered(), box: 1, uid: 3, sender: "tickets@nordbahn.example", subject: "Cancelled", at: paper.at.addingTimeInterval(1), text: "Your ticket is cancelled.")
        m.fits = .yes; m.place = .inside; m.read = true; m.readAt = m.at; m.termsAt = m.at; m.hintAt = m.at
        func term(_ from: Int, _ topic: String, _ words: String, _ effect: String = TermFact.base) -> FolderEntry {
            var e = FolderEntry(id: f.numbered(), kind: .term, label: topic, words: topic, value: words, quote: words, mail: from, at: m.at.addingTimeInterval(1))
            e.plan = TermFact(agreementKind: "train", agreementId: "700100200300", parties: "Nordbahn", topic: topic, effect: effect, scope: TermFact.agreement, leg: "", item: "", label: topic, summary: words, detail: [:], quote: words, termsLink: "").text
            return e
        }
        f.mails.append(m)
        f.entries += [term(paper.id, "plan_tier", "Saver"), term(m.id, "agreement", "Your ticket is cancelled.", TermFact.cancels)]
        try store.context.save()
        await goes(to: "08:00")
        let rang = await goes(to: "12:45") + kept.posted
        #expect(!rang.contains { actions($0).contains { $0.title == "On board" } }, "it is time to go to a cancelled train")
        f.told.cancels = [CancelTold(mail: m.id, ticket: paper.id, order: "train:700100200300", not: true)]
        try store.context.save()
        await goes(to: "12:46")
        #expect(kept.posted.last.map { actions($0).map(\.title) } == ["On board", "Show ticket"])
    }

    @Test func aTrainThatTheTicketDoesNotCoverKeepsDirections() async throws {
        let (_, file) = try trip(train(notCovered: true))
        #expect(await scan(file) == 1)
        await goes(to: "08:00")
        #expect(await goes(to: "12:44").last.map { actions($0).map(\.title) } == ["On board", "Directions"])
    }
}
