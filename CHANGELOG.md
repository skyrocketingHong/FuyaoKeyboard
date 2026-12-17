# Changelog

English | [简体中文](CHANGELOG_ZH.md)

## 27.1

### Interface, navigation and icons

- Integrated the shared FuyaoUI settings shell, navigation, launch theme and Kotlin `ALWave` spectrum, and aligned crash reports, log actions, microphone prompts and import error dialogs with the shared theme.
- Unified keyboard and settings icons on Material Symbols Rounded and rebalanced launcher, store and README icon visual scale.
- Consolidated project credits, font data notices and native component licenses into the shared About screen with a single build revision and timestamp matching APK receipts.
- Fixed compact title pinning in settings and routed live preview drags to the active keyboard tab.

### Smart clipboard segmentation and panel interactions

- Upgraded clipboard suggestions to offline **Smart clipboard segmentation**, prioritizing links, email addresses, numbers (preserving leading zeros in codes and keeping numbers inside links intact) and Chinese nouns. The previous number extraction setting carries over automatically; entries marked sensitive are never segmented or saved as phrases.
- Added the **Split text** multi-select panel with tap toggling, sideways swipe range selection, hold-and-drag across rows, automatic edge scrolling and reversible drag shrinking or deselection, preserving original order and whitespace between adjacent selections.
- Aligned clipboard history and saved phrase panels, editors and cards with the shared UI and active keyboard skin. Long-pressing a card opens an animated single-line anchored menu beside it (Copy, Edit, Share and confirmed Delete) within a single attached IME window, and history cleanup now preserves pending undo batches.
- Added progressive blur on both scroll edges of vertical IME lists, letting content scroll beneath fixed titles and custom dock controls while reserving stable widths for title actions.

### User data transfer

- Added step-by-step progress, percentage and processed byte counts when exporting user data.
- Validated backup archive structure, package name, file sizes and CRC in private cache before import, listing verified categories (settings, databases, Rime and themes) for selective restore while disabling failed categories.

### Four-ABI support and signed delivery

- Expanded prebuilt Rime and offline CPU speech libraries to `arm64-v8a`, `armeabi-v7a`, `x86` and `x86_64`, alongside `universal` multi-ABI APKs. Qualcomm QNN NPU libraries and the bundled generic model are included only in packages containing `arm64-v8a`.
- Adopted shared `1A` build numbering (version codes `270xxxxx`, upgrading cleanly above `27.0`'s `27000000`) with separately signed Release APKs and Debug APKs carrying a separate application ID, DEBUG ribbon and crash diagnostics.
- On most devices, pick the signed **fuyaoLite Release** APK for your ABI (or `universal` for all four ABIs); `universal` in the ABI column means all architectures, whereas `fuyaoUniversal` and `miuiUniversal` refer to the bundled Qualcomm speech model. In-place upgrades require the same package name and signing certificate; if moving from an earlier development-signed build, back up via **Export user data** or **Rime dictionary backup** before reinstalling.

## 27.0

### Choose an APK

Start with **fuyaoLite** on most devices. The standard package is `ing.fuyaoskyrocket.keyboard`. Choose **miui** only if you need `com.baidu.input_mi`, the package name of Baidu Input Method for Xiaomi. If a preinstalled keyboard uses that name with a different signature, use the standard package.

**Lite** is smaller and downloads a chip-specific NPU model on supported Snapdragon devices. **Universal** includes a generic Qualcomm model that compiles on the device during setup. Both editions download the CPU model, vocabulary and voice activity detector as needed. Typing needs no speech models. Install one edition per package name.

### Setup and upgrades

1. Download and install one `.apk`. Input schemas and dictionaries are separate downloads. On first launch, enter `fuyaorime` in **Repository** on the **Download input schemas** screen. Tap **Download and install**, confirm the source and wait for deployment.
2. Enable and select **Fuyao Keyboard** in Android’s input method settings. For offline dictation, open **Model management** under **Voice input**, download the required files and grant microphone access.
3. Before upgrading from a test build, export your dictionaries with **Rime dictionary backup** and save custom configurations separately. This release uses a development certificate and version code `27000000`. In-place updates require the same package and signature. Android usually blocks downgrades from higher version codes. Uninstalling clears app data.

### Initial release

- Built-in librime 1.16.1 supports switching between Chinese schemas and direct English input, reordering schemas, updating configurations and merging user dictionaries with desktop Rime.
- Classic, Gboard Pro and Apple skins have independent colors, opacity, blur and corner settings. Preview the toolbar, candidates and preedit text while adjusting them.
- Swipe to enter symbols, slide on the space bar to move the cursor, search emoji, save phrases and paste individual numbers from the clipboard. Masked content hides number suggestions.
- Hold the space bar to speak, review speech before insertion or dictate while typing and selecting candidates. Completed segments wait until composition or text selection ends. Audio and recognition stay on the device.
- Android haptics work alongside optional HyperOS keyboard presets and bottom bar integration. Bottom bar features and NPU support depend on the system, chip and drivers.
