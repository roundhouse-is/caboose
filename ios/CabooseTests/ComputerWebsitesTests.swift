import Foundation
import Testing
@testable import Caboose

private final class Here {}

/// Held by `computer/websites.json`, which the Android app reads too.
@MainActor struct ComputerWebsitesTests {
    private let utc = TimeZone(identifier: "UTC")!
    private func all() throws -> JSON {
        let at = try #require(Bundle(for: Here.self).url(forResource: "websites", withExtension: "json", subdirectory: "computer"))
        return try #require(JSON.parse(String(contentsOf: at, encoding: .utf8)))
    }
    private func of(_ key: String) throws -> [JSON] { let l = try #require(all()[key]?.items); #expect(!l.isEmpty); return l }
    private func now() throws -> Int { try #require(all()["now"]?.count) }
    private func words(_ j: JSON?) -> [String] { (j?.items ?? []).compactMap(\.text) }
    private func sites(_ c: JSON) throws -> [ComputerSignIn]? { try c["sites"].map { try JSONDecoder().decode([ComputerSignIn].self, from: Data($0.encoded.utf8)) } }
    private func name(_ c: JSON) -> Comment { Comment(rawValue: c["name"]?.text ?? "") }

    @Test func theDaysTheRowAndTheList() throws {
        let now = try now()
        for c in try of("days") { #expect(try ComputerWebsites.day(#require(c.items?[0].count), now: now, zone: utc) == c.items?[1].text) }
        for c in try of("rows") { #expect(try ComputerWebsites.row(#require(try sites(c))) == c["shown"]?.text) }
        for c in try of("lists") { #expect(try ComputerWebsites.lines(#require(try sites(c)), now: now, zone: utc).map { [$0.host, $0.signedIn, $0.asks] } == (c["shown"]?.items ?? []).map(words), name(c)) }
    }

    @Test func aPageBelongsToTheWebsiteThatWasSignedInTo() throws {
        let sites = ["library.example", "192.168.1.20:8123"].map { ComputerSignIn(host: $0, signedIn: 1) }
        for c in try of("at") { #expect(ComputerWebsites.at(c["address"]?.text ?? "", sites)?.host == c["site"]?.text, Comment(rawValue: c["address"]?.text ?? "")) }
    }

    @Test func theClosestSignInCounts() {
        let sites = [ComputerSignIn(host: "pages.example", signedIn: 1), ComputerSignIn(host: "login.pages.example", signedIn: 2)]
        #expect(ComputerWebsites.at("https://login.pages.example/", sites)?.signedIn == 2)
        #expect(ComputerWebsites.at("https://stranger.pages.example/", sites)?.signedIn == 1)
    }

    @Test func aNeighbourIsNotSaidToBeTheSame() {
        #expect(JobWords.secret(code: false, website: "stranger.pages.example", field: "Password", at: "Studio", since: "on Monday", above: "pages.example").contains("You signed in to pages.example on Monday."))
        #expect(JobWords.secret(code: false, website: "library.example", field: "Password", at: "Studio", since: "on Monday").contains("You signed in there on Monday."))
        #expect(ComputerWebsites.isAt("https://www.library.example/", "library.example") && !ComputerWebsites.isAt("https://library.example/", "stranger.pages.example"))
    }

    @Test func afterThePasswordTheModelHearsThatItIsFilledIn() throws { #expect(try all()["filled"]?.text == ComputerWebsites.filled) }

    @Test func aNameStaysWholeUnlessItIsLongerThanALine() {
        #expect(ComputerWebsites.whole("fernwood-bank.example").replacingOccurrences(of: "\u{2060}", with: "") == "fernwood-bank.example")
        #expect(!ComputerWebsites.whole("fernwood-bank.example").contains("\u{200B}"))
    }

    /// Each letter is one wide here.
    @Test func aNameBreaksAfterADotOrGetsSmaller() {
        func fit(_ text: String, _ room: CGFloat) -> ComputerWebsites.Fit { ComputerWebsites.fitted(text, room: room) { CGFloat($0.count) } }
        let ask = "Type the password for library.example"
        #expect(fit(ask, 15) == .init(text: ask, scale: 1) && fit(ask, 0) == .init(text: ask, scale: 1))
        let near = fit(ask, 14)
        #expect(near.text == ask && (13...14).contains(15 * near.scale), "a little too wide")
        #expect(fit(ask, 11) == .init(text: "Type the password for library.\u{200B}example", scale: 1), "much too wide")
        let small = fit("fernwood-bank.example", 12)
        #expect(small.text == "fernwood-\u{2060}bank.\u{200B}example" && (11...12).contains(14 * small.scale))
        #expect(fit("averyveryverylongname.example", 8).scale == ComputerWebsites.least, "a part that is far too long")
        #expect(fit("Extraordinarily.", 8).scale == 1, "the end of a sentence is no name")
    }

    @Test func thePasswordCardSaysWhyItComes() throws {
        let now = try now()
        for c in try of("secrets") {
            let since = c["since"]?.count.map { ComputerWebsites.day($0, now: now, zone: utc) }
            #expect(JobWords.secret(code: c["code"]?.flag == true, website: "library.example", field: "Password", at: "Studio", since: since).components(separatedBy: "\n") == words(c["says"]), name(c))
        }
    }

    @Test func theCardWithTryAgain() throws {
        let now = try now()
        for c in try of("cards") {
            let note = try #require(SignInNote.of(c["note"]?.encoded ?? "")); #expect(SignInNote.of(note.encode()) == note)
            let face = try ComputerWebsites.face(note, sites(c), connected: c["connected"]?.flag == true, now: now, zone: utc)
            #expect(face == .init(title: c["title"]?.text ?? "", lines: words(c["lines"]), again: c["again"]?.flag == true, ready: c["ready"]?.flag == true), name(c))
        }
        #expect(SignInNote.of("{}") == nil)
    }

    @Test func whatTheModelHears() throws {
        let now = try now()
        for c in try of("tells") { #expect(try ComputerWebsites.told(#require(.init(rawValue: c["may"]?.text ?? "")), signedIn: 1_798_538_400, at: "Studio", now: now, zone: utc) == c["says"]?.text, name(c)) }
    }

    /// The times are seconds, brought into the limits of every other time, and a name is one line.
    @Test func whatTheComputerSaysIsReadInItsLimits() throws {
        let read = ContractReading.read(ComputerSignIns.self, #"{"sites":[{"host":"library.example\u202e\n","signedIn":999999999999999,"asksAgain":-5}]}"#)
        #expect(read == ComputerSignIns(sites: [ComputerSignIn(host: "library.example", signedIn: 253_402_300_799, asksAgain: 0)])); #expect(ComputerCan.uses.contains("signIns"))
    }
}
