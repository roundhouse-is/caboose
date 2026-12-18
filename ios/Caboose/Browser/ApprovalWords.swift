import Foundation

/// Builds plain-language approval cards for browser clicks, naming the site and quoting non-secret form values.
nonisolated enum ApprovalWords {
    private static let secretName = Pattern(
        "(?i)(passw|pass.?phrase|\\bpwd\\b|passcode|\\botp\\b|one.?time|verification|\\b2fa\\b|two.?factor|"
            + "security.?code|\\bpin([ _-]?code)?\\b|\\bcvv\\b|\\bcvc\\b|card.?(num|no\\b)|credit.?card|debit.?card|"
            + "\\biban\\b|cc-num|cc-csc|cc-exp|expir(y|ation))"
    )
    private static let determiners = ["the ", "your ", "my ", "a ", "an "]
    private static let portSuffix = Pattern(":\\d+$")
    private static let whitespace = Pattern("\\s+")
    private static let camel = Pattern("[a-z][A-Z]")

    static func isSecret(_ f: FormField) -> Bool {
        if f.secret { return true }
        let type = f.type.lowercased()
        if type == "password" { return true }
        if PageTurns.secret("input", type, f.name, f.label, f.ac) != nil { return true }
        if PageSecrets.of(f.label + " " + PageSecrets.words(f.name), password: false, dates: true) != nil { return true }
        return secretName.matches(f.name + " " + f.label + " " + f.ac)
    }

    static func card(
        act: Act,
        host: String,
        buttonLabel: String,
        form: Bool,
        fields: [FormField] = [],
        formText: String = ""
    ) -> BrowserApproval {
        var site = portSuffix.replacing(cleanOneLine(host), with: "")
        while site.hasSuffix(".") { site.removeLast() }
        let onSite = site.isEmpty ? "" : " on \(site)"
        let btn = clip(cleanOneLine(buttonLabel), 60)
        let hasSecret = fields.contains(where: isSecret)
        let visible = form ? fields.filter { !isSecret($0) && !cleanOneLine($0.value).isEmpty } : []

        let contentLines: [String]
        if visible.count == 1 {
            let f = visible[0]
            contentLines = [formatSingleField(cleanLabel(f.label, f.name), f.value)]
        } else if visible.count > 1 {
            var shown = visible.prefix(4).map { formatMultiField(cleanLabel($0.label, $0.name), $0.value) }
            let extra = visible.count - shown.count
            if extra > 0 { shown.append("And \(extra) more field\(extra == 1 ? "" : "s").") }
            contentLines = shown
        } else if form && !hasSecret, let summary = formSummary(formText, fields: fields, btn: btn) {
            contentLines = [summary]
        } else {
            contentLines = []
        }

        let hasContent = !contentLines.isEmpty
        let press = btn.isEmpty ? [] : ["Press \"\(btn)\"."]
        let question: String
        let body: [String]
        switch act {
        case .send:
            question = hasContent ? "Send this\(onSite)?" : "Send\(onSite)?"
            body = hasContent ? contentLines : press
        case .buy:
            question = hasContent ? "Buy this\(onSite)?" : "Buy\(onSite)?"
            body = hasContent ? contentLines : press
        case .post:
            question = hasContent ? "Post this\(onSite)?" : "Post\(onSite)?"
            body = hasContent ? contentLines : press
        case .delete:
            question = hasContent ? "Delete this\(onSite)?" : "Delete\(onSite)?"
            body = hasContent ? contentLines : press
        case .submit:
            if hasContent {
                question = "Change this\(onSite)?"
                body = contentLines
            } else {
                question = btn.isEmpty ? "Change this\(onSite)?" : "Press \"\(btn)\"\(onSite)?"
                body = []
            }
        case .unsure:
            question = btn.isEmpty ? "Press this button\(onSite)?" : "Press \"\(btn)\"\(onSite)?"
            body = contentLines
        }

        let consequence = (act == .submit && !form) ? "This may make a change on the site." : act.consequence
        return BrowserApproval(title: act.tag + " - NEEDS YOUR OK", host: site, lines: [question] + body, consequence: consequence, act: act, always: true)
    }

    private static func formSummary(_ formText: String, fields: [FormField], btn: String) -> String? {
        var skip = Set<String>()
        if !btn.isEmpty { skip.insert(btn.lowercased()) }
        for f in fields {
            let raw = stripLabelEnd(cleanOneLine(f.label)).lowercased()
            if !raw.isEmpty { skip.insert(raw) }
            let cleaned = cleanLabel(f.label, f.name).lowercased()
            if !cleaned.isEmpty { skip.insert(cleaned) }
        }
        let lines = PageText.clean(formText).components(separatedBy: CharacterSet.newlines)
            .map { whitespace.replacing($0, with: " ").trimmingCharacters(in: .whitespaces) }
            .filter { !$0.isEmpty && !skip.contains(stripLabelEnd($0).lowercased()) }
        if lines.isEmpty { return nil }
        return clip(lines.joined(separator: " · "), 140)
    }

    private static func cleanLabel(_ rawLabel: String, _ rawName: String) -> String {
        let l = stripLabelEnd(cleanOneLine(rawLabel))
        if !l.isEmpty {
            let ident = !l.contains(" ") && (l.contains("_") || l.contains("-") || camel.matches(l))
            return ident ? PageSecrets.words(l) : l
        }
        let n = cleanOneLine(rawName)
        return n.isEmpty ? "" : PageSecrets.words(n)
    }

    private static func stripLabelEnd(_ s: String) -> String {
        var out = s
        while let last = out.last, last == ":" || last == "*" || last == " " { out.removeLast() }
        return out
    }

    private static func formatSingleField(_ label: String, _ value: String) -> String {
        let v = clip(cleanOneLine(value), 140)
        if label.isEmpty { return "\"\(v)\"" }
        let low = label.lowercased()
        let head: String
        if determiners.contains(where: { low.hasPrefix($0) }) {
            head = capitalizeFirst(label)
        } else if label.count >= 2 && label.allSatisfy({ !$0.isLetter || $0.isUppercase }) {
            head = "The \(label)"
        } else {
            head = "The " + lowercaseFirst(label)
        }
        return "\(head): \"\(v)\""
    }

    private static func formatMultiField(_ label: String, _ value: String) -> String {
        let v = clip(cleanOneLine(value), 120)
        if label.isEmpty { return "\"\(v)\"" }
        return "\(capitalizeFirst(label)): \"\(v)\""
    }

    private static func capitalizeFirst(_ s: String) -> String {
        guard let first = s.first else { return s }
        return String(first).uppercased() + s.dropFirst()
    }

    private static func lowercaseFirst(_ s: String) -> String {
        guard let first = s.first else { return s }
        return String(first).lowercased() + s.dropFirst()
    }

    private static func cleanOneLine(_ s: String) -> String {
        whitespace.replacing(PageText.clean(s), with: " ").trimmingCharacters(in: .whitespaces)
    }

    private static func clip(_ s: String, _ max: Int) -> String {
        if s.count <= max { return s }
        let head = String(s.prefix(Swift.max(max - 3, 1)))
        var trimmed = head
        while trimmed.last?.isWhitespace == true { trimmed.removeLast() }
        return trimmed + "..."
    }
}
