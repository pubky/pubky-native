import XCTest

/// The floating bottom bar gets out of the way of the keyboard (it would ride on top of it and cover the field), and
/// comes back when the keyboard goes, following the keyboard's own notifications.
@MainActor
final class BottomBarKeyboardUITests: XCTestCase {
    func testTheBarHidesWithTheKeyboardAndReturnsWithoutIt() {
        continueAfterFailure = false
        let app = XCUIApplication()
        app.launchArguments = ["-uiFixture", "restored"]
        app.launch()

        let bar = app.descendants(matching: .any)["home.bottomBar"]
        XCTAssertTrue(bar.waitForExistence(timeout: 20), "the bar on Home")
        app.buttons["Search"].tap()
        let field = app.textFields["search.field"]
        XCTAssertTrue(field.waitForExistence(timeout: 10))

        // The search screen focuses its field: the keyboard comes up and the bar goes.
        let keyboard = app.keyboards.firstMatch
        XCTAssertTrue(keyboard.waitForExistence(timeout: 10), "the keyboard is up")
        XCTAssertTrue(waitUntilGone(bar), "the bar is gone while the keyboard is up")
        dismissTypingTip(app)
        XCTAssertTrue(keyboard.exists, "the keyboard is still up")
        XCTAssertTrue(waitUntilGone(bar), "and the bar is still gone")

        app.keyboards.buttons["search"].tap()
        XCTAssertTrue(bar.waitForExistence(timeout: 10), "the bar is back once the keyboard is down")
        XCTAssertTrue(app.buttons["Home"].isHittable)
    }

    /// The first keyboard a simulator ever shows gets a system tip about sliding to type, about a second after it comes
    /// up. It covers the keys, which stay in the accessibility tree: a tap on one lands on the tip and does nothing.
    /// Its Continue button uncovers them. The system shows the tip once, so its absence is no failure.
    private func dismissTypingTip(_ app: XCUIApplication) {
        let tip = app.otherElements["UIContinuousPathIntroductionView"]
        guard tip.waitForExistence(timeout: 5) else { return }
        tip.buttons.firstMatch.tap()
        XCTAssertTrue(tip.waitForNonExistence(timeout: 5), "the typing tip is gone")
    }

    private func waitUntilGone(_ element: XCUIElement, timeout: TimeInterval = 5) -> Bool {
        let gone = NSPredicate(format: "exists == false")
        return XCTWaiter().wait(for: [XCTNSPredicateExpectation(predicate: gone, object: element)], timeout: timeout) == .completed
    }
}
