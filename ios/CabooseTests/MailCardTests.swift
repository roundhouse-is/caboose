import Foundation
import Testing
@testable import Caboose

struct MailCardTests {
    private func e(_ kind: FolderEntry.Kind, _ value: String, _ quote: String, label: String = "", plan: String = "") -> FolderEntry {
        var x = FolderEntry(kind: kind, label: label, value: value, quote: quote, mail: 1, at: .now); x.plan = plan.isEmpty ? nil : plan; return x
    }
    private var car: Leg { Leg(type: Leg.car, name: "Rentacar Example", booking: "4400112233", from: TripSpot(name: "Example Airport Station", address: "Flughafenallee 1, 12345 Exampletown", phone: "+49 30 5550100"), end: "2027-01-03T09:00", data: true) }
    private var carEntries: [FolderEntry] { [e(.plan, "2026-12-27T10:00", "Pick-up: Sun 27 Dec 2026, 11:00", plan: car.text), e(.money, "312.40 EUR", "Total price: 312.40 EUR, paid", label: "Price")] }

    @Test func aCarRentalHasItsRowsInOrder() {
        let c = MailCard.of(carEntries)
        #expect(c.rows.map(\.label) == ["Booking", "Pick-up", "Return", "Where", "Price"])
        #expect(c.rows.map(\.value) == ["4400112233", "Sun 27 Dec 2026, 10:00", "Sun 3 Jan 2027, 09:00", "Flughafenallee 1, 12345 Exampletown", "312.40 EUR, paid"])
        #expect(c.copyLabel == "Copy booking number" && c.copy == "4400112233")
        #expect(c.map == "Flughafenallee 1, 12345 Exampletown" && c.call == "+49 30 5550100")
    }

    @Test func theTimeThatDiffersGetsItsNoteOnTheRow() {
        let rows = MailCard.of(carEntries).rows
        #expect(rows.first { $0.label == "Pick-up" }?.note == "The text of the mail says 11:00. The booking details sent with it say 10:00, which Caboose uses.")
        #expect(rows.first { $0.label == "Return" }?.note == "")
    }

    @Test func aHotelAddsTheCancellationDay() {
        let stay = Leg(type: Leg.stay, name: "Hotel Example", booking: "HX-5521-88", from: TripSpot(name: "Hotel Example", address: "Beispielweg 5, 54321 Sampletown"), end: "2027-01-10T11:00", data: true)
        let c = MailCard.of([e(.plan, "2027-01-08T15:00", "Check-in: Fri 8 Jan 2027, from 15:00", plan: stay.text), e(.deadline, "2027-01-06T18:00", "Free cancellation until 6 January 2027, 18:00", label: "Free cancellation")])
        #expect(c.rows.map(\.label) == ["Booking", "Check-in", "Check-out", "Where", "Free cancellation until"])
        #expect(c.rows.last?.value == "Wed 6 Jan 2027, 18:00")
    }

    @Test func otherFoldersShowTheirEntries() {
        let c = MailCard.of([e(.money, "89.00 EUR", "Amount due 89.00 EUR", label: "Amount"), e(.deadline, "2027-01-11", "Pay by 11 January 2027", label: "Pay by"), e(.number, "RE-2201", "Reference RE-2201", label: "Reference")])
        #expect(c.rows.map(\.label) == ["Amount", "Pay by", "Reference"])
        #expect(c.rows.map(\.value) == ["89.00 EUR", "Mon 11 Jan 2027", "RE-2201"])
        #expect(c.copyLabel == "Copy reference")
    }

    @Test func nothingTakenMeansNoCard() {
        #expect(MailCard.of([]).isEmpty)
        var gone = e(.money, "9.00 EUR", "x"); gone.fix = .gone
        #expect(MailCard.of([gone]).isEmpty)
    }

    @Test func atMostSixRows() { #expect(MailCard.of((1...9).map { e(.number, "A\($0)", "q", label: "N\($0)") }).rows.count == 6) }
}
