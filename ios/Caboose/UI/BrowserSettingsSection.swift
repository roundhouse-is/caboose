import SwiftUI
import WebKit

/// The agent browser's private switch and the sites whose cookies the browser holds.
struct BrowserSettingsSection: View {
    @Environment(AppModel.self) private var app
    @Environment(\.scenePhase) private var phase
    @State private var store = BrowserStore.shared
    @State private var sites: [String] = []

    var body: some View {
        @Bindable var app = app
        Section {
            Toggle(isOn: $app.settings.privateBrowser) {
                VStack(alignment: .leading, spacing: 2) {
                    Text("Private tasks").voice(.body)
                    Text(PrivateWords.card).voice(.small, Ink.soft)
                }
            }
            .tint(Ink.green)
            if sites.isEmpty {
                Text("No saved sign-ins.").voice(.small, Ink.soft)
            } else {
                Text("Signed-in sites").voice(.smallStrong, Ink.soft)
                ForEach(sites, id: \.self) { host in
                    HStack(spacing: 10) {
                        Lamp(color: Ink.green)
                        Text(host).voice(.mono).lineLimit(2).frame(maxWidth: .infinity, alignment: .leading)
                        Button("Sign out") { Task { await store.signOut(host); await refresh() } }
                            .buttonStyle(WordButton()).accessibilityLabel("Sign out of \(host)")
                    }
                    .accessibilityElement(children: .contain)
                }
                Button("Clear all sign-ins") { Task { await store.clearAll(); await refresh() } }
                    .voice(.body, Ink.redText).accessibilityLabel("Clear all sign-ins, sign out of all sites")
            }
        } header: { head("Browser") } footer: {
            foot("Caboose keeps sign-ins in its own browser, not in Safari.")
        }
        .id("browser")
        .listRowBackground(Ink.surface)
        .task { await refresh() }
        .onChange(of: phase) { if phase == .active { Task { await refresh() } } }
    }

    private func refresh() async { sites = await store.signedInSites() }
}
