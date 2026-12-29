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

    public static func title(_ key: String) -> String {
        switch key {
        case "simplification": String(localized: "简化字")
        case "traditionalization": String(localized: "繁体字")
        case "full_shape": String(localized: "全角字符")
        case "ascii_punct": String(localized: "英文标点")
        case "ascii_mode": String(localized: "英文直输")
        case "emoji": String(localized: "表情")
        default: key
        }
    }
}
