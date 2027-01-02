#!/usr/bin/env python3
"""Compare synthetic Pinyin inputs on the real native decoder, librime and an optional CPU model.

Run tools/host_replay.py --compile first. Supply a trusted full FuyaoRime ZIP and its published
SHA-256. --rime-off and --rime-on accept matching clean deployments made by FuyaoKeyboardLM
under data/.rime-v2. They run the cached librime worker and Lua inside a disposable copy.
No personal vocabulary, application process or live Rime directory is used.
"""
import argparse
from dataclasses import dataclass
from hashlib import file_digest, sha256
import json
import os
from pathlib import Path
import statistics
import subprocess
import sys
from tempfile import TemporaryDirectory
from time import perf_counter_ns
from zipfile import ZipFile

import host_replay as host


@dataclass(frozen=True)
class Case:
    kind: str
    raw: str
    segments: tuple

    @property
    def full(self):
        return "".join(code for code, _ in self.segments)

    @property
    def target(self):
        return "".join(text for _, text in self.segments)


def case(kind, raw, *pairs):
    return Case(kind, raw, tuple(tuple(pair.split()) for pair in pairs))


# Authored here. Segment boundaries only drive a fixed retry policy after a miss.
PANEL = (
    case("word", "shide", "shi 是", "de 的"),
    case("word", "zaijian", "zai 再", "jian 见"),
    case("word", "yinhang", "yin 银", "hang 行"),
    case("word", "chongqing", "chong 重", "qing 庆"),
    case("word", "shurufa", "shuru 输入", "fa 法"),
    case("word", "zaijiangongcheng", "zaijian 在建", "gongcheng 工程"),
    case("sentence", "woquxianlvyou", "woqu 我去", "xian 西安", "lvyou 旅游"),
    case("sentence", "woxianqu", "wo 我", "xian 先", "qu 去"),
    case("sentence", "mingtianzaijian", "mingtian 明天", "zaijian 再见"),
    case("sentence", "mingtianzaikaihui", "mingtian 明天", "zai 再", "kaihui 开会"),
    case("sentence", "jintiantianqihenhao", "jintian 今天", "tianqi 天气", "henhao 很好"),
    case("sentence", "womenshenmeshihouchifan", "women 我们", "shenme 什么", "shihou 时候", "chifan 吃饭"),
    case("abbreviation", "zhongg", "zhong 中", "guo 国"),
    case("abbreviation", "bj", "bei 北", "jing 京"),
    case("abbreviation", "rgzn", "rengong 人工", "zhineng 智能"),
    case("abbreviation", "shuruf", "shuru 输入", "fa 法"),
    case("abbreviation", "jtian", "jin 今", "tian 天"),
    case("abbreviation", "wmyqcf", "women 我们", "yiqi 一起", "chifan 吃饭"),
    case("typo", "nihoa", "ni 你", "hao 好"),
    case("typo", "zhoongguo", "zhong 中", "guo 国"),
    case("typo", "beijng", "bei 北", "jing 京"),
    case("typo", "xiexir", "xie 谢", "xie 谢"),
    case("typo", "shurufaa", "shuru 输入", "fa 法"),
    case("typo", "mingtianjianm", "mingtian 明天", "jian 见"),
)
KEYS = list(dict.fromkeys([c.raw for c in PANEL] + [c.full for c in PANEL]
                          + [code for c in PANEL for code, _ in c.segments]))


def sha(path):
    with path.open("rb") as stream:
        return file_digest(stream, "sha256").hexdigest()


def rank(frame, target):
    if not frame["consumed"]:
        return 0
    for i, text in enumerate(frame["candidates"][:16]):
        if text == target and ("spans" not in frame or frame["spans"][i] == len(frame["input"])):
            return i + 1
    return 0


def evaluate(c, frames):
    first = frames[c.raw]
    position = rank(first, c.target)
    backspaces = 0
    choices = [position]
    if not position and c.raw != c.full:
        shared = next((i for i, (a, b) in enumerate(zip(c.raw, c.full)) if a != b), min(len(c.raw), len(c.full)))
        backspaces += len(c.raw) - shared
        choices = [rank(frames[c.full], c.target)]
    if not choices[0]:
        backspaces += len(c.full)
        choices = [rank(frames[code], text) for code, text in c.segments]
    return dict(kind=c.kind, input=c.raw, target=c.target, rank=position,
                preedit=first.get("preedit"), candidates=first["candidates"][:3], ms=first["ms"],
                backspaces=backspaces, segment_ranks=choices, resolved=all(choices),
                extra_picks=len(choices) - 1 + int(choices[-1] > 1) if all(choices) else None)


def metrics(rows):
    times = sorted(row["ms"] for row in rows)
    return dict(count=len(rows), top1=sum(row["rank"] == 1 for row in rows),
                top3=sum(0 < row["rank"] <= 3 for row in rows),
                top16=sum(bool(row["rank"]) for row in rows),
                unresolved=sum(not row["resolved"] for row in rows),
                extra_picks_on_resolved=sum(row["extra_picks"] or 0 for row in rows),
                backspaces=sum(row["backspaces"] for row in rows),
                median_ms=statistics.median(times), p95_ms=times[(95 * len(times) - 1) // 100])


def summarize(frames, peak, **metadata):
    rows = [evaluate(c, frames) for c in PANEL]
    return dict(status="measured", **metadata, peak_rss_sample_mib=peak, all=metrics(rows),
                by_kind={k: metrics([row for row in rows if row["kind"] == k])
                         for k in sorted({c.kind for c in PANEL})}, cases=rows)


def measure(query, pid):
    frames = {}
    peak = 0
    query("pinyin")  # Warm both decoders with the same unrelated input.
    for raw in KEYS:
        start = perf_counter_ns()
        frame = query(raw)
        frame["ms"] = (perf_counter_ns() - start) / 1e6
        if frame["consumed"] and frame["input"] != raw:
            raise RuntimeError("Engine changed replay input")
        frames[raw] = frame
        rss = subprocess.check_output(["ps", "-o", "rss=", "-p", str(pid)], text=True)
        peak = max(peak, int(rss))
    return frames, peak / 1024


def native(package, work):
    index = work / "dictionary.idx"
    cmd = ["java", "-Xmx256m", "-cp", (host.WORK / "classpath").read_text(),
           "ing.fuyaoskyrocket.keyboard.nativeime.NativeReplayKt"]
    start = perf_counter_ns()
    subprocess.run([*cmd, "build", index, package], check=True)
    built = (perf_counter_ns() - start) / 1e6
    with subprocess.Popen([*cmd, "run", index], stdin=subprocess.PIPE,
                          stdout=subprocess.PIPE, text=True, encoding="utf-8") as worker:
        try:
            if not json.loads(worker.stdout.readline())["ready"]:
                raise RuntimeError("Native decoder not ready")

            def query(keys):
                worker.stdin.write(keys + "\n")
                worker.stdin.flush()
                return json.loads(worker.stdout.readline())

            frames, peak = measure(query, worker.pid)
        finally:
            worker.stdin.close()
            if worker.wait(timeout=15):
                raise RuntimeError("Native decoder exited unexpectedly")
    return frames, summarize(frames, peak, build_and_validate_ms=built, index_bytes=index.stat().st_size,
                             index_sha256=sha(index))


def verify_deliveries(engine, target, frames, work):
    """Exclude prefix-only suggestions. Send candidate positions, never target strings, to librime."""
    probes = {(c.raw, c.target) for c in PANEL} | {(c.full, c.target) for c in PANEL}
    probes.update(pair for c in PANEL for pair in c.segments)
    picks = [(raw, i) for raw, frame in frames.items() if frame["consumed"]
             for i, word in enumerate(frame["candidates"]) if (raw, word) in probes]
    checker = work / "check-selection"
    if not checker.is_file():
        plugins = engine.FRAMEWORKS / "rime-plugins"
        subprocess.run(["cc", "-Wall", "-Wextra", "-I", (host.LM / engine.INCLUDE).resolve(),
                        Path(__file__).with_name("check_rime_selection.c"), engine.FRAMEWORKS / "librime.1.dylib",
                        *(plugins / f"librime-{name}.dylib" for name in ("lua", "octagram", "predict")),
                        f"-Wl,-rpath,{engine.FRAMEWORKS}", f"-Wl,-rpath,{plugins}", "-o", checker], check=True)
    # Even with _no_learning, a previous commitment can affect the next menu. Verify
    # each selection in a new session and copy, outside the measured lookup interval.
    for raw, i in picks:
        with TemporaryDirectory(dir=work) as tmp:
            user = Path(tmp) / "user"
            subprocess.run(["cp", "-cR", target / "source", user], check=True)
            check = subprocess.run([checker, target / "shared", user], cwd=tmp, check=True, timeout=30,
                                   input=f"{raw} {i}\n", capture_output=True, text=True, encoding="utf-8",
                                   env={"HOME": str(user), "LANG": "en_US.UTF-8"})
        text, = check.stdout.splitlines()
        frame = frames[raw]
        spans = frame.setdefault("spans", [0] * len(frame["candidates"]))
        if text == frame["candidates"][i]:
            spans[i] = len(raw)
        elif text:
            raise RuntimeError(f"Rime selection differed on {raw}[{i}]: {text!r} vs {frame['candidates'][i]!r}")


def rime(deployment, package_hash, grammar, work):
    target = deployment.resolve(strict=True)
    if target.parent != (host.LM / "data/.rime-v2").resolve() or not target.name.startswith("fuyao_rime-"):
        raise ValueError("Expected a FuyaoKeyboardLM replay cache")
    manifest = json.loads((target / "manifest.json").read_text())
    source = target / "source"
    if (any((target / name).is_symlink() for name in ("source", "engine", "shared")) or
            any(p.is_symlink() or p.name.lower().endswith((".userdb", ".userdb.txt")) or
                p.name.lower() in ("installation.yaml", "userdb", "sync") for p in source.rglob("*"))):
        raise ValueError("Expected a clean, isolated replay deployment")
    schema = (source / "build/fuyao_rime.schema.yaml").read_text()
    enabled = 'language: "wanxiang-lts-zh-hans"' in schema
    if (manifest["schema"] != "fuyao_rime" or manifest["package"][-1] != package_hash
            or enabled != grammar or bool(manifest["grammar_sha256"]) != grammar):
        raise ValueError("Mismatched replay package or grammar")
    if grammar and sha(source / "wanxiang-lts-zh-hans.gram") != manifest["grammar_sha256"]:
        raise ValueError("Mismatched grammar digest")
    sys.path.insert(0, str(host.LM))
    from fuyao_keyboard_lm.replay import engine
    engine.CACHE = work
    with engine.session("fuyao_rime", target, keyboard=True) as (query, receipt):
        pid = subprocess.check_output(["pgrep", "-P", str(os.getpid()), "-x", "engine"], text=True)
        frames, peak = measure(query, int(pid.strip()))
    verify_deliveries(engine, target, frames, work)
    return summarize(frames, peak, librime=receipt["version"], engine=receipt["engine"],
                     grammar_sha256=receipt["grammar_sha256"])


def model(source, archive, package, work):
    model_file = host.fit_path(archive, "artifacts", ".zip")
    with ZipFile(model_file) as pack:
        if pack.getinfo("manifest.json").file_size > 65536:
            raise ValueError("Unexpected model manifest")
        model_version = json.loads(pack.read("manifest.json")).get("modelVersion")
    # The Android model reads exactly these same source tables for its supplementary paths.
    with ZipFile(package) as bundle:
        for name in ("cn_dicts/8105", "cn_dicts/base", "en_dicts/en", "en_dicts/en_ext"):
            info = bundle.getinfo(name + ".dict.yaml")
            if not 0 < info.file_size <= 24_000_000:
                raise ValueError("Invalid model dictionary size")
            bundle.extract(info, work)
    cases = work / "native.jsonl"
    with cases.open("x", encoding="utf-8") as out:
        for raw, frame in source.items():
            # The keyboard only requests model ranking for an eligible whole first candidate.
            preedit = frame["preedit"] if frame["whole"] else ""
            row = dict(context="", input=raw, pinyin=raw, target="", preedit=preedit, cursor_bytes=len(preedit.encode("utf-8")),
                       candidates=frame["candidates"], comments=frame["comments"])
            out.write(json.dumps(row, ensure_ascii=False) + "\n")
    result, cold, _, peak = host.run_model(model_file, work, cases, "native", None, None)
    frames = {}
    for (key, original), row in zip(source.items(), result["native"], strict=True):
        spans = [original["spans"][i] if i >= 0 else len(key) for i in json.loads(row["indices"])]
        frames[key] = dict(original, candidates=json.loads(row["candidates"]), spans=spans,
                           ms=original["ms"] + int(row["ns"]) / 1e6)
    return summarize(frames, peak, model_sha256=sha(model_file), model_version=model_version, load_ms=cold,
                     eligible=sum(source[c.raw]["whole"] for c in PANEL))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--package", required=True, type=Path)
    parser.add_argument("--sha256", required=True)
    parser.add_argument("--rime-off", type=Path)
    parser.add_argument("--rime-on", type=Path)
    parser.add_argument("--model", type=Path)
    parser.add_argument("--output", required=True, type=Path)
    parser.add_argument("--compile", action="store_true")
    args = parser.parse_args()
    if args.output.exists() or args.output.is_symlink():
        parser.error("Use a fresh report path")
    package = args.package.resolve(strict=True)
    if sha(package) != args.sha256.lower():
        parser.error("Unexpected FuyaoRime package digest")
    if args.compile:
        host.compile_runner()
    report = dict(
        package_sha256=args.sha256.lower(),
        panel_sha256=sha256(json.dumps([vars(c) for c in PANEL], sort_keys=True).encode()).hexdigest(),
        runtime="Host JVM, optional CPU ONNX subprocess, disposable librime sessions. No device or personalization.",
        scope="Same package. Native uses the default Mandarin tables. Rime uses its deployed scheme, including extras.",
        timing="Warm whole input, one key at a time, including host JSON IPC. Model adds final rankWith time. "
               "RSS samples include the worker heap, model RSS covers the separate ranker JVM plus ONNX worker only.",
        policy="Exact target in the first 16. Native requires a full span. Rime must commit the target in a second isolated session. "
               "On miss keep the shared prefix and retype full Pinyin, then erase and enter fixed segments. "
               "One extra pick per intermediate segment and one for a non-first final choice. "
               "Retry actions are simulated from measured menus, not observed user actions.",
        engines={}
    )
    host.WORK.mkdir(parents=True, exist_ok=True)
    with TemporaryDirectory(dir=host.WORK) as tmp:
        work = Path(tmp)
        frames, report["engines"]["native"] = native(package, work)
        for key, path, run in (
            ("rime", args.rime_off, lambda: rime(args.rime_off, report["package_sha256"], False, work)),
            ("rime_wanxiang", args.rime_on, lambda: rime(args.rime_on, report["package_sha256"], True, work)),
            ("native_model", args.model, lambda: model(frames, args.model, package, work))
        ):
            if not path or not path.exists():
                value = {"status": "not_run", "reason": "resource not supplied or missing"}
            else:
                value = run()
            report["engines"][key] = value
    args.output.parent.mkdir(parents=True, exist_ok=True)
    with args.output.open("x", encoding="utf-8") as out:
        json.dump(report, out, indent=2, ensure_ascii=False, allow_nan=False)
        out.write("\n")
    for key, result in report["engines"].items():
        print(key, result.get("all", result))


if __name__ == "__main__":
    main()
