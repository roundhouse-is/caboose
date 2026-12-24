import AVFoundation
import CoreImage
import SwiftUI

/// The window onto the square on a computer. It asks for the camera first when Caboose may not use it, and says so when it cannot. `onCode`
/// gets what every code says that it sees.
struct ComputerCamera: View {
    enum May { case ask, no, yes }
    let standIn: (any ComputerStandIn)?, onCode: (String) -> Void
    @State private var may: May
    @State private var broken = false
    @Environment(\.scenePhase) private var phase

    init(_ standIn: (any ComputerStandIn)?, onCode: @escaping (String) -> Void) {
        self.standIn = standIn; self.onCode = onCode
        _may = State(initialValue: standIn == nil ? Self.allowed() : standIn?.camera ?? .yes)
    }
    private static func allowed() -> May {
        switch AVCaptureDevice.authorizationStatus(for: .video) { case .authorized: .yes; case .notDetermined: .ask; default: .no }
    }

    @Environment(\.openURL) private var open

    var body: some View {
        switch may {
        case .ask:
            panel(ComputerPageWords.cameraAsk) { Button(ComputerPageWords.cameraAllow) { Task { may = await AVCaptureDevice.requestAccess(for: .video) ? .yes : .no } }.buttonStyle(MainButton()) }
        case .no:
            panel(ComputerPageWords.cameraOff) { Button(ComputerPageWords.openSettings) { if let u = URL(string: UIApplication.openSettingsURLString) { open(u) } }.buttonStyle(MainButton()) }
                // Back from the settings with the permission. iOS mostly starts the app anew then.
                .onChange(of: phase) { if phase == .active, standIn == nil { may = Self.allowed() } }
        case .yes:
            if broken { panel(ComputerPageWords.cameraBroken) { Button(ComputerPageWords.tryAgain) { broken = false }.buttonStyle(MainButton()) } }
            else {
                Group {
                    if let standIn { StandInPicture(code: standIn.code) { onCode(standIn.code) } }
                    else { SquareCamera(onCode: onCode) { broken = true }.accessibilityLabel("Camera preview") }
                }
                .aspectRatio(1, contentMode: .fit).background(Ink.coal).clipShape(.rect(cornerRadius: 14)).overlay { RoundedRectangle(cornerRadius: 14).strokeBorder(Ink.edge, lineWidth: 2) }
                .frame(maxWidth: 420).frame(maxWidth: .infinity)
            }
        }
    }

    private func panel(_ words: String, @ViewBuilder _ button: () -> some View) -> some View {
        VStack(alignment: .leading, spacing: 14) { Text(words).voice(.body); button() }.padding(16).frame(maxWidth: .infinity, alignment: .leading).card(Ink.edge)
    }
}

/// The square as a computer shows it. A tap stands for the camera that has read it.
private struct StandInPicture: View {
    let code: String, onTap: () -> Void
    var body: some View {
        Button(action: onTap) {
            ZStack {
                Ink.coal
                if let i = Self.square(code) { Image(uiImage: i).interpolation(.none).resizable().scaledToFit().padding(12).background(.white).padding(44) }
            }
        }
        .buttonStyle(.plain).accessibilityLabel("The square on the computer")
    }
    static func square(_ code: String) -> UIImage? {
        let f = CIFilter(name: "CIQRCodeGenerator", parameters: ["inputMessage": Data(code.utf8), "inputCorrectionLevel": "M"])
        guard let i = f?.outputImage, let c = CIContext().createCGImage(i, from: i.extent) else { return nil }
        return UIImage(cgImage: c)
    }
}

private struct SquareCamera: UIViewRepresentable {
    let onCode: (String) -> Void, onFailed: () -> Void
    func makeUIView(context: Context) -> SquareEye { SquareEye() }
    func updateUIView(_ v: SquareEye, context: Context) { v.onCode = onCode; v.onFailed = onFailed; v.start() }
    static func dismantleUIView(_ v: SquareEye, coordinator: ()) { v.stop() }
}

/// The camera of the iPhone, which only looks for square codes. No picture is taken. Everything about the session happens on `queue`, so a stop
/// never overtakes a start.
private final class SquareEye: UIView, AVCaptureMetadataOutputObjectsDelegate {
    var onCode: (String) -> Void = { _ in }, onFailed: () -> Void = {}
    private let eye = Eye(), queue = DispatchQueue(label: "is.roundhouse.caboose.square")
    private var started = false
    private var ear: (any NSObjectProtocol)?

    private nonisolated final class Eye: @unchecked Sendable { let session = AVCaptureSession(), out = AVCaptureMetadataOutput() }

    override class var layerClass: AnyClass { AVCaptureVideoPreviewLayer.self }

    func start() {
        guard !started, let layer = layer as? AVCaptureVideoPreviewLayer else { return }
        started = true
        layer.session = eye.session; layer.videoGravity = .resizeAspectFill
        ear = NotificationCenter.default.addObserver(forName: AVCaptureSession.runtimeErrorNotification, object: eye.session, queue: .main) { [weak self] _ in MainActor.assumeIsolated { self?.onFailed() } }
        eye.out.setMetadataObjectsDelegate(self, queue: .main)
        let failed: @Sendable () -> Void = { [weak self] in Task { @MainActor in self?.onFailed() } }
        queue.async { [eye] in
            let s = eye.session
            guard let camera = AVCaptureDevice.default(for: .video), let input = try? AVCaptureDeviceInput(device: camera) else { return failed() }
            s.beginConfiguration()
            let fits = s.canAddInput(input) && s.canAddOutput(eye.out)
            if fits { s.addInput(input); s.addOutput(eye.out) }
            let reads = eye.out.availableMetadataObjectTypes.contains(.qr)
            if reads { eye.out.metadataObjectTypes = [.qr] }
            s.commitConfiguration()
            guard fits, reads else { return failed() }
            s.startRunning()
        }
    }
    func stop() {
        onCode = { _ in }; onFailed = {}
        if let ear { NotificationCenter.default.removeObserver(ear) }
        queue.async { [eye] in if eye.session.isRunning { eye.session.stopRunning() } }
    }

    nonisolated func metadataOutput(_ output: AVCaptureMetadataOutput, didOutput all: [AVMetadataObject], from connection: AVCaptureConnection) {
        let codes = all.compactMap { ($0 as? AVMetadataMachineReadableCodeObject)?.stringValue }
        // It was asked to come on the main queue.
        MainActor.assumeIsolated { codes.forEach(onCode) }
    }
}
