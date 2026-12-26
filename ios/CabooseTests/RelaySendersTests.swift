import Foundation
import Testing
@testable import Caboose

/// The shared cases of `relay-senders.json`, read exactly as the Android app reads them: who a mail is from when a relay sent it on.
struct RelaySendersTests {
    private let doc: JSON
    init() throws { doc = try vectors("relay-senders") }
    private func list(_ k: String) -> [JSON] { doc[k]?.items ?? [] }
    private func s(_ c: JSON, _ k: String) -> String { c[k]?.text ?? "" }

    /// The mail `raw` as it came, and the mailbox of `c` it lies in.
    private func mail(_ c: JSON, _ raw: String) -> (box: Mailbox, mail: Mail) {
        var box = Mailbox(s(c, "address"), Provider(name: s(c, "provider"), imap: "imap.home.example", smtp: "smtp.home.example"))
        box.id = 1
        return (box, Mail(ImapClient.Fetched(uid: 1, flags: "", arrived: nil, data: Data(raw.replacingOccurrences(of: "\n", with: "\r\n").utf8))))
    }
    private func row(_ c: JSON, _ raw: String) -> FolderMail { let (b, m) = mail(c, raw); return FolderWork.row(b, m) }

    @Test func aRelayIsBelievedOnlyWhenTheMailCameFromIt() {
        #expect(!list("cases").isEmpty)
        for c in list("cases") {
            let m = row(c, s(c, "raw")), e = c["expect"]
            #expect([m.sender, m.name] == [e?["sender"]?.text, e?["name"]?.text], Comment(rawValue: s(c, "name")))
        }
    }

    @Test @MainActor func anOrderIsReadByTheSameSender() {
        for c in list("cases") {
            let (b, m) = mail(c, s(c, "raw")), o = ShopGate.judged(ShopDesk.folderMail(b, m))
            #expect(o.sender == c["expect"]?["sender"]?.text, Comment(rawValue: s(c, "name")))
        }
    }

    @Test func aMailThroughAMaskIsReadLikeTheDirectOneInEveryFolder() throws {
        #expect(!list("folders").isEmpty)
        for c in list("folders") {
            let e = try #require(c["expect"]), kind = Comment(rawValue: s(c, "kind")), direct = row(c, s(c, "direct")), m = row(c, s(c, "mask"))
            #expect(m.sender == s(e, "sender") && m.name == s(e, "name"), kind)
            #expect(m.text.contains(s(e, "textHas")), kind)
            #expect([m.sender, m.subject, m.text, m.data ?? "", m.messageId] == [direct.sender, direct.subject, direct.text, direct.data ?? "", direct.messageId], kind)
            #expect(m.at == direct.at && m.hosts == direct.hosts && m.own == direct.own && m.failed == direct.failed && m.newsletter == direct.newsletter && m.auto == direct.auto, kind)
            if let size = e["picture"]?.text {
                let got = mail(c, s(c, "mask")).mail.parsed.attachments
                #expect(got.map { "\($0.size)" } == [size] && got.allSatisfy(\.inline), kind)
            }
            let at = FolderFit.place(m, FolderKey(senders: [FolderFit.sender(s(e, "sender"))], numbers: [s(c, "number")]))
            #expect(at.place == .inside && at.why == nil, kind)
            if let seller = e["seller"]?.text {
                let v = ShopGate.view(subject: m.subject, sender: m.sender, name: m.name, text: m.text)
                #expect(v.seller == seller && v.sender == s(e, "sender"), kind)
            }
            if let booking = e["booking"]?.text { #expect(Bookings.of(m.data ?? "", m.text).map(\.leg.booking) == [booking], kind) }
        }
    }

    @Test func copiedWordsAreFromTheirRealSenderInEveryFolder() throws {
        for c in list("folders") {
            let e = try #require(c["expect"]), kind = Comment(rawValue: s(c, "kind")), m = row(c, s(c, "copied"))
            #expect(m.sender == "jo@stranger.example" && !m.failed, kind)
            #expect(ShopGate.view(subject: m.subject, sender: m.sender, name: m.name, text: m.text).sender == "jo@stranger.example", kind)
            let at = FolderFit.place(m, FolderKey(senders: [FolderFit.sender(s(e, "sender"))], numbers: [s(c, "number")]))
            #expect(at.place == .waits && at.why == .sender, kind)
        }
    }
}
