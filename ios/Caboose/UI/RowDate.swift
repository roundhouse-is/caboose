import SwiftUI

/// A day or a time in a form, with its label. The system's row keeps both on one line, and at the accessibility text sizes that leaves the
/// label no width: it breaks into one letter per line, and the row turns into an empty gap. There the label stands on its own line.
struct RowDateStyle: DatePickerStyle {
    func makeBody(configuration: Configuration) -> some View { RowDate(c: configuration) }

    private struct RowDate: View {
        let c: Configuration
        @Environment(\.dynamicTypeSize) private var type

        var body: some View {
            if type.isAccessibilitySize {
                VStack(alignment: .leading, spacing: 6) {
                    c.label.fixedSize(horizontal: false, vertical: true).accessibilityHidden(true)
                    picker.labelsHidden()
                }
                .frame(maxWidth: .infinity, alignment: .leading)
            } else {
                picker
            }
        }

        private var picker: some View {
            DatePicker(selection: c.$selection, in: (c.minimumDate ?? .distantPast)...(c.maximumDate ?? .distantFuture), displayedComponents: c.displayedComponents) { c.label }
                .datePickerStyle(.compact)
        }
    }
}

extension DatePickerStyle where Self == RowDateStyle {
    static var row: RowDateStyle { RowDateStyle() }
}
