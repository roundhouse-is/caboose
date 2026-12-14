import SherpaOnnxC

/// A transducer model of NeMo in memory. One thread at a time may use it, and letting go of it gives the memory back.
public final class Recogniser {
    private let model: OpaquePointer

    /// Nil when the files do not make a model.
    public init?(encoder: String, decoder: String, joiner: String, tokens: String, threads: Int) {
        // C keeps no pointer of these after the call.
        var made: OpaquePointer?
        encoder.withCString { e in decoder.withCString { d in joiner.withCString { j in tokens.withCString { t in "nemo_transducer".withCString { kind in
            var c = SherpaOnnxOfflineRecognizerConfig()
            c.model_config.transducer.encoder = e; c.model_config.transducer.decoder = d; c.model_config.transducer.joiner = j
            c.model_config.tokens = t; c.model_config.model_type = kind; c.model_config.num_threads = Int32(threads)
            made = SherpaOnnxCreateOfflineRecognizer(&c)
        } } } } }
        guard let made else { return nil }
        model = made
    }
    deinit { SherpaOnnxDestroyOfflineRecognizer(model) }

    /// What is said in `sound`, from -1 to 1. Nil when the model could not take it.
    public func words(_ sound: [Float], rate: Int) -> String? {
        guard let s = SherpaOnnxCreateOfflineStream(model) else { return nil }
        defer { SherpaOnnxDestroyOfflineStream(s) }
        SherpaOnnxAcceptWaveformOffline(s, Int32(rate), sound, Int32(sound.count))
        SherpaOnnxDecodeOfflineStream(model, s)
        guard let r = SherpaOnnxGetOfflineStreamResult(s) else { return nil }
        defer { SherpaOnnxDestroyOfflineRecognizerResult(r) }
        return r.pointee.text.map { String(cString: $0) } ?? ""
    }
}
