#!/usr/bin/env python3
"""Issue one numeric Apple counter per signed batch, shared by apps and extension."""
import argparse
import fcntl
import os
import re
import tempfile
from pathlib import Path

APPLE = Path(__file__).resolve().parent.parent
ANDROID = APPLE.parent / "android"
VERSION = ANDROID / "build-logic/convention/src/main/kotlin/Versions.kt"
COUNTER = APPLE / ".build-counter"
SEMVER = r"(?:0|[1-9]\d*)(?:\.(?:0|[1-9]\d*)){2}"


def version():
    versions = re.findall(r'const val baseVersionName = "([^"]+)"', VERSION.read_text())
    baseline = {}
    for line in (ANDROID / "build-baseline.properties").read_text().splitlines():
        if not line.strip() or line.startswith("#"):
            continue
        name, value = line.split("=", 1)
        if name in baseline:
            raise ValueError("Duplicate baseline field")
        baseline[name] = value
    current, = versions
    previous = baseline["LAST_VERSION"]
    if not all(re.fullmatch(SEMVER, v, re.ASCII) for v in (current, previous)):
        raise ValueError("Invalid product version")
    if int(baseline["LAST_COUNTER"]) <= 0 or int(baseline["LAST_CODE"]) <= 0:
        raise ValueError("Invalid Android receipt")
    return current, previous, baseline["LAST_BUILD"]


def train(current, previous, anchor, k, phase):
    old, new = [tuple(map(int, v.split("."))) for v in (previous, current)]
    if new < old or k < 1 or phase not in ("beta", "release"):
        raise ValueError("Invalid channel, batch or rollback")
    match = re.fullmatch(r"([1-9][0-9]*)([A-Z]+)([1-9][0-9]*)", anchor)
    if not match:
        raise ValueError("Invalid release train")
    generation, letters, serial = match.groups()
    r = int(serial)
    if phase == "beta":
        return f"{generation}{letters}9{r + k - 1}"
    if new[0] != old[0]:
        if new[1:] != (0, 0):
            raise ValueError("Annual upgrade must reset minor and patch")
        return f"{int(generation) + 1}A{k}"
    i, target = new[1] + 1, ""
    while i:
        i, digit = divmod(i - 1, 26)
        target = chr(65 + digit) + target
    if (len(target), target) < (len(letters), letters):
        raise ValueError("Train rollback")
    number = k if old[1] != new[1] else max(r + 1, r + k - 1)
    return f"{generation}{target}{number}"


def atomic(path, text):
    path.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.NamedTemporaryFile(mode="w", dir=path.parent, delete=False) as f:
        f.write(text)
        f.flush()
        os.fsync(f.fileno())
    os.replace(f.name, path)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--phase", choices=["beta", "release"], default="beta")
    action = parser.add_mutually_exclusive_group()
    action.add_argument("--reserve", action="store_true")
    action.add_argument("--reuse", action="store_true")
    parser.add_argument("--config", type=Path)
    parser.add_argument("--tag")
    args = parser.parse_args()
    current, previous, anchor = version()
    if args.tag and args.tag != "v" + current:
        parser.error("Tag differs from Versions.kt")
    with (APPLE / ".build-counter.lock").open("a") as lock:
        fcntl.flock(lock.fileno(), fcntl.LOCK_EX)
        number, receipt, batch = 0, "", 0
        if COUNTER.exists():
            value, receipt, count = COUNTER.read_text().split()
            number, batch = int(value), int(count)
            if number < 1 or batch < 1:
                raise ValueError("Invalid Apple counter")
        if args.reuse:
            if number <= 0 or receipt != anchor:
                parser.error("No matching batch reservation")
        else:
            number += 1
            batch = batch + 1 if receipt == anchor else 1
        display = train(current, previous, anchor, batch, args.phase)
        result = (f"MARKETING_VERSION = {current}\nCURRENT_PROJECT_VERSION = {number}\n"
                  f"FUYAO_BUILD_TRAIN = {display}\n")
        if args.reserve:
            atomic(COUNTER, f"{number} {anchor} {batch}\n")
        if args.config:
            atomic(args.config, result)
        print(result, end="")


if __name__ == "__main__":
    main()
