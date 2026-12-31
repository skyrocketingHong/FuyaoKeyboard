// SPDX-License-Identifier: LGPL-2.1-or-later
import AppKit
import KeyboardCore

/// Local to a single explicit invocation. The system input-source menu can be
/// rebuilt at any time, so it must never contain clipboard contents.
@MainActor
final class QuickMenu: NSObject, NSMenuDelegate {
    private enum Contents {
        case symbols([String])
        case clips(phrases: Bool)
    }

    private weak var input: InputSession?
    var convert: (() -> Void)?
    private let menu = NSMenu()
    private var sections = [ObjectIdentifier: Contents]()

    private var clipboardAllowed: Bool {
        let defaults = KeyboardStorage.defaults
        return !defaults.bool(forKey: "disableClipboard") && !defaults.bool(forKey: "remoteInput")
    }

    func show(for input: InputSession, at point: NSPoint) {
        self.input = input
        if input.canConvert {
            let item = menu.addItem(withTitle: keyboardString("转换工具"), action: #selector(conversion), keyEquivalent: "")
            item.image = MenuSymbol.image("arrow.triangle.2.circlepath")
            item.target = self
            item.state = input.conversionText == nil ? .off : .on
        }
        if let catalog = KeyboardCatalog.bundled {
            let categories = [(keyboardString("符号"), catalog.symbols, "number"),
                              (keyboardString("表情"), catalog.emoji, "face.smiling"),
                              (keyboardString("颜文字"), catalog.emoticons, "face.dashed")]
            for (title, groups, symbol) in categories {
                let category = submenu(title, in: menu, symbol: symbol)
                for group in groups {
                    let section = submenu(group.title, in: category)
                    sections[ObjectIdentifier(section)] = .symbols(group.items)
                    section.delegate = self
                }
            }
        }
        if clipboardAllowed {
            if !menu.items.isEmpty { menu.addItem(.separator()) }
            let paste = menu.addItem(withTitle: keyboardString("粘贴并保存"),
                                     action: #selector(pasteAndSave), keyEquivalent: "")
            paste.target = self
            paste.image = MenuSymbol.image("doc.on.clipboard")
            for phrases in [false, true] {
                let title = phrases ? keyboardString("常用语") : keyboardString("剪贴板")
                let section = submenu(title, in: menu, symbol: phrases ? "text.quote" : "list.clipboard")
                sections[ObjectIdentifier(section)] = .clips(phrases: phrases)
                section.delegate = self
            }
        }
        menu.popUp(positioning: nil, at: point, in: nil)
        // Discard the local menu's payloads as soon as tracking finishes.
        sections.removeAll()
        menu.removeAllItems()
        self.input = nil
    }

    func dismiss() {
        input = nil
        menu.cancelTrackingWithoutAnimation()
    }

    private func submenu(_ title: String, in parent: NSMenu, symbol: String? = nil) -> NSMenu {
        let entry = parent.addItem(withTitle: title, action: nil, keyEquivalent: "")
        if let symbol { entry.image = MenuSymbol.image(symbol) }
        let child = NSMenu(title: title)
        entry.submenu = child
        return child
    }

    func menuNeedsUpdate(_ menu: NSMenu) {
        guard input != nil, let contents = sections[ObjectIdentifier(menu)] else { return }
        switch contents {
        case .symbols(let values):
            guard menu.numberOfItems == 0 else { return }
            for value in values {
                let item = menu.addItem(withTitle: value, action: #selector(insertSymbol), keyEquivalent: "")
                item.attributedTitle = NSAttributedString(string: value, attributes: [.font: NSFont.systemFont(ofSize: 17)])
                item.target = self
            }
        case .clips(let phrases):
            menu.removeAllItems()
            guard clipboardAllowed else { return }
            do {
                let entries = try ClipStore(root: KeyboardStorage.sharedRoot).entries(phrases: phrases)
                var pinned = false
                for clip in entries {
                    if pinned && !clip.pinned { menu.addItem(.separator()) }
                    pinned = clip.pinned
                    let line = clip.masked.prefix(100).split(whereSeparator: \.isWhitespace).joined(separator: " ")
                    let title = line.count > 40 ? String(line.prefix(39)) + "…" : line
                    let item = menu.addItem(withTitle: title.isEmpty ? "…" : title,
                                            action: #selector(insertClip), keyEquivalent: "")
                    item.target = self
                    item.representedObject = clip
                    if clip.sensitive {
                        item.image = MenuSymbol.image("lock.fill")
                        item.setAccessibilityLabel(keyboardString("敏感条目"))
                    } else if clip.pinned { item.image = MenuSymbol.image("pin.fill") }
                }
                if entries.isEmpty { menu.addItem(withTitle: keyboardString("暂无内容"), action: nil, keyEquivalent: "") }
            } catch {
                if DeviceKeychain.personal.needsAuthorization {
                    let entry = menu.addItem(withTitle: keyboardString("授权访问个人数据…"),
                                             action: #selector(authorize), keyEquivalent: "")
                    entry.image = MenuSymbol.image("key")
                    entry.target = self
                } else {
                    menu.addItem(withTitle: keyboardString("无法读取剪贴板记录"), action: nil, keyEquivalent: "")
                }
            }
        }
    }

    @objc private func authorize() {
        guard clipboardAllowed else { return }
        Task { try? await DeviceKeychain.personal.authorize() }
    }

    @objc private func conversion() { if input != nil { convert?() } }

    @objc private func insertSymbol(_ sender: NSMenuItem) { input?.insert(sender.title) }

    @objc private func insertClip(_ sender: NSMenuItem) {
        guard clipboardAllowed, let clip = sender.representedObject as? ClipEntry else { return }
        input?.insert(clip.text)
    }

    @objc private func pasteAndSave() {
        guard let input, clipboardAllowed, let value = NSPasteboard.general.string(forType: .string) else { return }
        _ = try? ClipStore(root: KeyboardStorage.sharedRoot).add(value)
        input.insert(value)
    }
}
