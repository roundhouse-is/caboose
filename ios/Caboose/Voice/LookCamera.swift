import AVFoundation
import UIKit

/// What takes the pictures. A test and a simulator have one of their own.
protocol LookEye: AnyObject {
    func start(front: Bool)
    func stop()
    /// One picture, ready to be sent. Nil when there was none.
    func take() async -> Data?
    /// Called when the camera stops by itself.
    var failed: () -> Void { get set }
}

/// The camera in one Live session. The only copy of a picture is the one that waits here and the one in the request: both are in memory
/// and dropped on every way that closes the camera.
@Observable final class LookSession {
    enum May { case ask, no, yes }
    private(set) var state = LiveLook()
    /// Something that is said once, for a few seconds.
    private(set) var line: String?
    /// The sheet that explains it is open.
    var asks = false
    /// iOS was told no.
    private(set) var refused = false
    /// Not now. It is not offered again in this session.
    private(set) var declined = false
    private(set) var front = false
    @ObservationIgnored let eye: any LookEye
    @ObservationIgnored private let now: () -> Date
    @ObservationIgnored private let may: () -> May
    @ObservationIgnored private let ask: () async -> Bool
    @ObservationIgnored private var held: Task<Data?, Never>?
    @ObservationIgnored private var fades: Task<Void, Never>?
    /// How long a line about the camera stays, long enough to read in Live.
    private static let shown = Duration.seconds(6)

    init(_ eye: any LookEye = LookSession.eye, now: @escaping () -> Date = { .now }, may: @escaping () -> May = { LookSession.allowed() }, ask: @escaping () async -> Bool = { await LookSession.request() }) {
        self.eye = eye; self.now = now; self.may = may; self.ask = ask
        eye.failed = { [weak self] in self?.broke() }
    }
    static var eye: any LookEye {
        #if DEBUG
        if let still = Debug.camera { return still }
        #endif
        return LookCamera()
    }
    static func allowed() -> May {
        #if DEBUG
        if Debug.camera != nil { return Debug.cameraAsked ? .yes : .ask }
        #endif
        return switch AVCaptureDevice.authorizationStatus(for: .video) { case .authorized: .yes; case .notDetermined: .ask; default: .no }
    }

    static func request() async -> Bool {
        #if DEBUG
        if Debug.camera != nil { Debug.cameraAsked = true; return true }
        #endif
        return await AVCaptureDevice.requestAccess(for: .video)
    }

    /// The round button.
    func toggle() {
        if state.camera { return off() }
        switch may() { case .yes: on(); case .ask: asks = true; case .no: refuse() }
    }
    func accept() async {
        asks = false
        if await ask() { on() } else { refuse() }
    }
    func decline() { asks = false; declined = true }
    private func refuse() { refused = true }
    private func on() { refused = false; state = .on(now(), sent: state.sent); eye.start(front: front) }
    func off() {
        guard state.camera else { return }
        state.off(); drop()
    }
    private func drop() { held?.cancel(); held = nil; eye.stop() }
    func turn() { front.toggle(); if state.camera { eye.start(front: front) } }
    func every(_ on: Bool) { state.every(on) }

    /// Takes one now and keeps it for the next words. Another tap takes its place.
    func look() {
        guard state.look(now()) else { return }
        let t = Task { [eye] in await eye.take() }
        held = t
        Task { if await t.value == nil, held == t { held = nil; state.taken = nil; say("Camera unavailable") } }
    }
    /// When somebody has spoken: the one picture that goes with it, or nil.
    func take() async -> Data? {
        let fresh = state.takes, waiting = held
        guard fresh || state.usable(now()) else { return nil }
        state.begin(now()); held = nil
        var d = fresh ? await eye.take() : nil
        if d == nil { d = await waiting?.value }
        guard state.camera else { return nil }
        if d == nil { state.end(sent: false); say("Camera unavailable") }
        return d
    }
    /// The server has read the request, or there was none.
    func sent(_ yes: Bool) { state.end(sent: yes) }

    func tick() {
        switch state.tick(now()) {
        case .lost: held = nil; say("That picture got lost. It was not sent.")
        case .idle: drop(); say(state.idleLine)
        case nil: break
        }
    }
    private func broke() { if state.camera { off(); say("Camera unavailable") } }
    private func say(_ text: String) {
        line = text; fades?.cancel()
        fades = Task { try? await Task.sleep(for: Self.shown); if !Task.isCancelled { line = nil } }
    }
}

/// The camera of the iPhone. Everything about the session happens on `queue`, so a stop never overtakes a start.
nonisolated final class LookCamera: NSObject, LookEye, AVCapturePhotoCaptureDelegate, @unchecked Sendable {
    let session = AVCaptureSession()
    /// What the screen shows of it.
    @MainActor let layer: AVCaptureVideoPreviewLayer
    @MainActor private var turner: AVCaptureDevice.RotationCoordinator?, turns: NSKeyValueObservation?
    @MainActor var failed: () -> Void = {}
    private let queue = DispatchQueue(label: "is.roundhouse.caboose.camera"), out = AVCapturePhotoOutput()
    /// Only on `queue`.
    private var waiting: [Int64: CheckedContinuation<Data?, Never>] = [:]
    private var ears: [any NSObjectProtocol] = []

    @MainActor override init() {
        layer = AVCaptureVideoPreviewLayer(session: session); layer.videoGravity = .resizeAspectFill
        super.init()
        // Or it may change the sound of Live.
        session.automaticallyConfiguresApplicationAudioSession = false
        for n in [AVCaptureSession.runtimeErrorNotification, AVCaptureSession.wasInterruptedNotification] {
            ears.append(NotificationCenter.default.addObserver(forName: n, object: session, queue: .main) { [weak self] _ in MainActor.assumeIsolated { self?.failed() } })
        }
    }
    deinit { ears.forEach(NotificationCenter.default.removeObserver) }

    @MainActor func start(front: Bool) {
        queue.async { [self] in
            let side = AVCaptureDevice.default(.builtInWideAngleCamera, for: .video, position: front ? .front : .back)
            guard let camera = side ?? .default(for: .video), let input = try? AVCaptureDeviceInput(device: camera) else { return lost() }
            session.beginConfiguration()
            session.inputs.forEach(session.removeInput)
            session.sessionPreset = .photo
            let fits = session.canAddInput(input)
            if fits { session.addInput(input) }
            if session.outputs.isEmpty, session.canAddOutput(out) { session.addOutput(out) }
            session.commitConfiguration()
            guard fits, !session.outputs.isEmpty else { return lost() }
            nonisolated(unsafe) let now = camera
            Task { @MainActor in upright(now) }
            if !session.isRunning { session.startRunning() }
        }
    }
    @MainActor private func upright(_ camera: AVCaptureDevice) {
        let t = AVCaptureDevice.RotationCoordinator(device: camera, previewLayer: layer)
        turner = t
        turns = t.observe(\.videoRotationAngleForHorizonLevelPreview, options: [.initial, .new]) { @Sendable [weak self] t, _ in
            let angle = t.videoRotationAngleForHorizonLevelPreview
            Task { @MainActor in if let line = self?.layer.connection, line.isVideoRotationAngleSupported(angle) { line.videoRotationAngle = angle } }
        }
    }
    @MainActor func stop() {
        queue.async { [self] in
            if session.isRunning { session.stopRunning() }
            waiting.values.forEach { $0.resume(returning: nil) }
            waiting = [:]
        }
    }
    private func lost() { Task { @MainActor in failed() } }

    @MainActor func take() async -> Data? {
        let angle = turner?.videoRotationAngleForHorizonLevelCapture
        let raw: Data? = await withCheckedContinuation { (c: CheckedContinuation<Data?, Never>) in
            queue.async { [self] in
                guard session.isRunning, let line = out.connection(with: .video), line.isActive else { return c.resume(returning: nil) }
                if let angle, line.isVideoRotationAngleSupported(angle) { line.videoRotationAngle = angle }
                let s = AVCapturePhotoSettings(format: [AVVideoCodecKey: AVVideoCodecType.jpeg]), id = s.uniqueID
                s.photoQualityPrioritization = .speed
                // The lamp says it. A click each time somebody speaks would get into the talk.
                if out.isShutterSoundSuppressionSupported { s.isShutterSoundSuppressionEnabled = true }
                waiting[id] = c
                out.capturePhoto(with: s, delegate: self)
                queue.asyncAfter(deadline: .now() + 4) { [self] in give(id, nil) }
            }
        }
        guard let raw else { return nil }
        return await Frame.of(raw)
    }
    private func give(_ id: Int64, _ d: Data?) { waiting.removeValue(forKey: id)?.resume(returning: d) }
    func photoOutput(_ output: AVCapturePhotoOutput, didFinishProcessingPhoto photo: AVCapturePhoto, error: (any Error)?) {
        let id = photo.resolvedSettings.uniqueID, d = error == nil ? photo.fileDataRepresentation() : nil
        queue.async { [self] in give(id, d) }
    }
}

#if DEBUG
/// One picture from a file in place of the camera, which a simulator does not have.
final class LookStill: LookEye {
    let picture: Data
    var failed: () -> Void = {}
    init(_ picture: Data) { self.picture = picture }
    func start(front: Bool) {}
    func stop() {}
    func take() async -> Data? { await Frame.of(picture) }
}
#endif
