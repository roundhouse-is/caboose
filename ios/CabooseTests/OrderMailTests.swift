import Foundation
import Testing
@testable import Caboose

/// Order facts and carrier tracking links from invented mails, shared with the Android tests.
@MainActor struct OrderMailTests {
    private let doc: JSON
    init() throws { doc = try vectors("orders") }
    private func s(_ o: JSON, _ k: String) -> String { o[k]?.text ?? "" }

    @Test func orderFactsLabelAddressAndKeepOnlyStatedStatus() throws {
        for c in doc["orders"]?.items ?? [] {
            let f = MailOrder.of(s(c, "text")), name = s(c, "name")
            #expect(f.status == s(c, "status"), "\(name)")
            #expect(f.address == s(c, "address"), "\(name)")
            #expect(f.delivered == (c["delivered"]?.flag ?? false), "\(name)")
            let text = f.lines.joined(separator: "\n")
            if !s(c, "status").isEmpty { #expect(text.contains("Status: \(s(c, "status"))"), "\(name)") }
            if !s(c, "address").isEmpty {
                #expect(text.contains((c["delivered"]?.flag == true ? "Delivered to: " : "Ships to: ") + s(c, "address")), "\(name)")
                if c["delivered"]?.flag != true { #expect(!text.contains("Delivered to:"), "\(name): a delivery address is not delivered") }
            }
            if s(c, "status").isEmpty { #expect(!text.contains("Status:"), "\(name)") }
        }
    }

    @Test func everyCarrierBuildsItsOwnTrackingLinkFromItsNumber() throws {
        for c in doc["tracking"]?.items ?? [] {
            let l = Tracking.links(s(c, "text"), (c["links"]?.items ?? []).compactMap(\.text)), name = s(c, "name")
            #expect(l == [TrackingLink(carrier: s(c, "carrier"), number: s(c, "number"), url: s(c, "url"))], "\(name): \(l)")
        }
    }

    @Test func carrierTableCoversTheSevenCarriers() {
        #expect(Tracking.carriers.map(\.name) == ["DPD", "DHL", "Hermes", "GLS", "UPS", "Deutsche Post", "FedEx"])
    }
}
