import Foundation
import Testing
@testable import Caboose

struct ReportTests {
    @Test func aReportHoldsTheAnswerAndNothingElseOfTheChat() {
        #expect(Report.text("It is 23 m long.", model: "a/b", picture: false, version: "0.1.0") == "Model: a/b\nApp: Caboose 0.1.0 (iPhone)\n\nThe answer:\nIt is 23 m long.")
        #expect(Report.text("A red train", model: nil, picture: true, version: "0.1.0") == "Model: not recorded\nApp: Caboose 0.1.0 (iPhone)\n\nThe picture was made from this description:\nA red train")
        #expect(Report.text(String(repeating: "a", count: Report.most + 1), model: "m", picture: false, version: "1").hasSuffix("a\n(The rest is left out.)"))
    }
    @Test func theMailKeepsEverySign() throws {
        let said = "1 + 1 = 2 & 50%? Größe\nnext #1", u = try #require(Report.mail(said)), c = try #require(URLComponents(url: u, resolvingAgainstBaseURL: false))
        #expect(c.scheme == "mailto" && c.path == "hello@caboose.roundhouse.is")
        #expect(c.queryItems?.map(\.value) == [Report.subject, said] && !u.absoluteString.contains("+"))
    }
}
