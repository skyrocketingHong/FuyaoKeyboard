[简体中文](REPLAY_ZH.md)

# Native and Rime Pinyin replay

[The host comparison](native_replay.py) uses 24 synthetic inputs. Each of four groups has six cases covering common words, full sentences, abbreviations and typos. The native worker builds a private index from a full FuyaoRime ZIP, validates it and runs the Android Kotlin decoder on the JVM. The optional arms run the FuyaoRime schema with Wanxiang disabled or enabled, and rerank native candidates with a local CPU model. The native arm imports the default Mandarin tables. Rime uses its deployed dictionaries, including extensions.

## Run

Start in the Keyboard repository’s `android/` directory with Python 3.11 or later and the [Android build environment](../../docs/BUILD.md). Gradle must have the required dependencies cached for offline compilation. Set `PACKAGE` to the absolute path of a trusted full ZIP and `SHA256` to its expected SHA-256. The host helper expects a sibling [FuyaoKeyboardLM](https://github.com/skyrocketingHong/FuyaoKeyboardLM) checkout.

Run the native arm alone and check the scoring rules.

```sh
python3 -m unittest discover -s tools -p test_native_replay.py
python3 tools/native_replay.py --compile --package "$PACKAGE" --sha256 "$SHA256" \
  --output app/build/replay/native.json
```

For both Rime arms, use macOS with Squirrel, a C compiler and the FuyaoKeyboardLM Python environment. The following commands prepare clean replay caches for the same ZIP and print the two paths in order. These workers run the package’s Lua code. Use only trusted inputs and clean replay caches.

```sh
(
  cd ../../FuyaoKeyboardLM
  python3 - "$PACKAGE" "$SHA256" <<'PY'
import sys
from fuyao_keyboard_lm.replay.engine import prepare
for grammar in (False, True):
    print(prepare("fuyao_rime", sys.argv[1:], grammar=grammar))
PY
)
```

Set `OFF` and `ON` to the printed directories under `FuyaoKeyboardLM/data/.rime-v2/`. Set `MODEL` to an Android model ZIP under `FuyaoKeyboardLM/artifacts/`. Omit individual optional switches to skip those arms.

```sh
python3 tools/native_replay.py --compile --package "$PACKAGE" --sha256 "$SHA256" \
  --rime-off "$OFF" --rime-on "$ON" --model "$MODEL" \
  --output app/build/replay/comparison.json
```

Success prints counts and writes a new JSON file. Missing optional resources produce `not_run`. An unexpected package digest, mismatched deployment, failed worker or existing report stops the run. Recompile after source changes. Temporary copies and indexes are removed automatically. Keep the reports and cached deployments only as long as needed.

## Read the report

- `input` contains the typed keys. `preedit` records the composition after the final key. The native worker runs the keyboard’s composition logic for each key, and the model uses the same syllable boundaries.
- `top1`, `top3` and `top16` count complete target hits. Rank zero means a miss. Native candidates must consume the entire input. The [selection check](check_rime_selection.c) confirms Rime delivers the target with no pending input in a fresh session. A visible prefix alone receives no credit.
- On a miss, the replay keeps the common prefix, replaces the remaining keys with full Pinyin, then retries fixed word segments if needed. `backspaces` counts erased keys. `extra_picks_on_resolved` counts each intermediate selection and any non-first final choice. `unresolved` counts failures after retries. These are simulated actions based on measured menus.
- Median and p95 cover one complete input typed one key at a time after a warm-up, including host JSON communication. The optional [model replay](HostReplay.kt) adds the final ranking time to native lookup time when the first candidate covers the input and needs no correction. It uses an empty context, the same ZIP’s base tables and no personal history. The model and decoder run in separate processes.
- RSS is the largest sampled resident size. Native and Rime samples cover their individual decoding workers. Model samples cover only the ranking JVM and CPU inference worker together. Index construction, model startup and selection verification are outside query timings. These host measurements do not estimate Android device latency or general typing accuracy.
