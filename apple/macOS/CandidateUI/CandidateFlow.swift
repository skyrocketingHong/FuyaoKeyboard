// SPDX-License-Identifier: LGPL-2.1-or-later
import Foundation

/// The compact strip uses natural text widths. The grid gives longer phrases
/// consecutive cells instead of clipping them to one column.
struct CandidateFlow {
    var frames = [CGRect]()
    var size = CGSize.zero
    var rowHeight: CGFloat
    var separators = [CGFloat]()

    init(items: [CGSize], headings: Set<Int>, style: CandidateStyle, expanded: Bool, width: CGFloat) {
        let inset = style[.inset]
        let gap = style[.gap]
        let widest = items.map(\.width).max() ?? 0
        let height = max(items.map(\.height).max() ?? 0, style[.rowHeight] - inset * 2)
        rowHeight = height + 2 * inset
        let vertical = !expanded && style.mode == .vertical
        let minimum = max(36, style[.wordSize] * 2 + 2 * style[.padding] +
                          (style.showNumbers ? style[.numberSize] + style[.numberGap] : 0))
        let available = max(minimum, width - 2 * inset - 8)
        let columns = max(1, min(Int(style[.columns]), Int((available + gap) / (minimum + gap))))
        let pitch = (available + gap) / CGFloat(columns)
        var row = 0
        var column = 0
        var x = inset
        var right: CGFloat = 0
        for (i, item) in items.enumerated() {
            var w = item.width
            if expanded {
                let span = headings.contains(i) ? columns : min(columns, max(1, Int(ceil((w + gap) / pitch))))
                if column + span > columns { row += 1; column = 0 }
                x = inset + CGFloat(column) * pitch
                column += span
                w = max(w, CGFloat(span) * pitch - gap)
            } else if vertical {
                row = i
                w = widest
            }
            let y = CGFloat(row) * rowHeight
            if row > 0, separators.last != y { separators.append(y) }
            frames.append(CGRect(x: x, y: y + inset, width: w, height: height))
            right = max(right, x + w)
            if !vertical && !expanded { x += w + gap }
        }
        size = CGSize(width: ceil(max(expanded ? width : 0, right + inset)),
                      height: ceil(CGFloat(row + 1) * rowHeight))
    }
}
