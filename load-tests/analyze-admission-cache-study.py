"""Summarize saved admission-cache comparisons without running load tests."""
import json
from pathlib import Path


def read(path):
    return json.loads(path.read_text(encoding="utf-8-sig"))


def main():
    root = Path(__file__).resolve().parents[1] / "docs/performance"
    records = []
    for directory in sorted([*root.glob("admission-before-20261203*-raw-*"),
                             *root.glob("admission-after-20261203*-raw-*")]):
        result_file = directory / "results.json"
        if not result_file.exists():
            continue
        results = read(result_file)
        if isinstance(results, dict):
            results = [results]
        for row in results:
            rate = row["TargetRate"]
            detail = read(directory / f"k6-capacity-{rate}.json")
            sql = read(directory / f"activity-sql-{rate}.json")
            record = dict(row)
            record.update(
                variant="before" if "-before-" in directory.name else "after",
                run=directory.name.rsplit("-raw-", 1)[0],
                rawDirectory=directory.name,
                duration=detail["configuration"]["duration"],
                activityQueries=sql["delta"],
                latencyRaw=detail["latency"],
                startedAtMs=detail["derived"]["startedAtMs"],
            )
            records.append(record)
    records.sort(key=lambda r: r["startedAtMs"])
    (root / "admission-cache-20261203-results.json").write_text(
        json.dumps(records, ensure_ascii=False, indent=2) + "\n", encoding="utf-8"
    )
    print("| Run | Target/s | Actual/s | Accepted | Dropped | P95/P99 ms | Activity SQL | Outstanding | Drain s | Admission | Consistency |")
    print("| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | --- | --- |")
    for r in records:
        print(f"| {r['run']} | {r['TargetRate']} | {r['AchievedRate']} | {r['Accepted']} | {r['Dropped']} | "
              f"{r['AcceptedP95Ms']}/{r['AcceptedP99Ms']} | {r['activityQueries']} | {r['OutstandingAtEnd']} | "
              f"{r['DrainSeconds']} | {r['Gate']} | {r['Consistency']} |")


if __name__ == "__main__":
    main()
