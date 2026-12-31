import AppKit
import InputMethodKit
import KeyboardCore

let application = NSApplication.shared
guard let connection = Bundle.main.object(forInfoDictionaryKey: "InputMethodConnectionName") as? String,
      let identifier = Bundle.main.bundleIdentifier,
      let server = IMKServer(name: connection, bundleIdentifier: identifier) else {
    fatalError("Input method configuration is incomplete")
}
RimeSyncRequest.observe()
SourceMonitor.shared.start()
withExtendedLifetime(server) { application.run() }
