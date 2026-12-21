import Foundation
import Testing
@testable import Caboose

/// By search-where.json, which the Android app runs too. No request leaves the test.
struct SearchWhereTests {
    private func where_(_ c: JSON) -> SearchWhere { SearchWhere(country: c["country"]?.text ?? "", language: c["language"]?.text ?? "") }

    @Test func theTailNamesThePhonesCountryAndLanguage() throws {
        let cases = try #require(vectors("search-where")["lines"]?.items)
        #expect(cases.count == 3)
        for c in cases {
            let line = c["line"]?.text ?? ""
            #expect(SearchWhere.line(where_(c)) == line)
            let tail = Prompt.tail("Hausarzt 48213", system: "", memories: [], now: Date(timeIntervalSince1970: 1_797_843_600), zone: TimeZone(identifier: "Europe/Berlin")!, phone: where_(c))
            #expect(line.isEmpty || tail.contains(line))
        }
    }

    @Test func thePhoneGivesItsRegionAndThePersonsLanguage() {
        #expect(SearchWhere.phone("", region: "DE", phoneLanguage: "de") == SearchWhere(country: "DE", language: "de"))
        #expect(SearchWhere.phone("en", region: "DE", phoneLanguage: "de") == SearchWhere(country: "DE", language: "en"))
        #expect(SearchWhere.code("uk") == "GB" && SearchWhere.code("Germany") == "")
    }

    @Test func eachServiceGetsTheCountryAndLanguageItTakes() throws {
        let cases = try #require(vectors("search-where")["requests"]?.items)
        for c in cases {
            let w = where_(c), kind = c["kind"]?.text ?? "", absent = (c["absent"]?.items ?? []).compactMap(\.text)
            if kind == "duckduckgo" {
                let form = String(decoding: Web.duckRequest("q", where: w).httpBody ?? Data(), as: UTF8.self)
                var got: [String: String] = [:]
                for pair in form.split(separator: "&") { let kv = pair.split(separator: "=", maxSplits: 1).map(String.init); if kv.count == 2 { got[kv[0]] = kv[1] } }
                for f in c["form"]?.fields ?? [] { #expect(got[f.key] == f.value.text, "\(kind) \(w)") }
                for a in absent { #expect(got[a] == nil, "\(kind) \(w)") }
                continue
            }
            let k = try #require(SearchKind(rawValue: kind))
            let r = try SearchProvider(k, url: kind == "searxng" ? "https://searx.example" : "", key: "k").request("q", where: w)
            let items = URLComponents(url: r.url!, resolvingAgainstBaseURL: false)?.queryItems ?? []
            let body = r.httpBody.flatMap { JSON.parse(String(decoding: $0, as: UTF8.self)) }
            for f in c["query"]?.fields ?? [] { #expect(items.first { $0.name == f.key }?.value == f.value.text, "\(kind) \(w) \(f.key)") }
            for f in c["body"]?.fields ?? [] { #expect(body?[f.key] == f.value, "\(kind) \(w) \(f.key)") }
            for a in absent { #expect(!items.contains { $0.name == a } && body?[a] == nil, "\(kind) \(w) \(a)") }
        }
    }

    @Test func aPlaceIsResolvedOnThePhoneInOneStep() async throws {
        let cases = try #require(vectors("search-where")["places"]?.items)
        for c in cases {
            let found = c["found"]?.items?.map { FoundPlace(town: $0["town"]?.text ?? "", country: $0["country"]?.text ?? "") }
            let place = c["place"]?.text ?? ""
            var asked: [String] = []
            let r = await SearchPlace.resolve(c["query"]?.text ?? "", place: place, country: c["country"]?.text ?? "", phone: SearchWhere(country: c["phone"]?.text ?? "", language: "en")) { asked.append($0); return found }
            #expect(r.query == c["want_query"]?.text, "\(c["about"]?.text ?? "")")
            #expect(r.where.country == c["want_country"]?.text, "\(c["about"]?.text ?? "")")
            #expect(asked == (place.isEmpty ? [] : [place]))
        }
    }

    @Test func theSearchToolAsksForTheResolvedCountry() {
        #expect(SearchWhere.$asked.withValue("fr") { SearchWhere.now("de").country } == "FR")
    }
}
