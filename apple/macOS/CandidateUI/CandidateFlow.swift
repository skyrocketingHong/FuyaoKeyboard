// SPDX-License-Identifier: LGPL-2.1-or-later
import Foundation

/// Each word owns one cell. A group heading starts its own full-width row.
struct CandidateFlow {
    var frames = [CGRect]()
    var size = CGSize.zero
    var rowHeight: CGFloat
    var separators = [CGFloat]()

    init(items: [CGSize], headings: Set<Int>, style: CandidateStyle, expanded: Bool, width: CGFloat,
         singleColumn: Bool = false, disclosure: CGFloat = 0) {
        let width = max(0, width - disclosure)
        let inset = min(style[.inset], width / 4)
        let height = max(items.map(\.height).max() ?? 0, style[.rowHeight] - 2 * inset)
        rowHeight = ceil(height + 2 * inset)
        let available = width - 2 * inset
        let requested = singleColumn || (!expanded && style.mode == .vertical) ? 1 : Int(style[.columns])
        // If the screen clips the window, both layouts still fit the same number of cells.
        let minimum = style.minimumCellWidth
        let capacity = Int((available + disclosure - CandidateStyle.disclosureWidth) / minimum)
        let columns = max(1, min(requested, capacity))
        let gap = columns > 1 ? min(style[.gap], (available - CGFloat(columns) * minimum) / CGFloat(columns - 1)) : 0
        let pitch = (available + gap) / CGFloat(columns)
        var row = 0
        var column = 0
        for index in items.indices {
            let heading = headings.contains(index)
            if column == columns || (heading && column > 0) {
                row += 1
                column = 0
                separators.append(CGFloat(row) * rowHeight)
            }
            let x = inset + CGFloat(column) * pitch
            let w = heading ? available : pitch - gap
            frames.append(CGRect(x: x, y: CGFloat(row) * rowHeight + inset, width: w, height: height))
            column += heading ? columns : 1
        }
        size = CGSize(width: width, height: ceil(CGFloat(row + 1) * rowHeight))
    }
}
