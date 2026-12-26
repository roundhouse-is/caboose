import Foundation

/// Who a mail was from before a relay sent it on from a mask. What a relay writes about that counts only when the mail provably came from the
/// relay, because anybody can write the same words into a mail. The shared cases are in `relay-senders.json`.
nonisolated enum Relay {
    /// `domains` are those a relay sends from, and `headers` name the first sender. `named`: its From name does so too, as "reply@shop.example [via Relay]",
    /// and that counts.
    private struct Known {
        let name: String, domains: [String], headers: [String]
        var named = false
        /// The header with its own check of the first sender.
        var checks = ""
    }

    // Only relays whose own code or help says how they write it. DuckDuckGo and Apple do not say, so they are not here.
    private static let known = [
        // Firefox Relay: `generate_from_header` in emails/utils.py and `_handle_received` in emails/views.py of github.com/mozilla/fx-private-relay
        Known(name: "Firefox Relay", domains: ["mozmail.com", "relay.firefox.com"], headers: ["resent-from"], named: true),
        // SimpleLogin, when the person let it add its headers: app/email/headers.py and email_handler.py of github.com/simple-login/app. The name
        // does not count: a person who writes from an alias picks it. The domain: simplelogin.io/docs/getting-started/reverse-alias
        Known(name: "SimpleLogin", domains: ["simplelogin.co"], headers: ["x-simplelogin-original-from"]),
        // addy.io: app/Mail/ForwardEmail.php of github.com/anonaddy/anonaddy. The domains: addy.io/faq
        Known(name: "addy.io", domains: ["anonaddy.com", "anonaddy.me", "addy.io"], headers: ["x-anonaddy-original-from-header", "x-anonaddy-original-sender"], checks: "x-anonaddy-authentication-results"),
    ]

    private static let via = Finder(#"(?i)^\s*"?(.*?)\s*\[via [^\]]+]"?\s*$"#)

    /// The first sender and their name of the mail `p`, or nil when no known relay brought it to the mailbox `address` at `provider`.
    static func original(_ p: Parsed, address: String, provider: String) -> (sender: String, name: String)? {
        let from = Mime.sender(p.header("from")), domain = Providers.domain(from.address)
        guard let r = known.first(where: { under(domain, $0.domains) }), proven(p.trace, r.domains, address: address, provider: provider) else { return nil }
        let told = r.headers.lazy.map { Mime.sender(p.header($0)) }.first { $0.address.contains("@") }
        if !r.named { return told.map { ($0.address, $0.name.isEmpty ? Forwarded.domainName($0.address) : $0.name) } }
        guard let inner = via.groups(from.name).first?[1], let sender = inName(inner, told?.address) else { return nil }
        let given = Mime.sender(inner), names = [told?.name ?? "", given.address == sender ? given.name : ""]
        return (sender, names.first { !$0.isEmpty } ?? Forwarded.domainName(sender))
    }

    /// The name of the relay that provably brought the mail `p`, and whether it says that it checked the first sender itself. Nil when none did.
    static func through(_ p: Parsed, address: String, provider: String) -> (name: String, checked: Bool)? {
        guard let first = original(p, address: address, provider: provider)?.sender, let r = known.first(where: { under(Providers.domain(Mime.sender(p.header("from")).address), $0.domains) }) else { return nil }
        let said = r.checks.isEmpty ? [] : check(p.header(r.checks)).said, domain = Providers.domain(first)
        let fine = said.contains { s in
            let d = s.domain("header.d")
            return s.result == "pass" && (s.what == "dmarc" && near(s.domain("header.from"), domain) || s.what == "dkim" && !d.isEmpty && under(domain, d))
        }
        return (r.name, fine && !said.contains { $0.what == "dmarc" && $0.result == "fail" })
    }

    /// The relay cuts an address at 71 letters.
    private static let cut = 60
    /// The sender in the From name `s`: its last address, since a person's name can hold one too. `told` stands in a header that the relay does
    /// not vouch for, so it only fills in an address that the relay cut, and one that says something else makes both worth nothing.
    private static func inName(_ s: String, _ told: String?) -> String? {
        guard let last = s.lowercased().split(whereSeparator: { $0.isWhitespace || "<>\"(),;".contains($0) }).last.map(String.init) else { return nil }
        if let dots = ["...", "\u{2026}"].first(where: last.hasSuffix) {
            let stem = last.dropLast(dots.count)
            return told.flatMap { stem.count >= cut && $0.hasPrefix(stem) ? $0 : nil }
        }
        return last.contains("@") && (told == nil || told == last) ? last : nil
    }

    private static func under(_ host: String, _ domain: String) -> Bool { host == domain || host.hasSuffix("." + domain) }
    private static func under(_ host: String, _ domains: [String]) -> Bool { domains.contains { under(host, $0) } }

    /// True when the person's own provider found the mail to be from one of `domains`. `trace` has the Received and Authentication-Results headers,
    /// the newest first. The provider writes its result on top, and those below it may have come with the mail.
    static func proven(_ trace: [Parsed.Trace], _ domains: [String], address: String, provider: String) -> Bool {
        let own = Providers.domain(address)
        var big = Providers.all.filter { $0.name == provider || $0.domains.contains(own) }.flatMap { Array($0.takes) + Array($0.domains) }
        if provider == MailOAuth.outlook.name || Providers.microsoft.contains(own) { big.append(microsoft) }
        let hosts = big + (own.isEmpty ? [] : [own]), taken = trace.filter { $0.name == "received" }
        let newest = taken.lazy.compactMap { by($0.value) }.first, first = taken.first.flatMap { by($0.value) }
        // An own server and mailbox.org sign with a name that is no host. It counts on top, before a server of somebody else had the mail.
        let foreign = trace.firstIndex { t in
            guard t.name == "received", let h = by(t.value), !under(h, hosts) else { return false }
            return first.map { !near(h, $0) } ?? true
        }
        var plain: String?
        if big.isEmpty, let top = trace.firstIndex(where: { $0.name == "authentication-results" }), top < foreign ?? .max {
            let h = check(trace[top].value).host
            if !h.contains(".") { plain = h }
        }
        var silent: String?
        for t in trace where t.name == "authentication-results" {
            let c = check(t.value)
            guard c.host == plain || under(c.host, hosts) || newest.map({ near(c.host, $0) }) == true else { return false }
            // iCloud writes one header for each check, each with a name of its own, and others write more than one with the same name.
            if let silent, silent != c.host, !(under(silent, icloud) && under(c.host, icloud)) { return false }
            silent = c.host
            let policy = c.said.filter { $0.what == "dmarc" }, keys = c.said.filter { $0.what == "dkim" }
            if policy.isEmpty, keys.isEmpty { continue }
            if policy.contains(where: { $0.result == "fail" }) { return false }
            return !policy.isEmpty && policy.allSatisfy { $0.result == "pass" && under($0.domain("header.from"), domains) }
                || keys.contains { $0.result == "pass" && (under($0.domain("header.d"), domains) || under($0.domain("header.i"), domains)) }
        }
        return false
    }

    private struct Said {
        let what: String, result: String, props: [String: String]
        func domain(_ k: String) -> String { (props[k] ?? "").split(separator: "@", omittingEmptySubsequences: false).last.map { $0.lowercased() } ?? "" }
    }

    /// Outlook leaves out the name of the server that checked.
    private static let microsoft = "outlook.com", icloud = "icloud.com"
    private static let equals = Finder(#"\s*=\s*"#)

    private static func check(_ v: String) -> (host: String, said: [Said]) {
        let parts = bare(v).split(separator: ";", omittingEmptySubsequences: false).map { equals.replacing(String($0)) { _ in "=" } }
        let named = parts.first?.contains("=") != true
        let said = parts.dropFirst(named ? 1 : 0).compactMap { s -> Said? in
            let words = s.split(whereSeparator: \.isWhitespace).compactMap { w -> (String, String)? in
                w.firstIndex(of: "=").map { (w[..<$0].lowercased(), String(w[w.index(after: $0)...])) }
            }
            guard let (what, result) = words.first else { return nil }
            return Said(what: String(what.prefix { $0 != "/" }), result: result.lowercased(), props: Dictionary(words.dropFirst().map { ($0.0, $0.1) }) { _, b in b })
        }
        return (named ? parts.first?.split(whereSeparator: \.isWhitespace).first?.lowercased() ?? "" : microsoft, said)
    }

    /// `v` without its comments, and with nothing in its quoted parts that divides a header. Both can hold words of the sender, also a bracket in
    /// quotes in a comment. A mark over a sign makes one Character with it, so the signs are taken one by one.
    private static func bare(_ v: String) -> String {
        var out = "", quoted = false, depth = 0, escaped = false
        for c in v.unicodeScalars {
            if escaped { escaped = false; continue }
            if c == "\\", quoted || depth > 0 { escaped = true }
            else if c == "\"" { quoted.toggle() }
            else if depth > 0 { if !quoted { if c == "(" { depth += 1 } else if c == ")" { depth -= 1 } } }
            else if !c.isASCII || quoted && (c == ";" || c == "=" || c.properties.isWhitespace) { out.append("_") }
            else if c == "(", !quoted { depth += 1; out.append(" ") }
            else { out.unicodeScalars.append(c) }
        }
        return out
    }

    private static let byHost = Finder(#"(?i)(?:^|\s)by\s+([a-z0-9.-]+\.[a-z][a-z0-9-]*)(?=[\s;]|$)"#)
    private static let inside: Set = ["internal", "local", "lan", "localdomain"]
    /// The server that a Received header says took the mail. Nil for an address in numbers and for a name inside a provider's own network.
    private static func by(_ v: String) -> String? {
        guard let h = byHost.groups(bare(v)).first?[1]?.lowercased(), let end = h.split(separator: ".").last, !inside.contains(String(end)) else { return nil }
        return h
    }

    /// Two servers of one provider: one name holds the other, or they stand side by side in one domain.
    private static func near(_ a: String, _ b: String) -> Bool {
        func up(_ h: String) -> String { h.firstIndex(of: ".").map { String(h[h.index(after: $0)...]) } ?? "" }
        return a == b || a.contains(".") && under(b, a) || b.contains(".") && under(a, b) || up(a).contains(".") && up(a) == up(b)
    }
}
