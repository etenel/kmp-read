import SwiftUI
import shared
import UniformTypeIdentifiers
import WebKit

// MARK: - 应用状态模型
//
// 包装 KMP 的 IosBookStore，把 Kotlin 回调转成 SwiftUI 可观察的状态。
final class AppModel: ObservableObject {
    let store = IosBookStore()

    // 书架状态
    @Published var books: [Book] = []
    @Published var isLoading = true
    @Published var errorMessage: String?

    // 阅读状态
    @Published var selectedBook: Book?
    @Published private var reading: ReaderUiState?
    @Published var sourceState: SourceBrowserUiState?
    @Published var showDiscovery = false

    var chapters: [Chapter] { reading?.chapters ?? [] }
    var chapter: Chapter? { reading?.chapter }
    var currentIndex: Int { Int(reading?.chapterIndex ?? 0) }
    var chapterLoading: Bool { reading?.isLoading ?? true }
    var readerError: String? { reading?.errorMessage }

    // 导入相关
    @Published var showFileImporter = false
    @Published var showTxtScan = false
    @Published var txtScanFolder: URL?
    @Published var txtImportNotice: String?

    init() {
        store.onBooksChanged = { [weak self] kotlinBooks in
            DispatchQueue.main.async {
                self?.books = kotlinBooks
            }
        }
        store.onBooksError = { [weak self] msg in
            DispatchQueue.main.async {
                self?.errorMessage = msg
            }
        }
        store.onLoadingChanged = { [weak self] loading in
            DispatchQueue.main.async {
                self?.isLoading = loading.boolValue
            }
        }
        store.onReaderStateChanged = { [weak self] state in
            // The Kotlin reader session sends states from the main dispatcher.
            guard let self, state.book?.id == self.selectedBook?.id else { return }
            self.reading = state
        }
        store.onSourceStateChanged = { [weak self] state in
            DispatchQueue.main.async { self?.sourceState = state }
        }
        store.onBookAdded = { [weak self] book in
            DispatchQueue.main.async {
                if self?.showDiscovery == true { self?.openBook(book) }
            }
        }
        store.start()
    }

    deinit { store.close() }

    // MARK: - 动作

    func refresh() {
        errorMessage = nil
        store.refreshBooks(onFinished: nil)
    }

    @MainActor func refreshAndWait() async {
        errorMessage = nil
        await withCheckedContinuation { (finished: CheckedContinuation<Void, Never>) in
            store.refreshBooks(onFinished: { finished.resume() })
        }
    }

    func openBook(_ book: Book) {
        store.closeSourceSwitch()
        selectedBook = book
        reading = store.openReader(book: book)
    }

    func closeBook() {
        store.closeReader()
        selectedBook = nil
        reading = nil
    }

    func jumpTo(index: Int) {
        if let state = store.jumpReaderChapter(index: Int32(index)) { reading = state }
    }

    func prepareAdjacent(_ direction: Int, completion: @escaping (Chapter?, Int, String?) -> Void) {
        guard let from = chapter else { return }
        let index = currentIndex + direction
        store.prepareReaderAdjacent(fromId: from.id, direction: Int32(direction)) { chapter, error in
            completion(chapter, index, error)
        }
    }

    func showPreparedChapter(_ id: String) {
        guard let from = chapter,
              let state = store.showReaderPreparedChapter(fromId: from.id, toId: id) else { return }
        reading = state
    }

    func retryChapter() {
        if let state = store.retryReaderChapter() { reading = state }
    }

}

// MARK: - 书架

struct ContentView: View {
    @StateObject private var model = AppModel()
    @AppStorage("libraryAppearance") private var appearance = "system"
    @AppStorage("libraryAccent") private var accent = 0x28748D
    @Environment(\.colorScheme) private var systemScheme

    var body: some View {
        let scheme: ColorScheme? = appearance == "dark" ? .dark : (appearance == "light" ? .light : nil)
        let color = shelfTint(accent, dark: (scheme ?? systemScheme) == .dark)
        BookshelfView(model: model)
            .fullScreenCover(isPresented: Binding(
                get: { model.selectedBook != nil },
                set: { if !$0 && model.selectedBook != nil { model.closeBook() } }
            )) {
                if let book = model.selectedBook { ReaderView(model: model, book: book).id(book.id).tint(color) }
            }
            .tint(color)
            .accentColor(color)
            .preferredColorScheme(scheme)
    }
}

private func rawShelfColor(_ rgb: Int) -> Color {
    Color(red: Double((rgb >> 16) & 255) / 255, green: Double((rgb >> 8) & 255) / 255, blue: Double(rgb & 255) / 255)
}

private func shelfTint(_ rgb: Int, dark: Bool) -> Color {
    var red = Double((rgb >> 16) & 255) / 255, green = Double((rgb >> 8) & 255) / 255, blue = Double(rgb & 255) / 255
    func linear(_ x: Double) -> Double { x <= 0.04045 ? x / 12.92 : pow((x + 0.055) / 1.055, 2.4) }
    let target = dark ? 1.0 : 0.0
    for _ in 0..<20 {
        let luminance = linear(red) * 0.2126 + linear(green) * 0.7152 + linear(blue) * 0.0722
        if dark ? luminance >= 0.36 : luminance <= 0.17 { break }
        red += (target - red) * 0.14
        green += (target - green) * 0.14
        blue += (target - blue) * 0.14
    }
    return Color(red: red, green: green, blue: blue)
}

struct BookshelfView: View {
    @ObservedObject var model: AppModel
    @AppStorage("libraryGrid") private var grid = true
    @State private var showTheme = false

    var body: some View {
        NavigationStack {
            VStack(alignment: .leading, spacing: 0) {
                HStack {
                    Text("全部书籍 · \(model.books.count)").font(.subheadline.weight(.medium)).foregroundStyle(.secondary)
                    Spacer()
                    Button { grid.toggle() } label: {
                        Label(grid ? "列表视图" : "网格视图", systemImage: grid ? "list.bullet" : "square.grid.2x2")
                            .font(.subheadline)
                    }
                }
                .padding(.horizontal, 20).padding(.vertical, 10)
                Divider()
                if let error = model.errorMessage {
                    HStack {
                        Text(error).font(.footnote).foregroundStyle(.secondary)
                        Spacer()
                        Button("重试") { model.refresh() }
                    }.padding(.horizontal)
                }
                GeometryReader { viewport in
                    ScrollView {
                        if model.books.isEmpty {
                            VStack(spacing: 14) {
                                if model.isLoading { ProgressView("正在读取书架…") }
                                else {
                                    Text("还没有藏书").font(.title2.weight(.semibold))
                                    Button("去发现找书") { model.showDiscovery = true }.buttonStyle(.borderedProminent)
                                    Button("导入本地书籍") { model.showFileImporter = true }
                                    Button("扫描文件夹") { model.showTxtScan = true }
                                }
                            }.frame(maxWidth: .infinity, minHeight: viewport.size.height)
                        } else {
                        LazyVGrid(columns: grid ? [GridItem(.adaptive(minimum: 94, maximum: 164), spacing: 16)] : [GridItem(.flexible())],
                                  alignment: .leading, spacing: grid ? 22 : 14) {
                            ForEach(model.books, id: \.id) { book in
                                Button { model.openBook(book) } label: {
                                    if grid {
                                        VStack(alignment: .leading, spacing: 6) {
                                            ShelfCover(book: book).aspectRatio(0.72, contentMode: .fit)
                                            shelfTitle(book)
                                            shelfByline(book)
                                            shelfActivity(book, compact: true)
                                        }.frame(maxWidth: .infinity, alignment: .leading).contentShape(Rectangle())
                                    } else {
                                        HStack(spacing: 15) {
                                            ShelfCover(book: book).frame(width: 62, height: 86)
                                            VStack(alignment: .leading, spacing: 4) {
                                                shelfTitle(book)
                                                shelfByline(book)
                                                shelfActivity(book, compact: false)
                                                if !book.description.isEmpty {
                                                    Text(book.description).font(.footnote).foregroundStyle(.secondary).lineLimit(2)
                                                }
                                            }
                                            Spacer()
                                        }.contentShape(Rectangle())
                                    }
                                }.buttonStyle(.plain)
                            }
                        }.padding(20)
                        }
                    }
                    .refreshable { await model.refreshAndWait() }
                }
            }
            .navigationTitle("书架")
            .toolbar {
                ToolbarItem(placement: .navigationBarTrailing) { Button("发现") { model.showDiscovery = true } }
                ToolbarItem(placement: .navigationBarTrailing) {
                    Menu {
                        Button("添加本地书") { model.showFileImporter = true }
                        Button("扫描文件夹") { model.showTxtScan = true }
                        Button("主题与外观") { showTheme = true }
                        Button("刷新目录") { model.refresh() }.disabled(model.isLoading)
                    } label: { Label("管理", systemImage: "ellipsis.circle") }
                }
            }
            .navigationDestination(isPresented: $model.showDiscovery) { DiscoveryView(model: model) }
            .navigationDestination(isPresented: $model.showTxtScan) { TxtScanView(model: model) }
            .sheet(isPresented: $showTheme) { LibraryAppearanceView() }
            .fileImporter(isPresented: $model.showFileImporter, allowedContentTypes: model.showTxtScan ? [.folder] : [.plainText]) { result in
                switch result {
                case .success(let url):
                    if model.showTxtScan { model.txtScanFolder = url }
                    else { model.importTxt(url: url) }
                case .failure(let error): model.reportTxtPicker(error)
                }
            }
            .txtImportNotice(model)
        }
    }

    private func shelfTitle(_ book: Book) -> some View {
        Text(book.title).font(.subheadline.weight(.semibold)).lineLimit(2)
    }

    private func shelfActivity(_ book: Book, compact: Bool) -> some View {
        let chapter = compact ? nil : book.readingChapterTitle
        return VStack(alignment: .leading, spacing: 3) {
            Text(chapter.map { "\(book.readingProgress) · \($0)" } ?? book.readingProgress)
                .font(.caption.weight(.medium)).foregroundStyle(.tint).lineLimit(1)
            Text("最新 · \(book.latestChapterTitle ?? "暂无章节")")
                .font(.caption).foregroundStyle(.secondary).lineLimit(compact ? 2 : 1)
        }
    }

    @ViewBuilder private func shelfByline(_ book: Book) -> some View {
        if !book.author.isEmpty || book.source == .local {
            Text(book.author.isEmpty ? "本地 TXT" : book.author).font(.caption).foregroundStyle(.secondary).lineLimit(1)
        }
        if !book.tags.isEmpty {
            Text(book.tags.joined(separator: " · ")).font(.caption2).foregroundStyle(.tint).lineLimit(2)
        }
    }
}

private struct ShelfCover: View {
    let book: Book
    private let cloth = [0x425D69, 0x6B4F50, 0x697455, 0x5A596F, 0x876C48]

    var body: some View {
        GeometryReader { proxy in
            let index = book.title.utf8.reduce(0) { ($0 + Int($1)) % cloth.count }
            ZStack(alignment: .leading) {
                rawShelfColor(cloth[index])
                Text(book.title).font(.system(.headline, design: .serif)).foregroundStyle(.white)
                    .padding(9).lineLimit(3)
                if let cover = book.coverUrl, let url = URL(string: cover) {
                    AsyncImage(url: url) { image in image.resizable().scaledToFill() } placeholder: { Color.clear }
                        .frame(width: proxy.size.width, height: proxy.size.height).clipped()
                }
                Color.black.opacity(0.15).frame(width: 4)
            }
        }.clipShape(RoundedRectangle(cornerRadius: 5)).accessibilityHidden(true)
    }
}

private struct LibraryAppearanceView: View {
    @AppStorage("libraryAppearance") private var appearance = "system"
    @AppStorage("libraryAccent") private var accent = 0x28748D
    @Environment(\.dismiss) private var dismiss
    @Environment(\.colorScheme) private var scheme
    private let presets = [("海青", 0x28748D), ("松绿", 0x427864), ("陶红", 0xAD5541), ("藤紫", 0x78618E)]

    var body: some View {
        NavigationStack {
            Form {
                Picker("外观", selection: $appearance) {
                    Text("跟随系统").tag("system")
                    Text("浅色").tag("light")
                    Text("深色").tag("dark")
                }.pickerStyle(.inline)
                Section("主题色") {
                    HStack {
                        ForEach(presets, id: \.1) { name, value in
                            Button { accent = value } label: {
                                Circle().fill(rawShelfColor(value)).frame(width: 39, height: 39)
                                    .overlay(Circle().strokeBorder(accent == value ? Color.primary : .clear, lineWidth: 3))
                            }.buttonStyle(.plain).accessibilityLabel(name)
                            Spacer()
                        }
                    }
                    ColorPicker("自定义颜色", selection: Binding(get: { rawShelfColor(accent) }, set: { color in
                        var r: CGFloat = 0, g: CGFloat = 0, b: CGFloat = 0, a: CGFloat = 0
                        if UIColor(color).getRed(&r, green: &g, blue: &b, alpha: &a) {
                            accent = Int((r * 255).rounded()) << 16 | Int((g * 255).rounded()) << 8 | Int((b * 255).rounded())
                        }
                    }), supportsOpacity: false)
                }
            }
            .navigationTitle("主题与外观").navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .confirmationAction) { Button("完成") { dismiss() } } }
        }
        .preferredColorScheme(appearance == "system" ? nil : (appearance == "dark" ? .dark : .light))
        .tint(shelfTint(accent, dark: appearance == "dark" || (appearance == "system" && scheme == .dark)))
    }
}

// MARK: - 阅读视图

struct ReaderView: View {
    @ObservedObject var model: AppModel
    let book: Book
    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.sizeCategory) private var sizeCategory
    @AppStorage("readerLayoutSettings") private var settings = ""
    @State private var showCatalog = false
    @State private var settingsOpen = false
    @State private var browser: WKWebView?
    @State private var controlsVisible = false
    @State private var showSourceSwitch = false
    @State private var targetChapter: String?
    @State private var targetAnchor = 0

    private var chapter: Chapter? { model.chapter }

    private var effectiveSettings: String {
        if !settings.isEmpty { return settings }
        let defaults = UserDefaults.standard
        var previous: [String: Any] = [:]
        if defaults.object(forKey: "readerFontSize") != nil { previous["size"] = defaults.double(forKey: "readerFontSize") }
        if defaults.bool(forKey: "readerDarkMode") { previous["appearance"] = "dark" }
        let json = (try? JSONSerialization.data(withJSONObject: previous)) ?? Data()
        return String(decoding: json, as: UTF8.self)
    }

    private var values: [String: Any] {
        ((try? JSONSerialization.jsonObject(with: Data(effectiveSettings.utf8))) as? [String: Any]) ?? [:]
    }

    private var dark: Bool {
        switch values["appearance"] as? String {
        case "dark": return true
        case "light": return false
        default: return colorScheme == .dark
        }
    }

    private func color(_ key: String, fallback: UInt64) -> Color {
        let palette = values[dark ? "dark" : "light"] as? [String: Any]
        let string = (palette?[key] as? String) ?? ""
        let hex = UInt64(string.dropFirst(), radix: 16) ?? fallback
        return Color(red:Double((hex >> 16) & 255)/255, green:Double((hex >> 8) & 255)/255, blue:Double(hex & 255)/255)
    }

    private var positionKey: String { "readerPosition." + book.id }
    private func offset(for id: String) -> Int {
        if targetChapter == id { return targetAnchor }
        guard let position = UserDefaults.standard.dictionary(forKey:positionKey),
              position["chapter"] as? String == id else { return 0 }
        return position["anchor"] as? Int ?? 0
    }

    private func jump(_ index: Int, at anchor: Int) {
        guard model.chapters.indices.contains(index), model.currentIndex != index else { return }
        targetChapter = model.chapters[index].id
        targetAnchor = anchor
        settingsOpen = false
        model.jumpTo(index:index)
        if model.chapterLoading { browser = nil }
    }

    private func event(_ message: [String: Any]) {
        guard let current = chapter, !model.chapterLoading, model.readerError == nil,
              current.id == message["chapter"] as? String else { return }
        switch message["type"] as? String {
        case "position":
            let offset = max(0, message["anchor"] as? Int ?? 0)
            UserDefaults.standard.set(["chapter":current.id, "anchor":offset], forKey:positionKey)
            if targetChapter == current.id { targetAnchor = offset }
        case "save":
            if let values = message["settings"], let data = try? JSONSerialization.data(withJSONObject:values) {
                settings = String(decoding:data, as:UTF8.self)
            }
        case "settings": settingsOpen = message["open"] as? Bool ?? false
        case "controls": controlsVisible = message["visible"] as? Bool ?? false
        case "chapter": jump(model.currentIndex + (message["direction"] as? Int ?? 0), at: (message["fromEnd"] as? Bool) == true ? -1 : 0)
        case "prepare":
            guard let request = message["request"] as? Int, let direction = message["direction"] as? Int,
                  let page = browser else { return }
            model.prepareAdjacent(direction) { [weak page] loaded, index, error in
                guard let page, page === browser else { return }
                var reply: [String: Any] = ["request": request]
                if let loaded {
                    let total = model.chapters.count
                    reply["document"] = ["id":loaded.id, "title":loaded.title, "text":loaded.content,
                                         "index":index, "total":total, "previous":index > 0, "next":index + 1 < total]
                } else { reply["error"] = error ?? "正文加载失败" }
                page.callAsyncJavaScript("window.reader.setAdjacent(reply)", arguments:["reply":reply], in:nil, in:.page,
                                         completionHandler:nil)
            }
        case "visible":
            if let id = message["to"] as? String { model.showPreparedChapter(id) }
        default: break
        }
    }

    var body: some View {
        let paper = color("background", fallback: dark ? 0x202322 : 0xfaf6ec)
        let ink = color("ink", fallback: dark ? 0xd9d7cf : 0x242422)
        ZStack(alignment: .top) {
            if model.chapterLoading {
                ProgressView("加载正文…").frame(maxWidth:.infinity,maxHeight:.infinity)
            } else if let error = model.readerError {
                VStack(spacing:16) { Text(error); Button("重试") { model.retryChapter() } }
                    .frame(maxWidth:.infinity,maxHeight:.infinity)
            } else if let chapter = chapter {
                ReaderPage(chapterID:chapter.id, title:chapter.title, text:chapter.content,
                           index:model.currentIndex, total:model.chapters.count, anchor:offset(for:chapter.id),
                           dark:colorScheme == .dark, fontScale:UIFontMetrics.default.scaledValue(for:17,
                               compatibleWith: UITraitCollection(preferredContentSizeCategory: UIContentSizeCategory(sizeCategory))) / 17,
                           settings:effectiveSettings, controlsVisible:controlsVisible, onEvent:event, onReady:{ browser = $0 })
            } else {
                ProgressView().frame(maxWidth:.infinity,maxHeight:.infinity)
            }
            if !settingsOpen && (controlsVisible || model.readerError != nil || (!model.chapterLoading && chapter == nil)) {
                HStack(spacing: 14) {
                    Button { model.closeBook() } label: { Image(systemName:"chevron.left").frame(minWidth:32,minHeight:44) }
                        .accessibilityLabel("返回")
                    Text(book.title).font(.headline).lineLimit(1).frame(maxWidth:.infinity,alignment:.leading)
                    Button { showCatalog = true } label: { Image(systemName:"list.bullet").frame(minWidth:36,minHeight:44) }
                        .accessibilityLabel("目录").disabled(model.chapters.isEmpty)
                    if book.source == .online {
                        Button { showSourceSwitch = true } label: {
                            Text("换源").font(.subheadline).frame(minWidth: 42, minHeight: 44)
                        }.disabled(model.chapterLoading)
                    }
                    Button { browser?.evaluateJavaScript("window.reader.openSettings()") } label: {
                        Image(systemName:"textformat.size").frame(minWidth:36,minHeight:44)
                    }.accessibilityLabel("排版").disabled(browser == nil || model.chapterLoading)
                }
                .padding(.horizontal, 12)
                .foregroundColor(dark ? rawShelfColor(0xe3e8e6) : rawShelfColor(0x24332f))
                .background(dark ? rawShelfColor(0x202725) : rawShelfColor(0xf8faf8))
            }
        }
        .foregroundColor(ink)
        .background(paper.ignoresSafeArea())
        .sheet(isPresented:$showCatalog) {
            ReaderCatalogSheet(model:model, onSelect: { jump($0, at:0) }).presentationDetents([.medium,.large])
        }
        .sheet(isPresented: $showSourceSwitch, onDismiss: { model.store.closeSourceSwitch() }) {
            ReaderSourceSwitchView(model: model, book: book) { switched in
                showSourceSwitch = false
                model.openBook(switched)
            }.presentationDetents([.medium, .large])
        }
    }
}

// MARK: - 目录

struct ReaderCatalogSheet: View {
    @ObservedObject var model: AppModel
    let onSelect: (Int) -> Void
    @Environment(\.dismiss) private var dismiss
    @State private var visibleIndex = 0

    var body: some View {
        NavigationStack {
            ScrollViewReader { scroll in
                HStack(spacing: 0) {
                    ScrollView {
                        LazyVStack(spacing: 0) {
                            ForEach(model.chapters.indices, id: \.self) { index in
                                Button {
                                    onSelect(index)
                                    dismiss()
                                } label: {
                                    HStack {
                                        Text(model.chapters[index].title)
                                            .foregroundColor(index == model.currentIndex ? .accentColor : .primary)
                                            .fontWeight(index == model.currentIndex ? .bold : .regular)
                                        Spacer()
                                        if index == model.currentIndex { Image(systemName: "checkmark").foregroundStyle(.tint) }
                                    }.frame(minHeight: 44).padding(.leading, 18).contentShape(Rectangle())
                                }.buttonStyle(.plain)
                                .id(index)
                                .background(GeometryReader { row in
                                    Color.clear.preference(key: CatalogRows.self, value: [index: row.frame(in: .named("catalog")).minY])
                                })
                            }
                        }
                    }.coordinateSpace(name: "catalog").scrollIndicators(.hidden)
                        .onPreferenceChange(CatalogRows.self) { offsets in
                            if let visible = offsets.filter({ $0.value >= -1 }).min(by: { $0.value < $1.value })?.key {
                                visibleIndex = visible
                            }
                        }
                    if model.chapters.count > 1 {
                        let last = model.chapters.count - 1
                        let index = min(visibleIndex, last)
                        CatalogScrollbar(index: index, last: last) { target in
                            visibleIndex = target
                            scroll.scrollTo(target, anchor: .top)
                        }
                    }
                }.onAppear {
                    visibleIndex = model.currentIndex
                    scroll.scrollTo(model.currentIndex, anchor: .top)
                }
            }
            .navigationTitle("目录")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .cancellationAction) { Button("关闭") { dismiss() } } }
        }
    }
}

private struct CatalogRows: PreferenceKey {
    static var defaultValue: [Int: CGFloat] { [:] }
    static func reduce(value: inout [Int: CGFloat], nextValue: () -> [Int: CGFloat]) {
        value.merge(nextValue(), uniquingKeysWith: { _, new in new })
    }
}

private struct CatalogScrollbar: View {
    let index: Int
    let last: Int
    let seek: (Int) -> Void

    var body: some View {
        GeometryReader { track in
            let inset: CGFloat = 16
            let span = max(1, track.size.height - inset * 2)
            ZStack(alignment: .top) {
                Capsule().fill(.secondary.opacity(0.32)).frame(width: 3, height: span).offset(y: inset)
                Capsule().fill(Color.accentColor).frame(width: 6, height: 20)
                    .offset(y: inset + span * CGFloat(index) / CGFloat(last) - 10)
            }.frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .top)
                .contentShape(Rectangle())
                .gesture(DragGesture(minimumDistance: 0).onChanged { drag in
                    let ratio = min(1, max(0, (drag.location.y - inset) / span))
                    seek(Int((ratio * CGFloat(last)).rounded()))
                })
        }.frame(width: 36)
            .accessibilityElement(children: .ignore)
            .accessibilityLabel("目录滚动条")
            .accessibilityValue("第 \(index + 1) 章，共 \(last + 1) 章")
            .accessibilityAdjustableAction { direction in
                switch direction {
                case .increment: seek(min(last, index + 1))
                case .decrement: seek(max(0, index - 1))
                @unknown default: break
                }
            }
    }
}

private struct ReaderSourceSwitchView: View {
    @ObservedObject var model: AppModel
    let book: Book
    let onSwitch: (Book) -> Void
    @Environment(\.dismiss) private var dismiss
    @State private var state: SourceSwitchState?

    var body: some View {
        NavigationStack {
            List {
                if let state {
                    if !state.currentSourceName.isEmpty { Text("当前书源：\(state.currentSourceName)") }
                    if state.isSearching || state.switching {
                        ProgressView(state.switching ? "正在加载所选书源" : "正在查找同一本书（\(state.checked)/\(state.total)）")
                    }
                    if let error = state.error { Text(error).foregroundStyle(.red) }
                    else if state.matches.isEmpty && !state.isSearching { Text("没有找到可切换的书源").foregroundStyle(.secondary) }
                    ForEach(state.matches, id: \.book.sourceUrl) { match in
                        HStack {
                            VStack(alignment: .leading, spacing: 4) {
                                Text(match.sourceName).font(.headline)
                                Text([match.book.name, match.book.author].filter { !$0.isEmpty }.joined(separator: " · "))
                                    .font(.footnote).foregroundStyle(.secondary)
                            }
                            Spacer()
                            Button("切换") { model.store.switchToSource(match: match, chapter: model.chapter, onSwitched: onSwitch) }
                                .buttonStyle(.bordered).disabled(state.switching)
                        }
                    }
                    if !state.isSearching && !state.switching {
                        Button("重新查找") { model.store.retrySourceMatches() }
                    }
                } else { ProgressView() }
            }
            .navigationTitle("更换书源")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .cancellationAction) { Button("关闭") { dismiss() }.disabled(state?.switching == true) } }
        }
        .onAppear { model.store.findSourceMatches(book: book, onChange: { state = $0 }) }
        .interactiveDismissDisabled(state?.switching == true)
    }
}

struct ContentView_Previews: PreviewProvider {
    static var previews: some View {
        ContentView()
    }
}


private struct DiscoveryView: View {
    @ObservedObject var model: AppModel
    @State private var expandedSource: String?
    @State private var showPicker = false
    @State private var showImport = false
    @State private var showCleanup = false
    @State private var removeUrl: String?
    @State private var editor: SourceEditorSession?

    var body: some View {
        GeometryReader { viewport in
            if let state = model.sourceState {
                let source = state.sources.first { $0.bookSourceUrl == state.selectedSourceUrl }
                let editingSource = state.sources.first { $0.bookSourceUrl == expandedSource } ?? source
                VStack(spacing: 0) {
                    if state.isLoading { ProgressView().frame(maxWidth: .infinity).padding(8) }
                    if state.selectedCategory == nil || showPicker {
                        sourceList(state)
                            .frame(maxHeight: state.selectedCategory == nil ? .infinity : viewport.size.height * 0.44)
                    }
                    if let category = state.selectedCategory {
                        Divider()
                        HStack(spacing: 12) {
                            Text([source?.bookSourceName, category.title].compactMap { $0 }.joined(separator: " · "))
                                .font(.subheadline.weight(.semibold)).lineLimit(2)
                            Spacer()
                            Button(showPicker ? "收起书源" : "切换书源或分类") {
                                showPicker.toggle()
                                if showPicker && expandedSource == nil { expandedSource = state.selectedSourceUrl }
                            }.font(.subheadline)
                        }.padding()
                        results(state).id(category.url + (state.selectedSourceUrl ?? ""))
                    }
                }
                .toolbar {
                    ToolbarItem(placement: .navigationBarTrailing) {
                        Button("导入书源") { showImport = true }.disabled(state.isLoading)
                    }
                    ToolbarItem(placement: .navigationBarTrailing) {
                        Menu {
                            Button("新建书源") {
                                editor = SourceEditorSession(draft: BookSourceEditor.shared.empty(), originalUrl: nil)
                            }
                            Button("删除废弃书源") { showCleanup = true }
                            if let editingSource {
                                Button("编辑当前书源") {
                                    let url = editingSource.bookSourceUrl
                                    model.store.loadSourceDraft(url: url) { draft in
                                        editor = SourceEditorSession(draft: draft, originalUrl: url)
                                    }
                                }
                                Button("移除当前书源", role: .destructive) { removeUrl = editingSource.bookSourceUrl }
                            }
                        } label: { Label("书源管理", systemImage: "ellipsis.circle") }
                        .disabled(state.isLoading)
                    }
                }
            } else {
                ProgressView("正在读取书源…").frame(maxWidth: .infinity, maxHeight: .infinity)
            }
        }
        .navigationTitle("发现")
        .navigationBarTitleDisplayMode(.inline)
        .sheet(item: $editor) { session in SourceEditorView(store: model.store, session: session) }
        .sheet(isPresented: $showImport) {
            SourceImportDialog(store: model.store)
                .presentationDetents([.height(300), .medium]).presentationDragIndicator(.visible)
        }
        .sheet(isPresented: $showCleanup) {
            ObsoleteSourcesView(sources: model.sourceState?.obsoleteSources ?? []) { model.store.deleteSources(urls: $0) }
        }
        .confirmationDialog("移除当前书源？", isPresented: Binding(
            get: { removeUrl != nil }, set: { if !$0 { removeUrl = nil } }
        ), titleVisibility: .visible) {
            Button("移除书源", role: .destructive) {
                if let url = removeUrl { model.store.deleteSources(urls: [url]) }
                removeUrl = nil
            }
        } message: { Text("已缓存的章节仍可阅读。") }
    }

    private func sourceList(_ state: SourceBrowserUiState) -> some View {
        ScrollView {
            LazyVStack(alignment: .leading, spacing: 10) {
                if state.selectedCategory == nil, let message = state.message {
                    Text(message).font(.footnote).foregroundStyle(.secondary)
                }
                if state.sources.isEmpty && !state.isLoading {
                    Text("还没有书源，导入后即可按分类找书。").foregroundStyle(.secondary)
                }
                ForEach(state.sources, id: \.bookSourceUrl) { source in
                    let isOpen = expandedSource == source.bookSourceUrl
                    VStack(alignment: .leading, spacing: 0) {
                        Button {
                            expandedSource = isOpen ? nil : source.bookSourceUrl
                        } label: {
                            HStack {
                                VStack(alignment: .leading, spacing: 3) {
                                    Text(source.bookSourceName).font(.headline)
                                    if !source.enabled { Text("已停用").font(.caption).foregroundStyle(.secondary) }
                                    else if let group = source.bookSourceGroup, !group.isEmpty {
                                        Text(group).font(.caption).foregroundStyle(.secondary)
                                    }
                                }
                                Spacer()
                                Image(systemName: isOpen ? "chevron.up" : "chevron.down")
                                    .foregroundStyle(.tint).font(.caption.weight(.semibold))
                            }.padding(14).contentShape(Rectangle())
                        }.buttonStyle(.plain).accessibilityValue(isOpen ? "已展开" : "已收起")
                        if isOpen {
                            let options = state.categoryOptions(source: source)
                            if let notice = options.notice {
                                Text(notice).font(.footnote).foregroundStyle(.secondary)
                                    .padding([.horizontal, .bottom], 14)
                            }
                            CategoryFlow {
                                ForEach(options.categories, id: \.self) { category in
                                    if category.url.isEmpty { Text(category.title).font(.caption.weight(.semibold)).padding(6) }
                                    else {
                                        let active = state.selectedSourceUrl == source.bookSourceUrl && state.selectedCategory == category
                                        Button {
                                            showPicker = false
                                            model.store.exploreFrom(url: source.bookSourceUrl, category: category)
                                        } label: {
                                            Text(category.title).font(.subheadline).padding(.horizontal, 12)
                                                .frame(minHeight: 44).background(Color.accentColor.opacity(active ? 0.20 : 0.09), in: Capsule())
                                        }.buttonStyle(.plain).foregroundStyle(.tint).disabled(state.isLoading)
                                    }
                                }
                            }.padding([.horizontal, .bottom], 14)
                        }
                    }.background(Color(uiColor: .secondarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: 14))
                }
            }.padding(14)
        }
    }

    private func results(_ state: SourceBrowserUiState) -> some View {
        List {
            if let message = state.message { Text(message).font(.footnote).foregroundStyle(.secondary) }
            ForEach(state.books, id: \.bookUrl) { book in
                Button { model.store.addOnlineBook(book: book) } label: {
                    VStack(alignment: .leading, spacing: 4) {
                        Text(book.name).font(.headline)
                        if !book.author.isEmpty { Text(book.author).font(.caption).foregroundStyle(.secondary) }
                        if !book.tags.isEmpty { Text(book.tags.joined(separator: " · ")).font(.caption2).foregroundStyle(.tint) }
                        if !book.intro.isEmpty { Text(book.intro).font(.footnote).foregroundStyle(.secondary).lineLimit(2) }
                    }.frame(maxWidth: .infinity, alignment: .leading).contentShape(Rectangle())
                }.buttonStyle(.plain).accessibilityHint("加入书架并阅读").disabled(state.isLoading)
            }
            if state.canRetryListing { Button("重试") { model.store.retryListing() }.disabled(state.isLoading) }
            else if state.canLoadMore { Button("加载下一页") { model.store.loadMoreBooks() }.disabled(state.isLoading) }
        }.listStyle(.plain)
    }
}

private struct CategoryFlow: Layout {
    private let gap: CGFloat = 8

    private func rows(_ views: Subviews, width: CGFloat) -> (offsets: [CGPoint], height: CGFloat) {
        var x: CGFloat = 0, y: CGFloat = 0, lineHeight: CGFloat = 0
        let offsets = views.map { view -> CGPoint in
            let size = view.sizeThatFits(ProposedViewSize(width: width, height: nil))
            if x > 0 && x + size.width > width {
                x = 0
                y += lineHeight + gap
                lineHeight = 0
            }
            let origin = CGPoint(x: x, y: y)
            x += size.width + gap
            lineHeight = max(lineHeight, size.height)
            return origin
        }
        return (offsets, y + lineHeight)
    }

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        let width = proposal.width ?? subviews.map { $0.sizeThatFits(.unspecified).width }.max() ?? 0
        return CGSize(width: width, height: rows(subviews, width: width).height)
    }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        let origins = rows(subviews, width: bounds.width).offsets
        for (origin, view) in zip(origins, subviews) {
            view.place(at: CGPoint(x: bounds.minX + origin.x, y: bounds.minY + origin.y), anchor: .topLeading,
                       proposal: ProposedViewSize(width: bounds.width, height: nil))
        }
    }
}

private struct ObsoleteSourcesView: View {
    let sources: [LegadoBookSource]
    let onDelete: ([String]) -> Void
    @Environment(\.dismiss) private var dismiss
    @State private var selection = Set<String>()

    var body: some View {
        NavigationStack {
            List {
                if sources.isEmpty { Text("没有已停用或标记失效的书源。").foregroundStyle(.secondary) }
                else {
                    Section("请选择要删除的书源。已缓存的章节仍可阅读。") {
                        Button(selection.count == sources.count ? "取消全选" : "全选") {
                            selection = selection.count == sources.count ? [] : Set(sources.map(\.bookSourceUrl))
                        }
                        ForEach(sources, id: \.bookSourceUrl) { source in
                            let url = source.bookSourceUrl
                            let checked = selection.contains(url)
                            Button {
                                if checked { selection.remove(url) } else { selection.insert(url) }
                            } label: {
                                HStack {
                                    Image(systemName: checked ? "checkmark.circle.fill" : "circle").foregroundStyle(.tint)
                                    Text(source.bookSourceName).foregroundStyle(.primary)
                                    Spacer()
                                }.contentShape(Rectangle())
                            }.buttonStyle(.plain).accessibilityAddTraits(checked ? .isSelected : [])
                        }
                    }
                    Button("删除所选（\(selection.count)）", role: .destructive) {
                        onDelete(Array(selection))
                        dismiss()
                    }.disabled(selection.isEmpty)
                }
            }
            .navigationTitle("删除废弃书源")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .cancellationAction) { Button("关闭") { dismiss() } } }
        }
    }
}

private struct SourceEditorSession: Identifiable {
    let id = UUID()
    let draft: SourceEditorDraft
    let originalUrl: String?
}

private struct SourceEditorView: View {
    let store: IosBookStore
    let originalUrl: String?
    @Environment(\.dismiss) private var dismiss
    @State private var draft: SourceEditorDraft
    @State private var section = "基本"
    @State private var raw = ""
    @State private var searchKey = ""
    @State private var readFirst = false
    @State private var message = ""
    @State private var busy = false

    init(store: IosBookStore, session: SourceEditorSession) {
        self.store = store
        self.originalUrl = session.originalUrl
        _draft = State(initialValue: session.draft)
    }

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    Menu {
                        ForEach(BookSourceEditor.shared.groups.map(\.title) + ["完整 JSON", "试运行"], id: \.self) { name in
                            Button(name) { selectSection(name) }
                        }
                    } label: {
                        HStack {
                            Text("编辑分组")
                            Spacer()
                            Text(section)
                            Image(systemName: "chevron.up.chevron.down")
                        }
                    }
                    .disabled(busy)
                }
                if busy { ProgressView() }
                if !message.isEmpty { Section { Text(message).textSelection(.enabled) } }
                if let group = BookSourceEditor.shared.groups.first(where: { $0.title == section }) {
                    Section {
                        Text(group.help).font(.footnote).foregroundStyle(.secondary)
                        if section == "基本" && originalUrl != nil {
                            Text("修改网站地址会另存为新书源。").font(.footnote).foregroundStyle(.secondary)
                        }
                        ForEach(group.fields, id: \.path) { field in
                            VStack(alignment: .leading, spacing: 4) {
                                Text(field.label).font(.subheadline)
                                TextField(field.example, text: Binding(
                                    get: { draft.value(path: field.path) },
                                    set: { draft = draft.updating(path: field.path, value: $0); message = "" }
                                ), axis: .vertical)
                                .textInputAutocapitalization(.never)
                                .autocorrectionDisabled()
                                .accessibilityLabel(field.label)
                                .accessibilityIdentifier(field.path)
                            }
                        }
                    }
                } else if section == "完整 JSON" {
                    Section("书源 JSON") {
                        TextEditor(text: $raw)
                            .font(.system(.footnote, design: .monospaced))
                            .textInputAutocapitalization(.never)
                            .autocorrectionDisabled()
                            .frame(minHeight: 260)
                            .accessibilityLabel("书源 JSON")
                    }
                } else {
                    Section("试运行") {
                        Text("用当前规则访问网站。发现默认测试第一个分类，试读会继续加载第一本书的目录与首章。")
                            .font(.footnote).foregroundStyle(.secondary)
                        Button("检查必填规则") { message = draft.checkRules() }
                        TextField("试搜关键词", text: $searchKey).textInputAutocapitalization(.never)
                        Toggle("同时试读首章", isOn: $readFirst)
                        Button("测试搜索") { preview(searchKey) }
                            .disabled(searchKey.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                        Button("测试发现") { preview(nil) }
                    }.disabled(busy)
                }
            }
            .navigationTitle(originalUrl == nil ? "新建书源" : "编辑书源")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("取消") { dismiss() }.disabled(busy) }
                ToolbarItem(placement: .confirmationAction) {
                    Button(originalUrl != nil && originalUrl != draft.value(path: "bookSourceUrl") ? "另存为新书源" : "保存") {
                        guard applyRaw() else { return }
                        busy = true
                        store.saveSourceDraft(draft: draft, originalUrl: originalUrl) { error in
                            busy = false
                            if let error { message = error } else { dismiss() }
                        }
                    }.disabled(busy)
                }
            }
            .interactiveDismissDisabled(busy)
        }
    }

    private func applyRaw() -> Bool {
        guard section == "完整 JSON" else { return true }
        do {
            draft = try BookSourceEditor.shared.fromJson(definition: raw)
            return true
        } catch {
            message = error.localizedDescription
            return false
        }
    }

    private func selectSection(_ next: String) {
        guard next != section, applyRaw() else { return }
        if next == "完整 JSON" { raw = draft.formattedJson() }
        section = next
        message = ""
    }

    private func preview(_ key: String?) {
        message = ""
        busy = true
        store.previewDraft(draft: draft, searchKey: key, readFirstChapter: readFirst) { result in
            busy = false
            message = result
        }
    }
}

private struct SourceImportDialog: View {
    let store: IosBookStore
    @Environment(\.dismiss) private var dismiss
    @State private var input = ""
    @State private var chooseFile = false
    @State private var working = false
    @State private var errorMessage: String?
    @FocusState private var editingInput: Bool

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 14) {
                Text("导入书源").font(.headline).accessibilityAddTraits(.isHeader)
                HStack(alignment: .top) {
                    ZStack(alignment: .topLeading) {
                        TextEditor(text: $input)
                            .scrollContentBackground(.hidden)
                            .keyboardType(.asciiCapable)
                            .textInputAutocapitalization(.never)
                            .autocorrectionDisabled()
                            .focused($editingInput)
                            .accessibilityLabel("书源网址或 JSON")
                            .accessibilityIdentifier("sourceImportInput")
                            .onChange(of: input) { _ in errorMessage = nil }
                        if input.isEmpty {
                            Text("书源网址或 JSON").foregroundStyle(.secondary).padding(.top, 8).padding(.leading, 5)
                                .allowsHitTesting(false).accessibilityHidden(true)
                        }
                    }
                    .padding(4)
                    .frame(height: 76)
                    .overlay { RoundedRectangle(cornerRadius: 8).strokeBorder(Color.secondary.opacity(0.35)) }
                    if !input.isEmpty {
                        Button {
                            input = ""
                            editingInput = true
                        } label: {
                            Image(systemName: "xmark.circle.fill").frame(width: 44, height: 44)
                        }
                        .foregroundStyle(.secondary)
                        .accessibilityLabel("清空输入")
                    }
                }.disabled(working)
                Button { chooseFile = true } label: { Label("从文件导入", systemImage: "doc") }
                    .disabled(working)
                if input.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                    Button("填入推荐地址") { input = SourceImportDefaults.shared.url }.disabled(working)
                }
                if working { ProgressView("正在导入…") }
                if let errorMessage {
                    Text(errorMessage).font(.footnote).foregroundStyle(.red).lineLimit(5)
                }
                HStack {
                    Spacer()
                    Button("取消") { dismiss() }.disabled(working)
                    Button("导入") { submit(input) }.buttonStyle(.borderedProminent)
                        .disabled(working || input.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                }
            }.padding(22)
        }
        .interactiveDismissDisabled(working)
        .fileImporter(isPresented: $chooseFile, allowedContentTypes: [.json, .plainText]) { result in
            switch result {
            case .failure(let error):
                if (error as NSError).code != NSUserCancelledError { errorMessage = error.localizedDescription }
            case .success(let file):
                working = true
                errorMessage = nil
                Task { @MainActor in
                    do {
                        let json = try await Task.detached {
                            let granted = file.startAccessingSecurityScopedResource()
                            defer { if granted { file.stopAccessingSecurityScopedResource() } }
                            return try String(contentsOf: file, encoding: .utf8)
                        }.value
                        submit(json)
                    } catch {
                        working = false
                        errorMessage = error.localizedDescription
                    }
                }
            }
        }
    }

    private func submit(_ json: String) {
        working = true
        editingInput = false
        errorMessage = nil
        store.importSources(json: json) { error in
            DispatchQueue.main.async {
                working = false
                if let error { errorMessage = error } else {
                    dismiss()
                }
            }
        }
    }
}
