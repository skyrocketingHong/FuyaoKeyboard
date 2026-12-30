import Foundation

/// Choice evidence uses the same word digests as LearningPacket. Only the local
/// encrypted vault holds model versions, Rime history and key-pair counts.
public struct PersonalRanking: Sendable {
    private struct Trial: Codable {
        let selected: String
        let rival: String
        let isolated: Bool?
    }

    private struct Version: Codable {
        var weights: [String: Double]
        let trainedThrough: Int
        let validation: Int
        let correct: Int
        let isolated: Bool?
    }

    private struct State: Codable {
        var trials = [Trial]()
        var total = 0
        var corrections = [String: Int]()
        var history = [String: [String]]()
        var versions = [Version]()
        var forgotten = Set<String>()
        // Optional fields keep encrypted ranking.v1 files from previous versions readable.
        var firstChoices: [String]?
        var isolatedFirstChoices: [String]?
        // Older builds did not distinguish Foundation Models output. Preserve
        // their records and rollback versions without using them for fitting.
        var eligible: [Trial] { trials.filter { $0.isolated == true } }
        var lastChoice: Date?
        var lastAttempt: Date?
        var evaluatedThrough: Int?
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
            data.lastChoice = .now
            if rival == word {
                // Guard accepted first choices without inventing a losing alternative.
                var first = data.isolatedFirstChoices ?? []
                first.append(selected)
                data.isolatedFirstChoices = Array(first.suffix(512))
            }
            if let rival, rival != word, rival.wholeMatch(of: /[㐀-鿿]{1,32}/) != nil {
                let other = Self.id(rival)
                if !data.forgotten.contains(other) {
                    data.trials.append(Trial(selected: selected, rival: other, isolated: true))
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
            let count = state.trials.count
            state.trials.removeAll { $0.selected == id || $0.rival == id }
            state.firstChoices?.removeAll { $0 == id }
            state.isolatedFirstChoices?.removeAll { $0 == id }
            // Deletion can also shift a validation cutoff. No rollback may restore either side.
            if count != state.trials.count || state.versions.contains(where: { $0.weights[id] != nil }) {
                state.evaluatedThrough = nil
                state.versions.removeAll()
                state.total = state.trials.count
            }
        }
    }

    public func summary() throws -> (samples: Int, versions: Int, corrections: Int, validation: Int, correct: Int) {
        try vault.locked(write: false) {
            let state = try read()
            return (state.eligible.count, state.versions.count, state.corrections.values.reduce(0, +),
                    state.versions.last?.validation ?? 0, state.versions.last?.correct ?? 0)
        }
    }

    public static let automaticKey = "automaticPersonalTraining"
    public static var automaticAllowed: Bool {
        let settings = KeyboardStorage.defaults
        return settings.bool(forKey: "personalLearning") &&
            (settings.object(forKey: automaticKey) as? Bool ?? true) && !settings.bool(forKey: "remoteInput")
    }

    public func train(allowed: () -> Bool = { true }) throws {
        _ = try fit(now: .now, automatic: false, allowed: allowed)
    }

    /// Background work runs on the cooperative pool, never the caller's UI actor.
    @concurrent public func trainWhenIdle() async throws {
        _ = try fit(now: .now, automatic: true) {
            Self.automaticAllowed && !ProcessInfo.processInfo.isLowPowerModeEnabled &&
                ProcessInfo.processInfo.thermalState.rawValue < ProcessInfo.ThermalState.serious.rawValue
        }
    }

    @discardableResult
    func fit(now: Date, automatic: Bool, allowed: () -> Bool) throws -> Bool {
        guard allowed() else { throw TransferError.access }
        let snapshot = try vault.locked(write: false) { (try read(), try vault.revision(name)) }
        var data = snapshot.0
        if automatic {
            guard data.evaluatedThrough != data.total,
                  now.timeIntervalSince(data.lastChoice ?? .distantPast) >= 30,
                  data.lastAttempt.map({ now < $0 || now.timeIntervalSince($0) >= 21_600 }) ?? true
            else { return false }
        }
        // Count at most four confirmations per selected word toward the minimum.
        // Both sides of the chronological split must span more than one choice.
        let trials = data.eligible
        let validation = max(4, trials.count / 5)
        let cutoff = data.total - validation
        let previous = data.versions.last.flatMap { $0.isolated == true ? $0 : nil }
        let start = max(previous?.trainedThrough ?? 0, data.total - trials.count)
        let train = trials.dropLast(validation)
        let heldOut = trials.suffix(validation)
        let counts = trials.reduce(into: [String: Int]()) { $0[$1.selected, default: 0] += 1 }
        guard start < cutoff, counts.values.reduce(0, { $0 + min($1, 4) }) >= 8,
              Set(train.map(\.selected)).count > 1, Set(heldOut.map(\.selected)).count > 1 else {
            if automatic { return false }
            throw TransferError.empty
        }
        // Only fit new pairs. Repeated choices have diminishing influence. Neither
        // the base model nor words outside these pairs are updated.
        var weights = previous?.weights ?? [:]
        var occurrences = [String: Int]()
        for (offset, trial) in train.enumerated() {
            occurrences[trial.selected, default: 0] += 1
            guard offset >= train.count - (cutoff - start) else { continue }
            try Task.checkCancellation()
            let delta = (weights[trial.selected] ?? 0) - (weights[trial.rival] ?? 0)
            let repeatCount = Double(occurrences[trial.selected, default: 1])
            let rate = min(1.0, sqrt(4 / repeatCount))
            let step = 0.2 * rate / (1 + exp(delta))
            let limit = min(1.0, Double(train.count) / 12.0)
            weights[trial.selected] = min(limit, (weights[trial.selected] ?? 0) * 0.999 + step)
            weights[trial.rival] = max(-limit, (weights[trial.rival] ?? 0) * 0.999 - step)
        }
        func score(_ model: [String: Double], _ rows: ArraySlice<Trial>) -> (loss: Double, correct: Int) {
            var loss = 0.0
            var correct = 0
            for trial in rows {
                let delta = (model[trial.selected] ?? 0) - (model[trial.rival] ?? 0)
                loss += log1p(exp(-delta))
                if delta * 3 > 1 { correct += 1 }
            }
            return (loss, correct)
        }
        let prior = previous?.weights ?? [:]
        let before = score(prior, heldOut)
        let after = score(weights, heldOut)
        let groups = [heldOut.prefix(validation / 2), heldOut.dropFirst(validation / 2)]
        let stable = groups.allSatisfy { rows in
            let old = score(prior, rows)
            let new = score(weights, rows)
            return new.correct >= old.correct && new.loss <= old.loss + 1e-9
        }
        let first = (data.isolatedFirstChoices ?? []).reduce(into: [String: Int]()) { $0[$1, default: 0] += 1 }
        let protected = first.allSatisfy { id, count in
            count < 3 || (weights[id] ?? 0) >= min(0, prior[id] ?? 0) - 1.0 / 3
        }
        let accepted = stable && protected && after.loss < min(before.loss, Double(validation) * log(2.0)) - 1e-6
        if accepted {
            data.versions.append(Version(weights: weights, trainedThrough: cutoff,
                                         validation: validation, correct: after.correct, isolated: true))
            data.versions = Array(data.versions.suffix(5))
        }
        data.evaluatedThrough = data.total
        data.lastAttempt = now
        try Task.checkCancellation()
        // The keyboard can continue collecting confirmed choices during fitting.
        // Abandon a stale result after a new choice, deletion, import, or rollback.
        try vault.locked {
            guard allowed() else { throw TransferError.access }
            guard try vault.revision(name) == snapshot.1 else { throw TransferError.conflict }
            try vault.save(data, name: name)
        }
        if !accepted && !automatic { throw TransferError.invalid }
        return accepted
    }

    public func rollBack() throws {
        try update {
            guard !$0.versions.isEmpty else { throw TransferError.empty }
            $0.versions.removeLast()
            $0.evaluatedThrough = $0.total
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
        // The upstream decision has already checked the first option against
        // native rank, spelling, rejection and protected annotations. Personal
        // evidence may rearrange alternatives but never override this decision.
        let protected = words.isEmpty || code.isEmpty ? 0 : 1
        let ranked = result.dropFirst(protected).enumerated().map { offset, word -> (Int, Double, Candidate) in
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
        let alternatives = ranked.sorted { $0.1 == $1.1 ? $0.0 < $1.0 : $0.1 < $1.1 }.map(\.2)
        return Array(result.prefix(protected)) + alternatives
    }
}
