# Changelog

English | [简体中文](CHANGELOG_ZH.md)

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
