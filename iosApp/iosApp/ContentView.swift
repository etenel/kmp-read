import SwiftUI
import shared
import UniformTypeIdentifiers
import WebKit
import UIKit
import CoreText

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
    @Published var showSearch = false
    @Published var bookSearchState: BookSearchState?
    @Published var showDiscovery = false
    @Published var showLibraryTools = false
    @Published var libraryState: LibraryToolsState?

    var chapters: [Chapter] { reading?.chapters ?? [] }
    var cachedChapterIds: Set<String>? { reading?.cachedChapterIds }
    var chapter: Chapter? { reading?.chapter }
    var currentIndex: Int { Int(reading?.chapterIndex ?? 0) }
    var chapterLoading: Bool { reading?.isLoading ?? true }
    var readerAnchor: Int { Int(reading?.anchor ?? -1) }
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
        store.onBookSearchChanged = { [weak self] state in self?.bookSearchState = state }
        store.onSourceStateChanged = { [weak self] state in
            DispatchQueue.main.async { self?.sourceState = state }
        }
        store.onBookOpened = { [weak self] book in
            DispatchQueue.main.async {
                if let self, self.showDiscovery || self.showSearch { self.openBook(book) }
            }
        }
        store.onLibraryStateChanged = { [weak self] state in DispatchQueue.main.async { self?.libraryState = state } }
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

    func deleteBook(_ id: String) {
        errorMessage = nil
        store.deleteBook(bookId: id)
    }

    func openBook(_ book: Book) {
        UserDefaults.standard.set(book.id, forKey: "libraryRecentBook")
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
    @State private var launching = true
    @AppStorage("libraryAppearance") private var appearance = "system"
    @AppStorage("libraryAccent") private var accent = defaultShelfAccent
    @Environment(\.colorScheme) private var systemScheme

    var body: some View {
        let scheme: ColorScheme? = appearance == "dark" ? .dark : (appearance == "light" ? .light : nil)
        let paper = PaperStyle(dark: (scheme ?? systemScheme) == .dark)
        let color = shelfTint(accent, dark: paper.dark)
        ZStack {
            BookshelfView(model: model).accessibilityHidden(launching).allowsHitTesting(!launching)
            if launching {
                ReaderLaunchView(accent: accent, dark: paper.dark) {
                    launching = false
                }.zIndex(1)
            }
        }
            .fullScreenCover(isPresented: Binding(
                get: { model.selectedBook != nil },
                set: { if !$0 && model.selectedBook != nil { model.closeBook() } }
            )) {
                if let book = model.selectedBook { ReaderView(model: model, book: book, appDark: paper.dark).id(book.id).tint(color) }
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

private struct PaperStyle {
    let dark: Bool
    var canvas: Color { rawShelfColor(dark ? 0x202B24 : 0xF8F4E9) }
    var ink: Color { rawShelfColor(dark ? 0xF2E8D5 : 0x25322C) }
    var muted: Color { rawShelfColor(dark ? 0xD1C7B5 : 0x545A50) }
    var panel: Color { rawShelfColor(dark ? 0x2C3A30 : 0xEFE5D6) }
    var rule: Color { rawShelfColor(dark ? 0x526054 : 0xD8CAB6) }
    var warmInk: Color { rawShelfColor(dark ? 0xD6B591 : 0x875436) }
}

struct BookshelfView: View {
    @ObservedObject var model: AppModel
    @AppStorage("libraryGrid") private var grid = true
    @AppStorage("libraryRecentBook") private var recentBookId = ""
    @Environment(\.colorScheme) private var scheme
    @State private var showTheme = false
    @State private var editing = false
    @State private var pendingDelete: Book?

    private var paper: PaperStyle { PaperStyle(dark: scheme == .dark) }
    private var recent: Book? {
        model.books.first { $0.id == recentBookId } ?? model.books.first { $0.lastReadChapterId != nil }
    }

    var body: some View {
        NavigationStack {
            VStack(alignment: .leading, spacing: 0) {
                HStack(spacing: 0) {
                    Text("书架").font(ReaderArtwork.heading(.largeTitle, size: 34).weight(.bold)).accessibilityAddTraits(.isHeader)
                    Spacer()
                    if editing {
                        Button("完成") { editing = false }
                    } else {
                        Button {
                            model.store.closeBookDetails()
                            model.showSearch = true
                        } label: {
                            Image(systemName: "magnifyingglass").font(.footnote.weight(.semibold))
                                .padding(.trailing, 6)
                                .frame(minWidth: 44, minHeight: 44, alignment: .trailing).contentShape(Rectangle())
                        }.accessibilityLabel("搜索")
                        Button { model.showDiscovery = true } label: {
                            Text("发现").frame(minWidth: 44, minHeight: 44).contentShape(Rectangle())
                        }
                        Menu {
                            Button("下载、缓存与备份") { model.showLibraryTools = true }
                            Button("添加本地书") { model.showFileImporter = true }
                            Button("扫描文件夹") { model.showTxtScan = true }
                            Button("主题与外观") { showTheme = true }
                            Button("删除书籍", role: .destructive) { editing = true }.disabled(model.books.isEmpty)
                            Button("刷新目录") { model.refresh() }.disabled(model.isLoading)
                        } label: {
                            Text("管理").padding(.leading, 3)
                                .frame(minWidth: 44, minHeight: 44, alignment: .leading).contentShape(Rectangle())
                        }
                    }
                }
                .font(.subheadline.weight(.medium)).foregroundStyle(paper.ink).padding(.horizontal, 20).padding(.vertical, 6)
                GeometryReader { viewport in
                    ScrollView {
                        VStack(alignment: .leading, spacing: 16) {
                            if let error = model.errorMessage {
                                HStack {
                                    Text(error).font(.footnote).foregroundStyle(paper.muted)
                                    Spacer()
                                    Button("重试") { model.refresh() }
                                }
                            }
                            if let recent, !editing { resumeCard(recent) }
                            HStack {
                                Text(editing ? "选择要删除的书籍" : "全部书籍").font(ReaderArtwork.heading(.title2, size: 22).weight(.bold)).accessibilityAddTraits(.isHeader)
                                Spacer()
                                layoutButton("网格视图", icon: "square.grid.2x2", active: grid) { grid = true }
                                layoutButton("列表视图", icon: "list.bullet", active: !grid) { grid = false }
                            }
                            if model.books.isEmpty {
                                VStack(spacing: 14) {
                                    if model.isLoading { ProgressView("正在读取书架…") }
                                    else {
                                        Text("还没有藏书").font(ReaderArtwork.heading(.title2, size: 22).weight(.semibold))
                                        Button("去发现找书") { model.showDiscovery = true }.buttonStyle(.borderedProminent)
                                        Button("导入本地书籍") { model.showFileImporter = true }
                                        Button("扫描文件夹") { model.showTxtScan = true }
                                    }
                                }.frame(maxWidth: .infinity, minHeight: max(150, viewport.size.height - 130))
                            } else {
                                let columns = grid
                                    ? (viewport.size.width < 540 ? Array(repeating: GridItem(.flexible(), spacing: 18), count: 2)
                                        : [GridItem(.adaptive(minimum: 150, maximum: 210), spacing: 18)])
                                    : [GridItem(.flexible())]
                                LazyVGrid(columns: columns, alignment: .leading, spacing: grid ? 20 : 12) {
                                    ForEach(model.books, id: \.id) { book in bookRow(book) }
                                }
                            }
                        }.padding(.horizontal, 20).padding(.top, 8).padding(.bottom, 24)
                    }
                    .refreshable { await model.refreshAndWait() }
                }
            }
            .foregroundStyle(paper.ink)
            .background(paper.canvas.ignoresSafeArea())
            .toolbar(.hidden, for: .navigationBar)
            .navigationDestination(isPresented: $model.showSearch) { BookSearchView(model: model) }
            .onChange(of: model.showSearch) { open in if !open { model.store.closeBookSearch() } }
            .navigationDestination(isPresented: $model.showDiscovery) { DiscoveryView(model: model) }
            .navigationDestination(isPresented: $model.showTxtScan) {
                TxtScanView(model: model).toolbar(.visible, for: .navigationBar)
            }
            .sheet(isPresented: $showTheme) { LibraryAppearanceView() }
            .alert("删除《\(pendingDelete?.title ?? "")》？", isPresented: Binding(
                get: { pendingDelete != nil }, set: { if !$0 { pendingDelete = nil } }
            ), presenting: pendingDelete) { book in
                Button("删除", role: .destructive) { model.deleteBook(book.id) }
                Button("取消", role: .cancel) { }
            } message: { _ in
                Text("书架上的阅读进度和离线内容会一起移除。导入时的原始 TXT 文件不受影响。")
            }
            .fileImporter(isPresented: $model.showFileImporter, allowedContentTypes: model.showTxtScan ? [.folder] : [.plainText, UTType(filenameExtension: "epub") ?? .data]) { result in
                switch result {
                case .success(let url):
                    if model.showTxtScan { model.txtScanFolder = url }
                    else { model.importTxt(url: url) }
                case .failure(let error): model.reportTxtPicker(error)
                }
            }
            .sheet(isPresented: $model.showLibraryTools) { LibraryToolsSheet(model: model) }
            .txtImportNotice(model)
        }
    }

    private func resumeCard(_ book: Book) -> some View {
        let progress = book.chapterCount > 0
            ? min(1, max(0, Double(book.readingChapterIndex + 1) / Double(book.chapterCount))) : 0
        return HStack(spacing: 14) {
            ShelfCover(title: book.title, url: book.coverUrl).frame(width: 76, height: 108)
            VStack(alignment: .leading, spacing: 5) {
                Text(book.title).font(ReaderArtwork.heading(.title3, size: 20).weight(.bold)).lineLimit(2)
                if let latest = book.latestChapterTitle {
                    Text("最新 · \(latest)").font(.footnote).foregroundStyle(paper.muted).lineLimit(1)
                }
                HStack(spacing: 8) {
                    VStack(alignment: .leading, spacing: 5) {
                        GeometryReader { bar in
                            ZStack(alignment: .leading) {
                                Capsule().fill(paper.rule)
                                Capsule().fill(Color.accentColor).frame(width: bar.size.width * progress)
                            }
                        }.frame(height: 4).accessibilityHidden(true)
                        Text(book.readingProgress).font(.caption2).foregroundStyle(paper.muted).lineLimit(2)
                    }.frame(maxWidth: .infinity, alignment: .leading)
                    Button { model.openBook(book) } label: {
                        Text("继续阅读").font(.footnote.weight(.semibold)).lineLimit(1)
                            .padding(.horizontal, 9).frame(minHeight: 44)
                            .foregroundStyle(paper.dark ? paper.canvas : .white)
                            .background(Color.accentColor, in: RoundedRectangle(cornerRadius: 10))
                    }.buttonStyle(.plain)
                }
            }
        }.padding(12).background(paper.panel, in: RoundedRectangle(cornerRadius: 14))
    }

    private func layoutButton(_ label: String, icon: String, active: Bool, onTap: @escaping () -> Void) -> some View {
        Button(action: onTap) {
            Image(systemName: icon)
                .font(.system(size: 16, weight: .medium)).frame(width: 44, height: 44)
                .foregroundStyle(active ? (paper.dark ? paper.canvas : .white) : paper.ink)
                .background(active ? Color.accentColor : paper.canvas, in: RoundedRectangle(cornerRadius: 10))
                .overlay(RoundedRectangle(cornerRadius: 10).strokeBorder(active ? .clear : paper.rule))
        }.buttonStyle(.plain).accessibilityLabel(label).accessibilityAddTraits(active ? .isSelected : [])
    }

    private func bookRow(_ book: Book) -> some View {
        Button {
            if editing { pendingDelete = book } else { model.openBook(book) }
        } label: {
            if grid {
                VStack(alignment: .leading, spacing: 4) {
                    ShelfCover(title: book.title, url: book.coverUrl).aspectRatio(0.82, contentMode: .fit)
                    shelfTitle(book).padding(.top, 2)
                    if editing { deleteBookLabel } else { shelfActivity(book, compact: true) }
                }.frame(maxWidth: .infinity, alignment: .leading).contentShape(Rectangle())
            } else {
                VStack(spacing: 10) {
                    HStack(spacing: 14) {
                        ShelfCover(title: book.title, url: book.coverUrl).frame(width: 64, height: 89)
                        VStack(alignment: .leading, spacing: 4) {
                            shelfTitle(book)
                            shelfByline(book)
                            shelfActivity(book, compact: false)
                            if !book.description_.isEmpty {
                                Text(book.description_).font(.footnote).foregroundStyle(paper.muted).lineLimit(2)
                            }
                        }
                        Spacer(minLength: 0)
                        if editing { deleteBookLabel }
                    }.contentShape(Rectangle())
                    Rectangle().fill(paper.rule).frame(height: 1)
                }
            }
        }.buttonStyle(.plain)
    }

    private var deleteBookLabel: some View {
        Text("删除").font(.subheadline).foregroundStyle(.red)
    }

    private func shelfTitle(_ book: Book) -> some View {
        Text(book.title).font(ReaderArtwork.heading(.headline, size: 17).weight(.semibold)).lineLimit(2)
    }

    private func shelfActivity(_ book: Book, compact: Bool) -> some View {
        let chapter = compact ? nil : book.readingChapterTitle
        return VStack(alignment: .leading, spacing: 3) {
            Text(chapter.map { "\(book.readingProgress) · \($0)" } ?? book.readingProgress)
                .font(.caption.weight(.medium)).foregroundStyle(.tint).lineLimit(1)
            Text("最新 · \(book.latestChapterTitle ?? "暂无章节")")
                .font(.caption).foregroundStyle(paper.muted).lineLimit(compact ? 2 : 1)
        }
    }

    @ViewBuilder private func shelfByline(_ book: Book) -> some View {
        if !book.author.isEmpty || book.source == .local {
            Text(book.author.isEmpty ? "本地 TXT" : book.author).font(.caption).foregroundStyle(paper.muted).lineLimit(1)
        }
        if !book.tags.isEmpty {
            Text(book.tags.joined(separator: " · ")).font(.caption2).foregroundStyle(.tint).lineLimit(2)
        }
    }
}

enum ReaderArtwork {
    static let covers = tiles("cover-atlas", extension: "jpg", rows: 2, inset: 2)
    static let plants = tiles("source-botany", extension: "png", rows: 1, inset: 0)

    private static let songFont: String? = {
        guard let file = Bundle.main.url(forResource: "reader-song", withExtension: "otf", subdirectory: "reader/fonts")
            else { return nil }
        CTFontManagerRegisterFontsForURL(file as CFURL, .process, nil)
        let name = "NotoSerifCJKsc-Regular"
        return UIFont(name: name, size: 18) == nil ? nil : name
    }()

    static func heading(_ style: Font.TextStyle, size: CGFloat) -> Font {
        if let name = songFont { return .custom(name, size: size, relativeTo: style) }
        return .system(style, design: .serif)
    }

    private static func tiles(_ name: String, extension fileExtension: String, rows: Int, inset: Int) -> [UIImage] {
        guard let file = Bundle.main.url(forResource: name, withExtension: fileExtension, subdirectory: "reader/art"),
              let image = UIImage(contentsOfFile: file.path)?.cgImage else { return [] }
        let width = image.width / 2
        let height = image.height / rows
        return (0..<(2 * rows)).compactMap { index in
            let rect = CGRect(x: index % 2 * width + inset, y: index / 2 * height + inset,
                              width: width - 2 * inset, height: height - 2 * inset)
            return image.cropping(to: rect).map { UIImage(cgImage: $0) }
        }
    }
}

private struct ShelfCover: View {
    let title: String
    let url: String?

    var body: some View {
        GeometryReader { proxy in
            let hash = title.utf16.reduce(UInt32(0)) { ($0 &* 31) &+ UInt32($1) }
            let index = Int((hash >> 5) & 3)
            ZStack(alignment: .top) {
                rawShelfColor(0x3E5146)
                if ReaderArtwork.covers.indices.contains(index) {
                    Image(uiImage: ReaderArtwork.covers[index]).resizable().scaledToFill()
                        .frame(width: proxy.size.width, height: proxy.size.height)
                        .clipped()
                }
                Color.black.opacity(0.24)
                Text(title).font(ReaderArtwork.heading(.headline, size: 17)).foregroundStyle(rawShelfColor(0xFFF1DC))
                    .multilineTextAlignment(.center).padding(9).lineLimit(3)
                if let url, let address = URL(string: url) {
                    AsyncImage(url: address) { image in image.resizable().scaledToFill() } placeholder: { Color.clear }
                        .frame(width: proxy.size.width, height: proxy.size.height).clipped()
                }
            }
        }.clipShape(RoundedRectangle(cornerRadius: 8)).accessibilityHidden(true)
    }
}

private let defaultShelfAccent = 0x376756

private struct WheelColor {
    var hue: CGFloat
    var saturation: CGFloat
    var brightness: CGFloat

    init(rgb: Int) {
        var h: CGFloat = 0, s: CGFloat = 0, v: CGFloat = 0
        UIColor(rawShelfColor(rgb)).getHue(&h, saturation: &s, brightness: &v, alpha: nil)
        hue = h; saturation = s; brightness = v
    }

    var rgb: Int {
        let color = UIColor(hue: hue, saturation: saturation, brightness: brightness, alpha: 1)
        var r: CGFloat = 0, g: CGFloat = 0, b: CGFloat = 0
        color.getRed(&r, green: &g, blue: &b, alpha: nil)
        return Int((r * 255).rounded()) << 16 | Int((g * 255).rounded()) << 8 | Int((b * 255).rounded())
    }
}

private struct ThemeColorWheel: View {
    @Binding var accent: Int
    @State private var selection: WheelColor
    private let spectrum = (0...6).map { Color(hue: Double($0) / 6, saturation: 1, brightness: 1) }

    init(accent: Binding<Int>) {
        _accent = accent
        _selection = State(initialValue: WheelColor(rgb: accent.wrappedValue))
    }

    private func select(_ next: WheelColor) {
        selection = next
        if accent != next.rgb { accent = next.rgb }
    }

    private func adjustHue(_ steps: CGFloat) {
        var next = selection
        next.hue = (next.hue + steps / 24 + 1).truncatingRemainder(dividingBy: 1)
        select(next)
    }

    var body: some View {
        VStack(spacing: 8) {
            GeometryReader { geometry in
                let center = CGPoint(x: geometry.size.width / 2, y: geometry.size.height / 2)
                let radius = min(center.x, center.y) - 10
                let angle = selection.hue * 2 * .pi
                ZStack {
                    Circle().fill(AngularGradient(colors: spectrum, center: .center))
                    Circle().fill(RadialGradient(colors: [.white, .white.opacity(0)], center: .center, startRadius: 0, endRadius: radius))
                    Circle().fill(.black.opacity(1 - selection.brightness))
                }
                .padding(10)
                .overlay(alignment: .topLeading) {
                    Circle().fill(rawShelfColor(selection.rgb))
                        .overlay(Circle().strokeBorder(.white, lineWidth: 2.5))
                        .shadow(color: .black.opacity(0.65), radius: 1)
                        .frame(width: 17, height: 17)
                        .position(x: center.x + radius * selection.saturation * cos(angle),
                                  y: center.y + radius * selection.saturation * sin(angle))
                }
                .contentShape(Circle())
                .highPriorityGesture(DragGesture(minimumDistance: 0).onChanged { gesture in
                    let dx = gesture.location.x - center.x, dy = gesture.location.y - center.y
                    let distance = hypot(dx, dy)
                    var next = selection
                    if distance >= 1 {
                        next.hue = (atan2(dy, dx) / (2 * .pi) + 1).truncatingRemainder(dividingBy: 1)
                    }
                    next.saturation = min(1, distance / radius)
                    select(next)
                })
            }
            .frame(width: 184, height: 184)
            .accessibilityElement(children: .ignore)
            .accessibilityLabel("圆形取色板")
            .accessibilityValue(String(format: "#%06X", accent))
            .accessibilityAdjustableAction { direction in adjustHue(direction == .increment ? 1 : -1) }
            .accessibilityAction(named: "增加饱和度") {
                var next = selection; next.saturation = min(1, next.saturation + 0.1); select(next)
            }
            .accessibilityAction(named: "减少饱和度") {
                var next = selection; next.saturation = max(0, next.saturation - 0.1); select(next)
            }
            HStack {
                Text("明度")
                Slider(value: Binding(get: { selection.brightness }, set: { value in
                    var next = selection
                    next.brightness = value
                    select(next)
                })).accessibilityLabel("明度")
                Text(selection.brightness, format: .percent.precision(.fractionLength(0)))
                    .monospacedDigit().font(.caption)
            }
        }
        .onChange(of: accent) { value in
            if selection.rgb != value { selection = WheelColor(rgb: value) }
        }
    }
}

private struct LibraryAppearanceView: View {
    @AppStorage("libraryAppearance") private var appearance = "system"
    @AppStorage("libraryAccent") private var accent = defaultShelfAccent
    @Environment(\.dismiss) private var dismiss
    @Environment(\.colorScheme) private var scheme
    private let presets = [("墨绿", defaultShelfAccent), ("海青", 0x28748D), ("陶红", 0xAD5541), ("藤紫", 0x78618E)]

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
                    ThemeColorWheel(accent: $accent)
                    ColorPicker(String(format: "#%06X", accent), selection: Binding(get: { rawShelfColor(accent) }, set: { color in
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
    let appDark: Bool
    @State private var toolbarPreview: Int?
    @Environment(\.sizeCategory) private var sizeCategory
    @AppStorage("readerLayoutSettings") private var settings = ""
    @State private var settingsLoaded = false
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
        default: return appDark
        }
    }

    private func colorValue(_ key: String, fallback: Int) -> Int {
        let palette = values[dark ? "dark" : "light"] as? [String: Any]
        let string = (palette?[key] as? String) ?? ""
        return Int(string.dropFirst(), radix: 16) ?? fallback
    }

    private var positionKey: String { "readerPosition." + book.id }
    private func offset(for id: String) -> Int {
        if targetChapter == id { return targetAnchor }
        if model.readerAnchor >= 0 { return model.readerAnchor }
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
            model.store.saveReaderPosition(chapterId: current.id, offset: Int32(offset))
            UserDefaults.standard.set(["chapter":current.id, "anchor":offset], forKey:positionKey)
            if targetChapter == current.id { targetAnchor = offset }
        case "save":
            if let values = message["settings"], let data = try? JSONSerialization.data(withJSONObject:values) {
                toolbarPreview = nil
                settings = String(decoding:data, as:UTF8.self)
                model.store.saveReaderValue(key: "reader.settings", value: settings)
            }
        case "settings": settingsOpen = message["open"] as? Bool ?? false
        case "toolbarPreview":
            if let value = message["color"] as? String { toolbarPreview = Int(value.dropFirst(), radix: 16) }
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

    private func lightSurface(_ rgb: Int) -> Bool {
        func linear(_ shift: Int) -> Double {
            let value = Double((rgb >> shift) & 255) / 255
            return value <= 0.04045 ? value / 12.92 : pow((value + 0.055) / 1.055, 2.4)
        }
        return linear(16) * 0.2126 + linear(8) * 0.7152 + linear(0) * 0.0722 > 0.179
    }

    private var readerToolbar: some View {
        HStack(spacing: 0) {
            Button { model.closeBook() } label: { Image(systemName: "chevron.left").frame(width: 44, height: 44) }
                .accessibilityLabel("返回")
            Text(book.title).font(ReaderArtwork.heading(.headline, size: 17)).lineLimit(1)
                .frame(maxWidth: .infinity, alignment: .leading)
            barButton("目录") { showCatalog = true }.disabled(model.chapters.isEmpty)
            if book.source == .online {
                barButton("换源") { showSourceSwitch = true }.disabled(model.chapterLoading)
            }
            barButton("排版") { browser?.evaluateJavaScript("window.reader.openSettings()") }
                .disabled(browser == nil || model.chapterLoading)
        }
        .padding(.horizontal, 4)
        .disabled(settingsOpen)
    }

    private func barButton(_ title: String, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Text(title).font(.subheadline).lineLimit(1).fixedSize(horizontal: true, vertical: false)
                .padding(.horizontal, 3).frame(minWidth: 44, minHeight: 44).contentShape(Rectangle())
        }
    }

    var body: some View {
        let paperRGB = colorValue("background", fallback: dark ? 0x292A2C : 0xE7DFCF)
        let paper = rawShelfColor(paperRGB)
        let ink = rawShelfColor(colorValue("ink", fallback: dark ? 0xDED5C5 : 0x34312D))
        let toolbarRGB = toolbarPreview ?? colorValue("toolbar", fallback: dark ? 0x303744 : 0xE9DFD2)
        let showBars = controlsVisible || model.chapterLoading || !settingsLoaded || model.readerError != nil || chapter == nil
        let barSurface = showBars ? toolbarRGB : paperRGB
        GeometryReader { viewport in
            ZStack(alignment: .top) {
                if model.chapterLoading || !settingsLoaded {
                    ProgressView("加载正文…").frame(maxWidth:.infinity,maxHeight:.infinity)
                } else if let error = model.readerError {
                    VStack(spacing:16) { Text(error); Button("重试") { model.retryChapter() } }
                        .frame(maxWidth:.infinity,maxHeight:.infinity)
                } else if let chapter = chapter {
                    ReaderPage(chapterID:chapter.id, title:chapter.title, text:chapter.content,
                               index:model.currentIndex, total:model.chapters.count, anchor:offset(for:chapter.id),
                               dark:appDark, fontScale:UIFontMetrics.default.scaledValue(for:17,
                                   compatibleWith: UITraitCollection(preferredContentSizeCategory: UIContentSizeCategory(sizeCategory))) / 17,
                               settings:effectiveSettings, controlsVisible:controlsVisible, onEvent:event, onReady:{ browser = $0 })
                        .padding(.bottom, -min(12, max(0, viewport.safeAreaInsets.bottom - 18)))
                } else {
                    ProgressView().frame(maxWidth:.infinity,maxHeight:.infinity)
                }
                if showBars {
                    let ink: Color = lightSurface(toolbarRGB) ? .black : .white
                    readerToolbar
                        .foregroundStyle(ink).tint(ink)
                        .background(rawShelfColor(toolbarRGB), ignoresSafeAreaEdges: [])
                }
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .foregroundColor(ink)
            .background(paper, ignoresSafeAreaEdges: [])
        }
        .background(rawShelfColor(barSurface).ignoresSafeArea())
        .environment(\.colorScheme, dark ? .dark : .light)
        .preferredColorScheme(lightSurface(barSurface) ? .light : .dark)
        .onAppear {
            model.store.readerValue(key: "reader.settings") { value in
                DispatchQueue.main.async {
                    if let value { settings = value }
                    settingsLoaded = true
                }
            }
        }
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
        let chapters = model.chapters
        let cachedIds = model.cachedChapterIds
        NavigationStack {
            ScrollViewReader { scroll in
                HStack(spacing: 0) {
                    ScrollView {
                        LazyVStack(spacing: 0) {
                            ForEach(chapters.indices, id: \.self) { index in
                                Button {
                                    onSelect(index)
                                    dismiss()
                                } label: {
                                    HStack {
                                        Text(chapters[index].title)
                                            .foregroundColor(index == model.currentIndex ? .accentColor : .primary)
                                            .fontWeight(index == model.currentIndex ? .bold : .regular)
                                        Spacer()
                                        if cachedIds?.contains(chapters[index].id) == false {
                                            Image(systemName: "icloud.and.arrow.down").font(.body)
                                                .foregroundStyle(.secondary)
                                                .accessibilityLabel("未缓存")
                                        }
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
                    if chapters.count > 1 {
                        let last = chapters.count - 1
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
        .onAppear { model.store.setReaderCatalogOpen(open: true) }
        .onDisappear { model.store.setReaderCatalogOpen(open: false) }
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

    @State private var pending: SourceMatch?
    @State private var switchPreview = ""
    @State private var confirmSwitch = false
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
                            Button("切换") { model.store.previewSourceSwitch(match: match, chapter: model.chapter) { message in
                                if let message { pending = match; switchPreview = message; confirmSwitch = true }
                            } }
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
        .alert("确认更换书源", isPresented: $confirmSwitch) {
            Button("取消", role: .cancel) { pending = nil }
            Button("确认切换") { if let pending { model.store.switchToSource(match: pending, chapter: model.chapter, onSwitched: onSwitch) }; pending = nil }
        } message: { Text(switchPreview) }
    }
}

struct ContentView_Previews: PreviewProvider {
    static var previews: some View {
        ContentView()
    }
}


private struct BookSearchView: View {
    @ObservedObject var model: AppModel
    @Environment(\.colorScheme) private var scheme
    @State private var query = ""
    @State private var showDetails = false
    @FocusState private var editing: Bool

    private var canSubmit: Bool { !query.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty }

    private func submit() {
        let term = query.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !term.isEmpty else { return }
        editing = false
        model.store.searchImportedBooks(query: term)
    }

    private var paper: PaperStyle { PaperStyle(dark: scheme == .dark) }

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            HStack(spacing: 0) {
                TextField("书名或作者", text: $query, prompt: Text("书名或作者").foregroundColor(paper.muted))
                    .textFieldStyle(.plain).focused($editing).padding(.trailing, 8)
                    .submitLabel(.search).onSubmit(submit)
                Rectangle().fill(paper.rule).frame(width: 1, height: 16).accessibilityHidden(true)
                Button(action: submit) {
                    Image(systemName: "magnifyingglass").font(.body.weight(.medium))
                        .foregroundStyle(canSubmit ? Color.accentColor : paper.muted.opacity(0.55))
                        .frame(minWidth: 44, minHeight: 44).contentShape(Rectangle())
                }.buttonStyle(.plain).accessibilityLabel("搜索").disabled(!canSubmit)
            }
            .padding(.leading, 16).padding(.trailing, 2).padding(.vertical, 4)
            .background(paper.panel, in: RoundedRectangle(cornerRadius: 18))
            .overlay { RoundedRectangle(cornerRadius: 18).strokeBorder(editing ? Color.accentColor : paper.rule, lineWidth: editing ? 2 : 1).allowsHitTesting(false) }
            .padding(.vertical, 8)

            if let state = model.bookSearchState, state.searching || !state.groups.isEmpty {
                if let status = state.status {
                    Text(status).font(.footnote).foregroundStyle(paper.muted).padding(.vertical, 6)
                }
                if state.searching {
                    if state.total > 0 {
                        ProgressView(value: Double(state.checked), total: Double(state.total)).progressViewStyle(.linear)
                    } else { ProgressView().frame(maxWidth: .infinity, alignment: .leading) }
                }
                results(state)
            } else {
                VStack(spacing: 12) {
                    if let plant = ReaderArtwork.plants.first {
                        Image(uiImage: plant).resizable().scaledToFit().frame(width: 88, height: 88).accessibilityHidden(true)
                    }
                    Text(model.bookSearchState?.status ?? "从已导入的书源中查找书籍")
                        .font(.subheadline).foregroundStyle(paper.muted).multilineTextAlignment(.center)
                }
                .padding(.bottom, 32).frame(maxWidth: .infinity, maxHeight: .infinity)
            }
        }
        .padding(.horizontal, 20).frame(maxWidth: 680)
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .top)
        .foregroundStyle(paper.ink)
        .background(paper.canvas.ignoresSafeArea())
        .navigationTitle("搜索书籍")
        .navigationBarTitleDisplayMode(.inline)
        .toolbar(.visible, for: .navigationBar)
        .toolbarBackground(paper.canvas, for: .navigationBar)
        .toolbarBackground(.visible, for: .navigationBar)
        .navigationDestination(isPresented: $showDetails) { DiscoveryBookDetailsView(model: model) }
        .onChange(of: showDetails) { open in if !open { model.store.closeBookDetails() } }
    }

    private func results(_ state: BookSearchState) -> some View {
        ScrollView {
            LazyVStack(alignment: .leading, spacing: 0) {
                ForEach(state.groups, id: \.sourceUrl) { group in
                    HStack(spacing: 10) {
                        Text(group.sourceName).font(.subheadline.weight(.semibold))
                            .foregroundStyle(paper.warmInk).accessibilityAddTraits(.isHeader)
                        Spacer()
                        Text("\(group.books.count) 本").font(.caption).foregroundStyle(paper.muted)
                    }.padding(.top, 20).padding(.bottom, 4)
                    ForEach(group.books, id: \.bookUrl) { book in
                        Button {
                            model.store.openBookDetails(book: book)
                            showDetails = true
                        } label: {
                            HStack(spacing: 14) {
                                ShelfCover(title: book.name, url: book.coverUrl).frame(width: 62, height: 84)
                                VStack(alignment: .leading, spacing: 4) {
                                    Text(book.name).font(ReaderArtwork.heading(.headline, size: 18).weight(.bold)).lineLimit(2)
                                    let byline = ([book.author] + book.tags).filter { !$0.isEmpty }.joined(separator: " · ")
                                    if !byline.isEmpty { Text(byline).font(.footnote).foregroundStyle(paper.warmInk).lineLimit(1) }
                                    if !book.intro.isEmpty { Text(book.intro).font(.subheadline).foregroundStyle(paper.muted).lineLimit(2) }
                                }.frame(maxWidth: .infinity, alignment: .leading)
                            }.padding(.vertical, 12).contentShape(Rectangle())
                        }.buttonStyle(.plain).accessibilityHint("查看书籍详情")
                        Divider().overlay(paper.rule)
                    }
                }
            }.padding(.bottom, 24)
        }.id(state.query)
    }
}

private struct DiscoveryView: View {
    @ObservedObject var model: AppModel
    @Environment(\.colorScheme) private var scheme
    @State private var loginForm: SourceLoginForm?
    @State private var showLogin = false
    @State private var diagnostic = ""
    @State private var showDiagnostic = false
    @State private var checking = false
    @State private var expandedSource: String?
    @State private var searchQuery = ""
    @State private var showCategory = false
    @State private var showImport = false
    @State private var showCleanup = false
    @State private var removeUrl: String?
    @State private var editor: SourceEditorSession?

    private var paper: PaperStyle { PaperStyle(dark: scheme == .dark) }

    var body: some View {
        Group {
            if let state = model.sourceState {
                let editingSource = state.sources.first { $0.bookSourceUrl == expandedSource }
                VStack(spacing: 0) {
                    if state.isLoading && !showCategory { ProgressView().frame(maxWidth: .infinity).padding(8) }
                    sourceList(state)
                }
                .toolbar {
                    ToolbarItem(placement: .navigationBarLeading) {
                        Button { model.showDiscovery = false } label: { Image(systemName: "arrow.left").foregroundStyle(paper.ink) }
                            .accessibilityLabel("返回")
                    }
                    ToolbarItem(placement: .principal) {
                        Text("发现").font(ReaderArtwork.heading(.title2, size: 22).weight(.bold)).foregroundStyle(paper.ink)
                    }
                    ToolbarItem(placement: .navigationBarTrailing) {
                        Button("导入书源") { showImport = true }.foregroundStyle(paper.ink).disabled(state.isLoading)
                    }
                    ToolbarItem(placement: .navigationBarTrailing) {
                        Menu {
                            Button("运行诊断") { model.store.sourceDiagnostics { diagnostic = $0; showDiagnostic = true } }
                            Button("检查书源") {
                                checking = true; diagnostic = "正在检查发现或搜索、详情、目录和正文…"; showDiagnostic = true
                                model.store.checkSources(urls: state.sources.filter { $0.enabled }.map { $0.bookSourceUrl }) { diagnostic = $0; checking = false }
                            }.disabled(checking)
                            if let editingSource {
                                Button("登录与书源设置") {
                                    model.store.sourceLoginForm(url: editingSource.bookSourceUrl) { form, error in
                                        if let form { loginForm = form; showLogin = true } else { diagnostic = error ?? "无法读取登录设置"; showDiagnostic = true }
                                    }
                                }
                            }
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
                        } label: { Label("书源管理", systemImage: "ellipsis").foregroundStyle(paper.ink) }
                        .disabled(state.isLoading)
                    }
                }
            } else {
                ProgressView("正在读取书源…").frame(maxWidth: .infinity, maxHeight: .infinity)
            }
        }
        .foregroundStyle(paper.ink)
        .background(paper.canvas.ignoresSafeArea())
        .toolbar(.visible, for: .navigationBar)
        .toolbarBackground(paper.canvas, for: .navigationBar)
        .toolbarBackground(.visible, for: .navigationBar)
        .navigationBarBackButtonHidden(true)
        .navigationTitle("发现")
        .navigationBarTitleDisplayMode(.inline)
        .navigationDestination(isPresented: $showCategory) { DiscoveryCategoryView(model: model) }
        .onChange(of: showCategory) { open in if !open { model.store.backToCategories() } }
        .sheet(item: $editor) { session in SourceEditorView(store: model.store, session: session) }
        .sheet(isPresented: $showLogin) { if let loginForm { SourceLoginSheet(form: loginForm, store: model.store) } }
        .sheet(isPresented: $showDiagnostic, onDismiss: { model.store.cancelSourceCheck(); checking = false }) {
            NavigationStack { ScrollView { Text(diagnostic).font(.body).frame(maxWidth: .infinity, alignment: .leading).padding() }
                .navigationTitle("书源诊断").toolbar { ToolbarItem(placement: .confirmationAction) { Button(checking ? "停止检查" : "完成") { model.store.cancelSourceCheck(); checking = false; showDiagnostic = false } } }
            }
        }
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

    private func search(_ source: LegadoBookSource, state: SourceBrowserUiState) {
        let query = searchQuery.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !state.isLoading && !query.isEmpty else { return }
        model.store.searchBooksFrom(url: source.bookSourceUrl, key: query)
        showCategory = true
    }

    private func sourceList(_ state: SourceBrowserUiState) -> some View {
        ScrollView {
            LazyVStack(alignment: .leading, spacing: 10) {
                if let message = state.message {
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
                            if !isOpen { model.store.prepareCategoryOptions(url: source.bookSourceUrl) }
                        } label: {
                            HStack {
                                let plant = isOpen ? 0 : 1
                                if ReaderArtwork.plants.indices.contains(plant) {
                                    Image(uiImage: ReaderArtwork.plants[plant]).resizable().scaledToFit()
                                        .frame(width: 48, height: 54).accessibilityHidden(true)
                                }
                                VStack(alignment: .leading, spacing: 3) {
                                    Text(source.bookSourceName).font(ReaderArtwork.heading(.headline, size: 17).weight(.bold))
                                    if !source.enabled { Text("已停用").font(.caption).foregroundStyle(.secondary) }
                                    else if let group = source.bookSourceGroup, !group.isEmpty {
                                        Text(group).font(.caption).foregroundStyle(.secondary)
                                    }
                                }
                                Spacer()
                                Image(systemName: isOpen ? "chevron.up" : "chevron.down")
                                    .font(.caption.weight(.semibold)).accessibilityHidden(true)
                            }.padding(.leading, 6).padding(.trailing, 14).frame(minHeight: 58)
                                .background(isOpen ? Color.accentColor.opacity(0.12) : paper.panel).contentShape(Rectangle())
                        }.buttonStyle(.plain).accessibilityValue(isOpen ? "已展开" : "已收起")
                        if isOpen {
                            if source.enabled && !source.searchUrl.isEmpty {
                                HStack {
                                    TextField("书名或作者", text: $searchQuery)
                                        .textFieldStyle(.roundedBorder).submitLabel(.search)
                                        .onSubmit { search(source, state: state) }
                                    Button("搜索") { search(source, state: state) }
                                        .disabled(state.isLoading || searchQuery.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                                }.padding(12)
                            }
                            let options = state.categoryOptions(source: source)
                            if options.isLoading { ProgressView("正在读取分类…").padding(12) }
                            if options.canRetry {
                                Button("重试分类") { model.store.prepareCategoryOptions(url: source.bookSourceUrl) }.padding(12)
                            }
                            if let notice = options.notice {
                                Text(notice).font(.footnote).foregroundStyle(.secondary)
                                    .padding(12)
                            }
                            CategoryFlow {
                                ForEach(options.categories, id: \.self) { category in
                                    if category.url.isEmpty { Text(category.title).font(.caption.weight(.semibold)).padding(6) }
                                    else {
                                        Button {
                                            model.store.exploreFrom(url: source.bookSourceUrl, category: category)
                                            showCategory = true
                                        } label: {
                                            Text(category.title).font(.subheadline).padding(.horizontal, 12)
                                                .frame(minHeight: 36)
                                                .background(paper.canvas, in: Capsule())
                                                .overlay(Capsule().strokeBorder(paper.rule))
                                                .frame(minHeight: 44)
                                        }.buttonStyle(.plain).foregroundStyle(paper.ink)
                                            .disabled(state.isLoading)
                                    }
                                }
                            }.padding(.horizontal, 12).padding(.vertical, 6)
                        }
                    }.background(paper.canvas).clipShape(RoundedRectangle(cornerRadius: 12))
                        .overlay(RoundedRectangle(cornerRadius: 12).strokeBorder(paper.rule).allowsHitTesting(false))
                }
            }.padding(.horizontal, 18).padding(.vertical, 10)
        }
    }
}

private struct DiscoveryCategoryView: View {
    @ObservedObject var model: AppModel
    @Environment(\.colorScheme) private var scheme
    @State private var showDetails = false
    private var paper: PaperStyle { PaperStyle(dark: scheme == .dark) }

    var body: some View {
        VStack(spacing: 0) {
            if let state = model.sourceState {
                if state.isLoading { ProgressView().frame(maxWidth: .infinity).padding(8) }
                results(state)
            }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .foregroundStyle(paper.ink)
        .background(paper.canvas.ignoresSafeArea())
        .navigationTitle(model.sourceState?.selectedCategory?.title ?? model.sourceState?.searchQuery.map { "搜索：\($0)" } ?? "书籍列表")
        .navigationBarTitleDisplayMode(.inline)
        .toolbarBackground(paper.canvas, for: .navigationBar)
        .toolbarBackground(.visible, for: .navigationBar)
        .navigationDestination(isPresented: $showDetails) { DiscoveryBookDetailsView(model: model) }
        .onChange(of: showDetails) { open in if !open { model.store.closeBookDetails() } }
    }

    private func results(_ state: SourceBrowserUiState) -> some View {
        ScrollView {
            LazyVStack(alignment: .leading, spacing: 12) {
                if let source = state.sources.first(where: { $0.bookSourceUrl == state.selectedSourceUrl }) {
                    Text(source.bookSourceName).font(.footnote.weight(.semibold)).foregroundStyle(paper.warmInk)
                }
                if let message = state.message { Text(message).font(.footnote).foregroundStyle(paper.muted) }
                ForEach(state.books, id: \.bookUrl) { book in
                    Button {
                        model.store.openBookDetails(book: book)
                        showDetails = true
                    } label: {
                        HStack(alignment: .top, spacing: 14) {
                            ShelfCover(title: book.name, url: book.coverUrl).frame(width: 84, height: 109)
                            VStack(alignment: .leading, spacing: 5) {
                                Text(book.name).font(ReaderArtwork.heading(.headline, size: 17).weight(.bold)).lineLimit(2)
                                if !book.author.isEmpty { Text(book.author).font(.caption).foregroundStyle(paper.muted).lineLimit(1) }
                                if !book.intro.isEmpty { Text(book.intro).font(.footnote).foregroundStyle(paper.muted).lineLimit(2) }
                                if !book.tags.isEmpty {
                                    CategoryFlow {
                                        ForEach(book.tags, id: \.self) { tag in
                                            Text(tag).font(.caption2).padding(.horizontal, 8).padding(.vertical, 4)
                                                .foregroundStyle(paper.warmInk).background(paper.panel, in: Capsule())
                                        }
                                    }
                                }
                            }.frame(maxWidth: .infinity, alignment: .leading)
                        }.padding(.vertical, 4).contentShape(Rectangle())
                    }.buttonStyle(.plain).accessibilityHint("查看书籍详情")
                    Rectangle().fill(paper.rule).frame(height: 1)
                }
                if state.canRetryListing { Button("重试") { model.store.retryListing() }.disabled(state.isLoading) }
                else if state.canLoadMore { Button("加载下一页") { model.store.loadMoreBooks() }.disabled(state.isLoading) }
            }.padding(.horizontal, 18).padding(.vertical, 14)
        }
    }
}

private struct DiscoveryBookDetailsView: View {
    @ObservedObject var model: AppModel
    @Environment(\.colorScheme) private var scheme
    private var paper: PaperStyle { PaperStyle(dark: scheme == .dark) }

    var body: some View {
        Group {
            if let state = model.sourceState, let book = state.bookDetails {
                ScrollView {
                    VStack(alignment: .leading, spacing: 18) {
                        HStack(spacing: 16) {
                            ShelfCover(title: book.name, url: book.coverUrl).frame(width: 92, height: 126)
                            VStack(alignment: .leading, spacing: 8) {
                                if let source = state.sources.first(where: { $0.bookSourceUrl == book.sourceUrl }) {
                                    Text(source.bookSourceName).font(.caption.weight(.semibold)).foregroundStyle(paper.warmInk)
                                }
                                Text(book.name).font(ReaderArtwork.heading(.title2, size: 24).weight(.bold))
                                if !book.author.isEmpty { Text(book.author).font(.subheadline).foregroundStyle(paper.muted) }
                            }.frame(maxWidth: .infinity, alignment: .leading)
                        }.padding(16).background(paper.panel, in: RoundedRectangle(cornerRadius: 18))
                        if !book.tags.isEmpty {
                            CategoryFlow {
                                ForEach(book.tags, id: \.self) { tag in
                                    Text(tag).font(.footnote).foregroundStyle(paper.warmInk)
                                        .padding(.horizontal, 11).padding(.vertical, 6).background(paper.panel, in: Capsule())
                                }
                            }
                        }
                        if !book.latestChapter.isEmpty {
                            Text("最新章节 · \(book.latestChapter)").font(.footnote).foregroundStyle(paper.warmInk)
                        }
                        Rectangle().fill(paper.rule).frame(height: 1)
                        Text("简介").font(ReaderArtwork.heading(.headline, size: 18).weight(.bold))
                            .accessibilityAddTraits(.isHeader)
                        Text(book.intro.isEmpty ? (state.isLoadingDetails ? "正在读取书籍信息…" : "暂无简介") : book.intro)
                            .font(.body).lineSpacing(4).foregroundStyle(paper.muted)
                        if let message = state.detailMessage {
                            Text(message).font(.footnote).foregroundStyle(paper.warmInk)
                        }
                        if state.isHandlingBookAction { ProgressView().frame(maxWidth: .infinity) }
                    }.padding(.horizontal, 20).padding(.vertical, 16)
                }
                .safeAreaInset(edge: .bottom, spacing: 0) {
                    VStack(spacing: 0) {
                        Rectangle().fill(paper.rule).frame(height: 1)
                        HStack(spacing: 12) {
                            Button { model.store.addSelectedBook() } label: {
                                Text(state.bookOnShelf ? "已在书架" : "加入书架").frame(maxWidth: .infinity, minHeight: 32)
                            }.buttonStyle(.bordered).disabled(state.isHandlingBookAction || state.bookOnShelf)
                            Button { model.store.readSelectedBook() } label: {
                                Text("阅读").frame(maxWidth: .infinity, minHeight: 32)
                            }.buttonStyle(.borderedProminent).disabled(state.isHandlingBookAction)
                        }.padding(.horizontal, 20).padding(.vertical, 12)
                    }.background(paper.canvas)
                }
            }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .foregroundStyle(paper.ink)
        .background(paper.canvas.ignoresSafeArea())
        .navigationTitle("书籍详情")
        .navigationBarTitleDisplayMode(.inline)
        .toolbarBackground(paper.canvas, for: .navigationBar)
        .toolbarBackground(.visible, for: .navigationBar)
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
    @State private var preview: SourceImportPreview?
    @State private var selected: Set<Int32> = []
    @State private var replaceExisting = true

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 14) {
                Text("导入书源").font(.headline).accessibilityAddTraits(.isHeader)
                if preview == nil {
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
                } else if let preview {
                    Text("可导入 \(preview.validCount) 个 · 更新 \(preview.updateCount) 个 · 跳过 \(preview.invalidCount) 项").font(.footnote)
                    Toggle("更新已有书源", isOn: $replaceExisting)
                    ForEach(preview.items, id: \.index) { item in
                        Toggle(isOn: Binding(get: { selected.contains(item.index) && (replaceExisting || !item.existing) }, set: { value in
                            if value { selected.insert(item.index) } else { selected.remove(item.index) }
                        })) { VStack(alignment: .leading) { Text(item.name); Text(item.status).font(.caption).foregroundStyle(.secondary) } }
                        .disabled(!item.valid || (!replaceExisting && item.existing) || working)
                    }
                    Button("重新选择") { self.preview = nil }
                }
                if working { ProgressView("正在处理…") }
                if let errorMessage {
                    Text(errorMessage).font(.footnote).foregroundStyle(.red).lineLimit(5)
                }
                HStack {
                    Spacer()
                    Button("取消") { dismiss() }.disabled(working)
                    Button(preview == nil ? "检查并选择" : "导入所选") { if preview == nil { submit(input) } else { confirmImport() } }.buttonStyle(.borderedProminent)
                        .disabled(working || (preview == nil ? input.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty : !(preview?.items.contains(where: { $0.valid && selected.contains($0.index) && (replaceExisting || !$0.existing) }) ?? false)))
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
        store.previewSourceImport(input: json) { result, error in
            DispatchQueue.main.async {
                working = false; errorMessage = error; preview = result
                selected = Set(result?.items.filter { $0.valid }.map { $0.index } ?? [])
            }
        }
    }
    private func confirmImport() {
        guard let preview else { return }
        working = true
        store.importSourceSelection(preview: preview, indices: selected.map { KotlinInt(int: $0) }, replaceExisting: replaceExisting) { error in
            DispatchQueue.main.async { working = false; errorMessage = error; if error == nil { dismiss() } }
        }
    }

}


private struct LibraryBackupDocument: FileDocument {
    static var readableContentTypes: [UTType] { [.json] }
    var text: String
    init(text: String) { self.text = text }
    init(configuration: ReadConfiguration) throws { text = String(decoding: configuration.file.regularFileContents ?? Data(), as: UTF8.self) }
    func fileWrapper(configuration: WriteConfiguration) throws -> FileWrapper { FileWrapper(regularFileWithContents: Data(text.utf8)) }
}

private struct LibraryToolsSheet: View {
    @ObservedObject var model: AppModel
    @Environment(\.dismiss) private var dismiss
    @State private var exporting = false
    @State private var importing = false
    @State private var backup = ""
    @State private var restore: String?
    @State private var showRestore = false
    @State private var clearId: String?
    @State private var showClear = false
    @State private var notice: String?
    @State private var url = ""
    @State private var user = ""
    @State private var password = ""
    var body: some View {
        NavigationStack {
            Form {
                if let state = model.libraryState {
                    Section {
                        if state.busy { ProgressView() }
                        Text(notice ?? state.message).font(.footnote)
                        if !state.queued.isEmpty {
                            Button(state.downloading ? "暂停下载" : "继续下载") {
                                if state.downloading { model.store.pauseDownloads() } else { model.store.resumeDownloads() }
                            }
                        }
                        ForEach(state.books, id: \.bookId) { item in
                            VStack(alignment: .leading) {
                                Text(item.title)
                                Text("\(item.cached)/\(item.chapters) 章 · \(item.characters / 1024) 千字").font(.caption).foregroundStyle(.secondary)
                                if !item.local {
                                    HStack {
                                        Button(state.queued.contains(item.bookId) ? "移出队列" : "下载全书") {
                                            if state.queued.contains(item.bookId) { model.store.removeDownload(bookId: item.bookId) }
                                            else { model.store.downloadBook(bookId: item.bookId) }
                                        }.buttonStyle(.borderless)
                                        Spacer()
                                        Button("清理正文") { clearId = item.bookId; showClear = true }
                                            .buttonStyle(.borderless).disabled(state.queued.contains(item.bookId))
                                    }
                                }
                            }
                        }
                    } header: { Text("下载和缓存") }
                    Section {
                        Text("包含书籍、正文、书源和阅读记录。单独保存的登录信息和 Cookie 不导出。").font(.footnote)
                        Button("导出备份") { model.store.exportBackup { json in DispatchQueue.main.async { backup = json; exporting = true } } }
                        Button("合并恢复") { importing = true }
                    } header: { Text("本地备份") }
                    .disabled(state.busy)
                    Section {
                        TextField("HTTPS 备份文件完整地址", text: $url).textInputAutocapitalization(.never).autocorrectionDisabled()
                        TextField("用户名", text: $user).textInputAutocapitalization(.never).autocorrectionDisabled()
                        SecureField("密码", text: $password)
                        Button("上传并更新远端备份") { model.store.uploadBackup(url: url, user: user, password: password) }
                        Button("从远端合并恢复") { model.store.downloadBackup(url: url, user: user, password: password) }
                    } header: { Text("WebDAV") }
                    .disabled(state.busy)
                }
            }
            .navigationTitle("下载、缓存与备份")
            .toolbar { ToolbarItem(placement: .confirmationAction) { Button("完成") { dismiss() } } }
            .onAppear { model.store.reloadLibraryTools() }
        }
        .fileExporter(isPresented: $exporting, document: LibraryBackupDocument(text: backup), contentType: .json, defaultFilename: "kmpRead-backup") { result in
            if case .failure(let error) = result { notice = error.localizedDescription }; backup = ""
        }
        .fileImporter(isPresented: $importing, allowedContentTypes: [.json]) { result in
            switch result {
            case .failure(let error): notice = error.localizedDescription
            case .success(let file):
                Task { @MainActor in
                    do {
                        restore = try await Task.detached {
                            let granted = file.startAccessingSecurityScopedResource()
                            defer { if granted { file.stopAccessingSecurityScopedResource() } }
                            return try String(contentsOf: file, encoding: .utf8)
                        }.value
                        showRestore = true
                    } catch { notice = error.localizedDescription }
                }
            }
        }
        .alert("合并恢复备份？", isPresented: $showRestore) {
            Button("取消", role: .cancel) { restore = nil }
            Button("恢复") { if let restore { model.store.restoreBackup(json: restore) }; restore = nil }
        } message: { Text("添加备份里的书籍和书源，已有书籍及进度保留。") }
        .alert("清理已下载正文？", isPresented: $showClear) {
            Button("取消", role: .cancel) {}
            Button("清理", role: .destructive) { if let clearId { model.store.clearCache(bookId: clearId) } }
        } message: { Text("再次阅读需要网络。目录和进度保留。") }
    }
}

private struct SourceLoginSheet: View {
    let form: SourceLoginForm
    let store: IosBookStore
    @Environment(\.dismiss) private var dismiss
    @State private var values: [String: String] = [:]
    @State private var working = false
    @State private var status = ""
    var body: some View {
        NavigationStack {
            Form {
                ForEach(Array(form.fields.enumerated()), id: \.offset) { _, field in
                    if field.type == "button" { Button(field.name) { submit(field.action) }.disabled(working) }
                    else if field.type == "password" { SecureField(field.name, text: binding(field.name)).disabled(working) }
                    else { TextField(field.name, text: binding(field.name)).autocorrectionDisabled().textInputAutocapitalization(.never).disabled(working) }
                }
                if working { ProgressView() }
                Text(status).font(.footnote)
                Button(form.fields.isEmpty ? "打开网页登录" : "保存并登录") { submit("") }.disabled(working)
            }
            .navigationTitle(form.sourceName)
            .toolbar { ToolbarItem(placement: .confirmationAction) { Button("完成") { dismiss() } } }
        }.onDisappear { store.cancelSourceLogin() }
    }
    private func binding(_ key: String) -> Binding<String> { Binding(get: { values[key] ?? "" }, set: { values[key] = $0 }) }
    private func submit(_ action: String) {
        working = true; status = "正在处理…"
        store.loginSource(url: form.sourceUrl, values: values, action: action) { result in DispatchQueue.main.async { working = false; status = result } }
    }
}
