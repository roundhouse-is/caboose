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
                Text("Private tasks").voice(.body)
            }
            .tint(Ink.green)
            .accessibilityHint(PrivateWords.card)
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
            foot(PrivateWords.card)
        }
        .id("browser")
        .listRowBackground(Ink.surface)
        .task { await refresh() }
        .onChange(of: phase) { if phase == .active { Task { await refresh() } } }
    }

    private func refresh() async { sites = await store.signedInSites() }
}
