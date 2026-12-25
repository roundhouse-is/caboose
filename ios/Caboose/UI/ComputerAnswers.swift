import SwiftUI

/// Above the message field, while the first question waits for a service that the person has not seen: who answers, and where it stands. It is
/// disabled while the computer hears of the choice. The chat does not ask a computer yet, so nothing shows it there.
struct ComputerAnswers: View {
    let by: WhoAnswers.NotSeen, computer: String?, onNotThis: () -> Void, onGoOn: () -> Void
    var body: some View {
        let line = ComputerWords.answers(by.service, name: computer)
        VStack(alignment: .leading, spacing: 12) {
            VStack(alignment: .leading, spacing: 4) { Text(line.title).voice(.strong); if !line.rest.isEmpty { Text(line.rest).voice(.small) } }.accessibilityElement(children: .combine)
            let on = Button(ComputerWords.goOn, action: onGoOn).buttonStyle(MainButton())
            if by.mayRefuse { TwoButtons { Button(ComputerWords.notThis, action: onNotThis).buttonStyle(MayBeOff(beside: true)) } main: { on } } else { on }
        }
        .fixedSize(horizontal: false, vertical: true).padding(14).frame(maxWidth: .infinity, alignment: .leading).card()
        .onAppear { AccessibilityNotification.Announcement("\(line.title) \(line.rest)").post() }
    }
}
