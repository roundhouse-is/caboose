import AVFoundation
import Foundation
import Speech

/// One recognition underway. Cancelling stops it; destroying gives its resources back.
nonisolated protocol SystemRun: AnyObject, Sendable {
    func cancel()
    func destroy()
}

nonisolated struct SystemEarTimeout: Error {}

/// The speech recognition of the iPhone, used where Parakeet cannot fit. SpeechAnalyzer with SpeechTranscriber where available,
/// else SFSpeechRecognizer. It takes whole recordings as buffers, keeps the sound out of the model's way, and is bounded like Parakeet.
enum SystemEar {
    nonisolated static let name = "Your phone's speech recognition (Apple)"
    nonisolated static let didNotHear = "Your phone's speech recognition did not hear that. Try again."
    nonisolated static let denied = "Caboose may not use your iPhone's speech recognition. Allow it in Settings."
    nonisolated static let goes = "Your voice goes to Apple."

    /// Whether this iPhone has a recognizer Caboose may use. It does not ask for permission here.
    static var available: Bool {
        #if DEBUG
        if Debug.systemEarNone { return false }
        if Debug.systemEarWords != nil { return true }
        #endif
        if SpeechTranscriber.isAvailable { return true }
        return SFSpeechRecognizer(locale: .current)?.isAvailable == true
    }

    /// The words of a WAV recording made by the app. Empty when nothing was said.
    static func hear(_ wav: Data) async throws -> String {
        #if DEBUG
        if let fake = Debug.systemEarWords { return EarWords.said(fake) }
        #endif
        let pcm = samples(wav)
        guard !pcm.isEmpty else { return "" }
        try await permission()
        let limit = EarLimits.hear(pcm.count)
        let plain: Start = { done in
            do { return try SpeechRun(pcm, done: done) }
            catch { done(.failure(error)); return EmptyRun() }
        }
        guard SpeechTranscriber.isAvailable else { return try await bounded(limit: limit, start: plain) }
        return try await asked(limit: limit, { await supportedTranscriberLocale() != nil }, yes: { AnalyzerRun(pcm, done: $0) }, no: plain)
    }

    typealias Start = @Sendable (@escaping @Sendable (Result<String, Error>) -> Void) -> any SystemRun

    /// Starts `yes` or `no` by what iOS answers. That question can hang as well, so it counts within the limit.
    nonisolated static func asked(limit: Double, _ ask: @escaping @Sendable () async -> Bool, yes: @escaping Start, no: @escaping Start) async throws -> String {
        try await bounded(limit: limit) { done in AskedRun(ask) { $0 ? yes(done) : no(done) } }
    }

    /// One recognition bounded by `limit` seconds. On timeout the recognizer is cancelled and destroyed, and the person is told.
    nonisolated static func bounded(limit: Double, start: @escaping @Sendable (@escaping @Sendable (Result<String, Error>) -> Void) -> any SystemRun) async throws -> String {
        let once = Once<String>(), box = RunBox()
        let queue = DispatchQueue(label: "is.roundhouse.caboose.ear.run", qos: .userInitiated)
        do {
            let text: String = try await withTaskCancellationHandler {
                try await withCheckedThrowingContinuation { (c: CheckedContinuation<String, Error>) in
                    once.wait(c)
                    DispatchQueue.global().asyncAfter(deadline: .now() + limit) {
                        if once.give(.failure(SystemEarTimeout())) { box.cancelDestroy() }
                    }
                    queue.async {
                        let run = start { result in queue.async { once.give(result) } }
                        box.set(run)
                    }
                }
            } onCancel: {
                once.give(.failure(CancellationError()))
                queue.async { box.cancelDestroy() }
            }
            box.destroy()
            return text
        } catch is CancellationError {
            if !Task.isCancelled { box.cancelDestroy() }
            throw CancellationError()
        } catch is SystemEarTimeout {
            box.cancelDestroy(); throw EarFault(text: didNotHear)
        } catch let e as EarFault {
            box.cancelDestroy(); throw e
        } catch {
            box.cancelDestroy(); throw EarFault(text: didNotHear)
        }
    }

    nonisolated static func speechAuthorization(_ done: @escaping @Sendable (Bool) -> Void) -> @Sendable (SFSpeechRecognizerAuthorizationStatus) -> Void {
        { status in done(status == .authorized) }
    }

    private nonisolated static func permission() async throws {
        let status = SFSpeechRecognizer.authorizationStatus()
        if status == .notDetermined {
            let ok: Bool = await withCheckedContinuation { c in
                SFSpeechRecognizer.requestAuthorization(Self.speechAuthorization { c.resume(returning: $0) })
            }
            if !ok { throw EarFault(text: denied) }
        } else if status != .authorized {
            throw EarFault(text: denied)
        }
    }

    private nonisolated static func supportedTranscriberLocale() async -> Locale? {
        await SpeechTranscriber.supportedLocale(equivalentTo: .current)
    }

    private static func samples(_ wav: Data) -> [Int16] {
        let bytes = [UInt8](wav)
        guard bytes.count > 44 else { return [] }
        let n = (bytes.count - 44) / 2
        var pcm = [Int16](repeating: 0, count: n)
        for i in 0..<n {
            let j = 44 + i * 2
            pcm[i] = Int16(bitPattern: UInt16(bytes[j]) | UInt16(bytes[j + 1]) << 8)
        }
        return pcm
    }

    nonisolated fileprivate static func buffers(_ pcm: [Int16], format: AVAudioFormat) throws -> [AVAudioPCMBuffer] {
        guard let source = AVAudioFormat(commonFormat: .pcmFormatFloat32, sampleRate: Double(EarCut.rate), channels: 1, interleaved: false),
              let input = AVAudioPCMBuffer(pcmFormat: source, frameCapacity: AVAudioFrameCount(pcm.count)) else { throw EarFault(text: didNotHear) }
        input.frameLength = AVAudioFrameCount(pcm.count)
        let channel = input.floatChannelData![0]
        for i in 0..<pcm.count { channel[i] = Float(pcm[i]) / 32_768 }
        if format.commonFormat == .pcmFormatFloat32, format.sampleRate == source.sampleRate, format.channelCount == 1 { return [input] }
        guard let converter = AVAudioConverter(from: source, to: format) else { throw EarFault(text: didNotHear) }
        let frames = AVAudioFrameCount((Double(pcm.count) * format.sampleRate / source.sampleRate).rounded(.up)) + 1024
        guard let out = AVAudioPCMBuffer(pcmFormat: format, frameCapacity: frames) else { throw EarFault(text: didNotHear) }
        var supplied = false, error: NSError?
        let status = converter.convert(to: out, error: &error) { _, next in
            if supplied { next.pointee = .endOfStream; return nil }
            supplied = true; next.pointee = .haveData
            return input
        }
        guard status != .error, out.frameLength > 0 else { throw error ?? EarFault(text: didNotHear) }
        return [out]
    }

    private nonisolated final class EmptyRun: SystemRun, @unchecked Sendable {
        func cancel() {}
        func destroy() {}
    }

    /// A run that starts once `ask` has answered. When it is over by then, nothing starts.
    private nonisolated final class AskedRun: SystemRun, @unchecked Sendable {
        private let box = RunBox()
        private let task: Task<Void, Never>

        init(_ ask: @escaping @Sendable () async -> Bool, start: @escaping @Sendable (Bool) -> any SystemRun) {
            let box = self.box
            task = Task.detached(priority: .userInitiated) {
                let yes = await ask()
                DispatchQueue(label: "is.roundhouse.caboose.ear.asked", qos: .userInitiated).async { if !box.ended { box.set(start(yes)) } }
            }
        }

        func cancel() { task.cancel(); box.cancelDestroy() }
        func destroy() { task.cancel(); box.destroy() }
    }

    /// The first of several answers.
    private nonisolated final class Once<T: Sendable>: @unchecked Sendable {
        private let lock = NSLock()
        private var waiting: CheckedContinuation<T, Error>?, early: Result<T, Error>?
        private var done = false
        func wait(_ c: CheckedContinuation<T, Error>) {
            let r = lock.withLock { if early == nil { waiting = c }; return early }
            if let r { c.resume(with: r) }
        }
        @discardableResult func give(_ r: Result<T, Error>) -> Bool {
            let (c, first): (CheckedContinuation<T, Error>?, Bool) = lock.withLock {
                guard !done else { return (nil, false) }
                done = true
                if waiting == nil { early = r }
                defer { waiting = nil }
                return (waiting, true)
            }
            c?.resume(with: r)
            return first
        }
    }

    private nonisolated final class RunBox: @unchecked Sendable {
        private let lock = NSLock()
        private var run: (any SystemRun)?
        private var over = false
        var ended: Bool { lock.withLock { over } }
        func set(_ r: any SystemRun) {
            let ended = lock.withLock { if over { return true }; run = r; return false }
            if ended { r.cancel(); r.destroy() }
        }
        func cancelDestroy() {
            let r = lock.withLock { over = true; let x = run; run = nil; return x }
            r?.cancel(); r?.destroy()
        }
        func destroy() {
            let r = lock.withLock { over = true; let x = run; run = nil; return x }
            r?.destroy()
        }
    }

    private nonisolated final class SpeechRun: SystemRun, @unchecked Sendable {
        private let lock = NSLock()
        private let request = SFSpeechAudioBufferRecognitionRequest()
        private var task: SFSpeechRecognitionTask?
        private var over = false

        init(_ pcm: [Int16], done: @escaping @Sendable (Result<String, Error>) -> Void) throws {
            guard let recognizer = SFSpeechRecognizer(locale: .current) else { throw EarFault(text: didNotHear) }
            request.shouldReportPartialResults = false
            request.requiresOnDeviceRecognition = false
            guard let format = AVAudioFormat(commonFormat: .pcmFormatFloat32, sampleRate: Double(EarCut.rate), channels: 1, interleaved: false),
                  let buffer = AVAudioPCMBuffer(pcmFormat: format, frameCapacity: AVAudioFrameCount(pcm.count)) else { throw EarFault(text: didNotHear) }
            buffer.frameLength = AVAudioFrameCount(pcm.count)
            let channel = buffer.floatChannelData![0]
            for i in 0..<pcm.count { channel[i] = Float(pcm[i]) / 32_768 }
            task = recognizer.recognitionTask(with: request) { result, error in
                if let result, result.isFinal { done(.success(result.bestTranscription.formattedString)); return }
                if let error { done(.failure(error)) }
            }
            request.append(buffer)
            request.endAudio()
        }

        func cancel() {
            let first = lock.withLock { if over { return false }; over = true; return true }
            guard first else { return }
            task?.cancel()
            request.endAudio()
        }
        func destroy() { cancel() }
    }

    private nonisolated final class AnalyzerRun: SystemRun, @unchecked Sendable {
        private let lock = NSLock()
        private let box = AnalyzerBox()
        private let task: Task<Void, Never>
        private var over = false

        init(_ pcm: [Int16], done: @escaping @Sendable (Result<String, Error>) -> Void) {
            let transcriber = SpeechTranscriber(locale: .current, preset: .transcription)
            let analyzer = SpeechAnalyzer(modules: [transcriber])
            box.set(analyzer)
            task = Task {
                do {
                    guard let format = await SpeechAnalyzer.bestAvailableAudioFormat(compatibleWith: [transcriber]) else { throw EarFault(text: SystemEar.didNotHear) }
                    let buffers = try SystemEar.buffers(pcm, format: format)
                    let stream = AsyncStream<AnalyzerInput> { continuation in
                        for b in buffers { continuation.yield(AnalyzerInput(buffer: b)) }
                        continuation.finish()
                    }
                    let collect = Task { () -> String in
                        var text = ""
                        for try await result in transcriber.results where result.isFinal {
                            text += String(result.text.characters)
                        }
                        return text
                    }
                    try await analyzer.start(inputSequence: stream)
                    try await analyzer.finalizeAndFinishThroughEndOfInput()
                    let text = try await collect.value
                    done(.success(text))
                } catch is CancellationError {
                    done(.failure(CancellationError()))
                } catch {
                    done(.failure(error))
                }
            }
        }

        func cancel() {
            let first = lock.withLock { if over { return false }; over = true; return true }
            guard first else { return }
            task.cancel()
            box.cancel()
        }
        func destroy() { cancel() }
    }

    private nonisolated final class AnalyzerBox: @unchecked Sendable {
        private let lock = NSLock()
        private var analyzer: SpeechAnalyzer?
        private var over = false
        func set(_ a: SpeechAnalyzer) {
            let ended = lock.withLock { if over { return true }; analyzer = a; return false }
            if ended { Task { await a.cancelAndFinishNow() } }
        }
        func cancel() {
            let a = lock.withLock { over = true; let x = analyzer; analyzer = nil; return x }
            if let a { Task { await a.cancelAndFinishNow() } }
        }
    }
}
