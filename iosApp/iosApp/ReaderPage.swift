import SwiftUI
import WebKit

/// The same offline document is bundled into both apps. Only plain chapter text
/// and reading preferences cross this bridge.
struct ReaderPage: UIViewRepresentable {
    let chapterID: String
    let title: String
    let text: String
    let index: Int
    let total: Int
    let anchor: Int
    let dark: Bool
    let fontScale: Double
    let settings: String
    let controlsVisible: Bool
    let onEvent: ([String: Any]) -> Void
    let onReady: (WKWebView?) -> Void

    final class Coordinator: NSObject, WKScriptMessageHandler, WKNavigationDelegate {
        var parent: ReaderPage
        weak var web: WKWebView?
        var ready = false
        var lastChapter: (String, String, String, Int, Int)?
        var lastEnvironment: (String, Bool, Double)?
        var lastControls: Bool?

        init(_ parent: ReaderPage) { self.parent = parent }

        func userContentController(_ controller: WKUserContentController, didReceive message: WKScriptMessage) {
            guard message.frameInfo.isMainFrame, let event = message.body as? [String: Any] else { return }
            parent.onEvent(event)
        }

        func webView(_ webView: WKWebView, didFinish navigation: WKNavigation!) {
            ready = true
            parent.onReady(webView)
            update()
        }

        func webView(_ webView: WKWebView, decidePolicyFor action: WKNavigationAction,
                     decisionHandler: @escaping (WKNavigationActionPolicy) -> Void) {
            decisionHandler(action.navigationType == .other && action.request.url?.isFileURL == true ? .allow : .cancel)
        }

        func update() {
            guard ready, let web = web else { return }
            let state = parent
            if lastControls != state.controlsVisible {
                lastControls = state.controlsVisible
                web.callAsyncJavaScript("window.reader.setControls(visible)", arguments:["visible":state.controlsVisible],
                                        in:nil, in:.page, completionHandler:nil)
            }
            if lastEnvironment?.0 != state.settings || lastEnvironment?.1 != state.dark || lastEnvironment?.2 != state.fontScale {
                lastEnvironment = (state.settings, state.dark, state.fontScale)
                let values = ((try? JSONSerialization.jsonObject(with: Data(state.settings.utf8))) as? [String: Any]) ?? [:]
                let payload: [String: Any] = ["dark": state.dark, "scale": state.fontScale, "settings": values]
                web.callAsyncJavaScript("window.reader.setEnvironment(value)", arguments: ["value":payload], in:nil, in:.page, completionHandler:nil)
            }
            if lastChapter?.0 != state.chapterID || lastChapter?.1 != state.title || lastChapter?.2 != state.text
                || lastChapter?.3 != state.index || lastChapter?.4 != state.total {
                lastChapter = (state.chapterID,state.title,state.text,state.index,state.total)
                let payload: [String: Any] = ["id":state.chapterID, "title":state.title, "text":state.text,
                                             "index":state.index, "total":state.total, "anchor":state.anchor,
                                             "previous":state.index > 0, "next":state.index+1 < state.total]
                web.callAsyncJavaScript("window.reader.setChapter(value)", arguments:["value":payload], in:nil, in:.page, completionHandler:nil)
            }
        }
    }

    func makeCoordinator() -> Coordinator { Coordinator(self) }

    func makeUIView(context: Context) -> WKWebView {
        let configuration = WKWebViewConfiguration()
        configuration.userContentController.add(context.coordinator, name: "reader")
        let web = WKWebView(frame: .zero, configuration: configuration)
        web.isOpaque = false
        web.backgroundColor = .clear
        web.scrollView.backgroundColor = .clear
        web.scrollView.contentInsetAdjustmentBehavior = .never
        web.navigationDelegate = context.coordinator
        context.coordinator.web = web
        if let file = Bundle.main.url(forResource:"index", withExtension:"html", subdirectory:"reader") {
            web.loadFileURL(file, allowingReadAccessTo:file.deletingLastPathComponent())
        }
        return web
    }

    func updateUIView(_ web: WKWebView, context: Context) {
        context.coordinator.parent = self
        context.coordinator.update()
    }

    static func dismantleUIView(_ web: WKWebView, coordinator: Coordinator) {
        web.configuration.userContentController.removeScriptMessageHandler(forName:"reader")
        web.navigationDelegate = nil
        web.stopLoading()
    }
}
