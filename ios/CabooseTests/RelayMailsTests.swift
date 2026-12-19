import Foundation
import Testing
@testable import Caboose

private final class Here {}
private func eml(_ name: String) throws -> Data {
    try Data(contentsOf: try #require(Bundle(for: Here.self).url(forResource: name, withExtension: "eml")))
}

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
    @Test func aRelayedMailIsFromItsOriginalSender() {
        for c in list("relayed") {
            let j = Forwarded.judge(sender: c["sender"]?.text ?? "", name: c["senderName"]?.text ?? "", subject: "Subject", at: .now, text: "", resent: c["resent"]?.text ?? "")
            #expect(j.sender == c["expect"]?["sender"]?.text && j.name == c["expect"]?["name"]?.text, Comment(rawValue: c["name"]?.text ?? ""))
        }
    }
    @Test func theRelayWrapperIsTakenOff() {
        for c in list("unwrap") { #expect(Forwarded.unwrap(c["in"]?.text ?? "").text == c["out"]?.text, Comment(rawValue: c["name"]?.text ?? "")) }
    }
    @Test func theRelayedBookingMailsReadAsTheirOriginal() throws {
        for c in list("mails") {
            let file = c["file"]?.text ?? "", p = Mime.parse(try eml(String(file.dropLast(4)))), from = Mime.sender(p.header("from"))
            let j = Forwarded.judge(sender: from.address, name: from.name, subject: p.header("subject"), at: .now, text: p.text, resent: p.header("resent-from"))
            #expect([j.sender, j.name, j.subject] == [c["sender"]?.text, c["name"]?.text, c["subject"]?.text].map { $0 ?? "" }, Comment(rawValue: file))
            for h in (c["has"]?.items ?? []).compactMap(\.text) { #expect(p.text.contains(h), Comment(rawValue: "\(file) has \(h)")) }
            for l in (c["lacks"]?.items ?? []).compactMap(\.text) { #expect(!p.text.contains(l), Comment(rawValue: "\(file) lacks \(l)")) }
            let away = c["linksLack"]?.text ?? "-"
            #expect(!p.links.contains { $0.contains(away) }, Comment(rawValue: p.links.joined(separator: " ")))
        }
    }
}
