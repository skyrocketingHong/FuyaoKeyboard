import Foundation

/// Choice evidence uses the same word digests as LearningPacket. Only the local
/// encrypted vault holds model versions, Rime history and key-pair counts.
public struct PersonalRanking: Sendable {
    private struct Trial: Codable {
        let selected: String
        let rival: String
    }

    private struct Version: Codable {
        var weights: [String: Double]
        let trainedThrough: Int
        let validation: Int
        let correct: Int
    }

    private struct State: Codable {
        var trials = [Trial]()
        var total = 0
        var corrections = [String: Int]()
        var history = [String: [String]]()
        var versions = [Version]()
        var forgotten = Set<String>()
    }

    private let vault: DataVault
    private let name = "ranking.v1"
    public init(root: URL) { vault = DataVault(root: root) }
    init(vault: DataVault) { self.vault = vault }

    private static func id(_ word: String) -> String {
        String(Data(word.utf8).transferDigest.prefix(24))
    }

    private func read() throws -> State { try vault.read(name, default: State()) }

    private func update(_ edit: (inout State) throws -> Void) throws {
        try vault.locked {
            var state = try read()
            try edit(&state)
            try vault.save(state, name: name)
        }
    }

    func selected(word: String, rival: String?, corrected: String?) throws {
        guard word.wholeMatch(of: /[㐀-鿿]{1,32}/) != nil else { return }
        let selected = Self.id(word)
        try update { data in
            data.forgotten.remove(selected)
            if let rival, rival != word, rival.wholeMatch(of: /[㐀-鿿]{1,32}/) != nil {
                let other = Self.id(rival)
                if !data.forgotten.contains(other) {
                    data.trials.append(Trial(selected: selected, rival: other))
                    data.total += 1
                    if data.trials.count > 30_000 { data.trials.removeFirst() }
                }
            }
            if let corrected, corrected.wholeMatch(of: /↺ [a-z]>[a-z]/) != nil {
                data.corrections[corrected, default: 0] += 1
            }
        }
    }

    public func forget(_ word: String) throws {
        let id = Self.id(word)
        try update { state in
            state.forgotten.insert(id)
            state.history = state.history.mapValues { $0.filter { $0 != word } }.filter { !$0.value.isEmpty }
            state.trials.removeAll { $0.selected == id || $0.rival == id }
            // A pair updates both weights. Discard versions trained on that pair
            // so a rollback cannot restore either side of forgotten evidence.
            if state.versions.contains(where: { $0.weights[id] != nil }) {
                state.versions.removeAll()
                state.total = state.trials.count
            }
        }
    }

    public func summary() throws -> (samples: Int, versions: Int, corrections: Int, validation: Int, correct: Int) {
        try vault.locked(write: false) {
            let state = try read()
            return (state.trials.count, state.versions.count, state.corrections.values.reduce(0, +),
                    state.versions.last?.validation ?? 0, state.versions.last?.correct ?? 0)
        }
    }

    /// Hold back the newest fifth. Only advance the previous model through new
    /// training pairs. Compare both versions on exactly the same unseen tail.
    public func train() throws {
        try update { data in
            let validation = data.trials.count / 5
            let cutoff = data.total - validation
            let previous = data.versions.last
            let start = max(previous?.trainedThrough ?? 0, data.total - data.trials.count)
            guard validation >= 4, start < cutoff else { throw TransferError.empty }
            let examples = data.trials.dropLast(validation).suffix(cutoff - start)
            let heldOut = data.trials.suffix(validation)
            var weights = previous?.weights ?? [:]
            for trial in examples {
                try Task.checkCancellation()
                let delta = (weights[trial.selected] ?? 0) - (weights[trial.rival] ?? 0)
                let step = 0.2 / (1 + exp(delta))
                weights[trial.selected] = min(1, (weights[trial.selected] ?? 0) + step)
                weights[trial.rival] = max(-1, (weights[trial.rival] ?? 0) - step)
            }
            func score(_ model: [String: Double]) -> (loss: Double, correct: Int) {
                var loss = 0.0
                var correct = 0
                for trial in heldOut {
                    let delta = (model[trial.selected] ?? 0) - (model[trial.rival] ?? 0)
                    loss += log1p(exp(-delta))
                    if delta * 3 > 1 { correct += 1 }
                }
                return (loss, correct)
            }
            let before = score(previous?.weights ?? [:])
            let after = score(weights)
            guard after.loss < before.loss, after.correct >= before.correct else { throw TransferError.invalid }
            data.versions.append(Version(weights: weights, trainedThrough: cutoff,
                                         validation: validation, correct: after.correct))
            data.versions = Array(data.versions.suffix(5))
        }
    }

    public func rollBack() throws {
        try update {
            guard !$0.versions.isEmpty else { throw TransferError.empty }
            $0.versions.removeLast()
        }
    }

    public func clear() throws { try update { $0 = State() } }

    public func indexHistory() throws {
        let root = vault.root.appending(path: "RimeUser/sync")
        guard let entries = FileManager.default.enumerator(at: root, includingPropertiesForKeys: [.isRegularFileKey]) else {
            throw TransferError.empty
        }
        var index = [String: [String]]()
        var remaining = BackupZIP.limit
        for case let url as URL in entries where url.lastPathComponent.hasSuffix(".userdb.txt") {
            try Task.checkCancellation()
            let info = try url.resourceValues(forKeys: [.isRegularFileKey, .fileSizeKey, .isSymbolicLinkKey])
            guard info.isRegularFile == true, info.isSymbolicLink != true, let size = info.fileSize,
                  size <= min(remaining, 32 << 20) else { throw TransferError.invalid }
            remaining -= size
            let data = try RimeSnapshots.validate(Data(contentsOf: url), name: url.lastPathComponent)
            let contents = String(decoding: data, as: UTF8.self)
            for line in contents.split(whereSeparator: \.isNewline) where !line.hasPrefix("#") {
                let parts = line.split(separator: "\t")
                guard parts.count >= 3, !parts[2].hasPrefix("c=-"),
                      parts[0].wholeMatch(of: /[㐀-鿿]{1,32}/) != nil else { continue }
                let code = parts[1].replacingOccurrences(of: " ", with: "")
                guard code.wholeMatch(of: /[a-z]{1,128}/) != nil else { continue }
                let word = String(parts[0])
                if index[code, default: []].count < 16 && index[code]?.contains(word) != true {
                    index[code, default: []].append(word)
                }
            }
        }
        try update { state in
            state.history = index.mapValues { $0.filter { !state.forgotten.contains(Self.id($0)) } }
        }
        guard !index.isEmpty else { throw TransferError.empty }
    }

    func apply(to words: [Candidate], code: String, context: String, includeHistory: Bool,
               keyLearning: Bool = KeyboardStorage.defaults.bool(forKey: "keyLearning")) throws -> [Candidate] {
        let extra = try PersonalLexicon(vault: vault).matches(code: code, context: context)
        let (data, rules) = try vault.locked(write: false) {
            let state = try read()
            let needsPolicy = (includeHistory && state.history[code] != nil) || !state.versions.isEmpty ||
                (keyLearning && !state.corrections.isEmpty)
            let rules = needsPolicy ? try vault.read(LexiconState.name, default: LexiconState()).packet.prefs :
                LearningPacket.Preferences()
            return (state, rules)
        }
        func blocked(_ id: String) -> Bool { data.forgotten.contains(id) || rules.blocked(id) }
        var result = words
        var known = Set(words.map(\.text))
        let history = includeHistory ? (data.history[code] ?? []) : []
        for word in (extra + history).prefix(16) where !blocked(Self.id(word)) && known.insert(word).inserted {
            result.append(Candidate(index: -100 - result.count, text: word, comment: "★"))
        }
        let weights = data.versions.last?.weights ?? [:]
        guard !weights.isEmpty || (keyLearning && !data.corrections.isEmpty) else { return result }
        let ranked = result.enumerated().map { offset, word -> (Int, Double, Candidate) in
            let id = Self.id(word.text)
            var score = Double(offset)
            if !blocked(id) {
                score -= (weights[id] ?? 0) * 3
                if keyLearning, (-99 ... -50).contains(word.index), let count = data.corrections[word.comment] {
                    score -= min(2.5, log1p(Double(count)))
                }
            }
            return (offset, score, word)
        }
        return ranked.sorted { $0.1 == $1.1 ? $0.0 < $1.0 : $0.1 < $1.1 }.map(\.2)
    }
}
