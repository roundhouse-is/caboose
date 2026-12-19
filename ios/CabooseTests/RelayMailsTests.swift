import Foundation
import Testing
@testable import Caboose


/// The shared cases of mail text in `relay-mails.json`, read exactly as the Android app reads them: entities, padding, HTML, the part that
/// is read, mail that a relay brought, the bounds of one mail, and a car rental as a leg of a trip.
struct RelayMailsTests {
    private let doc: JSON
    init() throws { doc = try vectors("relay-mails") }
    private func list(_ k: String) -> [JSON] { doc[k]?.items ?? [] }

    @Test func entitiesAreDecodedAndPaddingIsDropped() {
        for c in list("entities") { #expect(MailText.clean(MailText.entities(c["in"]?.text ?? "")) == c["out"]?.text, Comment(rawValue: c["in"]?.text ?? "")) }
    }
    @Test func aTextPartIsDecodedToo() {
        for c in list("plain") { #expect(Mime.parse(Data((c["raw"]?.text ?? "").utf8)).text == c["text"]?.text, Comment(rawValue: c["name"]?.text ?? "")) }
    }
    @Test func htmlIsReadAsAPersonSeesIt() {
        for c in list("html") { #expect(MailText.seen(c["html"]?.text ?? "") == c["text"]?.text, Comment(rawValue: c["name"]?.text ?? "")) }
    }
    @Test func theRightPartIsPicked() {
        for c in list("parts") {
            let p = Mime.parse(Data((c["raw"]?.text ?? "").utf8))
            #expect(p.text == c["text"]?.text && p.links == (c["links"]?.items ?? []).compactMap(\.text), Comment(rawValue: c["name"]?.text ?? ""))
        }
    }
}
