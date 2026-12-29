// SPDX-License-Identifier: LGPL-2.1-or-later
import Foundation

// Each host and input target supplies the same Localizable table. Identifiers
// used by Rime and shared preferences stay independent of the display language.
public extension PredictionMode {
    var title: LocalizedStringResource {
        switch self {
        case .traditional: "传统模型"
        case .local: "本地小模型"
        case .apple: "Apple Intelligence"
        }
    }
}

public extension CandidateFilter {
    var title: LocalizedStringResource {
        switch self {
        case .all: "全部"
        case .han: "单字"
        case .radical: "部首"
        case .strokes: "笔画"
        case .emoji: "表情"
        }
    }
}

public enum SchemaOptions {
    public static let standard = ["simplification", "full_shape", "ascii_punct"]

    @MainActor public static func title(_ key: String) -> String {
        switch key {
        case "simplification": keyboardString("简化字")
        case "traditionalization": keyboardString("繁体字")
        case "full_shape": keyboardString("全角字符")
        case "ascii_punct": keyboardString("英文标点")
        case "ascii_mode": keyboardString("英文直输")
        case "emoji": keyboardString("表情")
        default: key
        }
    }
}
