import XCTest

final class ShelfQA: XCTestCase {
    private func importProblemSources() -> XCUIApplication {
        continueAfterFailure = false
        let app = XCUIApplication(bundleIdentifier: "orgIdentifier.iosApp")
        app.launch()
        func button(_ label: String, timeout: TimeInterval = 10) -> XCUIElement {
            let item = app.buttons[label].firstMatch
            XCTAssertTrue(item.waitForExistence(timeout: timeout), app.debugDescription)
            return item
        }
        button("发现").tap()
        button("导入书源").tap()
        let input = app.textViews["sourceImportInput"].firstMatch
        XCTAssertTrue(input.waitForExistence(timeout: 5))
        input.tap(); input.typeText("http://127.0.0.1:18091/sources")
        button("检查并选择").tap()
        XCTAssertTrue(app.staticTexts.matching(NSPredicate(format:"label CONTAINS %@", "可导入 2 个")).firstMatch.waitForExistence(timeout:10))
        button("导入所选").tap()
        return app
    }

    func testSanqiOriginalAddressReturnsNoBooks() {
        let app = importProblemSources()
        let source = app.buttons.matching(NSPredicate(format:"label CONTAINS %@", "000 QA Sanqi")).firstMatch
        XCTAssertTrue(source.waitForExistence(timeout: 10)); source.tap()
        let category = app.buttons["总点击榜"].firstMatch
        XCTAssertTrue(category.waitForExistence(timeout: 10)); category.tap()
        XCTAssertTrue(app.staticTexts["没有找到书籍，请更换关键词或分类"].firstMatch.waitForExistence(timeout: 40), app.debugDescription)
    }

    func testSevenPointColdDiscoveryAndFreeChapter() {
        let app = importProblemSources()
        func button(_ label: String, timeout: TimeInterval = 10) -> XCUIElement {
            let item = app.buttons[label].firstMatch
            XCTAssertTrue(item.waitForExistence(timeout: timeout), app.debugDescription)
            return item
        }
        let source = app.buttons.matching(NSPredicate(format:"label CONTAINS %@", "000 QA SevenPoint")).firstMatch
        XCTAssertTrue(source.waitForExistence(timeout: 10)); source.tap()
        button("月票榜").tap()
        let book = app.buttons.matching(NSPredicate(format:"label CONTAINS %@ OR label CONTAINS %@ OR label CONTAINS %@", "神宠供应商", "玄鉴仙族", "诡秘之主")).firstMatch
        XCTAssertTrue(book.waitForExistence(timeout: 50), app.debugDescription)
        book.tap()
        let intro = app.staticTexts.matching(NSPredicate(format:"label CONTAINS %@", "🏷 简介：")).firstMatch
        XCTAssertTrue(intro.waitForExistence(timeout: 30), app.debugDescription)
        button("阅读").tap()
        let reader = app.webViews.firstMatch
        XCTAssertTrue(reader.waitForExistence(timeout: 60), app.debugDescription)
        let textReady = XCTNSPredicateExpectation(predicate: NSPredicate { _, _ in
            reader.staticTexts.allElementsBoundByIndex.map(\.label).joined().count > 100
        }, object: reader)
        XCTAssertEqual(XCTWaiter.wait(for: [textReady], timeout: 30), .completed)
        print("SOURCE_INVESTIGATION SevenPoint visible reader characters: \(reader.staticTexts.allElementsBoundByIndex.map(\.label).joined().count)")
        let screenshot = XCTAttachment(screenshot: app.screenshot())
        screenshot.name = "SevenPoint original rules free chapter"
        screenshot.lifetime = .keepAlways
        add(screenshot)
    }
}
