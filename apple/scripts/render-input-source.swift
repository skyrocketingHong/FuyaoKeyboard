// SPDX-License-Identifier: LGPL-2.1-or-later
// Run with xcrun swift apple/scripts/render-input-source.swift after changing the glyph.
import CoreGraphics
import Foundation
import ImageIO
import UniformTypeIdentifiers

// TIS reads the input source independently of the application icon. Fit the
// keycap, F legend and tactile bar to whole pixels even at menu-bar size.
let file = URL(filePath: #filePath).deletingLastPathComponent().deletingLastPathComponent()
    .appending(path: "macOS/InputMethod/InputSourceTemplate.tiff")
let output = NSMutableData()
let tiff = CGImageDestinationCreateWithData(output, UTType.tiff.identifier as CFString, 2, nil)!
for scale in [1, 2] {
    let size = 16 * scale
    let context = CGContext(data: nil, width: size, height: size, bitsPerComponent: 8, bytesPerRow: 0,
                            space: CGColorSpaceCreateDeviceRGB(), bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue)!
    context.scaleBy(x: CGFloat(scale), y: CGFloat(scale))
    context.addPath(CGPath(roundedRect: CGRect(x: 0, y: 0, width: 16, height: 16),
                           cornerWidth: 4, cornerHeight: 4, transform: nil))
    context.move(to: CGPoint(x: 4, y: 5))
    for (x, y) in [(4, 14), (12, 14), (12, 12), (6, 12), (6, 10), (11, 10), (11, 8), (6, 8), (6, 5)] {
        context.addLine(to: CGPoint(x: x, y: y))
    }
    context.closePath()
    context.addPath(CGPath(roundedRect: CGRect(x: 5, y: 2, width: 6, height: 1.5),
                           cornerWidth: 0.75, cornerHeight: 0.75, transform: nil))
    context.fillPath(using: .evenOdd)
    CGImageDestinationAddImage(tiff, context.makeImage()!, [
        kCGImagePropertyDPIWidth: 72 * scale, kCGImagePropertyDPIHeight: 72 * scale
    ] as CFDictionary)
}
guard CGImageDestinationFinalize(tiff) else { fatalError("Could not encode the input source icon.") }
try (output as Data).write(to: file, options: .atomic)
