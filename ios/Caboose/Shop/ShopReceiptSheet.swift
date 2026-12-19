import PhotosUI
import SwiftUI
import UniformTypeIdentifiers

/// Adds a receipt photo or PDF to Your shopping as an order page.
struct ShopReceiptSheet: View {
    let onAdded: (String, (() -> Void)?) -> Void
    @Environment(AppModel.self) private var app
    @Environment(\.dismiss) private var dismiss
    @State private var camera = false
    @State private var cameraOff = false
    @State private var photos = false
    @State private var files = false
    @State private var busy = false
    @State private var fault = ""
    @State private var picked: [PhotosPickerItem] = []

    private var canPictures: Bool { PageReading.visionAvail(app.caps) != .no }

    var body: some View {
        SheetPage(title: "A receipt") {
            Text("A photo or a PDF of a receipt makes an order in Your shopping. It stays on your iPhone.")
                .voice(.small, Ink.soft)
                .fixedSize(horizontal: false, vertical: true)
            if !fault.isEmpty { NoteCard(color: Ink.amber, title: fault) }
            if cameraOff { OpenSettings() }
            if busy {
                HStack(spacing: 8) {
                    Lamp(color: Ink.amber, pulse: true)
                    Text("Putting the receipt in").voice(.small, Ink.soft)
                }
                .accessibilityElement(children: .combine)
            } else {
                VStack(alignment: .leading, spacing: 0) {
                    if canPictures, PageCamera.there {
                        option("Camera", "One page after the other") { cameraOff = false; camera = true }
                        Rule()
                    }
                    if canPictures {
                        option("Photos", "A photo of a receipt") { photos = true }
                        Rule()
                    }
                    option("File", "A PDF or a picture of a receipt, up to \(FolderPapers.mostMB) MB") { files = true }
                }
                .padding(.horizontal, 14)
                .card(Ink.edge)
            }
        }
        .modifier(PageCamera(open: $camera, take: shot, failed: { fault = "The camera did not work. Try again." }, refused: $cameraOff))
        .photosPicker(isPresented: $photos, selection: $picked, maxSelectionCount: 1, selectionBehavior: .ordered, matching: .images)
        .fileImporter(isPresented: $files, allowedContentTypes: [.pdf, .image], onCompletion: opened)
        .onChange(of: picked) { took() }
        .onChange(of: cameraOff) { if cameraOff { fault = "Caboose may not use the camera. You can allow it in Settings." } }
    }

    private func option(_ label: String, _ detail: String, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            VStack(alignment: .leading, spacing: 2) {
                Text(label).voice(.strong)
                Text(detail).voice(.small, Ink.soft)
            }
            .frame(maxWidth: .infinity, minHeight: 54, alignment: .leading)
            .contentShape(.rect)
        }
        .buttonStyle(.plain)
    }

    private func shot(_ pages: Int, _ page: @escaping (Int) -> UIImage) {
        let l = (0..<pages).compactMap { page($0).jpegData(compressionQuality: 0.9) }
        put(.camera, l)
    }

    private func took() {
        let l = picked
        guard !l.isEmpty else { return }
        picked = []
        Task {
            var all: [Data] = []
            for p in l {
                if let d = try? await p.loadTransferable(type: Data.self) { all.append(d) }
            }
            put(.shared, all)
        }
    }

    private func opened(_ r: Result<URL, any Error>) {
        guard case .success(let u) = r else { return }
        let leave = u.startAccessingSecurityScopedResource()
        defer { if leave { u.stopAccessingSecurityScopedResource() } }
        let size = (try? u.resourceValues(forKeys: [.fileSizeKey]).fileSize) ?? 0
        guard size <= FolderPapers.most else {
            fault = "This file is larger than \(FolderPapers.mostMB) MB, so it cannot be kept here."
            return
        }
        guard let d = try? Data(contentsOf: u) else {
            fault = "This file could not be opened."
            return
        }
        put(.shared, [d], name: u.lastPathComponent)
    }

    private func put(_ how: FolderPaper, _ data: [Data], name: String = "") {
        guard !data.isEmpty else { return }
        busy = true
        fault = ""
        Task {
            do {
                let res = try await app.shop.addReceipt(data, how: how, name: name)
                busy = false
                dismiss()
                onAdded("Receipt kept", res.undo)
            } catch {
                busy = false
                fault = app.told(error, "The receipt could not be read.")
            }
        }
    }
}
