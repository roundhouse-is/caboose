import SwiftUI

/// A short chat to look at before there is a server. Every word is fixed here. It is drawn with the parts of the real chat and has nothing
/// behind it: no model, no tool and no storage, so it does nothing on the phone and leaves nothing.
nonisolated enum Example: String {
    case reading, asking, allowed, skipped

    static let note = "This is an example. The words are fixed, no model wrote them, and nothing happens on your iPhone."
    static let question = "When is my dentist appointment? And set a timer for 20 minutes."
    static let end = "End of the example. Your calendar was not read and no timer was set. The real Caboose asks like this before it changes something on your iPhone or in a connected service, or sends a message."

    private static let read = Step(id: "1", tool: "calendar_read", arguments: "{}", state: .done, result: "Dentist, Thursday 15:00 to 15:30", seconds: 0.4)
    static let timer = Step(id: "2", tool: "timer_set", arguments: #"{"seconds_n":1200}"#, state: .waiting)

    var steps: [Step] {
        var read = Self.read, timer = Self.timer
        switch self {
        case .reading: read.state = .running; read.result = ""; read.seconds = 0; return [read]
        case .asking: break
        case .allowed: timer.state = .done; timer.decision = .once; timer.seconds = 0.2
        case .skipped: timer.state = .skipped; timer.decision = .skipped
        }
        return [read, timer]
    }
    var answer: String {
        switch self {
        case .allowed: "Your dentist appointment is on **Thursday at 15:00**. The timer for 20 minutes is set."
        case .skipped: "Your dentist appointment is on **Thursday at 15:00**. I did not set the timer, because you said no."
        default: ""
        }
    }
}

struct ExampleView: View {
    let connect: () -> Void
    @State private var at = Example.reading
    var body: some View {
        SetupPage(title: "An example") {
            Text(Example.note).voice(.small).padding(12).frame(maxWidth: .infinity, alignment: .leading).card(Ink.amber, fill: .clear)
            Text(Example.question).voice(.body, Ink.ground).padding(.horizontal, 16).padding(.vertical, 11)
                .background(Ink.text, in: .rect(topLeadingRadius: 18, bottomLeadingRadius: 18, bottomTrailingRadius: 3, topTrailingRadius: 18))
                .padding(.leading, 48).frame(maxWidth: .infinity, alignment: .trailing)
            Stencil("Example answer", Ink.redText)
            TrackView(steps: at.steps, live: at.answer.isEmpty, open: true)
            if at == .asking { ApprovalCard(approval: Self.gate) { at = Self.after($0) } }
            if !at.answer.isEmpty {
                ReceiptView(step: at.steps[1])
                MarkdownView(text: at.answer)
                Text(Example.end).voice(.small, Ink.soft)
            }
        } foot: {
            Button("Connect Caboose", action: connect).buttonStyle(MainButton())
        }
        .task { guard at == .reading else { return }; try? await Task.sleep(for: Self.reads); if !Task.isCancelled { at = .asking } }
    }
    /// The example is read for this long before it asks, as the app would.
    private static let reads = Duration.seconds(1.2)
    private static let gate = Approval(step: Example.timer, summary: "Start a 20 minute timer")
    /// No leaves the timer unset; any other answer sets it.
    static func after(_ answer: Approval.Answer) -> Example {
        switch answer {
        case .no: .skipped
        case .once, .always, .stopped: .allowed
        }
    }
}
