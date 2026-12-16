"""Summarize bounded admission repeatability runs and their existing telemetry."""
import json
from pathlib import Path
from statistics import median


def read(path):
    return json.loads(path.read_text(encoding="utf-8-sig"))


def resource_summary(samples, start_ms, end_ms):
    active = [s for s in samples if "error" not in s and start_ms <= s["timestampMs"] <= end_ms]
    result = {"activeSamples": len(active), "telemetryErrors": sum("error" in s for s in samples)}
    cpus = {}
    total_cpu = []
    for sample in active:
        sample_total = 0.0
        for container in sample.get("containers", []):
            name = container["Name"]
            service = "k6" if "-k6-run-" in name else name.rsplit("-", 2)[-2]
            value = float(container["CPUPerc"].removesuffix("%"))
            cpus.setdefault(service, []).append(value)
            sample_total += value
        total_cpu.append(sample_total)
    result["containerCpuPercent"] = {name: {"min": min(v), "median": median(v), "max": max(v)} for name, v in cpus.items()}
    result["combinedContainerCpuPercent"] = {"median": median(total_cpu), "max": max(total_cpu)} if total_cpu else None
    system_cpu = [s["systemCpu"] for s in active if s.get("systemCpu") is not None]
    result["systemCpu"] = {"median": median(system_cpu), "max": max(system_cpu)} if system_cpu else None
    result["heapMaxBytes"] = max((s["heapBytes"] for s in active if s.get("heapBytes") is not None), default=None)
    if len(active) >= 2:
        result["gcPauseSecondsObservedDelta"] = active[-1]["gcPauseSeconds"] - active[0]["gcPauseSeconds"]
    return result


def main():
    root = Path(__file__).resolve().parents[1] / "docs/performance"
    records = []
    for directory in sorted(root.glob("admission-repeatability-20261203-*-raw-*")):
        if not (directory / "results.json").exists():
            continue
        results = read(directory / "results.json")
        if isinstance(results, dict):
            results = [results]
        environment = read(directory / "environment.json")
        label = directory.name.rsplit("-raw-", 1)[0]
        for step_index, row in enumerate(results):
            rate = row["TargetRate"]
            detail = read(directory / f"k6-capacity-{rate}.json")
            samples = [json.loads(line) for line in (directory / f"samples-{rate}.jsonl").read_text(encoding="utf-8-sig").splitlines() if line]
            sql = read(directory / f"activity-sql-{rate}.json")
            record = dict(row)
            record.update(run=label, rawDirectory=directory.name, position=step_index + 1,
                          duration=environment["duration"], warmupDuration=environment["warmupDuration"],
                          configuration=detail["configuration"], diagnostics=detail.get("diagnostics"),
                          startedAtMs=detail["derived"]["startedAtMs"], activityQueries=sql["delta"],
                          resources=resource_summary(samples, detail["derived"]["startedAtMs"], detail["derived"]["completedAtMs"]))
            records.append(record)
    records.sort(key=lambda r: r["startedAtMs"])
    rounds = [r for r in records if r["run"].rsplit("-", 1)[-1] in {"r1", "r2", "r3"}]
    aggregates = []
    for rate in sorted({r["TargetRate"] for r in rounds}):
        group = [r for r in rounds if r["TargetRate"] == rate]
        aggregates.append({"targetRate": rate, "attempts": len(group), "passed": sum(r["Gate"] == "PASS" for r in group),
                           "accepted": sum(r["Accepted"] for r in group), "dropsByRun": [r["Dropped"] for r in group],
                           "p95MsRange": [min(r["AcceptedP95Ms"] for r in group), max(r["AcceptedP95Ms"] for r in group)],
                           "allConsistencyPassed": all(r["Consistency"] == "PASS" for r in group)})
    output = {"records": records, "repeatSummary": aggregates}
    (root / "admission-repeatability-20261203-results.json").write_text(json.dumps(output, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print("| Run | Position | Target/s | Actual/s | Accepted | Dropped | P95/P99 ms | First5s/later P95 | VUs max | SQL | Drain s | Gate |")
    print("| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | --- |")
    for r in records:
        d = r["diagnostics"] or {}
        phase = f"{d.get('first5sP95Ms', 0):.1f}/{d.get('laterP95Ms', 0):.1f}"
        print(f"| {r['run']} | {r['position']} | {r['TargetRate']} | {r['AchievedRate']} | {r['Accepted']} | {r['Dropped']} | {r['AcceptedP95Ms']}/{r['AcceptedP99Ms']} | {phase} | {(d.get('vus') or {}).get('max')} | {r['activityQueries']} | {r['DrainSeconds']} | {r['Gate']} |")
    print(json.dumps(aggregates, ensure_ascii=False))


if __name__ == "__main__":
    main()
