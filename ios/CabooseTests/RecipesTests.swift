import Foundation
import Testing
@testable import Caboose

/// The block catalogue and the recipe schema, as recipes.json says. The same as `RecipesTest` of the Android app.
@MainActor struct RecipesTests {
    private func strings(_ j: JSON?) -> [String] { (j?.items ?? []).compactMap(\.text) }

    @Test func theCatalogueHasTheBlocksAndSettingsOfTheSharedTable() throws {
        let blocks = try #require(try vectors("recipes")["blocks"]?.fields)
        #expect(Recipes.blocks.map(\.block) == blocks.map(\.key))
        #expect(Recipes.blocks.map(\.settings) == blocks.map { strings($0.value) })
    }

    @Test func theFixedListsAreThoseOfTheSharedTable() throws {
        let l = try #require(try vectors("recipes")["lists"])
        #expect(Recipes.actions == strings(l["actions"]))
        #expect(Recipes.groups == strings(l["groups"]))
        #expect(Recipes.sorts == strings(l["sorts"]))
        #expect(Recipes.dates == strings(l["dates"]))
        #expect(Recipes.periods == strings(l["periods"]))
        #expect(Recipes.by == strings(l["by"]))
        #expect(Recipes.sections == strings(l["sections"]))
    }

    @Test func aRecipePassesTheSchemaOrNamesItsFirstFault() throws {
        let cases = try #require(try vectors("recipes")["check"]?.items)
        #expect(!cases.isEmpty)
        for c in cases {
            let id = c["id"]?.text ?? "", r = try #require(c["recipe"])
            let got = Recipes.check(r.text ?? r.encoded)
            #expect(got.fault == c["fault"]?.text, "\(id)")
            #expect((got.recipe != nil) == c["ok"]?.flag, "\(id)")
        }
    }

    @Test func theBuiltInRecipesAreThoseOfTheSharedTableAndPass() throws {
        let builtin = try #require(try vectors("recipes")["builtin"]?.fields)
        #expect(!builtin.isEmpty)
        for b in builtin {
            let mine = try #require(Recipes.builtin(b.key))
            #expect(Recipes.check(b.value.encoded).recipe == mine, "\(b.key)")
            #expect(Recipes.check(Recipes.text(mine)).recipe == mine, "\(b.key)")
        }
    }

    @Test func theRecipeIsCarriedInABackupAsTheKindIs() throws {
        let old = try JSONDecoder().decode(FolderCopy.Row.self, from: Data(#"{"id":1,"name":"Repair","state":"kept","createdAt":1000}"#.utf8))
        #expect(old.recipe == nil)
        let f = Folder(name: FolderBill.yours, at: Date(milliseconds: 10_000))
        f.state = .kept; f.kindName = Folder.bills; f.code = 7
        f.recipe = Recipes.text(try #require(Recipes.builtin(Folder.bills)))
        let (copy, _, _) = FolderCopy.of([f], [:])
        #expect(copy.folders.first?.recipe == f.recipe)
        let back = try #require(copy.all([:]).first)
        #expect(back.isBills)
        #expect(Recipes.of(back.recipe) == Recipes.builtin(Folder.bills))
    }

    @Test func aKindWithoutARecipeHasNone() { #expect(Recipes.builtin("general") == nil) }

    @Test func aKeptRecipeThatNoLongerPassesDrawsTheGeneralFolder() {
        #expect(Recipes.of("") == nil)
        #expect(Recipes.of("{\"v\":2,\"blocks\":[{\"block\":\"papers\"}]}") == nil)
        #expect(Recipes.of(Recipes.text(Recipes.builtin(Folder.bills)!)) == Recipes.builtin(Folder.bills))
    }
}
