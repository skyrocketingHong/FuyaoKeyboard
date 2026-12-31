English | [简体中文](PLAN_ZH.md)

# FuyaoKeyboard for Apple platforms

**The plan covers two native products.** iPhone and iPad share a containing app and a keyboard extension. Mac has a settings app and a system input method. Both products share a Swift input core, Rime, extended symbols and personal dictionaries. The mobile layout follows the iOS 27 and iPadOS 27 system keyboards. Mac supports custom candidate panel themes. Both products use system Dictation by default.

This document defines the proposed architecture and acceptance criteria. See [builds and acceptance](BUILD.md) for the client projects, signing scripts and workflows. The [Android guide](../docs/GUIDE.md) and current input behavior define the feature baseline, subject to the platform constraints below.

## 1. Projects and dependencies

Start with Xcode 27.2, Swift 6, iOS/iPadOS 27.0 and macOS 27.0. Prioritize arm64 devices, the Apple silicon simulator and Apple silicon Macs. Confirm deployment targets, supported devices and identifiers when creating the project.

| Proposed target | Repository path | Responsibility |
|---|---|---|
| FuyaoKeyboard | `apple/iOS/App/`, `apple/iOS/Settings/` | SwiftUI onboarding, settings, downloads, deployment, backup and diagnostics |
| FuyaoKeyboardExtension | `apple/iOS/KeyboardExtension/`, `apple/iOS/KeyboardUI/` | UIKit keyboard, touch handling, composition, candidates and toolbar |
| FuyaoKeyboardMac | `apple/macOS/App/`, `apple/macOS/Settings/` | SwiftUI settings, resource management and input source setup |
| FuyaoInputMethod | `apple/macOS/InputMethod/`, `apple/macOS/CandidatePanel/` | InputMethodKit sessions, AppKit candidate and utility panels |
| Mac input sources | `apple/macOS/InputSources/` | System input sources, app rules and menu symbols. The input method executes switches. The settings app manages rules and previews. |
| Mac candidate UI | `apple/macOS/CandidateUI/` | Shared layout, font fallback and theme settings for the preview and input method |
| Shared core | `apple/Package.swift`, `apple/Sources/` | Start with KeyboardCore and RimeKit. Group prediction, learning, clipboard, symbols, backup, sync, preferences and diagnostics by dependency |
| Native libraries | `apple/Native/` | Pin sources, digests and licenses. Build XCFrameworks with device, simulator and Mac slices |
| Build and tests | `apple/FuyaoKeyboard.xcodeproj`, `apple/Config/`, `apple/scripts/`, `apple/Tests/` | Shared schemes, channel entitlements and common local and CI scripts for testing, packaging and signature checks |

Use Swift for the application and UI. Import librime's `rime_get_api` through a C module and retain the upstream C++ engine, OpenCC, Lua, LevelDB and any other required components. Introduce minimal Objective-C or Objective-C++ adapters only where Swift interoperability falls short. Verify extension-safe APIs and native plugin registration. Retain upstream licenses.

The Android project lives in `Android/`. Derive cross-platform fixtures from `input/keyboard/`, `input/picker/`, `lm/` and `data/` under `Android/app/src/main/java/ing/fuyaoskyrocket/keyboard/`. Capture existing test expectations first. Move common symbol mappings, indexes, protocols and synthetic fixtures into `shared/` incrementally. Both platforms should read or generate tables from one source. Replace existing tables only after Android regression checks pass. Keep skins, JNI, Compose, FuyaoUI, QNN and vendor APIs on Android.

## 2. Input flow

```mermaid
flowchart TD
    A["Touch or hardware key"] --> B["Check session and privacy permissions"]
    B --> C["Serialize keys and Rime composition"]
    C --> D["Show original candidates immediately"]
    D --> E{"Selected model"}
    E -->|Traditional| F["Keep original candidates"]
    E -->|Local| G["Core ML"]
    E -->|Apple Intelligence| H["Foundation Models on device"]
    H -->|Unavailable| G
    G -->|Unavailable| F
    H --> I["Check result and session ID"]
    G --> I
    I -->|Still valid| J["Display reranking or predictions"]
    F --> K["Serialize confirmed text insertion"]
    J --> K
    K --> L["Check learning and prediction permissions separately"]
```

Serialize Rime calls within each process. Isolate composition, candidates and pending predictions by input session. Keys, candidate selection, symbols and paste share a commit queue. Preserve absolute Rime indexes. On Mac, map digit shortcuts to the displayed candidates. Cancel pending tasks and discard stale replies on field, schema or model changes, redeployment or stricter permissions. Retry only inference after prediction failures. Never repeat a commit or learning event.

### Text prediction

| Mode | Behavior and fallback |
|---|---|
| Traditional | Use the current Rime schema, dictionaries, grammar and user frequencies. Keep this path available for every schema |
| Local small model | Smart mode and the default Hybrid mode use FuyaoKeyboardLM for reranking, sentence optimization, spelling suggestions, next words and short completions. Keep Rime results if assets are missing, the schema is incompatible or memory is low |
| Apple Intelligence | Use [Foundation Models](https://developer.apple.com/documentation/foundationmodels) with `SystemLanguageModel.default` and `LanguageModelSession`. Rerank during pauses and offer optional continuations after commits. Fall back to the local model only when available and permitted, then to Rime |

Apple exposes a general-purpose on-device model. QuickType's full prediction pipeline and personal dictionary have no public equivalent. Check [model availability](https://developer.apple.com/documentation/foundationmodels/detecting-available-apple-foundation-models), language support and actual runtime access. Bound context, execution time and candidate count. Permit one active request per session. Reranking may return only existing candidate IDs. Completions require explicit selection. Keep inference on device. Verify the actual extension and Mac input method separately. Show the preferred and active modes and any fallback reason.

Add `fuyao_keyboard_lm/export/coreml.py` in the separate FuyaoKeyboardLM project. Export the backbone, joint ranker and multi-step predictor from the same weights and vocabulary. Include vocabulary, syllables, costs, manifest and verification results. Compare incremental inference, top choice agreement, completions and quantization error with reference outputs. Format 4 has about 28.09 million parameters, an estimated 26.8 MiB of INT8 weights alone. Measure cold start, time to first candidate, P50/P95 prediction latency, peak memory and sustained typing with full dictionaries before choosing quantization or a smaller profile. Validate and smoke-test models in the management app, keeping the previous version. The V7 preview uses Format 6. See [model compatibility](BUILD.md#core-ml-model-compatibility) for import requirements. Text prediction and speech recognition are independent.

## 3. iPhone and iPad keyboards

Use [UIInputViewController](https://developer.apple.com/documentation/uikit/uiinputviewcontroller) and `UITextDocumentProxy` for marked text, selection, cursor movement and commits. Show composition inside the keyboard if the client cannot support inline marked text. Respect numeric, email and URL fields, capitalization and Return behavior. Support switching and the long-press keyboard list. Avoid duplicating system-supplied globe and Dictation keys. Secure fields, certain phone fields and apps that disable third-party keyboards use the system keyboard.

Compare key order, corner radii, row heights, spacing, fonts, materials, Shift states, long-press menus, previews, sounds and haptics against iOS 27. Use system fonts, SF Symbols and public materials while keeping Fuyao's candidates and shortcuts. Keep popovers inside extension bounds. Settings previews share layout and rendering with the actual keyboard. Cover light and dark modes, both orientations, rapid multi-touch, VoiceOver, increased contrast, reduced transparency and reduced motion.

| Layout | Behavior and acceptance |
|---|---|
| iPhone | Adapt portrait and landscape separately. Retain number, symbol, emoji, comma, space, language and Return actions. Expand space when the language key is hidden |
| Full-size iPad Pro | Use a dedicated number row, Tab, Shift, Delete, Return and punctuation. Use the full width for candidates and relayout on resize |
| Split iPad | Divide one input view into adjustable left and right thumb zones with space available on both sides. The gap still occupies keyboard space and cannot guarantee touch passthrough |
| Floating iPad | The system controls width, position and movement. Adopt a compact layout automatically. Preserve composition, Shift and gestures across floating, docking and multitasking transitions |

Follow [Apple's custom keyboard layout guidance](https://developer.apple.com/documentation/uikit/configuring-a-custom-keyboard-interface) and [iPad split and floating keyboard guidance](https://support.apple.com/en-us/102513). The extension can switch between full and split layouts. The system controls floating mode.

### Symbol and gesture checks

- Compare each key against `KeyboardLayouts.kt`, `FuyaoKeySwipe.kt` and `SwipeSymbolDirection.kt`. Retain rich symbols, swipe up, swipe down and disabled modes. Toggle hints independently. Show paired labels in rich mode and allow top-right or bottom hints where applicable in normal mode. Adjust hint size and both swipe thresholds independently.
- Preserve long-press mappings and delay, key previews, cursor movement and quick selection with space, language-key behavior, Shift flicks for Tab, and downward C/V flicks for copy and paste. Respect system permissions. Distinguish Rime key events from literal inserts. Test Chinese punctuation, ASCII output in English, financial numerals on upward digit flicks, full-width digits on downward flicks, landscape digits and single Return actions.
- Keep all 38 offline symbol groups, emoji, emoticons, recents, search, skin tones, unsupported character filtering, fallback fonts, size, cell width, rows and Unicode list updates. Commit intact grapheme clusters without display placeholders. Use an isolated search session. Distribute only licensed fonts and artwork.
- Preserve composition editing, expanded candidates, paging and filters for single characters, radicals, strokes and emoji. Order toolbar actions by stable IDs and bind dynamic options by name. Keep the touch target stable when predictions arrive mid-press.

## 4. macOS input method and native settings

Use [InputMethodKit](https://developer.apple.com/documentation/inputmethodkit). One `IMKServer` manages a separate `IMKInputController` per client. Use `setMarkedText` for composition and `insertText` to commit. Use a nonactivating AppKit panel for candidates. Locate the current line using a UTF-16 offset within the composition. Align the panel with the start of the composition on one line and start a new anchor at the insertion point after a wrap or display change. Prefer the space below the line, moving above or reducing the visible area if needed. Check full screen, multiple displays, scaling and placement near screen edges.

Default to compact horizontal layout and offer paged horizontal and vertical layouts. Horizontal rows and the expanded grid share a column count. Measure each candidate and extend the panel to the right for long phrases. Keep the same width when expanding and collapsing. Fades and size changes share a display clock and can reverse mid-transition. Support arrows, paging, mouse input and contextual actions during composition. After a commit, show only the first suggestion. Accept it with Space alone and dismiss it on any other action. Share sizing, font order and rendering between the panel and preview. Keep independent light and dark palettes. Fall back through installed fonts in order, ending with the system font.

Expose schemas, language mode, models, settings and tools in the input menu. Map touch features to configurable shortcuts or a symbol panel, preserving system shortcuts and avoiding global key monitoring. Support per-app input modes while isolating context across windows. Separate registration from user activation. Support per-user installation under `~/Library/Input Methods/` or system-wide installation under `/Library/Input Methods/`. Share a sync folder with Squirrel and exchange snapshots by installation ID. The user can set that ID as the device name during a manual sync. Never share a live writable database. Optionally include encrypted personal learning data and the ranking model in the same device folder.

App switching and status indicators follow the [Input Source Pro interaction model](https://github.com/runjuu/InputSourcePro/tree/9f83badd50526eb3ad43d6a6c52bb270def7bffc) using NSWorkspace, public Text Input Sources APIs and AppKit. The input method checks the frontmost app and secure input state before switching and reads back the active source afterward. Rules collect no keystrokes, host text or browser addresses. Menu bar icons and indicators are off by default.

Use SwiftUI with `NavigationStack` and `Form` on iPhone, `NavigationSplitView` on iPad and a native `Settings` scene on Mac. Match Android’s settings groups with native Mac controls. Input and Models › Input Model brings together input modes, Wanxiang, local models, dynamic dictionaries and Personal Learning. Under Keyboard, use Keyboard Appearance for themes and previews and Typing and Shortcuts for input behavior. iPhone and iPad keep Layout & gestures, Text Prediction and Personal Learning.

## 5. Dictation, data and privacy

**Use system Dictation first on both platforms.** Retain the system Dictation entry when available on iOS/iPadOS and the system shortcut on Mac. The extension cannot access the microphone, even with Full Access. System Dictation follows system language, network and privacy settings. The first release needs no speech model download, recording permission or separate speech service.

Evaluate SenseVoice-Small, Core ML or existing ONNX models only if system Dictation falls short of a specific offline or language requirement. Custom recording, hold-to-talk, streaming dictation, confirmation panels and waveforms are optional. Restrict them to an authorized Mac process or the user-opened mobile app. Never force the containing app to open from the keyboard. Optional speech recognition does not gate delivery or affect the three text prediction modes.

- **Schemas and updates.** Preserve the codes of installed schemas, including full Pinyin, Shuangpin, T9, Wubi, Simplified and Traditional Chinese, Cantonese, Japanese and direct English. Support ordering, language overrides, YAML editing, trusted local imports and full or incremental FuyaoRime updates. Let users select the initial source and keep basic direct typing available before configuration. Recover interrupted transactions first. Deploy and verify in staging before atomic activation. Preserve installation identity, patches and user dictionaries. Bundle required scripts for review and restrict downloads to configuration and data under [App Review Guidelines](https://developer.apple.com/app-store/review/guidelines/) 2.5.2, 4.4.1 and 5.2.5.
- **Shared data.** Follow [Full Access rules](https://developer.apple.com/documentation/uikit/configuring-open-access-for-a-custom-keyboard). Without permission, read settings, deployed dictionaries and models from the App Group and keep writable data in the extension sandbox. Enable validated snapshot writes only with permission and revert to read-only access on revocation. Management apps handle networking, deployment and training. Typing must work offline and without Full Access.
- **Learning and clipboard.** Separate prediction and learning permissions. Default learning to off. Disable both for sensitive input. Avoid reading host context during searches and remote compatibility mode. Learn only from confirmed commits. Support phrases, associations, personalized recall, mistype statistics, historical indexes, incremental training and rollback. Require user-initiated paste on mobile and respect NSPasteboard authorization on Mac. Keep history, pinning, editing, offline segmentation, multi-selection and snippets. Mask sensitive data and exclude it from segmentation and snippets. Keep raw text, candidates, recordings and keystroke traces out of diagnostics.
- **Backup and sync.** Test round trips against Android's encrypted `.fkb`, `.fuyaokeyboardbackup` and WebDAV protocols. Support authorized folders, conditional writes, source deduplication, tombstones and system-scheduled work. Authenticate and validate archives before previewing portable categories. Explain skipped platform assets. Read back writes and roll back failures. Store credentials in Keychain and keep touch calibration and device keys local.

## 6. Build, signing and CI

The existing [Android workflow](../.github/workflows/ci.yml) runs independently. Plan `.github/workflows/apple.yml` and `.github/workflows/apple-release.yml`. Prefer the [xcode-27 ARM64 image](https://github.com/actions/runner-images/blob/main/images/macos/xcode-27-arm64-Readme.md), resolve `DEVELOPER_DIR` by version and verify Xcode, SDKs and dependency digests. Fail explicitly on a toolchain mismatch.

| Trigger | Proposed steps |
|---|---|
| PRs affecting Apple, shared assets, version sources or workflows | Compile all four targets without signing and run Swift, layout, Rime, protocol and privacy tests without access to signing keys |
| Relevant pushes to `main`, `beta`, `beta/**` and `vY.M.P-beta…` tags | Sign trusted Beta builds, verify and store in Actions Artifacts |
| Stable `vY.M.P` tags | Bypass path filters. Check version and commit, run the full suite, archive and verify signatures. Authorize uploads, publication and notarization separately |
| Manual | Choose platform and channel. Default to build and verification only |

Read the product version from `Android/build-logic/convention/src/main/kotlin/Versions.kt` and check `Android/build-baseline.properties`. Persist a separate Apple counter. Reserve once per batch and stamp `CFBundleShortVersionString`, numeric `CFBundleVersion` and display number `FuyaoBuildTrain` before signing. Keep the containing app and extension consistent. Advance release baselines only after a verified release.

The proposed mobile identifier is `ing.fuyaoskyrocket.keyboard` with `.extension` appended for the extension. Append `.mac` and `.mac.inputmethod.Fuyao` for the Mac manager and input method. Append `.beta` to the Beta app identifier and use that prefix for its extension. Isolate App Groups, Keychain and signing configurations. Use protected environments and temporary keychains. Check architectures, nested signatures, entitlements, channels, versions and SHA-256, then clear credentials.

Store archives, symbols, manifests and checksums under `build/apple/` by channel and platform. Use registered-device signing for mobile testing and distribution signing for TestFlight and App Store builds. For Mac distribution, verify Developer ID, hardened runtime, PKG and tickets under Apple's [packaging](https://developer.apple.com/documentation/xcode/packaging-mac-software-for-distribution) and [notarization](https://developer.apple.com/documentation/security/notarizing-macos-software-before-distribution) guidance. Keep Apple artifacts separate from Android release drafts.

Share the planned entry points in `apple/scripts/` between local builds and CI from the first build. Restrict signing to trusted jobs.

| Proposed scripts | Inputs and checks |
|---|---|
| `build-native.sh` | Verify sources and licenses against `apple/Native/Dependencies.lock`. Build separate iPhoneOS, iPhoneSimulator and macOS slices and check librime, Lua, OpenCC and Rime plugins |
| `test.sh` | Run Swift tests, synthetic schema replays and interoperability checks. Match actions, grapheme clusters and selection indexes against Android’s `FuyaoKeySwipeTest`, `PickerGridTest` and `CandidateFilterTest` |
| `build.sh`, `reserve-build-number.py` | Reserve a single number per batch with a locked persistent counter. Build the iOS app and extension and the Mac manager and input method. Compile-only checks do not consume distribution numbers |
| `package-macos.sh`, `verify-artifacts.sh` | Create the Mac installer and separately verify the mobile app, its extension and Mac artifacts. Leave signed bundles unchanged |

## 7. Delivery and acceptance

| Batch | Evidence required |
|---|---|
| 1. Minimal input path | All four targets compile. Swift creates a Rime session, composes, selects and cancels Chinese input using a synthetic schema and types English directly. CI reproduces the build |
| 2. Platform feasibility | Test full FuyaoRime dictionaries, Core ML, Apple models, permission changes, memory pressure and fallback on hardware. Record sanitized device class, OS, latency and peak memory |
| 3. iPhone | Compare keys, all symbol settings, touch, candidates and previews against real keyboard behavior and inspect visually |
| 4. iPad | Full, split and floating layouts remain usable in both orientations and multitasking |
| 5. Mac | Validate native menus, shortcuts, candidate placement and client switching across applications |
| 6. Management and tools | Verify native settings, deployment, emoji search, clipboard, snippets, system Dictation and privacy restrictions |
| 7. Prediction and learning | Verify all three modes, language gates, stale request cancellation and learning rollback. Explain unavailable capabilities |
| 8. Cross-device data | Round-trip Android and Apple backups and recover from concurrent writes, revoked access, damaged archives and interrupted transactions |
| 9. Distribution | Verify signatures, installation, upgrades, input source activation and device experience independently. Distribute only as authorized |

CI uses synthetic data and test models. Verify visuals, system Dictation, real model access, memory limits and third-party client behavior separately on physical devices.
