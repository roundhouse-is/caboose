import Foundation
import Testing
import UIKit
@testable import Caboose

/// The cases of LookTest on Android.
struct LiveLookTests {
    private let t0 = Date(timeIntervalSince1970: 1_000)
    /// With the camera on, and by `at` with a Look at that second.
    private func on(at: Double? = nil) -> Held { let h = Held(.on(t0)); if let at { #expect(h.look(t0 + at)) }; return h }
    /// So that a change can stand inside an expectation.
    private final class Held {
        var s: LiveLook
        init(_ s: LiveLook) { self.s = s }
        func look(_ t: Date) -> Bool { s.look(t) }
        func tick(_ t: Date) -> LiveLook.Notice? { s.tick(t) }
    }

    @Test func cameraStartsOffAndShowsNoIndicator() {
        let h = Held(LiveLook(each: true))
        #expect(h.s.lamp == .off && !h.look(t0) && !h.s.takes)
    }
    @Test func indicatorFollowsTheCameraAndTheSend() {
        let h = on(); #expect(h.s.lamp == .on)
        h.s.begin(t0); #expect(h.s.lamp == .sending)
        h.s.end(sent: true); #expect(h.s.lamp == .on)
        h.s.off(); #expect(h.s.lamp == .off)
    }
    @Test func lookHoldsOneFrameAndReplacesIt() {
        let h = on(at: 1)
        #expect(h.s.taken == t0 + 1 && h.s.ready != nil && !h.look(t0 + 1.1) && h.look(t0 + 3) && h.s.taken == t0 + 3)
    }
    @Test func lookIsRateLimited() {
        let h = on(at: 1)
        #expect(!h.look(t0 + 0.99 + LiveLook.gap) && h.look(t0 + 1.01 + LiveLook.gap))
    }
    @Test func noLookWhileSending() { let h = on(); h.s.begin(t0); #expect(!h.look(t0 + 5)) }
    @Test func aFrameExpiresAfterSixtySeconds() {
        let h = on(at: 1)
        #expect(h.s.usable(t0 + 61) && !h.s.usable(t0 + 61.1))
        #expect(h.tick(t0 + 61.1) == .lost && h.s.taken == nil && h.s.camera)
    }
    @Test func sendingConsumesTheFrame() {
        let h = on(at: 1), no = on(at: 1)
        h.s.begin(t0 + 2); no.s.begin(t0 + 2); #expect(h.s.taken == nil && h.s.ready == nil)
        h.s.end(sent: true); h.s.end(sent: true); no.s.end(sent: false)
        #expect(h.s.sent == 1 && no.s.sent == 0)
    }
    @Test func everyTurnCapturesOnlyWithTheCameraOnAndIdle() {
        let h = on(); h.s.every(true); #expect(h.s.takes)
        h.s.begin(t0); #expect(!h.s.takes)
        h.s.end(sent: true); h.s.every(false); #expect(!h.s.takes)
        let none = Held(LiveLook()); none.s.every(true); #expect(!none.s.each)
    }
    @Test func idleCameraTurnsItselfOffAndNothingWasSent() {
        let h = on()
        #expect(h.tick(t0 + LiveLook.idle - 0.1) == nil && h.tick(t0 + LiveLook.idle) == .idle && !h.s.camera && h.s.idleLine == "Camera off after 5 minutes without a look.")
    }
    @Test func aLookRestartsTheIdleClock() { let h = on(at: 200); #expect(h.tick(t0 + LiveLook.idle) == .lost && h.s.camera) }
    @Test func turningTheCameraOffDropsEverythingButTheCount() {
        let h = on(at: 1); h.s.every(true); h.s.sent = 2; h.s.off()
        #expect(h.s == LiveLook(sent: 2))
    }
    @Test func autoOffCountsTheFramesThatWereSent() {
        let h = on(); h.s.begin(t0 + 2); h.s.end(sent: true)
        #expect(h.tick(t0 + 2 + LiveLook.idle) == .idle && h.s.idleLine == "Camera off after 5 minutes without a look. 1 picture was sent before that.")
    }
    @Test func theStoredTurnCarriesAMarkerNotTheImage() {
        #expect(LiveLook.stored("what is this", true) == "what is this\n[Looked at 1 frame]" && LiveLook.stored("what is this", false) == "what is this")
        #expect(LiveLook.shown(LiveLook.stored("what is this", true)) == "what is this\nWith a picture from the camera." && LiveLook.shown("hi") == "hi")
    }
    @Test func encodeStartsAtEightyAndStepsDownOnlyWhenTooBig() {
        var tried: [Double] = []
        let out = Frame.encode { tried.append($0); return Data(count: $0 >= 0.7 ? Frame.most + 1 : 1_000) }
        #expect(tried == [0.8, 0.7, 0.6] && out?.count == 1_000)
        tried = []; _ = Frame.encode { tried.append($0); return Data(count: 10) }
        #expect(tried == [0.8])
    }
    @Test func encodeReturnsTheLastAttemptWhenNothingFits() { #expect(Frame.encode { Data(count: Frame.most + Int($0 * 100)) }?.count == Frame.most + 50) }
    @MainActor @Test func targetCapsTheLongEdgeAndKeepsAspect() async throws {
        for (from, to) in [(CGSize(width: 1600, height: 1200), CGSize(width: 1024, height: 768)), (CGSize(width: 640, height: 480), CGSize(width: 640, height: 480))] {
            let f = UIGraphicsImageRendererFormat(); f.scale = 1
            let raw = UIGraphicsImageRenderer(size: from, format: f).jpegData(withCompressionQuality: 1) { UIColor.green.setFill(); $0.fill(CGRect(origin: .zero, size: from)) }
            #expect(try #require(await Frame.of(raw).flatMap(UIImage.init)).size == to)
        }
    }
}

@MainActor @Suite struct LookSessionTests {
    private final class Eye: LookEye {
        var next: Data? = Data([1]), on = false, sides: [Bool] = [], failed: () -> Void = {}
        func start(front: Bool) { on = true; sides.append(front) }
        func stop() { on = false }
        func take() async -> Data? { next }
    }
    private final class Clock { var now = Date(timeIntervalSince1970: 1_000) }
    private func session(_ may: LookSession.May = .yes, says: Bool = true) -> (LookSession, Eye, Clock) {
        let e = Eye(), c = Clock()
        return (LookSession(e, now: { c.now }, may: { may }, ask: { says }), e, c)
    }

    @Test func oneTapGivesOnePictureForOneTurn() async {
        let (l, e, _) = session()
        l.toggle(); #expect(e.on && l.state.camera)
        #expect(await l.take() == nil, "nothing without a tap")
        l.look(); #expect(await l.take() == Data([1]) && l.state.lamp == .sending)
        l.sent(true); #expect(await l.take() == nil && l.state.sent == 1 && l.state.lamp == .on)
    }
    @Test func theSwitchTakesANewOneEachTime() async {
        let (l, e, _) = session()
        l.toggle(); l.look(); e.next = Data([2]); l.every(true)
        #expect(await l.take() == Data([2])); l.sent(true)
        #expect(await l.take() == Data([2]), "each time")
        l.sent(true); l.toggle(); l.toggle()
        #expect(!l.state.each && l.state.sent == 2)
    }
    @Test func offDropsWhatWaits() async {
        let (l, e, _) = session()
        l.toggle(); l.look(); l.off()
        #expect(!e.on && l.state == LiveLook())
        l.toggle(); #expect(await l.take() == nil)
    }
    @Test func whatGoesWrongIsSaid() async throws {
        let (l, e, c) = session()
        l.toggle(); l.look(); c.now += 61; l.tick()
        #expect(l.line == "That picture got lost. It was not sent." && l.state.camera)
        e.next = nil; l.look(); try await until { l.line == "Camera unavailable" }
        #expect(l.state.taken == nil)
        c.now += 301; l.tick(); #expect(l.line == "Camera off after 5 minutes without a look." && !e.on)
        l.toggle(); e.failed(); #expect(l.line == "Camera unavailable" && !l.state.camera)
    }
    @Test func theSheetComesBeforeTheQuestionOfIOS() async {
        let (l, e, _) = session(.ask)
        l.toggle(); #expect(l.asks && !e.on)
        await l.accept(); #expect(!l.asks && e.on && !l.refused)
        let (no, off, _) = session(.ask, says: false)
        no.toggle(); await no.accept(); #expect(no.refused && !off.on)
        let (later, _, _) = session(.ask)
        later.toggle(); later.decline(); #expect(later.declined && !later.refused)
        let (shut, eye, _) = session(.no)
        shut.toggle(); #expect(shut.refused && !shut.asks && !eye.on)
    }
    @Test func theOtherSide() { let (l, e, _) = session(); l.toggle(); l.turn(); #expect(e.sides == [false, true] && l.front) }
}
