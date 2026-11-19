# Repository Guidelines
*仓库指南*

## Project Structure & Module Organization / 项目结构与模块组织
- `shared/` 承载 KMP 核心（Gradle 模块 `:shared`）；公共逻辑写在 `shared/src/commonMain/kotlin/com/compose/read/`，按职责分包：`model/`（`Book`/`Chapter`）、`data/`（`BookRepository` 接口与 `OfflineFirstBookRepository` 离线优先实现）、`network/`（Ktor `BookApi` + `@Serializable` DTO）、`ui/`（`BookshelfViewModel`/`ReaderViewModel`，纯 Kotlin，非 androidx ViewModel）、`imports/`（`TxtBookParser` 本地 txt 切章）、`db/`（`expect fun createDatabaseDriver()`）。 / `shared/` hosts the KMP core (`:shared`); put shared logic under `shared/src/commonMain/kotlin/com/compose/read/` in packages `model/`, `data/`, `network/`, `ui/`, `imports/`, `db/`.
- 平台特定代码放在 `androidMain`、`iosMain`：Android 用 `AndroidSqliteDriver`（`MainActivity` 里调用 `initDatabase(context)` 注入 Context），iOS 用 `NativeSqliteDriver`，并在 `iosMain` 的 `IosBookStore` 中把 Flow/协程收敛为回调供 Swift 调用。 / Platform code lives in `androidMain`/`iosMain`; iOS exposes a callback-based `IosBookStore` facade over coroutines/Flow.
- SQLDelight schema 在 `shared/src/commonMain/sqldelight/com/compose/read/db/Reader.sq`（表 `book`、`chapter`，库名 `ReaderDatabase`，生成 `readerQueries`）。 / SQLDelight schema lives in `shared/src/commonMain/sqldelight/.../Reader.sq`.
- `androidApp/` 提供 Jetpack Compose UI（`MainActivity` + `ui/BookshelfScreen.kt`、`ui/ReaderScreen.kt`，无导航库，用状态切换页面）；`iosApp/` 通过 CocoaPods 暴露 SwiftUI 外层（`ContentView.swift` 内 `AppModel` 持有 `IosBookStore`）。 / `androidApp/` delivers the Compose UI; `iosApp/` exposes the SwiftUI shell via CocoaPods.

## Build, Test, and Development Commands / 构建、测试与开发命令
- `./gradlew :androidApp:assembleDebug` 构建 Android 调试包；`./gradlew :androidApp:installDebug` 安装到已连接设备或模拟器。 / Builds and installs the Android debug APK.
- `./gradlew :shared:allTests` 运行全部共享测试（含 `androidUnitTest`）。 / Runs all shared tests including JVM unit tests.
- `./gradlew :shared:generateCommonMainReaderDatabaseInterface`（或任意 `assemble`）在修改 `Reader.sq` 后重新生成 SQLDelight 代码。 / Regenerate SQLDelight code after editing `Reader.sq`.
- `./gradlew :shared:podInstall` 在打开 `iosApp/iosApp.xcworkspace` 前同步 CocoaPods；改动 shared 对外 API 后需在 Xcode 重新构建以更新 `shared` framework。 / Sync CocoaPods before opening the workspace; rebuild the shared framework after changing shared APIs.
- 若依赖有变动，`./gradlew clean` 可清理构建缓存。 / `./gradlew clean` resets build caches if dependencies change.

## Coding Style & Naming Conventions / 代码风格与命名规范
- 遵循 Kotlin 官方风格：四空格缩进，类型用 PascalCase，成员用 camelCase。 / Follow Kotlin official style: 4-space indent, PascalCase types, camelCase members.
- 包名保持在 `com.compose.read.*` 下；Swift 类型命名与 Kotlin 对应。 / Packages stay under `com.compose.read.*`; mirror Swift types with their Kotlin counterparts.
- Compose 界面文件命名 `<Feature>Screen.kt`，子组件保持同文件私有的写法（与 `BookshelfScreen`/`ReaderScreen` 现有风格一致）。 / Compose screens follow `<Feature>Screen.kt` with private sub-composables in the same file.
- UI 层只依赖 `BookRepository` 接口，不要直接引用 `OfflineFirstBookRepository` 或 SQLDelight 生成类；ViewModel 通过构造注入 `CoroutineScope`。 / UI depends only on the `BookRepository` abstraction; ViewModels take an injected `CoroutineScope`.
- 注意 Kotlin/Native 限制：暴露给 Swift 的类（如 `IosBookStore`）不要依赖默认参数生成 ObjC 重载，需显式提供无参构造。 / For Kotlin/Native, expose explicit no-arg constructors to Swift; default args do not generate ObjC overloads.

## Tech Stack / 技术栈
- Kotlin 2.0.0、AGP 8.7.3、Compose（material3）、SQLDelight 2.0.2、Ktor 2.3.12（Android 用 okhttp、iOS 用 darwin 引擎）、kotlinx-serialization 1.6.3、kotlinx-coroutines 1.8.1、Coil 2.6.0。版本统一在 `gradle/libs.versions.toml` 管理，子模块用 `alias(libs.plugins.*)` / `libs.*` 引用。 / Versions are centralized in `gradle/libs.versions.toml`.
- 数据策略为离线优先：读全部走本地 DB（`asFlow()`），`refresh()` 拉远端后 upsert 并保留 `last_read_chapter_id`。 / Offline-first: reads come from local DB; `refresh()` upserts remote data while preserving reading progress.

## Testing Guidelines / 测试指南
- 使用 `kotlin.test` 编写单元测试；类名 `<Subject>Test`，方法名用 `given_when_then` 风格（如 `givenBookWithProgress_whenCreateReaderViewModel_thenOpensLastReadChapter`）。 / Write unit tests with `kotlin.test`; name classes `<Subject>Test` and methods `given_when_then`.
- 共享逻辑测试放 `commonTest`（ViewModel 测试用 `FakeBookRepository` + `runTest`/`advanceUntilIdle`）；数据库测试放 `androidUnitTest`（用 `JdbcSqliteDriver(IN_MEMORY)`）。 / Shared tests in `commonTest` with `FakeBookRepository` and `runTest`; DB tests in `androidUnitTest` with an in-memory `JdbcSqliteDriver`.
- 运行 `./gradlew :shared:allTests` 验证；完成 `pod install` 后在 Xcode 运行 shared 目标验证 iOS 集成。 / Run `./gradlew :shared:allTests`; after `pod install`, validate iOS integration in Xcode.
- Android UI 测试（如新增）放 `androidApp/src/androidTest`，使用 `./gradlew connectedAndroidTest` 执行。 / Android UI tests live in `androidApp/src/androidTest` and run with `./gradlew connectedAndroidTest`.

## Commit & Pull Request Guidelines / 提交与PR指南
- 提交标题保持简洁的祈使句，可中英对照以契合历史记录。 / Prefer concise, imperative commit titles; bilingual notes match existing history.
- 在描述中引用相关 issue（如 `Fixes #123`）并标注影响平台（shared/android/ios）。 / Reference issues in the description and list platform impact.
- PR 需说明功能改动，为 UI 提供平台截图，并记录手动测试步骤；在请求评审前先确认上述构建与测试命令全部通过。 / PRs should describe changes, attach platform screenshots, record manual test steps, and verify the commands above before review.
