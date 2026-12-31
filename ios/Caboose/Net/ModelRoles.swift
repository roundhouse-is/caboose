import Foundation

/// Internal model roles resolved per provider instead of hard-coding provider-specific names.
nonisolated enum ModelRole: String, CaseIterable, Codable, Identifiable, Sendable {
    case extract = "extract"
    case translate = "translate"
    case fastHelper = "fast_helper"

    var id: String { rawValue }
    var label: String {
        switch self {
        case .extract: "Form extraction"
        case .translate: "Form translation"
        case .fastHelper: "Quick helper"
        }
    }
    var detail: String {
        switch self {
        case .extract: "Reads field structure and scanned pages."
        case .translate: "Translates field labels and options in text batches."
        case .fastHelper: "Handles short helper tasks."
        }
    }
}

/// Resolves internal roles per provider:
/// 1. Explicit user mapping for the server (including custom aliases).
/// 2. Server-declared role hint or OCR capability on the model list.
/// 3. Known provider defaults and capability/cost hints.
/// 4. Fallback to the active chat model.
nonisolated enum ModelRoles {
    enum Source: String, Equatable, Sendable {
        case userMapping = "user_mapping"
        case serverRole = "server_role"
        case providerDefault = "provider_default"
        case capabilityCost = "capability_cost"
        case chatFallback = "chat_fallback"
    }

    struct Resolution: Equatable, Sendable {
        var model: String
        var source: Source
        var acceptsImages: Bool
    }

    struct ProviderProfile: Sendable {
        var key: String
        var prefersDeclaredHelperForTranslate: Bool
        var prefersDeclaredHelperForFast: Bool
    }

    private static let roundhouseProfile = ProviderProfile(
        key: "roundhouse",
        prefersDeclaredHelperForTranslate: true,
        prefersDeclaredHelperForFast: true
    )

    static func providerProfile(for list: ModelList?, server: ModelServer) -> ProviderProfile {
        if let service = server.service ?? list?.service {
            return ProviderProfile(
                key: service.id,
                prefersDeclaredHelperForTranslate: false,
                prefersDeclaredHelperForFast: false
            )
        }
        if let program = list?.program {
            return ProviderProfile(
                key: program.rawValue.lowercased(),
                prefersDeclaredHelperForTranslate: false,
                prefersDeclaredHelperForFast: false
            )
        }
        if list?.roundhouse == true {
            return roundhouseProfile
        }
        return ProviderProfile(
            key: "generic",
            prefersDeclaredHelperForTranslate: false,
            prefersDeclaredHelperForFast: false
        )
    }

    static func resolve(
        _ role: ModelRole,
        in list: ModelList?,
        chatModel: String,
        server: ModelServer,
        userMappings: [String: String] = [:],
        needsVision: Bool = false
    ) -> Resolution {
        let openText = (list?.models ?? []).filter { $0.kind == Job.chat.kind && !(list?.closed($0.id) ?? false) }

        // 1. Explicit user mapping wins when set and available on this server.
        if let mapped = userMappings[role.rawValue]?.trimmingCharacters(in: .whitespacesAndNewlines),
           !mapped.isEmpty,
           list == nil || openText.isEmpty || openText.contains(where: { $0.id == mapped }) {
            return Resolution(
                model: mapped,
                source: .userMapping,
                acceptsImages: canSeeImages(model: mapped, in: list)
            )
        }

        // 2. Server-declared role metadata (for vision extraction, prefer chat model, else non-OCR vision model, else declared extract role).
        if role == .extract, needsVision {
            if !chatModel.isEmpty,
               !(list?.closed(chatModel) ?? false),
               canSeeImages(model: chatModel, in: list) {
                return Resolution(model: chatModel, source: .chatFallback, acceptsImages: true)
            }
            if let vision = openText.first(where: { $0.ocr != true && canSeeImages(model: $0.id, in: list) }) {
                return Resolution(model: vision.id, source: .serverRole, acceptsImages: true)
            }
            if let declared = openText.first(where: { $0.role?.lowercased() == role.rawValue }) {
                return Resolution(
                    model: declared.id,
                    source: .serverRole,
                    acceptsImages: canSeeImages(model: declared.id, in: list)
                )
            }
            return Resolution(
                model: chatModel,
                source: .chatFallback,
                acceptsImages: canSeeImages(model: chatModel, in: list)
            )
        }

        if let declared = openText.first(where: { $0.role?.lowercased() == role.rawValue }) {
            return Resolution(
                model: declared.id,
                source: .serverRole,
                acceptsImages: canSeeImages(model: declared.id, in: list)
            )
        }

        // 3. Provider defaults and explicit capability/cost hints (never inferred from name or size).
        let profile = providerProfile(for: list, server: server)
        if role == .extract {
            return Resolution(
                model: chatModel,
                source: .chatFallback,
                acceptsImages: canSeeImages(model: chatModel, in: list)
            )
        }

        if let declaredHelper = list?.helper, !declaredHelper.isEmpty, !(list?.closed(declaredHelper) ?? false) {
            if (role == .translate && profile.prefersDeclaredHelperForTranslate)
                || (role == .fastHelper && profile.prefersDeclaredHelperForFast) {
                return Resolution(
                    model: declaredHelper,
                    source: .providerDefault,
                    acceptsImages: canSeeImages(model: declaredHelper, in: list)
                )
            }
        }

        if let hinted = cheaperCompatibleModel(for: openText, chatModel: chatModel, list: list) {
            return Resolution(
                model: hinted,
                source: .capabilityCost,
                acceptsImages: canSeeImages(model: hinted, in: list)
            )
        }

        // 4. Fallback to the active chat model.
        return Resolution(
            model: chatModel,
            source: .chatFallback,
            acceptsImages: canSeeImages(model: chatModel, in: list)
        )
    }

    static func canSeeImages(model id: String, in list: ModelList?) -> Bool {
        guard !id.isEmpty, let list else { return false }
        if let check = list.check(id), check.photoKnown { return check.vision }
        guard let entry = list.models.first(where: { $0.id == id }) else { return false }
        return entry.ocr == true || entry.vision == true
    }

    /// Selects a lower-cost model only when the server explicitly declares prices and alias/loaded status.
    /// Never guesses capability or quality from model names or windows.
    private static func cheaperCompatibleModel(for openText: [ServerModel], chatModel: String, list: ModelList?) -> String? {
        guard let current = openText.first(where: { $0.id == chatModel }),
              let currentPrice = current.price else { return nil }
        let currentTotal = currentPrice.input + (currentPrice.output ?? currentPrice.input)
        guard currentTotal > 0 else { return nil }
        let candidates = openText.filter { m in
            guard m.id != chatModel, m.alias || m.loaded == true, let p = m.price else { return false }
            let total = p.input + (p.output ?? p.input)
            return total < currentTotal && (list?.check(m.id)?.unrestrained != true)
        }
        return candidates.min { a, b in
            let ta = (a.price?.input ?? 0) + (a.price?.output ?? a.price?.input ?? 0)
            let tb = (b.price?.input ?? 0) + (b.price?.output ?? b.price?.input ?? 0)
            return (ta, a.id) < (tb, b.id)
        }?.id
    }
}
