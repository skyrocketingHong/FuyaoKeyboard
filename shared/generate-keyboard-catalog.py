#!/usr/bin/env python3
# SPDX-License-Identifier: LGPL-2.1-or-later
# Source tables © 2021–2026 Fcitx5 for Android and FuyaoKeyboard contributors.
"""Project the existing Kotlin literals into a deterministic Apple resource."""
import argparse
import itertools
import json
import re
from pathlib import Path
from xml.etree import ElementTree

HERE = Path(__file__).resolve().parent
MAIN = HERE.parent / "android/app/src/main"
INPUT = MAIN / "java/ing/fuyaoskyrocket/keyboard/input"
STRING = r'"(?:\\.|[^"\\])*"'
TOKEN = rf"(?:{STRING}|MiddleDot)"
ARRAY = rf"((?:{TOKEN}|[\s,])*)"


def value(token):
    return "·" if token == "MiddleDot" else json.loads(token.replace(r"\$", "$"))


def literals(text):
    return list(map(value, re.findall(TOKEN, text)))


def ranges(text):
    for start, end in re.findall(r"0x([0-9A-F]+)\.\.0x([0-9A-F]+)", text):
        yield from map(chr, range(int(start, 16), int(end, 16) + 1))


def strings(locale):
    return {item.get("name"): item.text for file in (MAIN / f"res/values{locale}").glob("strings_picker*.xml")
            for item in ElementTree.parse(file).findall("string")}


def catalog():
    picker = (INPUT / "picker/PickerData.kt").read_text()
    extra = (INPUT / "picker/SymbolCatalog.kt").read_text()
    presets = (INPUT / "popup/PopupPreset.kt").read_text()
    layout = (INPUT / "keyboard/KeyboardLayouts.kt").read_text()
    flick = (INPUT / "keyboard/FuyaoKeySwipe.kt").read_text()
    names = {k: strings(v) for k, v in [("en", ""), ("zh", "-zh-rCN")]}
    markers = dict(re.findall(r'R.string.(picker_\w+) -> "(.)"', extra))

    def group(key, items):
        return dict(name={k: table[key] for k, table in names.items()},
                    mark=markers.get(key, items[0]), items=items)

    def parse(text):
        groups = []
        pattern = rf"Category\(R.string.(picker_\w+)[^)]*\) to arrayOf\({ARRAY}\)(?:\.withCodePoints\(([^)]*)\))?"
        for key, items, points in re.findall(pattern, text):
            entries = literals(items)
            if points:
                entries = list(dict.fromkeys(entries + list(ranges(points))))
            groups.append(group(key, entries))
        return groups

    common, others = picker.split("val Emoji:")
    emoji, faces = others.split("val Emoticon:")
    symbols = parse(common)
    for section in extra.split("group(R.string.")[1:]:
        key, data = section.split(",", 1)
        head, _, sequence = data.partition("sequences = ")
        items = list("".join(literals(head)))
        for bases, suffixes in re.findall(rf"kanaPairs\(({STRING}), ({STRING})\)", sequence):
            items.extend(map("".join, itertools.product(value(bases), value(suffixes))))
        for word_list in re.findall(rf"({STRING})\.split\(", sequence):
            items.extend(value(word_list).split())
        if sequence.startswith("listOf("):
            items.extend(literals(sequence))
        symbols.append(group(key, list(dict.fromkeys(items + list(ranges(head))))))
    pairs = re.findall(rf"({TOKEN}) to arrayOf\({ARRAY}\)", presets)
    popups = {value(k): literals(v) for k, v in pairs}
    if len(pairs) != presets.count(" to arrayOf("):
        raise ValueError("Unrecognized long-press mapping")
    punctuation = (INPUT / "picker/PickerPolicy.kt").read_text().split("private val punctuationGroups =")[1]
    variants = [literals(items) for items in re.findall(rf"listOf\({ARRAY}\)", punctuation)]
    up = dict(re.findall(r'AlphabetKey\("(.)", "(.)"\)', layout))

    def mapping(section):
        entries = flick.split(f"val {section} = mapOf(")[1].split("\n        )")[0]
        return {value(k): value(v) for k, v in re.findall(rf"({TOKEN}) to ({TOKEN})", entries)}

    result = dict(symbols=symbols, emoji=parse(emoji), emoticons=parse(faces), popups=popups,
                  variants=variants, up=up, down=mapping("lowerSymbols"), english=mapping("english"))
    if (len(symbols), len(result["emoji"]), len(result["emoticons"]), len(variants),
        sum(len(g["items"]) for g in result["emoji"]), len(up), len(result["down"])) != (38, 9, 6, 9, 1923, 26, 24):
        raise ValueError("Review updated Android keyboard tables")
    return result


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--check", action="store_true")
    target = HERE / "KeyboardCatalog.json"
    data = json.dumps(catalog(), ensure_ascii=False, separators=(",", ":")) + "\n"
    if parser.parse_args().check:
        if data != target.read_text():
            raise SystemExit(f"Stale {target.name}. Run {Path(__file__).name}.")
    else:
        target.write_text(data)
