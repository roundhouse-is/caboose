import Foundation

/// What the turntable shows: the person's turn to speak, the wait for an answer, Caboose's voice, or a microphone that is off.
nonisolated enum WaveState {
    case you, think, caboose, off
    /// Degrees a second.
    fileprivate var spin: Double { switch self { case .you, .caboose: 15; case .think: 60; case .off: 0 } }

    /// Caboose is heard also while the microphone is off.
    static func of(_ phase: LiveModel.Phase, muted: Bool) -> WaveState {
        switch phase {
        case .speaking: .caboose
        case .fault: .off
        case .thinking, .starting: muted ? .off : .think
        case .idle, .listening: muted ? .off : .you
        }
    }
}

/// One picture on a turntable of 280 points across with its middle at 0, 0.
nonisolated struct WaveLook: Equatable {
    /// One box of a bar. `round` is not set for a piece of one line.
    struct Box: Equatable { let x, y, w, h: Double; var red = false, round = true }
    let boxes: [Box]
    /// 0 to 1.
    let ring, level: Double
    /// Degrees.
    let turn: Double
}

/// The bars of Live: the last two seconds of the loudness that is heard run through them. It knows no clock and no screen, so the same
/// loudness and times give the same picture on both phones: `live-wave.json` holds both to it.
nonisolated final class LiveWave {
    /// `flat` turns a bar into a piece of one line, `gap` opens it in the middle.
    private struct Bar { var h: Double, y = 0.0, flat = 0.0, gap = 0.0 }
    private typealias Pose = (bars: [Bar], ring: Double)

    static let bars = 15
    /// For a turntable that is less than `smallUnder` points across.
    static let small = 9, smallUnder = 170.0
    /// Seconds from one bar to the next. A bar shows the mean of its own time.
    static let slot = 0.12
    /// Seconds from one state to the next, and those without a picture after which it starts anew.
    private static let blend = 0.3, pause = 0.5, keep = 2.2
    /// dBFS of the lowest and the highest bar. How loud somebody speaks is measured in decibels, so a soft voice is seen too; the
    /// syllables under the peak are not, so that they differ. With decibels alone a voice was a block of equal bars.
    private static let floor = -48.0, top = -12.0, silent = -100.0, power = 1.8
    /// Decibels a second that the peak falls, and those over the floor in which a bar grows out of the dots.
    private static let fall = 4.0, edge = 3.0
    /// The least decibels between the two, in a loud room.
    private static let span = 12.0
    /// So many times louder than the quietest part of the last 3 s is a voice, as in `Ear`. What is less is the room.
    private static let over = 2.2, roomSlots = 25, known = 8
    /// So many parts in a row, the loudest less than `steady` times the quietest, are a steady sound: more once a voice may be among them, for a
    /// long vowel is steady too.
    private static let even = 3, evenLater = 5, steady = 1.3
    /// With the loudest part more than `wide` times the quietest there is a voice among them. The room is at least `under` times below it.
    private static let wide = 5.0, under = 10.0
    /// Seconds of one breath in quiet, and of one swell while it thinks.
    private static let breath = 4.0, wave = 4.5, swell = 11.0
    private static let dot = 6.0, line = 3.0, open = 9.0, openMore = 5.0
    /// A voice that stands still, the newest part first.
    private static let still = [0.43, 0.01, 0.01, 0.01, 0.01, 0.62, 0.31, 0.18, 0.42, 0.43, 0.89, 0.28, 0.43, 0.24, 0.77]

    /// `peak` is the loudest part so far, in dBFS. It falls slowly, so it follows the voice and not the syllable.
    private var heard: [(at: Double, loud: Double, peak: Double)] = []
    private var state = WaveState.you
    private var since = 0.0
    /// What was shown when the state changed, for each number of bars.
    private var before: [Int: Pose] = [:]
    private var turn = 0.0
    /// The person's side of the talk, one loudness for each `slot`: the quietest of them is the room.
    private var room: [Double] = []
    private var slotAt = 0.0
    private var floor = LiveWave.floor

    /// From time `at` on, in seconds, `loud` is heard: the root mean square of the sound, 1 for full scale.
    func hear(_ at: Double, _ loud: Double, _ now: WaveState) {
        let last = heard.last?.at
        if let last, at <= last { return }
        if let last, at - last <= Self.pause {
            let dt = at - last
            turn = (turn + dt * state.spin).truncatingRemainder(dividingBy: 360)
            floor = Self.mix(floor, max(Self.floor, quiet()), min(1, dt / Self.blend))
            if now != state {
                before = [Self.bars: pose(at, Self.bars), Self.small: pose(at, Self.small)]
                state = now; since = at; slotAt = at
            }
        } else { heard = []; before = [:]; state = now; since = at; slotAt = at }
        var peak = at > since ? Self.db(mean(at - Self.slot, at)) : Self.silent
        if at > since, let last = heard.last { peak = max(peak, last.peak - Self.fall * (at - last.at)) }
        heard.append((at, loud, peak))
        while heard.count > 1, heard[1].at < at - Self.keep { heard.removeFirst() }
        if now != .you || loud <= 0 { slotAt = at } else if at - slotAt >= Self.slot {
            room.append(mean(slotAt, at)); slotAt = at
            if room.count > Self.roomSlots { room.removeFirst() }
        }
    }

    /// dBFS under which a sound is the room. Sound that stays as loud as it was is the room at once. Between words that go up and down it is
    /// the quietest part, but never near the voice: somebody who starts at once and does not stop would be the room, and all bars alike.
    private func quiet() -> Double {
        let n = room.count < Self.known ? Self.even : Self.evenLater, now = room.suffix(n)
        if now.count == n, let low = now.min(), let high = now.max(), high < low * Self.steady { return Self.db(low * Self.over) }
        guard let low = room.min(), let high = room.max() else { return Self.floor }
        if high > low * Self.wide { return min(Self.db(low * Self.over), Self.db(high / Self.under)) }
        return room.count >= Self.known ? Self.db(low * Self.over) : Self.floor
    }

    /// The picture at time `at`, not before the last `hear`. With motion off (`still`) it changes only when somebody starts or stops.
    func look(_ at: Double, small: Bool = false, still: Bool = false) -> WaveLook {
        let n = small ? Self.small : Self.bars, p = still ? (stillBars(at, n), 0) : pose(at, n)
        return WaveLook(boxes: Self.boxes(p.0), ring: p.1, level: state == .you || state == .caboose ? loud(at) : 0, turn: still ? 0 : turn)
    }

    private func mean(_ from: Double, _ to: Double) -> Double {
        var sum = 0.0
        for i in heard.indices {
            let a = max(heard[i].at, from, since), b = i + 1 < heard.count ? min(heard[i + 1].at, to) : to
            if b > a { sum += (b - a) * heard[i].loud }
        }
        return sum / (to - from)
    }
    private func loud(_ at: Double) -> Double {
        guard at > since else { return 0 }
        let r = Self.db(mean(at - Self.slot, at)), f = state == .you ? floor : Self.floor
        guard r > f else { return 0 }
        let peak = max(r, heard.last { $0.at <= at }?.peak ?? r)
        return min(1, (peak - f) / max(Self.span, Self.top - f)) * pow(10, (r - peak) / 20 * Self.power) * min(1, (r - f) / Self.edge)
    }

    private func pose(_ at: Double, _ n: Int) -> Pose {
        let bars = (0..<n).map { i in
            switch state {
            case .you: Bar(h: max(6.5 - 1.5 * cos(2 * .pi * at / Self.breath), Self.tall(loud(at - Double(n - 1 - i) * Self.slot))))
            case .think: Bar(h: Self.dot, y: Self.swell * sin(2 * .pi * (at / Self.wave - Double(i) / Double(n))))
            case .caboose: Bar(h: Self.tall(loud(at - Double(i) * Self.slot)) + Self.openMore, gap: Self.open)
            case .off: Bar(h: Self.line, flat: 1)
            }
        }
        let ring = state == .you || state == .caboose ? min(1, (0..<5).reduce(0) { $0 + loud(at - Double($1) * Self.slot) } / 5 * 1.5) : 0
        let k = min(1, (at - since) / Self.blend)
        guard let was = before[n], k < 1 else { return (bars, ring) }
        func m(_ a: Double, _ b: Double) -> Double { Self.mix(a, b, k) }
        return (zip(was.bars, bars).map { Bar(h: m($0.h, $1.h), y: m($0.y, $1.y), flat: m($0.flat, $1.flat), gap: m($0.gap, $1.gap)) }, m(was.ring, ring))
    }

    private func stillBars(_ at: Double, _ n: Int) -> [Bar] {
        let talks = (0..<Self.bars).count { loud(at - Double($0) * Self.slot) > 0 } >= 3
        return (0..<n).map { i in
            switch state {
            case .you: Bar(h: talks ? Self.tall(Self.still[n - 1 - i]) : Self.dot)
            case .think: Bar(h: Self.dot, y: -Self.swell * sin(2 * .pi * Double(i) / Double(n)))
            case .caboose: Bar(h: Self.tall(Self.still[i]) + Self.openMore, gap: Self.open)
            case .off: Bar(h: Self.line, flat: 1)
            }
        }
    }

    private static func boxes(_ bars: [Bar]) -> [WaveLook.Box] {
        let n = bars.count, small = n < Self.bars, step = small ? 15.0 : 9.0
        return bars.enumerated().flatMap { i, b -> [WaveLook.Box] in
            // Low bars would be too low for their width on a small turntable.
            let h = small ? b.h + 0.3 * max(0, 12 - b.h) * (1 - b.flat) : b.h
            let w = mix(small ? 9 : 5, step + 0.4, b.flat), x = (Double(i) - Double(n - 1) / 2) * step - w / 2
            let red = i % 2 == 1 && b.flat <= 0.5
            guard b.gap > 0.5 else { return [.init(x: x, y: b.y - h / 2, w: w, h: h, red: red, round: b.flat <= 0.5)] }
            let o = b.gap * (small ? 1.5 : 1) / 2
            return [.init(x: x, y: b.y - h / 2 - o, w: w, h: h / 2, red: red), .init(x: x, y: b.y + o, w: w, h: h / 2, red: red)]
        }
    }
    private static func tall(_ loud: Double) -> Double { 5 + 71 * loud }
    private static func db(_ r: Double) -> Double { 20 * log10(max(r, 1e-5)) }
    private static func mix(_ a: Double, _ b: Double, _ k: Double) -> Double { a + (b - a) * k }
}
