// SPDX-License-Identifier: LGPL-2.1-or-later
import AppKit
import KeyboardCore
import Testing
@testable import MacCandidateUI

@Test func legacyPanelBackgroundDoesNotMaskTheNewGlassOrResetTheSkin() throws {
    var old = CandidateStyle()
    old[.columns] = 9
    old.fontNames = ["Example"]
    old.setColor(.red, for: .background, dark: false)
    var json = try #require(JSONSerialization.jsonObject(with: old.encoded) as? [String: Any])
    json["sizes"] = ["columns": 9, "opacity": 100]
    for enabled in [false, true] {
        json["blur"] = enabled
        let style = CandidateStyle.load(try JSONSerialization.data(withJSONObject: json))
        #expect(style.material == .regular && style[.glassTint] == 0)
        #expect(style[.columns] == 9 && style.fontNames == old.fontNames)
        #expect(style.overrideColor(.background, dark: false) == old.overrideColor(.background, dark: false))
    }
}

@Test func retiredBackgroundControlsAloneDoNotEnableReset() throws {
    var json = try #require(JSONSerialization.jsonObject(with: CandidateStyle().encoded) as? [String: Any])
    json["blur"] = false
    json["sizes"] = ["opacity": 95]
    var style = CandidateStyle.load(try JSONSerialization.data(withJSONObject: json))
    #expect(style.isDefault)
    style.window = .systemGrid
    #expect(!style.isDefault)
    style.window = .fuyao
    #expect(style.isDefault)
    style[.glassTint] = 25
    #expect(!style.isDefault)
}

@Test func candidateSearchDistinguishesGlassStrengthFromTheColorPicker() {
    let locale = Locale(identifier: "zh-Hans")
    #expect(CandidateStyle.Group.matching("玻璃", locale: locale) == .effects)
    #expect(CandidateStyle.Group.matching("玻璃着色", locale: locale) == .colors)
    #expect(CandidateStyle.Group.matching("玻璃着色强度", locale: locale) == .effects)
    #expect(CandidateStyle.Group.matching("Liquid Glass", locale: locale) == .effects)
    #expect(CandidateStyle.Group.matching("系统网格", locale: locale) == .layout)
    #expect(CandidateStyle.Group.matching("IMKCandidates", locale: locale) == .layout)
}

@MainActor @Test func wholeCandidateSurfaceUsesOneNativeGlassAndRetainsItsContent() throws {
    let view = CandidateView()
    let glass = try #require(view.subviews.first as? NSGlassEffectView)
    let content = try #require(glass.contentView)
    #expect(view.subviews.count == 1)
    var style = CandidateStyle()
    style.glassInteraction = true
    style.setColor(NSColor(srgbRed: 0, green: 0, blue: 1, alpha: 0.5), for: .background, dark: true)
    for mode in [CandidateStyle.Material.regular, .clear, .regular] {
        style.material = mode
        style[.glassTint] = mode == .clear ? 40 : 0
        let saved = CandidateStyle.load(style.encoded)
        #expect(saved == style)
        view.configure(style: saved, expanded: true, canExpand: true, tab: .frequency, preedit: "",
                       page: 0, last: true, conversion: false, darkOverride: true)
        let word = Candidate(index: 57, text: "示例")
        let button = view.addWord(word)
        view.finishUpdates()
        view.applyGlass(opaque: false, reduceMotion: false)
        #expect(glass.contentView === content && button.isDescendant(of: content))
        #expect(glass.style == (mode == .regular ? .regular : .clear))
        #expect(glass.effectIsInteractive && content.layer?.backgroundColor == nil)
        if mode == .clear {
            let color = try #require(glass.tintColor)
            #expect(abs(color.alphaComponent - 0.2) < 0.005)
        } else { #expect(glass.tintColor == nil) }
        let size = view.contentSize
        view.revealSize = size
        for height: CGFloat in [29, 97, 183, 72, 29] {
            view.frame.size = NSSize(width: size.width, height: height)
            view.layoutSubtreeIfNeeded()
            #expect(glass.frame == view.bounds)
            #expect(glass.cornerRadius == min(style[.corner], height / 2))
            #expect(view.shortcut(1) == word)
        }
        view.revealSize = nil
        view.applyGlass(opaque: false, reduceMotion: true)
        #expect(!glass.effectIsInteractive)
        view.applyGlass(opaque: true, reduceMotion: false)
        #expect(glass.tintColor == nil && content.layer?.backgroundColor?.alpha == 1)
        #expect(content.appearance == view.effectiveAppearance)
        #expect(!glass.effectIsInteractive)
    }
}
