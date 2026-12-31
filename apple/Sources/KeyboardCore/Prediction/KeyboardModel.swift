// Core ML package formats 4–6 share the token costs and 1120-element input layout with HybridCodec.kt.
import CoreML
import CryptoKit
import Foundation
#if os(iOS)
import os
#endif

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
              (1...510).contains(syllables.count), Set(syllables).count == syllables.count,
              syllables.allSatisfy({ $0.wholeMatch(of: /[a-z]{1,6}/) != nil })
        else { throw ModelFailure.invalidPackage }
        ids = Dictionary(tokens.enumerated().dropFirst(384).lazy.map { ($1, $0) }, uniquingKeysWith: min)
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

    func pack(_ prefix: [Int], _ raw: String, _ words: [Candidate], _ scores: [Double],
              native: [Candidate], paths: [PinyinGraph.Match]) -> [Int] {
        var packed = [Int](repeating: 0, count: 1120)
        for (i, token) in prefix.enumerated() { packed[i] = token }
        let code = String(raw.lowercased().prefix(128).map { $0.isASCII && $0.isLetter ? $0 : "?" })
        let chunks = split(code, width: 6) { sounds[$0] != nil ? 1 : ($0.count == 1 ? 8 : nil) }
        var offset = 0
        for (i, chunk) in chunks.enumerated() {
            if i < 32 { packed[192 + i] = sounds[chunk] ?? 1 }
            for letter in chunk.utf8 {
                packed[64 + offset] = letter == 63 ? 27 : Int(letter) - 96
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
            let path = paths.first { $0.text == word }
            let pattern = item.editPattern
            let source = pattern.prefix { $0 != ">" }
            let position = source.isEmpty ? 0 : code.range(of: source).map { code.distance(from: code.startIndex, to: $0.lowerBound) + 1 } ?? 0
            let rank = native.firstIndex { $0.text == word }.map { $0 + 1 } ?? 0
            let frequency = path?.frequency
            let values: [Int] = [
                Int(floor(max(-32, min(0, scores[i])) * 100 + 0.5)), rank,
                Int((log1p(Double(frequency ?? 0)) * 100).rounded()), path == nil ? 0 : 1,
                pattern.count, position, word.unicodeScalars.count, encode(word).count,
                word == native.first?.text ? 1 : 0, frequency == nil ? 0 : 1,
                word.contains(where: { $0.isASCII && $0.isLetter }) ? 1 : 0,
                pattern.hasPrefix(">") ? 1 : 0, pattern.hasSuffix(">") ? 1 : 0,
                0, // The Rime substitution probe does not claim a structural edit.
                chunks.count, word.utf16.count == native.first?.text.utf16.count ? 1 : 0
            ]
            packed.replaceSubrange((start + 32)..<(start + 48), with: values)
        }
        return packed
    }
}

/// ModelStore isolates one editor's prefill. Candidate branches stay local to one request.
final class KeyboardModel {
    private let graph: PinyinGraph?
    var hasPaths: Bool { graph != nil }
    var hasLattice: Bool { descriptor.format == 6 }
    private let descriptor: KeyboardModelManifest
    let folder: URL
    private let codec: HybridCodec
    private lazy var adapter = SpellingAdapter(syllables: codec.sounds.sorted { $0.value < $1.value }.map(\.key))
    private let decoder: MLModel
    private var joint: MLModel?
    private var future: MLModel?
    private var prefilled: (tokens: [Int], state: State)?
    private var queryCache: (tokens: [Int], query: [Float])?

    private var reduced: Bool {
        let process = ProcessInfo.processInfo
        return process.isLowPowerModeEnabled || process.thermalState.rawValue >= ProcessInfo.ThermalState.serious.rawValue
    }

    init(folder: URL, knowledge: KnowledgeLexicon? = nil) throws {
        try Self.checkMemory(loading: true)
        self.folder = folder
        let descriptor = try KeyboardModelManifest.read(folder)
        self.descriptor = descriptor
        let runtime = try descriptor.implementation()
        func resource(_ name: String, limit: Int) throws -> Data {
            let url = folder.appending(path: name)
            let file = try url.resourceValues(forKeys: [.fileSizeKey, .isSymbolicLinkKey, .isRegularFileKey])
            guard file.isRegularFile == true, file.isSymbolicLink == false,
                  let size = file.fileSize, (1...limit).contains(size) else { throw ModelFailure.invalidPackage }
            let data = try Data(contentsOf: url)
            guard SHA256.hash(data: data).map({ String(format: "%02x", $0) }).joined() == descriptor.files[name]
            else { throw ModelFailure.invalidPackage }
            return data
        }
        switch runtime {
        case .legacy: graph = nil
        case .v6, .v61:
            let data = try resource(PinyinGraph.file, limit: PinyinGraph.limit)
            let weights = runtime == .v61 ? try SearchWeights(resource(SearchWeights.file, limit: SearchWeights.bytes)) : nil
            let preview = runtime == .v61 && descriptor.architecture?.layers == 6 &&
                descriptor.modelVersion == "7.0.0-preview.1"
            graph = try PinyinGraph(data: data, weights: weights,
                                    knowledge: weights == nil ? nil : knowledge, preview: preview)
        }
        codec = try HybridCodec(folder: folder)
        decoder = try Self.load("Decoder", from: folder, descriptor: descriptor)
    }

    private static func load(_ name: String, from folder: URL, descriptor: KeyboardModelManifest) throws -> MLModel {
        try Task.checkCancellation()
        let config = MLModelConfiguration()
        #if os(iOS)
        // Avoid reserving accelerator resources in the keyboard extension. Use
        // the same backend when the companion app verifies an imported model.
        config.computeUnits = .cpuOnly
        #else
        config.computeUnits = .cpuAndNeuralEngine
        #endif
        let model = try MLModel(contentsOf: folder.appending(path: name + ".mlmodelc"), configuration: config)
        try descriptor.validate(model, name: name)
        return model
    }

    private static func checkMemory(loading: Bool = false) throws {
        try Task.checkCancellation()
        #if os(iOS) && !targetEnvironment(simulator)
        // Headroom for the CPU runtime on cold start, or live decoder states
        // and UI work between tokens. This is not a fixed process limit.
        let required = (loading ? 24 : 6) * 1024 * 1024
        guard os_proc_available_memory() >= required else { throw ModelFailure.lowMemory }
        #endif
    }

    private func vector(_ values: [Int], row: Bool = false) throws -> MLMultiArray {
        let size = NSNumber(value: values.count)
        let result = try MLMultiArray(shape: row ? [1, size] : [size], dataType: .int32)
        result.withUnsafeMutableBufferPointer(ofType: Int32.self) { buffer, _ in
            for (i, value) in values.enumerated() { buffer[i] = Int32(clamping: value) }
        }
        return result
    }

    private func values(_ output: MLFeatureProvider, _ name: String, _ count: Int) throws -> [Float] {
        guard let array = output.featureValue(for: name)?.multiArrayValue, array.count == count else {
            throw ModelFailure.invalidOutput
        }
        // Let Core ML handle strides, including noncontiguous hardware outputs.
        let result = MLShapedArray<Float>(converting: array).scalars
        guard result.allSatisfy(\.isFinite) else { throw ModelFailure.invalidOutput }
        return result
    }

    private struct State {
        let cache: MLMultiArray
        let hidden: MLMultiArray
        let logits: [Float]
    }

    private func step(_ id: Int, _ position: Int, _ history: MLMultiArray) throws -> State {
        try Self.checkMemory()
        return try autoreleasepool {
            let input = try MLDictionaryFeatureProvider(dictionary: [
                "token": vector([id]), "position": vector([position]), "history": history
            ])
            let out = try decoder.prediction(from: input)
            guard let next = out.featureValue(for: "cache")?.multiArrayValue, next.count == history.count,
                  let hidden = out.featureValue(for: "hidden")?.multiArrayValue, hidden.count == 512 else {
                throw ModelFailure.invalidOutput
            }
            return State(cache: next, hidden: hidden, logits: try values(out, "logits", 16384))
        }
    }

    private func start() throws -> State {
        let empty = try MLMultiArray(shape: descriptor.cacheShape.map(NSNumber.init(value:)), dataType: .float32)
        empty.withUnsafeMutableBytes { buffer, _ in _ = buffer.initializeMemory(as: UInt8.self, repeating: 0) }
        return try step(2, 0, empty)
    }

    // Keep only the best 16 eligible tokens. Equal scores preserve vocabulary order.
    private func continuations(_ logits: [Float]) -> [Int] {
        var best = [Int]()
        let eligible = /[㐀-鿿，。？！、]{1,8}/
        for id in 384..<logits.count {
            if best.count == 16, let last = best.last, logits[id] <= logits[last] { continue }
            guard codec.tokens[id].wholeMatch(of: eligible) != nil else { continue }
            let index = best.firstIndex { logits[id] > logits[$0] } ?? best.endIndex
            best.insert(id, at: index)
            if best.count > 16 { best.removeLast() }
        }
        return best
    }

    private func prefix(_ context: String) -> [Int] {
        [2] + Array(codec.encode(String(context.suffix(64))).suffix(63))
    }

    private func prefill(_ tokens: [Int]) throws -> State {
        try Self.checkMemory()
        let cacheable = !reduced
        // Compare actual token IDs. A changed word boundary can retokenize
        // earlier characters even when the editor text simply grew.
        var result: State
        let first: Int
        if cacheable, let saved = prefilled, tokens.starts(with: saved.tokens) {
            result = saved.state
            first = saved.tokens.count
        } else {
            prefilled = nil
            result = try start()
            first = 1
        }
        for i in first..<tokens.count { result = try step(tokens[i], i, result.cache) }
        try Task.checkCancellation()
        if cacheable { prefilled = (tokens, result) }
        return result
    }

    private struct Branch {
        let state: State
        let depth: Int
        let sum: Double
        private let peak: Double
        private let normalizer: Double

        init(state: State, depth: Int = 0, sum: Double = 0) {
            self.state = state
            self.depth = depth
            self.sum = sum
            let high = Double(state.logits.max() ?? 0)
            peak = high
            normalizer = log(state.logits.reduce(0) { $0 + exp(Double($1) - high) })
        }

        func score(_ id: Int) -> Double {
            sum + (Double(state.logits[id]) - peak - normalizer)
        }
    }

    /// Visit the token trie in lexical order. Retain one branching state
    /// for the next path, keeping memory bounded even at 16 layers.
    private func score(_ encoded: [[Int]], pool: [Candidate], prefix: [Int]) throws -> [Double] {
        let base = Branch(state: try prefill(prefix))
        var shared = base
        var scores = [Double](repeating: 0, count: encoded.count)
        let order = encoded.indices.sorted { encoded[$0].lexicographicallyPrecedes(encoded[$1]) }
        for (position, index) in order.enumerated() {
            let tokens = encoded[index]
            var common = 0
            if position + 1 < order.count {
                let next = encoded[order[position + 1]]
                while common + 1 < min(tokens.count, next.count), tokens[common] == next[common] { common += 1 }
            }
            var branch = shared
            if common < branch.depth { shared = base }
            for i in branch.depth..<tokens.count {
                try Task.checkCancellation()
                let sum = branch.score(tokens[i])
                if i + 1 == tokens.count {
                    scores[index] = sum / Double(pool[index].text.unicodeScalars.count)
                } else {
                    let state = try step(tokens[i], prefix.count + i, branch.state.cache)
                    branch = Branch(state: state, depth: i + 1, sum: sum)
                    if branch.depth == common { shared = branch }
                }
            }
        }
        return scores
    }

    func predict(context: String) throws -> [Candidate] {
        let tokens = prefix(context)
        let result = try prefill(tokens)
        try Self.checkMemory()
        let future = try future ?? Self.load("Future", from: folder, descriptor: descriptor)
        self.future = future
        let draft = try future.prediction(from: MLDictionaryFeatureProvider(dictionary: ["features": result.hidden]))
        let proposals = try values(draft, "proposals", 32768)
        let stops = try values(draft, "stops", 2)
        let top = continuations(result.logits)
        var suggestions = top.map { codec.tokens[$0] }
        if let first = top.first, tokens.count < 64, stops[0] < 0.5 {
            let next = try step(first, tokens.count, result.cache).logits
            if let id = next.indices.max(by: { next[$0] < next[$1] }),
               id == proposals.indices.prefix(16384).max(by: { proposals[$0] < proposals[$1] }),
               id >= 384, codec.tokens[id].wholeMatch(of: /[㐀-鿿]{1,8}/) != nil {
                let phrase = codec.tokens[first] + codec.tokens[id]
                if !suggestions.contains(phrase) { suggestions.insert(phrase, at: 1) }
            }
        }
        return suggestions.prefix(16).enumerated().map { Candidate(index: -1 - $0, text: $1) }

    }

    func reset() {
        prefilled = nil
        queryCache = nil
        graph?.reset()
    }

    /// The calling session supplies only the permitted context.
    func generate(code: String, fullPinyin: Bool, context: String = "") throws -> [PinyinGraph.Match] {
        guard fullPinyin, let graph else { self.graph?.reset(); return [] }
        var query: [Float]?
        if graph.enhanced && !context.isEmpty && !reduced {
            let tokens = prefix(context)
            if let saved = queryCache, saved.tokens == tokens {
                query = saved.query
            } else if let vector = graph.contextQuery(tokens: codec.tokens, logits: try prefill(tokens).logits) {
                query = vector
                queryCache = (tokens, vector)
            }
        } else { queryCache = nil }
        return try graph.lookup(code, context: context, reduced: reduced, query: query)
    }

    /// Rime probes supply alternative spellings. Valid abbreviations and
    /// frequent exact paths take precedence over speculative key substitutions.
    func correct(_ proposals: [Candidate], paths: [PinyinGraph.Match]) -> [Candidate] {
        guard !paths.contains(where: {
            $0.abbreviated ? graph?.enhanced != true : ($0.frequency ?? 0) >= 1_000
        }) else { return [] }
        let covered = Set(paths.map(\.text))
        return Array(proposals.lazy.filter { !$0.editPattern.isEmpty && !covered.contains($0.text) }.prefix(3))
    }

    static func scoringPrefix(_ tokens: [Int], longest: Int) -> [Int] {
        // The first token is scored by the context itself. Reserve positions
        // for the remaining candidate tokens before processing any candidate.
        [2] + Array(tokens.dropFirst().suffix(max(0, 64 - longest)))
    }

    /// A concatenation has no whole-word frequency. Reserve only the last
    /// available path slot for a direct abbreviation that would be clipped.
    static func reserveAbbreviation(in items: inout [Candidate], paths: [PinyinGraph.Match], slots: Int) {
        guard slots > 0, items.count > slots else { return }
        let direct = paths.filter { path in
            path.grade == 1 && path.frequency != nil && items.contains { $0.text == path.text }
        }
        guard let best = direct.max(by: { ($0.frequency ?? 0) < ($1.frequency ?? 0) }),
              let index = items.firstIndex(where: { $0.text == best.text }), index >= slots else { return }
        items.swapAt(slots - 1, index)
    }

    /// Personal scores and trending bonuses never authorize a promotion. In
    /// particular, only a fully aligned direct abbreviation can pass grade 1.
    static func canPromote(first: Candidate, candidate: Candidate, path: PinyinGraph.Match?,
                           context: String, mixed: Bool, enhanced: Bool, lexical: Bool,
                           score: Double, margin: Double, accepted: Bool, boundary: Double) -> Bool {
        guard !mixed, accepted, candidate.comment.isEmpty, first.comment.isEmpty, candidate != first,
              candidate.editPattern.isEmpty, candidate.index >= 0 || candidate.isModelPath,
              candidate.text.wholeMatch(of: /[㐀-鿿]{1,32}/) != nil,
              first.text.wholeMatch(of: /[㐀-鿿]{1,32}/) != nil else { return false }
        let contextual = context.contains { $0.isLetter || $0.isNumber }
        if let path, path.abbreviated {
            return enhanced && path.grade == 1 && contextual && context.utf16.count >= 2 &&
                score > -5.5 && margin > 1.75
        }
        let exact = path?.grade == 0
        guard candidate.text.count == first.text.count || exact else { return false }
        if enhanced {
            if contextual {
                return (first.text.count > 1 || context.utf16.count >= 2) && score >= -6.8 &&
                    margin > (lexical ? 0.95 : 0.6)
            }
            return exact && candidate.text.count == first.text.count && score >= -5.5 &&
                margin > (lexical ? 1.75 : 1.25) && boundary > 0
        }
        return margin > 0.6 && score >= -6.8 &&
            (contextual || (candidate.text.count >= 4 && exact && boundary > 0))
    }

    /// A path repeated late in the native menu should compete in its path slot,
    /// but selecting it must still use the native index and comment.
    static func shortlist(native: [Candidate], paths: [PinyinGraph.Match], repairs: [Candidate],
                          enhanced: Bool, lattice: Bool, reduced: Bool) -> [Candidate] {
        let nativeSlots = reduced ? 4 : 6
        let pathSlots = reduced ? 3 : (lattice ? 7 : 6)
        let existing = Dictionary(native.map { ($0.text, $0) }, uniquingKeysWith: { first, _ in first })
        let reserved = Set(native.prefix(enhanced ? nativeSlots : native.count).map(\.text))
        var generated = paths.enumerated().compactMap { index, match -> Candidate? in
            guard !reserved.contains(match.text) else { return nil }
            return existing[match.text] ?? Candidate(index: -1_000 - index, text: match.text)
        }
        reserveAbbreviation(in: &generated, paths: paths, slots: pathSlots)
        var choices = Array(native.prefix(nativeSlots))
        choices += generated.prefix(pathSlots)
        choices += repairs
        if enhanced && !reduced && repairs.count < 3 {
            let long = Set(paths.filter { $0.grade == 0 && $0.text.utf16.count >= 6 }.map(\.text))
            choices += generated.dropFirst(pathSlots).filter { long.contains($0.text) }.prefix(3 - repairs.count)
        }
        choices += native.dropFirst(nativeSlots)
        choices += generated.dropFirst(pathSlots)
        guard enhanced else { return choices }
        var seen = Set<String>()
        return choices.filter { seen.insert($0.text).inserted }
    }

    func rank(context: String, code: String, words: [Candidate], fullPinyin: Bool, schema: String = "") throws -> [Candidate] {
        try Self.checkMemory()
        let native = words.filter { $0.index >= 0 }
        guard let first = native.first else { return [] }
        let adapted: String?
        if hasLattice, let graph, SpellingAdapter.supports(schema, code: code) {
            adapted = adapter.resolve(code, schema: schema, native: native, graph: graph)
        } else { adapted = nil }
        let spelling = adapted ?? code
        let mixed = KnowledgeLexicon.mixed(spelling)
        if mixed && graph?.enhanced != true { return native }
        let paths = try generate(code: spelling, fullPinyin: fullPinyin || adapted != nil, context: context)
        let constrained = hasLattice && reduced
        let choices = Self.shortlist(native: native, paths: paths, repairs: mixed ? [] : correct(words, paths: paths),
                                     enhanced: graph?.enhanced == true, lattice: hasLattice, reduced: constrained)
        var pool = [Candidate](), encoded = [[Int]]()
        for item in choices where pool.count < (constrained ? 8 : 16) {
            guard (1...32).contains(item.text.unicodeScalars.count) else { continue }
            let ids = codec.encode(item.text)
            guard (1...64).contains(ids.count) else { continue }
            pool.append(item)
            encoded.append(ids)
        }
        guard pool.first == first, let longest = encoded.map(\.count).max() else { return native }
        let tokens = prefix(context)
        let scoring = Self.scoringPrefix(tokens, longest: longest)
        let scores = try score(encoded, pool: pool, prefix: scoring)
        guard scores.allSatisfy(\.isFinite) else { throw ModelFailure.invalidOutput }
        try Self.checkMemory()
        let joint = try joint ?? Self.load("Joint", from: folder, descriptor: descriptor)
        self.joint = joint
        let packed = codec.pack(tokens, spelling, pool, scores, native: native, paths: paths)
        let input = try MLDictionaryFeatureProvider(dictionary: ["packed": vector(packed, row: true)])
        let deltas = try values(joint.prediction(from: input), "scores", 48).map(Double.init)
        let total = scores.indices.map { scores[$0] + deltas[$0 * 3] }
        let order = total.indices.sorted { total[$0] == total[$1] ? $0 < $1 : total[$0] > total[$1] }
        let selected = Set(pool.map(\.index))
        if !hasPaths {
            guard let best = order.first, total[best] > deltas[1] else { return words }
            return order.map { pool[$0] } + native.filter { !selected.contains($0.index) }
        }
        var output = native
        let accepted = order.filter { total[$0] > deltas[1] }
        let frequencies = Set(paths.compactMap { ($0.frequency != nil) ? $0.text : nil })
        if let best = accepted.first, best != 0, native.filter({ $0.text == first.text }).count == 1,
           Self.canPromote(first: first, candidate: pool[best],
                           path: paths.first(where: { $0.text == pool[best].text }), context: context, mixed: mixed,
                           enhanced: graph?.enhanced == true,
                           lexical: frequencies.contains(first.text) && !frequencies.contains(pool[best].text),
                           score: scores[best], margin: total[best] - total[0],
                           accepted: total[best] > deltas[1], boundary: deltas[best * 3 + 2]) {
            let winner = pool[best]
            output.removeAll { $0.index == winner.index }
            output.insert(winner, at: 0)
        }
        var additions = order.map { pool[$0] }.filter { $0.isModelPath && $0 != output.first }
        Self.reserveAbbreviation(in: &additions, paths: paths, slots: 3)
        output.insert(contentsOf: additions.prefix(3), at: min(2, output.count))
        let edits = accepted.filter { !pool[$0].editPattern.isEmpty && scores[$0] >= -7.8 }
        output.insert(contentsOf: edits.prefix(3).map { pool[$0] }, at: min(1, output.count))
        return output
    }
}
