import SwiftUI

/// The card on top of a trip after its first look, only for a part still open: When? with the days and Not sure yet, or once after Not sure
/// yet the days a booking gave, with Keep these and Change. See "Setup" in docs/design/trip-folder.md.
struct TripSetupCard: View {
    let card: TripSetup.Card, frame: TripFrame?, today: Day
    let days: (String, String) -> Void, unsure: () -> Void, keep: () -> Void, change: () -> Void
    @State private var picking = false
    @Environment(\.dynamicTypeSize) private var type

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            switch card {
            case .when:
                Text("When?").voice(.strong).accessibilityAddTraits(.isHeader)
                Text(frame?.month == true ? "\(frame?.spoken ?? ""). Which days?" : "No booking gives the days yet.").voice(.body).fixedSize(horizontal: false, vertical: true)
                Button("Pick the days") { picking = true }.buttonStyle(MainButton())
                Button("Not sure yet", action: unsure).buttonStyle(OutlineButton())
            case .known(let words):
                Text(TripFrameLine.nbsp(words)).voice(.body).fixedSize(horizontal: false, vertical: true)
                // Stacked at the largest text the main answer comes first, as on Android.
                if type.isAccessibilitySize {
                    Button("Keep these", action: keep).buttonStyle(MainButton())
                    Button("Change", action: change).buttonStyle(OutlineButton()).accessibilityLabel("Change the days")
                } else {
                    Pair {
                        Button("Change", action: change).buttonStyle(OutlineButton()).accessibilityLabel("Change the days")
                        Button("Keep these", action: keep).buttonStyle(MainButton())
                    }
                }
            }
        }
        .padding(14).frame(maxWidth: .infinity, alignment: .leading).card(Ink.amber, fill: Ink.amberFill)
        .sheet(isPresented: $picking) { TripDaysSheet(start: frame?.first ?? today, save: days) }
    }
}

/// A day range: the first day and the last, from the first on.
struct TripDaysSheet: View {
    let start: Day, save: (String, String) -> Void
    @Environment(\.dismiss) private var dismiss
    @State private var first = Date.now
    @State private var last = Date.now
    private static let calendar: Calendar = { var c = Calendar(identifier: .gregorian); c.timeZone = .current; return c }()

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 14) {
                Display("Pick the days", 28).accessibilityAddTraits(.isHeader)
                DatePicker("First day", selection: $first, displayedComponents: .date).datePickerStyle(.row).voice(.body)
                    .frame(minHeight: 48).onChange(of: first) { if last < first { last = first } }
                DatePicker("Last day", selection: $last, in: first..., displayedComponents: .date).datePickerStyle(.row).voice(.body).frame(minHeight: 48)
                Pair {
                    Button("Cancel") { dismiss() }.buttonStyle(OutlineButton())
                    Button("Save") { save(Day(first, .current).iso, Day(max(first, last), .current).iso); dismiss() }.buttonStyle(MainButton())
                }
            }
            .padding(20).frame(maxWidth: .infinity, alignment: .leading)
        }
        .grounded()
        .onAppear {
            let d = Self.calendar.date(from: DateComponents(year: start.year, month: start.month, day: start.day, hour: 12)) ?? .now
            first = d; last = d
        }
        .presentationDetents([.medium, .large])
    }
}
