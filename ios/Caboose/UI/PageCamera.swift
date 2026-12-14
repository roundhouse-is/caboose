import SwiftUI
import VisionKit

/// Apple's camera for paper: it finds the edges, straightens a page and takes several in a row. Nothing of it is kept but the words, or the
/// picture of a page that has none.
struct PageCamera: ViewModifier {
    @Binding var open: Bool
    let take: (Int, @escaping (Int) -> UIImage) -> Void
    let failed: () -> Void
    /// iOS was told no.
    @Binding var refused: Bool
    @State private var shows = false

    static var there: Bool {
        #if DEBUG
        if !Debug.pages.isEmpty { return true }
        #endif
        return VNDocumentCameraViewController.isSupported
    }

    func body(content: Content) -> some View {
        content.onChange(of: open, opened).fullScreenCover(isPresented: $shows, content: camera)
    }
    private func opened(_ was: Bool, _ now: Bool) {
        guard now else { return }
        open = false
        #if DEBUG
        if case let l = Debug.pages, !l.isEmpty { return take(l.count) { l[$0] } }
        #endif
        Task { @MainActor in if await LookSession.request() { refused = false; shows = true } else { refused = true } }
    }
    private func camera() -> some View { Finder(close: closed).ignoresSafeArea() }
    private func closed(_ how: Ending) {
        shows = false
        switch how { case .pages(let s): if s.pageCount > 0 { take(s.pageCount, s.imageOfPage) }; case .failed: failed(); case .left: break }
    }

    private enum Ending { case pages(VNDocumentCameraScan), failed, left }
    private struct Finder: UIViewControllerRepresentable {
        let close: (Ending) -> Void
        func makeCoordinator() -> Ear { Ear(close) }
        func makeUIViewController(context: Context) -> VNDocumentCameraViewController {
            let c = VNDocumentCameraViewController()
            c.delegate = context.coordinator
            return c
        }
        func updateUIViewController(_ c: VNDocumentCameraViewController, context: Context) {}
    }
    private final class Ear: NSObject, VNDocumentCameraViewControllerDelegate {
        let close: (Ending) -> Void
        init(_ close: @escaping (Ending) -> Void) { self.close = close }
        func documentCameraViewController(_ c: VNDocumentCameraViewController, didFinishWith scan: VNDocumentCameraScan) { close(.pages(scan)) }
        func documentCameraViewControllerDidCancel(_ c: VNDocumentCameraViewController) { close(.left) }
        func documentCameraViewController(_ c: VNDocumentCameraViewController, didFailWithError error: any Error) { close(.failed) }
    }
}
