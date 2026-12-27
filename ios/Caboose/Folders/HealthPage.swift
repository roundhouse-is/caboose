import Foundation

/// Pure checks for a practice search, its page choice and the page's notices, matching `health.json`.
nonisolated extension HealthCheck {
    struct PracticeHit: Equatable, Sendable {
        var name: String, address: String, site: String, quote: String
    }

    struct PageNotice: Equatable, Sendable {
        var kind: String, from: String, to: String, doctor: String, text: String, quote: String
    }

    struct PageOrder: Equatable, Sendable {
        var ways: [String], quote: String
    }

    struct PageResult: Equatable, Sendable {
        var notices: [PageNotice], order: PageOrder, orderMail: String, phone: String, phoneQuote: String
    }

    private static func object(_ raw: String) -> JSON? {
        let t = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        if let p = JSON.parse(t), p.fields != nil { return p }
        guard let a = t.firstIndex(of: "{"), let b = t.lastIndex(of: "}"), a < b else { return nil }
        let sub = String(t[a...b])
        let p = JSON.parse(sub)
        return p?.fields == nil ? nil : p
    }

    private static func s(_ j: JSON, _ k: String) -> String {
        switch j[k] {
        case .string(let v): v.trimmingCharacters(in: .whitespacesAndNewlines)
        case .number(let v): v
        default: ""
        }
    }

    static func practice(_ results: String, _ answer: String) -> [PracticeHit] {
        guard let o = object(answer) else { return [] }
        var out: [PracticeHit] = []
        for p in (o["practices"]?.items ?? []) {
            let quote = s(p, "quote"), name = s(p, "name")
            guard !quote.isEmpty, !name.isEmpty, FolderCheck.find(results, quote) != nil else { continue }
            guard quote.range(of: name, options: .caseInsensitive) != nil else { continue }
            let addrRaw = s(p, "address")
            let address = !addrRaw.isEmpty && quote.range(of: addrRaw, options: .caseInsensitive) != nil ? addrRaw : ""
            let rawSite = s(p, "site")
            let site = !rawSite.isEmpty && results.contains(rawSite) && (rawSite.hasPrefix("http://") || rawSite.hasPrefix("https://")) ? rawSite : ""
            if out.contains(where: { $0.name.caseInsensitiveCompare(name) == .orderedSame && $0.address.caseInsensitiveCompare(address) == .orderedSame }) { continue }
            out.append(PracticeHit(name: name, address: address, site: site, quote: quote))
            if out.count >= 3 { break }
        }
        return out
    }

    private static func host(_ url: String) -> String? {
        URL(string: url)?.host?.lowercased()
    }

    static func pageChoice(_ links: [String], _ site: String, _ answer: String) -> String {
        guard let o = object(answer) else { return "" }
        let page = s(o, "page")
        guard !page.isEmpty, links.contains(page), page.hasPrefix("http://") || page.hasPrefix("https://") else { return "" }
        guard let sh = host(site), let ph = host(page), !sh.isEmpty, !ph.isEmpty else { return "" }
        return ph == sh || ph.hasSuffix("." + sh) ? page : ""
    }

    private static var emailShape: Finder { Finder(#"^[^@\s]+@[^@\s]+\.[^@\s]+$"#) }

    static func page(_ page: String, _ answer: String, today: Day) -> PageResult {
        let empty = PageResult(notices: [], order: PageOrder(ways: [], quote: ""), orderMail: "", phone: "", phoneQuote: "")
        guard let o = object(answer) else { return empty }
        var notices: [PageNotice] = []
        var noticeQuotes: [String] = []
        for n in (o["notices"]?.items ?? []) {
            let quote = s(n, "quote")
            guard !quote.isEmpty, FolderCheck.find(page, quote) != nil else { continue }
            let kind = s(n, "kind").lowercased()
            guard ["closed", "away", "offer"].contains(kind) else { continue }
            let text = s(n, "text"), doctor = s(n, "doctor")
            if kind == "offer" {
                notices.append(PageNotice(kind: kind, from: "", to: "", doctor: "", text: text, quote: quote))
                noticeQuotes.append(quote)
            } else {
                guard let from = Day(s(n, "from")), let to = Day(s(n, "to")), from <= to, to <= today.plus(months: 12) else { continue }
                notices.append(PageNotice(kind: kind, from: from.iso, to: to.iso, doctor: doctor, text: text, quote: quote))
                noticeQuotes.append(quote)
            }
        }
        let ord = o["order"]
        let oqRaw = ord.map { s($0, "quote") } ?? ""
        let orderQuote = !oqRaw.isEmpty && FolderCheck.find(page, oqRaw) != nil ? oqRaw : ""
        let allowed = ["app", "form", "phone", "mail", "in_person"]
        var ways: [String] = []
        if !orderQuote.isEmpty {
            for el in (ord?["ways"]?.items ?? []) {
                guard let w = el.text?.trimmingCharacters(in: .whitespacesAndNewlines).lowercased(), allowed.contains(w), !ways.contains(w) else { continue }
                ways.append(w)
            }
        }
        let mailRaw = s(o, "order_mail")
        let quotes = noticeQuotes + (orderQuote.isEmpty ? [] : [orderQuote])
        let mail = !mailRaw.isEmpty && emailShape.hit(mailRaw) && quotes.contains(where: { $0.contains(mailRaw) }) ? mailRaw : ""
        let phoneRaw = s(o, "phone"), phoneQuoteRaw = s(o, "phone_quote")
        let phoneOk = !phoneRaw.isEmpty && !phoneQuoteRaw.isEmpty && FolderCheck.find(page, phoneQuoteRaw) != nil && phoneQuoteRaw.range(of: phoneRaw, options: .caseInsensitive) != nil
        return PageResult(
            notices: notices,
            order: PageOrder(ways: ways, quote: orderQuote),
            orderMail: mail,
            phone: phoneOk ? phoneRaw : "",
            phoneQuote: phoneOk ? phoneQuoteRaw : ""
        )
    }
}

/// Reading a practice's page politely, with the same choices as Android.
nonisolated enum HealthPage {
    static let robots = "robots"
    static let answered = "answered"

    struct Preview: Equatable, Sendable {
        let hit: HealthCheck.PracticeHit
        let page: String
        let title: String
        var wayQuote = ""
        var ways: [String] = []
        var mail = ""
        var phone = ""

        init(hit: HealthCheck.PracticeHit, page: String, title: String, wayQuote: String = "", ways: [String] = [], mail: String = "", phone: String = "") {
            self.hit = hit; self.page = page; self.title = title
            self.wayQuote = wayQuote; self.ways = ways; self.mail = mail; self.phone = phone
        }
    }

    struct Fetched: Equatable, Sendable {
        let status: Int, body: String, etag: String, modified: String, url: String, fault: String
    }

    static func input(_ body: String, id: String, from: String) -> String {
        MailText.wrap(id: id, from: from, subject: "", date: "", body: body)
    }

    static func practiceInput(_ results: String) -> String { input(results, id: "practice-search", from: "Web search results") }
    static func linksInput(_ links: String) -> String { input(links, id: "practice-links", from: "The links of the practice's site") }
    static func pageInput(_ text: String) -> String { input(text, id: "practice-page", from: "The practice's page") }

    static func practicePick(_ language: String) -> String { HealthWords.practicePick + "\n" + PersonLanguage.line(language) }
    static func practicePage(_ language: String) -> String { HealthWords.practicePage + "\n" + PersonLanguage.line(language) }
    static func pageRead(_ today: String, _ language: String) -> String {
        HealthWords.pageRead.replacingOccurrences(of: "{today}", with: today).replacingOccurrences(of: "{language}", with: language) + "\n" + PersonLanguage.line(language)
    }

    static func minuteFor(_ random: inout SystemRandomNumberGenerator) -> Int { 420 + Int.random(in: 0..<180, using: &random) }
    static func minute(_ info: PracticeInfo) -> Int { (420...599).contains(info.minute) ? info.minute : 420 + Int.random(in: 0..<180) }

    static func nextRun(_ now: Moment, _ minute: Int) -> Moment {
        let m = min(max(minute, 420), 599)
        let at = Moment(now.day, m)
        return at > now ? at : Moment(now.day.plus(days: 1), m)
    }

    static func due(_ info: PracticeInfo, nowMs: Int64, zone: TimeZone, force: Bool = false) -> Bool {
        if info.page.isEmpty { return false }
        if force { return true }
        if info.checked <= 0 { return true }
        if nowMs - info.checked >= 12 * 3_600_000 { return true }
        let now = Moment(Date(timeIntervalSince1970: Double(nowMs) / 1000), zone)
        let last = Moment(Date(timeIntervalSince1970: Double(info.checked) / 1000), zone)
        return !(now < nextRun(last, minute(info)))
    }

    static func seenDay(_ info: PracticeInfo, _ zone: TimeZone) -> Day? {
        info.checked <= 0 ? nil : Day(Date(timeIntervalSince1970: Double(info.checked) / 1000), zone)
    }

    static func faultDay(_ info: PracticeInfo, _ zone: TimeZone) -> Day? {
        info.faultSince <= 0 ? nil : Day(Date(timeIntervalSince1970: Double(info.faultSince) / 1000), zone)
    }

    static func noticeTitle(_ e: FolderEntry) -> String {
        let n = HealthOrders.parseNotice(e)
        if !e.value.isEmpty { return e.value }
        func day(_ iso: String) -> String { Day(iso).map { HealthOrders.dayMonth($0) } ?? iso }
        switch n.kind {
        case "offer": return e.quote
        case "away": return [n.doctor.isEmpty ? "A doctor" : n.doctor, "away", day(n.from), n.to.isEmpty ? "" : "to \(day(n.to))"].filter { !$0.isEmpty }.joined(separator: " ")
        case "closed": return ["Closed", day(n.from), n.to.isEmpty ? "" : "to \(day(n.to))"].filter { !$0.isEmpty }.joined(separator: " ")
        default: return e.quote
        }
    }

    static func currentNotices(_ entries: [FolderEntry], today: Day) -> [FolderEntry] {
        entries.filter { $0.kind == .notice && $0.sure && !$0.gone }.filter { e in
            let n = HealthOrders.parseNotice(e)
            if n.kind == "offer" || n.to.isEmpty { return true }
            return Day(n.to).map { $0 >= today } ?? true
        }.sorted { a, b in
            let na = HealthOrders.parseNotice(a), nb = HealthOrders.parseNotice(b)
            let oa = na.kind == "offer" ? 1 : 0, ob = nb.kind == "offer" ? 1 : 0
            if oa != ob { return oa < ob }
            let fa = na.from.isEmpty ? "9999" : na.from, fb = nb.from.isEmpty ? "9999" : nb.from
            if fa != fb { return fa < fb }
            return a.id < b.id
        }
    }

    static func pastNotices(_ entries: [FolderEntry], today: Day) -> [FolderEntry] {
        entries.filter { $0.kind == .notice && $0.sure && !$0.gone }.filter { e in
            let n = HealthOrders.parseNotice(e)
            return n.kind != "offer" && !n.to.isEmpty && (Day(n.to).map { $0 < today } ?? false)
        }
    }

    // MARK: Network

    static let session: URLSession = {
        let c = URLSessionConfiguration.ephemeral
        c.timeoutIntervalForRequest = 20
        return URLSession(configuration: c)
    }()

    private static let dayKey = "health.robots"

    private static func robotsAllowed(scheme: String, host: String, path: String, now: Date, zone: TimeZone) async -> Robots.Answer {
        let today = Day(now, zone).iso
        let key = "\(dayKey).\(host)"
        if let d = UserDefaults.standard.dictionary(forKey: key), (d["day"] as? String) == today,
           let status = d["status"] as? Int, let body = d["body"] as? String {
            return Robots.allows(body: body, status: status, path: path)
        }
        guard let u = URL(string: "\(scheme)://\(host)/robots.txt") else { return .notnow }
        var r = URLRequest(url: u)
        r.setValue(Web.agent, forHTTPHeaderField: "User-Agent")
        var status = 0, body = ""
        if let got = try? await session.data(for: r), let http = got.1 as? HTTPURLResponse {
            status = http.statusCode
            body = String(decoding: got.0.prefix(200_000), as: UTF8.self)
        }
        if status != 0 && !(500..<600).contains(status) {
            UserDefaults.standard.set(["day": today, "status": status, "body": body], forKey: key)
        }
        return Robots.allows(body: body, status: status, path: path)
    }

    static func fetch(_ urlString: String, _ info: PracticeInfo?, conditional: Bool, now: Date = .now, zone: TimeZone = .current) async -> Fetched {
        guard let url = URL(string: urlString), let scheme = url.scheme?.lowercased(), ["http", "https"].contains(scheme), let host = url.host?.lowercased(), !host.isEmpty else {
            return Fetched(status: 0, body: "", etag: "", modified: "", url: urlString, fault: answered)
        }
        let path = (url.path.isEmpty ? "/" : url.path) + (url.query.map { "?\($0)" } ?? "")
        let allowed = await HealthPage.robotsAllowed(scheme: scheme, host: host, path: path, now: now, zone: zone)
        if allowed == .refused { return Fetched(status: 0, body: "", etag: "", modified: "", url: urlString, fault: robots) }
        if allowed == .notnow { return Fetched(status: 0, body: "", etag: "", modified: "", url: urlString, fault: answered) }
        var req = URLRequest(url: url)
        req.setValue(Web.agent, forHTTPHeaderField: "User-Agent")
        req.setValue("text/html,text/plain;q=0.9,*/*;q=0.5", forHTTPHeaderField: "Accept")
        if conditional, let info {
            if !info.etag.isEmpty { req.setValue(info.etag, forHTTPHeaderField: "If-None-Match") }
            if !info.modified.isEmpty { req.setValue(info.modified, forHTTPHeaderField: "If-Modified-Since") }
        }
        guard let got = try? await session.data(for: req), let http = got.1 as? HTTPURLResponse else {
            return Fetched(status: 0, body: "", etag: "", modified: "", url: urlString, fault: answered)
        }
        let data = got.0
        let etag = http.value(forHTTPHeaderField: "ETag") ?? "", mod = http.value(forHTTPHeaderField: "Last-Modified") ?? ""
        let final = http.url?.absoluteString ?? urlString
        if http.statusCode == 304 { return Fetched(status: 304, body: "", etag: etag, modified: mod, url: final, fault: "") }
        if !(200..<300).contains(http.statusCode) { return Fetched(status: http.statusCode, body: "", etag: etag, modified: mod, url: final, fault: answered) }
        let capped = data.prefix(3_000_000)
        let body: String
        if http.textEncodingName?.lowercased().hasPrefix("iso-8859") == true {
            body = String(data: capped, encoding: .isoLatin1) ?? ""
        } else {
            body = String(decoding: capped, as: UTF8.self)
        }
        return Fetched(status: http.statusCode, body: body, etag: etag, modified: mod, url: final, fault: "")
    }

    static func preview(_ hit: HealthCheck.PracticeHit, ask: (String, String) async throws -> String, language: String, now: Date = .now, zone: TimeZone = .current) async throws -> Preview {
        let site = hit.site.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !site.isEmpty else { throw ToolFault("This practice has no web page.") }
        let home = await HealthPage.fetch(site, nil, conditional: false, now: now, zone: zone)
        if home.fault == robots { throw ToolFault(HealthWords.robotsRefused) }
        guard (200..<300).contains(home.status) else { throw ToolFault("The practice's page could not be read.") }
        let base = URL(string: home.url) ?? URL(string: site)
        let doc = Web.facts(html: home.body, at: base)
        let links = doc.links
        let lines = links.map { "\($0.url)\t\($0.label)" }.joined(separator: "\n")
        let system = practicePage(language), input = linksInput(lines)
        var page = HealthCheck.pageChoice(links.map(\.url), site, try await ask(system, input))
        if page.isEmpty { page = HealthCheck.pageChoice(links.map(\.url), site, try await ask(system, input)) }
        let homeUrl = home.url.isEmpty ? site : home.url
        let chosen = page.isEmpty ? homeUrl : page
        let chosenFetch = chosen == homeUrl ? home : await fetch(chosen, nil, conditional: false, now: now, zone: zone)
        let chosenBase = URL(string: chosenFetch.url.isEmpty ? chosen : chosenFetch.url) ?? URL(string: chosen)
        let chosenDoc = chosen == homeUrl ? doc : Web.facts(html: chosenFetch.body, at: chosenBase)
        var title = chosenDoc.title
        if title.isEmpty { title = URL(string: chosen)?.host ?? "" }
        var read: HealthCheck.PageResult?
        let text = chosenDoc.text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ? chosenFetch.body.trimmingCharacters(in: .whitespacesAndNewlines) : chosenDoc.text
        if !text.isEmpty {
            let today = Day(now, zone)
            let system = pageRead(today.iso, language), input = pageInput(text)
            if let raw = try? await ask(system, input) {
                var got = HealthCheck.page(text, raw, today: today)
                if got.notices.isEmpty && got.order.ways.isEmpty && got.order.quote.isEmpty && got.orderMail.isEmpty && got.phone.isEmpty,
                   let raw2 = try? await ask(system, input) {
                    got = HealthCheck.page(text, raw2, today: today)
                }
                read = got
            }
        }
        return Preview(hit: hit, page: chosen, title: title, wayQuote: read?.order.quote ?? "", ways: read?.order.ways ?? [], mail: read?.orderMail ?? "", phone: read?.phone ?? "")
    }
}

extension FolderWork {
    /// Finds up to three practices from web results through a model request with no tools.
    func findPractice(name: String, town: String?, language: String) async throws -> [HealthCheck.PracticeHit] {
        try await findPractice(name: name, town: town, language: language) { q, lang in try await Web.find(q, language: lang).hits }
    }

    func findPractice(name: String, town: String?, language: String, search: (String, String) async throws -> [WebHit]) async throws -> [HealthCheck.PracticeHit] {
        let query = [name.trimmingCharacters(in: .whitespacesAndNewlines), town?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""].filter { !$0.isEmpty }.joined(separator: " ")
        guard !query.isEmpty else { return [] }
        let hits = try await search(query, language)
        let results = Web.list(hits)
        let m = try await model()
        let system = HealthPage.practicePick(language), input = HealthPage.practiceInput(results)
        var got = HealthCheck.practice(results, try await m.ask(system, input))
        if got.isEmpty { got = HealthCheck.practice(results, try await m.ask(system, input)) }
        return got
    }

    func previewPractice(_ hit: HealthCheck.PracticeHit, language: String) async throws -> HealthPage.Preview {
        let m = try await model()
        return try await HealthPage.preview(hit, ask: { system, input in try await m.ask(system, input) }, language: language, now: now(), zone: zone)
    }

    @discardableResult func savePracticeInfo(_ f: Folder, name: String, info: PracticeInfo) -> FolderEntry? {
        var all = f.entries
        let t = now()
        let old = all.firstIndex { $0.kind == .person && $0.label == "practice" && !$0.gone }
        let plan = HealthOrders.encodePractice(info)
        if let i = old {
            let was = all[i].value
            all[i].value = name.trimmingCharacters(in: .whitespacesAndNewlines)
            all[i].words = ""
            all[i].plan = plan
            all[i].fix = .mine; all[i].fixed = t; all[i].was = was
            f.entries = all
            settle(f)
            return all[i]
        }
        let e = FolderEntry(id: f.numbered(), kind: .person, label: "practice", words: "", value: name.trimmingCharacters(in: .whitespacesAndNewlines), quote: "", mail: 0, at: t, fix: .mine, fixed: t, plan: plan)
        f.entries = all + [e]
        settle(f)
        return e
    }

    /// Reads a practice's page politely once when due, or when the person confirmed it. Sends only a changed page to the server.
    func readPracticePage(_ f: Folder, force: Bool = false, language: String? = nil, region: String? = nil, nowMs: Int64? = nil) async -> String {
        guard f.state == .kept, f.isHealth else { return "" }
        let all = f.entries
        guard let p = all.first(where: { $0.kind == .person && $0.label == "practice" && !$0.gone }) else { return "" }
        let info = HealthOrders.parsePractice(p)
        let ms = nowMs ?? Int64(Date.now.timeIntervalSince1970 * 1000)
        let reg = region ?? HealthRegion.current
        let lang = language ?? self.language
        guard !info.page.isEmpty, HealthPage.due(info, nowMs: ms, zone: zone, force: force) else { return "" }
        let got = await HealthPage.fetch(info.page, info, conditional: !info.etag.isEmpty || !info.modified.isEmpty, now: Date(timeIntervalSince1970: Double(ms) / 1000), zone: zone)
        let today = Day(Date(timeIntervalSince1970: Double(ms) / 1000), zone)
        if !got.fault.isEmpty {
            if let i = f.entries.firstIndex(where: { $0.id == p.id }) {
                var cur = HealthOrders.parsePractice(f.entries[i])
                cur.fault = got.fault
                cur.faultSince = cur.fault == got.fault && cur.faultSince > 0 ? cur.faultSince : ms
                f.entries[i].plan = HealthOrders.encodePractice(cur)
                settle(f)
            }
            return got.fault
        }
        if got.status == 304 {
            if let i = f.entries.firstIndex(where: { $0.id == p.id }) {
                var cur = HealthOrders.parsePractice(f.entries[i])
                cur.checked = ms; cur.fault = ""; cur.faultSince = 0
                if !got.etag.isEmpty { cur.etag = got.etag }
                if !got.modified.isEmpty { cur.modified = got.modified }
                if !(420...599).contains(cur.minute) { cur.minute = HealthPage.minute(cur) }
                f.entries[i].plan = HealthOrders.encodePractice(cur)
                try? store.context.save()
            }
            return ""
        }
        let base = URL(string: got.url) ?? URL(string: info.page)
        let doc = Web.facts(html: got.body, at: base)
        let text = doc.text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ? got.body.trimmingCharacters(in: .whitespacesAndNewlines) : doc.text
        guard !text.isEmpty else { return HealthPage.answered }
        let m = try? await model()
        guard let m else { return HealthPage.answered }
        let system = HealthPage.pageRead(today.iso, lang), input = HealthPage.pageInput(text)
        var read = HealthCheck.page(text, (try? await m.ask(system, input)) ?? "", today: today)
        if read.notices.isEmpty && read.order.ways.isEmpty && read.order.quote.isEmpty && read.orderMail.isEmpty && read.phone.isEmpty {
            read = HealthCheck.page(text, (try? await m.ask(system, input)) ?? "", today: today)
        }
        guard f.state == .kept else { return "" }
        var entries = f.entries
        let existing = entries.filter { $0.kind == .notice }
        var adds: [FolderEntry] = []
        for n in read.notices {
            let same = existing.contains { e in
                let o = HealthOrders.parseNotice(e)
                return o.kind == n.kind && o.from == n.from && o.to == n.to && o.doctor == n.doctor && (n.kind != "offer" || e.quote == n.quote)
            }
            if same { continue }
            adds.append(FolderEntry(
                id: f.numbered(), kind: .notice, label: n.kind, words: n.quote, value: n.text, quote: n.quote, mail: 0, at: Date(timeIntervalSince1970: Double(ms) / 1000),
                fix: .mine, fixed: Date(timeIntervalSince1970: Double(ms) / 1000),
                plan: HealthOrders.encodeNotice(NoticeInfo(kind: n.kind, from: n.from, to: n.to, doctor: n.doctor, seen: today.iso))
            ))
        }
        if let i = entries.firstIndex(where: { $0.id == p.id }) {
            var pi = HealthOrders.parsePractice(entries[i])
            let fill = pi.phone.isEmpty && !read.phone.isEmpty
            if fill { pi.phone = read.phone; pi.phoneFromPage = true }
            if !doc.title.isEmpty { pi.title = doc.title }
            pi.ways = read.order.ways
            pi.wayQuote = read.order.quote
            pi.mail = read.orderMail
            pi.checked = ms; pi.fault = ""; pi.faultSince = 0
            if !got.etag.isEmpty { pi.etag = got.etag }
            if !got.modified.isEmpty { pi.modified = got.modified }
            if !(420...599).contains(pi.minute) { pi.minute = HealthPage.minute(pi) }
            entries[i].plan = HealthOrders.encodePractice(pi)
        }
        entries += adds
        f.entries = entries
        tightenEarliest(f, region: reg)
        settle(f)
        return ""
    }

    private func tightenEarliest(_ f: Folder, region: String) {
        let all = f.entries
        let closed = HealthOrders.closed(all)
        if closed.isEmpty { return }
        var changed = all
        for i in changed.indices where changed[i].kind == .medicine && !changed[i].gone {
            var info = HealthOrders.parseInfo(changed[i])
            if info.stage == "collect" || info.asNeeded { continue }
            guard let out = HealthOrders.runsOut(info) else { continue }
            let needs = info.needs ?? HealthOrders.defaultNeeds
            let with = HealthOrders.stepBackWorking(out, needs, region: region, closed: closed)
            let without = HealthOrders.stepBackWorking(out, needs, region: region)
            if with >= without { continue }
            if let old = Day(info.earliest), !(with < old) { continue }
            info.earliest = with.iso
            changed[i].plan = HealthOrders.encode(info)
        }
        f.entries = changed
    }

    @discardableResult func remindOffer(_ f: Folder, _ notice: FolderEntry, today: Day? = nil) -> FolderEntry {
        let n = HealthOrders.parseNotice(notice)
        _ = n
        let raw = notice.value.split(separator: ":", maxSplits: 1).first.map(String.init)?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        var topic = (raw.isEmpty ? "the offer" : raw).lowercased()
        if topic.count > 4, topic.hasSuffix("s"), !topic.hasSuffix("ss") { topic.removeLast() }
        let day = (today ?? Day(now(), zone)).plus(days: 7)
        return addTyped(f, FolderEntry(kind: .step, words: HealthWords.offerStep(topic), due: day.iso, quote: notice.quote, mail: 0, at: now()))
    }
}

extension FolderDesk {
    func findPractice(name: String, town: String? = nil) async throws -> [HealthCheck.PracticeHit] {
        try await work.findPractice(name: name, town: town, language: app.settings.spoken)
    }

    func previewPractice(_ hit: HealthCheck.PracticeHit) async throws -> HealthPage.Preview {
        try await work.previewPractice(hit, language: app.settings.spoken)
    }

    /// Confirms a practice page and reads it now.
    func usePracticePage(_ f: Folder, name: String, phone: String, old: PracticeInfo, hit: HealthCheck.PracticeHit, preview: HealthPage.Preview) async {
        var info = PracticeInfo()
        let typed = phone.trimmingCharacters(in: .whitespacesAndNewlines)
        let usePagePhone = typed.isEmpty && !preview.phone.isEmpty
        info.phone = usePagePhone ? preview.phone : typed
        info.phoneFromPage = old.phoneFromPage || usePagePhone
        info.page = preview.page
        info.site = hit.site
        info.title = preview.title
        info.minute = HealthPage.minute(info)
        info.ways = preview.ways
        info.wayQuote = preview.wayQuote
        info.mail = preview.mail
        let w = work
        _ = w.savePracticeInfo(f, name: name, info: info)
        _ = await w.readPracticePage(f, force: true, language: app.settings.spoken)
    }

    func readPractice(_ f: Folder, force: Bool = false) {
        Task { _ = await work.readPracticePage(f, force: force, language: app.settings.spoken) }
    }

    func readPracticeIfDue(_ f: Folder) {
        guard f.state == .kept, f.isHealth else { return }
        guard let p = FolderPapers.counted(f.mails, f.entries).first(where: { $0.kind == .person && $0.label == "practice" && !$0.gone }) else { return }
        let info = HealthOrders.parsePractice(p)
        let nowMs = Int64(Date.now.timeIntervalSince1970 * 1000)
        if HealthPage.due(info, nowMs: nowMs, zone: .current) { readPractice(f) }
    }

    /// Daily background run for all kept health folders whose practice page is due.
    func runPracticePages() async {
        for f in app.store.folders where f.isHealth && f.state == .kept {
            guard let p = FolderPapers.counted(f.mails, f.entries).first(where: { $0.kind == .person && $0.label == "practice" && !$0.gone }) else { continue }
            let info = HealthOrders.parsePractice(p)
            if info.page.isEmpty { continue }
            _ = await work.readPracticePage(f, force: false, language: app.settings.spoken)
        }
    }
}
