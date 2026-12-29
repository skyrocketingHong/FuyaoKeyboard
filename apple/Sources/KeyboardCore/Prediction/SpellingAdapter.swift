// SPDX-License-Identifier: LGPL-2.1-or-later
import Foundation

/// Like the Android adapter, expand only known encodings. Multiple plausible
/// readings require a matching native candidate before the model may use one.
struct SpellingAdapter {
    private static let digits = Array("22233344455566677778889999".utf8)
    private static let initials = ["zh": "v", "ch": "i", "sh": "u"]
    private static let finals = [
        "ai": "d", "an": "j", "ang": "h", "ao": "c", "ei": "w", "en": "f", "eng": "g",
        "ong": "s", "ou": "z", "ia": "x", "ian": "m", "iang": "l", "iao": "n", "ie": "p",
        "in": "b", "ing": "k", "iong": "s", "iu": "q", "ua": "x", "uai": "k", "uan": "r",
        "uang": "l", "ue": "t", "ve": "t", "ui": "v", "un": "y", "uo": "o"
    ]
    private var numeric = [String: [String]]()
    private var flypy = [String: [String]]()

    init(syllables: [String]) {
        for sound in syllables where sound.wholeMatch(of: /[a-z]{1,6}/) != nil {
            let code = String(decoding: sound.utf8.map { Self.digits[Int($0) - 97] }, as: UTF8.self)
            numeric[code, default: []].append(sound)
            let vowel = "aoe".contains(sound.first!)
            if vowel, sound.count <= 2 {
                flypy[sound.count == 1 ? sound + sound : sound, default: []].append(sound)
                continue
            }
            let initial = Self.initials[String(sound.prefix(2))]
            let tail = String(sound.dropFirst(vowel ? 0 : (initial == nil ? 1 : 2)))
            guard let final = tail.count == 1 ? tail : Self.finals[tail] else { continue }
            flypy[(initial ?? String(sound.prefix(1))) + final, default: []].append(sound)
        }
    }

    static func supports(_ schema: String, code: String) -> Bool {
        switch schema {
        case "t9": return code.wholeMatch(of: /[2-9]{2,64}/) != nil
        case "double_pinyin_flypy": return code.wholeMatch(of: /(?:[a-z]{2}){1,32}/) != nil
        default: return false
        }
    }

    func resolve(_ code: String, schema: String, native: [Candidate], graph: PinyinGraph) -> String? {
        guard Self.supports(schema, code: code) else { return nil }
        let keys = Array(code.utf8)
        let numericInput = schema == "t9"
        let table = numericInput ? numeric : flypy
        var paths = [[[String]]](repeating: [], count: keys.count + 1)
        paths[0] = [[]]
        for end in 1...keys.count {
            let sizes = numericInput ? 1...6 : 2...2
            var options = [[String]]()
            for size in sizes where end >= size && !paths[end - size].isEmpty {
                let key = String(decoding: keys[(end - size)..<end], as: UTF8.self)
                for sound in table[key] ?? [] {
                    for prefix in paths[end - size] where prefix.count < 32 {
                        guard options.count < 512, !Task.isCancelled else { return nil }
                        options.append(prefix + [sound])
                    }
                }
            }
            var seen = Set<String>()
            for option in options.sorted(by: { $0.count < $1.count }) {
                let reading = option.joined()
                if reading.utf8.count <= 128 && seen.insert(reading).inserted { paths[end].append(option) }
                if paths[end].count == 16 { break }
            }
        }
        let possible = paths[keys.count]
        if possible.count == 1 { return possible[0].joined() }
        for word in native.prefix(8) {
            let matches = possible.filter { graph.contains(word.text, syllables: $0) }
            if !matches.isEmpty { return matches.count == 1 ? matches[0].joined() : nil }
        }
        return nil
    }
}
