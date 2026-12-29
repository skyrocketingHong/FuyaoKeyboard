import Foundation

public enum KeyboardStorage {
    static var group: String? {
        Bundle.main.object(forInfoDictionaryKey: "FuyaoAppGroup") as? String
    }

    public static var defaults: UserDefaults {
        group.flatMap(UserDefaults.init(suiteName:)) ?? .standard
    }

    public static var sharedRoot: URL {
        group.flatMap { FileManager.default.containerURL(forSecurityApplicationGroupIdentifier: $0) }?
            .appending(path: "Keyboard", directoryHint: .isDirectory) ?? privateRoot
    }

    static var privateRoot: URL {
        URL.applicationSupportDirectory.appending(path: "Keyboard", directoryHint: .isDirectory)
    }

    public static func writableRoot(fullAccess: Bool) -> URL {
        fullAccess ? sharedRoot : privateRoot
    }
}
