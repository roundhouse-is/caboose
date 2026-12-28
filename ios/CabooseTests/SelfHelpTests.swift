import Foundation
import Testing
@testable import Caboose

struct SelfHelpTests {
    private func loadVectors() throws -> SelfHelpVectors {
        let json = try vectors("self-help")
        return try JSONDecoder().decode(SelfHelpVectors.self, from: Data(json.encoded.utf8))
    }

    @Test func everyPartReportAndCardMatchTheSharedCases() throws {
        let v = try loadVectors()
        #expect(Set(v.cases.map(\.state.part)).isSuperset(of: Set(SelfHelp.parts)))
        for c in v.cases {
            #expect(SelfHelp.lines(c.state).joined(separator: "\n") == c.lines.joined(separator: "\n"), "\(c.name) lines")
            #expect(SelfHelp.card(c.state) == c.card, "\(c.name) card")
            #expect(SelfHelp.card(c.state).buttons.count <= 2)
            #expect(SelfHelp.readState(SelfHelp.encodeState(c.state)) == c.state)
            #expect(!SelfHelp.lines(c.state).contains { $0.contains("sk-") || $0.contains("rh_") })
        }
    }

    @Test func aFaultWithAFixAndAllWellHaveTheirButtons() throws {
        let v = try loadVectors()
        let fault = try #require(v.cases.first { $0.name == "search_fault_with_fix" }).state
        #expect(SelfHelp.card(fault).buttons == ["Use the built-in search", "Open Web search"])
        let well = try #require(v.cases.first { $0.name == "search_all_well" }).state
        #expect(SelfHelp.card(well).tone == "green")
        #expect(SelfHelp.card(well).buttons == ["Open Web search"])
        let setup = try #require(v.cases.first { $0.name == "search_setup" }).state
        #expect(SelfHelp.card(setup).buttons == ["Set up Kagi"])
    }

    @Test func forbiddenChangesAreRefusedInEveryMode() throws {
        let v = try loadVectors()
        #expect(!v.forbidden.isEmpty)
        for f in v.forbidden {
            let g = SelfHelp.gate(f.action, target: f.target, value: f.value, billedSearch: true, candidates: f.candidates, personText: "please do it")
            #expect(g.refused != nil, "\(f.action) must be refused")
        }
        for a in ["set_key", "paste_key", "sign_in", "sign_out", "remove_server", "remove_service", "remove_run", "set_auto_mode", "set_always", "allow_permission", "set_instructions"] {
            #expect(SelfHelp.gate(a).refused != nil, "\(a)")
        }
    }

    @Test func aTapOnTheCardAsksOnlyOutsideAutoMode() {
        let load = FixOpt(action: "download_ear", label: "Download 32 MB", asks: true, confirms: true)
        #expect(load.confirms(auto: false) && !load.confirms(auto: true))
        #expect(!FixOpt(action: "check_server", label: "Check again").confirms(auto: false))
    }

    @Test func billingCheckAndDownloadAsk() {
        let check = SelfHelp.gate("check_search", billedSearch: true)
        #expect(check.refused == nil); #expect(check.asks)
        let free = SelfHelp.gate("check_search", billedSearch: false)
        #expect(!free.asks)
        let download = SelfHelp.gate("download_ear")
        #expect(download.asks)
        let read = SelfHelp.gate("check_server")
        #expect(!read.asks)
        let fix = SelfHelp.gate("use_builtin_search")
        #expect(fix.asks)
    }

    @Test func modelIsPickedOnlyWhenOneFitsOrThePersonNamedIt() {
        #expect(SelfHelp.modelAllowed("studio-draw", candidates: ["studio-draw"], personText: ""))
        #expect(!SelfHelp.modelAllowed("studio-draw", candidates: ["studio-draw", "studio-chat"], personText: ""))
        #expect(SelfHelp.modelAllowed("studio-draw", candidates: ["a", "b"], personText: "Use studio-draw for pictures"))
        #expect(!SelfHelp.modelAllowed("made-up", candidates: ["a", "b"], personText: "whatever is best"))
        #expect(SelfHelp.gate("set_model", target: "images:x", value: "x", candidates: ["a", "b"], personText: "").refused != nil)
    }

    @Test func anOffToolOnlyGoesBackToAsk() {
        #expect(SelfHelp.allowAgainTarget("off") == "ask")
        #expect(SelfHelp.allowAgainTarget("ask") == nil)
        #expect(SelfHelp.allowAgainTarget("auto") == nil)
    }

    @Test func faultsAreRecordedCountedAndCleared() throws {
        let url = URL.temporaryDirectory.appending(path: "selfhelp-\(UUID().uuidString).json")
        let book = FaultBook(file: url)
        let a = book.record("search", "kagi", "no_credit", now: Date(timeIntervalSince1970: 1000))
        #expect(a.count == 1); #expect(a.code == "no_credit"); #expect(a.at == Date(timeIntervalSince1970: 1000))
        let b = book.record("search", "kagi", "no_credit", now: Date(timeIntervalSince1970: 2000))
        #expect(b.count == 2); #expect(b.at == Date(timeIntervalSince1970: 2000))
        #expect(book.all("search").count == 1)
        let again = FaultBook(file: url)
        #expect(again.get("search", "kagi") == b)
        again.clear("search", "kagi")
        #expect(FaultBook(file: url).get("search", "kagi") == nil)
        try? FileManager.default.removeItem(at: url)
    }

    @Test func toolDescriptionsAreFixedTextWithoutState() {
        let defs = Tools.all.filter { $0.name == SelfHelp.statusName || $0.name == SelfHelp.changeName }
        #expect(defs.count == 2)
        #expect(defs.first { $0.name == SelfHelp.statusName }?.description == SelfHelp.statusDescription)
        #expect(defs.first { $0.name == SelfHelp.changeName }?.description == SelfHelp.changeDescription)
        for d in [SelfHelp.statusDescription, SelfHelp.changeDescription] {
            #expect(!d.isEmpty)
            #expect(!d.contains("Kagi"))
            #expect(!d.contains("studio-chat"))
        }
    }

    /// An older receipt does not write its old value over a later change, nor over what the person set.
    @Test @MainActor func undoLeavesWhatWasChangedSince() async throws {
        let app = AppModel(store: try Store.temporary(), defaults: UserDefaults(suiteName: "undo-\(UUID().uuidString)")!)
        func change(_ action: String, _ target: String, _ value: String = "") async throws -> SelfHelpUndo {
            let a = try #require(Arguments("{\"action\":\"\(action)\",\"target\":\"\(target)\",\"value\":\"\(value)\"}")), r = await app.selfHelpChange(a, .null, personText: value)
            return try #require(SelfHelp.readUndo(r.undo ?? ""), "\(r.text)")
        }
        func model() -> String { app.settings.pick(.chat).model }
        app.choose(.chat, "piano")
        let one = try await change("set_model", "chat", "violin"), two = try await change("set_model", "chat", "cello")
        #expect(app.selfHelpUndo(one) == nil && model() == "cello")
        #expect(app.selfHelpUndo(two) != nil && app.selfHelpUndo(one) != nil && model() == "piano")
        let three = try await change("set_model", "chat", "viola")
        app.choose(.chat, "flute")
        #expect(app.selfHelpUndo(three) == nil && model() == "flute")

        app.settings.searchBy = SearchKind.kagi.rawValue
        let search = try await change("use_builtin_search", "")
        app.settings.searchBy = SearchKind.brave.rawValue
        #expect(app.selfHelpUndo(search) == nil && app.settings.search == .brave)
        app.settings.searchBy = ""
        #expect(app.selfHelpUndo(search) != nil && app.settings.search == .kagi)

        app.settings.levels["weather"] = .off
        let tool = try await change("allow_again", "weather")
        app.settings.levels["weather"] = .auto
        #expect(app.selfHelpUndo(tool) == nil && app.settings.levels["weather"] == .auto)
        app.settings.levels["weather"] = .ask
        #expect(app.selfHelpUndo(tool) != nil && app.settings.levels["weather"] == .off)
    }

    @Test func undoReceiptsMatchTheSharedCases() throws {
        let v = try loadVectors()
        #expect(!v.undo.isEmpty)
        for u in v.undo {
            #expect(SelfHelp.canUndo(u.action, u.result) == u.canUndo, "\(u.name) canUndo")
            #expect(SelfHelp.receipt(u.result) == u.receipt, "\(u.name) receipt")
        }
        let round = SelfHelp.readUndo(SelfHelp.encodeUndo(SelfHelpUndo(action: "use_builtin_search", old: "kagi")))
        #expect(round == SelfHelpUndo(action: "use_builtin_search", old: "kagi"))
    }

    @Test func tailLineMatchesTheSharedCases() throws {
        let v = try loadVectors()
        #expect(!v.tail.isEmpty)
        let byName = Dictionary(uniqueKeysWithValues: v.cases.map { ($0.name, $0.state) })
        for c in v.tail {
            let b = try #require(byName[c.before]), a = try #require(byName[c.after])
            #expect(SelfHelp.changedTail(before: [b.part: b], after: [a.part: a]) == c.line, "\(c.name)")
        }
    }

    @Test func reportMatchesTheScreenState() throws {
        let row = ConnRules.searchRow(kind: .kagi, hasKey: true, status: .failed)
        #expect(row.state == .notWorking)
        let v = try loadVectors()
        let c = try #require(v.cases.first { $0.name == "search_fault_with_fix" })
        #expect(c.state.status.lowercased() == ConnState.notWorking.tag.lowercased())
        #expect(c.state.subject == row.name)
        #expect(SelfHelp.lines(c.state).contains("State: not working."))
    }
}
