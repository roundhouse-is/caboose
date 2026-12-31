import Foundation
#if canImport(Translation)
import Translation
#endif

/// Availability of an on-device translation language pair without triggering downloads.
nonisolated enum FormPackStatus: String, Equatable, Sendable {
    case installed
    case downloadable
    case unsupported
}

/// One translatable item sent to the on-device translator (never locked or signature fields).
nonisolated struct FormOnDeviceItem: Equatable, Sendable {
    var id: String
    var label: String
    var options: [String]
    var writtenValue: String? = nil
}

/// Result returned by the on-device translator for one field ID.
nonisolated struct FormOnDeviceResult: Equatable, Sendable {
    var id: String
    var label: String
    var options: [String]
    var writtenTranslation: String? = nil
}

/// Injectable on-device translator so tests and simulators run without live language packs or network.
nonisolated protocol FormOnDeviceTranslating: Sendable {
    func availability(from source: String, to target: String) async -> FormPackStatus
    func translate(_ items: [FormOnDeviceItem], from source: String, to target: String) async throws -> [FormOnDeviceResult]
}

/// Maps English language names or BCP-47 tags to ISO 639-1 language codes for Apple Translation.
nonisolated enum FormOnDeviceLanguage {
    static func code(for nameOrCode: String) -> String? {
        let trimmed = nameOrCode.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return nil }
        let lower = trimmed.lowercased()
        let direct = Locale(identifier: lower).language.languageCode?.identifier ?? ""
        if direct.count == 2, PersonLanguage.of(direct) != nil {
            return direct
        }
        return Locale.LanguageCode.isoLanguageCodes
            .map(\.identifier)
            .first { code in
                code.count == 2 && PersonLanguage.of(code)?.lowercased() == lower
            }
    }

    static func displayName(for nameOrCode: String) -> String {
        if let code = code(for: nameOrCode), let name = PersonLanguage.of(code) {
            return name
        }
        return nameOrCode
    }
}

/// Default on-device translator backed by Apple's Translation framework (iOS 26.1+).
nonisolated struct AppleFormTranslator: FormOnDeviceTranslating {
    enum Failure: Error, Sendable {
        case unsupportedLanguage
        case unavailable
    }

    func availability(from source: String, to target: String) async -> FormPackStatus {
        #if canImport(Translation)
        guard let srcCode = FormOnDeviceLanguage.code(for: source),
              let dstCode = FormOnDeviceLanguage.code(for: target),
              srcCode != dstCode else { return .unsupported }
        let checker = LanguageAvailability()
        let status = await checker.status(
            from: Locale.Language(identifier: srcCode),
            to: Locale.Language(identifier: dstCode)
        )
        switch status {
        case .installed: return .installed
        case .supported: return .downloadable
        case .unsupported: return .unsupported
        @unknown default: return .unsupported
        }
        #else
        return .unsupported
        #endif
    }

    func translate(_ items: [FormOnDeviceItem], from source: String, to target: String) async throws -> [FormOnDeviceResult] {
        #if canImport(Translation)
        guard !items.isEmpty else { return [] }
        guard let srcCode = FormOnDeviceLanguage.code(for: source),
              let dstCode = FormOnDeviceLanguage.code(for: target),
              srcCode != dstCode else {
            throw Failure.unsupportedLanguage
        }
        let session = TranslationSession(
            installedSource: Locale.Language(identifier: srcCode),
            target: Locale.Language(identifier: dstCode)
        )
        var requests: [TranslationSession.Request] = []
        for item in items {
            requests.append(.init(sourceText: item.label, clientIdentifier: "\(item.id)|label"))
            for (idx, opt) in item.options.enumerated() {
                requests.append(.init(sourceText: opt, clientIdentifier: "\(item.id)|opt|\(idx)"))
            }
            if let written = item.writtenValue, !written.isEmpty {
                requests.append(.init(sourceText: written, clientIdentifier: "\(item.id)|written"))
            }
        }
        let responses = try await session.translations(from: requests)
        var byKey: [String: String] = [:]
        for r in responses {
            if let key = r.clientIdentifier {
                byKey[key] = r.targetText
            }
        }
        return items.map { item in
            let label = byKey["\(item.id)|label"] ?? ""
            let options = item.options.indices.compactMap { byKey["\(item.id)|opt|\($0)"] }
            let written = item.writtenValue.flatMap { _ in byKey["\(item.id)|written"] }
            return FormOnDeviceResult(id: item.id, label: label, options: options, writtenTranslation: written)
        }
        #else
        throw Failure.unavailable
        #endif
    }
}
