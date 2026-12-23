import Foundation
import Testing
@testable import Caboose

/// A sentence that is not in its paper waits as a check and sets no trip time or step day.
@MainActor struct PaperTruthTests {
    let zone = TimeZone(identifier: "Europe/Berlin")!
    let table = "Harrowmere Hbf 17.12. ab 23:17 14 ICE 592\nBerlin Hbf 18.12. an 00:31 5"
    func date(_ s: String) -> Date { When.date(s) ?? .distantPast }

    func paper(_ text: String? = nil, _ data: String? = nil) -> FolderMail {
        var p = FolderMail()
        p.id = 1; p.subject = "Rail reservation.pdf"; p.at = date("2026-12-01T12:00:00+01:00"); p.text = text ?? table
        p.place = .inside; p.read = true; p.readAt = Date(milliseconds: 1); p.paper = .shared; p.byPerson = true; p.filed = Date(milliseconds: 1); p.data = data
        return p
    }

    func parsed(_ m: FolderMail, start: String, quote: String) -> FolderEntry? {
        let fields: [JSON.Field] = [.init("mail", .string("1")), .init("kind", .string("plan")), .init("type", .string("train")), .init("start", .string(start)),
            .init("from", .string("Harrowmere Hbf")), .init("to", .string("Berlin Hbf")), .init("number", .string("ICE 592")), .init("quote", .string(quote)), .init("words", .string("Train"))]
        let raw = JSON.obj(("entries", .array([.object(fields)]))).encoded
        return FolderRead.parsed(raw, [.init(mail: m, text: m.text)], zone: zone)?.first
    }

    @Test func aQuoteThatIsNotInItsPaperNeverBecomesAFact() throws {
        let html = #"<script type="application/ld+json">{"@context":"http://schema.org","@type":"TrainReservation","reservationStatus":"Confirmed","reservationFor":{"@type":"TrainTrip","trainNumber":"ICE 592","departureStation":{"name":"Harrowmere Hbf"},"arrivalStation":{"name":"Berlin Hbf"},"departureTime":"2026-12-17T23:17:00+01:00","arrivalTime":"2026-12-18T00:31:00+01:00"}}</script>"#
        let data = MailData.of(html), m = paper(nil, data)
        #expect(!data.isEmpty)
        let wrong = try #require(parsed(m, start: "2026-12-18T00:31", quote: "Harrowmere Hbf an 00:31"))
        #expect(wrong.doubt == .compare)
        let doubtful = try #require(FolderTrip.of(FolderState([m], [wrong], zone: zone), zone, least: 1), "shown as doubtful in the folder, never vanished")
        #expect(doubtful.stops.first?.entry.sure == false)
        let joined = Bookings.join(m, [wrong])
        #expect(joined.count == 1)
        let e = joined[0]
        #expect(e.sure)
        if !e.quote.isEmpty { #expect(FolderCheck.find(m.text, e.quote) != nil, "a sure entry with a quote must have that quote in its paper") }
        var withId = e; withId.id = 1
        #expect(FolderState([m], [withId], zone: zone).plans.allSatisfy { $0.value != "2026-12-18T00:31" }, "the wrong time is not on the trip")
    }

    @Test func aStepWhoseDayDoesNotAgreeWithItsSentenceSetsNoDate() throws {
        let m = paper("Please send the receipt by 20 December.")
        let raw = #"{"entries":[{"mail":"1","kind":"todo","who":"owner","words":"Send the receipt","last_day":"2026-12-19","quote":"Please send the receipt by 20 December."}]}"#
        var step = try #require(FolderRead.parsed(raw, [.init(mail: m, text: m.text)], zone: zone)?.first)
        #expect(step.doubt == .compare)
        step.id = 1
        let state = FolderState([m], [step], zone: zone)
        #expect(state.openSteps.isEmpty && state.next == nil, "not the next step until checked")
        var confirmed = step; confirmed.due = "2026-12-20"; confirmed.confirmed = true
        #expect(FolderState([m], [confirmed], zone: zone).openSteps.count == 1, "confirmed by the person")
    }
}
