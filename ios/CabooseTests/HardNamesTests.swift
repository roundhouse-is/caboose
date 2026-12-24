import Foundation
import os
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

    /// Red while the line of a chat was the first of the message: a word further down found nothing.
    @Test func aSearchFindsThemHoweverTheyAreTypedAndShowsTheirLine() async throws {
        let store = try Store.temporary(), all = try names()
        defer { store.discard() }
        var by: [UUID: String] = [:]
        func add(_ text: String, _ kind: Entry.Kind = .text) { let c = Chat(title: "Chat", system: ""), e = Entry(order: 0, role: .assistant, kind: kind, text: text); store.context.insert(c); store.context.insert(e); e.chat = c; by[c.id] = text }
        for n in all { add("Först.\nHere is \(n.name).\nLast."); add("Först.\r\nHere is \(n.apart).\r\nLast.") }
        try store.context.save()
        let texts = await SearchTexts.read(store.container)
        for n in all {
            for typed in [n.name, n.apart, n.plain] {
                let lines = await texts.find(typed), want = Set(by.filter { $0.value.localizedStandardContains(typed) }.keys)
                #expect(Set(lines.keys) == want && want.count >= 2, "\(typed)")
                #expect(lines.values.allSatisfy { $0.hasPrefix("Here is ") && $0.hasSuffix(".") && $0.localizedStandardContains(typed) }, "\(typed)")
            }
        }
        for s in ["Lange Straße 3", "LANGE STRASSE 3", "Lange Strecke 3"] { add(s) }
        add("Lange Strasse, a fault", .fault)
        try store.context.save()
        #expect(texts.lines("lange").isEmpty, "read once")
        let later = await SearchTexts.read(store.container)
        for typed in ["lange strasse", "LANGE STRAßE", "ße 3"] { #expect(Set(later.lines(typed).values) == ["Lange Straße 3", "LANGE STRASSE 3"], "\(typed)") }
        #expect(later.lines("Caf?").isEmpty && later.lines("\u{301}").isEmpty)
    }

    /// Red while the old reading went on beside the new one.
    @Test func oneReadingAtATimeAndASearchThatWaitsGoesOnWithTheNewOne() async throws {
        let store = try Store.temporary(), c = Chat(title: "Chat", system: ""), e = Entry(order: 0, role: .assistant, text: "Zum Café.")
        defer { store.discard() }
        store.context.insert(c); store.context.insert(e); e.chat = c; try store.context.save()
        let steps = AsyncStream<String>.makeStream(); var step = steps.stream.makeAsyncIterator()
        let first = OSAllocatedUnfairLock(initialState: true)
        let reads = SearchReads { container in
            steps.continuation.yield("starts")
            // The first one waits until it is ended.
            if first.withLock({ let was = $0; $0 = false; return was }) { try? await Task.sleep(for: .seconds(30)) }
            let ended = Task.isCancelled, all = await SearchTexts.read(container)
            steps.continuation.yield(ended ? "ended, \(all.lines("cafe").count)" : "read, \(all.lines("cafe").count)")
            return all
        }
        let search = Task { await reads.find("cafe", in: store.container) }
        // A missing step would be waited for without an end.
        try #require(await step.next() == "starts")
        reads.drop()
        try #require(await step.next() == "ended, 0", "the cancel ends the reading and what it reads")
        try #require(await step.next() == "starts")
        try #require(await step.next() == "read, 1")
        #expect(await search.value?.values.first == "Zum Café.")
        #expect(await reads.find("zum", in: store.container)?.count == 1)
        steps.continuation.finish()
        #expect(await step.next() == nil, "nothing is read again")
    }

    /// Red while a save ended the reading, so that a search during an answer, which saves every two seconds, never came to an end.
    @Test func aSaveDoesNotEndTheReadingThatASearchWaitsFor() async throws {
        let store = try Store.temporary(), c = Chat(title: "Chat", system: ""), e = Entry(order: 0, role: .assistant, text: "Zum Café.")
        defer { store.discard() }
        store.context.insert(c); store.context.insert(e); e.chat = c; try store.context.save()
        let starts = AsyncStream<Void>.makeStream(), goes = AsyncStream<Void>.makeStream(); var started = starts.stream.makeAsyncIterator()
        let count = OSAllocatedUnfairLock(initialState: 0)
        let reads = SearchReads { container in
            let n = count.withLock { $0 += 1; return $0 }, all = await SearchTexts.read(container)
            starts.continuation.yield()
            if n == 1 { for await _ in goes.stream { break } }
            return all
        }
        let search = Task { await reads.find("cafe", in: store.container) }
        await started.next()
        for _ in 0..<3 { reads.wrote() }
        goes.continuation.finish()
        #expect(await search.value?.count == 1)
        #expect(count.withLock { $0 } == 1, "it was read again")
        e.text = "Zum Tee."; try store.context.save()
        #expect(await reads.find("tee", in: store.container)?.count == 1, "the next search does not know what was written")
        #expect(count.withLock { $0 } == 2)
        reads.wrote()
        #expect(await reads.find("tee", in: store.container)?.count == 1 && count.withLock { $0 } == 3)
    }

    /// No bound on the time, which is the machine's: it is printed.
    @Test func fiveHundredLongChatsAreSearched() async throws {
        let store = try Store.temporary(), long = String(repeating: "Die Küche wird größer, sagt Frau Müller, und das Fenster bleibt.\n", count: 60)
        defer { store.discard() }
        for c in 0..<500 {
            let chat = Chat(title: "Chat \(c)", system: ""); store.context.insert(chat)
            for m in 0..<10 { let e = Entry(order: m, role: .assistant, text: long + (m == 0 && c % 100 == 0 ? "Zum Café." : "")); store.context.insert(e); e.chat = chat }
        }
        try store.context.save()
        let from = ContinuousClock.now, texts = await SearchTexts.read(store.container)
        print("search: read in \(ContinuousClock.now - from)")
        for typed in ["cafe", "ku", "küche wird"] {
            let from = ContinuousClock.now, lines = await texts.find(typed)
            print("search \(typed): \(lines.count) chats in \(ContinuousClock.now - from)")
            #expect(lines.count == (typed == "cafe" ? 5 : 500))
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
