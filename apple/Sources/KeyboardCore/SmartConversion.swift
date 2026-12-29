import CConversion
import Foundation

/// Uses only the bundled rules, with no editor or prediction state.
@MainActor public enum SmartConversion {
    public static func results(_ text: String, manual: Bool = false, pinyin: Bool = false) -> [String] {
        guard !text.isEmpty, text.utf8.count <= 576,
              !text.unicodeScalars.contains(where: { CharacterSet.controlCharacters.contains($0) }),
              let raw = fy_convert(text, manual, pinyin) else { return [] }
        defer { free(raw) }
        return String(cString: raw).split(separator: "\n").compactMap { item -> String? in
            guard item.first == "\t" else { return String(item) }
            if item == "\tuuid" { return UUID().uuidString.lowercased() }
            let date = item.dropFirst().split(separator: "-").compactMap { Int($0) }
            guard date.count == 3,
                  let day = Calendar(identifier: .gregorian).date(from: DateComponents(
                    year: date[0], month: date[1], day: date[2], hour: 12)) else { return nil }
            let formatter = DateFormatter()
            formatter.locale = Locale(identifier: "zh_CN")
            formatter.calendar = Calendar(identifier: .chinese)
            formatter.dateFormat = "U年MMMMd日"
            return formatter.string(from: day)
        }
    }
}
