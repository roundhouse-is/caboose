import Foundation

/// How far a research is, written with its card after each page, each search and each question. iOS ends the work when Caboose is left for
/// long, and a server can go away. The next start goes on from here: no page is read twice, no search is made twice, and what is checked stays.
nonisolated struct ResearchKept: Codable, Equatable, Sendable {
    struct Page: Codable, Equatable, Sendable { var url: String, title: String }
    struct Hits: Codable, Equatable, Sendable { var pages: [Page] = [], wikipedia = false }
    /// A later one has a higher number.
    var rev = 0
    var plan: [ResearchPlanLine] = [], planFallback = false
    /// As the card shows them. One that has ended is not searched again.
    var lines: [ResearchLineState] = []
    /// The seconds at work, without the time it waited.
    var spent = 0.0
    var tokens = 0, pages = 0
    /// The pages that are done. One that was being read is read again.
    var seen: [String] = []
    var sources: [SourceRecord] = [], claims: [GroundedClaim] = []
    var problems: [Int: String] = [:], refused = ""
    var opened = 0, extractOk = 0, extracted = 0, unfounded = 0, checked = 0, unsure = 0
    var readError = false, wiki = false, web = false
    var searchUrls: [String] = []
    var hits: [String: Hits] = [:], said: [String: String] = [:]
    /// Starts begun without saving progress since the last reset. Optional so older stored notes decode cleanly.
    var starts: Int? = nil
}
