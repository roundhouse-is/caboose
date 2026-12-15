import AVFoundation

/// The one player for the sound that is kept in chats. It goes on in the background and with the screen off, shows on the Lock Screen and
/// obeys the buttons of a headset. A file that is still being made is played as far as it is made, and opened again when more is there.
@Observable final class AudioPlayer {
    /// The entry whose sound is loaded.
    private(set) var entry: UUID?
    private(set) var playing = false
    /// It played to the end of what was made and waits for the next part.
    private(set) var waits = false
    private(set) var speed = 1.0
    @ObservationIgnored private var player: AVAudioPlayer?
    @ObservationIgnored private var url: URL?
    @ObservationIgnored private var title = ""
    /// How long the file is now, and whether more is coming.
    @ObservationIgnored private var made: () -> (seconds: Double, more: Bool) = { (0, false) }
    @ObservationIgnored private var ends = Ends()
    /// What the Lock Screen and a headset reach while this plays, see `Remote`.
    @ObservationIgnored private var token = 0

    /// Where it is now, in seconds.
    var time: Double { player?.currentTime ?? 0 }

    /// Plays the file of `entry` from `from`, or from where it stood when it is the one that is loaded.
    func play(_ entry: UUID, _ url: URL, title: String, from: Double? = nil, made: @escaping () -> (seconds: Double, more: Bool)) {
        if self.entry == entry, player != nil { if let from { seek(from) }; resume(); return }
        stop()
        self.entry = entry; self.url = url; self.title = title; self.made = made
        guard open(at: from ?? 0) else { self.entry = nil; return }
        resume()
    }
    func resume() {
        guard let p = player else { return }
        if !p.isPlaying, p.duration - p.currentTime < 0.05 {
            // At the end: a file that grew goes on, one that is whole starts again.
            if made().seconds > p.duration + 0.05 { guard open(at: p.duration) else { return } } else if made().more { waits = true; playing = true; told(); return } else { player?.currentTime = 0 }
        }
        Remote.listen()
        token = Remote.shared.take(.init(play: { [weak self] in self?.resume() }, pause: { [weak self] in self?.pause() }, stop: { [weak self] in self?.stop() },
                                         playing: { [weak self] in self?.playing == true }, seek: { [weak self] in self?.seek($0) }, time: { [weak self] in self?.time ?? 0 }))
        player?.rate = Float(speed)
        playing = player?.play() == true
        waits = false
        told()
    }
    func pause() {
        player?.pause()
        playing = false; waits = false
        told()
    }
    func toggle() { playing ? pause() : resume() }
    func seek(_ to: Double) {
        guard let p = player else { return }
        let t = max(0, min(to, made().seconds))
        // The file on the screen may be longer than the one that is open.
        if t > p.duration - 0.05, made().seconds > p.duration + 0.05 {
            let was = playing
            guard open(at: t) else { return }
            if was { player?.rate = Float(speed); _ = player?.play() }
        } else { p.currentTime = t }
        told()
    }
    func faster(_ s: Double) {
        speed = s
        player?.rate = Float(s)
        told()
    }
    func stop() {
        player?.stop(); player = nil
        entry = nil; playing = false; waits = false
        Remote.shared.leave(token)
    }
    /// The file of `entry` is another one now, with the same sound. What is open plays on, and what follows is read from `url`.
    func moved(_ entry: UUID, to url: URL) { if entry == self.entry { self.url = url } }
    /// A part was added to the file of `entry`. A player that waited for it goes on.
    func grew(_ entry: UUID) {
        guard entry == self.entry, let p = player else { return }
        if waits {
            if made().seconds > p.duration + 0.05, open(at: p.duration) {
                player?.rate = Float(speed); playing = player?.play() == true; waits = false
            } else if !made().more { waits = false; playing = false }
        }
        told()
    }

    private func open(at: Double) -> Bool {
        guard let url, let p = try? AVAudioPlayer(contentsOf: url) else { return false }
        p.enableRate = true; p.delegate = ends
        ends.ended = { [weak self] in self?.ended($0) }
        p.prepareToPlay()
        p.currentTime = min(at, p.duration)
        player?.stop()
        player = p
        return true
    }
    private func ended(_ id: ObjectIdentifier) {
        guard let p = player, ObjectIdentifier(p) == id else { return }
        // More was made while this part played.
        if made().seconds > p.duration + 0.05, open(at: p.duration) { player?.rate = Float(speed); playing = player?.play() == true; told(); return }
        if made().more { waits = true; told(); return }
        playing = false; waits = false
        player?.currentTime = 0
        told()
    }

    /// The Lock Screen and Control Center.
    private func told() {
        guard entry != nil else { return }
        Remote.shared.show(token, title: title, length: made().seconds, at: time, rate: playing && !waits ? speed : 0)
    }
}

/// The end of a file, from a player that calls on its own thread.
private final class Ends: NSObject, AVAudioPlayerDelegate {
    var ended: (ObjectIdentifier) -> Void = { _ in }
    nonisolated func audioPlayerDidFinishPlaying(_ player: AVAudioPlayer, successfully flag: Bool) {
        let id = ObjectIdentifier(player)
        Task { @MainActor in self.ended(id) }
    }
}
