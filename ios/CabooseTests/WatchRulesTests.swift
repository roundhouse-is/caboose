import Foundation
import Testing
@testable import Caboose

/// The rules of a price watch, by the cases that the Android app reads too.
struct WatchRulesTests {
    private func cases(_ key: String) throws -> [JSON] { let l = try #require(vectors("price-watch")[key]?.items); #expect(!l.isEmpty); return l }
    private func name(_ c: JSON) -> Comment { "\(c["name"]?.text ?? c.encoded)" }
    private func plain(_ s: String) -> String { s.replacingOccurrences(of: ShopMoney.nbsp, with: " ") }

    @Test func aDropIsMeasuredAgainstTheRightPrice() throws {
        for c in try cases("drops") {
            let pages = (c["pages"]?.items ?? []).map { p in
                WatchRules.Page(id: p["id"]?.text ?? "", checks: (p["rows"]?.items ?? []).map { WatchRules.Check(day: $0["day"]?.text ?? "", total: $0["cents"]?.count ?? 0, sold: $0["sold"]?.flag ?? false, item: $0["item"]?.count,
                    sent: $0["open"]?.flag != true, currency: $0["currency"]?.text ?? "EUR") },
                    told: p["told"]?.items?.compactMap(\.count) ?? [], void: p["void"]?.flag ?? false)
            }
            let want = (c["expect"]?.items ?? []).map { WatchRules.Drop(id: $0["id"]?.text ?? "", total: $0["cents"]?.count ?? 0, low: $0["low"]?.count ?? 0, price: $0["why"]?.text == "price", sent: $0["open"]?.flag != true) }
            #expect(WatchRules.drops(c["kind"]?.text ?? "", pages, target: c["target"]?.count ?? 0, today: c["today"]?.text ?? "", currency: c["targetCurrency"]?.text ?? "EUR") == want, name(c))
        }
    }
    @Test func onlyOneCurrencyIsCompared() throws {
        for c in try cases("units") { #expect(WatchRules.unit(target: c["target"]?.text ?? "", c["pages"]?.items?.compactMap(\.text) ?? []) == c["expect"]?.text, name(c)) }
    }
    private func told(_ d: JSON) -> WatchRules.Told {
        var t = WatchRules.Told(name: d["name"]?.text ?? "", shop: d["shop"]?.text ?? "", price: d["cents"]?.count ?? 0, low: d["low"]?.count ?? 0)
        t.currency = d["currency"]?.text ?? "EUR"; t.target = d["target"]?.count ?? -1; t.piece = d["piece"]?.text ?? ""
        t.sent = d["open"]?.flag != true; t.page = d["page"]?.text ?? ""
        return t
    }
    @Test func theNoticeNamesTheBiggestDrop() throws {
        for c in try cases("notices") {
            let got = WatchRules.notice((c["drops"]?.items ?? []).map(told))
            #expect([plain(got.title), plain(got.body)] == [c["title"]?.text, c["body"]?.text], name(c))
        }
    }
    @Test func aPageIsNamedWhenItIsNotWhatWasAsked() throws {
        for c in try cases("titles") { #expect(WatchRules.title(asked: c["asked"]?.text ?? "", title: c["title"]?.text ?? "", host: c["host"]?.text ?? "") == c["expect"]?.text, name(c)) }
    }
    @Test func shopsThatAllowACheckComeFirst() throws {
        for c in try cases("choose") {
            let got = WatchRules.choose((c["finds"]?.items ?? []).map { WatchRules.Find(url: $0["url"]?.text ?? "", total: $0["cents"]?.count ?? 0, closed: $0["closed"]?.flag ?? false) }, have: c["have"]?.count ?? 0)
            #expect(got == (c["expect"]?.items ?? []).map { "https://\($0.text ?? "").example/p" }, name(c))
        }
    }
    @Test func oneWatchLooksForMoreOnADay() throws {
        for c in try cases("turn") {
            let all = (c["watches"]?.items ?? []).map { WatchRules.Waits(id: $0["id"]?.text ?? "", next: $0["next"]?.text ?? "", bare: $0["bare"]?.flag ?? false, gap: $0["gap"]?.flag ?? false) }
            #expect(WatchRules.turn(all, today: c["today"]?.text ?? "") == c["expect"]?.text, name(c))
        }
    }
    @Test func theNextLookIsInAWeekOrTomorrow() throws {
        for c in try cases("next") {
            let got = WatchRules.next(c["outcome"]?.text ?? "", empty: c["empty"]?.count ?? 0, today: try #require(Day(c["today"]?.text ?? "")))
            #expect(got.day == c["next"]?.text, name(c)); #expect(got.empty == c["left"]?.count, name(c))
        }
    }
    @Test func thePageSaysWhyNothingIsWatched() throws {
        for c in try cases("states") {
            let got = WatchRules.shows(on: c["on"]?.count ?? 0, doubts: c["doubts"]?.count ?? 0, live: c["live"]?.flag ?? false, fault: c["fault"]?.text ?? "", searchOn: c["searchOn"]?.flag ?? true, link: c["link"]?.flag ?? false)
            #expect(got.rawValue == c["expect"]?.text, name(c))
        }
    }
    @Test func theRowSaysTheCheapest() throws {
        for c in try cases("rows") {
            let cents = c["cents"]?.count ?? 0, price = cents < 0 ? "" : WatchRules.money(cents), kind = c["kind"]?.text ?? "", n = c["count"]?.count ?? 0, shop = c["shop"]?.text ?? ""
            #expect([plain(WatchRules.row(kind, n, price, shop)), plain(WatchRules.chat(kind, n, price, shop))] == [c["expect"]?.text, c["chat"]?.text], name(c))
        }
        for c in try cases("heads") { #expect([WatchRules.head(c["kind"]?.text ?? "", c["count"]?.count ?? 0), WatchRules.rest(c["kind"]?.text ?? "")] == [c["head"]?.text, c["rest"]?.text], name(c)) }
        for c in try cases("looking") { #expect(WatchRules.looking(c["read"]?.count ?? 0, c["pages"]?.count ?? 0) == c["expect"]?.text, name(c)) }
    }
    @Test func aPageLeavesOnTheSecondDayItIsGone() throws {
        for c in try cases("gone") { #expect(WatchRules.leaves(goneSince: c["since"]?.text ?? "", today: c["today"]?.text ?? "") == c["expect"]?.flag, name(c)) }
    }
    @Test func withoutAnAnswerEachFindStandsForItself() throws {
        for c in try cases("kinds") { #expect(WatchRules.kind(c["chance"]?.double) == c["expect"]?.text, name(c)) }
    }
}
