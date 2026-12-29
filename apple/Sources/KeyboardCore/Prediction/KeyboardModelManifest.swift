// SPDX-License-Identifier: LGPL-2.1-or-later
import CoreML
import Foundation

struct KeyboardModelManifest: Decodable {
    enum Runtime { case legacy, v6, v61 }

    struct Architecture: Decodable {
        let vocab_size: Int
        let context_length: Int
        let layers: Int
        let width: Int
        let ffn_width: Int
        let heads: Int
        let kv_heads: Int
    }

    let format: Int
    let modelVersion: String?
    let language: String
    let window: Int
    let files: [String: String]
    let ranker: String?
    let runtime: String?
    let capabilities: [String]?
    let parameters: Int?
    let maxCandidates: Int?
    let architecture: Architecture?

    static func read(_ folder: URL) throws -> Self {
        let url = folder.appending(path: "manifest.json")
        guard try url.resourceValues(forKeys: [.fileSizeKey]).fileSize ?? Int.max <= 1 << 20,
              let metadata = try? JSONDecoder().decode(Self.self, from: Data(contentsOf: url)) else {
            throw ModelFailure.invalidPackage
        }
        return metadata
    }

    private static func validVersion(_ version: String) -> Bool {
        guard version.utf8.count <= 256,
              let match = version.wholeMatch(of: #/(?:0|[1-9][0-9]*)\.(?:0|[1-9][0-9]*)\.(?:0|[1-9][0-9]*)(?:-([A-Za-z0-9-]+(?:\.[A-Za-z0-9-]+)*))?(?:\+[A-Za-z0-9-]+(?:\.[A-Za-z0-9-]+)*)?/#)
        else { return false }
        return match.1?.split(separator: ".").allSatisfy {
            $0.count == 1 || $0.first != "0" || !$0.allSatisfy(\.isNumber)
        } ?? true
    }

    func implementation() throws -> Runtime {
        guard language == "zh-Hans", window == 64 else { throw ModelFailure.unsupported }
        if format == 4 {
            guard ranker == nil, runtime == nil, capabilities == nil, architecture == nil,
                  maxCandidates == nil, files[PinyinGraph.file] == nil, files[SearchWeights.file] == nil else { throw ModelFailure.invalidPackage }
            return .legacy
        }
        guard let version = modelVersion, Self.validVersion(version), maxCandidates == 16,
              let shape = architecture, shape.vocab_size == 16384, shape.context_length >= window,
              shape.width == 512, shape.heads == 8, shape.kv_heads == 4,
              files[PinyinGraph.file]?.wholeMatch(of: /[0-9a-f]{64}/) != nil
        else { throw ModelFailure.unsupported }

        let implementation: Runtime
        var required = Set(["ranking", "prediction", "generation", "correction", "abbreviation"])
        switch (format, runtime, ranker) {
        case (5, "fuyao-gqa-v1", "v6"):
            guard shape.layers == 6, shape.ffn_width > 0, parameters ?? 0 > 0,
                  files[SearchWeights.file] == nil else { throw ModelFailure.unsupported }
            implementation = .v6
        case (6, "fuyao-gqa-v2", "v61"):
            let count: Int
            switch (shape.layers, shape.ffn_width) {
            case (6, 1408): count = 29_109_232
            case (12, 1344): count = 45_630_448
            case (16, 1472): count = 60_183_536
            default: throw ModelFailure.unsupported
            }
            guard version.utf8.count <= 96, shape.context_length == 256, parameters == count,
                  files[SearchWeights.file]?.wholeMatch(of: /[0-9a-f]{64}/) != nil
            else { throw ModelFailure.unsupported }
            required.insert("lattice")
            implementation = .v61
        default: throw ModelFailure.unsupported
        }
        guard let capabilities, capabilities.count == required.count, Set(capabilities) == required
        else { throw ModelFailure.unsupported }
        return implementation
    }

    // The KV tensors expose the decoder's actual number of layers.
    var cacheShape: [Int] { [2 * (architecture?.layers ?? 6), 4, window, 64] }

    func validate(_ model: MLModel, name: String) throws {
        let inputs: [String: [Int]], outputs: [String: [Int]]
        switch name {
        case "Decoder":
            inputs = ["token": [1], "position": [1], "history": cacheShape]
            outputs = ["logits": [1, 16384], "cache": cacheShape, "hidden": [1, 512]]
        case "Joint":
            inputs = ["packed": [1, 1120]]
            outputs = ["scores": [1, 16, 3]]
        case "Future":
            inputs = ["features": [1, 512]]
            outputs = ["proposals": [2, 16384], "stops": [1, 2]]
        default: throw ModelFailure.invalidPackage
        }
        func check(_ features: [String: MLFeatureDescription], _ expected: [String: [Int]]) throws {
            guard features.count == expected.count else { throw ModelFailure.invalidPackage }
            for (key, shape) in expected {
                let type: MLMultiArrayDataType = ["token", "position", "packed"].contains(key) ? .int32 : .float32
                guard let feature = features[key], !feature.isOptional, feature.type == .multiArray,
                      let constraint = feature.multiArrayConstraint,
                      constraint.dataType == type, constraint.shape.map(\.intValue) == shape
                else { throw ModelFailure.invalidPackage }
            }
        }
        try check(model.modelDescription.inputDescriptionsByName, inputs)
        try check(model.modelDescription.outputDescriptionsByName, outputs)
    }
}
