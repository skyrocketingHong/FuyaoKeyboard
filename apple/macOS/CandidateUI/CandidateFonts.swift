// SPDX-License-Identifier: LGPL-2.1-or-later
import AppKit
import CoreText

/// Keep each selected face intact. Core Text shapes the entire string, including
/// combining marks and emoji sequences, before falling back to the system catalog.
@MainActor
struct CandidateFonts {
    private let faces: [NSFontDescriptor]

    init(names: [String]) {
        var seen = Set<String>()
        faces = names.compactMap { name in
            guard !name.isEmpty, !name.hasPrefix("."), seen.insert(name).inserted else { return nil }
            return NSFont(name: name, size: NSFont.systemFontSize)?.fontDescriptor
        }
    }

    func font(size: CGFloat, weight: NSFont.Weight, monospacedDigits: Bool = false) -> NSFont {
        let system = monospacedDigits
            ? NSFont.monospacedDigitSystemFont(ofSize: size, weight: weight)
            : NSFont.systemFont(ofSize: size, weight: weight)
        guard let first = faces.first else { return system }
        let fallback = Array(faces.dropFirst()) + [system.fontDescriptor]
        var descriptor = first.addingAttributes([.cascadeList: fallback])
        if monospacedDigits {
            let spacing: [NSFontDescriptor.FeatureKey: Int] = [
                .typeIdentifier: kNumberSpacingType, .selectorIdentifier: kMonospacedNumbersSelector
            ]
            descriptor = descriptor.addingAttributes([.featureSettings: [spacing]])
        }
        return NSFont(descriptor: descriptor, size: size) ?? system
    }
}
