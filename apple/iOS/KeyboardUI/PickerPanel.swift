// SPDX-License-Identifier: LGPL-2.1-or-later
import CoreText
import KeyboardCore
import UIKit

enum KeyboardFont {
    static var location: URL { KeyboardStorage.sharedRoot.appending(path: "Supplement.font") }

    static func load(_ data: Data, size: CGFloat) -> CTFont? {
        guard (1...(32 * 1024 * 1024)).contains(data.count), let provider = CGDataProvider(data: data as CFData),
              let font = CGFont(provider) else { return nil }
        return CTFontCreateWithGraphicsFont(font, size, nil, nil)
    }

    static func supplement(_ size: CGFloat) -> CTFont? {
        guard let data = try? Data(contentsOf: location, options: .mappedIfSafe) else { return nil }
        return load(data, size: size)
    }

    /// Shape the complete sequence. A compound emoji rendered as separate glyphs is unsupported.
    static func supports(_ value: String, font: CTFont, emoji: Bool) -> Bool {
        let line = CTLineCreateWithAttributedString(NSAttributedString(string: value, attributes: [.font: font]))
        if emoji && CTLineGetGlyphCount(line) != 1 { return false }
        guard let runs = CTLineGetGlyphRuns(line) as? [CTRun], !runs.isEmpty else { return false }
        for run in runs {
            if let glyphs = CTRunGetGlyphsPtr(run) {
                if UnsafeBufferPointer(start: glyphs, count: CTRunGetGlyphCount(run)).contains(0) { return false }
                continue
            }
            var glyphs = Array(repeating: CGGlyph(0), count: CTRunGetGlyphCount(run))
            CTRunGetGlyphs(run, CFRange(location: 0, length: 0), &glyphs)
            if glyphs.contains(0) { return false }
        }
        return true
    }
}

final class SymbolCell: UICollectionViewCell {
    let label = UILabel()
    override init(frame: CGRect) {
        super.init(frame: frame)
        label.textAlignment = .center
        label.adjustsFontSizeToFitWidth = true
        label.minimumScaleFactor = 0.3
        contentView.addSubview(label)
        isAccessibilityElement = true
        accessibilityTraits = .keyboardKey
    }
    required init?(coder: NSCoder) { fatalError() }
    override func layoutSubviews() {
        super.layoutSubviews()
        label.frame = contentView.bounds.insetBy(dx: 2, dy: 1)
    }
    override var isHighlighted: Bool {
        didSet { contentView.backgroundColor = isHighlighted ? .tertiarySystemFill : .clear }
    }
}

enum PickerKind: String { case symbols, emoji, faces }

final class PickerPanel: UIView, UICollectionViewDataSource, UICollectionViewDelegate {
    var select: ((String) -> Void)?
    var flick: ((KeyStroke) -> Void)?
    var back: (() -> Void)?
    var delete: (() -> Void)?
    private let categories = KeyboardBar()
    private let variants = KeyboardBar()
    private let flow = UICollectionViewFlowLayout()
    private lazy var collection = UICollectionView(frame: .zero, collectionViewLayout: flow)
    private var grid = PickerGrid(groups: [], rows: 4)
    private var groups = [PickerGroup]()
    private var categoryButtons = [UIButton]()
    private var current = 0
    private var kind = PickerKind.symbols
    private var preferences = LayoutPreferences()
    private var ascii = false
    private var supplement: CTFont?
    private var recent = [String]()
    private var canRemember = false
    private var generation: Task<Void, Never>?
    private var historyKey: String { "picker.recent." + kind.rawValue }
    private var glyphCache = [String: Bool]()
    private var columnsWidth: CGFloat { CGFloat(preferences.pickerWidth) * (kind == .faces ? 2.3 : 1) }

    override init(frame: CGRect) {
        super.init(frame: frame)
        flow.scrollDirection = .horizontal
        flow.minimumLineSpacing = 0
        flow.minimumInteritemSpacing = 0
        collection.backgroundColor = .clear
        collection.register(SymbolCell.self, forCellWithReuseIdentifier: "item")
        collection.dataSource = self
        collection.delegate = self
        collection.contentInsetAdjustmentBehavior = .never
        collection.showsHorizontalScrollIndicator = false
        collection.allowsSelection = true
        addSubview(collection)
        addSubview(categories)
        addSubview(variants)
        variants.isHidden = true
        collection.addGestureRecognizer(UILongPressGestureRecognizer(target: self, action: #selector(held(_:))))
        for direction: UISwipeGestureRecognizer.Direction in [.up, .down] {
            let gesture = UISwipeGestureRecognizer(target: self, action: #selector(swiped(_:)))
            gesture.direction = direction
            collection.addGestureRecognizer(gesture)
        }
    }
    required init?(coder: NSCoder) { fatalError() }

    func close() {
        generation?.cancel()
        generation = nil
        variants.isHidden = true
        variants.set([])
        categories.set([])
        categoryButtons = []
        recent = []
        glyphCache.removeAll()
        supplement = nil
        groups = []
        grid = PickerGrid(groups: [], rows: 4)
        collection.reloadData()
    }

    func open(_ kind: PickerKind, traits: KeyTraits, remember: Bool) {
        close()
        self.kind = kind
        preferences = traits.preferences
        ascii = traits.english
        canRemember = remember
        recent = remember ? UserDefaults.standard.stringArray(forKey: historyKey) ?? [] : []
        let p = preferences
        let rows = max(2, p.pickerRows - (traits.landscape ? 1 : 0) - (kind == .faces ? 1 : 0))
        generation = Task(priority: .userInitiated) { [weak self] in
            let (prepared, font) = await Self.prepare(kind, preferences: p)
            guard !Task.isCancelled, let self else { return }
            supplement = font
            var all = prepared
            if !recent.isEmpty { all.insert(.init(title: keyboardString("最近"), mark: "◷", items: recent), at: 0) }
            groups = all
            grid = PickerGrid(groups: groups.map(\.items), rows: rows)
            configureCategories()
            setNeedsLayout()
            collection.reloadData()
            collection.contentOffset = .zero
        }
    }

    // Build and filter off the input queue, then transfer the same font to the
    // visible cells. No second mapping of the optional font is needed.
    @concurrent private static func prepare(_ kind: PickerKind, preferences p: LayoutPreferences) async
        -> sending ([PickerGroup], CTFont?) {
        guard !Task.isCancelled, let catalog = KeyboardCatalog.bundled else { return ([], nil) }
        let size = CGFloat(p.pickerSize)
        let alternative = KeyboardFont.supplement(size)
        switch kind {
        case .symbols: return (catalog.symbols, alternative)
        case .faces: return (catalog.emoticons, alternative)
        case .emoji:
            var groups = EmojiRelease.installed(in: catalog)?.groups ?? catalog.emoji
            if p.hideUnsupported {
                let font = CTFontCreateUIFontForLanguage(.system, size, nil)
                    ?? CTFontCreateWithName("Helvetica" as CFString, size, nil)
                for index in groups.indices {
                    guard !Task.isCancelled else { return ([], nil) }
                    groups[index].items = groups[index].items.filter { value in
                        guard !Task.isCancelled else { return false }
                        return autoreleasepool {
                            let display = EmojiRelease.tinted(value, tone: p.tone)
                            return KeyboardFont.supports(display, font: font, emoji: true)
                                || alternative.map { KeyboardFont.supports(display, font: $0, emoji: true) } == true
                        }
                    }
                }
            }
            return (groups.filter { !$0.items.isEmpty }, alternative)
        }
    }

    private func configureCategories() {
        categoryButtons = groups.enumerated().map { index, group in
            let button = keyboardButton(group.mark) { [weak self] in self?.jump(to: index) }
            button.accessibilityLabel = group.title
            return button
        }
        let close = keyboardButton(keyboardString("ABC")) { [weak self] in self?.back?() }
        close.accessibilityLabel = keyboardString("返回键盘")
        let remove = keyboardButton(keyboardString("删除"), image: "delete.backward") { [weak self] in self?.delete?() }
        categories.set(categoryButtons, leading: close, trailing: remove)
        current = -1
        updateCategory(0)
    }

    private func jump(to index: Int) {
        guard grid.starts.indices.contains(index) else { return }
        collection.scrollToItem(at: IndexPath(item: grid.starts[index], section: 0), at: .left,
                                animated: !UIAccessibility.isReduceMotionEnabled && !traitCollection.systemPrefersReducedResourceUsage)
        updateCategory(index)
    }

    private func updateCategory(_ index: Int) {
        guard current != index else { return }
        current = index
        for (i, button) in categoryButtons.enumerated() {
            button.backgroundColor = i == index ? .tertiarySystemFill : .clear
            button.layer.cornerRadius = 10
            button.accessibilityTraits = i == index ? [.button, .selected] : .button
        }
        categories.reveal(index)
    }

    func scrollViewDidScroll(_ scrollView: UIScrollView) {
        let column = Int(max(0, scrollView.contentOffset.x) / columnsWidth)
        updateCategory(grid.category(at: column * grid.rows))
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        let h = max(1, bounds.height - 44)
        categories.frame = CGRect(x: 0, y: h, width: bounds.width, height: 44)
        variants.frame = categories.frame
        collection.frame = CGRect(x: 0, y: 0, width: bounds.width, height: h)
        let size = CGSize(width: columnsWidth, height: max(1, floor(h / CGFloat(grid.rows))))
        if flow.itemSize != size { flow.itemSize = size }
    }

    private func value(at index: Int) -> String? {
        guard grid.cells.indices.contains(index), let value = grid.cells[index] else { return nil }
        if kind == .emoji, recent.isEmpty || grid.category(at: index) != 0 {
            return EmojiRelease.tinted(value, tone: preferences.tone)
        }
        return value
    }

    private func alternates(at index: Int) -> [String] {
        guard grid.cells.indices.contains(index), let value = grid.cells[index] else { return [] }
        if kind == .emoji {
            let base = String(value.unicodeScalars.filter { !$0.properties.isEmojiModifier })
            guard EmojiRelease.tinted(base, tone: 1) != base else { return [] }
            return (0...5).map { EmojiRelease.tinted(base, tone: $0) }
        }
        return KeyboardCatalog.bundled?.alternates(value) ?? []
    }

    private func commit(_ text: String) {
        variants.isHidden = true
        if canRemember {
            var list = UserDefaults.standard.stringArray(forKey: historyKey) ?? []
            list.removeAll { $0 == text }
            list.insert(text, at: 0)
            UserDefaults.standard.set(Array(list.prefix(48)), forKey: historyKey)
        }
        select?(text)
    }

    @objc private func swiped(_ sender: UISwipeGestureRecognizer) {
        guard kind == .symbols, let path = collection.indexPathForItem(at: sender.location(in: collection)),
              let value = value(at: path.item), let mapping = KeyboardCatalog.bundled?.flick(
                .key(value), mode: preferences.swipe, english: ascii, literalReturn: true) else { return }
        if let command = sender.direction == .up ? mapping.up : mapping.down { flick?(command) }
    }

    func collectionView(_ collectionView: UICollectionView, numberOfItemsInSection section: Int) -> Int { grid.cells.count }

    func collectionView(_ collectionView: UICollectionView, cellForItemAt path: IndexPath) -> UICollectionViewCell {
        let cell = collectionView.dequeueReusableCell(withReuseIdentifier: "item", for: path) as! SymbolCell
        guard let value = value(at: path.item) else {
            cell.label.text = nil
            cell.accessibilityLabel = nil
            cell.accessibilityCustomActions = nil
            cell.isAccessibilityElement = false
            return cell
        }
        cell.isAccessibilityElement = true
        cell.accessibilityLabel = value
        let size = min(CGFloat(preferences.pickerSize), flow.itemSize.height * 0.82)
        let font = UIFont.systemFont(ofSize: max(8, size))
        let supported = glyphCache[value] ?? KeyboardFont.supports(value, font: font, emoji: kind == .emoji)
        glyphCache[value] = supported
        let fallback = !supported ? supplement.flatMap { KeyboardFont.supports(value, font: $0, emoji: kind == .emoji) ? $0 : nil } : nil
        cell.label.font = fallback.map { CTFontCreateCopyWithAttributes($0, size, nil, nil) as UIFont } ?? font
        if value.unicodeScalars.count == 1, let scalar = value.unicodeScalars.first {
            if !supported && fallback == nil {
                cell.label.text = String(format: "U+%04X", scalar.value)
            } else if CharacterSet.nonBaseCharacters.contains(scalar) {
                cell.label.text = "◌" + value
            } else { cell.label.text = value }
        } else { cell.label.text = value }
        cell.accessibilityCustomActions = alternates(at: path.item).map { variant in
            UIAccessibilityCustomAction(name: variant) { [weak self] _ in self?.commit(variant); return true }
        }
        return cell
    }

    func collectionView(_ collectionView: UICollectionView, didSelectItemAt path: IndexPath) {
        collectionView.deselectItem(at: path, animated: false)
        if let value = value(at: path.item) { commit(value) }
    }

    @objc private func held(_ gesture: UILongPressGestureRecognizer) {
        guard gesture.state == .began, let path = collection.indexPathForItem(at: gesture.location(in: collection)) else { return }
        let values = alternates(at: path.item)
        guard !values.isEmpty else { return }
        let choices = values.map { value in keyboardButton(value) { [weak self] in self?.commit(value) } }
        let dismiss = keyboardButton(keyboardString("取消"), image: "xmark") { [weak self] in
            self?.variants.isHidden = true
        }
        variants.backgroundColor = .secondarySystemBackground
        variants.set(choices, trailing: dismiss, distribute: true)
        variants.isHidden = false
    }
}
