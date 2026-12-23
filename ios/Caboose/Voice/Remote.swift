import AVFoundation
import MediaPlayer

private nonisolated final class RemoteCommandState: @unchecked Sendable {
    private let lock = NSLock()
    private var hasOwner = false, seeks = false
    func set(has: Bool, seeks: Bool) { lock.withLock { hasOwner = has; self.seeks = seeks } }
    var value: (has: Bool, seeks: Bool) { lock.withLock { (hasOwner, seeks) } }
}

private nonisolated final class UnsafeBox<T>: @unchecked Sendable {
    let value: T
    init(_ value: T) { self.value = value }
}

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
    private let handlerState = RemoteCommandState()
    private var owner: Owner?, token = 0, ready = false, cut = false

    /// Plays as iOS plays a podcast, also while the iPhone is set to silent and with the screen off. For a tap that plays at once, so nothing
    /// waits for it: a stall leaves the sound under the way it was set before.
    static func listen() { AudioSession.soon(.listen) }

    /// Makes `o` the one that the buttons reach. The number lets it show itself and leave, and nothing that came after it.
    func take(_ o: Owner) -> Int {
        setUp()
        token += 1; owner = o; cut = false
        handlerState.set(has: true, seeks: o.seek != nil)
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
        owner = nil; cut = false; handlerState.set(has: false, seeks: false)
        MPNowPlayingInfoCenter.default().nowPlayingInfo = nil
    }

    private func setUp() {
        guard !ready else { return }
        ready = true
        let c = MPRemoteCommandCenter.shared(), state = handlerState
        c.playCommand.addTarget(handler: Self.commandHandler { [weak self] (_: MPRemoteCommandEvent) in self?.owner?.play() })
        c.pauseCommand.addTarget(handler: Self.commandHandler { [weak self] (_: MPRemoteCommandEvent) in self?.owner?.pause() })
        c.stopCommand.addTarget(handler: Self.commandHandler { [weak self] (_: MPRemoteCommandEvent) in self?.owner?.stop() })
        c.togglePlayPauseCommand.addTarget(handler: Self.commandHandler(
            status: { (_: MPRemoteCommandEvent) in state.value.has ? .success : .noActionableNowPlayingItem },
            work: { [weak self] (_: MPRemoteCommandEvent) in
                guard let o = self?.owner else { return }
                o.playing() ? o.pause() : o.play()
            }))
        c.changePlaybackPositionCommand.addTarget(handler: Self.commandHandler(
            status: { (e: MPRemoteCommandEvent) in e is MPChangePlaybackPositionCommandEvent && state.value.seeks ? .success : .commandFailed },
            work: { [weak self] (e: MPRemoteCommandEvent) in
                guard let e = e as? MPChangePlaybackPositionCommandEvent, let seek = self?.owner?.seek else { return }
                seek(e.positionTime)
            }))
        c.skipForwardCommand.preferredIntervals = [NSNumber(value: Self.skip)]
        c.skipBackwardCommand.preferredIntervals = [NSNumber(value: Self.skip)]
        c.skipForwardCommand.addTarget(handler: Self.commandHandler(
            status: { (_: MPRemoteCommandEvent) in state.value.seeks ? .success : .commandFailed },
            work: { [weak self] (_: MPRemoteCommandEvent) in _ = self?.skip(Self.skip) }))
        c.skipBackwardCommand.addTarget(handler: Self.commandHandler(
            status: { (_: MPRemoteCommandEvent) in state.value.seeks ? .success : .commandFailed },
            work: { [weak self] (_: MPRemoteCommandEvent) in _ = self?.skip(-Self.skip) }))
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
    /// MediaPlayer does not promise which thread calls a command handler, so the handler stays outside the actor.
    nonisolated static func commandHandler<Event>(
        status: @escaping @Sendable (Event) -> MPRemoteCommandHandlerStatus = { _ in .success },
        work: @escaping @MainActor @Sendable (Event) -> Void
    ) -> (Event) -> MPRemoteCommandHandlerStatus {
        { event in
            let result = status(event)
            guard result == .success else { return result }
            let box = UnsafeBox(event)
            Task { @MainActor in work(box.value) }
            return .success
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
