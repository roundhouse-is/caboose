import XCTest

final class PictureUITests: ScreenTest {
    /// On a server without edits: the newest picture, one that is picked from its menu, and the way back to where it came from.
    func testAPictureIsChangedAndLeadsBack() {
        server.add(.words("A small blue train"))
        open()
        turnOn("Make a picture"); say("A small red train")
        XCTAssert(app.buttons["A small red train"].waitForExistence(timeout: patience))
        turnOn("Make a picture"); seen("Change this image"); tap("Do not change this image")
        XCTAssert(app.buttons["Do not change this image"].waitForNonExistence(timeout: 5))
        turnOn("Make a picture")
        tap("More"); tap("Change this image"); seen("Do not change this image")
        say("Make it blue")
        XCTAssert(app.buttons["A small blue train"].waitForExistence(timeout: patience))
        tap("Drawn again from the new description"); seen("A small red train"); tap("Close")
        XCTAssertEqual(server.paths.filter { $0 == "/v1/images/generations" }.count, 2)
    }
}
