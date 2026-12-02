# Book-source application checks

- Android WebView checks require a system WebView supporting `MULTI_PROFILE` and `GET_COOKIE_INFO`. Source profiles isolate cookies and web storage; older engines show an update message instead of sharing credentials. The legacy global Cookie jar is intentionally not migrated, so existing website sessions must sign in again.
- Android: build `:androidApp:assembleDebugAndroidTest` and run `BookSourceRequestTest` with AndroidJUnitRunner. Its HTTP fixtures run inside the device; no external website is required.
- iOS: run `python3 scripts/qa/source_fixture.py` on the development Mac. Add `SourceCompatibilityUITests.swift` to an XCTest UI test target, install the current `orgIdentifier.iosApp` build on a simulator, and run the target. The test imports five `000 QA …` sources and checks their generated categories. Use a test simulator and remove these five sources after the run; existing books are not needed by the test.
- Shared: `./gradlew :shared:allTests` runs the script, parser, timeout, and native transport tests. Native transport tests create their own loopback server and include cancellation and legacy GBK URL bytes.

The live collection check is opt-in:

```sh
KMPREAD_SOURCE_COLLECTION=/path/to/yck-novel.json \
KMPREAD_SOURCE_REPORT=/tmp/source-report.json \
./gradlew --no-configuration-cache :shared:testDebugUnitTest --tests '*ImportedSourceCollectionTest'
```

A successful test task means the report was produced and source definitions were preserved. Inspect every report entry's `success`, `stage`, and `error` before claiming a live website works.

## Original Sanqi / SevenPoint investigation

The two unchanged rule definitions from the supplied collection are in `docs/verification/fixtures/problem-sources.json`. These live checks depend on current website availability and test publicly accessible free chapters only.

Android (after installing both app and test APK):

```sh
adb shell am instrument -w -r -e liveSources true \
  -e class com.compose.read.android.ProblemSourceDeviceTest \
  com.compose.read.android.test/androidx.test.runner.AndroidJUnitRunner
```

iOS: run `python3 scripts/qa/source_fixture.py --problem-sources` and add **only** `ProblemSourceUITests.swift` to a separate XCTest UI target (both QA files use the same class name). The local endpoint serves source definitions; all book requests go to the original websites. It changes only display names and appends `#qa-problem-investigation` to source identity URLs to isolate test data. The tests import two sources, check Sanqi's empty result, and open SevenPoint's monthly ranking, details, and free chapter. Run on a test simulator without an existing Qidian session to check initial Cookie setup. Remove these two QA sources and any associated QA books afterward.

An optional JVM report checks discovery before and after a normal search, with independent detail/directory/content stages:

```sh
KMPREAD_SOURCE_INVESTIGATION=/path/to/yck-novel.json \
KMPREAD_INVESTIGATION_REPORT=/tmp/problem-sources.json \
./gradlew --no-configuration-cache :shared:testDebugUnitTest --tests '*SourceInvestigationTest'
```

JVM tests have no system WebView; a cold Cookie initialization failure there is an environment limitation, not proof of website failure. A stage returning an empty list also does not establish that a source is usable. Use the device tests and HTTP/browser evidence together.

## Reader first frame

Serve `shared/reader` on `http://127.0.0.1:18093` and run `ReaderFirstFrameCheck.js` with Playwright's `run-code --filename`. The check delays the bundled font, sends chapter data before settings, then applies a saved font size and dark palette. It verifies the page stays hidden on the native background until the font and layout are ready, and the first visible typography, pagination width, and reading position remain stable. Run again to cover reopening the page with a warm browser cache.

With the same server, run `ReaderNavigationCheck.js` to check the persistent progress footer, overlay toolbar and direct next-chapter navigation in all four reading modes. The check delays the adjacent chapter and verifies the last chapter disables the button.

Run `ReaderMarginsCheck.js` to compare the left and right edges of wrapped text deep into a chapter at a viewport width with fractional margins.

Run `ReaderBackgroundCheck.js` on the same server to check preset contrast, custom colors and settings saved by versions that supported background images.

Run `ReaderTouchCheck.js` in Chromium with the same server. It uses CDP `Input.dispatchTouchEvent` and is not a Firefox/WebKit test. It checks non-primary taps and swipes, cancellation, releases outside the reading area, long presses, and recovery on the next touch. Cancellation discards the pending turn and cleans up its animation; it does not commit a page or chapter change. `touchCancel` terminates the active contacts, so that branch deliberately does not send an additional `touchEnd`. Progress is compared exactly, and capture IDs come from DOM events rather than reader implementation variables.
