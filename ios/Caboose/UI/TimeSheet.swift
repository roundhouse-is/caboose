import SwiftUI

/// A booking whose time is asked for: its entry, and its kind for the words after it.
struct MissingTimeOf: Identifiable {
    let id: Int, type: String, ask: MissingTime.Ask
}

/// The clock for the missing time of a booking: which booking, on which day and by the clocks of which town.
struct TimeSheet: View {
    /// `save` has the minutes of the day.
    let ask: MissingTime.Ask, save: (Int) -> Void
    @Environment(\.dismiss) private var dismiss
    @State private var at = calendar.date(from: DateComponents(year: 2000, month: 1, day: 1, hour: 12)) ?? .now
    private static let calendar = Calendar(identifier: .gregorian)
    var body: some View {
        SheetPage(title: ask.question) {
            VStack(alignment: .leading, spacing: 4) {
                Text(ask.about).voice(.strong)
                Text(ask.whose).voice(.body)
            }
            .fixedSize(horizontal: false, vertical: true)
            DatePicker("Time", selection: $at, displayedComponents: .hourAndMinute).datePickerStyle(.wheel).labelsHidden().environment(\.locale, Locale(identifier: "en_GB")).frame(maxWidth: .infinity)
            ActionPair {
                Button("Cancel") { dismiss() }.buttonStyle(OutlineButton())
            } main: {
                Button("Save") {
                    let c = Self.calendar.dateComponents([.hour, .minute], from: at)
                    dismiss(); save((c.hour ?? 0) * 60 + (c.minute ?? 0))
                }.buttonStyle(MainButton())
            }
        }
    }
}

/// What stands where the time of a booking would stand, and the button that asks for it.
struct NoTime: View {
    let ask: MissingTime.Ask
    var large = false
    let run: () -> Void
    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            Text(ask.says).voice(large ? .title : .lead, Ink.amberText).fontWeight(.bold).fixedSize(horizontal: false, vertical: true)
            Button(MissingTime.add, action: run).buttonStyle(OutlineButton()).accessibilityLabel(ask.spoken)
        }
        .padding(.bottom, 4)
    }
}
