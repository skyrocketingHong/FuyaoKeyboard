import Foundation
import RimeKit

/// The input queue is the main actor. Inference only receives immutable snapshots.
@MainActor
public final class InputSession {
    public var onChange: (() -> Void)?
    public var onCommit: ((String) -> Bool)?
    public var context: (() -> String)?
    public private(set) var candidates = [Candidate]()
    public private(set) var isEnglish = true
    public private(set) var actualMode = PredictionMode.traditional
    public private(set) var fallback = ""
    public var preedit: String { state.preedit }
    public var markedSelection: NSRange { NSRange(location: state.cursorUTF16, length: 0) }
    public var rawInput: String { engine?.rawInput ?? "" }
    public var caret: Int { engine?.caret ?? 0 }
    public var schemas: [String: String] {
        Dictionary((engine?.schemas ?? []).map { ($0.id, $0.name) }, uniquingKeysWith: { a, _ in a })
    }
    public var schemaID: String { engine?.schemaID ?? "" }
    public var isLastPage: Bool { conversionText != nil || state.isLastPage }
    public var page: Int { conversionText == nil ? state.page : 0 }
    public var highlight: Int { conversionText == nil ? state.highlight : 0 }
    public private(set) var conversionText: String?
    public var canConvert: Bool { !restricted && (rawInput.isEmpty || wholeCandidate != nil) }
    public func number(for index: Int) -> Int? {
        guard conversionText == nil else { return nil }
        #if os(macOS)
        guard !showingSuggestions else { return nil }
        #endif
        // Native page position for tracking Rime’s highlight, independent of presentation order.
        let position = state.preedit.isEmpty
            ? candidates.prefix(9).firstIndex { $0.index == index }
            : state.candidates.prefix(9).firstIndex { $0.index == index }
        return position.map { $0 + 1 }
    }
    public var showingSuggestions: Bool {
        conversionText == nil && state.preedit.isEmpty && state.candidates.isEmpty && !candidates.isEmpty
    }

    #if os(macOS)
    /// An editor action can arrive before the continuation inference finishes.
    public func dismissSuggestions() {
        guard conversionText == nil, preedit.isEmpty, state.candidates.isEmpty,
              showingSuggestions || inference != nil else { return }
        cancel()
        confirmed = ""
        if !candidates.isEmpty {
            candidates.removeAll()
            onChange?()
        }
    }
    #endif

    private let fullAccess: Bool
    private let sensitive: Bool
    private let remote: Bool
    private let search: Bool
    private let clientID: String?
    private let source: () -> SchemeRuntime
    private let defaults: UserDefaults
    private let modelStore: ModelStore
    private var modelSession: UUID?
    private let root: URL
    private var engine: RimeSession?
    private var state = RimeState()
    private var generation = 0
    private var inference: Task<Void, Never>?
    private var deadline: Task<Void, Never>?
    private var conversionID = Int.min
    private var nextPathID = -1_000
    private var converted = [Candidate]()
    private var followingWords = [Candidate]()
    private var reachedEnd = false
    private var componentWords: [Candidate]?
    private var componentSession: RimeSession?
    private var selectionIsCurrent: (() -> Bool)?
    private var tracking = false
    private var pending: Prediction?
    private var lowMemory = false
    private var confirmed = ""
    private var currentSource = SchemeRuntime(folder: nil, input: nil)
    private var persistent = false
    private var lastMode = PredictionMode.traditional
    private var restricted: Bool { search || sensitive || remote || defaults.bool(forKey: "remoteInput") }
    // A ranked menu, an accepted completion and the next confirmed prefix can
    // all carry Foundation Models output. Keep the whole session read-only,
    // including local fallback, so Rime cannot persist these choices either.
    private var mayLearn: Bool {
        fullAccess && !restricted && preferred != .apple && defaults.bool(forKey: "personalLearning")
    }
    var preferred: PredictionMode {
        restricted ? .traditional : (currentSource.input ?? .initial(defaults)).mode.predictor
    }

    public convenience init(fullAccess: Bool, sensitive: Bool = false, remote: Bool = false, clientID: String? = nil) {
        self.init(fullAccess: fullAccess, sensitive: sensitive, remote: remote, clientID: clientID,
                  defaults: KeyboardStorage.defaults, root: KeyboardStorage.writableRoot(fullAccess: fullAccess),
                  runtime: { SchemeStore.shared.runtime })
    }

    convenience init(fullAccess: Bool, sensitive: Bool, remote: Bool, clientID: String?, defaults: UserDefaults,
                     root: URL, search: Bool = false, source: @escaping () -> URL?) {
        self.init(fullAccess: fullAccess, sensitive: sensitive, remote: remote, clientID: clientID,
                  defaults: defaults, root: root, search: search, runtime: { SchemeRuntime(folder: source(), input: nil) })
    }

    init(fullAccess: Bool, sensitive: Bool, remote: Bool, clientID: String?, defaults: UserDefaults,
         root: URL, search: Bool = false, modelStore: ModelStore = .shared,
         runtime: @escaping () -> SchemeRuntime) {
        self.fullAccess = fullAccess
        self.sensitive = sensitive
        self.remote = remote
        self.clientID = clientID
        self.defaults = defaults
        self.modelStore = modelStore
        self.root = root
        self.search = search
        self.source = runtime
        connect()
    }

    isolated deinit {
        cancel()
        endModelSession()
    }

    private func endModelSession() {
        guard let previous = modelSession else { return }
        modelSession = nil
        Task { [modelStore] in await modelStore.endSession(previous) }
    }

    private func connect() {
        reset()
        engine?.close()
        engine = nil
        currentSource = source()
        persistent = mayLearn
        lastMode = preferred
        isEnglish = true
        if !restricted && lastMode == .traditional { Task { [modelStore] in await modelStore.unload() } }
        guard !sensitive, let folder = currentSource.folder else { return }
        do {
            if !search {
                try RimeEngine.shared.start(shared: folder, user: root.appending(path: "RimeUser"),
                                            learningEnabled: persistent)
            }
            #if os(macOS)
            if persistent && !search { RimeSyncRequest.fulfill(root: root, shared: folder) }
            #endif
            let session = try RimeEngine.shared.makeSession()
            engine = session
            let perApp = defaults.bool(forKey: "rememberPerApp") ? clientID : nil
            if let id = perApp.flatMap({ defaults.string(forKey: "schema." + $0) }) ?? defaults.string(forKey: "schemaID") {
                _ = session.selectSchema(id)
            }
            isEnglish = !search && (perApp.map { defaults.bool(forKey: "ascii." + $0) } ?? false)
            session.setOption("ascii_mode", enabled: false)
            if persistent, defaults.bool(forKey: "syncRime") { synchronize() }
        } catch { fallback = "rime.unavailable" }
    }

    private func synchronize() {
        let schema = schemaID
        do {
            try RimeEngine.shared.syncUserData()
            defaults.set(false, forKey: "syncRime")
        } catch { fallback = "rime.syncFailed" }
        if let newSession = try? RimeEngine.shared.makeSession() {
            _ = newSession.selectSchema(schema)
            engine = newSession
        }
    }

    public func makeSearchSession() -> InputSession {
        InputSession(fullAccess: false, sensitive: sensitive, remote: true, clientID: nil,
                     defaults: defaults, root: root, search: true, runtime: source)
    }

    public func refresh() {
        let next = source()
        let changedFolder = currentSource.folder != next.folder
        currentSource = next
        if engine?.isValid == false || changedFolder || persistent != mayLearn {
            connect()
            return
        }
        if preferred != lastMode {
            cancel()
            endModelSession()
            confirmed = ""
            if lastMode == .local || preferred == .traditional {
                Task { [modelStore] in await modelStore.unload() }
            }
            lastMode = preferred
            clearAuxiliaryCandidates()
            showNativeWords()
            onChange?()
        }
    }

    private func cancel() {
        generation &+= 1
        inference?.cancel()
        deadline?.cancel()
        inference = nil
        deadline = nil
        pending = nil
    }

    public func reset() {
        cancel()
        endModelSession()
        clearAuxiliaryCandidates()
        engine?.clear()
        state = RimeState()
        candidates = []
        tracking = false
        confirmed = ""
        onChange?()
    }

    public func memoryWarning() {
        cancel()
        lowMemory = true
        clearAuxiliaryCandidates()
        showNativeWords()
        report(.traditional, "lowMemory")
        Task { [modelStore] in await modelStore.unload() }
        onChange?()
    }

    public func toggleEnglish() {
        guard engine != nil else { return }
        isEnglish.toggle()
        if let clientID, fullAccess, !restricted, defaults.bool(forKey: "rememberPerApp") {
            defaults.set(isEnglish, forKey: "ascii." + clientID)
        }
        reset()
    }

    public func switchSchema(_ id: String) {
        guard engine?.selectSchema(id) == true else { return }
        isEnglish = false
        if fullAccess && !restricted {
            let key = defaults.bool(forKey: "rememberPerApp") ? clientID.map { "schema." + $0 } : nil
            defaults.set(id, forKey: key ?? "schemaID")
        }
        reset()
    }

    public func setOption(_ name: String, enabled: Bool) {
        if name == "ascii_mode" {
            if enabled != isEnglish { toggleEnglish() }
            return
        }
        engine?.setOption(name, enabled: enabled)
        update()
    }
    public func option(_ name: String) -> Bool { name == "ascii_mode" ? isEnglish : engine?.option(name) == true }
    public func moveCaret(to byteOffset: Int) { engine?.setCaret(byteOffset); update() }
    public func changePage(backward: Bool) { _ = engine?.changePage(backward: backward); update() }
    public var canForget: Bool { mayLearn }

    /// Expand the ranked page lazily. Inference and learning still see the
    /// original page, even when a later native candidate is selected.
    public func expandedCandidates(limit: Int) -> [Candidate] {
        let count = min(max(limit, 0), 512)
        guard count > candidates.count, !restricted, !lowMemory, !isEnglish, conversionText == nil,
              !state.isLastPage, let engine, engine.isValid, let last = state.candidates.last else {
            return Array(candidates.prefix(count))
        }
        let requested = count - candidates.count
        if !reachedEnd, followingWords.count < requested {
            let remaining = requested - followingWords.count
            let batch = engine.candidates(from: last.index + 1 + followingWords.count, limit: remaining)
            followingWords.append(contentsOf: batch.map { Candidate(index: $0.index, text: $0.text, comment: $0.comment) })
            reachedEnd = batch.count < remaining
        }
        return candidates + followingWords.prefix(requested)
    }

    /// Reverse lookup has a private Rime session and separate, single-use IDs.
    public func componentCandidates() -> [Candidate] {
        guard !restricted, !lowMemory, !isEnglish, conversionText == nil, wholeCandidate != nil else { return [] }
        if let componentWords { return componentWords }
        let code = rawInput
        guard code.wholeMatch(of: /[a-z][a-z']{0,63}/) != nil else { return [] }
        let words = makeConversions(componentMatches(code), excluding: code, comment: "")
        componentWords = words
        return words
    }

    private func candidate(at index: Int) -> Candidate? {
        if let current = candidates.first(where: { $0.index == index }) { return current }
        guard !restricted, conversionText == nil, engine?.isValid == true else { return nil }
        if index < 0 { return componentWords?.first { $0.index == index } }
        return followingWords.first { $0.index == index }
    }

    public func containsCandidate(_ word: Candidate) -> Bool {
        engine?.isValid != false && candidate(at: word.index) == word
    }

    public func forget(_ index: Int) {
        refresh()
        guard mayLearn, let word = candidate(at: index), !word.isConversion else { return }
        if index >= 0 { _ = engine?.delete(index: index) }
        try? PersonalLexicon(root: root).forget(word.text)
        try? PersonalRanking(root: root).forget(word.text)
        update()
    }

    public func insert(_ text: String) {
        guard !text.isEmpty else { return }
        reset()
        _ = onCommit?(text)
    }

    public func select(_ index: Int, explicit: Bool = true) {
        refresh()
        #if os(macOS)
        if showingSuggestions { dismissSuggestions(); return }
        #endif
        guard let item = candidate(at: index) else { return }
        let code = rawInput
        if item.isModelPath && !permitsPinyinPaths { return }
        if item.isConversion {
            guard explicit || componentWords?.contains(item) != true else { return }
            guard canConvert, selectionIsCurrent?() != false else { endConversion(); return }
            engine?.clear()
            accept(item.text, code: code, selected: false)
        } else if search || index < 0 {
            engine?.clear()
            accept(item.text, code: code, selected: true, explicit: explicit)
        } else if engine?.select(index: index) == true {
            if let text = engine?.takeCommit() {
                accept(text, code: code, selected: true, explicit: explicit && text == item.text)
            }
            else { update() }
        }
    }

    @discardableResult
    public func key(_ code: Int32, modifiers: Int32 = 0) -> Bool {
        refresh()
        if showingSuggestions {
            #if os(macOS)
            if code == 32, modifiers == 0, let first = candidates.first {
                accept(first.text, code: "", selected: true)
                return true
            }
            #else
            let suggestion = (49...57).contains(code) ? candidates.dropFirst(Int(code - 49)).first : nil
            if let suggestion, clientID != nil { select(suggestion.index); return true }
            #endif
            cancel()
            candidates = []
            // Normal Rime keys publish their final state in update() or accept(),
            // even when unconsumed. Publishing an empty list first hides the panel.
            let dismiss = code == 0xff08 || code == 0xff1b
            if dismiss || engine == nil || isEnglish || search { onChange?() }
            if dismiss { return true }
        }
        guard let engine, !isEnglish else { return false }
        let before = rawInput
        if search {
            // Search never calls Rime's commit path, even when the main session can learn.
            if code == 0xff08 && !before.isEmpty { _ = engine.setInput(String(before.dropLast())) }
            else if code == 32, let first = candidates.first { select(first.index); return true }
            else if (97...122).contains(code) || (48...57).contains(code) || code == 39 {
                _ = engine.setInput(before + String(UnicodeScalar(UInt32(code))!))
            } else { return false }
            update()
            return true
        }
        if code == 32, modifiers == 0, !before.isEmpty, page == 0, highlight == 0,
           let first = candidates.first, first.index != state.candidates.first?.index,
           first.isModelPath || first.index >= 0 {
            select(first.index, explicit: false)
            return true
        }
        cancel()
        let consumed = engine.process(key: code, modifiers: modifiers)
        if let text = engine.takeCommit() {
            let digit = (49...57).contains(code) && state.candidates.indices.contains(Int(code - 49)) &&
                state.candidates[Int(code - 49)].text == text
            accept(text, code: before, selected: !before.isEmpty && (code == 32 || digit), explicit: digit)
            return true
        }
        update()
        if !consumed { confirmed = "" }
        return consumed
    }

    private func accept(_ text: String, code: String, selected: Bool, explicit: Bool = false) {
        let visibleFirst = candidates.first(where: { !$0.isConversion })?.text
        let rival = explicit || visibleFirst == text ? visibleFirst : nil
        let correction = explicit ? candidates.first(where: { $0.text == text && !$0.editPattern.isEmpty })?.comment : nil
        cancel()
        clearAuxiliaryCandidates()
        state = engine?.state() ?? RimeState()
        showNativeWords()
        let before = confirmed
        let accepted = onCommit?(text) == true
        if accepted && selected && !restricted {
            confirmed = String((before + text).suffix(32))
            if persistent && mayLearn && lastMode == preferred {
                let user = root
                let pattern = defaults.bool(forKey: "keyLearning") ? correction : nil
                Task { await Learner.shared.record(user, text, before, code, rival, pattern, explicit) }
            }
        } else { confirmed = "" }
        onChange?()
        if !preedit.isEmpty || (accepted && selected && !defaults.bool(forKey: "disableContinuation")) {
            request()
        }
    }

    private var nativeWords: [Candidate] {
        state.candidates.map { Candidate(index: $0.index, text: $0.text, comment: $0.comment) }
    }
    private func update() {
        cancel()
        clearAuxiliaryCandidates()
        state = engine?.state() ?? RimeState()
        showNativeWords()
        onChange?()
        if !rawInput.isEmpty && page == 0 { request() }
    }

    public func setTracking(_ active: Bool) {
        tracking = active
        if !active, let value = pending {
            pending = nil
            apply(value)
        }
    }

    private func report(_ mode: PredictionMode, _ why: String) {
        actualMode = mode
        fallback = why
        guard fullAccess && !restricted else { return }
        if defaults.string(forKey: "actualMode") != mode.rawValue {
            defaults.set(mode.rawValue, forKey: "actualMode")
        }
        if defaults.string(forKey: "modelReason") != why { defaults.set(why, forKey: "modelReason") }
    }

    private func apply(_ result: Prediction) {
        guard !tracking else { pending = result; return }
        report(result.mode, result.reason)
        // A late click must not select a different path at the same visual
        // position after a key press. Rime's own absolute IDs never change.
        let bound = result.candidates.map { item -> Candidate in
            guard item.isModelPath else { return item }
            defer { nextPathID -= 1 }
            return Candidate(index: nextPathID, text: item.text, comment: item.comment)
        }
        let displayed = addingConversions(to: bound)
        guard candidates != displayed else { return }
        candidates = displayed
        onChange?()
    }

    private var permitsPinyinPaths: Bool {
        guard !restricted, !isEnglish, conversionText == nil, page == 0, highlight == 0,
              let first = wholeCandidate else { return false }
        let code = rawInput
        let full = ["fuyao_rime", "rime_ice", "luna_pinyin"].contains(schemaID)
        if full && KnowledgeLexicon.mixed(code) {
            // Mixed literal candidates may be shown only on a verified, whole
            // composition. Rime still processes physical digits and T9 itself.
            return (1...32).contains(first.unicodeScalars.count) && first.unicodeScalars.allSatisfy {
                (0x3400...0x9fff).contains($0.value) || $0.isASCII && KnowledgeLexicon.literal(UInt8($0.value))
            }
        }
        guard full && code.wholeMatch(of: /[a-z]{2,128}/) != nil || SpellingAdapter.supports(schemaID, code: code),
              first.wholeMatch(of: /[㐀-鿿]{1,32}/) != nil else { return false }
        return !state.candidates.prefix(3).contains { $0.text.lowercased() == code }
    }

    private func request() {
        let mode = preferred
        guard !restricted, !lowMemory else { return }
        guard mode != .traditional else { report(.traditional, ""); return }
        let schemaID = self.schemaID
        let language = defaults.dictionary(forKey: "schemaLanguages")?[schemaID] as? String
        let compatible = language.map { $0 == "zh-Hans" || $0 == "zh" } ??
            (["fuyao_rime", "rime_ice", "t9", "luna_pinyin"].contains(schemaID) || schemaID.hasPrefix("double_pinyin"))
        guard compatible else { report(.traditional, "unsupported"); return }
        let code = rawInput
        guard code.isEmpty || (!isEnglish && page == 0 && wholeCandidate != nil) else { return }
        let pathSchema = permitsPinyinPaths ? schemaID : ""
        let fullPinyin = !pathSchema.isEmpty && !SpellingAdapter.supports(pathSchema, code: code)
        let store = modelStore
        let session = modelSession ?? UUID()
        modelSession = session
        let id = generation
        let learning = mayLearn
        let includeHistory = defaults.bool(forKey: "historyIndex")
        let local = mode == .local || defaults.bool(forKey: "allowLocalFallback")
        let original = nativeWords
        let user = root
        deadline = Task { [weak self] in
            try? await Task.sleep(for: .milliseconds(mode == .apple ? 1800 : 850))
            guard !Task.isCancelled, let self, id == generation else { return }
            cancel()
            guard preferred == mode, mayLearn == learning, currentSource == source() else { return }
            report(.traditional, "timeout")
        }
        inference = Task { [weak self] in
            do {
                if mode == .apple {
                    try await Task.sleep(for: .milliseconds(260))
                } else {
                    // Coalesce key bursts on the main actor without a fixed delay.
                    await Task.yield()
                }
                try Task.checkCancellation()
                // Only read host text after coalescing. A cancelled key or an
                // unavailable model without personal ranking needs no context
                // and must not create a speculative Rime session.
                let ready = mode == .local ? await store.installed : true
                try Task.checkCancellation()
                guard self?.generation == id, self?.preferred == mode, self?.mayLearn == learning else { return }
                if !ready && !learning {
                    self?.deadline?.cancel()
                    self?.report(.traditional, "local.noModel")
                    return
                }
                let history = String((self?.context?() ?? self?.confirmed ?? "").suffix(64))
                guard !history.isEmpty || !code.isEmpty else { self?.deadline?.cancel(); return }
                var result = Prediction(candidates: original, mode: .traditional, reason: "local.noModel")
                if ready {
                    let pool = fullPinyin ? self?.withCorrections(original, code: code) ?? original : original
                    result = try await Predictor.run(mode: mode, context: history, code: code, words: pool,
                                                     useLocal: local, store: store, fullPinyin: fullPinyin,
                                                     session: session, schema: pathSchema)
                    if result.mode == .traditional {
                        result = Prediction(candidates: original, mode: .traditional, reason: result.reason)
                    }
                }
                try Task.checkCancellation()
                if learning, let personal = try? await Learner.shared.apply(user, result.candidates, code, history, includeHistory) {
                    result = Prediction(candidates: personal, mode: result.mode, reason: result.reason)
                }
                try Task.checkCancellation()
                guard let self, generation == id, mayLearn == learning, preferred == mode, currentSource == source() else { return }
                deadline?.cancel()
                apply(result)
            } catch ModelFailure.lowMemory {
                guard !Task.isCancelled, let self, generation == id else { return }
                deadline?.cancel()
                guard preferred == mode, mayLearn == learning, currentSource == source() else { return }
                // Keep the original page, without loading the personal index.
                // A later key may retry if the system has reclaimed memory.
                report(.traditional, "lowMemory")
            } catch { /* Cancellation keeps the original Rime page. */ }
        }
    }

    private func withCorrections(_ words: [Candidate], code: String) -> [Candidate] {
        guard words.count < 16, ["fuyao_rime", "rime_ice"].contains(schemaID), (4...32).contains(code.count),
              code.allSatisfy({ $0.isASCII && $0.isLetter }), let other = try? RimeEngine.shared.makeSession()
        else { return words }
        defer { other.close() }
        if other.schemaID != schemaID && !other.selectSchema(schemaID) { return words }
        let keys = ["qwertyuiop", "asdfghjkl", "zxcvbnm"].enumerated().flatMap { row, chars in
            chars.enumerated().map { ($1, $0 * 2 + row, row) }
        }
        var options = words
        var chars = Array(code)
        let started = ContinuousClock.now
        for i in chars.indices.reversed() {
            guard let (letter, x, y) = keys.first(where: { $0.0 == chars[i] }) else { continue }
            for (replacement, u, v) in keys where abs(x - u) <= 2 && abs(y - v) <= 1 && replacement != letter {
                if started.duration(to: .now) > .milliseconds(6) || options.count >= min(16, words.count + 3) { return options }
                chars[i] = replacement
                guard other.setInput(String(chars)), let first = other.state().candidates.first,
                      other.completeCandidate == first.text, first.text.count >= 2, !options.contains(where: { $0.text == first.text }) else { continue }
                options.append(Candidate(index: -50 - options.count, text: first.text, comment: "↺ \(letter)>\(replacement)"))
            }
            chars[i] = letter
        }
        return options
    }
}

private actor Learner {
    static let shared = Learner()
    func record(_ root: URL, _ word: String, _ before: String, _ code: String,
                _ rival: String?, _ pattern: String?, _ explicit: Bool) {
        guard KeyboardStorage.defaults.bool(forKey: "personalLearning"), !ClipEntry.isSensitive(before),
              !ClipEntry.isSensitive(code), !ClipEntry.isSensitive(word) else { return }
        // An implicit first choice protects the current first slot. It does
        // not create a new learned word or a pair with a synthetic rival.
        if explicit { try? PersonalLexicon(root: root).learn(word, context: before, code: code) }
        try? PersonalRanking(root: root).selected(word: word, rival: rival, corrected: pattern,
                                                context: before, code: code)
    }
    func apply(_ root: URL, _ words: [Candidate], _ code: String, _ context: String, _ includeHistory: Bool) throws -> [Candidate] {
        try PersonalRanking(root: root).apply(to: words, code: code, context: context, includeHistory: includeHistory)
    }
}

extension InputSession {
    private var wholeCandidate: String? {
        guard state.candidates.indices.contains(state.highlight),
              let word = engine?.completeCandidate, word == state.candidates[state.highlight].text else { return nil }
        return word
    }

    private func clearAuxiliaryCandidates() {
        followingWords.removeAll()
        reachedEnd = false
        componentWords = nil
        conversionText = nil
        componentSession?.close()
        componentSession = nil
        selectionIsCurrent = nil
        converted.removeAll(keepingCapacity: true)
    }

    private func makeConversions(_ texts: [String], excluding original: String, comment: String = "〔转换〕") -> [Candidate] {
        var seen = Set([original, ""])
        return texts.compactMap { text in
            guard seen.insert(text).inserted else { return nil }
            defer { conversionID += 1 }
            return Candidate(index: conversionID, text: text, comment: comment)
        }
    }

    private func showNativeWords() {
        candidates = nativeWords
        guard !restricted, !isEnglish, state.page == 0, state.highlight == 0,
              !defaults.bool(forKey: "disableSmartConversion"), let text = wholeCandidate else { return }
        converted = makeConversions(compositionResults(text), excluding: text)
        candidates = addingConversions(to: candidates)
    }

    private func compositionResults(_ text: String) -> [String] {
        let results = SmartConversion.results(text)
        guard results.isEmpty else { return results }
        let code = rawInput
        if schemaID == "t9" {
            guard code.utf8.allSatisfy({ (50...57).contains($0) }) else { return [] }
        } else {
            guard ["fuyao_rime", "rime_ice", "luna_pinyin"].contains(schemaID),
                  code.first?.isLetter == true else { return [] }
        }
        return SmartConversion.results(code, pinyin: true)
    }

    private func addingConversions(to words: [Candidate]) -> [Candidate] {
        guard !converted.isEmpty, !words.isEmpty, !restricted, !defaults.bool(forKey: "disableSmartConversion") else {
            return words
        }
        var displayed = words
        let existing = Set(words.map(\.text))
        let original = state.candidates.first?.text ?? ""
        let shortNumber = original.count <= 2 && original.allSatisfy { "零〇一二两兩三四五六七八九十百千万萬亿億".contains($0) }
        let extras = converted.lazy.filter { !existing.contains($0.text) }.prefix(8)
        displayed.insert(contentsOf: extras, at: shortNumber ? min(3, words.count) : 1)
        return displayed
    }

    /// Edits stay in this session until an explicit result is chosen. The host
    /// selection and any existing Rime composition remain untouched on cancel.
    @discardableResult
    public func beginConversion(selection: String?, isCurrent: @escaping () -> Bool) -> Bool {
        refresh()
        guard canConvert, isCurrent() else { return false }
        let text = wholeCandidate ?? selection ?? ""
        guard Self.validDraft(text) else { return false }
        cancel()
        clearAuxiliaryCandidates()
        selectionIsCurrent = isCurrent
        conversionText = ""
        editConversion(text)
        return true
    }

    private static func validDraft(_ text: String) -> Bool {
        text.utf8.count <= 576 && text.rangeOfCharacter(from: .controlCharacters) == nil
    }

    public func editConversion(_ text: String) {
        guard conversionText != nil else { return }
        guard !restricted, selectionIsCurrent?() == true else { endConversion(); return }
        guard Self.validDraft(text) else { return }
        conversionText = text
        var items = [String]()
        if !rawInput.isEmpty && wholeCandidate == text { items = compositionResults(text) }
        items += SmartConversion.results(text, manual: true)
        if text.isEmpty {
            for key in ["今天", "时间戳", "uuid"] { items += SmartConversion.results(key, manual: true) }
        } else {
            if text.range(of: #"\p{Han}"#, options: .regularExpression) != nil {
                let transform = StringTransform("Simplified-Traditional")
                for reverse in [false, true] {
                    if let value = text.applyingTransform(transform, reverse: reverse) { items.append(value) }
                }
            }
            if text.wholeMatch(of: /[a-z']{3,64}/) != nil {
                items += SmartConversion.results(text, pinyin: true)
                items += componentMatches(text)
            }
        }
        candidates = makeConversions(items, excluding: text)
        onChange?()
    }

    private func componentMatches(_ code: String) -> [String] {
        if componentSession?.isValid != true {
            let installed = schemas
            guard let id = ["fuyao_rime", "rime_ice"].first(where: { installed[$0] != nil }),
                  let other = try? RimeEngine.shared.makeSession(),
                  other.schemaID == id || other.selectSchema(id) else { return [] }
            componentSession = other
        }
        guard let other = componentSession,
              other.setInput("uU" + code.replacingOccurrences(of: "'", with: "")) else { return [] }
        return other.state().candidates.compactMap {
            $0.text.unicodeScalars.count == 1 && $0.text.range(of: #"\p{Han}"#, options: .regularExpression) != nil
                ? $0.text : nil
        }
    }

    public func endConversion() {
        guard conversionText != nil else { return }
        update()
    }
}
