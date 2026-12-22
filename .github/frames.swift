// Lays frames from the first seconds of a screen recording side by side in one picture.
// swift frames.swift in.mov out.png
import AVFoundation
import AppKit

let args = CommandLine.arguments
let asset = AVURLAsset(url: URL(fileURLWithPath: args[1]))
let gen = AVAssetImageGenerator(asset: asset)
gen.appliesPreferredTrackTransform = true
gen.requestedTimeToleranceBefore = .zero
gen.requestedTimeToleranceAfter = .zero
gen.maximumSize = CGSize(width: 300, height: 650)

// Find when the app's first screen appears: the recording starts before the launch.
let total = CMTimeGetSeconds(asset.duration)
func image(_ t: Double) -> CGImage? { try? gen.copyCGImage(at: CMTime(seconds: t, preferredTimescale: 600), actualTime: nil) }
func brightness(_ img: CGImage) -> Double {
    let rep = NSBitmapImageRep(cgImage: img)
    var sum = 0.0
    for y in stride(from: 0, to: rep.pixelsHigh, by: 20) {
        for x in stride(from: 0, to: rep.pixelsWide, by: 20) { sum += Double(rep.colorAt(x: x, y: y)?.brightnessComponent ?? 0) }
    }
    return sum
}
var start = 0.0
if let first = image(0) {
    let base = brightness(first)
    var t = 0.0
    while t < total, let img = image(t), abs(brightness(img) - base) < base * 0.02 { t += 0.05 }
    start = t
}
let times = [0.0, 0.12, 0.25, 0.4, 0.6, 0.85, 1.1, 1.6].map { start + $0 }.filter { $0 < total }
let frames = times.compactMap(image)
guard let w = frames.first?.width, let h = frames.first?.height else { exit(1) }
let out = NSImage(size: NSSize(width: w * frames.count, height: h))
out.lockFocus()
for (i, f) in frames.enumerated() { NSImage(cgImage: f, size: .zero).draw(in: NSRect(x: i * w, y: 0, width: w, height: h)) }
out.unlockFocus()
let png = NSBitmapImageRep(data: out.tiffRepresentation!)!.representation(using: .png, properties: [:])!
try! png.write(to: URL(fileURLWithPath: args[2]))
print("frames from \(start)s:", times.map { String(format: "%.2f", $0) }.joined(separator: " "))
