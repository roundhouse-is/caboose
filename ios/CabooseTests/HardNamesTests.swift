import Foundation
import Testing
@testable import Caboose

/// The names of `hard-names.json` through links, searches, folders and addresses, as HardNamesTest on Android.
@MainActor struct HardNamesTests {
    private func names() throws -> [(name: String, apart: String, plain: String)] {
        try #require(vectors("hard-names")["names"]?.items).map { ($0["name"]?.text ?? "", $0["apart"]?.text ?? "", $0["plain"]?.text ?? "") }
    }
    private func value(_ url: URL?, _ key: String) throws -> String? {
        URLComponents(url: try #require(url), resolvingAgainstBaseURL: false)?.queryItems?.first { $0.name == key }?.value
    }

    @Test func aLinkCarriesTheWholeText() throws {
        for n in try names() {
            let text = "Hi \(n.name), 5 + 5 = 10? See #1"
            #expect(try value(MessageDraftCard.opener(text, sms: false), "text") == text)
            #expect(MessageDraftCard.opener(text, sms: true)?.absoluteString == "sms:&body=" + QueryText.of(text))
            #expect(!QueryText.of(text).contains { "&+=?# ".contains($0) } && QueryText.of(text).removingPercentEncoding == text)
        }
    }

    /// A server reads a plus as a blank, so none may be left in the address.
    @Test func aSearchAndASignInKeepAPlus() throws {
        for n in try names() {
            for kind in [SearchKind.searxng, .brave, .staan, .mojeek] {
                let url = try SearchProvider(kind, url: "https://search.example", key: "k").request(n.name).url
                #expect(try value(url, "q") == n.name); #expect(url?.query(percentEncoded: true)?.contains("+") == false, "\(n.name)")
            }
        }
        let page = MailOAuth.authURL(clientId: "x", challenge: "c", state: "s", send: false, loginHint: "anna+news@work.example")
        #expect(try value(page, "login_hint") == "anna+news@work.example"); #expect(page?.absoluteString.contains("+") == false)
    }

    @Test func aSentenceIsFoundWhicheverWayItsAccentsAreWritten() throws {
        // A quote of less than three signs is never looked for.
        for n in try names() where n.name.utf16.count > 2 {
            for (text, quote) in [(n.apart, n.name), (n.name, n.apart)] {
                #expect(FolderCheck.find("From \(text) today", quote) == NSRange(location: 5, length: text.utf16.count), "\(quote)")
            }
        }
    }

    @Test func aFolderNameKeepsItsSigns() throws {
        for n in try names() {
            #expect(FolderName.normalized(n.name) == n.name && FolderName.key(n.apart) == FolderName.key(n.plain))
            #expect(FolderName.normalized(String(repeating: "A", count: 59) + "📦 papers").hasSuffix("A📦"))
        }
    }

    @Test func aDomainWithUmlautsGoesOutInItsWireForm() throws {
        let all = try vectors("hard-names")
        for a in try #require(all["addresses"]?.items) {
            let typed = a["typed"]?.text ?? "", wire = a["wire"]?.text ?? "", domain = Providers.domain(wire)
            #expect(MailBuilder.valid(typed) && MailBuilder.wire(typed) == wire, "\(typed)")
            #expect(try MailBuilder.recipients(typed) == [typed], "as the person wrote it")
            #expect(Mailbox(typed, Providers.iCloud).user == wire && Mailbox(typed, Providers.iCloud).address == typed)
            #expect(MailBuilder.id(typed).hasSuffix("@\(domain)>"))
            let raw = try MailBuilder.build(from: typed, to: [typed], subject: "x", body: "y", id: "<1@x.example>", date: .now)
            #expect(String(decoding: raw, as: UTF8.self).hasPrefix("From: \(wire)\r\nTo: \(wire)\r\n"))
        }
        for a in all["refused"]?.items ?? [] { #expect(!MailBuilder.valid(a.text ?? ""), "\(a.text ?? "")") }
    }

    /// Red while the card showed a look-alike as it was typed.
    @Test func aDomainOfMixedLettersIsShownInItsWireForm() throws {
        for a in try #require(vectors("hard-names")["shown"]?.items) {
            let typed = a["typed"]?.text ?? "", shown = a["shown"]?.text ?? "", about = "\(a["about"]?.text ?? "")"
            #expect(MailBuilder.shown(typed) == shown, "\(about)")
            let before = try MailBuilder.recipients(typed).map { MailBuilder.wire($0) }, after = try MailBuilder.recipients(shown).map { MailBuilder.wire($0) }
            #expect(before == after, "it goes to the same address")
            let call = try #require(Arguments(JSON.obj(("to", .string(typed)), ("subject", .string("x")), ("body", .string("y"))).encoded))
            for sends in [true, false] { #expect(MailTools.question(call, sends: sends).contains(shown), "\(about)") }
        }
    }

    /// Red while these three left a plus as it was.
    @Test func theOtherSignInPagesKeepAPlusToo() throws {
        let back = OpenRouter.page(challenge: "c", limit: 10, callback: "http://localhost:1/a+b", state: "s+t")
        let state = try value(back, "state")
        #expect(back.query(percentEncoded: true)?.contains("+") == false && state == "s+t")
        let admin = URL(string: MailAdminApproval.url(clientId: "a+b", tenant: "common", send: false))
        let client = try value(admin, "client_id")
        #expect(admin?.query(percentEncoded: true)?.contains("+") == false && client == "a+b")
        let s = SignIn(resource: "https://mcp.example/", issuer: "https://sign.example", authorize: "https://sign.example/in", token: "https://sign.example/token", scope: "read+write", client: "a+b")
        let page = OAuth().page(s, challenge: "c", state: "s")
        let scope = try value(page, "scope")
        #expect(page?.query(percentEncoded: true)?.contains("+") == false && scope == "read+write")
    }
}
