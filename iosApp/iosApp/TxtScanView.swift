import CoreFoundation
import Foundation
import SwiftUI
import shared

private struct TxtCandidate: Identifiable {
    let url: URL
    let path: String
    var id: URL { url }
}

private struct TxtFolderResult {
    var files: [TxtCandidate] = []
    var errors: [String] = []
}

private func withFileAccess<T>(_ url: URL, _ operation: () throws -> T) rethrows -> T {
    let granted = url.startAccessingSecurityScopedResource()
    defer { if granted { url.stopAccessingSecurityScopedResource() } }
    return try operation()
}

private func fileWork<T>(_ operation: @escaping @Sendable () throws -> T) async throws -> T {
    let worker = Task.detached(priority: .utility, operation: operation)
    return try await withTaskCancellationHandler(operation: { try await worker.value }, onCancel: { worker.cancel() })
}

private func scanTxt(_ root: URL) async throws -> TxtFolderResult {
    try await fileWork {
        try withFileAccess(root) {
            var result = TxtFolderResult()
            let keys: [URLResourceKey] = [.isRegularFileKey, .isSymbolicLinkKey]
            guard let entries = FileManager.default.enumerator(
                at: root, includingPropertiesForKeys: keys, options: [.skipsPackageDescendants],
                errorHandler: { url, error in
                    result.errors.append("\(url.lastPathComponent)：\(error.localizedDescription)")
                    return true
                }
            ) else { throw CocoaError(.fileReadNoPermission) }
            for case let url as URL in entries {
                try Task.checkCancellation()
                guard url.pathExtension.caseInsensitiveCompare("txt") == .orderedSame else { continue }
                do {
                    let props = try url.resourceValues(forKeys: Set(keys))
                    guard props.isRegularFile == true, props.isSymbolicLink != true else { continue }
                    let path = url.pathComponents.suffix(entries.level).joined(separator: "/")
                    result.files.append(TxtCandidate(url: url, path: path))
                } catch { result.errors.append("\(url.lastPathComponent)：\(error.localizedDescription)") }
            }
            result.files.sort { $0.path.localizedStandardCompare($1.path) == .orderedAscending }
            return result
        }
    }
}

private func readTxt(_ url: URL, in folder: URL?) async throws -> String {
    try await fileWork {
        try withFileAccess(folder ?? url) {
            try Task.checkCancellation()
            var error: NSError?
            var result: Result<Data, Error>?
            NSFileCoordinator().coordinate(readingItemAt: url, options: [], error: &error) { readable in
                result = Result { try Data(contentsOf: readable, options: .mappedIfSafe) }
            }
            if let error { throw error }
            guard let result else { throw CocoaError(.fileReadUnknown) }
            let data = try result.get()
            try Task.checkCancellation()
            let text: String?
            if data.starts(with: [0xef, 0xbb, 0xbf]) {
                text = String(data: data.dropFirst(3), encoding: .utf8)
            } else if data.starts(with: [0xff, 0xfe]) {
                text = String(data: data.dropFirst(2), encoding: .utf16LittleEndian)
            } else if data.starts(with: [0xfe, 0xff]) {
                text = String(data: data.dropFirst(2), encoding: .utf16BigEndian)
            } else {
                let gb = CFStringConvertEncodingToNSStringEncoding(CFStringEncoding(CFStringEncodings.GB_18030_2000.rawValue))
                text = String(data: data, encoding: .utf8) ?? String(data: data, encoding: String.Encoding(rawValue: gb))
            }
            guard let text else { throw CocoaError(.fileReadInapplicableStringEncoding) }
            return text
        }
    }
}

extension AppModel {
    func reportTxtPicker(_ error: Error) {
        if (error as? CocoaError)?.code != .userCancelled { txtImportNotice = error.localizedDescription }
    }

    @MainActor
    fileprivate func importTxtFile(_ url: URL, in folder: URL?) async throws -> Bool {
        if url.pathExtension.lowercased() == "epub" {
            let base64 = try await Task.detached {
                let granted = url.startAccessingSecurityScopedResource()
                defer { if granted { url.stopAccessingSecurityScopedResource() } }
                let data = try Data(contentsOf: url)
                guard data.count <= 80 * 1024 * 1024 else { throw NSError(domain: "Epub", code: 1, userInfo: [NSLocalizedDescriptionKey: "EPUB 超过 80MB"]) }
                return data.base64EncodedString()
            }.value
            return try await withCheckedThrowingContinuation { continuation in
                store.importEpub(base64: base64, fileName: url.deletingPathExtension().lastPathComponent) { added, error in
                    if let error { continuation.resume(throwing: NSError(domain: "Epub", code: 1, userInfo: [NSLocalizedDescriptionKey: error])) }
                    else { continuation.resume(returning: added.boolValue) }
                }
            }
        }
        let content = try await readTxt(url, in: folder)
        try Task.checkCancellation()
        let name = url.deletingPathExtension().lastPathComponent
        return try await withCheckedThrowingContinuation { continuation in
            store.importTxtFile(content: content, fileName: name) { added, error in
                if let error {
                    continuation.resume(throwing: NSError(domain: "TxtImport", code: 1,
                                                         userInfo: [NSLocalizedDescriptionKey: error]))
                } else { continuation.resume(returning: added.boolValue) }
            }
        }
    }

    func importTxt(url: URL) {
        Task { @MainActor in
            do { txtImportNotice = try await importTxtFile(url, in: nil) ? "已导入书架" : "书架中已有此文件" }
            catch { reportTxtPicker(error) }
        }
    }
}

extension View {
    func txtImportNotice(_ model: AppModel) -> some View {
        alert("本地书籍", isPresented: Binding(get: { model.txtImportNotice != nil },
                                           set: { if !$0 { model.txtImportNotice = nil } })) {
            Button("好") { model.txtImportNotice = nil }
        } message: { Text(model.txtImportNotice ?? "") }
    }
}

struct TxtScanView: View {
    @ObservedObject var model: AppModel
    @State private var folder: URL?
    @State private var files: [TxtCandidate] = []
    @State private var selection = Set<URL>()
    @State private var errors: [String] = []
    @State private var status = ""
    @State private var work: Task<Void, Never>?

    var body: some View {
        List {
            Section {
                Button("选择文件夹") {
                    model.txtScanFolder = nil
                    model.showFileImporter = true
                }.disabled(work != nil)
                if work != nil { Button("取消", role: .cancel) { work?.cancel() } }
                if !status.isEmpty { Text(status) }
            }
            if !files.isEmpty {
                Section {
                    Button(selection.count == files.count ? "全不选" : "全选") {
                        selection = selection.count == files.count ? [] : Set(files.map(\.url))
                    }.disabled(work != nil)
                    Button("导入所选（\(selection.count)）", action: importSelection)
                        .disabled(work != nil || selection.isEmpty)
                }
            }
            ForEach(Array(errors.enumerated()), id: \.offset) { _, error in Text(error).foregroundColor(.red) }
            ForEach(files) { file in
                Button {
                    if selection.contains(file.url) { selection.remove(file.url) } else { selection.insert(file.url) }
                } label: {
                    Label(file.path, systemImage: selection.contains(file.url) ? "checkmark.circle.fill" : "circle")
                }.disabled(work != nil)
            }
        }
        .navigationTitle("扫描 TXT")
        .onChange(of: model.txtScanFolder) { root in
            if let root { startScan(root) }
        }
        .onDisappear { work?.cancel() }
    }

    private func startScan(_ root: URL) {
        folder = root
        files = []
        selection = []
        errors = []
        status = "正在扫描…"
        work = Task { @MainActor in
            defer { work = nil }
            do {
                let result = try await scanTxt(root)
                files = result.files
                selection = Set(files.map(\.url))
                errors = result.errors
                status = files.isEmpty ? "未找到 TXT 文件" : "找到 \(files.count) 个 TXT 文件"
            } catch is CancellationError { status = "已取消扫描" }
            catch { status = error.localizedDescription }
        }
    }

    private func importSelection() {
        let batch = files.filter { selection.contains($0.url) }
        work = Task { @MainActor in
            defer { work = nil }
            var added = 0, skipped = 0, failed = 0
            for (index, file) in batch.enumerated() {
                if Task.isCancelled { break }
                status = "正在导入 \(index + 1)/\(batch.count)"
                do {
                    if try await model.importTxtFile(file.url, in: folder) { added += 1 } else { skipped += 1 }
                    selection.remove(file.url)
                } catch is CancellationError { break }
                catch { failed += 1; errors.append("\(file.path)：\(error.localizedDescription)") }
            }
            status = (Task.isCancelled ? "已取消，" : "") + "已导入 \(added)，已跳过 \(skipped)，失败 \(failed)"
        }
    }
}
