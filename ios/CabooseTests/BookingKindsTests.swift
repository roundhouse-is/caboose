import Foundation
import Testing
@testable import Caboose

/// Every kind of booking and every awkward case in booking-kinds.json, which the Android app reads too.
struct BookingKindsTests {
    @Test func everyKindOfBooking() throws {
        let cases = try #require(try vectors("booking-kinds")["cases"]?.items)
        #expect(cases.count == 36)
        for c in cases { try check(c) }
    }

    private func check(_ c: JSON) throws {
        let id = c["id"]?.text ?? "", zone = try #require(TimeZone(identifier: c["zone"]?.text ?? "")), now = try #require(When.date(c["now"]?.text ?? "", zone: zone)), today = try #require(Day(c["today"]?.text ?? ""))
        let state = FolderState([], (c["entries"]?.items ?? []).map(vectorEntry), zone: zone), terms = AgreementTerms.of(state.given, mails: [], zone: zone)
        let got = c["visit"] != nil ? Ahead.of(state, zone).first?.card : FolderTrip.of(state, zone, least: 1).flatMap { c["lost"] != nil ? MomentCard.cancelled($0, terms, now: now).first : MomentCard.of($0, terms, now: now, today: today) { _, _ in false } }
        guard let want = c["expect"]?["card"]?.fields else { #expect(got == nil, "\(id): a card for \(got?.title ?? "")"); return }
        guard let card = got else { Issue.record("\(id): no card"); return }
        func at(_ d: Date?) -> String { d.map { Moment($0, zone).iso } ?? "" }
        for f in want {
            if let w = f.value.flag {
                let g = switch f.key { case "closable": card.closable(now, today); case "short": card.short; default: card.cancelled }
                #expect(g == w, "\(id): \(f.key)"); continue
            }
            if let w = f.value.items {
                let g = switch f.key { case "bring": card.bring; case "people": card.people; default: card.agreed }
                #expect(g == w.compactMap(\.text), "\(id): \(f.key)"); continue
            }
            let g: String = switch f.key {
            case "title": card.title
            case "day": card.day.iso
            case "clock": card.clock
            case "before": card.before
            case "closing": card.closing
            case "booking": card.booking
            case "phone": card.phone
            case "address": card.address
            case "directions": card.directions
            case "deposit": card.deposit
            case "fuel": card.fuel
            case "elsewhere": card.elsewhere
            case "after": card.after
            case "change": card.change
            case "others": card.others
            case "question": card.question
            case "phoneClock": Ahead.onPhone(card, zone)
            case "comes": at(card.comes(zone))
            case "past": at(card.past)
            case "due": at(Leave.due(card, zone))
            default: "\(f.key) is not known"
            }
            #expect(g == f.value.text, "\(id): \(f.key)")
        }
        // The card under an answer says it too, and not that the booking was moved.
        if c["lost"] != nil {
            let b = BookingNow.of(card.entryId, [card.day.iso, card.time ?? ""].filter { !$0.isEmpty }.joined(separator: "T"), state, terms, now)
            #expect(b?.card.cancelled == true && b?.moved == false, "\(id): the chat has \(b?.card.title ?? "nothing")")
        }
    }
}
