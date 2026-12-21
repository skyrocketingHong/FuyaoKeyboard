"""Compile and run the real Android candidate functions against synthetic librime JSONL."""
import argparse
from collections import defaultdict
import hashlib
import json
from pathlib import Path
import statistics
import subprocess
import sys

ROOT = Path(__file__).resolve().parents[1]
WORK = ROOT / "app/build/replay"
LM = ROOT.parent / "FuyaoKeyboardLM"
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
    (src / "HostReplay.kt").write_bytes((ROOT / "tools/HostReplay.kt").read_bytes())
    subprocess.run([ROOT / "gradlew", "--offline", "-I", "tools/replay.gradle",
                    ":app:testFuyaoLiteReleaseUnitTest", "--tests", "*CandidateRankingTest"], cwd=ROOT, check=True)
    if not (WORK / "classpath").exists():
        raise RuntimeError("Gradle did not provide the host runtime classpath")


def fit_path(value, folder, suffix):
    path = value.resolve(strict=True)
    if not path.is_relative_to((LM / folder).resolve()) or not path.name.endswith(suffix):
        raise ValueError(f"Expected {suffix} inside {folder}/")
    return path


def run_model(archive, dictionary, cases, group, history):
    args = ["java", "-Xmx1g", "-cp", (WORK / "classpath").read_text(),
            "ing.fuyaoskyrocket.keyboard.lm.HostReplayKt", sys.executable, archive,
            dictionary, cases, group]
    if history:
        args.append(history)
    result = subprocess.run(args, cwd=LM, text=True, stdout=subprocess.PIPE, check=True)
    rows = [json.loads(line) for line in result.stdout.splitlines()]
    learner = rows.pop(0) if history else None
    cold = rows.pop(0)["cold_ns"] / 1e6
    grouped = defaultdict(list)
    for row in rows:
        grouped[row["group"]].append(row)
    return grouped, cold, learner


def summary(inputs, output, *, timing=False):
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
              "wrong_rare_first": rate(clean, lambda _, r: r["rare"] == "true") if timing else None,
              "by_kind": {kind: stats([x for x in clean if x[0]["kind"] == kind])
                          for kind in sorted({x[0]["kind"] for x in clean})},
              "by_typo": {kind: stats([x for x in typo if x[0]["typo"] == kind])
                          for kind in sorted({x[0]["typo"] for x in typo})}}
    if timing:
        times = sorted(int(item["ns"]) / 1e6 for item in output)
        result["host_rank_ms"] = {"median": statistics.median(times), "p95": times[(95 * len(times) - 1) // 100]}
    return result


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--compile", action="store_true")
    parser.add_argument("--fuyao", type=Path)
    parser.add_argument("--wanxiang", type=Path)
    parser.add_argument("--dictionary", type=Path)
    parser.add_argument("--history", type=Path)
    parser.add_argument("--baseline", type=Path, default=LM / "artifacts/keyboard-1A143/models/small/dialogue.zip")
    parser.add_argument("--model", type=Path)
    parser.add_argument("--output", type=Path)
    args = parser.parse_args()
    if args.compile:
        compile_runner()
        if args.fuyao is None:
            return
    if not all((args.fuyao, args.wanxiang, args.dictionary, args.output, args.model)):
        parser.error("Supply both replays, dictionary, model and output")
    if not args.output.resolve().is_relative_to((LM / "artifacts").resolve()):
        parser.error("Write reports under FuyaoKeyboardLM/artifacts")
    path = fit_path(args.fuyao, "data", ".jsonl")
    wanxiang = fit_path(args.wanxiang, "data", ".jsonl")
    dictionary = fit_path(args.dictionary, "data", "source")
    history = fit_path(args.history, "data", "history.jsonl") if args.history else None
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
    for name, seq in (("A", other), ("B", rows)):
        result = [{"rank": row["candidates"].index(row["target"]) + 1 if row["target"] in row["candidates"] else 0,
                   "corrected": "false"} for row in seq]
        report["groups"][name] = summary(seq, result)
    for name, archive in (("C", args.baseline), ("D", args.model)):
        archive = fit_path(archive, "artifacts", ".zip")
        results, cold, learner = run_model(archive, dictionary, path, name, history if name == "D" else None)
        for group, items in results.items():
            report["groups"][group] = summary(rows, items, timing=group in ("C", "D"))
        report["groups"][name]["import_and_first_infer_ms"] = cold
        report["groups"][name]["zip_sha256"] = hashlib.file_digest(archive.open("rb"), "sha256").hexdigest()
        if learner:
            report["personal_model"] = learner
    args.output.parent.mkdir(exist_ok=True, parents=True)
    with args.output.open("x") as stream:
        json.dump(report, stream, indent=2, allow_nan=False)
        stream.write("\n")
    print(json.dumps({key: value["clean"] for key, value in report["groups"].items()}))


if __name__ == "__main__":
    main()
