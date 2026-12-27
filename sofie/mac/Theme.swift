import AppKit
import CoreText
import SwiftUI

/// SwiftUI's state. By this name it builds with the Command Line Tools alone:
/// in newer SDKs `@State` itself is a macro that comes only with Xcode.
typealias Local<Value> = SwiftUI.State<Value>

extension Color {
    init(hex: UInt32) {
        self.init(red: Double(hex >> 16 & 255) / 255, green: Double(hex >> 8 & 255) / 255, blue: Double(hex & 255) / 255)
    }
    static let ink = Color(hex: 0x0B0F14)
    static let navy = Color(hex: 0x0B1A5C)
    static let royal = Color(hex: 0x2F5BFF)
    static let lime = Color(hex: 0xD4F53C)
    static let dot = Color(hex: 0xBE0A6E)
    static let paper = Color(hex: 0xECEFFF)
    static let muted = Color(hex: 0x454D6E)
}

/// Bricolage Grotesque, as in SID's phone apps: each style picks its own weight, width and optical size.
enum Face {
    private static let base: CGFont? = {
        guard let url = Bundle.main.url(forResource: "BricolageGrotesque", withExtension: "ttf"), let data = CGDataProvider(url: url as CFURL) else { return nil }
        return CGFont(data)
    }()

    private static func tag(_ s: String) -> NSNumber {
        NSNumber(value: s.unicodeScalars.reduce(UInt32(0)) { $0 << 8 | $1.value })
    }

    static func native(_ size: CGFloat, _ weight: CGFloat, width: CGFloat = 100, opsz: CGFloat = 14) -> NSFont {
        guard let base else { return .systemFont(ofSize: size, weight: weight >= 650 ? .bold : .regular) }
        let v = [tag("wght"): weight, tag("wdth"): width, tag("opsz"): opsz] as CFDictionary
        let d = CTFontDescriptorCreateWithAttributes([kCTFontVariationAttribute: v] as CFDictionary)
        return CTFontCreateWithGraphicsFont(base, size, nil, d) as NSFont
    }

    static func make(_ size: CGFloat, _ weight: CGFloat, width: CGFloat = 100, opsz: CGFloat = 14) -> Font {
        Font(native(size, weight, width: width, opsz: opsz) as CTFont)
    }

    static func title(_ size: CGFloat) -> NSFont { native(size, 720, width: 88, opsz: 48) }
    static let brand = make(34, 800, width: 92, opsz: 96)
    static let heading = make(19, 680, width: 94, opsz: 24)
    static let body = make(14, 440)
    static let strong = make(14, 620)
    static let small = make(12.5, 470, opsz: 12)
    static let button = make(16, 660, width: 96, opsz: 18)
}

/// Sofie: a magenta pill on a royal one, as on the phone.
struct SofieFace: View {
    var asleep = false
    @Environment(\.accessibilityReduceMotion) private var still
    @Local private var breath = false

    var body: some View {
        GeometryReader { g in
            let k = g.size.width / 644
            ZStack(alignment: .topLeading) {
                RoundedRectangle(cornerRadius: 115 * k)
                    .fill(LinearGradient(colors: [Color(hex: 0x5A7DFF), .royal, Color(hex: 0x1D42DC)], startPoint: .topLeading, endPoint: .bottomTrailing))
                    .frame(width: 644 * k, height: 230 * k).offset(y: 262 * k)
                ZStack(alignment: .topLeading) {
                    RoundedRectangle(cornerRadius: 150 * k)
                        .fill(LinearGradient(colors: [Color(hex: 0xE03A93), .dot, Color(hex: 0x93064F)], startPoint: .topLeading, endPoint: .bottomTrailing))
                        .frame(width: 644 * k, height: 364 * k)
                    ForEach([222.0, 422.0], id: \.self) { x in
                        if asleep {
                            curve(x, 162, 60, 56, k).stroke(.white, style: StrokeStyle(lineWidth: 26 * k, lineCap: .round))
                        } else {
                            Circle().fill(.white).frame(width: 124 * k, height: 124 * k).offset(x: (x - 62) * k, y: 108 * k)
                            Circle().fill(Color.ink).frame(width: 68 * k, height: 68 * k).offset(x: (x - 34) * k, y: 146 * k)
                            Circle().fill(.white).frame(width: 22 * k, height: 22 * k).offset(x: (x + 1) * k, y: 155 * k)
                        }
                    }
                    curve(322, 266, 40, 34, k).stroke(Color.lime, style: StrokeStyle(lineWidth: 22 * k, lineCap: .round))
                }
                .offset(y: breath ? 14 * k : 0)
            }
        }
        .aspectRatio(644 / 492, contentMode: .fit)
        .accessibilityHidden(true)
        .onAppear {
            guard !still else { return }
            withAnimation(.easeInOut(duration: 2.4).repeatForever(autoreverses: true)) { breath = true }
        }
    }

    private func curve(_ x: CGFloat, _ y: CGFloat, _ half: CGFloat, _ drop: CGFloat, _ k: CGFloat) -> Path {
        Path { p in
            p.move(to: CGPoint(x: (x - half) * k, y: y * k))
            p.addQuadCurve(to: CGPoint(x: (x + half) * k, y: y * k), control: CGPoint(x: x * k, y: (y + drop) * k))
        }
    }
}

struct LimeButton: ButtonStyle {
    @Environment(\.isEnabled) private var on
    func makeBody(configuration: Configuration) -> some View {
        configuration.label.font(Face.button).foregroundColor(.ink)
            .frame(maxWidth: .infinity, minHeight: 46)
            .background(Capsule().fill(Color.lime))
            .opacity(on ? 1 : 0.45)
            .scaleEffect(configuration.isPressed ? 0.98 : 1)
            .contentShape(Capsule())
    }
}
