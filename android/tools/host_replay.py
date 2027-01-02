"""Compile and run the real Android candidate functions against synthetic librime JSONL."""
import argparse
from collections import defaultdict
from contextlib import contextmanager
import hashlib
import json
import os
import signal
from pathlib import Path
import statistics
import subprocess
import sys
import threading

ROOT = Path(__file__).resolve().parents[1]
WORK = ROOT / "app/build/replay"
LM = ROOT.parents[1] / "FuyaoKeyboardLM"
BASE = "b95fa64ae3b9e0eab0522c654362d6e765403905"


def compile_runner():
    src = WORK / "src"
    src.mkdir(exist_ok=True, parents=True)
    def original(name):
        path = f"app/src/main/java/ing/fuyaoskyrocket/keyboard/lm/{name}.kt"
        return subprocess.check_output(["git", "show", f"{BASE}:{path}"], cwd=ROOT, text=True)

    # Replay the exact old dictionary/ordering logic without Android IPC or editor access.
    code = original("PinyinLexicon").replace("PinyinLexicon", "LegacyLexicon")
    (src / "LegacyLexicon.kt").write_text(code)
    original_rank = original("LocalCandidates")
    rank = original_rank.split("            val native = ", 1)[1].split("\n        }\n    }", 1)[0]
    rank = rank.replace("PinyinLexicon", "LegacyLexicon").replace("prefs.lmLearning.getValue()", "false")
    (src / "LegacyRank.kt").write_text("""package ing.fuyaoskyrocket.keyboard.lm
import ing.fuyaoskyrocket.keyboard.core.CandidateWord
import kotlinx.coroutines.*
internal fun legacyRank(model: CharacterModel, context: String, raw: String, base: Array<CandidateWord>,
                        dict: LegacyLexicon?): LocalOrder? {
    val editor = ModelEditor()
    val long = true
    val correct = true
    val job = Job()
    return run use@{
            val native = """ + rank + "\n    }\n}\n")
    for name in ("HostReplay.kt", "NativeReplay.kt"):
        (src / name).write_bytes((ROOT / "tools" / name).read_bytes())
    subprocess.run([ROOT / "gradlew", "--offline", "-I", "tools/replay.gradle",
                    ":app:testFuyaoLiteReleaseUnitTest", "--tests", "*CandidateRankingTest"], cwd=ROOT, check=True)
    if not (WORK / "classpath").exists():
        raise RuntimeError("Gradle did not provide the host runtime classpath")


def fit_path(value, folder, suffix):
    path = value.resolve(strict=True)
    if not path.is_relative_to((LM / folder).resolve()) or not path.name.endswith(suffix):
        raise ValueError(f"Expected {suffix} inside {folder}/")
    return path


@contextmanager
def replay_process(args):
    # Stop the isolated JVM and its ORT child together on cancellation or malformed output.
    with subprocess.Popen(args, cwd=LM, text=True, stdout=subprocess.PIPE, start_new_session=True) as job:
        try:
            yield job
        finally:
            if job.poll() is None:
                try:
                    os.killpg(job.pid, signal.SIGTERM)
                    job.wait(timeout=5)
                except subprocess.TimeoutExpired:
                    os.killpg(job.pid, signal.SIGKILL)
                    job.wait()
                except ProcessLookupError:
                    job.wait()


def run_model(archive, dictionary, cases, group, history, chat, progress=None):
    args = ["java", "-Xmx1g", "-cp", (WORK / "classpath").read_text(),
            "ing.fuyaoskyrocket.keyboard.lm.HostReplayKt", sys.executable, archive,
            dictionary, cases, group]
    args.append(history if history else "")
    if chat:
        args.append(chat)
    peak = []
    done = threading.Event()
    with replay_process(args) as job:
        def line():
            data = job.stdout.readline()
            if not data:
                raise RuntimeError(f"JVM replay failed (exit {job.wait()})")
            return json.loads(data)
        learner = line() if history else None
        header = line()
        cold = header["cold_ns"] / 1e6

        def memory():
            while not done.is_set():
                result = subprocess.run(["ps", "-o", "rss=", "-p", f"{job.pid},{header['worker']}"],
                                        stdout=subprocess.PIPE, text=True)
                rss = result.stdout.split()
                if len(rss) == 2:
                    peak.append(sum(map(int, rss)) / 1024)
                done.wait(0.25)

        monitor = threading.Thread(target=memory, daemon=True)
        monitor.start()
        try:
            rows = []
            count = 0
            for data in job.stdout:
                row = json.loads(data)
                rows.append(row)
                if progress is not None and row["group"] == "D":
                    count += 1
                    if count == 1 or count % 128 == 0:
                        progress(count)
            if job.wait():
                raise RuntimeError("Incomplete replay")
        finally:
            done.set()
            monitor.join()
    grouped = defaultdict(list)
    for row in rows:
        grouped[row["group"]].append(row)
    return grouped, cold, learner, max(peak, default=None)


def phrase_stats(rows):
    sources = {}
    for source in sorted({r["source"] for r in rows}):
        selected = [r for r in rows if r["source"] == source]
        times = sorted(int(r["ns"]) / 1e6 for r in selected)
        sources[source] = {
            "count": len(times),
            "multi_character_prefix": statistics.mean(r["partial"] == "true" for r in selected),
            "exact": statistics.mean(r["exact"] == "true" for r in selected),
            "host_predict_ms": {"median": statistics.median(times), "p95": times[(95 * len(times) - 1) // 100]},
        }
    return sources


def summary(inputs, output, *, group):
    paired = list(zip(inputs, output, strict=True))
    def rate(rows, fn):
        return sum(fn(case, result) for case, result in rows) / len(rows) if rows else None
    clean = [x for x in paired if not x[0]["typo"]]
    typo = [x for x in paired if x[0]["typo"]]
    protected = [x for x in clean if x[0]["candidates"][:1] == [x[0]["target"]]]
    ranks = [int(item["rank"]) for _, item in clean if int(item["rank"])]
    def stats(rows):
        return {"count": len(rows), **{f"top{k}": rate(rows, lambda _, r: 0 < int(r["rank"]) <= k) for k in (1, 3, 8)},
                "missing": rate(rows, lambda _, r: int(r["rank"]) == 0)}
    result = {"clean": stats(clean), "typo": stats(typo), "known_first": len(protected),
              "first_lost": rate(protected, lambda _, r: int(r["rank"]) != 1),
              "mean_rank_if_recalled": statistics.mean(ranks) if ranks else None,
              "clean_edit_in_top8": rate(clean, lambda _, r: r["corrected"] == "true"),
              "wrong_rare_first": rate(clean, lambda _, r: r["rare"] == "true") if group in "CDEF" else None,
              "by_kind": {kind: stats([x for x in clean if x[0]["kind"] == kind])
                          for kind in sorted({x[0]["kind"] for x in clean})},
              "by_typo": {kind: stats([x for x in typo if x[0]["typo"] == kind])
                          for kind in sorted({x[0]["typo"] for x in typo})}}
    if group in "DEF":
        result["neighbor_and_diagonal"] = {}
        for kind in ("neighbor", "diagonal"):
            subset = [x for x in typo if x[0]["typo"] == kind]
            result["neighbor_and_diagonal"][kind] = {
                "raw_recall_including_native": rate(subset, lambda _, r: r["recalled"] == "true"),
                "display_misses_by_spelling": {label: sum(r["spelling"] == label and not 0 < int(r["rank"]) <= 8
                                                          for _, r in subset)
                                               for label in sorted({r["spelling"] for _, r in subset})},
            }
    if group in "CD":
        times = sorted(int(item["ns"]) / 1e6 for item in output)
        result["host_rank_ms"] = {"median": statistics.median(times), "p95": times[(95 * len(times) - 1) // 100]}
    return result


def boundary_summary(grouped):
    """Measure tap-only predictions separately from the raw first-token distribution."""
    def stats(rows):
        opened = [r for r in rows if r["end"] == "false"]
        endings = [r for r in rows if r["end"] == "true"]
        times = sorted(int(r["ns"]) / 1e6 for r in rows)
        def hits(key, k):
            return sum(0 < int(r[key]) <= k for r in opened)
        return {
            "open": len(opened), "end": len(endings),
            "raw": {f"top{k}": hits("raw", k) for k in (1, 3, 8)},
            "display": {f"top{k}": hits("visible", k) for k in (1, 3, 8)},
            "open_mark_first": sum(r["mark"] == "true" for r in opened),
            "open_mark_only": sum(r["stopped"] == "true" for r in opened),
            "open_mixed": sum(r["mixed"] == "true" for r in opened),
            "mixed_hit8": sum(r["mixed"] == "true" and 0 < int(r["visible"]) <= 8 for r in opened),
            "end_mark_first": sum(r["mark"] == "true" for r in endings),
            "end_mark_only": sum(r["stopped"] == "true" for r in endings),
            "correct_mark_first": sum(r["visible"] == "1" for r in endings),
            "mean_backbone_calls": statistics.mean(int(r["calls"]) for r in rows),
            "host_predict_ms": {"median": statistics.median(times), "p95": times[(95 * len(times) - 1) // 100]},
        }
    return {"all": stats([r for rows in grouped.values() for r in rows]),
            "groups": {name: stats(rows) for name, rows in grouped.items()}}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--compile", action="store_true")
    parser.add_argument("--single", action="store_true", help="One model without a comparison schema or personal history")
    parser.add_argument("--boundary", action="store_true", help="Run a synthetic next-character JSONL panel")
    parser.add_argument("--fuyao", type=Path)
    parser.add_argument("--wanxiang", type=Path)
    parser.add_argument("--dictionary", type=Path)
    parser.add_argument("--history", type=Path)
    parser.add_argument("--chat", type=Path, help="CrossWOZ text from the same held-out split")
    parser.add_argument("--baseline", type=Path, default=LM / "artifacts/keyboard-1A143/models/small/dialogue.zip")
    parser.add_argument("--model", type=Path)
    parser.add_argument("--output", type=Path)
    args = parser.parse_args()
    if args.compile:
        compile_runner()
        if args.fuyao is None:
            return
    if args.single or args.boundary:
        if not all((args.fuyao, args.dictionary, args.model, args.output)) or args.history or args.chat:
            parser.error("Single mode requires --fuyao, --dictionary, --model and --output")
        if not args.output.resolve().is_relative_to((LM / "artifacts").resolve()) or args.output.exists():
            parser.error("Choose a fresh report path under artifacts/")
        path = fit_path(args.fuyao, "data", ".jsonl")
        model = fit_path(args.model, "artifacts", ".zip")
        dictionary = fit_path(args.dictionary, "data", "source")
        rows = [json.loads(line) for line in path.read_text().splitlines()]
        if args.boundary:
            if args.single or not rows or any(len(r["target"]) != 1 or not r["context"] or not r["kind"] for r in rows):
                parser.error("Boundary mode requires labeled nonempty contexts with one character per target")
            result, cold, _, peak = run_model(model, dictionary, path, "boundary", None, None)
            if sum(map(len, result.values())) != len(rows):
                raise RuntimeError("Incomplete boundary replay")
            stats = boundary_summary(result)
        else:
            result, cold, _, peak = run_model(model, dictionary, path, "D", None, None)
            stats = summary(rows, result["D"], group="D")
            stats["phrases"] = phrase_stats(result.get("phrases", []))
        with model.open("rb") as package, path.open("rb") as panel:
            stats.update(cold_ms=cold, peak=peak,
                         sha256=hashlib.file_digest(package, "sha256").hexdigest(),
                         panel=hashlib.file_digest(panel, "sha256").hexdigest())
        args.output.parent.mkdir(exist_ok=True, parents=True)
        with args.output.open("x") as dest:
            json.dump(stats, dest, indent=2, allow_nan=False)
        return
    if not all((args.fuyao, args.wanxiang, args.dictionary, args.output, args.model)):
        parser.error("Supply both replays, dictionary, model and output")
    if not args.output.resolve().is_relative_to((LM / "artifacts").resolve()):
        parser.error("Write reports under FuyaoKeyboardLM/artifacts")
    path = fit_path(args.fuyao, "data", ".jsonl")
    wanxiang = fit_path(args.wanxiang, "data", ".jsonl")
    dictionary = fit_path(args.dictionary, "data", "source")
    history = fit_path(args.history, "data", "history.jsonl") if args.history else None
    chat = fit_path(args.chat, "data", ".txt") if args.chat else None
    if chat and (path.stem not in ("test", "valid") or chat.name != f"crosswoz-{path.stem}.txt"):
        parser.error("CrossWOZ split must match replay")
    if path.name != wanxiang.name and (path.stem in ("test", "valid") or wanxiang.stem in ("test", "valid")):
        parser.error("Replay splits must match")
    rows = [json.loads(s) for s in path.read_text().splitlines()]
    other = [json.loads(s) for s in wanxiang.read_text().splitlines()]
    if not rows or any(any(a[k] != b[k] for k in ("context", "pinyin", "target", "typo", "kind", "source_id"))
                       for a, b in zip(rows, other, strict=True)):
        raise ValueError("Inputs differ across schemas")
    report = {"runtime": "Android Kotlin ranker on JVM + Mac ORT subprocess, candidate frames from librime",
              "notes": "No Android IPC. C/D timing includes local JSON IPC. E/F reuse D logits. "
                       "Rank 0 means absent. Rare proxy = exact-code frequency 1..99. "
                       "Clean edit rate measures explicit keyboard repair suggestions, not auto-commits.",
              "baseline_commit": BASE, "groups": {}}
    report["phrases_policy"] = ("First example per unique eligible prefix. Targets are 2 to 5 Han characters. "
                                "CrossWOZ pairs adjacent clauses without punctuation; no device or editor access.")
    for name, seq in (("A", other), ("B", rows)):
        result = [{"rank": row["candidates"].index(row["target"]) + 1 if row["target"] in row["candidates"] else 0,
                   "corrected": "false"} for row in seq]
        report["groups"][name] = summary(seq, result, group=name)
        if all("decode_ms" in r for r in seq):
            times = sorted(r["decode_ms"] for r in seq)
            report["groups"][name]["librime_ms"] = {
                "median": statistics.median(times), "p95": times[(95 * len(times) - 1) // 100]}
    for name, archive in (("C", args.baseline), ("D", args.model)):
        archive = fit_path(archive, "artifacts", ".zip")
        results, cold, learner, peak = run_model(archive, dictionary, path, name, history if name == "D" else None, chat)
        phrases = results.pop("phrases", [])
        for group, items in results.items():
            report["groups"][group] = summary(rows, items, group=group)
        report["groups"][name]["import_and_first_infer_ms"] = cold
        report["groups"][name]["phrases"] = phrase_stats(phrases)
        report["groups"][name]["host_jvm_python_sampled_peak_rss_mib"] = peak
        with archive.open("rb") as stream:
            report["groups"][name]["zip_sha256"] = hashlib.file_digest(stream, "sha256").hexdigest()
        if learner:
            report["personal_model"] = learner
    args.output.parent.mkdir(exist_ok=True, parents=True)
    with args.output.open("x") as stream:
        json.dump(report, stream, indent=2, allow_nan=False)
        stream.write("\n")
    print(json.dumps({key: value["clean"] for key, value in report["groups"].items()}))


if __name__ == "__main__":
    main()
