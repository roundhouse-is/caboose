import AVFoundation
import MediaPlayer

/// What the Lock Screen, Control Center and the buttons of a headset reach: the one thing that plays now, a card of the chat or Read aloud.
/// It also hears what iOS says about other sound: a call or another app pauses it, and it goes on when iOS says that it may. A headset that
/// is pulled out pauses it, so that it does not go on out loud.
final class Remote {
    struct Owner {
        var play: () -> Void, pause: () -> Void, stop: () -> Void
        var playing: () -> Bool
        /// Nil for what cannot be moved in, such as an answer that is read part by part.
        var seek: ((Double) -> Void)?
        var time: () -> Double = { 0 }
    }
    static let shared = Remote()
    static let skip = 15.0
    private var owner: Owner?, token = 0, ready = false, cut = false

    /// Plays as iOS plays a podcast, also while the iPhone is set to silent and with the screen off. For a tap that plays at once, so nothing
    /// waits for it: a stall leaves the sound under the way it was set before.
    static func listen() { AudioSession.soon(.listen) }

    /// Makes `o` the one that the buttons reach. The number lets it show itself and leave, and nothing that came after it.
    func take(_ o: Owner) -> Int {
        setUp()
        token += 1; owner = o; cut = false
        let c = MPRemoteCommandCenter.shared(), moves = o.seek != nil
        for m in [c.changePlaybackPositionCommand, c.skipForwardCommand, c.skipBackwardCommand] { m.isEnabled = moves }
        return token
    }
    func show(_ t: Int, title: String, length: Double? = nil, at: Double = 0, rate: Double) {
        guard t == token, owner != nil else { return }
        var info: [String: Any] = [MPMediaItemPropertyTitle: title, MPMediaItemPropertyArtist: "Caboose", MPNowPlayingInfoPropertyPlaybackRate: rate, MPNowPlayingInfoPropertyDefaultPlaybackRate: 1.0]
        if let length { info[MPMediaItemPropertyPlaybackDuration] = length; info[MPNowPlayingInfoPropertyElapsedPlaybackTime] = at }
        MPNowPlayingInfoCenter.default().nowPlayingInfo = info
    }
    func leave(_ t: Int) {
        guard t == token else { return }
        owner = nil; cut = false
        MPNowPlayingInfoCenter.default().nowPlayingInfo = nil
    }

    private func setUp() {
        guard !ready else { return }
        ready = true
        let c = MPRemoteCommandCenter.shared()
        c.playCommand.addTarget { [weak self] _ in self?.owner?.play(); return .success }
        c.pauseCommand.addTarget { [weak self] _ in self?.owner?.pause(); return .success }
        c.stopCommand.addTarget { [weak self] _ in self?.owner?.stop(); return .success }
        c.togglePlayPauseCommand.addTarget { [weak self] _ in
            guard let o = self?.owner else { return .noActionableNowPlayingItem }
            o.playing() ? o.pause() : o.play(); return .success
        }
        c.changePlaybackPositionCommand.addTarget { [weak self] e in
            guard let e = e as? MPChangePlaybackPositionCommandEvent, let seek = self?.owner?.seek else { return .commandFailed }
            seek(e.positionTime); return .success
        }
        c.skipForwardCommand.preferredIntervals = [NSNumber(value: Self.skip)]
        c.skipBackwardCommand.preferredIntervals = [NSNumber(value: Self.skip)]
        c.skipForwardCommand.addTarget { [weak self] _ in self?.skip(Self.skip) ?? .commandFailed }
        c.skipBackwardCommand.addTarget { [weak self] _ in self?.skip(-Self.skip) ?? .commandFailed }
        let all = NotificationCenter.default
        all.addObserver(forName: AVAudioSession.interruptionNotification, object: nil, queue: .main) { [weak self] n in
            let kind = (n.userInfo?[AVAudioSessionInterruptionTypeKey] as? UInt).flatMap(AVAudioSession.InterruptionType.init)
            let options = AVAudioSession.InterruptionOptions(rawValue: n.userInfo?[AVAudioSessionInterruptionOptionKey] as? UInt ?? 0)
            MainActor.assumeIsolated { self?.interrupted(kind, resumes: options.contains(.shouldResume)) }
        }
        all.addObserver(forName: AVAudioSession.routeChangeNotification, object: nil, queue: .main) { [weak self] n in
            let why = (n.userInfo?[AVAudioSessionRouteChangeReasonKey] as? UInt).flatMap(AVAudioSession.RouteChangeReason.init)
            if why == .oldDeviceUnavailable { MainActor.assumeIsolated { self?.owner?.pause() } }
        }
    }
    private func skip(_ by: Double) -> MPRemoteCommandHandlerStatus {
        guard let o = owner, let seek = o.seek else { return .commandFailed }
        seek(o.time() + by); return .success
    }
    private func interrupted(_ kind: AVAudioSession.InterruptionType?, resumes: Bool) {
        guard let o = owner else { return }
        switch kind {
        case .began: if o.playing() { cut = true; o.pause() }
        case .ended: if cut, resumes { o.play() }; cut = false
        default: break
        }
    }
}

/// The audio session of iOS. Its calls are synchronous and go to the media server of iOS, which can hold them for seconds on a busy iPhone. So
/// they leave from a queue of their own, in order, and never hold the screen. Who waits for one waits `within`, then gets `stalled`.
nonisolated enum AudioSession {
    enum Use: Sendable {
        /// Speech and podcasts, also while the iPhone is set to silent.
        case listen
        /// The microphone, with the answer on the loudspeaker.
        case record
        /// The microphone and the answer at once, with the echo of the loudspeaker taken out.
        case call
    }
    static let stalled = ToolFault("The sound of this iPhone did not start in time. Try again.")
    static let queue = DispatchQueue(label: "is.roundhouse.caboose.audio", qos: .userInitiated)

    /// Sets it up for `use` and starts it. What iOS throws when it refuses, `stalled` when it does not answer.
    static func start(_ use: Use, within: Duration = .seconds(10)) async throws {
        try await Patience.off(queue, within: within, stalled: stalled) { try set(use) }
    }
    static func soon(_ use: Use) { queue.async { try? set(use) } }
    /// Lets other apps play on. Nothing waits for it.
    static func stop() { queue.async { try? AVAudioSession.sharedInstance().setActive(false, options: .notifyOthersOnDeactivation) } }
    private static func set(_ use: Use) throws {
        let s = AVAudioSession.sharedInstance()
        switch use {
        case .listen: try s.setCategory(.playback, mode: .spokenAudio)
        case .record: try s.setCategory(.playAndRecord, mode: .default, options: [.defaultToSpeaker, .allowBluetoothHFP])
        case .call: try s.setCategory(.playAndRecord, mode: .voiceChat, options: [.defaultToSpeaker, .allowBluetoothHFP])
        }
        try s.setActive(true)
    }
}
