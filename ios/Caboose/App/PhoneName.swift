import Foundation

/// The name of this iPhone, for a report and for a computer. The cases are in `computer/line.json`.
nonisolated enum PhoneName {
    /// What this phone is called. The iPhone tells an app only a code, and one that is not in this list is an iPhone all the same.
    static func model(_ code: String) -> String { names[code].map { "iPhone \($0)" } ?? "iPhone" }
    private static let names = [
        "iPhone12,1": "11", "iPhone12,3": "11 Pro", "iPhone12,5": "11 Pro Max", "iPhone12,8": "SE (2nd generation)",
        "iPhone13,1": "12 mini", "iPhone13,2": "12", "iPhone13,3": "12 Pro", "iPhone13,4": "12 Pro Max",
        "iPhone14,2": "13 Pro", "iPhone14,3": "13 Pro Max", "iPhone14,4": "13 mini", "iPhone14,5": "13", "iPhone14,6": "SE (3rd generation)", "iPhone14,7": "14", "iPhone14,8": "14 Plus",
        "iPhone15,2": "14 Pro", "iPhone15,3": "14 Pro Max", "iPhone15,4": "15", "iPhone15,5": "15 Plus",
        "iPhone16,1": "15 Pro", "iPhone16,2": "15 Pro Max",
        "iPhone17,1": "16 Pro", "iPhone17,2": "16 Pro Max", "iPhone17,3": "16", "iPhone17,4": "16 Plus", "iPhone17,5": "16e",
        "iPhone18,1": "17 Pro", "iPhone18,2": "17 Pro Max", "iPhone18,3": "17", "iPhone18,4": "Air", "iPhone18,5": "17e",
        "iPhone19,2": "18 Pro", "iPhone19,3": "18 Pro Max", "iPhone19,4": "Duo",
    ]
    static var code: String {
        var u = utsname()
        uname(&u)
        return ProcessInfo.processInfo.environment["SIMULATOR_MODEL_IDENTIFIER"] ?? withUnsafeBytes(of: &u.machine) { String(decoding: $0.prefix { $0 != 0 }, as: UTF8.self) }
    }
}
