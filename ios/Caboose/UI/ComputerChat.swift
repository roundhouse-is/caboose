import SwiftUI

/// The computer that the chats run on, as the chat on the screen shows it.
struct ComputerChat {
    let desk: ComputerDesk, server: ModelServer
    /// Nil when the chats run elsewhere.
    init?(_ app: AppModel) {
        server = app.settings.of(.chat)
        guard let desk = server.computer.flatMap(ComputerAsServer.desks) else { return nil }
        self.desk = desk
    }
    var who: WhoAnswers { desk.view.computer.map(WhoAnswers.of) ?? .notKnown }
    /// The question who answers is open, and says all that there is to say.
    var asks: WhoAnswers.NotSeen? { if case .notSeen(let by) = who { by } else { nil } }
    /// The question went out already, and the person can still say no.
    var quietly: WhoAnswers.NotSeen? { if case .known(_, let by) = who { by } else { nil } }
    /// Why the answer to a question that is there takes its time.
    var waits: ComputerWords.Line? {
        let now = Int(Date().timeIntervalSince1970)
        switch desk.view.standing(network: true, now: now, turn: desk.turn) {
        case let s? where s.isUnderWay:
            // That one can ask already is no news to somebody who did.
            let line = ComputerWords.line(s, name: server.name, ownAi: false, now: now)
            if case .gettingReady = s { return line.map { .init(title: $0.title, rest: "") } } else { return line }
        default: return nil
        }
    }
    var stands: Checked { ComputerAsServer.stands(desk.view, server.url, server.name, now: Int(Date().timeIntervalSince1970)) }
}
private extension Standing { var isUnderWay: Bool { switch self { case .gettingReady, .busy: true; default: false } } }

/// Over the thread: who answers, and why an answer takes its time. As long as the chat is on the screen it hears the computer, so a question that
/// waits goes out when it can.
struct ComputerLines: View {
    let computer: ComputerChat, chat: ChatModel
    @Environment(AppModel.self) private var app
    @Environment(\.scenePhase) private var phase
    @Environment(\.dynamicTypeSize) private var type
    /// The quiet line has been there for one whole answer. With the next question the person has had time to read it.
    @State private var read: ComputerId?
    @State private var going = false
    @State private var said: ComputerDesk.Said?

    var body: some View {
        VStack(spacing: 0) {
            if let by = computer.quietly {
                let l = ComputerWords.answers(by.service, name: computer.server.name)
                line(l.title, l.rest) {
                    if by.mayRefuse { Button(ComputerWords.notThis) { notThis(by.service.service) }.buttonStyle(WordButton()).disabled(going) }
                }
            }
            if chat.busy, chat.streaming.isEmpty, let waits = computer.waits { line(waits.title, waits.rest) {} }
            if let said, let l = ComputerPageWords.said(said, computer.server.name, now: Int(Date().timeIntervalSince1970)) { line(l.title, l.rest) {} }
        }
        .task(id: "\(computer.server.id) \(phase == .active)") { if phase == .active { await computer.desk.watch() } }
        .onChange(of: computer.stands, initial: true) { if computer.desk.view.reach != .asking { app.hears(computer.server, computer.stands) } }
        .onChange(of: chat.busy) {
            guard chat.busy, let by = computer.quietly?.service.service else { return }
            if read == by { Task { await computer.desk.told(by) } } else { read = by }
        }
    }
    private func notThis(_ service: ComputerId) { going = true; Task { said = await computer.desk.use(service, yes: false); going = false } }
    private func line<Action: View>(_ title: String, _ rest: String, @ViewBuilder _ action: () -> Action) -> some View {
        let words = [title, rest].filter { !$0.isEmpty }.joined(separator: " ")
        let row = type.isAccessibilitySize ? AnyLayout(VStackLayout(alignment: .leading, spacing: 0)) : AnyLayout(HStackLayout(spacing: 10))
        return row {
            HStack(alignment: .firstTextBaseline, spacing: 10) { Lamp(color: Ink.green).firstLine(of: .small); Text(words).voice(.small).frame(maxWidth: .infinity, alignment: .leading) }.accessibilityElement(children: .combine)
            action()
        }
        .padding(.horizontal, 16).padding(.vertical, 6).background(Ink.raised)
        .onAppear { AccessibilityNotification.Announcement(words).post() }
    }
}

/// Above the message field, before the first question goes to a service on the internet.
struct ComputerAsks: View {
    let computer: ComputerChat, by: WhoAnswers.NotSeen
    @State private var going = false
    @State private var said: ComputerDesk.Said?
    var body: some View {
        VStack(spacing: 8) {
            ComputerAnswers(by: by, computer: computer.server.name, onNotThis: { go { said = await computer.desk.use(by.service.service, yes: false) } }, onGoOn: { go { await computer.desk.sees(by.service.service) } }).disabled(going)
            if let said, let l = ComputerPageWords.said(said, computer.server.name, now: Int(Date().timeIntervalSince1970)) { SaidPanel(l) }
        }
        .padding(.horizontal, 16).padding(.vertical, 8)
    }
    private func go(_ f: @escaping () async -> Void) { going = true; Task { await f(); going = false } }
}

/// Whether the chats of this phone go to this computer.
struct ComputerChatsPanel: View {
    let desk: ComputerDesk, name: String
    @Environment(AppModel.self) private var app
    var body: some View {
        let used = ComputerAsServer.answersChats(app.settings, desk.id)
        let somebody = switch desk.view.computer.map(WhoAnswers.of) { case .known, .notSeen: true; default: false }
        if used || somebody {
            let line = ComputerPageWords.chats(used, name, after: used ? ComputerAsServer.after(app.settings, desk.id) : "")
            VStack(alignment: .leading, spacing: 10) {
                VStack(alignment: .leading, spacing: 4) { Text(line.title).voice(.strong); Text(line.rest).voice(.small, Ink.soft) }.accessibilityElement(children: .combine)
                if used { Button(ComputerPageWords.stopChats) { app.settings = ComputerAsServer.left(app.settings, desk.id) }.buttonStyle(OutlineButton()) }
                else { Button(ComputerPageWords.useChats) { app.settings = ComputerAsServer.chosen(app.settings, desk.id, name); Task { await app.refresh() } }.buttonStyle(MainButton()) }
            }
            .fixedSize(horizontal: false, vertical: true).padding(14).frame(maxWidth: .infinity, alignment: .leading).card()
        }
    }
}
