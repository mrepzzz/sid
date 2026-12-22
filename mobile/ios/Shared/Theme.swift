import CoreText
import SwiftUI
import UIKit

extension Color {
    static let ink = Color(red: 0x0B / 255, green: 0x0F / 255, blue: 0x14 / 255)
    static let navy = Color(red: 0x0B / 255, green: 0x1A / 255, blue: 0x5C / 255)
    static let royal = Color(red: 0x2F / 255, green: 0x5B / 255, blue: 0xFF / 255)
    static let lime = Color(red: 0xD4 / 255, green: 0xF5 / 255, blue: 0x3C / 255)
    static let dot = Color(red: 0xBE / 255, green: 0x0A / 255, blue: 0x6E / 255)
    static let paper = Color(red: 0xEC / 255, green: 0xEF / 255, blue: 0xFF / 255)
    static let muted = Color(red: 0x45 / 255, green: 0x4D / 255, blue: 0x6E / 255)
    static let lid = Color(red: 0x4A / 255, green: 0x70 / 255, blue: 0xFF / 255)

    init(hex: UInt32) {
        self.init(red: Double(hex >> 16 & 255) / 255, green: Double(hex >> 8 & 255) / 255, blue: Double(hex & 255) / 255)
    }
}

/// Bricolage Grotesque (SIL Open Font License, Fonts/OFL.txt) is a variable
/// font: each style picks its own weight, width and optical size.
enum SidFont {
    private static func tag(_ s: String) -> NSNumber {
        NSNumber(value: s.unicodeScalars.reduce(UInt32(0)) { $0 << 8 | $1.value })
    }

    private static let name = UIFont.fontNames(forFamilyName: "Bricolage Grotesque").first

    static func make(_ size: CGFloat, _ weight: CGFloat, width: CGFloat = 100, opsz: CGFloat = 14, tnum: Bool = false, relativeTo style: UIFont.TextStyle = .body) -> Font {
        let fallback = UIFont.systemFont(ofSize: size, weight: weight >= 700 ? .bold : weight >= 560 ? .semibold : .regular)
        var font = name.flatMap { UIFont(name: $0, size: size) } ?? fallback
        if name != nil {
            var attributes: [UIFontDescriptor.AttributeName: Any] = [
                UIFontDescriptor.AttributeName(rawValue: kCTFontVariationAttribute as String): [tag("wght"): weight, tag("wdth"): width, tag("opsz"): opsz],
            ]
            if tnum {
                attributes[.featureSettings] = [[UIFontDescriptor.FeatureKey.featureIdentifier: kNumberSpacingType, UIFontDescriptor.FeatureKey.typeIdentifier: kMonospacedNumbersSelector]]
            }
            font = UIFont(descriptor: font.fontDescriptor.addingAttributes(attributes), size: size)
        }
        return Font(UIFontMetrics(forTextStyle: style).scaledFont(for: font) as CTFont)
    }

    static let brand = make(52, 800, width: 92, opsz: 96, relativeTo: .largeTitle)
    static let display = make(34, 720, width: 88, opsz: 48, relativeTo: .largeTitle)
    static let heading = make(22, 680, width: 94, opsz: 24, relativeTo: .title2)
    static let lead = make(17, 560, opsz: 18, relativeTo: .headline)
    static let body = make(16, 420, relativeTo: .body)
    static let strong = make(16, 600, relativeTo: .body)
    static let small = make(13.5, 460, opsz: 12, relativeTo: .footnote)
    static let button = make(17, 640, width: 96, opsz: 18, relativeTo: .headline)
    static let pillName = make(20, 660, width: 94, opsz: 24, relativeTo: .title3)
    static let pillStatus = make(14.5, 480, relativeTo: .subheadline)
    static let digits = make(58, 780, width: 75, opsz: 72, tnum: true, relativeTo: .largeTitle)
    static let code = make(15, 560, width: 80, tnum: true, relativeTo: .callout)
}

extension Text {
    func style(_ font: Font, _ color: Color = .muted, tracking: CGFloat = 0) -> some View {
        self.font(font).tracking(tracking).foregroundColor(color).fixedSize(horizontal: false, vertical: true)
    }
}

/// The logo: Sid's pills drop into a stack, Sid opens its eyes, then the dot lands on the wordmark.
struct Logo: View {
    let subtitle: String
    var body: some View {
        HStack(alignment: .center, spacing: 12) {
            Sid().frame(width: 66, height: 66)
            VStack(alignment: .leading, spacing: 0) {
                Wordmark(delay: 0.82)
                Text(subtitle).style(SidFont.lead, .navy)
            }
        }
        .accessibilityElement(children: .combine)
    }
}

struct Wordmark: View {
    var delay: Double = 0
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var landed = false

    var body: some View {
        HStack(alignment: .lastTextBaseline, spacing: 3) {
            Text("sid").font(SidFont.brand).tracking(-1.6).foregroundColor(.ink)
            Rectangle().fill(Color.dot).frame(width: 9, height: 9)
                .rotationEffect(.degrees(landed ? 0 : 90))
                .offset(y: landed ? 0 : -46)
                .opacity(landed ? 1 : 0)
        }
        .accessibilityElement()
        .accessibilityLabel("SID")
        .onAppear {
            if reduceMotion { landed = true; return }
            withAnimation(.spring(response: 0.5, dampingFraction: 0.45).delay(delay)) { landed = true }
        }
    }
}

struct LimeButton: View {
    let title: String
    let action: () -> Void
    var body: some View {
        Button(action: action) {
            Text(title).font(SidFont.button).foregroundColor(.ink)
                .padding(.horizontal, 28).frame(minHeight: 54)
                .background(Capsule().fill(Color.lime))
                .contentShape(Capsule())
        }
        .buttonStyle(Squish())
    }
}

private struct Squish: ButtonStyle {
    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .scaleEffect(configuration.isPressed ? 0.96 : 1)
            .animation(.spring(response: 0.2, dampingFraction: 0.6), value: configuration.isPressed)
    }
}

/// A pill of the stack. A tucked pill sits under the next one, so it leaves room at the bottom.
struct Pill<Content: View>: View {
    static var overlap: CGFloat { 30 }
    let color: Color
    var tucked = false
    @ViewBuilder let content: () -> Content

    private var fill: LinearGradient {
        let stops: [Color]
        switch color {
        case .ink: stops = [Color(hex: 0x232B33), .ink, Color(hex: 0x020406)]
        case .navy: stops = [Color(hex: 0x21358A), .navy, Color(hex: 0x060F42)]
        case .royal: stops = [Color(hex: 0x4A70FF), .royal, Color(hex: 0x1D42DC)]
        default: stops = [color, color]
        }
        return LinearGradient(colors: stops, startPoint: .topLeading, endPoint: .bottomTrailing)
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 0, content: content)
            .foregroundColor(.white)
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(.leading, 28).padding(.trailing, 24)
            .padding(.top, 22).padding(.bottom, tucked ? 22 + Self.overlap : 22)
            .background(RoundedRectangle(cornerRadius: 34, style: .continuous).fill(fill))
            .shadow(color: Color.navy.opacity(0.2), radius: 13, y: -8)
    }
}

/// Pills tucked under each other, as on the computer: each one sits on top of the one before.
struct PillStack<Item: Identifiable, Row: View>: View {
    let items: [Item]
    @ViewBuilder let row: (Item, Bool) -> Row

    var body: some View {
        VStack(spacing: -Pill<EmptyView>.overlap) {
            ForEach(Array(items.enumerated()), id: \.element.id) { i, item in
                row(item, i < items.count - 1).zIndex(Double(i))
            }
        }
    }
}

struct PillRow: View {
    let name: String
    let status: String
    var body: some View {
        HStack(alignment: .firstTextBaseline, spacing: 12) {
            Text(name).font(SidFont.pillName).tracking(-0.3)
            Spacer(minLength: 0)
            Text(status).font(SidFont.pillStatus).opacity(0.8)
        }
    }
}

/// A white card for things that aren't rules.
struct Card<Content: View>: View {
    @ViewBuilder let content: () -> Content
    var body: some View {
        VStack(alignment: .leading, spacing: 8, content: content)
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(20)
            .background(RoundedRectangle(cornerRadius: 26, style: .continuous).fill(Color.white))
    }
}

/// The SID character: stacked pills with a face, as on the app icon. They drop in one by one and Sid blinks now and then.
struct Sid: View {
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var landed = 0
    @State private var open: CGFloat = 0

    var body: some View {
        GeometryReader { g in
            let k = min(g.size.width, g.size.height) / 840
            ZStack(alignment: .topLeading) {
                pill(0, 232, 230, 115, [Color(hex: 0x232B33), .ink], k)
                pill(1, 346, 230, 115, [Color(hex: 0x21358A), .navy], k)
                pill(2, 460, 332, 150, [Color(hex: 0x5A7DFF), .royal, Color(hex: 0x1D42DC)], k)
                face(k)
                    .offset(y: landed >= 3 ? 0 : -520 * k)
                    .opacity(landed >= 3 ? 1 : 0)
            }
            .frame(width: 840 * k, height: 840 * k, alignment: .topLeading)
        }
        .aspectRatio(1, contentMode: .fit)
        .accessibilityElement()
        .accessibilityLabel("Sid")
        .task { await play() }
    }

    private func pill(_ i: Int, _ y: CGFloat, _ h: CGFloat, _ r: CGFloat, _ stops: [Color], _ k: CGFloat) -> some View {
        RoundedRectangle(cornerRadius: r * k, style: .continuous)
            .fill(LinearGradient(colors: stops, startPoint: .topLeading, endPoint: .bottomTrailing))
            .frame(width: 644 * k, height: h * k)
            .offset(x: (190 - 92) * k, y: (y - 140) * k + (landed > i ? 0 : -520 * k))
            .opacity(landed > i ? 1 : 0)
    }

    private func face(_ k: CGFloat) -> some View {
        ZStack(alignment: .topLeading) {
            eye(cx: 412, px: 420, k)
            eye(cx: 612, px: 604, k)
            ForEach([330.0, 694.0], id: \.self) { x in
                Ellipse().fill(Color.dot.opacity(0.35))
                    .frame(width: 60 * k, height: 36 * k)
                    .offset(x: (x - 30 - 92) * k, y: (680 - 140) * k)
            }
            Path { p in
                p.move(to: CGPoint(x: (472 - 92) * k, y: (706 - 140) * k))
                p.addQuadCurve(to: CGPoint(x: (552 - 92) * k, y: (706 - 140) * k), control: CGPoint(x: (512 - 92) * k, y: (740 - 140) * k))
            }
            .stroke(Color.lime, style: StrokeStyle(lineWidth: 22 * k, lineCap: .round))
        }
    }

    private func eye(cx: CGFloat, px: CGFloat, _ k: CGFloat) -> some View {
        ZStack(alignment: .topLeading) {
            Circle().fill(Color.white).frame(width: 124 * k, height: 124 * k)
            Circle().fill(Color.ink).frame(width: 68 * k, height: 68 * k).offset(x: (px - cx + 62 - 34) * k, y: (10 + 62 - 34) * k)
            Circle().fill(Color.white).frame(width: 22 * k, height: 22 * k).offset(x: (px - cx + 12 + 62 - 11) * k, y: (-4 + 62 - 11) * k)
            // The lid closes from the top.
            Rectangle().fill(Color.lid).frame(width: 124 * k, height: 124 * k * (1 - open))
        }
        .frame(width: 124 * k, height: 124 * k, alignment: .topLeading)
        .clipShape(Circle())
        .offset(x: (cx - 62 - 92) * k, y: (612 - 62 - 140) * k)
    }

    private func play() async {
        if reduceMotion { landed = 3; open = 1; return }
        for i in 1...3 {
            withAnimation(.spring(response: 0.55, dampingFraction: 0.55)) { landed = i }
            try? await Task.sleep(nanoseconds: 110_000_000)
        }
        try? await Task.sleep(nanoseconds: 340_000_000)
        withAnimation(.easeOut(duration: 0.22)) { open = 1 }
        while !Task.isCancelled {
            try? await Task.sleep(nanoseconds: UInt64.random(in: 2_600_000_000...5_200_000_000))
            withAnimation(.linear(duration: 0.07)) { open = 0.05 }
            try? await Task.sleep(nanoseconds: 90_000_000)
            withAnimation(.easeOut(duration: 0.12)) { open = 1 }
        }
    }
}
