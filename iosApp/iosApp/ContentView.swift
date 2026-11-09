import SwiftUI
import shared
import UniformTypeIdentifiers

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
    @Published var chapters: [Chapter] = []
    @Published var currentIndex = 0

    // 导入相关
    @Published var showFileImporter = false

    init() {
        store.onBooksChanged = { [weak self] kotlinBooks in
            DispatchQueue.main.async {
                self?.books = Self.toBooks(kotlinBooks)
                self?.isLoading = false
            }
        }
        store.onBooksError = { [weak self] msg in
            DispatchQueue.main.async {
                self?.errorMessage = msg
            }
        }
        store.onLoadingChanged = { [weak self] loading in
            DispatchQueue.main.async {
                self?.isLoading = loading
            }
        }
        store.onChaptersLoaded = { [weak self] bookId, kotlinChapters in
            DispatchQueue.main.async {
                guard bookId == self?.selectedBook?.id else { return }
                let list = Self.toChapters(kotlinChapters)
                self?.chapters = list
                // 优先恢复上次阅读进度，否则回到第一章。
                if let lastId = self?.selectedBook?.lastReadChapterId,
                   let idx = list.firstIndex(where: { $0.id == lastId }) {
                    self?.currentIndex = idx
                } else {
                    self?.currentIndex = 0
                }
            }
        }
    }

    // MARK: - 动作

    func refresh() {
        store.refreshBooks()
    }

    func openBook(_ book: Book) {
        chapters = []
        currentIndex = 0
        selectedBook = book
        store.loadChapters(bookId: book.id)
    }

    func closeBook() {
        selectedBook = nil
        chapters = []
        currentIndex = 0
    }

    func goToPrevious() {
        guard currentIndex > 0 else { return }
        currentIndex -= 1
        persistProgress()
    }

    func goToNext() {
        guard currentIndex < chapters.count - 1 else { return }
        currentIndex += 1
        persistProgress()
    }

    func jumpTo(index: Int) {
        guard index >= 0, index < chapters.count, index != currentIndex else { return }
        currentIndex = index
        persistProgress()
    }

    private func persistProgress() {
        guard let book = selectedBook else { return }
        let chapter = chapters[currentIndex]
        store.saveProgress(bookId: book.id, chapterId: chapter.id)
    }

    func importTxt(url: URL) {
        // 读取文件内容与文件名，交给共享层解析。
        let fileName = url.deletingPathExtension().lastPathComponent
        guard let content = try? String(contentsOf: url, encoding: .utf8) else {
            errorMessage = "无法读取所选文件"
            return
        }
        store.importTxt(content: content, fileName: fileName)
    }

    // MARK: - Kotlin 数组桥接

    private static func toBooks(_ array: KotlinArray<Book>) -> [Book] {
        var result: [Book] = []
        for i in 0..<Int(array.size) {
            if let book = array.get(index: Int32(i)) { result.append(book) }
        }
        return result
    }

    private static func toChapters(_ array: KotlinArray<Chapter>) -> [Chapter] {
        var result: [Chapter] = []
        for i in 0..<Int(array.size) {
            if let chapter = array.get(index: Int32(i)) { result.append(chapter) }
        }
        return result
    }
}

// MARK: - 根视图

struct ContentView: View {
    @StateObject private var model = AppModel()

    var body: some View {
        Group {
            if let book = model.selectedBook {
                ReaderView(model: model, book: book)
            } else {
                BookshelfView(model: model)
            }
        }
        .animation(.default, value: model.selectedBook?.id)
    }
}

// MARK: - 书架视图

struct BookshelfView: View {
    @ObservedObject var model: AppModel

    var body: some View {
        NavigationStack {
            Group {
                if model.isLoading && model.books.isEmpty {
                    ProgressView("加载中…")
                } else if let error = model.errorMessage, model.books.isEmpty {
                    VStack(spacing: 16) {
                        Text(error)
                            .multilineTextAlignment(.center)
                        Button("重试") { model.refresh() }
                            .buttonStyle(.borderedProminent)
                    }
                    .padding()
                } else if model.books.isEmpty {
                    VStack(spacing: 16) {
                        Text("书架空空如也")
                            .font(.title2)
                        Text("去书城添加一些书，或导入本地 txt 书籍")
                            .foregroundColor(.secondary)
                        Button("导入本地书籍") { model.showFileImporter = true }
                            .buttonStyle(.borderedProminent)
                    }
                    .padding()
                } else {
                    List {
                        // 底部错误横幅（已有内容时轻量提示）
                        if let error = model.errorMessage {
                            Section {
                                HStack {
                                    Text(error)
                                        .font(.footnote)
                                        .foregroundColor(.red)
                                    Spacer()
                                    Button("重试") { model.refresh() }
                                        .font(.footnote)
                                }
                            }
                        }
                        ForEach(model.books, id: \.id) { book in
                            BookRow(book: book)
                                .contentShape(Rectangle())
                                .onTapGesture { model.openBook(book) }
                        }
                    }
                    .listStyle(.plain)
                    .refreshable { model.refresh() }
                }
            }
            .navigationTitle("书架")
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) {
                    Button {
                        model.refresh()
                    } label: {
                        Label("刷新", systemImage: "arrow.clockwise")
                    }
                    .disabled(model.isLoading)
                }
                ToolbarItem(placement: .topBarTrailing) {
                    Button {
                        model.showFileImporter = true
                    } label: {
                        Label("添加本地书", systemImage: "plus")
                    }
                }
            }
            .fileImporter(
                isPresented: $model.showFileImporter,
                allowedContentTypes: [.plainText],
            ) { result in
                if case .success(let url) = result {
                    model.importTxt(url: url)
                }
            }
        }
    }
}

struct BookRow: View {
    let book: Book

    var body: some View {
        HStack(spacing: 12) {
            // 封面：无 URL 时显示书名首字
            Group {
                if let cover = book.coverUrl, !cover.isEmpty {
                    AsyncImage(url: URL(string: cover)) { phase in
                        if let image = phase.image {
                            image.resizable().scaledToFill()
                        } else {
                            placeholder
                        }
                    }
                } else {
                    placeholder
                }
            }
            .frame(width: 56, height: 76)
            .clipShape(RoundedRectangle(cornerRadius: 6))
            .overlay(RoundedRectangle(cornerRadius: 6).stroke(Color(.systemGray4)))

            VStack(alignment: .leading, spacing: 4) {
                Text(book.title)
                    .font(.headline)
                    .lineLimit(1)
                Text(book.author)
                    .font(.subheadline)
                    .foregroundColor(.secondary)
                if !book.description.isEmpty {
                    Text(book.description)
                        .font(.caption)
                        .foregroundColor(.secondary)
                        .lineLimit(2)
                }
                if book.source == .local {
                    Text("本地")
                        .font(.caption2)
                        .foregroundColor(.accentColor)
                }
            }
            Spacer()
        }
        .padding(.vertical, 4)
    }

    private var placeholder: some View {
        ZStack {
            Color(.systemGray5)
            Text(book.title.prefix(1))
                .font(.title2)
                .foregroundColor(.white)
        }
    }
}

// MARK: - 阅读视图

struct ReaderView: View {
    @ObservedObject var model: AppModel
    let book: Book

    @AppStorage("readerFontSize") private var fontSize: Double = 16
    @AppStorage("readerDarkMode") private var darkMode = false
    @State private var showCatalog = false
    @State private var showSettings = false

    private var currentChapter: Chapter? {
        guard model.chapters.indices.contains(model.currentIndex) else { return nil }
        return model.chapters[model.currentIndex]
    }

    private var isDark: Bool { darkMode }

    var body: some View {
        VStack(spacing: 0) {
            // 顶栏
            HStack {
                Button {
                    model.closeBook()
                } label: {
                    Image(systemName: "chevron.left")
                }
                Spacer()
                Text(book.title)
                    .font(.headline)
                    .lineLimit(1)
                Spacer()
                Button { showCatalog = true } label: {
                    Image(systemName: "list.bullet")
                }
                Button { showSettings = true } label: {
                    Image(systemName: "textformat.size")
                }
            }
            .padding(.horizontal)
            .padding(.vertical, 8)
            .background(isDark ? Color(white: 0.15) : Color(.systemBackground))

            Divider()

            // 正文
            if let chapter = currentChapter {
                ScrollView {
                    VStack(alignment: .leading, spacing: 16) {
                        Text(chapter.title)
                            .font(.title2)
                            .bold()
                        Text(chapter.content)
                            .font(.system(size: fontSize))
                            .lineSpacing(fontSize * 0.6)
                            .textSelection(.enabled)
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .padding(20)
                    .foregroundColor(isDark ? Color(white: 0.85) : .primary)
                }
                .background(isDark ? Color(white: 0.1) : Color(.systemGroupedBackground))
            } else {
                // 章节尚未加载完成时显示加载状态。
                ProgressView("加载中…")
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                    .background(isDark ? Color(white: 0.1) : Color(.systemGroupedBackground))
            }

            // 底栏：上一章 / 下一章
            HStack {
                Button {
                    model.goToPrevious()
                } label: {
                    Label("上一章", systemImage: "chevron.left")
                }
                .disabled(model.currentIndex <= 0)

                Spacer()

                Text("\(model.currentIndex + 1)/\(model.chapters.count)")
                    .font(.subheadline)
                    .foregroundColor(.secondary)

                Spacer()

                Button {
                    model.goToNext()
                } label: {
                    Label("下一章", systemImage: "chevron.right")
                        .labelStyle(.titleAndIcon)
                }
                .disabled(model.currentIndex >= model.chapters.count - 1)
            }
            .padding(.horizontal)
            .padding(.top, 10)
            .padding(.bottom, 4)
            // 沉浸式底栏：背景（含毛玻璃）延伸到家区指示条后方，按钮内容仍避开安全区。
            .background(.bar)
            .ignoresSafeArea(edges: .bottom)
        }
        .sheet(isPresented: $showCatalog) {
            ReaderCatalogSheet(model: model)
                .presentationDetents([.medium, .large])
        }
        .sheet(isPresented: $showSettings) {
            ReaderSettingsSheet(
                fontSize: $fontSize,
                darkMode: $darkMode
            )
            .presentationDetents([.medium])
        }
    }
}

// MARK: - 目录

struct ReaderCatalogSheet: View {
    @ObservedObject var model: AppModel
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NavigationStack {
            List {
                ForEach(Array(model.chapters.enumerated()), id: \.element.id) { index, chapter in
                    HStack {
                        Text(chapter.title)
                            .foregroundColor(index == model.currentIndex ? .accentColor : .primary)
                            .fontWeight(index == model.currentIndex ? .bold : .regular)
                        Spacer()
                        if index == model.currentIndex {
                            Image(systemName: "checkmark")
                                .foregroundColor(.accentColor)
                        }
                    }
                    .contentShape(Rectangle())
                    .onTapGesture {
                        model.jumpTo(index: index)
                        dismiss()
                    }
                }
            }
            .navigationTitle("目录")
        }
    }
}

// MARK: - 阅读设置

struct ReaderSettingsSheet: View {
    @Binding var fontSize: Double
    @Binding var darkMode: Bool
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NavigationStack {
            Form {
                Section("字号") {
                    HStack {
                        Button("A-") {
                            fontSize = max(12, fontSize - 1)
                        }
                        .buttonStyle(.bordered)

                        Spacer()
                        Text("\(Int(fontSize))pt")
                            .foregroundColor(.secondary)

                        Button("A+") {
                            fontSize = min(28, fontSize + 1)
                        }
                        .buttonStyle(.bordered)
                    }
                }
                Section("主题") {
                    Toggle("夜间模式", isOn: $darkMode)
                }
            }
            .navigationTitle("阅读设置")
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) {
                    Button("完成") { dismiss() }
                }
            }
        }
    }
}

struct ContentView_Previews: PreviewProvider {
    static var previews: some View {
        ContentView()
    }
}
