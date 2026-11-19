# 阅读 3.0 网页书源

导入阅读 3.0 书源 JSON 后，应用直接请求书源指定的地址，按规则从 HTML 或 JSON 响应中提取书籍列表、目录和正文。HTML 的 DOM 和 CSS 由 Ksoup 解析。Ksoup 是 Jsoup 的 Kotlin Multiplatform 移植，支持本项目使用的 Kotlin 2.0、Android 和 iOS。

## 使用

1. 在书架点“发现”，再点右上角“导入书源”。填写网址、粘贴 JSON 或选择本地文件。也可以点“填入推荐地址”，再点“导入”下载[推荐书源集合](https://raw.githubusercontent.com/liufuyou/read/main/sources/yck-novel.json)。应用启动时只读取已有书源。成功后会回到书源列表，失败时可留在弹窗里修改或重试。
2. 在发现页点书源名称，展开或收起下方的分类标签。点标签加载小说。查看小说列表时，可用“切换书源或分类”在同一页打开另一个来源或分类。
3. 列表展示书源提供的书籍标签。点“加入书架并阅读”后，应用读取目录和正文，将列表与详情中的标签合并保存到书架。
4. 打开在线章节后，应用会在后台预加载接下来的三章。已获取的正文保存在本地，翻页时优先使用缓存。从阅读页返回发现页可以继续浏览刚才的分类和列表。
5. “管理 → 删除废弃书源”列出已停用或名称、分组里标记为废弃和失效的书源。勾选并确认后，删除所选规则，已缓存的正文仍可阅读。

[HTML 书源示例](examples/legado-html-source.json)和 [JSON 接口书源示例](examples/legado-json-source.json)均使用保留域名 `example.org` 演示字段结构，使用时需替换为目标网站的网址和规则。

## 支持的网页规则

| 能力 | 用法 |
| --- | --- |
| 默认标签规则 | `class.book@tag.a@text`、`id.content@html`、`children`、`text.关键词`；`@@` 强制使用默认 HTML 规则 |
| CSS | `@css:.book-list > article`、`a.title@href`、`img[data-src]@data-src` |
| JSONPath | `$.data.books[*]` 取列表，`$..list[*]` 查找嵌套列表，`@json:$.title` 读取字段；支持数组索引、切片和多个键或索引 |
| JSON 字段拼接 | `/book/{$.id}.html` 生成详情地址、`/chapter/{{$.id}}` 生成章节地址；直接写 `$.url` 可取完整链接 |
| 节点属性 | `href`、`src`、`title`、`data-*` 等；相对链接以当前页面地址解析 |
| 文本 / HTML | `text` 合并后代文本，`ownText` / `textNodes` 提取当前节点文本；`html` 返回移除脚本/样式后的外层 HTML，`all` 返回原外层 HTML；正文按 DOM 保留 br 和段落 |
| 索引 | `.0`、`.-1`、`.0:2`（第 0、2 项）、`[0:2]`（包含末端）、`[-1:0]`、`!0:2` / `[!0]` 排除 |
| 组合 | `&&` 合并、`||` 首个非空结果、`%%` 交错列表 |
| 正则净化 | `规则##正则##替换`；末尾 `###` 提取首个匹配再替换；捕获组可用 `$1`；无前置选择器时可直接对原网页或节点 HTML 提取、净化 |
| 发现分类 | `标题::URL`，多分类用换行 / `&&` 分隔；也支持 `[{"title":"分类","url":"/list"}]` |
| 发现列表 | 有 `ruleExplore.bookList` 时使用发现规则，否则复用整组 `ruleSearch` |
| 搜索直达详情 | 匹配 `bookUrlPattern` 后用 `ruleBookInfo` 提取单本书；未配置匹配规则时，可从空列表响应中识别带详情信息的网页 |
| 书籍标签 | 从列表和详情规则的 `kind` 提取，按节点及标点拆分并去重 |
| 请求 | HTTP(S)、静态 header、GET / POST URL 参数、`{{key}}` / `{{page}}` 模板 |
| 网页和关键词编码 | UTF-8、GBK、GB2312、GB18030；在搜索地址后的请求参数中用 `"charset":"gbk"` 等指定关键词和表单编码 |
| 翻页 | `nextTocUrl`、`nextContentUrl`，去重和循环保护 |

正文会合并本章的多页内容。目录已知下一章地址时，正文翻页遇到该地址就停止；分页重定向落在下一章时，也会舍弃该页正文。

例如 `/search?q={{key}},{"charset":"gbk"}` 会以 GBK 编码关键词；POST 表单的 `{{key}}` 同样处理。少数旧书源用 `{{java.encodeURI(key,'gb2312')}}` 显式编码关键词，应用识别这个固定写法。返回网页的编码由 UTF-8 字节标记、HTTP 响应头或 HTML 的 `meta` 声明决定，与请求的 `charset` 分开处理。同站续页缺少声明时，先尝试前页用过的编码；其余页面优先尝试 UTF-8，符合旧编码特征的网页再尝试 GB18030。

列表规则返回的每个节点会作为后续字段规则的上下文。例如，`chapterList` 为 `id.chapters@tag.a` 时，`chapterName` 可直接写 `text`，`chapterUrl` 可直接写 `href`。属性结果忽略空值并去重，文本结果保留重复项；多项文本以换行合并。所有索引从 0 开始。

`@css:` 后的节点选择使用完整 CSS，字段提取放在末尾 `@text` 或 `@属性`，如 `@css:.book > a@href`；默认模式才使用 `@` 逐层连接标签规则。正文提取保留解码后的实体文本，例如 `&lt;标签&gt;` 仍显示为文字，不会被再次当作标签删除。

同一个书源可以从 JSON 搜索或发现接口取列表，再用 HTML 规则读详情、目录和正文。字段规则以当前项目为起点，例如书籍列表写 `$.data.books[*]`，书名直接写 `$.title`。正文可从字符串或段落数组读取。请求头可填写 JSON 对象，少数旧书源将固定的 User-Agent 包在脚本中时，应用能从特定写法中直接提取这个固定值。

## 在应用里编写书源

在发现页选择“新建书源”，已有书源可从管理菜单进入“编辑当前书源”。编辑器按基本、搜索、发现、详情、目录、正文分组，每个输入框都有对应的示例。搜索与发现页使用相同结构时，只需写一组搜索列表规则。

切换到“试运行”可以先检查必填规则，输入关键词测试搜索，或测试第一个发现分类。勾选“同时试读首章”会用同一份草稿抓取第一本书的详情、目录和首章，显示最多 400 个正文字符。新建书源后可在发现首页找到它；编辑已有书源后可继续浏览它的分类。书源网址也是书架的关联标识，修改网址会另存一份，原书源和阅读进度可继续使用。

“完整 JSON”可直接修改表单以外的字段。表单只改动实际编辑的字段，复杂书源的其他设置会保留。各分组与用户提供的[阅读 3.0 书源教程](https://mgz0227.github.io/The-tutorial-of-Legado/Rule/source.html)对应。

## 兼容范围

目前支持上表中的 HTML 和 JSON 规则。JSONPath 条件筛选、JavaScript、XPath、正则列表模式、WebView 渲染、登录脚本、验证码流程和漫画/音频书源仍有兼容限制。遇到这些规则、不支持的字符集或与声明不符的字节时，会显示错误提示。

导入保留完整 JSON 对象，包括未知字段、嵌套结构和显式 null。旧版本已丢弃的字段可通过重新导入同一个书源恢复。书源依赖尚未支持的规则时，需要修改书源或后续扩展解析器。书源禁用状态保留；移除书源不会删除已入架书籍或已缓存正文，尚未缓存的章节需要重新导入原书源才能获取。

## 存储与迁移

- `book_source` 持久化书源定义，以 `bookSourceUrl` 为键更新。
- `book` 新增 `source_url`、`book_url`、`toc_url`；`chapter` 新增 `url`。
- `2.sqm` 将数据库从版本 2 升到 3，在 `book.tags_json` 中保存标签。旧书的标签默认为空列表。
- `3.sqm` 将数据库升到版本 4。书架可显示已读章节以及上次成功刷新时网站目录的最新章节。已有书籍可先用本地目录展示。
- `4.sqm` 将数据库升到版本 5。换源后只在书架显示当前来源，保留旧来源的缓存和记录。
- `1.sqm` 将现有数据库从版本 1 升到 2，只新增字段和表，不清空本地 TXT 和阅读进度。
- 在线书和章节用书源 URL、书籍 URL、章节 URL 生成稳定 ID；目录顺序变化不会串章，也不会覆盖已缓存正文。新目录缺失的已缓存章节和阅读进度对应章节会保留在目录末尾。
- 旧固定接口下载的书籍继续保留缓存，但没有网站地址，需从新书源重新添加才能更新。
- Android / iOS 允许 HTTP 网页以兼容用户自行导入的 HTTP 书源；优先使用 HTTPS 网站。

## 规则核对依据

原 `gedoor/legado` 仓库目前不再提供原有代码；实现核对了保留原解析代码的分支，未直接复制其解析实现：

- [阅读规则帮助](https://github.com/ahov520/legado/blob/main/app/src/main/assets/web/help/md/ruleHelp.md)
- [AnalyzeByJSoup：默认标签与 CSS 规则](https://github.com/ahov520/legado/blob/main/app/src/main/java/io/legado/app/model/analyzeRule/AnalyzeByJSoup.kt)
- [BookList：发现规则复用与搜索直达详情](https://github.com/ahov520/legado/blob/main/app/src/main/java/io/legado/app/model/webBook/BookList.kt)
- [AnalyzeRule：规则组合与正则处理](https://github.com/ahov520/legado/blob/main/app/src/main/java/io/legado/app/model/analyzeRule/AnalyzeRule.kt)
- [RuleAnalyzer：组合分隔与选择器边界](https://github.com/ahov520/legado/blob/main/app/src/main/java/io/legado/app/model/analyzeRule/RuleAnalyzer.kt)
- [Ksoup 官方仓库](https://github.com/fleeksoft/ksoup)

## 验证

```sh
./gradlew :androidApp:assembleDebug
./gradlew :shared:allTests
./gradlew :shared:podInstall
```

共享测试用内置 HTML 和 JSON 模拟服务端响应，覆盖列表标签、索引、属性、段落、搜索请求、目录和正文分页、数据库迁移、缓存、进度和加载失败。集合导入比对与真实网站抽查见[书源测试结果](BOOK_SOURCE_TEST_RESULTS.md)。
