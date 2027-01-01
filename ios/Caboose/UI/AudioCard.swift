import SwiftUI
import UniformTypeIdentifiers

/// A sound kept in the chat: what `read_out`, `clip_make` and **Keep as audio** made. It plays while it is still being made, as far as it is
/// made, and goes on in the background. See docs/design/read-to-me.md.
struct AudioCard: View {
    let entry: Entry, note: AudioNote, chat: ChatModel
    @Environment(AppModel.self) private var app
    @State private var pendingShare: IdentifiableShareURL?
    private var desk: AudioDesk { app.audio }
    private var player: AudioPlayer { desk.player }
    private var loaded: Bool { player.entry == entry.id }
    private var making: Double? { desk.making[entry.id] }
    private var seconds: Double { making ?? note.seconds }
    private var stored: Bool { making != nil || AudioDesk.stored(note, chat.store) }

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            HStack(spacing: 8) {
                Image(systemName: "waveform").foregroundStyle(Ink.soft).accessibilityHidden(true)
                Stencil(note.clip ? "Clip" : "Audio")
            }
            .padding(.horizontal, 14).padding(.vertical, 10).frame(maxWidth: .infinity, alignment: .leading)
            VStack(alignment: .leading, spacing: 10) {
                Text(note.title).voice(.strong).fixedSize(horizontal: false, vertical: true)
                if let line = note.pictures, !line.isEmpty {
                    HStack(alignment: .top, spacing: 6) {
                        Image(systemName: "photo").font(.caption).foregroundStyle(Ink.soft).accessibilityHidden(true)
                        Text(line).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
                    }
                }
                if note.failed, making == nil { gone(ReadOut.failed) }
                else if !stored { gone(ReadOut.missing) }
                else { controls }
            }
            .padding([.horizontal, .bottom], 14).frame(maxWidth: .infinity, alignment: .leading)
        }
        .background(Ink.surface).clipShape(.rect(cornerRadius: 14)).overlay { RoundedRectangle(cornerRadius: 14).strokeBorder(Ink.edge, lineWidth: 2) }
        .accessibilityElement(children: .contain)
        .sheetUnderLock(item: $pendingShare, when: .closes) { item in SystemShare(items: [item.url]).ignoresSafeArea() }
    }

    private func gone(_ why: String) -> some View {
        Wrap(gap: 18) {
            Text(why).voice(.small, Ink.soft).frame(minHeight: 44)
            if !chat.busy { Button(ReadOut.again) { chat.remakeAudio(entry) }.buttonStyle(WordButton()) }
        }
    }

    @ViewBuilder private var controls: some View {
        TimelineView(.animation(minimumInterval: 0.5, paused: !(loaded && player.playing))) { _ in
            let at = loaded ? min(player.time, seconds) : 0
            VStack(alignment: .leading, spacing: 4) {
                Text(ReadOut.line(seconds, making: making != nil)).voice(.monoSmall, Ink.soft)
                if seconds > 0 {
                    Slider(value: Binding(get: { at }, set: { place($0) }), in: 0...max(seconds, 0.1))
                        .tint(Ink.text).frame(minHeight: 44)
                        .accessibilityLabel("Place in the audio").accessibilityValue("\(ReadOut.length(at)) of \(ReadOut.length(seconds))")
                    HStack {
                        Text(ReadOut.length(at)).voice(.monoSmall, Ink.faint)
                        Spacer()
                        Text(ReadOut.length(seconds)).voice(.monoSmall, Ink.faint)
                    }
                    .accessibilityHidden(true)
                }
            }
        }
        Wrap(gap: 8) {
            let on = loaded && player.playing
            Button(on ? "Pause" : "Play", systemImage: on ? "pause.fill" : "play.fill") { on ? player.pause() : desk.play(entry, chat.store, speed: app.settings.speed) }
                .buttonStyle(AudioButton(strong: true)).disabled(seconds == 0)
            Button(SpeechSpeed.name(player.speed)) { desk.faster(next) }
                .buttonStyle(AudioButton()).accessibilityLabel("Speed").accessibilityValue(SpeechSpeed.name(player.speed)).accessibilityHint("Changes to \(SpeechSpeed.name(next))")
            // Shared once it is whole, so it sends the m4a and not the WAV that still grows.
            if making == nil, let url = AudioDesk.url(note, chat.store), seconds > 0 {
                if chat.store.temporary {
                    Button {
                        chat.residue.request(.share, isTemporary: true) {
                            if let clean = try? SharedAudio(file: url, name: AudioDesk.shareName(note, url), temporary: chat.store.media).named() {
                                pendingShare = IdentifiableShareURL(url: clean)
                            }
                        }
                    } label: { Label("Share", systemImage: "square.and.arrow.up") }
                    .buttonStyle(AudioButton())
                } else {
                    ShareLink(item: SharedAudio(file: url, name: AudioDesk.shareName(note, url), temporary: nil), preview: SharePreview(note.title)) { Label("Share", systemImage: "square.and.arrow.up") }.buttonStyle(AudioButton())
                }
            }
        }
    }
    private var next: Double { SpeechSpeed.all.first { $0 > player.speed + 0.01 } ?? SpeechSpeed.all[0] }
    private func place(_ t: Double) {
        if loaded { player.seek(t) } else { desk.play(entry, chat.store, speed: app.settings.speed, from: t) }
    }
}

/// A button of the player: solid, at least 44 points high, with its words beside the picture.
private struct AudioButton: ButtonStyle {
    var strong = false
    @Environment(\.isEnabled) private var enabled
    func makeBody(configuration: Configuration) -> some View {
        configuration.label.labelStyle(.titleAndIcon).voice(.smallStrong, strong ? Ink.ground : Ink.text)
            .padding(.horizontal, 14).frame(minWidth: 44, minHeight: 44)
            .background(strong ? Ink.text : Ink.raised, in: .capsule)
            .opacity(configuration.isPressed ? 0.6 : enabled ? 1 : 0.45).contentShape(.capsule)
    }
}

/// A kept sound on its way to another app, under its title and not the name it is kept under. The copy is a link made only when it is
/// shared: in the folder of a temporary chat, which goes with it, else in the app's temporary folder.
struct SharedAudio: Transferable {
    let file: URL, name: String, temporary: URL?

    static var transferRepresentation: some TransferRepresentation {
        FileRepresentation(exportedContentType: .mpeg4Audio) { SentTransferredFile(try $0.named()) }.exportingCondition { $0.file.pathExtension == "m4a" }
        FileRepresentation(exportedContentType: .wav) { SentTransferredFile(try $0.named()) }.exportingCondition { $0.file.pathExtension != "m4a" }
    }

    func named() throws -> URL {
        if let temporary, !FileManager.default.fileExists(atPath: temporary.path) { throw CocoaError(.fileWriteNoPermission) }
        let dir = (temporary ?? URL.temporaryDirectory).appending(path: "audio-share"), to = dir.appending(path: name), fm = FileManager.default
        try fm.createDirectory(at: dir, withIntermediateDirectories: true)
        try? fm.removeItem(at: to)
        do { try fm.linkItem(at: file, to: to) } catch { try fm.copyItem(at: file, to: to) }
        return to
    }
}
