// SPDX-License-Identifier: LGPL-2.1-or-later
import Foundation
import CoreGraphics

enum CandidateLayout {
    /// AppKit uses global screen coordinates. Prefer the space below the caret,
    /// then the space above it. Scroll the content if neither side fits.
    static func frame(fitting size: CGSize, at caret: CGRect, in visible: CGRect) -> CGRect {
        let safe = visible.insetBy(dx: 6, dy: 6)
        let width = min(safe.width, max(46, ceil(size.width)))
        let height = max(38, ceil(size.height))
        let below = min(safe.height, max(0, caret.minY - 4 - safe.minY))
        let above = min(safe.height, max(0, safe.maxY - caret.maxY - 4))
        let preferBelow = below >= height || below >= above
        let available = max(38, preferBelow ? below : above)
        let h = min(height, min(available, safe.height))
        let x = min(max(safe.minX, floor(caret.minX)), safe.maxX - width)
        let y = preferBelow ? floor(caret.minY - h - 4) : ceil(caret.maxY + 4)
        return CGRect(x: x, y: min(max(y, safe.minY), safe.maxY - h), width: width, height: h)
    }
}
