import Foundation
import Testing
@testable import Caboose

/// Write to cancel opens the provider's page in Caboose's browser, with one line about the bill and the way back to it.
@MainActor @Suite(.serialized) struct CancelSubBrowserTests {
    @Test func writeToCancelOpensTheBrowserBackToTheBill() async {
        Browser.shared.reset()
        openCancelPage("http://127.0.0.1:1/cancel")
        let task = Browser.shared.shown
        // Let the page load finish, so the reset removes its view from the window.
        if let task { try? await until(within: .seconds(10)) { task.drawn } }
        defer { Browser.shared.reset() }
        #expect(task != nil, "the browser panel opens")
        #expect(task?.errand?.what == "Do what the page asks, then go back to the bill.")
        #expect(task?.errand?.back == "Back to the bill")
    }
}
