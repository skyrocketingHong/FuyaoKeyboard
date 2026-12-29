// SPDX-License-Identifier: LGPL-2.1-or-later
import KeyboardCore
import UIKit

/// Only visible rows own controls. The original entry is kept separate from its
/// bounded, privacy-masked preview and is the sole source for insertion.
final class ClipboardPanel: UICollectionView, UICollectionViewDataSource, UICollectionViewDelegate {
    enum Content: Sendable {
        case entries([ClipEntry])
        case words(ClipEntry.Segments)

        @concurrent static func load(store: ClipStore, phrases: Bool, split: ClipEntry?) async throws -> Self {
            try Task.checkCancellation()
            if let split {
                guard !split.sensitive else { throw TransferError.sensitive }
                return .words(split.segments)
            }
            return .entries(try store.entries(phrases: phrases))
        }
    }

    private let content: Content
    // Even with cell reuse, a flow layout may allocate attributes for every
    // item. Limit its working set while keeping global indices for selection.
    private static let pageSize = 512
    private var selectedWords = Set<Int>()
    private(set) var wordPage = 0
    private var offset: Int { wordPage * Self.pageSize }

    var pageCount: Int {
        guard case .words(let words) = content else { return 1 }
        return max(1, (words.count + Self.pageSize - 1) / Self.pageSize)
    }

    var menu: ((ClipEntry) -> UIMenu?)?
    var insert: ((String) -> Void)?
    var selectionChanged: ((Bool) -> Void)?

    init(content: Content) {
        self.content = content
        let layout: UICollectionViewLayout
        switch content {
        case .entries:
            var list = UICollectionLayoutListConfiguration(appearance: .plain)
            list.backgroundColor = .clear
            layout = UICollectionViewCompositionalLayout.list(using: list)
        case .words:
            let flow = UICollectionViewFlowLayout()
            flow.estimatedItemSize = CGSize(width: 64, height: 44)
            flow.minimumInteritemSpacing = 2
            flow.minimumLineSpacing = 2
            layout = flow
        }
        super.init(frame: .zero, collectionViewLayout: layout)
        register(UICollectionViewListCell.self, forCellWithReuseIdentifier: "entry")
        register(WordCell.self, forCellWithReuseIdentifier: "word")
        backgroundColor = .clear
        contentInsetAdjustmentBehavior = .never
        if case .words = content { allowsMultipleSelection = true }
        if collectionView(self, numberOfItemsInSection: 0) == 0 {
            let empty = UILabel()
            empty.text = String(localized: "暂无内容")
            empty.font = .preferredFont(forTextStyle: .body)
            empty.adjustsFontForContentSizeCategory = true
            empty.textColor = .secondaryLabel
            empty.textAlignment = .center
            backgroundView = empty
        }
        dataSource = self
        delegate = self
    }

    required init?(coder: NSCoder) { fatalError() }

    var hasSelection: Bool { !selectedWords.isEmpty }

    func changePage(to page: Int) {
        guard (0..<pageCount).contains(page), wordPage != page else { return }
        for path in indexPathsForSelectedItems ?? [] { deselectItem(at: path, animated: false) }
        wordPage = page
        reloadData()
        contentOffset = .zero
        for index in selectedWords where (offset..<(offset + Self.pageSize)).contains(index) {
            selectItem(at: IndexPath(item: index - offset, section: 0), animated: false, scrollPosition: [])
        }
        KeyboardAppearance.reveal(self)
    }

    func insertSelection() {
        guard case .words(let words) = content, hasSelection else { return }
        insert?(words.joined(selectedWords))
    }

    func collectionView(_ collectionView: UICollectionView, numberOfItemsInSection section: Int) -> Int {
        switch content {
        case .entries(let rows): rows.count
        case .words(let words): min(Self.pageSize, words.count - offset)
        }
    }

    func collectionView(_ collectionView: UICollectionView, cellForItemAt path: IndexPath) -> UICollectionViewCell {
        switch content {
        case .entries(let rows):
            let cell = dequeueReusableCell(withReuseIdentifier: "entry", for: path) as! UICollectionViewListCell
            let entry = rows[path.item]
            var configuration = cell.defaultContentConfiguration()
            configuration.text = String(entry.masked.prefix(160))
            configuration.textProperties.numberOfLines = 2
            configuration.image = entry.pinned ? UIImage(systemName: "pin.fill") : nil
            cell.contentConfiguration = configuration
            cell.backgroundConfiguration = .clear()
            cell.accessibilityTraits = .button
            if let menu = menu?(entry) {
                let more = UIButton(type: .system)
                more.setImage(UIImage(systemName: "ellipsis.circle"), for: .normal)
                more.accessibilityLabel = String(localized: "更多")
                more.menu = menu
                more.showsMenuAsPrimaryAction = true
                more.frame.size = CGSize(width: 44, height: 44)
                cell.accessories = [.customView(configuration: .init(customView: more, placement: .trailing()))]
            } else { cell.accessories = [] }
            return cell
        case .words(let words):
            let cell = dequeueReusableCell(withReuseIdentifier: "word", for: path) as! WordCell
            cell.label.text = String(words[offset + path.item].prefix(160))
            cell.accessibilityLabel = cell.label.text
            return cell
        }
    }

    func collectionView(_ collectionView: UICollectionView, didSelectItemAt path: IndexPath) {
        switch content {
        case .entries(let rows):
            deselectItem(at: path, animated: false)
            insert?(rows[path.item].text)
        case .words:
            selectedWords.insert(offset + path.item)
            selectionChanged?(hasSelection)
        }
    }

    func collectionView(_ collectionView: UICollectionView, didDeselectItemAt path: IndexPath) {
        selectedWords.remove(offset + path.item)
        selectionChanged?(hasSelection)
    }

    func collectionView(_ collectionView: UICollectionView, contextMenuConfigurationForItemsAt paths: [IndexPath],
                        point: CGPoint) -> UIContextMenuConfiguration? {
        guard let path = paths.first, case .entries(let rows) = content, let options = menu?(rows[path.item]) else { return nil }
        return UIContextMenuConfiguration(actionProvider: { _ in options })
    }
}

private final class WordCell: UICollectionViewCell {
    let label = UILabel()
    private let check = UIImageView(image: UIImage(systemName: "checkmark.circle.fill"))

    override init(frame: CGRect) {
        super.init(frame: frame)
        isAccessibilityElement = true
        label.textAlignment = .center
        label.font = .preferredFont(forTextStyle: .body)
        label.adjustsFontForContentSizeCategory = true
        contentView.layer.cornerCurve = .continuous
        contentView.layer.cornerRadius = 10
        contentView.addSubview(label)
        contentView.addSubview(check)
        check.contentMode = .scaleAspectFit
        updateStyle()
    }

    required init?(coder: NSCoder) { fatalError() }

    override var isSelected: Bool { didSet { updateStyle() } }
    override var isHighlighted: Bool { didSet { updateStyle() } }

    private func updateStyle() {
        check.isHidden = !isSelected
        accessibilityTraits = isSelected ? [.button, .selected] : .button
        contentView.backgroundColor = isSelected || isHighlighted ? .secondarySystemFill : .tertiarySystemFill
    }

    override func preferredLayoutAttributesFitting(_ attributes: UICollectionViewLayoutAttributes) -> UICollectionViewLayoutAttributes {
        let size = label.intrinsicContentSize
        let width = min(max(44, ceil(size.width) + 26), superview?.bounds.width ?? 320)
        attributes.size = CGSize(width: width, height: max(44, ceil(size.height) + 12))
        return attributes
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        label.frame = bounds.insetBy(dx: 12, dy: 3)
        check.frame = CGRect(x: bounds.maxX - 14, y: 1, width: 13, height: 13)
    }
}
