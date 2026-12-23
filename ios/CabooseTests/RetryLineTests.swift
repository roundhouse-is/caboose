import Foundation
import Testing
@testable import Caboose

struct RetryLineTests {
    @Test func theTryingLineAndItsResultGoWithTheServerAndAfterAMinute() {
        let base = Date(timeIntervalSince1970: 1_000)
        let tap = ChatRetry(stage: .trying, server: "first", started: base, at: base, token: 1)
        #expect(tap.shown(server: "first", link: .down, now: base.addingTimeInterval(0.1)) == tap)
        #expect(tap.shown(server: "other", link: .down, now: base.addingTimeInterval(0.1)) == .away)
        #expect(tap.shown(server: "first", link: .ok, now: base.addingTimeInterval(0.1)) == .away)
        #expect(tap.shown(server: "first", link: .refused, now: base.addingTimeInterval(0.1)) == .away)

        let still = ChatRetry(stage: .still, server: "first", started: base, at: base.addingTimeInterval(0.5), token: 1)
        #expect(still.shown(server: "first", link: .down, now: base.addingTimeInterval(60.49)).stage == .still)
        #expect(still.shown(server: "first", link: .down, now: base.addingTimeInterval(60.5)) == .away)
        #expect(still.shown(server: "first", link: .ok, now: base.addingTimeInterval(1)) == .away)
    }

    @Test func theLineUsesTheGivenNameElseYourServerOrTheHostForSeveral() throws {
        let a = try fresh(), url = "http://192.168.4.20:8080"
        a.settings.servers = [ModelServer(id: "first", url: url, name: Address.host(url))]
        #expect(a.chatAway(a.settings.of(.chat)) == "Your server is not answering.")
        a.settings.servers = [ModelServer(id: "first", url: url, name: "Studio")]
        #expect(a.chatAway(a.settings.of(.chat)) == "Studio is not answering.")
        a.settings.servers = [ModelServer(id: "first", url: url, name: Address.host(url)), ModelServer(id: "b", url: "http://192.168.4.21:8080", name: "") ]
        #expect(a.chatAway(a.settings.of(.chat)) == "192.168.4.20 is not answering.")
        a.settings.servers[0] = ModelServer(id: "first", url: url, name: "Studio")
        #expect(a.chatAway(a.settings.of(.chat)) == "Studio is not answering.")
    }

    @Test func anAutomaticHostAndPortNameIsNotAGivenName() throws {
        let a = try fresh(), url = "http://192.168.4.20:8080"
        a.settings.servers = [ModelServer(id: "first", url: url, name: "192.168.4.20:8080")]
        #expect(a.chatAway(a.settings.of(.chat)) == "Your server is not answering.")
        a.settings.servers = [ModelServer(id: "first", url: url, name: "192.168.4.20:8080"), ModelServer(id: "b", url: "http://192.168.4.21:8080", name: "")]
        #expect(a.chatAway(a.settings.of(.chat)) == "192.168.4.20 is not answering.")
    }

    @Test func noInternetReplacesTheServerOnlyWhenThePhoneHasNoNetwork() throws {
        let a = try fresh(), s = ModelServer(id: "first", url: "http://192.168.4.20:8080", name: "Studio")
        a.settings.servers = [s]
        #expect(a.chatAway(s) == "Studio is not answering.")
        a.network = false
        #expect(a.chatAway(s) == "No internet.")
        a.network = true
        #expect(a.chatAway(s) == "Studio is not answering.")
    }

    @Test func aCheckThatAnswersAtOnceDoesNotWaitForTheEyeBeforeTheWaitingMessageGoes() async throws {
        let s = try StandIn(), a = try fresh()
        guard case .listed(let l) = await Server(url: s.url, key: "").look() else { throw CocoaError(.coderInvalidValue) }
        try a.connect(url: s.url, key: "", list: l, chatModel: "auto")
        let c = ChatModel(a)
        s.sleep(true)
        c.submit("Hello"); await c.wait()
        #expect(c.queue.count == 1 && a.link == .down)
        var sleeps: [TimeInterval] = []
        c.retrySleep = { sleeps.append($0) }
        s.sleep(false)
        s.hold("/v1/models")
        c.retryServer()
        try await until { s.waiting("/v1/models") == 1 }
        #expect(c.retry.stage == .trying && a.link == .down && sleeps.isEmpty)
        s.release("/v1/models")
        try await until { a.link == .ok && c.retry.stage == .away }
        #expect(sleeps.isEmpty)
        c.sendNext(); await c.wait()
        #expect(c.queue.isEmpty && s.chats.count == 1 && s.chats[0].body.contains("Hello"))
    }

    @Test func aTapWithoutANetworkSaysNoInternet() async throws {
        let s = try StandIn(), a = try fresh()
        guard case .listed(let l) = await Server(url: s.url, key: "").look() else { throw CocoaError(.coderInvalidValue) }
        try a.connect(url: s.url, key: "", list: l, chatModel: "auto")
        let c = ChatModel(a)
        s.sleep(true)
        let base = Date(timeIntervalSince1970: 1_000)
        var calls = 0
        c.retryNow = { calls += 1; return base.addingTimeInterval(calls == 1 ? 0 : 1) }
        c.retrySleep = { _ in throw CancellationError() }
        var said = ""
        c.retryAnnounce = { said = $0 }
        a.network = false
        c.retryServer()
        try await until { c.retry.stage == .still }
        #expect(!c.retry.stillShowing(network: a.network))
        #expect(c.retry.spoken(network: a.network) == ChatRetry.noInternet)
        #expect(said == ChatRetry.noInternet)
        #expect(a.chatAway(a.settings.of(.chat)) == ChatRetry.noInternet)
    }

    @Test func aStillResultEndsAfterAMinuteWhenTheScreenComesBack() async throws {
        let s = try StandIn(), a = try fresh()
        guard case .listed(let l) = await Server(url: s.url, key: "").look() else { throw CocoaError(.coderInvalidValue) }
        try a.connect(url: s.url, key: "", list: l, chatModel: "auto")
        let c = ChatModel(a)
        s.sleep(true)
        let base = Date(timeIntervalSince1970: 1_000)
        var calls = 0
        c.retryNow = { calls += 1; return base.addingTimeInterval(calls == 1 ? 0 : 1) }
        c.retrySleep = { _ in throw CancellationError() }
        c.retryServer()
        try await until { c.retry.stage == .still }
        c.retryNow = { base.addingTimeInterval(62) }
        c.expireRetry()
        #expect(c.retry.stage == .away)
    }
}
