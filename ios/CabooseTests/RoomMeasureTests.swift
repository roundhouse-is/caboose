import Foundation
import Testing
@testable import Caboose

/// The measured tool room numbers on the iPhone, kept so the docs stay checkable.
@MainActor struct RoomMeasureTests {
    private func ask(_ names: String...) -> String { JSON.obj(("names", .array(names.map(JSON.string)))).encoded }

    @Test func theToolRoomAt4k128kAndUp() {
        let all = Tools.all + MemTools.all
        let small = Budget.of(window: 4_096), s4 = ToolShape.of(all, small)
        #expect(s4.core.count == 2 && s4.coreCost == 142 && s4.moreCost == 97)
        #expect(small.toolTokens == 512 && ToolRoom.margin(all, small) == 79)
        let save = all.first { $0.name == MemTools.save }!
        #expect(Budget.tokens(save.spec(small.tier).encoded) == 66)
        let k = ToolKit(all, small, reserve: 250), tokens = k.tokens
        #expect(tokens == 239 + 250)
        #expect(!ToolKit(all, small, reserve: 250).answer(MoreTools.name, ask(MemTools.save)).hasPrefix("Ready"))
        for w in [131_072, 200_000, 1_000_000] {
            let b = Budget.of(window: w), shape = ToolShape.of(all, b)
            #expect(shape.core.count == 43 && shape.coreCost == 9_286 && shape.moreCost == 0, "\(w)")
            #expect(ToolRoom.margin(all, b) == 580 && shape.more == nil && shape.listed.isEmpty, "\(w)")
            #expect(b.toolTokens == (w == 131_072 ? 16_384 : 24_000), "\(w)")
            #expect(shape.core.contains { $0.name == MemTools.save })
        }
    }

    @Test func servicesOfOneOrTwoToolsJoinTheBaseAndThreeDoNot() {
        for n in 1...3 {
            let server = (1...n).map { i in Tool(name: "home__t\(i)", label: "Home/t\(i)", icon: "", description: String(repeating: "Does job \(i) for the person. ", count: 8), usual: .ask, parameters: [], schema: .obj(("type", .string("object"))), server: "Home") { _, _ in "" } }
            let b = Budget.of(window: 131_072), shape = ToolShape.of(Tools.all + server, b)
            if n <= 2 {
                #expect(shape.core.count == (n == 1 ? 42 : 43) && shape.more == nil && shape.core.contains { $0.name == "home__t1" })
            } else {
                #expect(shape.core.count == 41 && shape.coreCost == 9_127 && shape.moreCost == 104 && shape.more != nil)
            }
        }
    }
}
