import SwiftUI

/// A plain cover in theme colours over the window while a screen under the lock shows and the app is inactive.
struct AppCover: View {
    var body: some View {
        ZStack {
            Ink.ground
            Display("Caboose", 34)
        }
        .ignoresSafeArea()
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel("Caboose")
        .accessibilityIdentifier("lock-cover")
    }
}
