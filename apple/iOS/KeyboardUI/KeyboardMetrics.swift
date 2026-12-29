// SPDX-License-Identifier: LGPL-2.1-or-later
import CoreGraphics
import Foundation

/// The extension and the settings preview use the same available-width rules.
/// A floating iPad keyboard has compact width even on a large display.
struct KeyboardMetrics {
    let wide: Bool
    let landscape: Bool
    let bar: CGFloat
    let secondary: CGFloat
    let body: CGFloat

    init(width: CGFloat, pad: Bool, compactHeight: Bool, split: Bool, secondBar: Bool = false) {
        wide = pad && width >= 600
        landscape = compactHeight && !wide
        bar = landscape ? 36 : 44
        secondary = secondBar ? (landscape ? 34 : 42) : 0
        body = wide ? (split ? 276 : 300) : landscape ? 164 : 216
    }

    var height: CGFloat { bar + secondary + body }

    static func halves(width: CGFloat, gapPercent: Int, biasPercent: Int) -> (left: CGFloat, gap: CGFloat) {
        // Preserve space for seven keys per hand before allocating a center gap.
        let minimum = min(width / 2, 7 * 34)
        let gap = min(width - 2 * minimum, width * CGFloat(gapPercent) / 100)
        let available = width - gap
        return (min(available - minimum, max(minimum, available * CGFloat(biasPercent) / 100)), gap)
    }
}

struct ChoiceLayout {
    let columns: Int
    let cell: CGSize
    let frame: CGRect

    init(count: Int, anchor: CGRect, in area: CGRect) {
        columns = max(1, min(count, Int(area.width / 34)))
        let rows = max(1, (count + columns - 1) / columns)
        let above = anchor.minY - area.minY
        let below = area.maxY - anchor.maxY
        let ideal: CGFloat = count == 1 ? 48 : 42
        // The first row can borrow the toolbar, but nothing can extend beyond
        // the input view. Choose the other side when multiple rows need it.
        let onTop = above >= min(36, ideal) * CGFloat(rows) || above >= below
        let room = onTop ? above : below
        let available = room >= 28 * CGFloat(rows) ? room : area.height
        let width = min(area.width / CGFloat(columns), count == 1 ? 50 : 44)
        let height = min(ideal, available / CGFloat(rows))
        cell = CGSize(width: width, height: height)
        let w = width * CGFloat(columns), h = height * CGFloat(rows)
        let x = max(area.minX, min(area.maxX - w, anchor.midX - w / 2))
        let y = onTop ? anchor.minY - h : anchor.maxY
        frame = CGRect(x: x, y: max(area.minY, min(area.maxY - h, y)), width: w, height: h)
    }

    func slot(_ index: Int) -> CGRect {
        CGRect(x: CGFloat(index % columns) * cell.width, y: CGFloat(index / columns) * cell.height,
               width: cell.width, height: cell.height)
    }
}
