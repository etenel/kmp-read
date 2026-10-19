# Repository Guidelines
*仓库指南*

## Project Structure & Module Organization / 项目结构与模块组织
- `shared/` hosts the KMP core; place shared logic in `shared/src/commonMain/kotlin/com/...`. / `shared/` 承载KMP核心；公共逻辑写在 `shared/src/commonMain/kotlin/com/...`。
- Mirror platform specifics under `androidMain`, `iosMain`, and align tests with matching `*Test` source sets. / 平台特定代码放在 `androidMain`、`iosMain` 等目录，并在对应的 `*Test` 源集中维护测试。
- `androidApp/` 提供 Jetpack Compose UI，`iosApp/` 通过 CocoaPods 暴露 SwiftUI 外层。 / `androidApp/` delivers the Jetpack Compose UI, while `iosApp/` exposes the SwiftUI shell via CocoaPods.

## Build, Test, and Development Commands / 构建、测试与开发命令
- `./gradlew :androidApp:assembleDebug` builds the Android debug APK. / `./gradlew :androidApp:assembleDebug` 构建 Android 调试包。
- `./gradlew :androidApp:installDebug` pushes the app to a connected emulator or device. / `./gradlew :androidApp:installDebug` 将应用安装到已连接设备或模拟器。
- `./gradlew :shared:podInstall` syncs CocoaPods before opening `iosApp/iosApp.xcworkspace`. / `./gradlew :shared:podInstall` 在打开 `iosApp/iosApp.xcworkspace` 前同步 CocoaPods。
- `./gradlew clean` resets build caches if dependencies change. / 若依赖有变动，`./gradlew clean` 可清理构建缓存。

## Coding Style & Naming Conventions / 代码风格与命名规范
- Follow Kotlin official style: 4-space indent, PascalCase types, camelCase members. / 遵循 Kotlin 官方风格：四空格缩进，类型用 PascalCase，成员用 camelCase。
- Compose screens follow `<Feature>Screen.kt`; keep previews in the Android module. / Compose 界面文件命名 `<Feature>Screen.kt`，预览代码放在 Android 模块。
- Packages stay under `com.compose.read.*`; mirror Swift types with their Kotlin counterparts. / 包名保持在 `com.compose.read.*` 下；Swift 类型命名与 Kotlin 对应。

## Testing Guidelines / 测试指南
- Write unit tests with `kotlin.test`; name classes `<Subject>Test` and methods `given_when_then`. / 使用 `kotlin.test` 编写单元测试；类名 `<Subject>Test`，方法名 `given_when_then`。
- Run shared coverage via `./gradlew :shared:allTests`. / 通过 `./gradlew :shared:allTests` 运行共享测试覆盖。
- Android UI tests live in `androidApp/src/androidTest` and run with `./gradlew connectedAndroidTest`. / Android UI 测试位于 `androidApp/src/androidTest`，使用 `./gradlew connectedAndroidTest` 执行。
- After `pod install`, execute the shared target in Xcode to validate iOS integration. / 完成 `pod install` 后，在 Xcode 运行 shared 目标验证 iOS 集成。

## Commit & Pull Request Guidelines / 提交与PR指南
- Prefer concise, imperative commit titles; bilingual notes match existing history. / 提交标题保持简洁的祈使句，可中英对照以契合历史记录。
- Reference issues in the description (e.g., `Fixes #123`) and list platform impact. / 在描述中引用相关 issue（如 `Fixes #123`）并标注影响平台。
- Pull requests should describe feature changes, attach platform screenshots for UI, and record manual test steps. / PR 需说明功能改动，为 UI 提供平台截图，并记录手动测试步骤。
- Verify the commands above before requesting review. / 在请求评审前，先确认以上命令全部通过。
