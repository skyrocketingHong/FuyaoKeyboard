// Format 4 shares the token costs and 1120-element input layout with HybridCodec.kt.
import CoreML
import Foundation

struct HybridCodec {
    let tokens: [String]
    let costs: [Int]
    let ids: [String: Int]
    let sounds: [String: Int]

    init(folder: URL) throws {
        func read<T: Decodable>(_ name: String) throws -> T {
            try JSONDecoder().decode(T.self, from: Data(contentsOf: folder.appending(path: name + ".json")))
        }
        let tokens: [String] = try read("vocabulary")
        self.tokens = tokens
        costs = try read("costs")
        let syllables: [String] = try read("syllables")
        guard tokens.count == 16384, costs.count == tokens.count,
              tokens.prefix(4) == ["<pad>", "<unk>", "<bos>", "<eos>"],
              (0..<256).allSatisfy({ tokens[$0 + 128] == String(format: "<0x%02X>", $0) }),
              tokens.dropFirst(384).allSatisfy({ (1...8).contains($0.unicodeScalars.count) }),
              costs.allSatisfy({ (1...65535).contains($0) }),
              (1...510).contains(syllables.count), Set(syllables).count == syllables.count
        else { throw ModelFailure.invalidPackage }
        ids = Dictionary(tokens.enumerated().dropFirst(384).map { ($1, $0) }, uniquingKeysWith: min)
        sounds = Dictionary(uniqueKeysWithValues: syllables.enumerated().map { ($1, $0 + 2) })
    }

    private func split(_ text: String, width: Int, cost: (String) -> Int?) -> [String] {
        let chars = Array(text.unicodeScalars)
        var best = [Int](repeating: Int.max, count: chars.count + 1)
        var from = [Int](repeating: 0, count: best.count)
        best[0] = 0
        for i in chars.indices {
            var part = ""
            for j in i..<min(i + width, chars.count) {
                part.unicodeScalars.append(chars[j])
                if let penalty = cost(part), best[i] + penalty < best[j + 1] {
                    best[j + 1] = best[i] + penalty
                    from[j + 1] = i
                }
            }
        }
        var result = [String]()
        var end = chars.count
        while end > 0 {
            result.append(String(String.UnicodeScalarView(chars[from[end]..<end])))
            end = from[end]
        }
        return result.reversed()
    }

    func encode(_ text: String) -> [Int] {
        split(text, width: 8) { token in
            ids[token].map { costs[$0] } ?? (token.unicodeScalars.count == 1 ? 65536 : nil)
        }.flatMap { token in
            ids[token].map { [$0] } ?? token.utf8.map { Int($0) + 128 }
        }
    }

    func pack(_ prefix: [Int], _ raw: String, _ words: [Candidate], _ scores: [Double]) -> [Int] {
        var packed = [Int](repeating: 0, count: 1120)
        for (i, token) in prefix.enumerated() { packed[i] = token }
        let code = String(raw.lowercased().filter { $0.isASCII && $0.isLetter }.prefix(128))
        let chunks = split(code, width: 6) { sounds[$0] != nil ? 1 : ($0.count == 1 ? 8 : nil) }
        var offset = 0
        for (i, chunk) in chunks.enumerated() {
            if i < 32 { packed[192 + i] = sounds[chunk] ?? 1 }
            for letter in chunk.utf8 {
                packed[64 + offset] = Int(letter) - 96
                packed[224 + offset] = min(32, i + 1)
                offset += 1
            }
        }
        for (i, item) in words.enumerated() {
            let start = 352 + 48 * i
            let word = item.text
            for (n, scalar) in word.unicodeScalars.prefix(32).enumerated() {
                packed[start + n] = ids[String(scalar)] ?? 1
            }
            let values = [
                Int((max(-32, min(0, scores[i])) * 100).rounded()), i + 1, 0, 0, 0, 0,
                word.unicodeScalars.count, encode(word).count, i == 0 ? 1 : 0, 0,
                word.contains(where: { $0.isASCII && $0.isLetter }) ? 1 : 0, 0, 0, 0,
                chunks.count, word.count == words.first?.text.count ? 1 : 0
            ]
            packed.replaceSubrange((start + 32)..<(start + 48), with: values)
        }
        return packed
    }
}

/// Isolated by ModelStore. KV buffers are local to one request, never shared across clients.
final class FormatFour {
    let folder: URL
    private let codec: HybridCodec
    private let decoder: MLModel
    private let joint: MLModel
    private let future: MLModel

    init(folder: URL) throws {
        self.folder = folder
        codec = try HybridCodec(folder: folder)
        let config = MLModelConfiguration()
        config.computeUnits = .cpuAndNeuralEngine
        func model(_ name: String) throws -> MLModel {
            try MLModel(contentsOf: folder.appending(path: name + ".mlmodelc"), configuration: config)
        }
        decoder = try model("Decoder")
        joint = try model("Joint")
        future = try model("Future")
    }

    private func vector(_ values: [Int], row: Bool = false) throws -> MLMultiArray {
        let size = NSNumber(value: values.count)
        let result = try MLMultiArray(shape: row ? [1, size] : [size], dataType: .int32)
        for (i, value) in values.enumerated() { result[i] = NSNumber(value: value) }
        return result
    }

    private func values(_ output: MLFeatureProvider, _ name: String, _ count: Int) throws -> [Double] {
        guard let array = output.featureValue(for: name)?.multiArrayValue, array.count == count else {
            throw ModelFailure.invalidOutput
        }
        let result = (0..<count).map { array[$0].doubleValue }
        guard result.allSatisfy(\.isFinite) else { throw ModelFailure.invalidOutput }
        return result
    }

    func infer(context: String, code: String, words: [Candidate]) throws -> [Candidate] {
        let prefix = [2] + codec.encode(String(context.suffix(64))).suffix(63)
        let tokens = Array(prefix)
        let empty = try MLMultiArray(shape: [12, 4, 64, 64], dataType: .float32)
        empty.withUnsafeMutableBytes { buffer, _ in _ = buffer.initializeMemory(as: UInt8.self, repeating: 0) }
        func step(_ id: Int, _ pos: Int, _ cache: MLMultiArray) throws -> (MLMultiArray, MLMultiArray, [Double]) {
            try Task.checkCancellation()
            let input = try MLDictionaryFeatureProvider(dictionary: [
                "token": vector([id]), "position": vector([pos]), "history": cache
            ])
            let out = try decoder.prediction(from: input)
            guard let next = out.featureValue(for: "cache")?.multiArrayValue, next.count == empty.count,
                  let hidden = out.featureValue(for: "hidden")?.multiArrayValue, hidden.count == 512 else {
                throw ModelFailure.invalidOutput
            }
            return (next, hidden, try values(out, "logits", 16384))
        }
        var result = try step(2, 0, empty)
        for i in tokens.indices.dropFirst() { result = try step(tokens[i], i, result.0) }
        if words.isEmpty {
            let draft = try future.prediction(from: MLDictionaryFeatureProvider(dictionary: ["features": result.1]))
            let proposals = try values(draft, "proposals", 32768)
            let stops = try values(draft, "stops", 2)
            let top = result.2.indices.filter { index in
                index >= 384 && codec.tokens[index].wholeMatch(of: /[㐀-鿿，。？！、]{1,8}/) != nil
            }.sorted { result.2[$0] > result.2[$1] }.prefix(16)
            var suggestions = top.map { codec.tokens[$0] }
            if let first = top.first, tokens.count < 64, stops[0] < 0.5 {
                let next = try step(first, tokens.count, result.0).2
                if let id = next.indices.max(by: { next[$0] < next[$1] }),
                   id == proposals.indices.prefix(16384).max(by: { proposals[$0] < proposals[$1] }),
                   id >= 384, codec.tokens[id].wholeMatch(of: /[㐀-鿿]{1,8}/) != nil {
                    let phrase = codec.tokens[first] + codec.tokens[id]
                    if !suggestions.contains(phrase) { suggestions.insert(phrase, at: 1) }
                }
            }
            return suggestions.prefix(16).enumerated().map { Candidate(index: -1 - $0, text: $1) }
        }
        let pool = Array(words.prefix(16))
        let scores = try pool.map { item in
            var state = result
            let ids = codec.encode(String(item.text.prefix(32)))
            var sum = 0.0
            for (offset, id) in ids.enumerated() {
                let logits = state.2
                let high = logits.max() ?? 0
                sum += logits[id] - high - log(logits.reduce(0) { $0 + exp($1 - high) })
                if offset + 1 == ids.count || tokens.count + offset >= 64 {
                    return sum / Double(offset + 1)
                }
                state = try step(id, tokens.count + offset, state.0)
            }
            return -32.0
        }
        guard scores.allSatisfy(\.isFinite) else { throw ModelFailure.invalidOutput }
        let packed = codec.pack(tokens, code, pool, scores)
        let input = try MLDictionaryFeatureProvider(dictionary: ["packed": vector(packed, row: true)])
        let deltas = try values(joint.prediction(from: input), "scores", 48)
        let order = pool.indices.sorted { scores[$0] + deltas[3 * $0] > scores[$1] + deltas[3 * $1] }
        guard let best = order.first, scores[best] + deltas[3 * best] > deltas[1] else { return words }
        return order.map { pool[$0] } + words.dropFirst(pool.count)
    }
}
