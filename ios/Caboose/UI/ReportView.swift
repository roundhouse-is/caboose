import SwiftUI

/// A report about one answer. It holds the answer, the model and the app version, and nothing else of the chat.
nonisolated enum Report {
    static let label = "Report this answer", subject = "Report about an answer in Caboose"
    /// Where a mail goes. The same address as in the Android app.
    static let to = "hello@caboose.roundhouse.is"
    /// A mail app takes the whole text as a part of an address.
    static let most = 8_000

    static func text(_ answer: String, model: String?, picture: Bool, version: String) -> String {
        let words = PastChats.plain(answer)
        return ["Model: \(model?.isEmpty == false ? model! : "not recorded")", "App: Caboose \(version) (iPhone)", "",
         picture ? "The picture was made from this description:" : "The answer:",
         words.count > most ? words.prefix(most) + "\n(The rest is left out.)" : words].joined(separator: "\n")
    }
    static func mail(_ text: String) -> URL? {
        // `URLQueryItem` leaves a plus as it is, and a mail app may read that as a blank.
        func part(_ s: String) -> String { s.addingPercentEncoding(withAllowedCharacters: .alphanumerics) ?? "" }
        return URL(string: "mailto:\(to)?subject=\(part(subject))&body=\(part(text))")
    }
}

/// Shows the whole report first. Nothing leaves the app until the user sends it in the app they picked.
struct ReportView: View {
    let entry: Entry, store: Store
    @Environment(\.dismiss) private var dismiss
    @Environment(\.openURL) private var open
    @State private var noMail = false
    private var text: String {
        Report.text(entry.text, model: entry.model, picture: entry.kind == .picture, version: Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? "")
    }
    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 16) {
                    Text("A model on the server you chose made this answer. The makers of Caboose do not run that server and cannot see your chats. To have the model changed, share the report with whoever runs the server.").voice(.body)
                    Text("Nothing is sent by itself. This opens in an app you pick, and you can change it there first.").voice(.small, Ink.soft)
                    Text(text).voice(.small).textSelection(.enabled).padding(14).frame(maxWidth: .infinity, alignment: .leading).card(Ink.line)
                    Text("A mail goes to \(Report.to), the makers of Caboose. They get this report and your mail address, and nothing else of the chat.").voice(.small, Ink.soft)
                    if noMail { NoteCard(color: Ink.amber, title: "No mail app on this iPhone", line: "Share the report instead.") }
                    Button("Write a mail") { if let u = Report.mail(text) { open(u) { noMail = !$0 } } }.buttonStyle(MainButton())
                    share.buttonStyle(OutlineButton())
                }
                .padding(20)
            }
            .background(Ink.ground).navigationTitle(Report.label).toolbarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .cancellationAction) { Button("Close", systemImage: "xmark") { dismiss() }.tint(Ink.text) } }
        }
    }
    /// A picture goes along, because it is what the report is about.
    @ViewBuilder private var share: some View {
        if entry.kind == .picture, let f = entry.file {
            ShareLink(item: store.media.appending(path: f), subject: Text(Report.subject), message: Text(text)) { Text("Share with the picture") }
        } else { ShareLink(item: text, subject: Text(Report.subject)) { Text("Share") } }
    }
}
