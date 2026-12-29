import Testing
@testable import Caboose

/// The page of a search service says all that goes along with the words, and nothing that does not. No request leaves the test.
struct SearchLeavesTests {
    @Test(arguments: [SearchKind.brave, .mojeek, .tavily, .staan, .searxng, .duckduckgo]) func aServiceThatTakesACountryAndALanguageSaysSo(_ k: SearchKind) {
        #expect(SearchLeaves.words(k).contains(" Your country, or that of a place you named, and your language go with them."))
    }
    @Test func oneOfTheTwo() {
        for k in [SearchKind.kagi, .firecrawl] { #expect(SearchLeaves.words(k).contains(" Your country, or that of a place you named, goes with them."), "\(k)") }
        #expect(SearchLeaves.words(.wikipedia).contains(" Your language goes with them."))
    }
    @Test func aServiceThatTakesNoneDoesNotClaimIt() {
        for k in [SearchKind.exa, .parallel] { #expect(!SearchLeaves.words(k).contains("with them"), "\(k)") }
        #expect(SearchLeaves.words(.exa) == "The words searched for go from this phone to Exa, never through your server. Exa may keep the words searched for and train on them. The query is cut at 400 characters, and the app sends its name and version and your key if you gave one.")
    }
}
