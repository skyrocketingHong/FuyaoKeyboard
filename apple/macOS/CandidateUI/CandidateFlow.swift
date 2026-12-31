// SPDX-License-Identifier: LGPL-2.1-or-later
import Foundation

/// Keep a fixed word count per row, but let each phrase use its own text width.
/// Group labels occupy a leading column beside the first row of each group.
struct CandidateFlow {
    var frames = [CGRect]()
    var size = CGSize.zero
    let rowHeight: CGFloat
    let groupWidth: CGFloat
    var separators = [CGFloat]()

    func height(forRows count: Int) -> CGFloat {
        count > 0 && count <= separators.count ? separators[count - 1] : size.height
    }

    /// Size only the compact page. Loading more rows must never widen an open grid.
    static func preferredWidth(items: [CGSize], headings: Set<Int>, style: CandidateStyle,
                               singleColumn: Bool, disclosure: CGFloat) -> CGFloat {
        // A post-commit suggestion has no number, disclosure or trailing slots.
        if singleColumn, let item = items.first {
            return max(46, ceil(item.width + 2 * style[.inset]))
        }
        let vertical = style.mode == .vertical
        let columns = vertical ? 1 : Int(style[.columns])
        let first = items.indices.lazy.filter { !headings.contains($0) }.prefix(vertical ? Int(style[.rows]) : columns)
        let widths = first.map { max(style.minimumCellWidth, items[$0].width) }
        let required = columns == 1 ? widths.max() ?? 0 : widths.reduce(0, +) +
            CGFloat(columns - widths.count) * style.minimumCellWidth + CGFloat(columns - 1) * style[.gap]
        return max(style.windowWidth, ceil(required + 2 * style[.inset] + disclosure))
    }

    init(items: [CGSize], headings: Set<Int>, style: CandidateStyle, expanded: Bool, width: CGFloat,
         singleColumn: Bool = false, components: Bool = false, disclosure: CGFloat = 0,
         wrappedHeight: (_ index: Int, _ width: CGFloat) -> CGFloat = { _, _ in 0 }) {
        let width = max(0, width - disclosure)
        let inset = min(style[.inset], width / 4)
        rowHeight = ceil(max((items.map(\.height).max() ?? 0) + 2 * inset, style[.rowHeight]))
        groupWidth = headings.isEmpty ? 0 : min(width / 3, max(28, ceil(style[.noteSize] * 2 + 6)))
        let available = max(0, width - 2 * inset - groupWidth)
        let requested = singleColumn || (!expanded && style.mode == .vertical) ? 1 : (components ? 2 : Int(style[.columns]))
        let minimum = style.minimumCellWidth
        let capacity = Int((available + disclosure - CandidateStyle.disclosureWidth) / minimum)
        let columns = max(1, min(requested, capacity))
        let freeWidth = max(0, available - CGFloat(columns) * minimum)
        let maximumGap = columns > 1 ? min(style[.gap], freeWidth / CGFloat(columns - 1)) : 0
        let compact = style.mode == .compact && !expanded && !singleColumn
        var y: CGFloat = 0
        var start = 0
        while start < items.count {
            if headings.contains(start) {
                let height = min(rowHeight, items[start].height)
                frames.append(CGRect(x: 0, y: y + (rowHeight - height) / 2, width: groupWidth, height: height))
                start += 1
                if start == items.count || headings.contains(start) {
                    y += rowHeight
                    if start < items.count { separators.append(y) }
                }
                continue
            }
            var end = start + 1
            while end < items.count, end - start < columns, !headings.contains(end) { end += 1 }
            let range = start..<end
            let extra = range.map { max(0, items[$0].width - minimum) }
            let total = extra.reduce(0, +)
            let gap = total > freeWidth ? min(2, maximumGap) : maximumGap
            let budget = freeWidth - CGFloat(columns - 1) * gap
            // Use the padding before breaking a short word. Give longer
            // phrases a proportional share of the remaining space.
            let reserve = min(budget / CGFloat(columns), style[.wordSize])
            let padding = max(0, 2 * style[.padding] - 3)
            let bases = extra.map { min(reserve, max(0, $0 - padding)) }
            let reserved = bases.reduce(0, +)
            let scale = total > budget && total > reserved ? max(0, budget - reserved) / (total - reserved) : 1
            let spare = max(0, budget - total) / CGFloat(columns)
            // Leave a little space before the disclosure. On rows of short
            // words, spread the remaining space between the hit targets.
            let spacing = compact ? gap + max(0, spare - style[.inset]) : gap
            var height = rowHeight
            var x = groupWidth + inset
            for (offset, index) in range.enumerated() {
                let base = bases[offset]
                let allocated = minimum + base + (extra[offset] - base) * scale
                let w = components || columns == 1
                    ? (available - CGFloat(columns - 1) * gap) / CGFloat(columns)
                    : allocated + (compact ? 0 : spare)
                if items[index].width > w {
                    height = max(height, ceil(wrappedHeight(index, w) + 2 * inset))
                }
                frames.append(CGRect(x: x, y: y + inset, width: w, height: 0))
                x += w + spacing
            }
            for index in range { frames[index].size.height = height - 2 * inset }
            y += height
            if end < items.count { separators.append(y) }
            start = end
        }
        size = CGSize(width: width, height: max(y, rowHeight))
    }
}
