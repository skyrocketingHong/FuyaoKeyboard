// SPDX-License-Identifier: LGPL-2.1-or-later
import KeyboardCore
import UIKit

/// The index belongs to one search session. Keep queries off the input queue
/// and reuse cells as the user scrolls, just like the main emoji picker.
final class EmojiSearchStrip: UICollectionView, UICollectionViewDataSource, UICollectionViewDelegate {
    private struct Index: Sendable {
        let keywords: EmojiKeywords
        let emoji: [String]
        let names: [String: String]

        @concurrent static func load(language: String) async -> Index? {
            let keywords = EmojiKeywords.load(language: language)
            guard !Task.isCancelled, let catalog = KeyboardCatalog.bundled else { return nil }
            let release = EmojiRelease.installed(in: catalog)
            return Index(keywords: keywords, emoji: (release?.groups ?? catalog.emoji).flatMap(\.items),
                         names: release?.names ?? [:])
        }

        @concurrent func matches(_ terms: [String], tone: Int) async -> [String] {
            var matches = [String]()
            var seen = Set<String>()
            for term in terms {
                guard !Task.isCancelled else { return [] }
                for value in keywords.search(term, catalog: emoji, names: names) where seen.insert(value).inserted {
                    matches.append(EmojiRelease.tinted(value, tone: tone))
                    if matches.count == 80 { return matches }
                }
            }
            return matches
        }
    }

    var select: ((String) -> Void)?
    private let flow = UICollectionViewFlowLayout()
    private let tone: Int
    private let index: Task<Index?, Never>
    private var search: Task<Void, Never>?
    private var terms = [String]()
    private var results = [String]()

    init(language: String, tone: Int) {
        self.tone = tone
        index = Task(priority: .userInitiated) { await Index.load(language: language) }
        flow.scrollDirection = .horizontal
        flow.minimumLineSpacing = 0
        flow.minimumInteritemSpacing = 0
        super.init(frame: .zero, collectionViewLayout: flow)
        register(SymbolCell.self, forCellWithReuseIdentifier: "emoji")
        dataSource = self
        delegate = self
        showsHorizontalScrollIndicator = false
        backgroundColor = .clear
        contentInsetAdjustmentBehavior = .never
    }
    required init?(coder: NSCoder) { fatalError() }

    func close() {
        search?.cancel()
        index.cancel()
    }

    func update(_ values: [String]) {
        guard terms != values else { return }
        terms = values
        search?.cancel()
        results = []
        reloadData()
        guard !terms.isEmpty else { return }
        search = Task { [weak self, index, tone] in
            guard let data = await index.value, !Task.isCancelled else { return }
            let items = await data.matches(values, tone: tone)
            guard !Task.isCancelled, let self else { return }
            results = items
            reloadData()
            contentOffset = .zero
        }
    }

    override func layoutSubviews() {
        let size = CGSize(width: 44, height: max(1, bounds.height))
        if flow.itemSize != size { flow.itemSize = size }
        super.layoutSubviews()
    }

    func collectionView(_ collectionView: UICollectionView, numberOfItemsInSection section: Int) -> Int {
        results.count
    }

    func collectionView(_ collectionView: UICollectionView, cellForItemAt path: IndexPath) -> UICollectionViewCell {
        let cell = dequeueReusableCell(withReuseIdentifier: "emoji", for: path) as! SymbolCell
        cell.label.font = .systemFont(ofSize: 24)
        cell.label.text = results[path.item]
        cell.accessibilityLabel = cell.label.text
        return cell
    }

    func collectionView(_ collectionView: UICollectionView, didSelectItemAt path: IndexPath) {
        deselectItem(at: path, animated: false)
        guard results.indices.contains(path.item) else { return }
        select?(results[path.item])
    }
}
