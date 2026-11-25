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
    let paper: Color
    let ink: Color
    let accent: Color
    let dark: Bool
    let onFinished: () -> Void
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var progress: CGFloat = 0
    @State private var opacity = 1.0

    var body: some View {
        GeometryReader { geo in
            ZStack {
                paper
                LaunchBookArtwork(progress: progress, accent: accent, paper: paper, dark: dark)
                Text("kmpRead").font(.system(.largeTitle, design: .serif).weight(.semibold))
                    .foregroundStyle(ink)
                    .opacity(progress)
                    .position(x: geo.size.width / 2, y: geo.size.height / 2 + 76)
            }
        }
        .ignoresSafeArea()
        .opacity(opacity)
        .accessibilityHidden(true)
        .task {
            if reduceMotion { onFinished(); return }
            withAnimation(.easeInOut(duration: 0.56)) { progress = 1 }
            do {
                try await Task.sleep(nanoseconds: 560_000_000)
                withAnimation(.easeOut(duration: 0.21)) { opacity = 0 }
                try await Task.sleep(nanoseconds: 210_000_000)
                onFinished()
            } catch { }
        }
    }
}

private struct LaunchBookArtwork: View, Animatable {
    var progress: CGFloat
    var accent: Color
    var paper: Color
    var dark: Bool

    var animatableData: CGFloat {
        get { progress }
        set { progress = newValue }
    }

    var body: some View {
        Canvas { context, size in
            let unit = min(min(size.width, size.height) / 310, 1.7)
            let center = CGPoint(x: size.width * 0.5, y: size.height * 0.46)
            func point(_ x: CGFloat, _ y: CGFloat) -> CGPoint {
                CGPoint(x: center.x + x * unit, y: center.y + y * unit)
            }
            func circle(_ radius: CGFloat, at point: CGPoint) -> Path {
                let r = radius * unit
                return Path(ellipseIn: CGRect(x: point.x - r, y: point.y - r, width: 2 * r, height: 2 * r))
            }
            let radius = 30 + 82 * progress
            context.fill(circle(radius, at: center), with: .radialGradient(
                Gradient(colors: [accent.opacity(dark ? 0.19 : 0.15), accent.opacity(0)]),
                center: center, startRadius: 0, endRadius: radius * unit
            ))
            for ring in 0..<3 {
                let r = CGFloat(ring)
                context.stroke(circle(39 + r * 18 + 12 * progress, at: center),
                               with: .color(accent.opacity((0.14 - r * 0.035) * progress)), lineWidth: 0.6 * unit)
            }
            context.fill(circle(7.5, at: point(0, -12 - 26 * progress)), with: .color(accent.opacity(progress)))
            for side: CGFloat in [-1, 1] {
                let x = side * (0.24 + 0.76 * progress)
                let page = Path { p in
                    p.move(to: point(0, 24))
                    p.addCurve(to: point(49*x, 9), control1: point(15*x, 7), control2: point(32*x, 7))
                    p.addLine(to: point(49*x, -21))
                    p.addCurve(to: point(0, 0), control1: point(32*x, -24), control2: point(15*x, -15))
                    p.closeSubpath()
                }
                context.fill(page, with: .color(paper))
                context.fill(page, with: .color(accent.opacity(0.10)))
                context.stroke(page, with: .color(accent), style: StrokeStyle(lineWidth: 2*unit, lineCap: .round, lineJoin: .round))
                let lines = Path { p in
                    p.move(to: point(12*x, -2))
                    p.addQuadCurve(to: point(40*x, -11), control: point(28*x, -12))
                    p.move(to: point(12*x, 7))
                    p.addQuadCurve(to: point(40*x, -2), control: point(28*x, -3))
                }
                context.stroke(lines, with: .color(accent.opacity(0.48 * progress)),
                               style: StrokeStyle(lineWidth: unit, lineCap: .round))
            }
            let turn = sin(.pi * progress)
            let turningPage = Path { p in
                p.move(to: point(0, 24))
                p.addCurve(to: point(-35 + 70 * turn, -15 - 13 * turn), control1: point(-6, 7 - 18 * turn),
                           control2: point(-12 + 58 * turn, -8 - 17 * turn))
                p.addQuadCurve(to: point(0, 0), control: point(8, -27 - 10 * turn))
                p.closeSubpath()
            }
            context.fill(turningPage, with: .color(accent.opacity(max(0, 0.65 * turn))))
        }
    }
}
