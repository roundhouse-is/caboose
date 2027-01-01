import Foundation
import Testing
@testable import Caboose

/// A text pasted or written in a folder's chat is the source of a note: the day without a month comes from the folder when exactly one
/// future one fits, else it is asked, and one day with several sessions gives each its own entry. The cases are in folder-paste.json,
/// which the Android app reads too.
@MainActor struct FolderPasteTests {
    private let doc = (try? vectors("folder-paste")) ?? .null
    private func s(_ o: JSON, _ k: String) -> String { o[k]?.text ?? "" }
    private func days(_ o: JSON, _ k: String = "days") -> [Day] { (o[k]?.items ?? []).compactMap { Day($0.text ?? "") } }
    private let today = Day("2027-01-02")!
    private let zone = TimeZone(identifier: "Europe/Berlin")!

    @Test func aDayWithoutAMonthComesFromTheFolderOnlyWhenExactlyOneFutureOneFits() {
        for c in doc["knownDays"]?.items ?? [] {
            let day = Day(s(c, "today").isEmpty ? s(doc, "day") : s(c, "today")) ?? today
            let fixed = FolderDates.missingMonth(s(c, "text"), known: days(c), today: day)
            #expect(fixed.ask == c["ask"]?.flag, "\(s(c, "about")): ask")
            #expect(fixed.day?.iso ?? "" == s(c, "fits"), "\(s(c, "about")): day")
        }
    }

    @Test func theSessionPlanHasEachSessionOnItsDayThroughToldAndTell() async throws {
        let c = doc["session"] ?? .null, pasted = s(c, "pasted"), known = days(c, "knownDays"), at = When.date("2027-01-02T09:00:00+01:00") ?? .now
        let raw = JSON.obj(("entries", .array((c["entries"]?.items ?? []).map { e in
            JSON.object((e.fields ?? []).filter { $0.key != "fits" } + [.init("mail", .string("1"))])
        }))).encoded
        let expected = Dictionary(uniqueKeysWithValues: (c["entries"]?.items ?? []).map { (s($0, "words"), s($0, "fits")) })
        var mail = FolderMail()
        mail.id = 1; mail.at = at; mail.text = pasted; mail.own = true
        let message = UUID()
        let told = try #require(FolderRead.told(raw, [.init(mail: mail, text: pasted, message: message)], zone: zone, known: known))
        #expect(!told.unclear)
        #expect(Dictionary(uniqueKeysWithValues: told.entries.map { ($0.words, $0.value) }) == expected)

        let fx = try FolderTests(), m = fx.model(), store = try Store.temporary(), w = fx.work(m, store)
        m.heard = raw
        let f = Folder(name: s(doc, "folder"), at: at)
        f.state = .kept
        store.context.insert(f); store.number(f)
        let got = try #require(try await w.tell(f.id, ChatLine(id: UUID(), at: at, text: pasted, mine: true), known: known))
        #expect(!got.unclear)
        #expect(Dictionary(uniqueKeysWithValues: got.entries.map { ($0.words, $0.value) }) == expected)
        #expect(Set(f.entries.map(\.value)) == Set(expected.values))
    }

    @Test func aBareDayIsOnlyAnOrdinalOrADottedDay() {
        #expect(FolderDates.bare("on 5 February").isEmpty, "a day that stands with its month is no bare day")
        #expect(FolderDates.bare("13.30 to 14.30").isEmpty, "a time is no day")
        #expect(FolderDates.bare("it is on the 5").isEmpty, "a plain number is no day")
        #expect(FolderDates.bare("it would be the 5th: 9.00 to 12.00 IT") == [5], "the day of a line of a table")
        #expect(FolderDates.bare("on 5.") == [5], "a dotted day")
        #expect(FolderDates.bare("le 5e") == [5], "an ordinal with e")
        #expect(FolderDates.bare("1. Call the office").isEmpty, "a list number is no day")
    }

    @Test func toldKeepsTheModelDayUnlessTheTextNamesNoMonthForIt() throws {
        for c in doc["told"]?.items ?? [] {
            let text = s(c, "text"), at = When.date("\(s(c, "today"))T09:00:00+01:00") ?? .now
            var mail = FolderMail()
            mail.id = 1; mail.at = at; mail.text = text; mail.own = true
            let raw = JSON.obj(("entries", .array((c["entries"]?.items ?? []).map { e in
                JSON.object((e.fields ?? []) + [.init("mail", .string("1"))])
            }))).encoded
            let told = try #require(FolderRead.told(raw, [.init(mail: mail, text: text, message: UUID())], zone: zone, known: days(c, "knownDays")))
            #expect(told.unclear == c["unclear"]?.flag, "\(s(c, "about")): unclear")
            let got = told.entries.map { ["kind": $0.kind.rawValue, "value": $0.value, "due": $0.due] }
            let want = (c["expect"]?.items ?? []).map { ["kind": s($0, "kind"), "value": s($0, "value"), "due": s($0, "due")] }
            #expect(got == want, "\(s(c, "about"))")
        }
    }

    @Test func knownDaysLeaveOutReplacedAndDoubtfulEntries() {
        var ok = FolderEntry(kind: .appointment, words: "A", value: "2027-01-05", quote: "A", mail: 0, at: .distantPast)
        ok.id = 1
        var replaced = ok; replaced.id = 2; replaced.value = "2027-01-12"; replaced.replaced = 1
        var doubtful = ok; doubtful.id = 3; doubtful.value = "2027-01-19"; doubtful.doubt = .compare
        let state = FolderState([], [ok, replaced, doubtful], zone: zone)
        #expect(FolderDates.known(state).map(\.iso) == ["2027-01-05"])
    }

    @Test func twoFoldersWithOneNameShowTheirStateAndLastMailAndTakeThatLabel() {
        let a = Folder(name: "Laptop repair", at: Date(timeIntervalSince1970: 1)), b = Folder(name: "Laptop repair", at: Date(timeIntervalSince1970: 2))
        a.state = .kept; a.code = 1; b.state = .closed; b.code = 2
        func mail(_ id: Int, _ day: String) -> FolderMail {
            var m = FolderMail(); m.id = id; m.at = When.date("\(day)T12:00:00+01:00") ?? .now; m.place = .inside; m.text = "Mail"; return m
        }
        a.mails = [mail(1, "2027-01-05")]; b.mails = [mail(2, "2027-01-09")]
        let wa = FolderWhole(a, zone: zone), wb = FolderWhole(b, zone: zone), all = [wa, wb]
        let names = FolderAsk.names(all)
        let lines = names.components(separatedBy: "\n").filter { $0.hasPrefix("Laptop repair") }
        #expect(lines.count == 2, Comment(rawValue: names))
        #expect(lines.contains { $0.contains("open") && $0.contains("5 January 2027") }, Comment(rawValue: names))
        #expect(lines.contains { $0.contains("closed") && $0.contains("9 January 2027") }, Comment(rawValue: names))
        #expect(FolderAsk.pick(lines[0], all).map(\.folder.id) == [a.id], "the open label picks only the open folder")
        #expect(FolderAsk.pick(lines[1], all).map(\.folder.id) == [b.id], "the closed label picks only the closed folder")
        #expect(FolderAsk.opens(wa) != FolderAsk.opens(wb), "the two folders have different fence keys")
    }

    @Test func theToolTextCoversAPastedMessageWithoutAskingToKeepIt() {
        let d = FolderTool.tool.description.lowercased()
        #expect(d.contains("pasted") && d.contains("note"))
        #expect(d.contains("offer"))
        #expect(d.contains("do not search"))
        #expect(!d.contains("asks to keep it"))
    }

    @Test func onePastedMessageInReachIsTheSourceAndARefusalDoesNotBlameWording() async throws {
        let server = try StandIn(), (a, f, e) = try app(server)
        let c = doc["session"] ?? .null
        let raw = JSON.obj(("entries", .array((c["entries"]?.items ?? []).map { o in
            JSON.object((o.fields ?? []).filter { $0.key != "fits" } + [.init("mail", .string("1"))])
        }))).encoded
        server.on("/v1/chat/completions") { r in r.body.contains("You read what") ? .words(raw) : .words("Noted.") }
        let lines = FolderTool.lines([e])
        let (reply, _) = try await note(a, "9 to 12 IT training", lines: lines, folder: f)
        #expect(reply.hasPrefix("Noted in the folder New job:"), Comment(rawValue: reply))
        let typed = ChatLine(id: UUID(), at: .now, text: "It was over chat", mine: true)
        let args = JSON.obj(("action", .string("note")), ("name", .string("New job")), ("words", .string("the training was moved to March"))).encoded
        let out = try await FolderTool.run(try #require(Arguments(args)), .init(lines: [typed], keeps: true, room: 8_000, call: "c2", shown: { [] }, show: { _ in }), a.folders)
        #expect(out.hasPrefix("Nothing was noted:"), Comment(rawValue: out))
        #expect(!out.contains("words given") && !out.contains("holds the words"), "does not blame the wording")
        #expect(out.contains("Ask the user"), "asks the person")
    }

    private func app(_ server: StandIn) throws -> (AppModel, Folder, Entry) {
        let a = AppModel(store: try tempStore(), defaults: UserDefaults(suiteName: UUID().uuidString)!, secrets: Secrets(saved: false))
        try a.connect(url: server.url, key: "", list: ModelList.parse(Data(StandIn.models.utf8), url: server.url), chatModel: "auto")
        let at = When.date("2027-01-02T09:00:00+01:00") ?? .now
        let f = Folder(name: s(doc, "folder"), at: at)
        f.state = .kept
        f.entries = ["2027-01-05", "2027-01-06"].map { FolderEntry(kind: .appointment, words: "Busy", value: "\($0)T09:00", quote: "Busy", mail: 0, at: at) }
        a.store.context.insert(f); a.store.number(f)
        let e = Entry(order: 0, role: .user, text: "")
        // The 5th and the 6th are those of the month in which it was sent.
        e.created = at
        a.store.context.insert(e)
        var t = FileText(lines: s(doc["session"] ?? .null, "pasted")); t.pasted = true
        let attached = Attached(order: 0, name: "paste.txt", text: t)
        attached.whole = true
        a.store.context.insert(attached); attached.entry = e
        try a.store.context.save()
        return (a, f, e)
    }

    @Test func thePastedPlanIsNotedThroughTheToolWithNoModelMonth() async throws {
        let server = try StandIn(), (a, f, e) = try app(server)
        let c = doc["session"] ?? .null
        let raw = JSON.obj(("entries", .array((c["entries"]?.items ?? []).map { o in
            JSON.object((o.fields ?? []).filter { $0.key != "fits" } + [.init("mail", .string("1"))])
        }))).encoded
        server.on("/v1/chat/completions") { r in r.body.contains("You read what") ? .words(raw) : .words("Noted.") }
        let lines = FolderTool.lines([e])
        #expect(!lines.isEmpty && s(c, "pasted").contains("9.00 to 12.00"), "pasted text is the person's message")
        let (reply, slips) = try await note(a, "9.00 to 12.00 IT with A and B", lines: lines, folder: f)
        #expect(reply.hasPrefix("Noted in the folder New job:"), Comment(rawValue: reply))
        #expect(slips.count == 1 && slips[0].folder == f.id)
        #expect(!f.entries.contains { $0.said && $0.value.hasPrefix("2027-02") }, "no model month was taken")
        let expected = Dictionary(uniqueKeysWithValues: (c["entries"]?.items ?? []).map { (s($0, "words"), s($0, "fits")) })
        #expect(Dictionary(uniqueKeysWithValues: f.entries.filter(\.said).map { ($0.words, $0.value) }) == expected)
        #expect(reply.contains("A card with Undo"))
    }

    private func note(_ a: AppModel, _ words: String, lines: [ChatLine], folder: Folder) async throws -> (String, [FolderSlip]) {
        var slips: [FolderSlip] = []
        let args = JSON.obj(("action", .string("note")), ("name", .string("New job")), ("words", .string(words))).encoded
        let out = try await FolderTool.run(try #require(Arguments(args)), .init(lines: lines, keeps: true, room: 8_000, call: "c1", shown: { slips }, show: { slips.append($0) }), a.folders)
        await a.folders.look(folder.id).value
        withExtendedLifetime(a) {}
        return (out, slips)
    }

    @Test func aRefusalSaysWhatIsMissingAndAsksThePerson() async throws {
        let server = try StandIn(), (a, f, e) = try app(server)
        server.on("/v1/chat/completions") { _ in .words(#"{"entries":[]}"#) }
        let lines = FolderTool.lines([e])
        let none = try await note(a, "9.00 to 11.00 onboarding", lines: lines, folder: f).0
        #expect(none.hasPrefix("Nothing was noted:") && !none.lowercased().contains("copy") && !none.lowercased().contains("copied") && none.contains("Ask the user"), Comment(rawValue: none))
        let words = try await note(a, "the training was moved to March", lines: lines, folder: f).0
        #expect(words.hasPrefix("Nothing was noted:") && !words.contains("words given") && !words.contains("holds the words") && !words.lowercased().contains("copy") && !words.lowercased().contains("copied") && words.contains("Ask the user"), Comment(rawValue: words))
        #expect(f.entries.allSatisfy { !$0.said })
    }

    @Test func onlyPastedTextCountsAsThePersonsWords() throws {
        let store = try Store.temporary()
        let e = Entry(order: 0, role: .user, text: "")
        store.context.insert(e)
        var pasted = FileText(lines: "it would be the 5th: 9.00 to 12.00 IT with A and B"); pasted.pasted = true
        let p = Attached(order: 0, name: "paste.txt", text: pasted); p.whole = true
        let file = Attached(order: 1, name: "other.txt", text: FileText(lines: "A whole attached page from someone else on the 8th.")); file.whole = true
        store.context.insert(p); store.context.insert(file); p.entry = e; file.entry = e
        let line = FolderTool.lines([e]).first
        #expect(line?.text.contains("9.00 to 12.00") == true)
        #expect(line?.text.contains("8th") == false, "an attached file is no word of the person")
    }

    @Test func theFolderListAndCardsAndFencesNameFoldersByNameOnly() throws {
        let at = Date(timeIntervalSince1970: 1_000)
        let f = Folder(name: "New job", at: at)
        f.state = .kept; f.code = 7
        let w = FolderWhole(f, zone: zone)
        let names = FolderAsk.names([w])
        #expect(names.contains("New job"))
        #expect(!names.contains("f7"))
        let card = FolderAsk.card(w, room: 1_200)
        #expect(!card.contains("f7") && !card.contains("id=\"7\""))
        let tail = FolderTail(cards: [FolderTail.card(w, .named, news: "", window: 32_000, tool: true)]).of([])
        #expect(tail.contains("call folder with the name New job"))
        #expect(!tail.contains("f7"))
        #expect(FolderAsk.pick("f7", [w]).map(\.folder) == [f], "an old chat's f id is accepted quietly")
    }

    @Test func monthFirstRangeKeepsBothDaysAndYearAndClockSharesRangeSuffix() {
        #expect(FolderDates.find("Feb 9 - 12, 2027").map { [$0.year, $0.month, $0.day] } == [[2027, 2, 9], [2027, 2, 12]])
        #expect(FolderDates.find("Feb 9 - 12pm").map { [$0.year, $0.month, $0.day] } == [[nil, 2, 9]])
        #expect(FolderDates.find("Feb 9 - 12 Mar 2027").map { [$0.year, $0.month, $0.day] } == [[nil, 2, 9], [2027, 3, 12]])
        #expect(FolderDates.find("Tue Feb 9 - 12, 2027").first?.weekday == 2)
        // Repro: FolderCheck.clock must read "11 - 12pm" as 11:00 and not 23:00, and share the suffix for "9 - 10pm".
        #expect(FolderCheck.clock("11 - 12pm", (11, 0)))
        #expect(!FolderCheck.clock("11 - 12pm", (23, 0)))
        #expect(FolderCheck.clock("9 - 10pm", (21, 0)))
        #expect(!FolderCheck.clock("9 - 10pm", (9, 0)))
    }
}
