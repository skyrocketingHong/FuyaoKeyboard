// SPDX-License-Identifier: LGPL-2.1-or-later
import AppKit
@preconcurrency import InputMethodKit

enum CandidateLayout {
    // A real insertion point may have zero width. Reject stale placeholders
    // outside all displays, but keep negative origins and RTL advances.
    static func display(_ rect: NSRect, in screens: [NSRect]) -> Int? {
        guard rect.origin.x.isFinite, rect.size.width.isFinite, rect.minY.isFinite,
              rect.maxY.isFinite, rect.height > 0 else { return nil }
        if let screen = screens.firstIndex(where: {
            $0.contains(NSPoint(x: rect.origin.x, y: rect.midY)) && rect.height <= $0.height
        }) { return screen }
        return screens.firstIndex {
            $0.minX <= rect.origin.x && rect.origin.x <= $0.maxX &&
            rect.maxY > $0.minY && rect.minY < $0.maxY && rect.height <= $0.height
        }
    }

    @MainActor static func anchor(client: (any IMKTextInput & NSObjectProtocol)?,
                                  marked: String, caret: Int, previous: NSRect? = nil) -> NSRect? {
        guard let client else { return nil }
        let screens = NSScreen.screens.map(\.frame)
        let length = marked.utf16.count
        let offset = caret == NSNotFound ? 0 : min(length, max(0, caret))

        // IMK indexes the inline session in UTF-16. With no marked text, zero
        // requests the current selection. Only firstRect uses document offsets.
        func inline(_ index: Int) -> NSRect? {
            var rect = NSRect.zero
            _ = client.attributes(forCharacterIndex: index, lineHeightRectangle: &rect)
            return display(rect, in: screens) == nil ? nil : rect
        }
        func document(_ index: Int) -> NSRect? {
            guard index >= 0, index < NSNotFound else { return nil }
            let rect = client.firstRect(forCharacterRange: NSRange(location: index, length: 0), actualRange: nil)
            return display(rect, in: screens) == nil ? nil : rect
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
        return compositionAnchor(start: start, insertion: insertion, previous: previous, screens: screens)
    }

    static func compositionAnchor(start: NSRect?, insertion: NSRect?, previous: NSRect?, screens: [NSRect]) -> NSRect? {
        guard let insertion, let screen = display(insertion, in: screens) else {
            if let previous, display(previous, in: screens) != nil { return previous }
            guard let start, display(start, in: screens) != nil else { return nil }
            return start
        }
        func sameLine(_ rect: NSRect) -> Bool {
            display(rect, in: screens) == screen &&
                abs(rect.midY - insertion.midY) < min(rect.height, insertion.height) / 2
        }
        // Anchor at the beginning of the composition only on the caret's line.
        // A wrap or screen change starts a new anchor at the insertion point.
        // Subsequent keystrokes on that line must not chase the moving caret.
        let start = start.flatMap { sameLine($0) ? $0 : nil } ?? insertion
        let bottom = min(start.minY, insertion.minY)
        let top = max(start.maxY, insertion.maxY)
        // Some clients report the moving caret for index zero or momentarily
        // reverse the advance. Keep the original leading edge and direction.
        if let previous, sameLine(previous) {
            if bottom >= previous.minY - 1, top <= previous.maxY + 1 { return previous }
            // Keep the line's largest extent when switching between fonts.
            let y = min(previous.minY, bottom)
            return NSRect(x: previous.origin.x, y: y, width: previous.size.width, height: max(previous.maxY, top) - y)
        }
        let advance = insertion.origin.x - start.origin.x
        return NSRect(x: start.origin.x, y: bottom, width: advance == 0 ? start.size.width : advance, height: top - bottom)
    }

    /// Clamp the base capsule once. A longer candidate gets the remaining space
    /// toward the trailing edge without pushing the leading edge back and forth.
    static func widthLimit(base: CGFloat, at caret: CGRect, in visible: CGRect) -> CGFloat {
        let safe = visible.insetBy(dx: min(4, visible.width / 4), dy: 0)
        let space = caret.size.width < 0 ? floor(caret.origin.x + 5) - safe.minX
                                        : safe.maxX - floor(caret.origin.x - 5)
        return floor(min(safe.width, max(base, space)))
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
