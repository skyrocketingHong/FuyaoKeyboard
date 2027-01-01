// SPDX-License-Identifier: LGPL-2.1-or-later
import AppKit
import Carbon
import KeyboardCore

/// Runs in the resident input method, including when another source is selected.
/// Only app activation and TIS notifications drive automatic keyboard changes.
@MainActor
final class SourceMonitor: NSObject, NSMenuDelegate {
    static let shared = SourceMonitor()
    private let indicator = SourceIndicator()
    private var rules = SourceRules(options: .current)
    private var options: SourceOptions { rules.options }
    private var activation: Task<Void, Never>?
    private var pendingSwitch: Task<Void, Never>?
    private var corrections = SourceSwitchBudget()
    private var changedWhileActivating = false
    private var generation = 0
    private var statusItem: NSStatusItem?
    private var suspended = false
    private var caps = false
    private weak var client: InputController?

    private var front: NSRunningApplication? {
        guard !suspended, !IsSecureEventInputEnabled(),
              let app = NSWorkspace.shared.frontmostApplication, app.activationPolicy == .regular,
              let id = app.bundleIdentifier, !id.isEmpty,
              id != Bundle.main.object(forInfoDictionaryKey: "FuyaoSettingsID") as? String else { return nil }
        return app
    }

    func start() {
        let workspace = NSWorkspace.shared.notificationCenter
        workspace.addObserver(self, selector: #selector(activated), name: NSWorkspace.didActivateApplicationNotification, object: nil)
        workspace.addObserver(self, selector: #selector(suspend), name: NSWorkspace.sessionDidResignActiveNotification, object: nil)
        workspace.addObserver(self, selector: #selector(resume), name: NSWorkspace.sessionDidBecomeActiveNotification, object: nil)
        let center = DistributedNotificationCenter.default()
        center.addObserver(self, selector: #selector(sourceChanged), name: .init(kTISNotifySelectedKeyboardInputSourceChanged as String), object: nil)
        center.addObserver(self, selector: #selector(settingsChanged), name: SourceOptions.changed, object: nil)
        caps = NSEvent.modifierFlags.contains(.capsLock)
        updateMenu()
        // Launching the IME can itself be a manual choice. Only a hard lock
        // may override it, never a default that applies on entering an app.
        if let app = front { reconcile(app, activating: false, changed: true) }
    }

    private func cancelPending() {
        generation &+= 1
        activation?.cancel()
        pendingSwitch?.cancel()
        activation = nil
        pendingSwitch = nil
        changedWhileActivating = false
        corrections = SourceSwitchBudget()
    }

    @objc private func suspend(_ note: Notification) {
        suspended = true
        cancelPending()
        indicator.hide(immediately: true)
    }

    @objc private func resume(_ note: Notification) {
        suspended = false
        activated(note)
    }

    @objc private func settingsChanged(_ note: Notification? = nil) {
        let next = SourceOptions.current
        guard next != options else { return }
        let rulesChanged = next.rules != options.rules || next.enabled != options.enabled || next.defaultID != options.defaultID
        rules.replace(next)
        updateMenu()
        if !next.showIndicator { indicator.hide() }
        if rulesChanged {
            cancelPending()
            if let app = front { reconcile(app, activating: false, changed: false) }
        } else if let source = MacInputSource.current {
            present(source, trigger: false)
        }
    }

    @objc private func activated(_ note: Notification) {
        cancelPending()
        indicator.hide(immediately: true)
        // An app activation also resamples shared defaults if a suspended
        // process missed the settings notification.
        let next = SourceOptions.current
        if next != options { rules.replace(next); updateMenu() }
        guard let app = front else { return }
        activation = Task { [weak self] in
            // Let macOS restore the document's keyboard first. A second activation
            // invalidates this request, even if the same app becomes active again.
            do { try await Task.sleep(for: .milliseconds(90)) } catch { return }
            guard let self else { return }
            activation = nil
            guard front == app else { return }
            reconcile(app, activating: true, changed: changedWhileActivating)
        }
    }

    @objc private func sourceChanged(_ note: Notification) {
        guard let app = front else { indicator.hide(immediately: true); return }
        if activation != nil { changedWhileActivating = true; return }
        guard pendingSwitch == nil else { return }
        reconcile(app, activating: false, changed: true)
    }

    private func reconcile(_ app: NSRunningApplication, activating: Bool, changed: Bool) {
        guard let bundle = app.bundleIdentifier, let current = MacInputSource.current else { return }
        let rule = options.rules[bundle]
        if options.enabled && (rule != nil || !options.defaultID.isEmpty) {
            let available = MacInputSource.available
            if let wanted = rules.target(for: bundle, current: current.id, enabled: Set(available.map(\.id)), activating: activating),
               let source = available.first(where: { $0.id == wanted }),
               activating || corrections.allow(at: .now) {
                apply(source, in: app)
                return
            }
            if changed { rules.record(current.id, for: bundle) }
        }
        present(current, trigger: changed || (activating && options.showOnActivation))
    }

    private func apply(_ source: MacInputSource, in app: NSRunningApplication) {
        // Schedule before TIS can synchronously notify us. A cancelled older
        // request must not clear another app's pending selection.
        let revision = generation
        pendingSwitch = Task { [weak self] in
            await Task.yield()
            guard let self, generation == revision, !Task.isCancelled else { return }
            defer { if generation == revision { pendingSwitch = nil } }
            guard front == app, let bundle = app.bundleIdentifier else { return }
            let locked = options.rules[bundle]?.behavior == .locked
            for attempt in 0..<(locked ? 2 : 1) {
                guard !Task.isCancelled, front == app, generation == revision else { return }
                if MacInputSource.current?.id == source.id { break }
                if attempt > 0, !corrections.allow(at: .now) { break }
                guard source.select() else { break }
                for _ in 0..<5 {
                    do { try await Task.sleep(for: .milliseconds(40)) } catch { return }
                    if MacInputSource.current?.id == source.id { break }
                }
            }
            guard front == app, !Task.isCancelled, generation == revision, let actual = MacInputSource.current else { return }
            rules.record(actual.id, for: bundle)
            present(actual, trigger: true)
        }
    }

    func focus(_ controller: InputController) {
        client = controller
        if let current = MacInputSource.current { present(current, trigger: options.showOnFocus || indicator.isShowing) }
    }

    func blur(_ controller: InputController) {
        guard client === controller else { return }
        client = nil
        if options.position == .caret, MacInputSource.current?.isFuyao == true { indicator.hide() }
    }

    func moved(_ controller: InputController, to rect: NSRect? = nil) {
        guard client === controller, options.position == .caret, indicator.isShowing,
              let rect = rect ?? controller.sourceCaret else { return }
        indicator.reposition(at: rect)
    }

    func languageChanged() {
        if let source = MacInputSource.current { present(source, trigger: true) }
    }

    func modifiersChanged(_ flags: NSEvent.ModifierFlags) {
        let next = flags.contains(.capsLock)
        guard next != caps else { return }
        caps = next
        if options.showCapsLock { languageChanged() }
    }

    private func present(_ source: MacInputSource, trigger: Bool) {
        guard let app = front, let id = app.bundleIdentifier else { indicator.hide(immediately: true); return }
        let rule = options.rules[id]
        let locked = options.enabled && rule?.behavior == .locked && rule?.sourceID == source.id
        let english = client?.sourceIsEnglish == true
        caps = NSEvent.modifierFlags.contains(.capsLock)
        guard statusItem != nil || options.showIndicator && (trigger || options.duration == 0) else { return }
        let info = source.content(english: english, locked: locked, capsLock: options.showCapsLock && caps,
                                  includeIcon: options.style != .compact)
        if let button = statusItem?.button {
            let image = info.icon?.copy() as? NSImage
            if let image, image.size.height > 0 {
                let height: CGFloat = source.isFuyao && !english ? 16 : 17
                image.size = NSSize(width: height * image.size.width / image.size.height, height: height)
            }
            button.image = locked ? MenuSymbol.image("keyboard.lock.fill") : image
            button.title = options.style == .icon && image != nil && !locked ? "" : info.glyph
            button.imagePosition = button.title.isEmpty ? .imageOnly : .imageLeading
            button.toolTip = info.accessibilityTitle
            button.setAccessibilityLabel(info.accessibilityTitle)
        }
        guard options.showIndicator && (trigger || options.duration == 0) else { return }
        let caret = options.position == .caret && source.isFuyao ? client?.sourceCaret : nil
        indicator.show(info, style: options.style, position: options.position, duration: options.duration, caret: caret)
    }

    private func updateMenu() {
        if options.showInMenuBar && statusItem == nil {
            let item = NSStatusBar.system.statusItem(withLength: NSStatusItem.variableLength)
            let menu = NSMenu()
            menu.delegate = self
            item.menu = menu
            item.button?.title = MacInputSource.current?.content(english: client?.sourceIsEnglish == true,
                                                                  locked: false, capsLock: false, includeIcon: false).glyph ?? "⌨"
            statusItem = item
        } else if !options.showInMenuBar, let item = statusItem {
            NSStatusBar.system.removeStatusItem(item)
            statusItem = nil
        }
    }

    var canLock: Bool { options.enabled && front != nil }

    var locked: Bool {
        guard canLock, let id = front?.bundleIdentifier else { return false }
        return options.rules[id]?.behavior == .locked
    }

    @objc func toggleLock() {
        guard canLock, let app = front?.bundleIdentifier, let current = MacInputSource.current else { return }
        var next = SourceOptions.current
        next.toggleLock(for: app, source: current.id)
        next.save()
        settingsChanged()
    }

    @objc func toggleIndicator() {
        var next = SourceOptions.current
        next.showIndicator.toggle()
        next.save()
        settingsChanged()
        if next.showIndicator { languageChanged() }
    }

    @objc private func showSettings() { InputController.openSettings(sources: true) }

    func menuNeedsUpdate(_ menu: NSMenu) {
        menu.removeAllItems()
        func add(_ title: String, _ symbol: String, _ action: Selector) -> NSMenuItem {
            let entry = menu.addItem(withTitle: title, action: action, keyEquivalent: "")
            entry.image = MenuSymbol.image(symbol)
            entry.target = self
            return entry
        }
        menu.autoenablesItems = false
        if let source = MacInputSource.current {
            let info = source.content(english: client?.sourceIsEnglish == true, locked: locked,
                                      capsLock: options.showCapsLock && caps, includeIcon: false)
            menu.addItem(.sectionHeader(title: info.accessibilityTitle))
        }
        let lock = add(locked ? keyboardString("解除此应用的输入法锁定") : keyboardString("锁定此应用的输入法"),
                       locked ? "lock.open" : "keyboard.lock", #selector(toggleLock))
        lock.isEnabled = canLock
        add(keyboardString("显示输入法提示"), "character.cursor.ibeam", #selector(toggleIndicator)).state = options.showIndicator ? .on : .off
        menu.addItem(.separator())
        _ = add(keyboardString("输入法切换与提示"), "gearshape", #selector(showSettings))
    }
}
