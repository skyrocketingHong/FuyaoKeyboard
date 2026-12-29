// SPDX-License-Identifier: LGPL-2.1-or-later
import CoreML
import Foundation

struct KeyboardModelManifest: Decodable {
    enum Runtime { case legacy, v6 }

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
                  maxCandidates == nil, !files.keys.contains(PinyinGraph.file) else { throw ModelFailure.invalidPackage }
            return .legacy
        }
        let required = Set(["ranking", "prediction", "generation", "correction", "abbreviation"])
        guard format == 5, runtime == "fuyao-gqa-v1", ranker == "v6",
              let version = modelVersion, Self.validVersion(version), maxCandidates == 16,
              let capabilities, capabilities.count == required.count, Set(capabilities) == required,
              let shape = architecture, shape.vocab_size == 16384, shape.context_length >= window,
              shape.layers == 6, shape.width == 512, shape.ffn_width > 0,
              shape.heads == 8, shape.kv_heads == 4, parameters ?? 0 > 0,
              files[PinyinGraph.file]?.wholeMatch(of: /[0-9a-f]{64}/) != nil
        else { throw ModelFailure.unsupported }
        return .v6
    }

    // The KV layout and named tensors are the execution ABI. Model revisions,
    // training context, internal FFN dimensions and total parameter count can vary.
    static func validate(_ model: MLModel, name: String) throws {
        let inputs: [String: [Int]], outputs: [String: [Int]]
        switch name {
        case "Decoder":
            inputs = ["token": [1], "position": [1], "history": [12, 4, 64, 64]]
            outputs = ["logits": [1, 16384], "cache": [12, 4, 64, 64], "hidden": [1, 512]]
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
