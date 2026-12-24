import Testing
@testable import Caboose

/// The Android app has the same test.
struct LineLicencesTests {
    @Test func theListIsReadInParts() {
        let text = "What it\nis.\n\nMore.\n\n==========\n\nMIT License\n\none 1.0.0, https://one.example\ntwo 2.0.0\n\n   Anybody may\n   use it.\n\nNo warranty.\n\n==========\n\nISC License\n\nthree 3.0.0\n\nUse it.\n"
        let all = LineLicences.read(text)
        #expect(all.about == ["What it is.", "More."])
        #expect(all.parts == [
            .init(licence: "MIT License", packages: ["one 1.0.0, https://one.example", "two 2.0.0"], text: ["Anybody may use it.", "No warranty."]),
            .init(licence: "ISC License", packages: ["three 3.0.0"], text: ["Use it."]),
        ])
        #expect(all.rows.map(\.text) == ["What it is.", "More.", "MIT License", "one 1.0.0, https://one.example", "two 2.0.0", "Anybody may use it.", "No warranty.", "ISC License", "three 3.0.0", "Use it."])
        #expect(Set(all.rows.map(\.id)).count == all.rows.count)
    }

    @Test func theFileInTheAppNamesWhatTheLineIsMadeOf() throws {
        let all = try #require(LineLicences.here())
        let packages = all.parts.flatMap(\.packages)
        for name in ["tendril-core", "tendril-runtime", "yamux", "ring", "uniffi", "hyper", "tokio"] { #expect(packages.contains { $0.hasPrefix("\(name) ") }, "\(name)") }
        #expect(all.about.contains { $0.contains("jna") })
        #expect(all.parts.allSatisfy { !$0.licence.isEmpty && !$0.packages.isEmpty && !$0.text.isEmpty })
        #expect(packages.allSatisfy { $0.wholeMatch(of: /[A-Za-z0-9_-]+ [0-9]+\.[0-9]+\S*(, https?:\/\/\S+)?/) != nil })
    }
}
