<p align="center">
  English | <a href="GUIDE_ZH.md">简体中文</a>
</p>

# FuyaoKeyboard User Guide

[Back to README](../README.md) | [Build & Release Guide](BUILD.md) | [Changelog](../CHANGELOG.md)

This guide covers the current Android source, including native and Rime profiles, optional prediction, on-device learning, appearance and sync. Older APKs may have different controls.

## Choosing an APK and upgrading

FuyaoKeyboard requires Android 17 (API 37) or later and supports `arm64-v8a`, `armeabi-v7a`, `x86` and `x86_64` (plus `universal` multi-ABI APKs). Pick one `.apk` from [GitHub Releases](https://github.com/skyrocketingHong/FuyaoKeyboard/releases/latest) (source archives cannot be installed):

| Package | Lite (downloads a chip-specific NPU model) | Universal (compiles the bundled Qualcomm model on first use) |
| --- | --- | --- |
| Standard `ing.fuyaoskyrocket.keyboard` | **fuyaoLite** | fuyaoUniversal |
| HyperOS `com.baidu.input_mi` | miuiLite | miuiUniversal |

- **Standard vs. HyperOS**: Most devices should use **fuyaoLite**, including Xiaomi phones that already ship Baidu Input Method for Xiaomi. The HyperOS package reuses `com.baidu.input_mi`; if the preinstalled keyboard has a different signature and blocks installation, use Standard instead.
- **Lite vs. Universal**: The two editions in each row share the same package name and app data—install only one. **Lite** keeps the APK smaller and downloads a chip-specific NPU model on supported Snapdragon devices. **Universal** includes a generic Qualcomm model inside the APK and compiles it on your phone during setup. Both editions support on-demand CPU speech models.
- **Release and Beta** use separate signing certificates and application IDs. Beta adds `.beta` to the package IDs above. Select **Fuyao Keyboard Beta** when enabling the input method. Beta can coexist with Release and with the former Debug package. Each keeps its own app data.
- **Verify your download** by comparing its SHA-256 with `SHA256SUMS` on the release page. Download the APK again if the hashes differ. In-place upgrades require the same package ID and signature and a version code at least as high as the installed one. Back up before uninstalling. Encrypted `.fkb` backups support transfers among the standard, HyperOS and both Beta editions. Key calibration can only be restored to the original installation. Use **Rime dictionary backup** to exchange dictionaries with desktop Rime.

## First-time setup and Rime config updates

When you first open **Fuyao Keyboard**, choose one way to set up input. You can add profiles from either engine later. Both use one Android input method. The APK contains no native input dictionaries or prediction models.

| Input | File or source | How to start |
| --- | --- | --- |
| Native | A trusted Rime-format dictionary (`.dict.yaml` or a ZIP containing tables) | Choose **Download Rime Dict → Add dictionary** and choose a language. Enter a direct HTTPS URL and tap **Download and save**, or tap **Import offline dictionary** to choose a local file. See [Manage dictionaries by language](#manage-dictionaries-by-language). |
| Rime | FuyaoRime or another trusted Rime ZIP or folder | Choose **Import Rime schema** and tap **Download FuyaoRime**, **Import ZIP** or **Import folder**. Confirm and wait for deployment. |
| Jyutping in Rime | The separate `FuyaoJyutping-1.zip` | Select this ZIP alone in the Rime importer. For native Jyutping, choose **Cantonese** in **Add dictionary** and add a Jyutping table. |
| Restore during setup | Encrypted backup with an enabled native dictionary or working Rime schemas | Choose **Restore from a backup** and select either resource. Legacy user data ZIPs still require Rime schemas during setup. |

Enable and select **Fuyao Keyboard** or **Fuyao Keyboard Beta** in Android settings. Each app needs its own setup and dictionaries. Setup skips installation if a working profile is available. A prediction model alone cannot complete setup.

### Manage input profiles

Open **Input profiles** on the home screen. The sortable **Enabled profiles** list shows only profiles whose resources are available. You can mix native and Rime profiles, including several for one language. Drag the handle on each row to change the keyboard order. Disabled and unavailable profiles keep their positions. Tap a profile name to see its status, input settings and model options.

| Task | Steps |
| --- | --- |
| Add or re-enable a profile | Open **Add input profile**. Choose a native or Rime profile under its language name and code. Android provides localized names, with separate groups for scripts and regions. New profiles appear at the end of the list and open in their details page. |
| Restore missing resources | In **Add input profile**, open the affected profile in its language group, then add the missing dictionary or redeploy the Rime schema. Existing settings are preserved. |
| Switch now | Tap **Use this profile** in the profile details. If switching fails, finish composing and wait for any deployment to complete before trying again. |
| Set a default | Tap **Set as default** in the profile details or choose a default under **Switching preferences**. The current selection and the last-used record stay unchanged. |
| Disable and keep settings | Hold a profile and tap **Disable profile**, or turn off **Include in keyboard switcher** in its details. Choose it under **Add input profile** to restore it with its settings. |
| Delete a profile and its settings | Hold the profile or open its details, choose **Delete profile** and confirm. You can delete an original or a copy. Dictionaries, learning data, shared Rime files and other profiles stay intact. |

At least one working profile must remain enabled. Disabling or deleting a profile clears saved choices for it. If it was the default, the first available profile becomes the new default. Restarting, syncing or reimporting a dictionary will not restore a deleted profile. To start fresh, open **Add input profile** and choose a native input method or a Rime schema with available resources. To recreate a copy, duplicate an existing profile.

Tap **Rename** to change a display name. On a working profile, choose **Duplicate profile** and confirm the name to append a copy and open its details. Profiles can share a dictionary and keep separate language, layout and model preferences. Copies of a Rime profile also share the schema’s YAML patch. Default native names follow the app language. Custom names and copy names stay unchanged.

Open **Input profiles → Switching preferences** to manage startup and cycling. A valid choice for the current app takes priority, followed by the last-used profile and then the default. If the default lacks resources, the keyboard temporarily uses the first available profile in the list.

- **Remember the last input profile** is on by default. Turn it off to start with the default profile when no per-app choice applies.
- **Remember profile per app** is off by default. First enable **Personalized ranking** under **Dictionaries → Dictionary actions → Learning and privacy**. Private fields never save app choices. Turning off per-app memory clears these choices on this device.
- **Include direct English in keyboard rotation** is on by default. Turn it off to skip direct English when cycling with the globe key. The Chinese/English key still works for temporary switches. The separate English profile keeps its place in the list.

### Input language and keyboard layout

Open any native or Rime profile in **Input profiles**. Under **Input settings**, choose **Input language** and **Keyboard layout** independently. For example, duplicate Mandarin Pinyin, keep **QWERTY** on the original and choose **9-key keypad** on the copy. Both can use Simplified Chinese. Switching profiles restores the corresponding layout.

The language picker shows regional flags where applicable, localized names and BCP 47 tags such as `zh-Hans-CN`, `zh-Hant-TW`, `yue-Hant-HK` and `ja-JP`. For another language, select **Custom language tag** and review the recognized language before saving. The keyboard normalizes `zhcnhans` to `zh-Hans-CN`. Changing the input language keeps the method, dictionary and app language intact. Dates use the app language and stay consistent across profiles. For native Mandarin, set **Output script** to **Follow the language** or choose Simplified or Traditional Chinese explicitly. Rime schemas control their own character conversion.

Keys 2–9 show `ABC`, `DEF`, `GHI`, `JKL`, `MNO`, `PQRS`, `TUV` and `WXYZ` in order. These are the primary labels and stay visible when secondary labels are hidden.

- **Native Mandarin Pinyin** — Tap one group per letter. The T9 decoder uses the dictionary to resolve ambiguous spellings. For `nihao`, tap `MNO → GHI → GHI → ABC → MNO` (code `64426`), then choose a candidate. T9 is a layout for Mandarin Pinyin. Upgrades preserve enabled or customized legacy T9 profiles as Pinyin with the 9-key layout.
- **Numeric Rime schemas** — T9 schemas receive digit codes directly and generate their own candidates.
- **Other alphabetic profiles** — Tap a group, then choose a letter from the menu. Hold a group key to enter its digit. Jyutping can use digits 1–6 for tones during composition.
- **Number entry** — Tapping `123` or entering a numeric field opens the standard number pad. The center pad on a split landscape keyboard also keeps its numeric behavior.

### Native input and dictionaries

The native engine builds a local index from Rime-format dictionary tables. Typing works offline without a Rime deployment or prediction model. **After upgrading from an older version, add tables again for each language.** Android no longer loads, imports or restores legacy `.fydict` files or dynamic `knowledge.zip` packages. Existing personal entries, input history and original Rime data are preserved.

Adding your first Mandarin dictionary enables Mandarin Pinyin by default. Enable Flypy under **Add input profile**. Cantonese Jyutping, Japanese Romaji and English each use tables for their language. Pinyin and Jyutping support **Allow abbreviations**. Jyutping accepts input with or without tones, which you can enter from the number row or secondary keys. Chinese and Japanese profiles have switches for their respective punctuation. The English profile keeps the original spelling and offers word completions. Direct English remains available separately.

The Pinyin composition automatically separates syllables. For example, `shide` displays as `shi de` and the partial input `shid` as `shi d`. If you select 是 first after typing `shide`, the composition reads `是 de`. Cursor movement, Backspace and committing the original spelling use the actual keystrokes. To specify a syllable boundary yourself, type an apostrophe as in `xi'an`.

Under **Mandarin Pinyin → Fuzzy Pinyin**, set a direction for each initial or final. With `z → zh`, typing `zi` can also match `zhi`. Choose **Both ways** for the reverse match as well. **Matching priority** offers **Prefer exact matches**, **Smart ranking** and **Prefer fuzzy matches**. **Suggest spelling corrections** is separate. Tap a suggestion marked `↺` to accept it. Selecting a partial match leaves the remaining code editable until you confirm the whole composition.

#### Manage dictionaries by language

Open **Dictionaries** from the home screen. Under **Dictionary language**, choose Mandarin, Cantonese, Japanese or English. Opening this page from a native profile selects its dictionary language. Mandarin Pinyin, Flypy and the 9-key keypad share entries across Simplified and Traditional output. Profile copies, layouts and interface languages do not create new dictionaries. Direct English remains separate from the English profile.

1. On the **Dictionaries** tab, choose **Download Rime Dict** and tap **Add dictionary**. Use **Import Rime schema** for a complete Rime setup.
2. Enter a trusted direct HTTPS URL and an optional dictionary name, then tap **Download and save**. Leave the name blank to use the original table name. You can rename the dictionary later in its details. You can also tap **Import offline dictionary** to open a local UTF-8 `.dict.yaml` or ZIP file. If the main table uses `import_tables`, include all referenced tables in the same ZIP, preserving their directory structure.
3. By default, the Mandarin importer reads the main table from a full [FuyaoRime](https://github.com/skyrocketingHong/FuyaoRime) ZIP and skips add-ons under `custom_dicts/`. To add one separately or choose among several possible main tables, turn on **Specify the word list inside the ZIP** and enter the relative path **before** downloading or selecting the file. For example, `cn_dicts/ext.dict.yaml` selects the extension table. The `.dict.yaml` suffix is optional. For entries without Pinyin, the importer looks up readings in character tables in the ZIP or enabled Mandarin dictionaries. Install a base dictionary first for better coverage.
4. Wait for validation and indexing. ZIP files can be up to 512 MiB. A standalone table or all tables read in one import can total up to 256 MiB uncompressed. If import fails, check that the URL returns the file, the ZIP contains the referenced tables, the codes match the language and the device has room for the index. Native import reads dictionary data without deploying Rime schemas or running scripts.

These are the paths for common add-ons in a full FuyaoRime ZIP. Check the contents of your archive, as files can vary by version.

| Dictionary | Table in ZIP |
| --- | --- |
| Trending terms | `custom_dicts/popular_new_words.dict.yaml` |
| Web slang | `custom_dicts/web-slang.dict.yaml` |
| Wikipedia | `custom_dicts/zhwiki.dict.yaml` |
| Moegirlpedia | `custom_dicts/moegirl.dict.yaml` |
| Names | `custom_dicts/chinese_names.dict.yaml` |
| Places | `custom_dicts/cn_places.dict.yaml` |
| Idioms | `custom_dicts/chengyu_suyu.dict.yaml` |
| Poetry | `custom_dicts/gushi_mingju.dict.yaml` |

To try a small Mandarin table, save this example as `sample.dict.yaml` in UTF-8. Separate the term, code and weight with tabs. Use spaces between Pinyin syllables.

```text
---
name: sample
columns: [text, code, weight]
...
是的	shi de	100
西安	xi an	80
AI助手	AI zhu shou	60
```

Open a dictionary to search by term or reading. Entries show their reading and ranking weight, separate from your usage count. Compare the source file’s SHA-256 in the details with the digest published by the provider. Several enabled dictionaries can contribute words to a single sentence. Set **Dictionary priority** to low, standard or high for each one. Disabling or deleting a dictionary preserves personal words and input history. Disabling the last table for a language makes its native profiles temporarily unavailable.

**Updates and rollback** — Paste a [FuyaoRime dictionary subscription link](https://github.com/skyrocketingHong/FuyaoRime#quick-start) to detect the category automatically. Leave table selection off for these standalone ZIPs. A version-specific link stays on that release unless you choose **Switch to the latest version link**.

Tap **Check for updates** or change **Update this dictionary automatically** in the dictionary details. **Check daily on unmetered networks** is on by default. Android checks enabled subscriptions that allow automatic updates when network, battery and storage conditions permit. Conditional requests can skip unchanged files. A failed update leaves the current version in place. Updates and rollbacks keep your custom name. Import local files again to update them.

When updating the same source and table produces a different index, **Restore previous version** becomes available. Rolling back pauses automatic updates for that dictionary until a successful manual check. Subscription URLs stay on the device. The **Dictionary actions** menu at the top right also opens **Backup and restore**.

#### Manage your personal dictionary and input history

**Personal dictionary** counts terms you add manually. **Input history** contains selections, generated phrases and [records imported from Rime](#import-rime-selections). A word can appear in both lists. Removing a personal entry keeps its history. Deleting history keeps the manually saved word.

1. In **Personal dictionary**, choose the language and tap the plus button. Enter Pinyin for Mandarin, Jyutping with optional tones 1–6 for Cantonese, or kana or romaji for Japanese. English uses the term’s spelling by default. Separate syllables with spaces and readings with commas. For example, enter 你好 and `ni hao` to support Pinyin, 9-key and Flypy lookup.
2. Tap **Save**. Adding an existing term in the same language merges readings and retains the usage count. Manual additions do not increase that count and work without a prediction model or automatic learning. Search and edit fields ask the keyboard to disable personalized learning.
3. Open a personal entry to edit the word or its readings. Search either tab by text, reading or complete code. The default sort is **Frequency**, highest first. Tap the sort button at the top right to choose **Most recent**. Dates come from actual usage. Importing a frequency does not add a date. You can manage existing records when learning is off. For bulk actions, choose **Select** in **Dictionary actions**, select entries, then open the menu again.

**Input history** loads up to 60 entries at a time and fetches the next page as you scroll. Search includes unseen entries and prioritizes exact word or code matches. **Select all** includes all matching entries, including those beyond the current page.
4. Tap a history entry or hold a native candidate in a regular text field and choose **Add to personal dictionary**. Supply a reading if prompted. **Pin** only changes ranking preference. **Ignore** removes the learned influence and stops further learning for that word. Choose **Automatic** to resume learning or unpin a word. Holding a Rime candidate continues to use Rime’s own forget action.

In ordinary text fields, Mandarin entries saved manually or imported from Rime can form part of a sentence when you type their full codes. For example, a personal entry for 西安 can combine with 去 and 旅游 from other tables to produce 去西安旅游. If an entry has several readings, only the readings you saved manually get manual priority.

Older entries with an unconfirmed source appear at the end of the personal dictionary. Review each one to save or remove it. Terms with only a pin or ignore preference and no usage records appear at the end of input history.

Under **Dictionary actions → Learning and privacy**, check whether the action applies to the current language or all languages. Each action preserves manually added words and the original Rime user dictionaries.

| Action | Result |
| --- | --- |
| **Clear usage history** | Keeps manual, imported and pinned terms with their frequencies reset. |
| **Remove learned terms** | Keeps manual, imported and pinned terms and their frequencies. |
| **Clear history** | Removes input history and learning data, including generated phrases and imported frequencies. To keep a word from history, save it to your personal dictionary first. |

After you delete input history, the next training run cannot bring old Rime frequencies back into native ranking. Selecting the word again can teach it anew. Choose **Ignore** to keep learning disabled for that word. Installed dictionaries can still suggest it.

### Install and update Rime

Open **Rime resources** on the main **Input profiles** page to manage installed schemas, configuration files and user dictionaries. Each profile’s details contain its input settings and schema configuration. To install or update schemas, choose **Rime resources → Updates** or **Add input profile → Import Rime schema → Download, import or update Rime schemas**. You can manage sources, check for updates, import ZIP files or folders and add GitHub release repositories with date-based tags.

First-time online installation of FuyaoRime and newly added FuyaoRime sources default to the **Full edition**. You can select the **Keyboard edition**. Existing sources keep their selection. Switching editions downloads the complete configuration. Incremental packages require matching editions and base versions. Updates preserve the device identity (`installation.yaml`) and user dictionaries and roll back on failure. User configuration files live in `Android/data/<package>/files/data/rime`.

Under **Input profiles → Rime resources**, check the required schemas and tap **Apply** to deploy them. Unchecking a schema temporarily disables every profile and copy that uses it. If you previously disabled a profile separately, re-enable it under **Add input profile** after deployment. The **Input profiles** list sets the keyboard order. To edit a shared patch, open the profile and select **Rime configuration → Edit custom configuration**.

**Wanxiang** scores phrase combinations for FuyaoRime full Pinyin. You can enable it during installation. Afterwards, open the full Pinyin profile using `fuyao_rime` in **Input profiles** and toggle **Enable Wanxiang** when supported. Copies of the same Rime schema share this setting. The full edition includes Wanxiang. The keyboard edition needs a separate model only when Wanxiang is enabled and a matching cache is unavailable. Choose **Download and enable** or **Choose Wanxiang ZIP**. For offline installation, you can select a matching pair of keyboard and Wanxiang ZIPs together. The app redeploys and verifies the configuration after a change. Turning Wanxiang off allows the cache to be verified and reused later. Third-party schemas retain their own grammar settings.

To add Jyutping to Rime, open **Input profiles → Rime resources → Updates**, tap **Import ZIP** and select only `FuyaoJyutping-1.zip` with its original name. Existing defaults, order, user dictionaries and update baseline are preserved. For an existing setup, select Jyutping (`fuyao_jyutping`) in **Rime resources** and tap **Apply**. An empty installation selects Jyutping on first import. Try `nei5hou2` or `neihou` for 你好. Missing, extra or changed files and conflicts with locally modified files stop the import. Back up your customizations first.

## Automatic conversions and manual tools

Open a native Simplified Chinese profile in **Input profiles** to enable **Automatic conversions**. The keyboard preserves the first choice and can suggest numbers, currency, fractions, dates, lunar dates, units, symbols and calculations. Type 一点五倍速 to choose `1.5倍速` or 两百块 to choose `200块钱`, `贰佰元整` or `¥200.00`. Amounts are never automatically rounded to cents. These suggestions work without prediction or personal learning. Rime schemas supply their own automatic candidates.

Open **Convert** from the toolbar menu or add it to the toolbar. During composition, hold the expand arrow to convert the complete first choice. Select text to switch Chinese scripts, case, character width or Unicode notation. With no selection, enter a number, unit, expression or component spelling in the panel. Tap a result to insert it, or go back to cancel. Component lookup requires an installed radical dictionary.

Automatic suggestions require a complete Chinese candidate or a recognized full Pinyin or T9 spelling. Conversions are unavailable in restricted fields such as passwords. The panel accepts one line up to 192 UTF-16 code units within the current editor session.

## Skins, appearance, fonts, and custom bottom bar

### Skins and layout

**Classic**, **Gboard Pro**, and **Apple** share the same letter and number layouts, touch targets, and gestures—switching skins changes styling and motion only.

- The full-width QWERTY layout has seven keys on the bottom row by default. Hiding the language key gives that width to the spacebar. The emoji key icon scales with key labels.
- **Independent presets**: Each skin saves its own palette, blur, opacity, and top corner radius.
  - **Classic** uses the original Fcitx5 for Android key faces and rectangular key previews.
  - **Gboard Pro** provides four looks: Material 3 Expressive, Liquid Glass, Glassmorphism, and Nothing.
  - **Apple** provides an iOS-style layout and glass appearance.
- **Menus and confirmation dialogs** follow the design style and light or dark appearance selected in the app. This applies to long presses on keys, candidates, clipboard entries and saved phrases, as well as menus opened from the toolbar and bottom bar. Tap previews still use the keyboard skin.
- **Bottom bar background** extends to the drawable bottom edge of the input method window in full-width and split layouts. The keys, candidates, quick settings, emoji, clipboard and voice panels share the same solid, image or translucent background. Translucent backgrounds combine local blur, a tinted gradient and an AGSL edge effect. Automatic bottom bar clearance only moves the content.

### Keyboard appearance and live preview

Under **Keyboard appearance → Fonts and labels**, choose **QWERTY**, **9-key keypad** or **Numbers** to preview letter groups, labels and text sizes. The preview preserves your typing layout. To change the keyboard you type on, open a profile under **Input profiles** and adjust **Keyboard layout**.

- Toolbar sizing is separate from toolbar button selection and ordering.
- Candidate bar and preedit box side margins can be adjusted independently.
- Keyboard height and bottom spacing are configured separately for portrait and landscape.
- Text padding and font size changes appear immediately in the live preview.

### Pull down for quick settings

When toolbar buttons are visible, swipe down on the toolbar or hold the left menu button. Each icon has a caption. Horizontal swipes still scroll the toolbar and the hide key keeps its usual gestures. Tap the up arrow, swipe up on the segmented header or press Back to close.

Quick settings and **Keyboard appearance → Toolbar buttons** share the same catalog, icon choices and app language. You can open tools here even if they are not pinned. A check mark indicates an enabled switch.

- **Settings** includes appearance, landscape layout, typing and gestures, input model and voice settings. Toggle the custom bottom bar, language key, candidate numbers, key previews, system font, spacebar cursor movement and swipe deletion by word.
- **Data and tools** includes clipboard, saved phrases, editing, conversion, voice input, emoji and input method selection. Tap **Back to keyboard** to close the panel.
- **Rime** actions cover configuration, reload, deployment, sync and options from the current Rime schema. Schema options retain their original labels.

Password and other restricted fields hide actions that access input content. The EditorInfo inspector appears only when enabled in developer settings.

### Landscape keyboard

Select **Keyboard appearance → Layout → Landscape → Landscape keyboard**, or open quick settings and tap **Landscape keyboard**. You can choose a layout in portrait and use it when you turn the device. Pin this control to the landscape toolbar under **Keyboard appearance → Toolbar buttons**.

- **Full width** is the default.
- **Floating keyboard** keeps the full-width key arrangement. Drag the three-dot handle below the keys to move the keyboard or tap it to switch layouts. The keyboard remembers its relative position. Adjust width and landscape height under Layout.
- **Split with an empty center** places the keys on two separate panels with a gap between them.
- **Split with a number pad** puts 1 through 9 in three rows in the middle, with 0 below. On the numeric layout the digits stay in the middle, with operators and controls on the two sides.
- **Split with a continuous background** keeps the keys in two groups. The background, toolbar and candidate strip span the entire keyboard. The blank center has no keys and taps there stay within the keyboard.

Floating and split layouts keep the usual controls and gestures. Shift and Backspace sit at opposite ends of the third row. The bottom row has numbers, symbols, emoji, a comma, Space, the language switch and Return. Both spacebars in split layouts support swiping to move the cursor and pressing and holding. Hide the language switch to widen the spacebar.

### System fonts and fallback font

To use Android's system font on keys and candidates, open **Keyboard appearance → Fonts and labels** and enable **Use system font**. You can also import a local TTF, OTF, or TTC file; the imported font is used only as a fallback for glyphs missing from the system font.

### Custom bottom bar and app language

- **Globe key** — Tap the globe on the custom bottom bar to cycle in the order shown under **Input profiles → Enabled profiles**. Hold to open the list. Choose whether to include direct English under **Input profiles → Switching preferences**.
- **App language** — The interface follows Android's per-app language setting independently of your input profile.

## Gestures, clipboard, symbols, and emoji fonts

### Typing and gestures

Open **Typing and gestures** to configure key behavior, shortcuts, and key feedback:

- Secondary key labels, long-press symbols, and the landscape number layout follow FuyaoKey v2.
- Swipe up on keys for mapped symbol shortcuts; swipe down on selected text to copy or paste.
- Slide from Backspace toward the center of the keyboard. Each step on the ruler selects another word before the cursor. Slide back to shrink the selection or return to the starting point to cancel. Release to delete. Turn off **Shortcuts → Swipe to delete by word** to select one character at a time. Holding still repeats Backspace. Sliding inward stops the repeats and starts selecting from the current cursor. Sliding back cannot restore text already deleted. A swipe dismisses next-word suggestions and selects text in one gesture. Swipe deletion is unavailable in password and restricted fields or when the keyboard cannot verify the selection.
- Slide on the spacebar to move the cursor or navigate candidates, and optionally turn off key popups under **Typing and gestures → Key feedback**.

### Input model

Use **Input model** on the home screen to manage model files, inference devices, suggestions and personalized training. To enable model features, open **Input profiles** and tap a profile. FuyaoKeyboardLM currently supports native Mandarin and compatible Rime profiles using Simplified Chinese, such as `zh-Hans-CN`. Traditional output, Cantonese, Japanese and English use their own dictionaries and input rules. Upgrades preserve compatible settings for existing Rime profiles. New Rime profiles keep their original candidates by default.

| Profile | Reorder candidates | Predict after committing text |
| --- | --- | --- |
| Native Simplified Chinese | Turn on **Use local model**, then enable ranking. Mandarin Pinyin can also add spelling paths. | Independently enable suggestions for the next word, phrase or punctuation. |
| Compatible Simplified Chinese Rime schema | Reorders only existing Rime candidates, preserving annotations, segments and original selection indexes. | Independently enable suggestions after a commit. |

Turn both **Reorder candidates** and **Predict after committing text** off to keep Rime output unchanged. Rime spelling rules, scripts, dictionaries and Wanxiang settings still apply. If a model is missing, times out, fails verification or is unsupported, the keyboard keeps the active engine's base candidates.

#### Import and select a model

1. Get a FuyaoKeyboardLM package for Android (`keyboard.zip`). The CPU, GPU and NPU files (`model.cpu.onnx`, `model.gpu.fp16`, `model.npu.int8`) come from one checkpoint and share `vocabulary.json`. The manifest lists layouts and digests. Keep the ZIP intact. Legacy exports with `model.int8.onnx` or `model.onnx` still work.
2. Under **Input model**, select **Import model ZIP** or **Import export folder**, or enter a trusted direct HTTPS URL and the SHA-256 of the entire ZIP. Redirects are disabled. Each backbone file is limited to 128 MiB and the ZIP to 448 MiB. Use only trusted models.
3. The keyboard verifies the files, vocabulary and runtime and runs a smoke test. Check the import message for the version and whether the current profile uses it. To select a version manually, open **Input profiles**, tap a Simplified Chinese profile, enable ranking or post-commit prediction and choose **Prediction model**. Multiple profiles can share the same weights.
4. **Follow the default model** uses the current regular model. Beta falls back to a debug model only when there is no regular model. You can also pin a version. If that version becomes unavailable, import it again or select another model. The regular and Beta-only debug groups each keep up to two versions. Later imports may replace older versions. **Delete all installed prediction models** removes both groups and preserves Rime and native dictionaries and learning records.

**V6.1 uses Format 6** and supports S (6 layers, about 29.11M parameters), M (12 layers, 45.63M) and L (16 layers, 60.18M). Each ZIP contains one size with CPU, GPU and NPU variants. Import another ZIP to switch sizes. Keep `paths.tsv` and `search.bin` in the package. The keyboard uses this pronunciation table and its learned weights to score paths during Pinyin segmentation.

Install a keyboard with Format 6 support before importing your first V6.1 model. You can then update compatible models independently or import V6.0 (Format 5) and V5.2 (Format 4). The importer checks the runtime, architecture, capabilities and file digests and runs the selected backend’s graphs. It shows the model version and format on success and keeps the last working package if validation fails. Apple clients import `KeyboardCoreML.zip` under **Text prediction**.

The **Allow abbreviations** setting controls abbreviations for native Pinyin. With ranking and **Optimize long sentences** enabled, the model can also use context to search spelling paths. Try `jwyqcf` or `fyjp`. Results depend on the dictionary, spelling and context.

#### V7 previews

V7 previews still use Format 6 with at most 40,000 readings and 2 MiB in `paths.tsv`. The six-layer `7.0.0-preview.1` and compatible packages declaring `enhanced-v1` enable enhanced search directly. Older keyboards may ignore new markers. Keep your regular ZIP for recovery.

**Current Android Release and Beta builds both accept the V7-02 step 1000 preview** (`7.0.0-preview.2`). Select the original Android ZIP under **Input model → Import model ZIP**. The profile’s **Prediction model** list shows the version and training step. This preview goes into the regular model group, so profiles following the default may start using it. When a stable version is available, the importer prefers it for rollback.

This preview carries its original `debugOnly` marker. The keyboard checks Format 6, the `fuyao-v7-02` training job, version, step and SHA-256 of `manifest.json`, then verifies the payload files against the manifest. The manifest fingerprint is `4dee13107f12ae694f978e8c2ce2aed9c680178e73dcd40212f2e42518503710`. For direct downloads, use the provider’s separate SHA-256 of the entire ZIP. Leave the package and manifest intact.

Other models marked `debugOnly` still require **Fuyao Keyboard Beta**. The app stores them separately and excludes them from regular model backups. Successful import means that the package passed format and file checks and a trial run. Try your usual typing patterns to evaluate candidate quality.

Switching to Traditional Chinese output, another language or direct English stops Simplified Chinese model assistance. Changing the language tag alone cannot make an incompatible encoding or script work with the model. Previously verified legacy models without a language declaration are recognized by digest. Confirm the language of other legacy packages in **Input model**.

#### Inference and suggestions

Format 4 can show text alongside a leading punctuation suggestion when continuation tokens carry most of the probability. A strong stop or end-of-sequence prediction keeps the punctuation suggestion on its own, except for a confirmed personal completion. Tap a suggestion to insert it.

The model uses mixed tokens, Pinyin alignment and future-token proposals. CPU uses INT8 weights with floating point computation, Vulkan uses FP16 weights, and Qualcomm HTP uses INT8 weights with 16-bit activations. The isolated worker handles ranking and draft graphs. Only import trusted base packages. The same importer accepts term updates signed by the installed model publisher and bound to its vocabulary. You can roll back to the previous version. These updates apply only to the model. Add native input tables under **Dictionaries**. Simplified Chinese learning uses separate storage. Older records and restored backups without language metadata remain in the previous store for rollback.

Format 3 adds a `joint.onnx` file of up to 8 MiB to the three-model package. It runs on the CPU in the isolated process to rank full Pinyin candidates and score multiple phrase continuations. Device benchmarks measure the backbone only. Corrections still require a tap. Keep a Format 1 or 2 package for rollback to an older keyboard.

**Inference device** defaults to automatic selection. Importing an INT8 bundle or choosing automatic mode starts a benchmark if no matching result exists. The app minimizes the sum of median prediction and reranking times and breaks ties by the sum of P95 values. Setup time is separate. Only successful backends qualify. If testing stops or the model, system or app build changes, the app uses CPU until matching results exist. Run the hardware test to refresh the choice. Explicit manual selections are preserved.

The three-model layout uses per-token dynamic INT8 with ONNX Runtime on CPU, FP16 weights with Vulkan on GPU, and calibrated INT8 fully connected layers with Qualcomm QNN HTP on NPU. Attention and normalization use floating point. The isolated process performs token lookup and scoring. HTP compiles graphs for 1, 4, 16 and 32 tokens on the phone and splits longer sequences. Compiled graphs are saved only after reopening and verification. Prefer NPU falls back to GPU and then CPU. Legacy INT8 packages retain the projection and NNAPI paths. FP32 uses CPU.

V6.1 supports a 256-token context. Candidate reranking uses up to 63 tokens before the cursor. Pinyin lattice search normally scores up to 16 candidates jointly. Battery saver or moderate thermal pressure reduces this to 8. Severe thermal pressure keeps the active profile's base candidates.

The keyboard keeps Pinyin and KV caches in memory only for the current editor session. When the preceding character and search budget stay the same, spelling search can reuse unchanged prefixes. Up to 8 candidates in one batch share prefix computation. The next batch can reuse only the matching KV prefix of the previous batch’s first path, up to the first position that needs a new score.

Tap the installed model to see its layer count, hidden width, vocabulary size, context limit and full weight digest. Tap refresh beside **Last verified device** to retest it. The hardware name appears only after the model runs and passes numerical checks. NPU (QNN HTP) confirms successful execution by HTP. Failed attempts show the backend and error code. NNAPI reports the driver name and the underlying chip depends on the vendor. Runtime accelerator errors fall back to CPU. Base candidates remain available if all backends fail. This setting is independent of speech recognition.

Under **Hardware timings**, start a test to compare CPU, GPU and NPU using the same installed package. Setup includes opening and verifying the selected backend. The app alternates next-token prediction and scoring four candidates with synthetic inputs of up to 16 tokens. Each workload runs three warm-ups and 20 timed calls. Prediction and reranking have separate charts. The solid bar shows the median and the lighter segment extends to the 95th percentile (P95). Within a chart, shorter bars indicate lower latency. Measurements include service calls and output reduction. They exclude editor access, dictionary lookup and screen updates. If the requested device fails, its row shows the reason. The test never changes your device preference. Stopping waits for the current native call to return.

The active engine's candidates appear first. Reranking runs asynchronously. Changing the profile or editor invalidates pending results. Native Mandarin Pinyin corrections require a tap. The keyboard never replaces the typed spelling automatically. After a commit, the keyboard can offer Chinese words, phrases and punctuation, with fewer suggestions when confidence is low. Continue typing to dismiss them.

When a next word, phrase completion or predicted punctuation mark is visible, Backspace dismisses the suggestions and leaves the text and cursor intact. Holding the key does the same. Release and press again to delete, or hold again to keep deleting without reopening suggestions. Backspace still edits active Pinyin, stroke filters and selected text first.

Use **Mix Chinese and English** in the Mandarin Pinyin profile to type a word or model number before or after Pinyin, for example `zhexieapp`. Suggestions depend on the spelling and dictionary. Rime follows its own rules for mixed input.

In a native Simplified Chinese profile, enable **Rank by context** and **Predict after committing text** to use **Suggest when opening or moving the cursor**. When the cursor settles in an ordinary field, the keyboard can suggest words without waiting for a keystroke. **Use text after the cursor** compares how well the following text fits each insertion and leaving the text unchanged. Tap a suggestion to insert it. A selection, an active composition or low confidence may suppress suggestions.

The keyboard requests up to 128 UTF-16 units before the cursor and 64 after it. Apps can limit or refuse access. Existing text is only used for prediction. If the suffix is unavailable, the keyboard can use the prefix. If the prefix is unavailable, it can still use the latest confirmed commit. Search, filter, remote and app-completed fields and fields with suggestions disabled do not provide context to the model. Email, URL and unidentified non-remote editors do not use personal preferences. Password, detected verification, no-learning and direct-input fields remain protected.

To investigate missing predictions, open the keyboard in the affected field and return to **Input model → Last external input field**. This shows what the editor permits. Suggestions still depend on candidate confidence. Only the most recent permission category stays in memory. No app name, field identifier or text is kept for this check.

#### Personal phrases, continuations and typing patterns

Open **Dictionaries**, tap the menu at the top right and enable **Personalized ranking** under **Learning and privacy**. Enable **Learn from this profile** under **Input settings** for each native profile you want to use. Personalization is off by default. All four languages support learning from confirmed choices without a prediction model. Rime profiles keep their own dictionaries, learning and sync behavior.

- **Remember words I use** encrypts short terms that you select and successfully commit in ordinary fields. The dictionary has no fixed entry count. Storage and device resources still matter. Verified schema and spelling keys can outlive recent events. Older words without reliable codes may need another selection before code lookup works.
- **Learn phrase continuations** requires **Remember words I use**. Selecting “这次的测试圆满成功” in one go can teach a continuation if the keyboard recognizes the word boundary. Selecting “这次的测试” followed by “圆满成功” can also establish the association. Matching uses up to 32 consecutive Chinese characters committed in the session. Shorter or weaker matches require repeated observations.
- **Suggest learned phrases** finds learned terms by the active profile's code. Reliable readings can also match full or abbreviated Pinyin. With **Predict after committing text** and **Complete short phrases** enabled, learned continuations can appear in suggestions. Their position depends on context, dictionaries and the available model.
- In **Typing and gestures**, enable **Learn typing patterns** or reset key calibration. The keyboard uses confirmed corrections or backspace replacements on the full Pinyin touch keyboard. After successful commits, the keyboard aggregates errors separately by orientation and touch area settings. Repeated patterns can affect correction order. Key actions stay the same, and corrections marked ↺ still require a tap. The keyboard does not save tap sequences or raw coordinates.

Two more options are off by default.

- **Learn phrases across selections** requires **Remember words I use** and continuations. Turn on **Automatic phrases** to add compound phrases to your history. The keyboard can process personal phrases of up to 32 characters and combine evidence from the last eight continuous selections. A completion can be up to 24 characters. Choosing “电力”, “巡检” and “机器人” can teach “电力巡检机器人”. The keyboard also extracts shorter phrases at dictionary and word boundaries. It checks only its own committed spans against the editor and breaks the chain when attribution is uncertain. Pasted text, inserted saved phrases, dictation and existing drafts are excluded.
- **Learn confirmed technical terms** accepts short names such as ROS2, RM65机械臂 and YOLOv8. Numeric strings, long digit sequences and detected sensitive content are excluded. Direct English input is unchanged.

When an app offers the standard keyboard Send action, a successfully dispatched request adds a small preference for verified selections still present. This does not count them again or establish message delivery. App-owned send buttons, a cleared field and a hidden keyboard do not signal Send. Ordinary learning continues without a Send action. Verified selections can form phrases after a pause or at a sentence boundary.

Fuzzy matching and accidental key corrections have separate settings. Native Mandarin Pinyin follows each direction selected in the profile. Rime uses the schema's own `speller/algebra`, switches and scripts.

The keyboard keeps up to 30,000 recent learning events as digests. Older counts retain no original text or reconstructed dates. Restricted fields such as search, filter and remote input contribute hashed counts only. They cannot add recoverable phrases or calibrate keys. Passwords, verification codes, URLs, email addresses, fields that disallow learning and direct boot block learning. Personal terms and key calibration are encrypted locally. Selected learning data leaves the app only through an export or a transfer you configure. Device sync excludes key calibration.

#### Import Rime selections

Open **Dictionaries → Input history** from the home screen and choose **Mandarin**. This imports Rime user selections. For `.dict.yaml` tables used for native lookup, use [Add dictionary](#manage-dictionaries-by-language). Native Pinyin, Flypy and the nine-key keypad can suggest imported words for complete codes without a prediction model or personalized learning. These entries are excluded from private fields.

1. **Import from this device.** Tap **Import from Rime**. The keyboard reads local Rime Pinyin snapshots on demand. No manual sync is required. To use an external file instead, open **Dictionary actions** at the top right and tap **Import Rime file**. You can import a file without installing Rime schemas locally.
2. **Track progress.** The reader shows the number of valid records checked. The progress bar then shows merged words against the total. You can cancel during preparation, reading or merging. Wait for the final save to complete.
3. **Check the result.** Review the added, updated, duplicate and skipped counts and the new Mandarin **Input history** total. The search resets and words are sorted by frequency, highest first. Matching words keep all readings and the higher frequency. Only new words increase the count. A duplicate-only import reports no changes. The counts for the personal dictionary and installed tables stay unchanged.

Choose a single `*.userdb.txt`, a `.fuyaokeyboardbackup` without whole-archive encryption or a `.zip` with the same structure. Snapshots belong in device folders such as `MyPhone/fuyao_rime.userdb.txt`. Each snapshot is limited to 32 MiB. Archives can contain up to 4,096 entries. The compressed archive and its expanded contents are each limited to 256 MiB. Open encrypted `.fkb` files in **Backup and restore**.

Keep the original filenames and Rime metadata. Supported dictionary names are `fuyao_rime`, `fuyao_rime.custom`, `rime_ice`, `luna_pinyin`, `wanxiang` and `pinyin`. Each import accepts up to 100,000 distinct word and reading pairs. Terms must contain 2–16 Chinese characters, valid Pinyin codes and positive counts. The importer skips invalid, sensitive, ignored and deleted entries. Importing leaves the Rime user dictionary and local typing counts unchanged.

**Find a term.** If the snapshot lists 你好 with the reading `ni hao`, search for 好, `nihao`, `nihc` or `64426`. Flypy matching requires a separate, convertible syllable for each character.

**Upgrade older records.** When the keyboard starts on an unlocked device after an upgrade, it merges earlier separate imports into Mandarin input history. It removes the old import file only after confirming the save. If this fails, the original file remains available. Open the Mandarin dictionary and tap **Retry**. Older entries that only have code digests can still match their text or supported complete codes. The original spelling cannot be reconstructed from a digest. In **Input history**, pin, ignore or delete entries, or save them to your personal dictionary.

#### Train a personal model from history

In **Input model → Personalized training**, tap **Train personal model** or enable **Train automatically when idle**. Both require **Personalized ranking**. Training starts with actual selections and imported frequencies in input history, then reads the local Rime user dictionaries when available. Saving a word to the personal dictionary alone creates no training example. Either source can be used alone. You can keep the current profile without manually syncing or reimporting. The model page shows eligible word counts by source. These counts may overlap.

If Rime is briefly busy, manual training waits and resumes automatically when available. If it remains unavailable, the status indicates whether input history was processed. Training and validation share one snapshot and skip unchanged data. Each word in the same language uses the highest frequency across sources. Cumulative Rime frequencies never create individual selections or correction examples. The model retains fitted parameters and validation evidence.

In **Dictionaries → Dictionary actions → Learning and privacy**, **Learning overview** separates retained commits, effective commits after withdrawals and lifetime local commits. On upgrade, the lifetime counter starts with available local records. Today, seven days and thirty days use local dates. Personal suggestion acceptance is measured over completed choices where the menu offered extra personal suggestions. Compound words and Send feedback do not count as additional selections. A dash indicates insufficient observations.

In **Learning and privacy**, clearing associations removes context bonuses, mixed-language pairs and context features and resets the personal ranking model. Independent terms and codes are retained. Resetting personal models in **Input model** keeps personal terms and learning records.

Frequency learning works without alternative choices. The personal ranking model additionally requires at least 8 confirmed choices that differ from the first candidate. Each word can count up to 4 times toward that threshold. Both the training and validation windows need more than one selected word. At least 4 of the latest choices are held out to check ranking quality. Frequent repetitions have less influence, and a model that harms earlier or recent validation performance or demotes repeatedly accepted first choices is rejected. New samples can trigger another automatic run after 6 hours. You can still tap **Train personal model**. At 500 eligible choices, the keyboard also trains a small neural network and compares it with the existing ranker. Personal training adjusts local ranking preferences and leaves the base model weights unchanged. Selecting a prediction can use a digest of the last eight UTF-16 units committed in this session. Training makes no additional editor reads. First choices, words retained on Send and Rime history can affect preferences without creating fictitious alternative choices. Automatic training is scheduled when eligible. Startup and periodic checks cover deferred work. Unchanged samples skip automatic fitting. Android determines when the device is idle. Training pauses for typing, low battery, power saving, overheating or insufficient storage. Charging is optional.

Training holds out the newest fifth of the choices, with a minimum of four. An update must reduce ranking loss without reducing the number of correctly ordered pairs. Each fit has a two-minute budget and stops during typing or thermal pressure.

Open **Input model → Personal model versions**. Each row shows a saved result, its type, training time and status. Word frequency preferences and candidate ranking keep up to five versions each, with independent activation. Frequency versions are available even without ranking examples. Older installations retained only the most recent frequency fit. The new history starts with that fit. Training on unchanged data produces no duplicate version.

Expand a row to see source counts or ranking validation results, feature versions and model digests. Choose **Activate** or **Delete** and confirm. Deleting a version keeps the dictionary and usage history. To delete the active version, activate another version of the same type first. Versions cannot be changed during training or restore. Results that failed validation are read-only.

If a fit fails to improve and the previous version wins on both of the latest two batches of 50 new choices, the keyboard restores it automatically. Neural weights are encrypted locally. Transfer them with an encrypted backup or retrain from merged observations.

### Clipboard suggestions

Tap the original clipboard suggestion to paste it, or hold it to edit. With clipboard segmentation enabled, up to six distinct suggestions appear alongside it. Links, email addresses, numbers and Chinese nouns take priority. Numbers inside links stay in the link. Codes keep leading zeros.

Tap **Split text** on the suggestion bar or hold a history card and choose **Split text**. Tap to toggle individual pieces or swipe sideways to select a range. Hold a piece before dragging across rows. Drag near an edge to scroll automatically. Start on a selected piece to deselect a range, or reverse direction to shrink it. A normal vertical swipe scrolls the list. Review the preview, then tap **Paste**. Pieces keep their original order and the whitespace between adjacent selections. **Select all** restores the entire original text. Large documents are split only when you open the panel.

When the custom bottom bar has room, **Select all** and **Paste** appear between the globe and microphone. The preview stays above them.

Segmentation runs offline and inherits the previous number extraction setting. Entries marked sensitive are never segmented or saved as phrases.

Tap a clipboard or phrase card to paste its full text. Hold a card to open its menu beside it. For saved phrases, choose Copy, Edit, Share or Delete. Deleting a phrase requires confirmation in the menu. Tap outside the menu or press Back to close it.

Tap the pin on a history card to pin or unpin it. Swipe to delete and tap **Undo** to restore the entry. Clipboard history, saved phrases and split text scroll behind the bottom bar. The last row clears the controls even when the undo prompt is visible. Clearing clipboard history leaves saved phrases intact.

### Offline symbol library

When the custom bottom bar has enough space, the emoji, symbol and emoticon pickers place the return key, category strip and Backspace between the globe and microphone. Each grid row gains space without changing the configured row count. During emoji search, Backspace edits only the search query.

Tap **#+=** to open the borderless symbol grid. When the picker uses the custom bottom bar, the number pad shortcut and category arrow move to opposite ends of the top bar. Both stay below the grid if space is limited or the custom bar is off. Swipe the category strip or tap the arrow to jump directly to any of 38 offline categories, including punctuation, math, units, phonetics, scripts, music, games, CJK radicals, and Japanese kana (hiragana, katakana, half-width, and historical forms). If the active font lacks a glyph, the key displays its Unicode code point and still inserts the original character when tapped.

### Online emoji fonts and Unicode list

Open **Emoji & Symbols → Online fonts** to download optional emoji fonts:

- [Monochrome Noto Emoji](https://github.com/google/fonts/tree/main/ofl/notoemoji)
- [Google Noto 3D Emoji](https://github.com/googlefonts/noto-emoji/tree/main/3D/fonts)
- [Apple Color Emoji](https://github.com/samuelngs/apple-emoji-ttf/releases/latest) (from a third-party conversion project; check the applicable Apple license before using it)

Select a downloaded font under **Emoji style** (five samples stay on one line; the system font works without downloads). Tap **Check** to look for updates to installed fonts and the [Unicode emoji list](https://www.unicode.org/Public/emoji/latest/emoji-test.txt):

- Google fonts check the latest commit on the default branch; Apple Color Emoji checks the latest stable release.
- The app displays version and file size before replacing an installed resource, skips unchanged fonts, and keeps the previous installation if verification or loading fails.
- Restoring the built-in emoji list keeps downloaded fonts; removing the active font reverts to the system default.
- Font files stay in private app storage, search and input run offline, and switching styles only affects how emoji look inside the keyboard—apps always receive standard Unicode text.

## Offline voice input and live dictation

FuyaoKeyboard runs SenseVoice-Small INT8 entirely on-device, automatically detecting Mandarin, Cantonese, English, Japanese, and Korean. Audio is processed in memory and neither audio nor transcripts are uploaded. Password and private editors are excluded from voice input.

### Ways to dictate

1. **Hold Space to speak**: Under **Typing and gestures**, set spacebar long-press to **Hold to speak, release to insert**. Hold Space to record and release to insert the recognized text.
2. **Live dictation (type while speaking)**: Under **Voice input**, set insertion mode to **Live dictation**, then tap the toolbar microphone or HyperOS bottom-bar voice button. The toolbar displays a horizontal spectrum and interim text while each completed phrase inserts automatically. You can keep typing, expand candidates, and pick words without stopping dictation; pending phrases wait until composition ends and any text selection collapses. Tap **Stop** to finish the last phrase, or **Cancel** / hide the keyboard to discard pending speech.
3. **Confirmation panel**: Use the confirmation panel to review recognized text before inserting, or enable automatic insertion on stop. **Cancel** discards unconfirmed text.

On first use, grant microphone permission and tap the microphone button again after returning.

### Preparing models (Lite, Universal, and CPU)

Open **Voice input** to select recognition language, insertion mode, and inference device, then open **Model management** to download the required files once while online:

- **Lite**: Downloads the [official 10-second HTP context](https://github.com/k2-fsa/sherpa-onnx/releases/tag/asr-models-qnn-binary) matching your Snapdragon chip (`SM8350`, `SM8450`, `SM8475`, `SM8550`, `SM8650`, `SM8750`, or `SM8850`), verifies the archive, extracts only `model.bin`, and confirms QNN can open it before activation.
- **Universal**: Uses the generic `libmodel.so` bundled in the signed APK, compiles it on your phone during first preparation, and reopens the compiled cache before switching over.
- **Shared and CPU files**: Both editions download the vocabulary and Silero VAD on demand. CPU recognition uses a separate [pinned INT8 ONNX model](https://huggingface.co/csukuangfj/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-2024-07-17/tree/2365baeacb507f821a0c8120fcee3d484dba7a07) (239,233,841 bytes).

Once prepared, dictation works completely offline.

### Inference device, cache, and spectrum styling

- **Automatic vs. Forced NPU**: Automatic mode prefers Qualcomm QNN HTP and records the reason if it falls back to CPU. Download the CPU model beforehand if you want fallback without network access. Forced NPU reports errors directly instead of falling back.
- **Storage and memory**: Model files, compiled caches, and the latest 20 numeric metrics live in private no-backup storage. The recognizer releases memory after 60 seconds of idle time by default while keeping compiled caches intact. Lite lets you delete and redownload the NPU model; Universal lets you clear or rebuild its cache; both let you remove the CPU model independently.
- **Spectrum appearance**: Under **Keyboard appearance**, **Spectrum** styles the voice panel and **Dictation bar** styles inline dictation. Both support [Voice Glow](https://libraries.dev/voice) color waves or a single keyboard text color, plus thin 0.5 dp capsules. Tap **Test microphone** to preview adjustments live without loading the recognizer (leaving the tab stops recording).
- **Audio pipeline**: A single `AudioRecord` feeds the spectrum at its native 48 or 16 kHz rate. A parallel branch low-pass filters and decimates 48 kHz audio to 16 kHz, applies Silero VAD, and splits long utterances at 9.6 seconds with 640 ms overlap. Both the native View and optional Compose adapter share the Kotlin DSP and spring solver from [AppleLikeWavesKotlin](https://github.com/skyrocketingHong/AppleLikeWavesKotlin/blob/8f720902b4e3a081d2c2c371e8e1dbb9059d2867/README.md).

## Key feedback, HyperOS, and diagnostics

### Key feedback and haptics

Open **Typing and gestures → Key feedback**. Fresh installations follow system vibration settings and use **Automatic**:

1. Requests the HyperOS system keyboard preset first.
2. If declined, falls back through Android system haptics, a supported predefined effect, and finally a short pulse.
3. Release and repeat feedback are off by default.

Custom strength and RichTap options:

- **HyperOS custom strength**: On supported devices, tap and long-press each default to 50% (set either to 0% to mute that event). If a custom request is rejected, the keyboard tries the same preset at system strength first.
- **Android custom mode**: Lets you adjust duration and, where supported, amplitude. Saved Android and HyperOS choices from earlier builds map to Android custom and HyperOS RichTap respectively.
- **RichTap (opt-in)**: Offers Light, Soft, Crisp, and Custom profiles. If the device cannot explicitly tag RichTap requests as touch feedback, the keyboard falls back to the HyperOS system preset and then the automatic fallback chain.
- **Fine-tune**: Displays API responses for preview taps and the last real key press, along with any fallback reason. Responses reflect API results; actual feel depends on the hardware motor.

### Developer diagnostics and remote desktop input

Open **Developer** under **Data and tools** in Settings. Logs appear first, followed by diagnostics, debugging tools, engine maintenance and cleanup. Toggle verbose logging here or in the live log viewer. Standard messages and errors remain when it is off. Turning it on adds debug events. During a deployment Rime applies the native level after maintenance finishes. Review system information in live and crash logs before sharing them.

- Open **Input model log** and enable **Record model events**. Return to the settings home screen, open **Input model**, choose **Prefer NPU** or refresh verification, then run the hardware test. Reopen **Developer → Input model log** to copy or export a TXT file for troubleshooting. The viewer lists the newest events first. Copies and exports use chronological order.
- Model logging defaults to off. It keeps up to 200 events in process memory, including loading, verification, fallback, error codes and benchmark timings. Prediction and ranking times during typing also require verbose logging. The export includes the keyboard version, Android API level and chip model. It excludes typed text, candidates and model paths. Disable recording to pause it, or confirm **Clear** to erase model events separately. In-memory entries disappear when the process exits.
- **Speech diagnostics**: Shows initialization status, execution receipts (HTP execution is recorded only after a successful `graphExecute` on the HTP provider), timing, real-time factor, worker memory, and spectrum metrics, plus a built-in public-domain JFK audio clip for repeatable offline comparisons.
- **HyperOS diagnostics**: Inspects keyboard backdrop materials, bottom controls, and gesture insets.

**Personal learning diagnostics**, **Local training diagnostics** and **Dictionary sync diagnostics** each have an independent switch, copy action, TXT export and clear confirmation. These three sources default to off. Each keeps at most 200 events in memory. They record status codes and timings without input or candidate text.

Live and crash logs also have independent switches, enabled by default. The live viewer includes only recognized keyboard events from this process. Crash reports retain exception types and stack frames without exception messages. Copy or export the current view from its page. Confirm **Clear** to reset the live view or remove the saved crash report. Android system logs and exported files are preserved.

After deployment, open **Input profiles → Rime resources**, tap the trash icon in its result bar and confirm to clear the deployment log and close the bar. Clearing is disabled during deployment or maintenance. Enabled schemas and dictionaries are preserved.

For remote desktop input, compatibility mode targets UU Remote (`com.netease.uuremote`) by default.

## Importing and exporting user data

Open **Backup and restore** from the settings home screen. **Export** offers 19 categories in eight groups. Native dictionaries are selected by default when available. Select key calibration separately. Opening this page from **Dictionaries**, **Input model**, voice models, Rime resources or themes preselects the relevant categories. Use **Restore** to choose what to recover.

The export page shows progress while scanning and a message if no items are available. If the scan fails, tap **Retry** or switch directly to **Restore** to open an existing backup.

### Export data

1. Review availability, counts and estimated sizes. Select individual categories or entire groups. Estimates use local statistics. Models, dictionary synchronization and encryption can change the final size. Refresh after changing resources.
2. Choose **Next**, check the filename and selection, and confirm a passphrase of 12–256 characters. It cannot be recovered. Store the file outside the app directory because it can contain clipboard history, personal vocabulary and phrases.
3. Choose **Export user data**. If Rime user dictionaries are selected, Rime syncs and takes a local snapshot before compression and encryption. Check the inventory, then choose **Save**. Canceling the system picker returns to the prepared file. Pending actions expire after 15 minutes. Discarding the file, timing out or ending the app process requires a new export.
4. The app reads the saved file back and compares SHA-256 digests. Retry verification or choose a different location if necessary. Wait for **Saved and verified** before sharing or moving the file. Use a readable and writable provider. Allow space for snapshots, compression, decryption, selected files and rollback. The inner archive uses single-volume ZIP32.

Choose Mandarin, Cantonese, Japanese or English under **Personal dictionary and input history**. Each language includes terms, readings, usage, associations, pins, ignored items and deletion markers. Mandarin history includes imported Rime entries. You can still restore a separate Rime import category from older backups. It merges into Mandarin input history.

**Native dictionaries and previous versions (all languages)** includes the current indexes and available rollback versions for every language. Restore validates the indexes and skips unsupported legacy dictionary formats. Backups exclude subscription URLs. To resume online updates on a new device, add the same URL and table name again.

When exporting personal models, choose whether to include previous versions. Frequency preferences are rebuilt locally. Key calibration requires the original installation. Leave it unchecked when switching devices, channels or reinstalling.

Open **Input profiles → Rime resources** for dictionaries and custom phrases. The Rime configuration shortcut preselects schema files and the removed schema list, including custom patches and phrases. Select Rime user dictionaries as well to include frequencies. A configuration-only export does not sync them.

Choose **Single theme (.zip)** on the export page to export a custom or dynamic theme. Theme ZIPs include associated backgrounds and are unencrypted. Use **Rime dictionary backup** on the same page to exchange dictionaries with a computer. Diagnostic logs remain separate in Developer settings.

### Restore data

1. On the target device, open **Restore** and choose a backup. First launch offers **Restore from a backup**. Standard, HyperOS and both Beta editions can exchange backups. Only restore trusted files because Rime schemas can include scripts.
2. Enter the passphrase for the encrypted `.fkb` file, review the inventory and confirm the selection. Only selected categories are extracted. During initial setup, include an enabled native dictionary or working Rime schemas. Merging Rime user dictionaries requires installed schemas or restoring them at the same time. Settings restore brings back profile order and preferences. Per-app choices stay on the original device. Import Beta-only debug models separately. Older backups can still restore separate learning, vocabulary and association categories without double counting. Legacy ZIPs overwrite matching files in the original categories while preserving the target Rime identity.
3. Rime merges user dictionaries and redeploys selected schemas. The personal dictionary and input history merge only in the selected languages. Saved phrases merge too. Selecting native dictionaries replaces the local tables for all languages. Selected settings and clipboard history also replace their local counterparts. Allow commits or rollback to finish.
4. Reopen the app to view the **Restore report**, including skipped items and any models needing attention. Enable and select the keyboard in Android when prompted.

Personal models include selection digests for validation. Restoring models alone does not add those examples to learning history. Retrain models that fail validation after a merge. Device keys, benchmarks, recordings and compiled caches stay on the original device.

Backups include installed CPU, voice detection and token files. New Lite downloads retain the verified official NPU archive for matching devices. Prepare the model on the target if the old installation has only cached binaries. Universal builds compile the bundled model locally.

### Automatic backups and sync

Open **Backup and restore** and select **Automatic backups and sync** on the **Export** tab. Configure, pause or run each schedule separately. Use a dedicated folder for each. Set a recovery passphrase of 12–256 characters and keep a separate copy. The app encrypts the credentials and passphrases needed for scheduled tasks on this device. Close the keyboard before starting a transfer.

**Scheduled learning backups** use a folder you grant read and write access to in the system picker. Choose daily, weekly or monthly (30-day) backups and keep 1–30 copies. Choose which languages to include in the history backup. Existing schedules retain their original Mandarin scope. You may also include Rime dictionaries, personal models and the installed base model. Background backups wait for charging, sufficient battery and available storage. Tap **Back up now** to check immediately. If the data is unchanged and the latest backup still passes verification, the app skips the write. It verifies new files by reading them back. Retention applies only to earlier files created by this installation whose digests still match. Open the encrypted `.fkb` file under **Restore**.

Rime user dictionaries can sync independently. Native history sync requires personalized learning. Turning it off pauses native sync while selected Rime sync continues. Give devices distinct labels and use the same dedicated folder and recovery passphrase. Choose a **Shared folder** accessible to all devices, or provide an existing **HTTPS WebDAV** folder URL, username and app password. A shared folder must support readback and renaming. The server must support HEAD requests and supply strong ETags and support conditional writes using `If-Match` and `If-None-Match`. The app does not create remote folders or follow redirects. You can choose **Require Wi-Fi**. Sync is scheduled at six-hour intervals. Tap **Sync now** to run it manually. If concurrent updates conflict, retry to merge the latest changes.

Sync merges personal terms, usage and associations in the selected languages. It deduplicates events by source and sequence number and honors deletions. You can include Rime dictionaries and compatible personal models. The base model, key calibration and device keys remain on each device. Keep the sync folder’s index, records and data files intact. Desktop Rime cannot decrypt them directly. For desktop transfers, use the compatible archive described below.

Spelling counters merge by origin and revision. Manual and scheduled backups and sync use authenticated blocks with a 128 MiB safety budget per learning payload. Archive and free-space limits also apply. An oversized transfer fails without truncating the dictionary. Update both keyboards before sharing, as older clients may reject new fields or large dictionaries.

Turning off a source under **Paired devices** skips its snapshots and relayed selection events on this device. It cannot retract already merged words, deletion markers or aggregated Rime counts. **Disconnect this device** stops the selected schedule and removes its locally saved credentials. Files in the original folder remain. To revoke another device’s access, change permissions at the storage provider and move trusted devices to a new folder and passphrase.

## Cross-device Rime dictionary backup and merge

You can merge user dictionaries in both directions between FuyaoKeyboard and desktop Rime using `.fuyaokeyboardbackup` archives:

1. **Name this device**: Open **Rime dictionary backup** from the **Export** tab in **Backup and restore** and enter a unique device name (for example, `MyPhone`). Saving updates `installation_id` in your local `installation.yaml`.
2. **Pack your desktop sync folder**: Run Rime's user data sync on your computer, zip one or more device folders from its sync directory so each device folder sits directly at the archive root (for example, `Laptop/fuyao_rime.userdb.txt`), and rename the extension from `.zip` to `.fuyaokeyboardbackup`.
3. **Merge on your phone**: Open the `.fuyaokeyboardbackup` file from a file manager, or tap **Open a backup** in **Rime dictionary backup**. Verify the filename and device name, then tap **Merge and share**. The app validates the archive and merges each device's `*.userdb.txt` snapshots into local dictionaries while preserving your local schemas, settings, and device ID.
4. **Sync back to desktop**: After merging, the app packages this phone's latest sync snapshot and opens the Android share sheet. Transfer it back to your computer, extract it into your Rime sync directory alongside the existing device folders, and run desktop sync once more.

To export your phone's dictionaries without importing first, tap **Back up and share**. Affected local dictionaries are backed up before every merge and restored automatically if an error or unexpected exit occurs.

### Legacy learning attachments and encrypted archives

New `.fuyaokeyboardbackup` files contain only Rime data. Desktop-compatible ZIPs expose the dictionary contents and filenames. For transfers between phones, enable **Encrypt the entire backup** on both devices with the same 12–256 character passphrase. This operation does not save the passphrase. Desktop Rime and older clients cannot open fully encrypted archives.

When merging an older archive, the app skips its learning attachment by default. To include it, enable **Restore legacy learning attachment** and supply the original passphrase. The return archive still contains only Rime data. Use an encrypted `.fkb` to transfer native history and models together. If the merge succeeded but export failed, retry the export alone. If sharing failed, choose **Share again**.
