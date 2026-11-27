import XCTest

final class ShelfQA: XCTestCase {
    func testSourceWebAndTransportCompatibility() {
        continueAfterFailure = false
        let app = XCUIApplication(bundleIdentifier: "orgIdentifier.iosApp")
        app.launch()
        func button(_ name: String) -> XCUIElement {
            let item = app.buttons[name].firstMatch
            XCTAssertTrue(item.waitForExistence(timeout: 10), app.debugDescription)
            return item
        }
        button("发现").tap()
        button("导入书源").tap()
        let input = app.textViews["sourceImportInput"].firstMatch
        XCTAssertTrue(input.waitForExistence(timeout: 5))
        input.tap()
        input.typeText("http://127.0.0.1:18091/sources")
        button("检查并选择").tap()
        XCTAssertTrue(app.staticTexts.matching(NSPredicate(format: "label CONTAINS %@", "可导入 5 个")).firstMatch.waitForExistence(timeout: 10), app.debugDescription)
        let importButton = button("导入所选")
        if !importButton.isHittable { app.swipeUp() }
        importButton.tap()
        for (source, result) in [("000 QA Cookie", "QA Cookie ok"), ("000 QA DNS", "QA DNS OK"), ("000 QA Navigation", "QA Navigation OK"), ("000 QA Proxy", "QA Proxy OK"), ("000 QA Resource", "QA Resource OK")] {
            let item = app.buttons.containing(NSPredicate(format: "label CONTAINS %@", source)).firstMatch
            XCTAssertTrue(item.waitForExistence(timeout: 10), app.debugDescription)
            if !item.isHittable { app.swipeUp() }
            item.tap()
            let category = app.buttons[result].firstMatch
            XCTAssertTrue(category.waitForExistence(timeout: 20), app.debugDescription)
            item.tap()
        }
        let screenshot = XCTAttachment(screenshot: app.screenshot())
        screenshot.name = "Source compatibility verified"
        screenshot.lifetime = .keepAlways
        add(screenshot)
    }
}
