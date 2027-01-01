import Foundation
import Testing
@testable import Caboose

/// The shared forward vectors (`android/app/src/test/resources/forwards.json`), read exactly as the Android app reads them.
struct ForwardsTests {
    private func day(_ d: Date?) -> String {
        guard let d else { return "" }
        let f = DateFormatter(); f.locale = Locale(identifier: "en_US_POSIX"); f.timeZone = .gmt; f.dateFormat = "yyyy-MM-dd"
        return f.string(from: d)
    }

    private func iso(_ d: Date?) -> String {
        guard let d else { return "" }
        let f = DateFormatter(); f.locale = Locale(identifier: "en_US_POSIX"); f.timeZone = .gmt; f.dateFormat = "yyyy-MM-dd'T'HH:mm:ss'Z'"
        return f.string(from: d)
    }

    @Test func aForwardIsReadByItsOriginal() throws {
        let cases = try #require(vectors("forwards")["reads"]?["cases"]?.items)
        #expect(cases.count >= 4)
        for c in cases {
            let name = c["name"]?.text ?? "", e = try #require(c["expect"])
            let r = Forwarded.read(subject: c["subject"]?.text ?? "", text: c["text"]?.text ?? "")
            #expect(r.forwarded == (e["forwarded"]?.flag ?? false), Comment(rawValue: "\(name): forwarded"))
            #expect([r.sender, r.name, r.subject, day(r.at)] == [e["sender"]?.text ?? "", e["name"]?.text ?? "", e["subject"]?.text ?? "", e["day"]?.text ?? ""], Comment(rawValue: "\(name): \(r)"))
        }
    }

    @Test func aForwardBodyIsolatesTheOriginal() throws {
        let cases = try #require(vectors("forwards")["bodies"]?["cases"]?.items)
        #expect(cases.count >= 8)
        for c in cases {
            let got = Forwarded.body(subject: c["subject"]?.text ?? "", text: c["text"]?.text ?? "")
            #expect(got == (c["expect"]?.text ?? ""), Comment(rawValue: c["name"]?.text ?? ""))
        }
    }

    @Test func forwardTimesParseAcrossLocalesAndZones() throws {
        let cases = try #require(vectors("forwards")["times"]?["cases"]?.items)
        #expect(cases.count >= 8)
        for c in cases {
            let got = iso(Forwarded.time(c["time"]?.text ?? ""))
            #expect(got == (c["expect"]?.text ?? ""), Comment(rawValue: c["name"]?.text ?? ""))
        }
    }

    @Test func aFolderJudgesTheOriginalAndReadsTheDataInsideAForwardedPart() throws {
        let cases = try #require(vectors("forwards")["mails"]?["cases"]?.items)
        #expect(cases.count >= 3)
        for c in cases {
            let name = c["name"]?.text ?? "", e = try #require(c["expect"])
            let p = Mime.parse(Data((c["raw"]?.text ?? "").replacingOccurrences(of: "\n", with: "\r\n").utf8))
            let from = Mime.sender(p.header("from"))
            let j = Forwarded.judge(sender: from.address, name: from.name, subject: p.header("subject"), at: Mime.date(p.header("date")) ?? .distantPast, text: p.text)
            #expect(j.sender == (e["sender"]?.text ?? ""), Comment(rawValue: "\(name): sender \(j.sender)"))
            #expect(j.name == (e["senderName"]?.text ?? ""), Comment(rawValue: "\(name): name \(j.name)"))
            #expect(j.original == (e["original"]?.text ?? ""), Comment(rawValue: "\(name): original \(j.original)"))
            #expect(j.originalName == (e["originalName"]?.text ?? ""), Comment(rawValue: "\(name): originalName \(j.originalName)"))
            #expect(j.subject == (e["subject"]?.text ?? ""), Comment(rawValue: "\(name): subject"))
            #expect(day(j.at) == (e["day"]?.text ?? ""), Comment(rawValue: "\(name): day"))
            #expect(p.text.contains(e["textHas"]?.text ?? "?"), Comment(rawValue: "\(name): text \(p.text)"))
            let got = Bookings.of(p.data, p.text).map { [$0.leg.booking, $0.leg.name, $0.start] }
            let want = (e["bookings"]?.items ?? []).map { [$0["booking"]?.text ?? "", $0["name"]?.text ?? "", $0["start"]?.text ?? ""] }
            #expect(got == want, Comment(rawValue: "\(name): bookings \(got)"))
            #expect(!got.contains { $0[1].contains("Partner") }, Comment(rawValue: "\(name): the forwarder is no provider"))
        }
    }

    @Test func aSenderIsSearchedAlsoByItsWordsSoAForwardIsFound() throws {
        let cases = try #require(vectors("forwards")["searches"]?["cases"]?.items)
        for c in cases {
            let got = try ImapSearch.forSender(c["sender"]?.text ?? "", after: c["since"]?.text ?? "")
            #expect(got == (c["expect"]?.items ?? []).map { $0.text ?? "" }, Comment(rawValue: c["name"]?.text ?? ""))
        }
    }
}
