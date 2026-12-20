import Foundation

/// Formats parsed practice hours in the app language, or labels raw words as practice text. Pure.
nonisolated enum HealthHours {
    private static let days: [String: String] = [
        "mo": "Mon", "mon": "Mon", "montag": "Mon", "monday": "Mon",
        "di": "Tue", "die": "Tue", "dienstag": "Tue", "tue": "Tue", "tuesday": "Tue",
        "mi": "Wed", "mit": "Wed", "mittwoch": "Wed", "wed": "Wed", "wednesday": "Wed",
        "do": "Thu", "don": "Thu", "donnerstag": "Thu", "thu": "Thu", "thursday": "Thu",
        "fr": "Fri", "fre": "Fri", "freitag": "Fri", "fri": "Fri", "friday": "Fri",
        "sa": "Sat", "sam": "Sat", "samstag": "Sat", "sat": "Sat", "saturday": "Sat",
        "so": "Sun", "son": "Sun", "sonntag": "Sun", "sun": "Sun", "sunday": "Sun",
    ]

    static func display(_ raw: String) -> String {
        let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        if trimmed.isEmpty { return "" }
        let segments = trimmed.split(whereSeparator: { ",;\n".contains($0) }).map { $0.trimmingCharacters(in: .whitespaces) }.filter { !$0.isEmpty }
        if segments.isEmpty { return "" }
        var out: [String] = []
        for segment in segments {
            guard let at = segment.firstIndex(where: \.isNumber), at > segment.startIndex else { return "Practice hours: \(trimmed)" }
            let left = String(segment[..<at]).trimmingCharacters(in: .whitespaces)
            let right = String(segment[at...]).trimmingCharacters(in: .whitespaces)
            let dayParts = splitDays(left)
            guard !dayParts.isEmpty, dayParts.count <= 2, let from = days[dayParts[0]] else { return "Practice hours: \(trimmed)" }
            let to: String
            if dayParts.count == 2 {
                guard let got = days[dayParts[1]] else { return "Practice hours: \(trimmed)" }
                to = got
            } else { to = "" }
            let timeParts = splitTimes(right)
            guard timeParts.count == 2, let open = clock(timeParts[0]), let close = clock(timeParts[1]) else { return "Practice hours: \(trimmed)" }
            out.append((dayParts.count == 2 ? "\(from) to \(to)" : from) + " \(open)-\(close)")
        }
        return out.joined(separator: ", ")
    }

    private static func split(_ s: String) -> [String] {
        s.lowercased().replacingOccurrences(of: "–", with: "-").split(whereSeparator: { "-|".contains($0) })
            .map { $0.trimmingCharacters(in: .whitespaces) }
            .map { $0.trimmingCharacters(in: CharacterSet(charactersIn: ".")) }
            .filter { !$0.isEmpty }
    }

    private static func splitDays(_ left: String) -> [String] {
        var s = left.lowercased().replacingOccurrences(of: "–", with: "-")
        s = s.replacingOccurrences(of: #"\s+(bis|to)\s+"#, with: "|", options: .regularExpression)
        return split(s)
    }

    private static func splitTimes(_ right: String) -> [String] {
        var s = right.lowercased().replacingOccurrences(of: "–", with: "-")
        s = s.replacingOccurrences(of: #"\s*uhr\b"#, with: "", options: .regularExpression)
        s = s.replacingOccurrences(of: #"\s+(bis|to)\s+"#, with: "-", options: .regularExpression)
        return split(s)
    }

    private static func clock(_ raw: String) -> String? {
        let t = raw.trimmingCharacters(in: .whitespaces)
        let parts: [String]
        if t.contains(":") { parts = t.split(separator: ":", omittingEmptySubsequences: false).map(String.init) }
        else if t.contains(".") { parts = t.split(separator: ".", omittingEmptySubsequences: false).map(String.init) }
        else { parts = [t] }
        guard parts.count >= 1, parts.count <= 2, let h = Int(parts[0].trimmingCharacters(in: .whitespaces)) else { return nil }
        let m: Int
        if parts.count == 2 {
            guard let got = Int(parts[1].trimmingCharacters(in: .whitespaces)) else { return nil }
            m = got
        } else { m = 0 }
        guard (0...23).contains(h), (0...59).contains(m) else { return nil }
        return String(format: "%d:%02d", h, m)
    }
}
