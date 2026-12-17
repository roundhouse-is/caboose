import Foundation
import Testing
@testable import Caboose

@MainActor struct MessagesTests {
    private let utc = TimeZone(identifier: "UTC")!

    private func int64(_ j: JSON?) -> Int64 {
        if let n = j?.count { return Int64(n) }
        if let d = j?.double { return Int64(d) }
        return 0
    }
    private func app(_ s: String) -> MsgApp { MsgApp(rawValue: s) ?? .whatsApp }

    @Test func storeCasesMatchSharedVectors() throws {
        let doc = try vectors("messages")
        let now = int64(doc["now"])
        for c in doc["storeCases"]?.items ?? [] {
            let app = app(c["app"]?.text ?? "WhatsApp")
            let conv = c["convId"]?.text ?? "w1"
            let notes = (c["notes"]?.items ?? []).map { n in
                NoteLine(sender: n["sender"]?.text ?? "", own: n["own"]?.flag ?? false, at: int64(n["at"]), text: n["text"]?.text ?? "", photo: n["photo"]?.flag ?? false, voice: n["voice"]?.flag ?? false)
            }
            let said = c["said"]?.count ?? 0, group = c["group"]?.flag ?? false
            var data = ChatKeep.record(ChatData(), contactId: c["contactId"]?.text ?? "c1", app: app, convId: conv, group: group, notes: notes, said: said, now: now)
            data = ChatKeep.record(data, contactId: c["contactId"]?.text ?? "c1", app: app, convId: conv, group: group, notes: notes, said: said, now: now)
            let rec = try #require(ChatKeep.chat(data, app, conv))
            #expect(rec.lines.map(\.shown) == (c["expectTexts"]?.items ?? []).compactMap(\.text))
            #expect(rec.lines.map(\.sender) == (c["expectSenders"]?.items ?? []).compactMap(\.text))
            #expect(rec.gaps.map(\.kind.rawValue) == (c["expectGaps"]?.items ?? []).compactMap(\.text))
        }
    }

    @Test func retentionIsSevenDaysAndDraftsLastADay() throws {
        let doc = try vectors("messages")
        let r = try #require(doc["retention"])
        let now = int64(r["now"])
        let data = ChatData(
            chats: [ChatRecord(app: .whatsApp, convId: "w1", contactId: "c1", lastReadAt: int64(r["oldReadAt"]), lines: [
                KeptLine(app: .whatsApp, convId: "w1", sender: "Sam", own: false, at: int64(r["lineAt"]), text: "Old"),
                KeptLine(app: .whatsApp, convId: "w1", sender: "Sam", own: false, at: int64(r["freshAt"]), text: "Fresh"),
            ])],
            drafts: [
                RequestedDraft(id: "old", contactId: "c1", name: "Sam", app: .whatsApp, convId: "w1", group: false, draft: "Old draft", at: int64(r["draftOldAt"])),
                RequestedDraft(id: "fresh", contactId: "c1", name: "Sam", app: .whatsApp, convId: "w1", group: false, draft: "Fresh draft", at: int64(r["draftFreshAt"])),
            ])
        let out = ChatKeep.prune(data, now: now), chat = try #require(out.chats.first)
        #expect(chat.lines.map(\.text) == ["Fresh"] && chat.lastReadAt == 0)
        #expect(out.drafts.map(\.id) == ["fresh"])
    }

    @Test func clearingKeepsOtherChats() throws {
        let now: Int64 = 1_797_501_600_000
        let d1 = ChatKeep.record(ChatData(), contactId: "c1", app: .whatsApp, convId: "w1", group: false, notes: [NoteLine(sender: "Sam", own: false, at: now - 1000, text: "Hi")], said: 0, now: now)
        let d2 = ChatKeep.record(d1, contactId: "c2", app: .whatsApp, convId: "g1", group: true, notes: [NoteLine(sender: "Leo", own: false, at: now - 500, text: "Cake")], said: 0, now: now)
        let withDraft = ChatKeep.addDraft(d2, draft: RequestedDraft(id: "d1", contactId: "c1", name: "Sam", app: .whatsApp, convId: "w1", group: false, draft: "Hello", at: now), now: now)
        let one = ChatKeep.clearChat(withDraft, app: .whatsApp, convId: "w1", now: now)
        #expect(ChatKeep.chat(one, .whatsApp, "w1") == nil && ChatKeep.chat(one, .whatsApp, "g1") != nil && one.drafts.isEmpty)
        #expect(ChatKeep.clearAll(one).chats.isEmpty && ChatKeep.clearAll(one).drafts.isEmpty)
    }

    @Test func gapLinesRangesAndNothingSeenMatchSharedVectors() throws {
        let doc = try vectors("messages")
        let now = int64(doc["now"])
        for c in doc["gapCases"]?.items ?? [] {
            let app = app(c["app"]?.text ?? "WhatsApp")
            let count = c["lineCount"]?.count ?? 0
            let lines = (0..<count).map { KeptLine(app: app, convId: "w1", sender: "Sam", own: false, at: now - 1000 + Int64($0), text: "x") }
            let gaps = (c["gaps"]?.items ?? []).map { g in
                Gap(app: app, convId: "w1", kind: GapKind(rawValue: g["kind"]?.text ?? "Count") ?? .count, from: int64(g["from"]), to: int64(g["to"]), at: int64(g["at"]), said: g["said"]?.count ?? 0)
            }
            #expect(ChatKeep.gapLine(app: app, lines: lines, gaps: gaps, now: now, zone: utc) == c["expect"]?.text)
        }
        for c in doc["rangeCases"]?.items ?? [] {
            let kind = RangeKind(rawValue: c["kind"]?.text ?? "today") ?? .today
            let rec = ChatRecord(app: .whatsApp, convId: "w1", contactId: "c1", lastReadAt: int64(c["lastReadAt"]), lines: (c["lines"]?.items ?? []).map { l in
                KeptLine(app: .whatsApp, convId: "w1", sender: l["sender"]?.text ?? "", own: l["own"]?.flag ?? false, at: int64(l["at"]), text: l["text"]?.text ?? "")
            })
            let v = ChatKeep.view(ChatData(chats: [rec]), contactId: "c1", name: "Sam", app: .whatsApp, convId: "w1", group: false, kind: kind, now: now, zone: utc)
            #expect(v.lines.map { ChatKeep.lineFor($0, utc) } == (c["expectLines"]?.items ?? []).compactMap(\.text), Comment(rawValue: c["id"]?.text ?? ""))
            #expect(v.title == c["title"]?.text && v.gapLine == c["gapLine"]?.text, Comment(rawValue: c["id"]?.text ?? ""))
            if (c["expectLines"]?.items ?? []).isEmpty {
                #expect(v.emptyTitle == c["emptyTitle"]?.text && v.emptyBody == c["emptyBody"]?.text)
            }
        }
        for c in doc["listCases"]?.items ?? [] {
            let rec = ChatRecord(app: .whatsApp, convId: "w1", contactId: "c1", lastReadAt: int64(c["lastReadAt"]), lines: (c["lines"]?.items ?? []).map { l in
                KeptLine(app: .whatsApp, convId: "w1", sender: l["sender"]?.text ?? "", own: l["own"]?.flag ?? false, at: int64(l["at"]), text: l["text"]?.text ?? "")
            })
            let s = ChatKeep.summary(contactId: "c1", name: c["name"]?.text ?? "", group: c["group"]?.flag ?? false, app: .whatsApp, convId: "w1", record: rec, now: now, zone: utc)
            #expect(s.newCount == (c["expectNew"]?.count ?? 0) && s.text == c["expectText"]?.text, Comment(rawValue: c["id"]?.text ?? ""))
        }
    }

    @Test func requestedDraftsWaitADay() throws {
        let doc = try vectors("messages")
        let r = try #require(doc["draftRetention"])
        let now = int64(r["now"])
        var d = ChatKeep.addDraft(ChatData(), draft: RequestedDraft(id: "old", contactId: "c1", name: "Sam", app: .whatsApp, convId: "w1", group: false, draft: "Old", at: int64(r["oldAt"])), now: now)
        d = ChatKeep.addDraft(d, draft: RequestedDraft(id: "fresh", contactId: "c1", name: "Sam", app: .whatsApp, convId: "w1", group: false, draft: "Fresh", at: int64(r["freshAt"])), now: now)
        d = ChatKeep.addDraft(d, draft: RequestedDraft(id: "blank", contactId: "c1", name: "Sam", app: .whatsApp, convId: "w1", group: false, draft: " ", at: now), now: now)
        #expect(ChatKeep.drafts(d, now: now).map(\.id) == ["fresh"])
        #expect(ChatKeep.drafts(ChatKeep.removeDraft(d, id: "fresh", now: now), now: now).isEmpty)
    }

    @Test func summaryAndDraftUseFixedSystemAndAStandInServer() async throws {
        let s = try StandIn(.words("{\"points\":[\"Dinner is at 7.\",\"Leo brings chairs.\",\"Nobody has the cake yet.\"]}"), .words("{\"needs_reply\":true,\"sensitive\":false,\"reply\":\"Let's say 8 instead of 7.\"}"))
        let now = int64(try vectors("messages")["now"])
        let rec = ChatRecord(app: .whatsApp, convId: "w1", contactId: "c1", lines: [
            KeptLine(app: .whatsApp, convId: "w1", sender: "Sam", own: false, at: now - 2000, text: "Friday still on? 7 at the pub?"),
            KeptLine(app: .whatsApp, convId: "w1", sender: "", own: true, at: now - 1000, text: "Yes but maybe later"),
        ])
        let v = ChatKeep.view(ChatData(chats: [rec]), contactId: "c1", name: "Sam", app: .whatsApp, convId: "w1", group: false, kind: .today, now: now, zone: utc)
        let server = Server(url: s.url, key: "")
        let sum = await MessageAsk.summary(server: server, model: "auto", name: "Sam", app: .whatsApp, group: false, view: v, now: now, zone: utc)
        #expect(sum.ok && sum.points.count == 3)
        let draft = await MessageAsk.draft(server: server, model: "auto", name: "Sam", app: .whatsApp, group: false, lines: ChatKeep.lastLines(rec), instruction: "make it 8, not 7", style: "short and warm")
        #expect(draft.ok && !draft.sensitive && draft.draft.contains("8"))
        let requests = s.chats
        #expect(requests.count == 2)
        #expect(requests[0].body.contains("Friday still on?") && requests[0].body.contains("Today · 2 messages"))
        #expect(!requests[0].body.contains(MessagePrompt.summarySystem + "Friday"))
        #expect(requests[1].body.contains("Style: short and warm") && requests[1].body.contains("What it should say: make it 8, not 7") && requests[1].body.contains("Yes but maybe later"))
        #expect(!MessagePrompt.draftSystem.contains("Friday") && !MessagePrompt.summarySystem.contains("Today ·"))
        let again = await MessageAsk.draft(server: server, model: "auto", name: "Sam", app: .whatsApp, group: false, lines: ["Sam: Your code is 482913"], instruction: "say it")
        #expect(!again.ok) // no reply left in the stand-in: nil is not ok
        #expect(MessagePrompt.repeatsCode(lines: ["Your code is 482913"], draft: "Got it, 482913"))
        #expect(!MessagePrompt.repeatsCode(lines: ["See you at 18:05"], draft: "Yes, 18:05"))
    }

    @Test func onlyATapSendsAndAMissingNotificationCopiesAndOpens() {
        #expect(MessageSend.label(name: "Family", group: true) == "Send to Family (the whole group)")
        #expect(MessageSend.label(name: "Sam", group: false) == "Send to Sam")
        #expect(MessageSend.goneLabel(.whatsApp) == "Copy and open WhatsApp")
        #expect(MessageSend.goneLabel(.sms) == "Copy and open SMS")
        var fired = 0, copied = 0, opened = 0
        #expect(MessageSend.send("hi", live: true, consent: .userTap, fire: { fired += 1; return true }, copy: { copied += 1 }, open: { opened += 1 }))
        #expect(fired == 1 && copied == 0)
        #expect(!MessageSend.send("hi", live: false, consent: .userTap, fire: { fired += 1; return true }, copy: { copied += 1 }, open: { opened += 1 }))
        #expect(fired == 1 && copied == 1 && opened == 1)
    }
}
