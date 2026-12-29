// SPDX-License-Identifier: LGPL-2.1-or-later
import UIKit

/// Keep every option reachable when a floating keyboard, larger text or a
/// longer translation leaves too little room for equal-width segments.
final class KeyboardSelector: UIControl {
    let titles: [String]
    var onChange: ((Int) -> Void)?
    private let segments: UISegmentedControl
    private let compact = UIButton(type: .system)
    private var renderedIndex: Int?

    init(titles: [String], label: String) {
        self.titles = titles
        segments = UISegmentedControl(items: titles)
        super.init(frame: .zero)
        segments.addTarget(self, action: #selector(selectedSegment), for: .valueChanged)
        compact.accessibilityLabel = label
        compact.showsMenuAsPrimaryAction = true
        compact.tintColor = .label
        compact.isHidden = true
        addSubview(segments)
        addSubview(compact)
        registerForTraitChanges([UITraitPreferredContentSizeCategory.self, UITraitLegibilityWeight.self]) {
            (view: KeyboardSelector, _) in view.setNeedsLayout()
        }
    }

    required init?(coder: NSCoder) { fatalError() }

    func select(_ index: Int) {
        guard titles.indices.contains(index) else { return }
        if segments.selectedSegmentIndex != index { segments.selectedSegmentIndex = index }
        guard renderedIndex != index else { return }
        renderedIndex = index
        compact.accessibilityValue = titles[index]
        var config = UIButton.Configuration.plain()
        config.title = titles[index]
        config.image = UIImage(systemName: "chevron.up.chevron.down")
        config.imagePlacement = .trailing
        config.imagePadding = 6
        config.titleLineBreakMode = .byTruncatingTail
        compact.configuration = config
        compact.menu = UIMenu(children: titles.enumerated().map { offset, title in
            UIAction(title: title, state: index == offset ? .on : .off) { [weak self] _ in
                self?.onChange?(offset)
            }
        })
    }

    @objc private func selectedSegment() { onChange?(segments.selectedSegmentIndex) }

    override func layoutSubviews() {
        super.layoutSubviews()
        guard bounds.width > 8, bounds.height > 4 else { return }
        let target = bounds.insetBy(dx: 4, dy: 2)
        let narrow = traitCollection.preferredContentSizeCategory.isAccessibilityCategory ||
            target.width < max(CGFloat(titles.count) * 44, segments.intrinsicContentSize.width)
        segments.isHidden = narrow
        compact.isHidden = !narrow
        if narrow { compact.frame = bounds }
        else { segments.frame = target }
    }
}
