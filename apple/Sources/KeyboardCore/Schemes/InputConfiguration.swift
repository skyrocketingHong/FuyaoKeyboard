// SPDX-License-Identifier: LGPL-2.1-or-later
import Foundation

/// Prediction is a keyboard capability. Wanxiang is a separate Rime grammar
/// compiled into the Fuyao full Pinyin schema at deployment.
public enum InputMode: String, CaseIterable, Codable, Sendable {
    case traditional, smart, hybrid, apple

    public var title: LocalizedStringResource {
        switch self {
        case .traditional: "传统输入"
        case .smart: "智能输入"
        case .hybrid: "混合增强"
        case .apple: "Apple Intelligence"
        }
    }

    public var predictor: PredictionMode {
        switch self {
        case .traditional: .traditional
        case .smart, .hybrid: .local
        case .apple: .apple
        }
    }
}

public struct InputConfiguration: Equatable, Codable, Sendable {
    public var mode: InputMode
    public var optionalWanxiang: Bool
    public var usesWanxiang: Bool {
        switch mode {
        case .traditional, .apple: optionalWanxiang
        case .smart: false
        case .hybrid: true
        }
    }

    public init(mode: InputMode = .hybrid, optionalWanxiang: Bool = true) {
        self.mode = mode
        self.optionalWanxiang = optionalWanxiang
    }

    /// Old local prediction ran alongside the grammar; retain that combination.
    public static func initial(_ defaults: UserDefaults = KeyboardStorage.defaults) -> Self {
        let saved = defaults.string(forKey: "predictionMode") ?? ""
        return Self(mode: InputMode(rawValue: saved) ?? .hybrid,
                    optionalWanxiang: defaults.object(forKey: "optionalWanxiang") as? Bool ?? true)
    }
}

public struct WanxiangStatus: Codable, Sendable, Equatable {
    public let version: String
    public let bytes: Int
    public let installed: Bool
    public let enabled: Bool
    public let packageVersion: String?
}

struct SchemeRuntime: Equatable {
    let folder: URL?
    let input: InputConfiguration?
}
