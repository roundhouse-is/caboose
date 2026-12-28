import Foundation
import Testing
@testable import Caboose

/// The bars of Live. The loudness in `live-wave.json` was measured in spoken sentences and in noise, one number for 40 ms.
@Suite struct LiveWaveTests {
    private static let states: [(String, WaveState)] = [("you", .you), ("think", .think), ("caboose", .caboose), ("off", .off)]
    private let quiet = [Double](repeating: 0, count: 300)
    private func levels(_ group: String) throws -> [String: [Double]] {
        try #require(vectors("live-wave")[group]?.fields).reduce(into: [:]) { $0[$1.key] = ($1.value.items ?? []).compactMap(\.double) }
    }
    /// The pictures of `loud`, one every 40 ms.
    private func play(_ loud: [Double], _ state: WaveState = .you, small: Bool = false, still: Bool = false, wave: LiveWave = LiveWave(), from: Double = 100) -> [WaveLook] {
        loud.enumerated().map { i, l in
            let t = from + Double(i) * 0.04
            wave.hear(t, l, state)
            return wave.look(t, small: small, still: still)
        }
    }
    private func each<T>(_ l: WaveLook, _ take: (ArraySlice<WaveLook.Box>) -> T) -> [T] {
        let k = l.boxes.count / LiveWave.bars
        return (0..<LiveWave.bars).map { take(l.boxes[($0 * k)..<(($0 + 1) * k)]) }
    }
    /// The height of each bar, both halves together.
    private func heights(_ l: WaveLook) -> [Double] { each(l) { $0.reduce(0) { $0 + $1.h } } }
    private func middles(_ l: WaveLook) -> [Double] { each(l) { b in (b.map(\.y).min()! + b.map { $0.y + $0.h }.max()!) / 2 } }

    @Test func bothPhonesShowTheSame() throws {
        for c in try #require(vectors("live-wave")["cases"]?.items) {
            let name = try #require(c["name"]?.text), wave = LiveWave()
            let small = c["bars"]?.count == LiveWave.small, still = c["still"]?.flag == true
            var looks = try #require(c["looks"]?.items)[...]
            for h in try #require(c["heard"]?.items) {
                let h = try #require(h.items), t = try #require(h[0].double), state = try #require(Self.states.first { $0.0 == h[2].text }).1
                wave.hear(t, try #require(h[1].double), state)
                guard let want = looks.first, want["t"]?.double == t else { continue }
                looks.removeFirst()
                let got = wave.look(t, small: small, still: still)
                for (what, a) in [("ring", got.ring), ("level", got.level), ("turn", got.turn)] {
                    let w = try #require(want[what]?.double)
                    #expect(abs(a - w) < 0.01, "\(name) at \(t): \(what)")
                }
                let boxes = try #require(want["boxes"]?.items).map { ($0.items ?? []).compactMap(\.double) }
                try #require(boxes.count == got.boxes.count, "\(name) at \(t)")
                for (i, (w, g)) in zip(boxes, got.boxes).enumerated() {
                    #expect(zip([g.x, g.y, g.w, g.h], w).allSatisfy { abs($0 - $1) < 0.05 }, "\(name) at \(t): box \(i) is \(g), not \(w)")
                }
            }
            #expect(looks.isEmpty, "\(name)")
        }
    }

    /// The owner saw a cone: every bar higher than the one before it.
    @Test func noStateIsARamp() throws {
        var all = Self.states.map { ("\($0.0), quiet", play(quiet, $0.1)) }
        for (k, l) in try levels("speech") { for s in [WaveState.you, .caboose] { all.append(("\(s), \(k)", play(Array((l + l + l + l).prefix(300)), s))) } }
        for (name, looks) in all {
            for (i, l) in looks.enumerated() {
                let h = heights(l), steps = zip(h.dropFirst(), h).map { $0 - $1 }
                var up = 0, down = 0, most = 0, even = 0, evens = 0
                for (a, b) in zip(steps, steps.dropFirst()) { even = abs(a) > 0.5 && abs(a - b) < 0.2 ? even + 1 : 0; evens = max(evens, even) }
                for s in steps { up = s > 0.2 ? up + 1 : 0; down = s < -0.2 ? down + 1 : 0; most = max(most, up, down) }
                #expect(evens < 3, "\(name), picture \(i): a ramp of even steps")
                #expect(most < 9, "\(name), picture \(i): a ramp of more than half the bars")
            }
        }
    }

    @Test func thinkingIsEqualDotsOnASwellThatNeverJumps() {
        let looks = play(quiet, .think)
        #expect(looks.allSatisfy { heights($0).allSatisfy { abs($0 - 6) < 1e-9 } })
        // 300 pictures are 12 s, so two ends of a swell of 4.5 s are among them.
        for (a, b) in zip(looks, looks.dropFirst()) { #expect(zip(middles(a), middles(b)).allSatisfy { abs($0 - $1) < 1 }, "a dot jumped") }
        #expect(looks.contains { middles($0).max()! > 9 })
    }

    @Test func aNewStateComesWithoutAJump() throws {
        let wave = LiveWave(), before = play(Array(try #require(levels("speech")["english loud"]).prefix(50)), wave: wave).last!, t = 100 + 49 * 0.04 + 0.001
        wave.hear(t, 0, .think)
        #expect(zip(heights(before), heights(wave.look(t))).allSatisfy { abs($0 - $1) < 3 })
    }

    @Test func silenceAndTheNoiseOfARoomGiveNoBars() throws {
        #expect(play(quiet).allSatisfy { $0.ring == 0 && heights($0).allSatisfy { $0 <= 8 } })
        // A steady sound is known in 0.8 s at the start, and in a second when a fan goes on later.
        let rooms = try levels("room"), calm = Array(try #require(rooms["-55 dB"]).prefix(100))
        for (k, l) in rooms { #expect((play(l).dropFirst(20) + play(calm + l).dropFirst(125)).allSatisfy { heights($0).allSatisfy { $0 <= 9 } }, "\(k)") }
    }

    /// Bars that are all as high as each other are a block, not a voice.
    @Test func theBarsOfALoudVoiceAreNotABlock() throws {
        for (k, l) in try levels("speech") where k.contains("loud") {
            let all = play(l).dropFirst(45).map { heights($0) }
            let steps = all.flatMap { h in zip(h, h.dropFirst()).map { abs($0 - $1) } }, high = all.flatMap(\.self)
            let step = steps.reduce(0, +) / Double(steps.count) / (high.reduce(0, +) / Double(high.count))
            #expect(step > 0.57, "\(k): two bars side by side differ by \(step) of the mean height")
        }
    }

    @Test func theVoicesDifferInShapeAndDirection() {
        let word = [Double](repeating: 0, count: 10) + [Double](repeating: 0.15, count: 5) + [Double](repeating: 0, count: 20)
        func middle(_ l: WaveLook) -> Double { let h = heights(l), low = h.min()!; return h.enumerated().reduce(0) { $0 + Double($1.offset) * ($1.element - low) } / h.reduce(0) { $0 + $1 - low } }
        let you = play(word), caboose = play(word, .caboose)
        #expect(you.last!.boxes.count == LiveWave.bars && caboose.last!.boxes.count == 2 * LiveWave.bars)
        #expect(caboose.last!.boxes.allSatisfy { $0.y >= 4 || $0.y + $0.h <= -4 }, "open in the middle")
        #expect(middle(you[34]) < middle(you[18]) - 3, "the person's word goes left")
        #expect(middle(caboose[34]) > middle(caboose[18]) + 3, "Caboose's word goes right")
    }

    @Test func withoutMotionThePictureStandsAndTellsTheState() throws {
        let talk = try #require(levels("speech")["english loud"])
        let kinds = Self.states.map { play($0.1 == .you ? quiet : talk, $0.1, still: true) } + [Array(play(talk, still: true).dropFirst(20))]
        for k in kinds { #expect(k.allSatisfy { $0.boxes == k[0].boxes }, "one picture for one state") }
        for i in kinds.indices { for j in kinds.indices where i < j { #expect(kinds[i][0].boxes != kinds[j][0].boxes, "every state has its own") } }
    }

    @Test func theWaveStaysInsideItsRing() {
        let loud = [Double](repeating: 1, count: 80)
        for small in [false, true] { for (name, s) in Self.states { for l in play(loud, s, small: small) + play(loud, s, small: small, still: true) {
            #expect(l.boxes.allSatisfy { hypot(max(abs($0.x), abs($0.x + $0.w)), max(abs($0.y), abs($0.y + $0.h))) < 84.8 }, "\(name)")
        } } }
    }

    @Test func afterAPauseOfThePicturesItStartsAnew() {
        let wave = LiveWave()
        _ = play([Double](repeating: 0.3, count: 50), wave: wave)
        #expect(heights(play([0], wave: wave, from: 200)[0]).allSatisfy { $0 <= 8 })
    }

    @Test func cabooseIsShownAlsoWhileTheMicrophoneIsOff() {
        #expect(WaveState.of(.speaking, muted: true) == .caboose)
        #expect(WaveState.of(.listening, muted: true) == .off)
        #expect(WaveState.of(.fault, muted: false) == .off)
        #expect(WaveState.of(.starting, muted: false) == .think)
        #expect(WaveState.of(.listening, muted: false) == .you)
    }
}
