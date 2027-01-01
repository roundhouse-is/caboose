import Foundation
import Testing
@testable import Caboose

/// The measured tool room numbers on the iPhone, kept so the docs stay checkable.
@MainActor struct RoomMeasureTests {
    private func ask(_ names: String...) -> String { JSON.obj(("names", .array(names.map(JSON.string)))).encoded }

    @Test func theToolRoomAt4k128kAndUp() {
        let all = Tools.all + MemTools.all
        let small = Budget.of(window: 4_096), s4 = ToolShape.of(all, small)
        #expect(s4.core.count == 2 && s4.moreCost == 97)
        #expect(s4.coreCost == 149)
        #expect(small.toolTokens == 512)
        #expect(ToolRoom.margin(all, small) == 82)
        let save = all.first { $0.name == MemTools.save }!
        #expect(Budget.tokens(save.spec(small.tier).encoded) == 66)
        let k = ToolKit(all, small, reserve: 250), tokens = k.tokens
        #expect(tokens == 246 + 250)
        #expect(!ToolKit(all, small, reserve: 250).answer(MoreTools.name, ask(MemTools.save)).contains("Ready: "))
        for w in [131_072, 200_000, 1_000_000] {
            let b = Budget.of(window: w), shape = ToolShape.of(all, b)
            #expect(shape.core.count == 44 && shape.moreCost == 0, "\(w)")
            #expect(shape.coreCost == 10_487, "\(w)")
            #expect(ToolRoom.margin(all, b) == 655, "\(w)")
            #expect(shape.more == nil && shape.listed.isEmpty, "\(w)")
            #expect(b.toolTokens == (w == 131_072 ? 16_384 : 24_000), "\(w)")
            #expect(shape.core.contains { $0.name == MemTools.save })
        }
    }

    /// The folders stay in the base of a 64k window, and all else that has no room there can be asked for.
    @Test func theFoldersStayInASmallWindowAndNothingIsLost() {
        let every = Tools.all + MemTools.all
        for w in [61_440, 65_536, 100_000] {
            let b = Budget.of(window: w), s = ToolShape.of(every, b), there = Set((s.core + s.listed).map(\.name))
            #expect(b.allBuiltIn && s.more != nil && s.core.contains { $0.name == MailTools.folder } && there.isSuperset(of: every.map(\.name)), "\(w): \(s.core.map(\.name))")
            #expect(s.core.map(\.name) == ToolShape.of(every, b).core.map(\.name))
        }
    }

    @Test func servicesOfOneOrTwoToolsJoinTheBaseAndThreeDoNot() {
        for n in 1...3 {
            let server = (1...n).map { i in Tool(name: "home__t\(i)", label: "Home/t\(i)", icon: "", description: String(repeating: "Does job \(i) for the person. ", count: 8), usual: .ask, parameters: [], schema: .obj(("type", .string("object"))), server: "Home") { _, _ in "" } }
            let b = Budget.of(window: 131_072), shape = ToolShape.of(Tools.all + server, b)
            if n <= 2 {
                #expect(shape.core.count == (n == 1 ? 43 : 44) && shape.more == nil && shape.core.contains { $0.name == "home__t1" })
            } else {
                #expect(shape.core.count == 42 && shape.moreCost == 104 && shape.more != nil)
                #expect(shape.coreCost == 10_328)
            }
        }
    }
}
