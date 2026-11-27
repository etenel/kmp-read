import SwiftUI

@main
struct iOSApp: App {
    var body: some Scene {
        WindowGroup {
            ContentView()
        }
    }
}

struct ReaderLaunchView: View {
    let accent: Int
    let dark: Bool
    let onFinished: () -> Void
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var arrived = false
    @State private var opacity = 1.0
    private let ivory = Color(red: 0.965, green: 0.922, blue: 0.847)

    private func ink(_ base: Int, tint: Double) -> Color {
        func channel(_ shift: Int) -> Double {
            let from = Double((base >> shift) & 255), to = Double((accent >> shift) & 255)
            return (from + (to - from) * tint) / 255
        }
        return Color(red: channel(16), green: channel(8), blue: channel(0))
    }

    var body: some View {
        ZStack {
            LinearGradient(colors: [ink(0x101B1B, tint: dark ? 0.34 : 0.62),
                                    ink(0x0C1516, tint: dark ? 0.10 : 0.26)],
                           startPoint: .top, endPoint: .bottom)
            GeometryReader { geo in
                Canvas { ctx, size in
                    let w = size.width, h = size.height
                    for i in 0...6 {
                        let y = h * (0.83 + CGFloat(i) * 0.017)
                        let curve = Path { path in
                            path.move(to: CGPoint(x: -0.05 * w, y: y))
                            path.addCurve(to: CGPoint(x: 1.05 * w, y: y - h * (0.06 + CGFloat(i) * 0.009)),
                                          control1: CGPoint(x: 0.25 * w, y: y - h * 0.14),
                                          control2: CGPoint(x: 0.53 * w, y: y + h * 0.09))
                        }
                        ctx.stroke(curve, with: .color(ivory.opacity(0.11)), lineWidth: 1)
                    }
                }.offset(y: arrived ? 0 : geo.size.height * 0.045)
            }
            Image("MoonWindow").resizable().scaledToFit().frame(width: 96, height: 96)
                .scaleEffect(arrived ? 1 : 0.9).offset(y: arrived ? -20 : -10)
            Text("kmpRead").font(ReaderArtwork.heading(.title, size: 26)).tracking(1.3)
                .foregroundStyle(ivory).offset(y: arrived ? 59 : 65).opacity(arrived ? 1 : 0)
        }
        .ignoresSafeArea()
        .opacity(opacity)
        .accessibilityHidden(true)
        .task {
            if reduceMotion { onFinished(); return }
            withAnimation(.easeOut(duration: 0.65)) { arrived = true }
            do {
                try await Task.sleep(nanoseconds: 650_000_000)
                withAnimation(.easeOut(duration: 0.2)) { opacity = 0 }
                try await Task.sleep(nanoseconds: 200_000_000)
                onFinished()
            } catch { }
        }
    }
}
