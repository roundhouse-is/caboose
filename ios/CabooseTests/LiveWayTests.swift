import Foundation
import Testing
@testable import Caboose

/// The choice between talking anytime and one at a time: kept for each server, offered only where both run, and the moves of a session.
@MainActor @Suite(.serialized) struct LiveWayTests {
    private func list(_ s: StandIn, _ body: String) throws -> ModelList { try #require(ModelList.parse(Data(body.utf8), url: s.url)) }

    @Test func theChoiceIsKeptForEachServer() {
        var s = Settings()
        s.servers = [ModelServer(id: ModelServer.first, url: "http://home"), ModelServer(id: "studio", url: "http://studio")]
        #expect(s.liveWay == .anytime, "the usual is talk anytime")
        s.choose(.turns)
        #expect(s.liveWay == .turns)
        let onStudio = s.choosing(.chat, "auto", on: "studio")
        #expect(onStudio.liveWay == .anytime, "another server keeps its own")
        let back = try? JSONDecoder().decode(Settings.self, from: JSONEncoder().encode(s))
        #expect(back?.liveWay == .turns, "kept on disk")
    }

    @Test func thereIsAChoiceOnlyWhereBothWaysRun() async throws {
        let s = try StandIn(), (a, _) = try saved(s)
        try a.connect(url: s.url, key: "", list: list(s, RealtimeStandIn.models), chatModel: nil)
        #expect(a.liveWayOffered)
        let alone = RealtimeStandIn.models.replacingOccurrences(of: #",{"id":"transcribe","owned_by":"roundhouse-alias","modality":"audio"},{"id":"tts","owned_by":"roundhouse-alias","modality":"speech"}"#, with: "")
        a.phone.installed = { [] }; await a.phone.look()
        try a.connect(url: s.url, key: "", list: list(s, alone), chatModel: nil)
        #expect(a.talker() != nil && !a.caps.loop && !a.liveWayOffered, "only talk anytime runs")
        try a.connect(url: s.url, key: "", list: list(s, #"{"data":[{"id":"auto"},{"id":"transcribe","modality":"audio"},{"id":"tts","modality":"speech"}]}"#), chatModel: nil)
        #expect(!a.liveWayOffered, "no realtime model")
    }

    @Test func theLoopIsNamedByAModelAPersonKnows() {
        var auto = ServerModel(id: "auto"); auto.alias = true
        var gemma = ServerModel(id: "gemma-4-27b"); gemma.named = "Gemma 4 27B"
        #expect(LiveWay.turnsModel("auto", models: [auto, gemma], answered: nil) == LiveWay.chosen, "an alias before any answer")
        #expect(LiveWay.turnsModel("auto", models: [auto, gemma], answered: "gemma-4-27b") == "Gemma 4 27B", "the model the alias took")
        #expect(LiveWay.turnsModel("auto", models: [auto], answered: "qwen3") == "qwen3")
        #expect(LiveWay.turnsModel("gemma-4-27b", models: [auto, gemma], answered: "qwen3") == "Gemma 4 27B", "a chosen model is itself")
        #expect(LiveWay.turnsModel("", models: [auto], answered: nil) == LiveWay.chosen)
        #expect(LiveWay.turnsModel("auto", models: [auto], answered: "auto") == LiveWay.chosen, "the alias named as the answerer")
    }

    /// Runners that write into one chat, as the two ways of `LiveModel` do.
    @MainActor private final class Session {
        var chat: [String] = [], lines: [String] = [], kept = Settings(), anytimeEnded = false, turnsRan = 0
    }
    private let talk = ServerModel(id: "talk-2b")
    private func drive(_ s: Session, anytime: @escaping () async -> RealtimeVoice.End = { while !Task.isCancelled { await Task.yield() }; return .ended }) -> (LiveDrive, Task<String?, Never>) {
        let d = LiveDrive(chosen: { s.kept.liveWay }, keep: { s.kept.choose($0) })
        let t = Task { await d.run(route: { [talk] in talk }, turnsCan: { true }, anytime: { _ in s.chat.append("spoken by the voice model"); let e = await anytime(); s.anytimeEnded = true; return e },
                                   turns: { s.chat.append("said in turns"); s.turnsRan += 1; while !Task.isCancelled { await Task.yield() } }, told: { s.lines.append($0) }) }
        return (d, t)
    }
    private func until(_ f: () -> Bool) async { for _ in 0..<10_000 where !f() { await Task.yield() } }

    @Test func aPickMovesTheSameSessionAtOnce() async {
        let s = Session(), (d, run) = drive(s)
        await until { d.now == .anytime }
        d.pick(.turns)
        await until { s.turnsRan == 1 }
        #expect(s.anytimeEnded && d.now == .turns && s.chat == ["spoken by the voice model", "said in turns"])
        #expect(s.lines == [LiveWay.turns.now] && s.kept.liveWay == .turns)
        d.pick(.anytime)
        await until { d.now == .anytime }
        #expect(s.lines == [LiveWay.turns.now, LiveWay.anytime.now])
        run.cancel(); _ = await run.value
    }

    @Test func aDropMovesToTurnsAndKeepsTheChoice() async {
        let s = Session(), (d, run) = drive(s) { .fallback(RealtimeVoice.switched) }
        await until { s.turnsRan == 1 }
        #expect(s.lines == [RealtimeVoice.switched] && d.now == .turns)
        #expect(s.kept.liveWay == .anytime && s.kept.liveWays.isEmpty, "a fall-back is no pick")
        run.cancel(); _ = await run.value
    }

    @Test func whereTheLoopCannotRunTheDropIsTheEnd() async {
        let d = LiveDrive(chosen: { .anytime }, keep: { _ in })
        let line = await d.run(route: { [talk] in talk }, turnsCan: { false }, anytime: { _ in .fallback(RealtimeVoice.didNotStart) }, turns: { Issue.record("the loop ran") }, told: { _ in })
        #expect(line == RealtimeVoice.didNotStart)
    }

    @Test func theLiveVoicePickIsStoredPerServerAndFollowsChatOnlyWhileUnset() throws {
        var s = Settings()
        s.servers = [ModelServer(id: ModelServer.first, url: "http://home"), ModelServer(id: "studio", url: "http://studio")]
        #expect(Job.allCases[Job.allCases.firstIndex(of: .speak)! + 1] == .live)
        // While unset, Live voice follows Chat.
        #expect(s.choosing(.chat, "auto", on: "studio").of(.live).id == "studio")
        // Explicit pick keeps its server even when Chat moves, and survives JSON round-trip.
        s = s.choosing(.live, "talk-2c", on: ModelServer.first)
        let back = try JSONDecoder().decode(Settings.self, from: JSONEncoder().encode(s))
        #expect(back.of(.live).id == ModelServer.first && back.pick(.live).model == "talk-2c")
        #expect(back.choosing(.chat, "auto", on: "studio").of(.live).id == ModelServer.first)
        // Chosen by Caboose on a second server keeps that server with automatic pick.
        s = s.choosing(.live, "", on: "studio")
        #expect(s.of(.live).id == "studio" && s.pick(.live).model.isEmpty)
        // Chosen by Caboose on the chat server removes the explicit entry.
        s = s.choosing(.live, "", on: ModelServer.first)
        #expect(s.jobs[Job.live.rawValue] == nil)
    }

    @Test func restartingLiveVoiceReopensTheActiveRealtimeSession() async {
        var current = ServerModel(id: "talk-2b")
        let next = ServerModel(id: "talk-2c")
        var started: [String] = [], lines: [String] = []
        let d = LiveDrive(chosen: { .anytime }, keep: { _ in })
        let run = Task {
            await d.run(route: { current }, turnsCan: { true }, anytime: { m in
                started.append(m.id)
                while !Task.isCancelled { await Task.yield() }
                return .ended
            }, turns: { Issue.record("turns ran") }, told: { lines.append($0) })
        }
        await until { started.count == 1 }
        current = next
        d.restart("Now using Talk 2C.")
        await until { started.count == 2 }
        #expect(started == ["talk-2b", "talk-2c"])
        #expect(lines == ["Now using Talk 2C."])
        #expect(d.now == .anytime)
        run.cancel(); _ = await run.value
    }
}
