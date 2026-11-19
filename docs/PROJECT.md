# kmpRead 项目文档

跨端电子书阅读器（Kotlin Multiplatform）。共享层承载模型、网络、数据库与状态逻辑，Android 用 Jetpack Compose、iOS 用 SwiftUI 各写一层薄 UI。

- 仓库根：`/Users/wls/AndroidStudioProjects/kmpRead`
- Gradle 根工程名：`Read`（`settings.gradle.kts`），模块 `:shared`、`:androidApp`
- 包名统一：`com.compose.read.*`（Android 应用命名空间 `com.compose.read.android`）

---

## 1. 功能概览

| 功能 | 说明 | 落点 |
| --- | --- | --- |
| 书架 | 列表和网格均显示阅读进度和最新章节，下拉刷新在线书的目录，保存布局偏好 | `BookshelfScreen` / `BookshelfView` |
| 阅读 3.0 书源 | 在发现页手动导入网址、JSON 或文件。推荐地址可按需填入，按地址保存完整书源对象 | `DiscoveryScreen` / `DiscoveryView` + `SourceBrowserViewModel` |
| 发现与换源 | 展开书源查看分类标签，在同一页切换来源。阅读页可查找同名书并手动换源 | `SourceBrowserViewModel` / `SourceSwitchViewModel` |
| 目录刷新 | 启动时及手动刷新已入架在线书的目录；失败保留对应缓存并提示 | `OfflineFirstBookRepository.refresh()` |
| 阅读正文 | 在线阅读默认预加载后续三章，可离线缓存。支持滑动、覆盖、仿真和跨章连续滚动 | `ReaderScreen` / `ReaderView` + `shared/reader` |
| 章节目录 | 底部弹层高亮当前章，可用右侧滚动条快速定位，再点击章节进入阅读 | `ReaderCatalog` / `ReaderCatalogSheet` |
| 阅读设置 | 字体、字号、行距、段距、加粗、文字和纸张颜色、明暗、简繁转换，存为本机偏好 | [阅读器说明](READER.md) |
| 阅读进度 | 保存正在读的章节和书内位置，重开继续阅读 | `saveReadingProgress()` 和设备本地偏好 |
| 本地 TXT | 可手动选文件，或递归扫描获授权的文件夹并批量导入；自动识别章节 | `TxtScanScreen` / `TxtScanView` + `TxtBookParser` |
| 自定义主题 | 可选浅色、深色或跟随系统，支持自定义强调色。Android 根据折叠铰链调整导航与正文的布局 | `ShelfAppearance` / `LibraryAppearanceView` + `FoldAwareFrame` |
| 空态/错误态 | 空书架引导导入本地书或添加书源；书架和阅读页提供错误提示与重试 | 两端书架页、阅读页与书源页 |

---

## 2. 模块与目录

```
kmpRead/
├── shared/                       KMP 核心（:shared，CocoaPods framework "shared"，静态库）
│   └── src/
│       ├── commonMain/kotlin/com/compose/read/
│       │   ├── model/            Book.kt（含 BookSource）、Chapter.kt
│       │   ├── data/             BookRepository.kt（接口）、OfflineFirstBookRepository.kt、RowMappers.kt
│       │   ├── source/           LegadoBookSource.kt、LegadoSourceClient.kt、LegadoRuleEngine.kt、SourceUrl.kt
│       │   ├── ui/               BookshelfViewModel.kt、ReaderViewModel.kt、SourceBrowserViewModel.kt（纯 Kotlin）
│       │   ├── imports/          TxtBookParser.kt（txt 切章）
│       │   └── db/               DatabaseDriverFactory.kt（expect fun createDatabaseDriver）
│       ├── commonMain/sqldelight/com/compose/read/db/Reader.sq、1.sqm（旧库迁移）
│       ├── androidMain/          db/DatabaseDriverFactory.android.kt（AndroidSqliteDriver + initDatabase）
│       ├── iosMain/              IosBookStore.kt（回调门面）、db/DatabaseDriverFactory.ios.kt（NativeSqliteDriver）
│       ├── commonTest/           ViewModel、书源浏览、规则/请求解析与 TxtBookParser 测试
│       └── androidUnitTest/      ReaderDatabaseTest、BookSourceRepositoryTest（JdbcSqliteDriver IN_MEMORY）
├── androidApp/                   Compose UI（:androidApp）
│   └── src/main/java/com/compose/read/android/
│       ├── MainActivity.kt       initDatabase、edge-to-edge、ReadApp 书架/发现/阅读状态导航、txt 导入
│       ├── MyApplicationTheme.kt 主题（深浅色 + 系统栏图标）
│       └── ui/                   BookshelfScreen.kt、DiscoveryScreen.kt、ReaderScreen.kt
└── iosApp/                       SwiftUI 外层（CocoaPods，workspace: iosApp.xcworkspace）
    └── iosApp/                   iOSApp.swift、ContentView.swift（AppModel、书架、发现、阅读与设置/目录弹层）
```

---

## 3. 架构与数据流

```
Compose UI / SwiftUI
        │  只依赖 BookRepository 接口（iOS 走 IosBookStore 回调门面）
        ▼
BookshelfViewModel / SourceBrowserViewModel / ReaderViewModel / IosBookStore
        │
        ▼
OfflineFirstBookRepository ──读──▶ SQLDelight 本地库 reader.db（asFlow 响应式）
        │
        └──▶ LegadoSourceClient ──Ktor 请求──▶ 用户导入书源对应的网站
                    │                             │ HTML
                    └── LegadoRuleEngine（Ksoup DOM / CSS）◀──┘
                              │ 书籍详情 / 目录 / 正文
                              └──仓库写入本地缓存
```

离线优先要点：

- 书架与目录从本地 DB 读取；`observeBooks()` 用 `asFlow().mapToList()` 在表变更时自动推送新列表。打开目录只读取标题、排序和链接，正文通过 `getChapter()` 按章加载。搜索/发现结果临时展示，只有加入书架后才保存书籍和目录。
- `getChapter()` 优先返回本地正文；在线章节尚无正文时，按关联书源抓取并缓存。网络或解析失败会传到阅读页，已经缓存的正文仍可离线阅读。
- `refresh()` 只逐本刷新已入架 `ONLINE` 书籍的目录，不再请求固定的书城接口。任一本失败时保留该书数据并继续其他书籍，最终返回是否全部成功；协程取消继续向上传播。
- 目录更新在事务中执行，按章节 URL 生成稳定 ID 并保留相同 ID 的正文；新增或重排章节不会串章。重新添加已有书籍会保留 `last_read_chapter_id`。
- 导入书源先验证整批 JSON，再事务写入 `book_source`；`addLocalBook()` / `deleteBook()` 也使用事务。数据库操作通过注入的 `ioDispatcher` 调度。

关键设计约束（改动前先看）：

- UI 层不得直接引用 `OfflineFirstBookRepository` 或 SQLDelight 生成类。
- `HttpClient` 出现在 `LegadoSourceClient` 公开构造签名中，`shared/build.gradle.kts` 里 `ktor.client.core` 用 `api(...)` 暴露；HTML 解析由共享层 Ksoup 0.1.2 完成。
- 行模型 → 领域模型集中在 `RowMappers.kt`；SQLDelight 把 INTEGER 生成为 `Long`，`Chapter.index` 需 `.toInt()`；`source` 未知值兜底为 `ONLINE`。
- Kotlin/Native 不为默认参数生成 ObjC 重载：`IosBookStore` 显式提供无参 `constructor()`。
- `AndroidSqliteDriver` 需要 Context：必须先在入口调用 `initDatabase(applicationContext)`，否则 `createDatabaseDriver()` 抛 `IllegalStateException`。
- 新导入的本地书按规范化正文生成 `txt:<摘要>`，同一本书的不同编码或换行风格不会重复入库。仍可识别旧版的 `local:<文件名>`。在线书和章节 ID 分别由来源地址生成，刷新在线目录不会覆盖本地书。

---

## 4. 数据模型与存储

`Book`：`id`、`title`、`author`、`coverUrl?`、`description`、`lastReadChapterId?`、`source`(ONLINE/LOCAL)、`sourceUrl?`、`bookUrl?`、`tocUrl?`、`tags`。
`Chapter`：`id`、`bookId`、`index`(从 0)、`title`、`content`、`url?`；在线目录初次入库时 `content` 为空，正文在阅读时补齐。
`LegadoBookSource` 对应阅读 JSON 的基础信息、请求头、搜索/发现 URL，以及 `ruleSearch/ruleExplore/ruleBookInfo/ruleToc/ruleContent`；`SourceBook`、`SourceChapter`、`ExploreCategory` 承载解析结果。

`shared/src/commonMain/sqldelight/com/compose/read/db/Reader.sq`（库名 `ReaderDatabase`，查询入口 `readerQueries`，文件名 `reader.db`）：

| 表 | 列 |
| --- | --- |
| `book` | `id` PK, `title`, `author`, `cover_url`, `description` 默认 `''`, `last_read_chapter_id`, `source` 默认 `'ONLINE'`, `source_url`, `book_url`, `toc_url`, `tags_json` |
| `chapter` | `id` PK, `book_id`, `` `index` `` NOT NULL, `title`, `content`, `url` |
| `book_source` | `source_url` PK（对应 `bookSourceUrl`）, `name`, `definition`（书源 JSON） |

查询包括本地书籍/章节读写、`insertOnlineBook/insertOnlineChapter`、`updateChapterContent`、书源查询/写入/删除以及 `updateLastReadChapter`。

`1.sqm` 将版本 1 升到版本 2，只新增上述网址字段和书源表，保留既有 TXT、正文与阅读进度。`2.sqm` 从版本 2 升到 3，为旧书设置空标签列表。旧固定接口数据缺少书源及网站地址，缓存仍可读，但需要从新书源重新添加才能更新目录。

改 `Reader.sq` 后重新生成接口：`./gradlew :shared:generateCommonMainReaderDatabaseInterface`。

---

## 5. 平台接入

Android（`MainActivity.kt`）
- `enableEdgeToEdge()`；API 29+ 关闭 `isNavigationBarContrastEnforced`，按当前书架主题或阅读纸张的明暗同步系统栏图标。
- `initDatabase(applicationContext)` 在 `setContent` 前调用。
- 无导航库：`ReadApp` 在书架、发现、阅读和扫描间切换；`FoldAwareFrame` 根据折叠铰链的位置摆放导航和内容，保留当前页面。
- 导入：使用系统文件和文件夹选择器。通过 `contentResolver` 读取文件或遍历文件夹，解码后交给仓库导入，支持 UTF-8、带 BOM 的 UTF-16 和 GB18030。
- 封面：Coil `AsyncImage`，无 `coverUrl` 时显示书名首字。
- 发现页的导入弹窗支持网址、JSON 文件和粘贴，状态与搜索/发现/分页操作由 `SourceBrowserViewModel` 管理。

iOS（`ContentView.swift`）
- `AppModel: ObservableObject` 持有 `IosBookStore()`，注册书架、目录、正文、错误和书源状态回调后调用 `start()`；在 `DispatchQueue.main.async` 中更新 `@Published`。
- Kotlin `List` 回调直接桥接为 Swift 数组；`onSourceStateChanged` 提供两端共用的书源浏览状态。
- 两端共用 `ReaderViewModel` 恢复进度、切换章节和预加载之后三章；iOS 通过 `IosBookStore` 接收阅读状态。关闭书籍会取消当前阅读会话的预加载工作，只有打开正文才保存章节进度。
- TXT 导入用 `.fileImporter` 选择文本或文件夹。iOS 按授权范围读取文件；阅读排版偏好通过 `@AppStorage` 持久化。
- 发现页支持从文件导入或粘贴 JSON。搜索规则用于阅读时查找候选来源，也可在书源编辑器试运行。
- `AppModel.deinit` 调用 `IosBookStore.close()` 取消 `CoroutineScope`。

---

## 6. 构建与运行

```bash
./gradlew :androidApp:assembleDebug      # 构建 Android 调试包
./gradlew :androidApp:installDebug       # 安装到设备/模拟器
./gradlew :shared:allTests               # 全部共享测试（含 androidUnitTest）
./gradlew :shared:generateCommonMainReaderDatabaseInterface   # 改 Reader.sq 后重生成
./gradlew :shared:podInstall             # 同步 CocoaPods
open iosApp/iosApp.xcworkspace           # iOS 需在 Xcode 构建（会产出 shared framework）
./gradlew clean                          # 依赖变更后清缓存
```

环境要点：`compileSdk 34`、`minSdk 26`、JVM target 1.8、iOS deployment target 16.0；`gradle.properties` 开启 configuration-cache 与 build cache，JVM/daemon 各 2G。

---

## 7. 测试

| 测试 | 位置 | 覆盖 |
| --- | --- | --- |
| `ViewModelTest` | commonTest | 书架、阅读进度恢复、上下章边界、正文按需加载、失败重试与过期请求处理 |
| `SourceBrowserViewModelTest` | commonTest | 书源导入/选择、发现不可用时保留搜索能力等状态行为 |
| `LegadoRuleEngineTest` | commonTest/source | 标签/CSS、片段根节点与表格行、属性/索引/组合、正则净化、正文段落、实体与不支持规则报错 |
| 书源客户端测试 | commonTest/source | 内置 HTML、JSON 响应与 Ktor MockEngine 验证请求、详情、目录和正文分页 |
| `TxtBookParserTest` | commonTest/imports | 中文标记切章、无标记单章、英文 `Chapter N` 切章、`isChapterTitle` 判定 |
| `ReaderDatabaseTest` | androidUnitTest | 本地读写、章节排序、进度持久化和版本 1 → 2 迁移 |
| `BookSourceRepositoryTest` | androidUnitTest | 书源持久化、整批导入验证、离线缓存、目录重排保留正文/进度及取消传播 |

约定：`kotlin.test` + `given_when_then` 命名；ViewModel 测试用 `FakeBookRepository` + `runTest`/`advanceUntilIdle`；DB 测试用 `JdbcSqliteDriver(IN_MEMORY)` 注入 Schema。Android UI 测试（如新增）放 `androidApp/src/androidTest`，用 `./gradlew connectedAndroidTest`。

模拟器回归：Android 通过系统选择器手动导入 UTF-16，再扫描文件夹；iOS 通过“文件”选择带子目录的文件夹。两端只保存三份不同正文，忽略非 TXT 和重复文本，单独报告损坏文件，并还原 GB18030 样本里的四字节汉字。书架切换深色和浅色后，两端阅读页的“跟随应用”均切换了实际纸张颜色。

---

## 8. 已知限制与待办

- 已移除 `BookApi` 和固定远程接口。导入弹窗默认留空，推荐集合可按需填入。文档用 `example.org` 演示结构。
- 当前支持 HTML 和部分 JSONPath 规则。可在同一书源中混用 HTML 和 JSON 页面。支持语法与兼容范围见 [书源文档](BOOK_SOURCES.md)。
- 书源删除或禁用后，已缓存正文仍可读；未缓存正文需要恢复原书源。旧固定接口书籍缺少网站地址，无法自动映射到新书源。
- `deleteBook()` 已在仓库层实现，但两端 UI 均未提供删除入口。
- 空态和错误提示为硬编码中文，尚未国际化。
- 超大 TXT 导入时仍要先解码全文再切章；目录条目一次读出，正文按章读取。
- 无 CI 配置、无 README；仓库规范文档为 `AGENTS.md`。

## 9. 相关文档

- 仓库开发与提交规范：`AGENTS.md`（本文件不重复其内容，只描述"是什么/怎么跑"）
- 阅读 3.0 书源用法、支持语法与迁移说明：[BOOK_SOURCES.md](BOOK_SOURCES.md)
- 可修改的规则结构示例：[HTML 网页](examples/legado-html-source.json)、[JSON 接口](examples/legado-json-source.json)
