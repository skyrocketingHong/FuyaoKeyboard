// SPDX-License-Identifier: LGPL-2.1-or-later
import AppKit
@preconcurrency import InputMethodKit

enum CandidateLayout {
    @MainActor static func anchor(client: (any IMKTextInput & NSObjectProtocol)?,
                                  marked: String, caret: Int) -> NSRect? {
        guard let client else { return nil }
        let screens = NSScreen.screens.map(\.frame)
        let length = marked.utf16.count
        let offset = caret == NSNotFound ? 0 : min(length, max(0, caret))

        // A real insertion point may have zero width. Reject stale placeholders
        // outside all displays, but keep negative origins and RTL advances.
        func display(_ rect: NSRect) -> NSRect? {
            guard rect.origin.x.isFinite, rect.size.width.isFinite, rect.minY.isFinite,
                  rect.maxY.isFinite, rect.height > 0 else { return nil }
            if let screen = screens.first(where: {
                $0.contains(NSPoint(x: rect.origin.x, y: rect.midY)) && rect.height <= $0.height
            }) { return screen }
            return screens.first {
                $0.minX <= rect.origin.x && rect.origin.x <= $0.maxX &&
                rect.maxY > $0.minY && rect.minY < $0.maxY && rect.height <= $0.height
            }
        }

        // IMK indexes the inline session in UTF-16. With no marked text, zero
        // requests the current selection. Only firstRect uses document offsets.
        func inline(_ index: Int) -> NSRect? {
            var rect = NSRect.zero
            _ = client.attributes(forCharacterIndex: index, lineHeightRectangle: &rect)
            return display(rect) == nil ? nil : rect
        }
        func document(_ index: Int) -> NSRect? {
            guard index >= 0, index < NSNotFound else { return nil }
            let rect = client.firstRect(forCharacterRange: NSRange(location: index, length: 0), actualRange: nil)
            return display(rect) == nil ? nil : rect
        }

        var start = inline(0)
        guard length > 0 else { return start ?? document(client.selectedRange().location) }
        var insertion = offset == 0 ? start : inline(offset)
        if start == nil || insertion == nil {
            let range = client.markedRange()
            if range.length == length, range.location >= 0, range.location < NSNotFound - length {
                start = start ?? document(range.location)
                insertion = insertion ?? (offset == 0 ? start : document(range.location + offset))
            }
            insertion = insertion ?? document(client.selectedRange().location)
        }
        guard let insertion else { return start }
        // Anchor at the beginning of the composition only on the caret's line.
        // A wrap or a screen change must follow the insertion point instead.
        guard let start, display(start) == display(insertion),
              abs(start.midY - insertion.midY) < min(start.height, insertion.height) / 2 else { return insertion }
        let y = min(start.minY, insertion.minY)
        let advance = insertion.origin.x - start.origin.x
        return NSRect(x: start.origin.x, y: y, width: advance == 0 ? start.size.width : advance,
                      height: max(start.maxY, insertion.maxY) - y)
    }

    /// AppKit uses global screen coordinates. Prefer the space below the caret,
    /// then the space above it. Scroll the content if neither side fits.
    static func frame(fitting size: CGSize, at caret: CGRect, in visible: CGRect, gap: CGFloat = 4,
                      preferAbove: Bool = false) -> CGRect {
        guard !visible.isEmpty, !visible.isInfinite, visible.minX.isFinite, visible.maxX.isFinite,
              visible.minY.isFinite, visible.maxY.isFinite, size.width.isFinite, size.height.isFinite,
              caret.origin.x.isFinite, caret.size.width.isFinite, caret.minY.isFinite, caret.maxY.isFinite
        else { return .zero }
        let safe = visible.insetBy(dx: min(4, visible.width / 4), dy: min(4, visible.height / 4))
        let width = min(safe.width, max(46, ceil(size.width)))
        let height = ceil(size.height)
        let spacing = gap.isFinite ? max(0, gap) : 4
        let lowerEdge = min(safe.maxY, floor(caret.minY - spacing))
        let upperEdge = max(safe.minY, ceil(caret.maxY + spacing))
        let below = lowerEdge - safe.minY
        let above = safe.maxY - upperEdge
        let preferBelow = preferAbove ? above < height && below > above : below >= height || below >= above
        let h = min(height, preferBelow ? below : above)
        guard h > 0 else { return .zero }
        let leading = caret.origin.x - (caret.size.width < 0 ? width - 5 : 5)
        let x = min(max(safe.minX, floor(leading)), safe.maxX - width)
        return CGRect(x: x, y: preferBelow ? lowerEdge - h : upperEdge, width: width, height: h)
    }
}
