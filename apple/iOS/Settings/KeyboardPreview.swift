// SPDX-License-Identifier: LGPL-2.1-or-later
import KeyboardCore
import SwiftUI

struct KeyboardPreview: UIViewRepresentable {
    let preferences: LayoutPreferences
    let english: Bool
    let style: UIUserInterfaceStyle
    @Environment(\.verticalSizeClass) private var verticalSizeClass
    @AppStorage(InterfaceLanguage.key, store: InterfaceLanguage.preferences) private var language = InterfaceLanguage.system

    func makeUIView(context: Context) -> PreviewKeyboard { PreviewKeyboard() }

    func updateUIView(_ view: PreviewKeyboard, context: Context) {
        view.overrideUserInterfaceStyle = style
        view.update(preferences: preferences, english: english, language: language, compactHeight: verticalSizeClass == .compact)
    }

    func sizeThatFits(_ proposal: ProposedViewSize, uiView: PreviewKeyboard, context: Context) -> CGSize? {
        guard let width = proposal.width, width.isFinite else { return nil }
        let metrics = KeyboardMetrics(width: width, pad: UIDevice.current.userInterfaceIdiom == .pad,
                                      compactHeight: verticalSizeClass == .compact, split: preferences.split)
        return CGSize(width: width, height: metrics.height)
    }
}

/// A preview has no input session, document proxy, history or pasteboard access.
/// Show only the last action and keep the real keyboard's gestures and feedback.
final class PreviewKeyboard: UIView {
    private let material = KeyboardBackdrop(previewing: true)
    private let keys = KeyboardSurface()
    private let bar = KeyboardBar()
    private var traits = KeyTraits()
    private var compactHeight = false
    private var showingAction = false
    private var barTraits: KeyTraits?

    override init(frame: CGRect) {
        super.init(frame: frame)
        clipsToBounds = true
        addSubview(material)
        addSubview(bar)
        addSubview(keys)
        keys.action = { [weak self] action in self?.show(action) }
        keys.prepareDeletion = { [weak self] unit in
            KeyboardDeletion(local: keyboardString("滑动删除示例"), unit: unit) { [weak self] remaining in
                self?.showResult(remaining.isEmpty ? keyboardString("已清空示例") : remaining)
            }
        }
        keys.cursor = { [weak self] amount in
            self?.showResult(amount < 0 ? keyboardString("左移") : keyboardString("右移"))
        }
        accessibilityElementsHidden = true
    }

    required init?(coder: NSCoder) { fatalError() }

    func update(preferences: LayoutPreferences, english: Bool, language: InterfaceLanguage, compactHeight: Bool) {
        if traits.english != english || traits.preferences != preferences || traits.interfaceLanguage != language {
            showingAction = false
            traits.field = .text
            traits.shift = .off
        }
        traits.english = english
        traits.interfaceLanguage = language
        traits.returnTitle = language.resolve("换行")
        traits.preferences = preferences
        self.compactHeight = compactHeight
        setNeedsLayout()
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        let metrics = KeyboardMetrics(width: bounds.width, pad: traitCollection.userInterfaceIdiom == .pad,
                                      compactHeight: compactHeight, split: traits.preferences.split)
        material.frame = bounds
        bar.frame = CGRect(x: 0, y: 0, width: bounds.width, height: metrics.bar)
        keys.frame = CGRect(x: 0, y: metrics.bar, width: bounds.width, height: max(0, bounds.height - metrics.bar))
        keys.popupTopInset = metrics.bar
        traits.wide = metrics.wide
        traits.landscape = metrics.landscape
        keys.configure(traits)
        if !showingAction && barTraits != traits { showTools() }
    }

    private func showTools() {
        showingAction = false
        barTraits = traits
        bar.tools(traits) { [weak self] id in
            guard let self else { return }
            showResult(KeyboardTool(id, split: traits.preferences.split).name)
        }
    }

    private func show(_ action: KeyStroke) {
        let text = action.spokenLabel(traits)
        switch action {
        case .shift: traits.shift = traits.shift == .off ? .once : .off
        case .lock: traits.shift = .locked
        case .numbers: traits.field = .numbers
        case .letters: traits.field = .text
        default: if traits.shift == .once { traits.shift = .off }
        }
        keys.configure(traits)
        showResult(text)
    }

    private func showResult(_ text: String) {
        showingAction = true
        barTraits = nil
        let label = keyboardButton(text) {}
        label.isUserInteractionEnabled = false
        let close = keyboardButton(keyboardString("返回键盘"), image: "xmark.circle") { [weak self] in
            self?.showTools()
        }
        bar.set([label], trailing: close, distribute: true)
    }
}
