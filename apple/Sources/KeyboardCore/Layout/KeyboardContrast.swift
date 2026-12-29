// SPDX-License-Identifier: LGPL-2.1-or-later
import CoreGraphics

/// Pick the higher WCAG contrast for a resolved, opaque key or selection fill.
/// System accent colors can be bright enough that white text loses contrast.
public enum KeyboardContrast {
    private static let linear = CGColorSpace(name: CGColorSpace.linearSRGB)

    public static func useBlack(on background: CGColor) -> Bool {
        guard let linear, let rgb = background.converted(to: linear, intent: .relativeColorimetric,
                                                         options: nil)?.components, rgb.count >= 3 else { return false }
        let luminance = 0.2126 * rgb[0] + 0.7152 * rgb[1] + 0.0722 * rgb[2]
        let black = (luminance + 0.05) / 0.05
        let white = 1.05 / (luminance + 0.05)
        return black >= white
    }
}
