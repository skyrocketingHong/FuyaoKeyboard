#!/usr/bin/env python3
"""Build offline search labels from https://unicode.org/Public/cldr/48/core.zip."""
import hashlib
import sys
import xml.etree.ElementTree as ET
from pathlib import Path
from zipfile import ZipFile

RAW = Path(__file__).resolve().parents[1] / "app/src/main/res/raw"
LANGUAGES = {"zh-Hans": ["zh"], "zh-Hant": ["zh_Hant"], "yue": ["yue", "yue_Hans"],
             "ja": ["ja"], "en": ["en"], "de": ["de"], "es": ["es"], "ko": ["ko"], "ru": ["ru"]}
archive = Path(sys.argv[1])
if hashlib.sha256(archive.read_bytes()).hexdigest() != "06c7c698d6fd8d67cefac15a0206b0109b00e0ef1636f86f84449fa959561f74":
    sys.exit("Expected the Unicode CLDR 48 core archive")
symbols = {key.replace("\ufe0f", "") for line in (RAW / "emoji_keywords.tsv").read_text().splitlines()
           for key in line.split("\t")[0].split()}
entries = {key: {lang: set() for lang in LANGUAGES} for key in symbols}
with ZipFile(archive) as data:
    for lang, locales in LANGUAGES.items():
        for locale in locales:
            for folder in ("annotations", "annotationsDerived"):
                name = f"common/{folder}/{locale}.xml"
                if name not in data.namelist():
                    continue
                for node in ET.fromstring(data.read(name)).iter("annotation"):
                    key = node.get("cp", "").replace("\ufe0f", "")
                    if key not in entries:
                        continue
                    words = (node.text or "").split("|")
                    entries[key][lang].update(w.strip() for w in words if w.strip() not in ("", "↑↑↑", "∅∅∅"))
with (RAW / "emoji_locales.tsv").open("w", encoding="utf-8") as out:
    print("emoji", *LANGUAGES, sep="\t", file=out)
    for key, labels in sorted(entries.items()):
        if any(labels.values()):
            fields = [key] + [" ".join(sorted(words)) for words in labels.values()]
            print("\t".join(fields).rstrip("\t"), file=out)
