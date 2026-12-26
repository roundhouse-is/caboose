import Foundation

/// The server that draws while a computer has the chats and does not draw itself. It is the one that drew before, and the person hears its name
/// once, before the first picture. The Android app has the same rule, held by `computer/server.json`.
nonisolated enum PictureServer {
    static let yes = "Draw"
    private static func name(_ s: Settings) -> String { let n = s.of(.images).name; return n.isEmpty ? "your other server" : n }

    /// The question before the first picture. Nil when nothing is to be asked: the person gave the pictures to a server, auto mode is on, or that
    /// server makes none.
    static func question(_ s: Settings, draws: Bool) -> String? {
        let chats = s.of(.chat)
        guard chats.computer != nil, !s.autoMode, draws, s.jobs[Job.images.rawValue]?.server.isEmpty != false, s.of(.images).computer == nil else { return nil }
        return "Draw with \(name(s))?\n\(chats.name) does not make pictures. Your words for a picture, and a photo to change, go to \(name(s)). The chat stays at \(chats.name)."
    }

    /// After the yes the pictures belong to that server, as if the person had chosen it in Settings.
    static func agreed(_ s: Settings) -> Settings { s.choosing(.images, s.pick(.images).model, on: s.of(.images).id) }
    static func refused(_ s: Settings) -> String { "Nothing was drawn, and nothing went to \(name(s)). You can choose who draws in Settings." }
}
