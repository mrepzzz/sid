import SwiftUI

extension Color {
    static let ink = Color(red: 0x0B / 255, green: 0x0F / 255, blue: 0x14 / 255)
    static let navy = Color(red: 0x0B / 255, green: 0x1A / 255, blue: 0x5C / 255)
    static let royal = Color(red: 0x2F / 255, green: 0x5B / 255, blue: 0xFF / 255)
    static let lime = Color(red: 0xD4 / 255, green: 0xF5 / 255, blue: 0x3C / 255)
    static let dot = Color(red: 0xBE / 255, green: 0x0A / 255, blue: 0x6E / 255)
    static let paper = Color(red: 0xEC / 255, green: 0xEF / 255, blue: 0xFF / 255)
    static let muted = Color(red: 0x4A / 255, green: 0x51 / 255, blue: 0x70 / 255)
}

struct Wordmark: View {
    var body: some View {
        HStack(alignment: .lastTextBaseline, spacing: 2) {
            Text("sid").font(.system(size: 46, weight: .heavy)).tracking(-2.5).foregroundColor(.ink)
            Rectangle().fill(Color.dot).frame(width: 7, height: 7)
        }
        .accessibilityElement()
        .accessibilityLabel("SID")
    }
}

struct LimeButton: View {
    let title: String
    let action: () -> Void
    var body: some View {
        Button(action: action) {
            Text(title).font(.system(size: 16, weight: .semibold)).foregroundColor(.ink)
                .padding(.horizontal, 26).frame(minHeight: 52)
                .background(Capsule().fill(Color.lime))
        }
    }
}

/// The SID character: stacked pills with a face, as on the app icon.
struct Sid: View {
    var body: some View {
        Canvas { ctx, size in
            let k = min(size.width, size.height) / 840
            func r(_ x: CGFloat, _ y: CGFloat, _ w: CGFloat, _ h: CGFloat) -> CGRect {
                CGRect(x: (x - 92) * k, y: (y - 140) * k, width: w * k, height: h * k)
            }
            func pill(_ rect: CGRect, _ radius: CGFloat, _ c: Color) {
                ctx.fill(Path(roundedRect: rect, cornerRadius: radius * k), with: .color(c))
            }
            func dot(_ x: CGFloat, _ y: CGFloat, _ radius: CGFloat, _ c: Color) {
                ctx.fill(Path(ellipseIn: r(x - radius, y - radius, radius * 2, radius * 2)), with: .color(c))
            }
            pill(r(190, 232, 644, 230), 115, .ink)
            pill(r(190, 346, 644, 230), 115, .navy)
            pill(r(190, 460, 644, 332), 150, .royal)
            dot(412, 612, 62, .white); dot(612, 612, 62, .white)
            dot(420, 622, 34, .ink); dot(604, 622, 34, .ink)
            var smile = Path()
            smile.move(to: CGPoint(x: (472 - 92) * k, y: (706 - 140) * k))
            smile.addQuadCurve(to: CGPoint(x: (552 - 92) * k, y: (706 - 140) * k), control: CGPoint(x: (512 - 92) * k, y: (740 - 140) * k))
            ctx.stroke(smile, with: .color(.lime), style: StrokeStyle(lineWidth: 22 * k, lineCap: .round))
        }
        .accessibilityLabel("Sid")
    }
}

