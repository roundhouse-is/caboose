import Foundation

/// Which contract number both sides use, or who has to update first.
nonisolated enum CommonContract: Equatable, Sendable {
    case use(Int), update(ComputerWhy)
}

/// What the contract asks of the phone beside its types. The Android app has the same rules, held by the vectors in `computer/`.
nonisolated enum ContractRules {
    /// What this app speaks.
    static let speaks = ComputerVersions(oldest: 1, newest: 3)

    private static let letters = Set("23456789ABCDEFGHJKMNPQRSTUVWXYZ".unicodeScalars)

    /// The 12 letters and digits of a code as somebody typed it, or nil. Only a to z are made large: a sharp s would become two letters.
    static func typedCode(_ typed: String) -> String? {
        let kept = typed.unicodeScalars.filter { !$0.properties.isWhitespace && $0 != "-" }
            .map { ("a"..."z").contains($0) ? Unicode.Scalar($0.value - 32)! : $0 }
        guard kept.count == 12, kept.allSatisfy(letters.contains) else { return nil }
        return String(String.UnicodeScalarView(kept))
    }

    /// The highest number that both speak.
    static func common(phone: ComputerVersions, computer: ComputerVersions) -> CommonContract {
        if phone.newest < computer.oldest { return .update(.updatePhone) }
        if computer.newest < phone.oldest { return .update(.updateComputer) }
        return .use(min(phone.newest, computer.newest))
    }

    /// What the phone signs when the person picked a file. Nil when an id has another form: it could move a mark to another place.
    static func pickText(computer: ComputerId, list: ComputerId, file: ComputerId) -> String? {
        [computer, list, file].allSatisfy(RequestId.fits) ? "caboose-pick-1|\(computer)|\(list)|\(file)" : nil
    }

    /// Where an answer or a file is fetched, below the number of the contract. Nil when the id has another form and could lead elsewhere.
    static func answerPath(_ request: ComputerId) -> String? { RequestId.fits(request) ? "answer/\(request)" : nil }
    static func parcelPath(_ parcel: ComputerId) -> String? { RequestId.fits(parcel) ? "parcel/\(parcel)" : nil }
}
