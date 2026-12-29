English | [简体中文](./CHANGELOG_ZH.md)

# Changelog

Format based on [Keep a Changelog](https://keepachangelog.com/en/1.0.0/).

## Unreleased

- Android and Apple keyboards accept Format 5 models and retain Format 4 support. V6 adds Pinyin path search, consecutive initials and mixed spelling. Compatible models update independently.
- Idle training defaults to on after personalization is enabled. Explicit opt-outs are retained. Training starts from eight eligible alternative choices, with repetition limits, independent validation and protection of accepted first choices.
- Android and Apple keyboards now offer amount, playback speed, unit, date and arithmetic conversions. The manual tools accept a composition or selection. Converted results stay out of personal learning.
- The FuyaoRime keyboard edition can be installed on its own. First setup offers online installation, offline import and backup restore. Wanxiang and FuyaoKeyboardLM can be managed independently.
- Added Smart input and Hybrid enhancement. Traditional input lets you toggle Wanxiang. The keyboard displays actual activation status and reuses verified Wanxiang models.

## 27.3.4 (2026-12-28)

- Emoji, symbol and emoticon pickers use the center of the custom bottom bar to make each grid row taller. Split text moves Select all and Paste to the bar while keeping the preview separate. The original layouts return when space is limited.
- The symbol directory, status area and editor inspector can scroll behind the bottom bar while keeping the last row fully visible at the end.
- Backspace dismisses visible next words, phrase completions and predicted punctuation without deleting text, even when held. Release and press again to delete. Repeated deletion no longer reopens predictions.
- Improved punctuation predictions at sentence boundaries. Likely continuations remain available alongside punctuation.

## 27.3.3 (2026-12-27)

- Fixed differences in predictive back and title transitions between keyboard settings and shared settings. Tab changes, expandable rows and progress updates now follow the same motion preference.
- Kept input feedback separate from settings motion. The keyboard still uses its own preference for candidate panels, the toolbar, key previews and clipboard menus.
- Fixed missing first-word predictions when typing before the local model has finished warming up.
- Corrected the production build train for 27.3 to `1D`. This release's Beta uses the previous `1B` train. Both channels keep their existing package IDs, signatures and update order.

[Full changelog](https://github.com/skyrocketingHong/FuyaoKeyboard/blob/v27.3.3/CHANGELOG.md)

## 27.3.2 (2026-12-27)

- Updated single-item deletion feedback for clipboard cards, saved phrases, Rime schemas, update sources and learned terms. Sensitive clipboard entries and learned terms leave without a snapshot.
- Swipe and batch deletion, schema restoration and clipboard undo work as before. Customize deletion effects and colors in motion settings.

[Full changelog](https://github.com/skyrocketingHong/FuyaoKeyboard/blob/v27.3.2/CHANGELOG.md)

## 27.3.1 (2026-12-27)

- Get suggestions when opening a field with existing text or moving the cursor. The keyboard can use text after the cursor to rank candidates when the app permits access.
- The personal dictionary no longer has a 10,000-entry cap. It retains verified input codes and lets frequently used terms compete for first place. Phrase learning across selections and technical term learning are off by default. The keyboard Send action can reinforce verified words still in the field.
- Improved backspace feedback, fuzzy Pinyin protection, touch calibration and Rime history suggestions. The learning overview shows eligible choices and training conditions. Automatic training can run when charging and idle after 20 eligible changes of selection.
- Schedule encrypted backups and sync learning data through a shared folder or HTTPS WebDAV. Large dictionaries use authenticated blocks. Update both keyboards before transferring data because older clients may reject new fields or large dictionaries.
- Improved scrolling in expanded candidates, stroke filtering and toolbar layout. Emoji search follows the selected language and input schema. Emoji font update checks are more reliable.

## 27.3 (2026-12-25)

- Export and restore now share a page with grouped selections, estimates, confirmation and results. Shortcuts preselect related categories.
- Retry saving or verifying an existing file. Rime snapshots finish before compression and encryption. Clipboard history and phrases use bounded batches. Existing 27.2 and legacy ZIP backups remain readable.
- Restore extracts selected categories, checks first-run Rime schemas and reports outcomes and model compatibility after reopening.
- Updated launcher and splash artwork and restored the classic icon option.

## 27.2 (2026-12-24)

- Transfer one encrypted backup between standard, HyperOS and Beta editions. Restore on first launch with Rime schemas or import a legacy user data ZIP.
- Select input models, learning history, personal models, vocabulary, speech resources, saved phrases, fonts and emoji resources. Review the inventory before saving and verify the saved file by readback.
- Restore redeploys Rime schemas, merges user dictionaries and validates personal models. Prepare the NPU speech model again if the chipset differs or only an old runtime cache is available. Keep your passphrase safe.

## 27.1 (2026-12-24)

> This release uses a new Android signing certificate. If you installed a development-signed build, switch to another keyboard first. Export your user data and back up your Rime dictionaries outside the app. Verify the backups before uninstalling the old build. Install the same edition, enable it, and restore your data. A full backup requires the same package ID. Encrypted personal model parameters are excluded.

Fuyao Keyboard `27.1` (product version `27.1.0`, display version `27.1`, shared `1A` build train) for Android 17 (API 37) and later across `arm64-v8a`, `armeabi-v7a`, `x86`, and `x86_64`.

### Added

- **Smart clipboard segmentation and multi-select paste**: Upgraded clipboard suggestions to offline segmentation that prioritizes links, email addresses, numbers (preserving leading zeros in codes and keeping numbers inside links intact), and Chinese nouns. Added the **Split text** panel with tap toggling, sideways swipe range selection, hold-and-drag across rows, automatic edge scrolling, and reversible drag shrinking or deselection, preserving original order and whitespace between adjacent selections.
- **Anchored card menus and dual-edge progressive blur**: Long-pressing a clipboard history or saved phrase card opens an animated single-line menu beside it (Copy, Edit, Share, and confirmed Delete). Vertical IME lists now blur both top and bottom scroll edges so content scrolls smoothly beneath fixed titles and custom dock controls.
- **User data transfer progress and category validation**: Added step, percentage, and processed byte count progress when exporting user data. Backup imports now validate archive structure, package name, file sizes, and CRC in private cache before listing verified categories (settings, databases, Rime, and themes) for selective restore while disabling failed categories.
- **Four-ABI support and dual-signed delivery**: Expanded prebuilt Rime and offline CPU speech libraries to `arm64-v8a`, `armeabi-v7a`, `x86`, and `x86_64` alongside `universal` multi-ABI APKs. Adopted shared `1A` build numbering with separately signed Release APKs and Beta APKs carrying a separate application ID, BETA ribbon, and crash diagnostics.

### Changed

- **FuyaoUI and Kotlin ALWave integration**: Migrated settings scaffolding, navigation, launch theme, and live speech spectrum to shared FuyaoUI modules (`liquidglass`, `alwave`, `diagnostics`), unifying theme presentation for logs, crash reports, microphone prompts, and import errors.
- **Unified icon system and visual balance**: Standardized keyboard and settings icons on Material Symbols Rounded and rebalanced launcher, store, and README icon visual scale.
- **Consolidated About screen and build receipts**: Merged project credits, font data notices, and native licenses into the shared About screen using a single build revision and timestamp shared with APK metadata receipts.
- **Clipboard and phrase visual alignment**: Aligned clipboard history, split-text cards, and saved phrase editors with FuyaoUI and the active keyboard skin; upgrading carries over the previous number extraction preference into **Smart clipboard segmentation**.

### Fixed

- **Clipboard menus and undo retention**: Consolidated IME card menus and delete confirmations into a single attached window and preserved pending undo batches during history cleanup.
- **Settings title pinning and preview routing**: Fixed compact title pinning in settings, routed live preview drags to the active keyboard tab, and reserved stable widths for fixed panel title actions.
- **Build order and release CI**: Ordered generated keyboard assets before copy checks, fixed `sdkmanager` invocation on Ubuntu runners, and wired tag-triggered publishing to verify reviewed signed drafts.

### Compatibility and limitations

- Requires Android 17 (API 37) or later across `arm64-v8a`, `armeabi-v7a`, `x86`, and `x86_64`. Qualcomm QNN HTP (NPU) runtime libraries and the bundled generic model ship only inside APKs that include `arm64-v8a`; other architectures use on-device CPU speech recognition.
- On most devices, pick the signed **fuyaoLite Release** APK matching your ABI (or `universal` for all four ABIs). In filenames, `universal` denotes the multi-ABI split, whereas `fuyaoUniversal` and `miuiUniversal` denote the bundled Qualcomm speech model edition.
- The version code preserves the build number’s numeric suffix, including the Beta marker. Release and Beta use separate signing certificates and application IDs. In-place upgrades require the same package name and signature; if migrating from an earlier development-signed build, back up via **Export user data** or **Rime dictionary backup** before reinstalling.
- Clipboard entries marked sensitive are never segmented offline and cannot be saved as phrases; password and private input fields do not open the voice panel.
- Local Release builds fall back to the Android debug certificate unless `signing.properties` is configured. GitHub Releases publish only reviewed signed Release and Beta APKs with `SHA256SUMS`.

## 27.0 (2026-12-14)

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
