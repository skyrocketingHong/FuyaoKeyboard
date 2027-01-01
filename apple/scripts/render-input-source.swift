// SPDX-License-Identifier: LGPL-2.1-or-later
// Run with xcrun swift apple/scripts/render-input-source.swift after changing the glyph.
import AppKit
import Foundation
import ImageIO
import UniformTypeIdentifiers

// Keep the input menu's wide keycap separate from the square application icon.
// Cut the system-font legend out of the mask so macOS supplies both colors.
let file = URL(filePath: #filePath).deletingLastPathComponent().deletingLastPathComponent()
    .appending(path: "macOS/InputMethod/InputSourceTemplate.tiff")
let output = NSMutableData()
let tiff = CGImageDestinationCreateWithData(output, UTType.tiff.identifier as CFString, 2, nil)!
let keycap = CGRect(x: 0, y: 0, width: 22, height: 16)
let font = NSFont.systemFont(ofSize: 12.5, weight: .bold) as CTFont
var letter = UniChar(0x46) // F
var glyph = CGGlyph()
guard CTFontGetGlyphsForCharacters(font, &letter, &glyph, 1),
      let legend = CTFontCreatePathForGlyph(font, glyph, nil) else { fatalError("Missing input source glyph.") }
let ink = legend.boundingBoxOfPath
for scale in [1, 2] {
    let context = CGContext(data: nil, width: Int(keycap.width) * scale, height: Int(keycap.height) * scale,
                            bitsPerComponent: 8, bytesPerRow: 0,
                            space: CGColorSpaceCreateDeviceRGB(), bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue)!
    context.scaleBy(x: CGFloat(scale), y: CGFloat(scale))
    context.addPath(CGPath(roundedRect: keycap, cornerWidth: 4.5, cornerHeight: 4.5, transform: nil))
    context.translateBy(x: keycap.midX - ink.midX, y: keycap.midY - ink.midY)
    context.addPath(legend)
    context.fillPath(using: .evenOdd)
    CGImageDestinationAddImage(tiff, context.makeImage()!, [
        kCGImagePropertyDPIWidth: 72 * scale, kCGImagePropertyDPIHeight: 72 * scale
    ] as CFDictionary)
}
guard CGImageDestinationFinalize(tiff) else { fatalError("Could not encode the input source icon.") }
try (output as Data).write(to: file, options: .atomic)
