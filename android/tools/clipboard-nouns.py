#!/usr/bin/env python3
# SPDX-License-Identifier: LGPL-2.1-or-later
"""Build the local noun index from https://raw.githubusercontent.com/fxsjy/jieba/v0.42.1/jieba/dict.txt"""
import hashlib
import struct
import sys
from collections import defaultdict
from pathlib import Path

source = Path(sys.argv[1]).read_bytes()
if hashlib.sha256(source).hexdigest() != "7197c3211ddd98962b036cdf40324d1ea2bfaa12bd028e68faa70111a88e12a8":
    sys.exit("Expected jieba 0.42.1 dict.txt")
groups = defaultdict(set)
for line in source.decode().splitlines():
    word, frequency, tag = line.split()
    if tag.startswith("n") and len(word) >= 2 and all("\u3400" <= c <= "\u9fff" for c in word):
        groups[len(word)].add(word)

# Fixed-width blocks allow binary search without retaining hundreds of thousands of strings.
raw = Path(__file__).resolve().parents[1] / "app/src/main/res/raw"
with (raw / "clipboard_nouns.bin").open("wb") as output:
    for width, words in sorted(groups.items(), reverse=True):
        output.write(struct.pack(">II", width, len(words)))
        output.write("".join(sorted(words)).encode("utf-16be"))
print(sum(map(len, groups.values())), "nouns")
