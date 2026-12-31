// SPDX-License-Identifier: LGPL-2.1-or-later
import AppKit
import KeyboardCore

enum CandidateTab: CaseIterable {
    case frequency, radical, strokes, emoji, components
    var title: LocalizedStringResource {
        switch self {
        case .frequency: "词频"
        case .radical: "部首"
        case .strokes: "笔画"
        case .emoji: "表情"
        case .components: "拆字"
        }
    }
    var filter: CandidateFilter {
        switch self {
        case .frequency, .components: .all
        case .radical: .radical
        case .strokes: .strokes
        case .emoji: .emoji
        }
    }
}

/// Let AppKit draw and track the segments, including press and release.
/// Only a skin with an explicit filter color replaces the system label ink.
@MainActor private final class CandidateFilterCell: NSSegmentedCell {
    var labelColor: NSColor?

    override func drawSegment(_ segment: Int, inFrame frame: NSRect, with controlView: NSView) {
        guard let labelColor, let text = label(forSegment: segment), let font else {
            super.drawSegment(segment, inFrame: frame, with: controlView)
            return
        }
        let label = NSAttributedString(string: text, attributes: [.font: font, .foregroundColor: labelColor])
        let size = label.size()
        label.draw(at: NSPoint(x: frame.midX - size.width / 2, y: frame.midY - size.height / 2))
    }
}

extension CandidateFilter {
    /// The Mac index follows the Kangxi radical order, with variants adjacent
    /// to their base. Within each group the current candidate ranking is kept.
    private static let radicalOrder: [String: Int] = {
        var ranks = [String: Int]()
        for value in 0x2F00...0x2FD5 {
            if let scalar = UnicodeScalar(value) {
                ranks[String(scalar).precomposedStringWithCompatibilityMapping] = value
            }
        }
        for (variant, base) in ["亻": "人", "讠": "言", "阝": "阜", "氵": "水", "扌": "手", "艹": "艸"] {
            ranks[variant] = ranks[base]
        }
        return ranks
    }()

    func groups(_ words: [Candidate], index: HanIndex? = nil) -> [CandidateGroup] {
        guard self != .all, let index = index ?? .bundled else { return [CandidateGroup(words: words)] }
        let groups = index.filter(words, mode: self)
        guard self == .radical else { return groups }
        func rank(_ group: CandidateGroup) -> Int {
            guard let name = group.heading, name != "?" else { return .max }
            return Self.radicalOrder[name] ?? 0x3000
        }
        return groups.sorted { rank($0) < rank($1) }
    }
}

@MainActor
final class CandidateFilterBar: NSSegmentedControl {
    init() {
        super.init(frame: .zero)
        cell = CandidateFilterCell()
        segmentCount = CandidateTab.allCases.count
        trackingMode = .selectOne
        role = .valueSelection
        segmentDistribution = .fillEqually
        focusRingType = .none
    }

    required init?(coder: NSCoder) { fatalError() }

    func update(tab: CandidateTab?) {
        for (index, item) in CandidateTab.allCases.enumerated() {
            let name = keyboardString(item.title)
            if label(forSegment: index) != name {
                setLabel(name, forSegment: index)
                setToolTip(name, forSegment: index)
            }
        }
        setAccessibilityLabel(keyboardString("筛选候选"))
        selectedSegment = CandidateTab.allCases.firstIndex { $0 == tab } ?? -1
    }

    func setInk(_ color: NSColor?) {
        (cell as? CandidateFilterCell)?.labelColor = color
        needsDisplay = true
    }

    func position(in area: NSRect, pointSize: CGFloat) {
        let face = NSFont.systemFont(ofSize: pointSize, weight: .medium)
        let widest = CandidateTab.allCases.indices.map { index in
            ((label(forSegment: index) ?? "") as NSString).size(withAttributes: [.font: face]).width
        }.max() ?? 0
        let count = CGFloat(segmentCount)
        let width = min(area.width, max(300, ceil(widest + 12) * count))
        let adjusted = min(pointSize, max(9, floor(pointSize * (width / count - 8) / max(1, widest))))
        if font?.pointSize != adjusted { font = .systemFont(ofSize: adjusted, weight: .medium) }
        frame = NSRect(x: area.midX - width / 2, y: area.minY + 7, width: width, height: area.height - 14)
    }
}
