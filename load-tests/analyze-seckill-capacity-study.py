import argparse
import json
import statistics
from pathlib import Path

import matplotlib

matplotlib.use("Agg")
import matplotlib.pyplot as plt


def load_json(path):
    return json.loads(path.read_text(encoding="utf-8-sig"))


def slope(samples):
    if len(samples) < 2:
        return None
    seconds = [(sample["timestampMs"] - samples[0]["timestampMs"]) / 1000 for sample in samples]
    queue = [sample["lag"] + sample["pending"] for sample in samples]
    mean_seconds = statistics.mean(seconds)
    mean_queue = statistics.mean(queue)
    denominator = sum((second - mean_seconds) ** 2 for second in seconds)
    if denominator == 0:
        return None
    return sum((second - mean_seconds) * (count - mean_queue)
               for second, count in zip(seconds, queue)) / denominator


def inspect_run(folder, result, environment):
    rate = result["TargetRate"]
    summary = load_json(folder / f"k6-capacity-{rate}.json")
    all_samples = [json.loads(line) for line in
                   (folder / f"samples-{rate}.jsonl").read_text(encoding="utf-8").splitlines()]
    started = summary["derived"]["startedAtMs"]
    completed = summary["derived"]["completedAtMs"]
    active = [sample for sample in all_samples if "error" not in sample
              and started <= sample["timestampMs"] <= completed]
    late = [sample for sample in active if sample["timestampMs"] >= started + (completed - started) / 3]
    resources = {}
    for service in ("app", "mysql", "redis", "kafka"):
        values = [float(container["CPUPerc"].rstrip("%")) for sample in active
                  for container in sample["containers"] if container["Name"].endswith(f"-{service}-1")]
        resources[service] = round(statistics.median(values), 2) if values else None
    row = dict(result)
    row.update(
        rawDirectory=folder.name,
        duration=environment["duration"],
        consumerConcurrency=environment["consumerConcurrency"],
        appImageId=environment["appImageId"],
        dockerCpus=environment["dockerCpus"],
        dockerMemoryBytes=environment["dockerMemoryBytes"],
        activeSampleCount=len(active),
        lateQueueSlopePerSecond=slope(late),
        activeQueueFirst=active[0]["lag"] + active[0]["pending"] if active else None,
        activeQueueLast=active[-1]["lag"] + active[-1]["pending"] if active else None,
        activeQueueMax=max((sample["lag"] + sample["pending"] for sample in active), default=None),
        cpuMedianPercent=resources,
    )
    return row, active, started


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--prefix", required=True)
    parser.add_argument("--output", required=True)
    args = parser.parse_args()
    root = Path(__file__).resolve().parent.parent / "docs" / "performance"
    entries = []
    for folder in sorted(root.glob(f"{args.prefix}*-raw-*")):
        environment = load_json(folder / "environment.json")
        results = load_json(folder / "results.json")
        if isinstance(results, dict):
            results = [results]
        for result in results:
            entries.append(inspect_run(folder, result, environment))
    if not entries:
        raise SystemExit("No completed capacity runs found")
    rows = [entry[0] for entry in entries]
    (root / f"{args.output}.json").write_text(json.dumps(rows, indent=2, ensure_ascii=False), encoding="utf-8")
    short = sorted([entry for entry in entries if entry[0]["duration"] == "60s"],
                   key=lambda entry: entry[0]["TargetRate"])
    long = [entry for entry in entries if entry[0]["duration"] != "60s"]
    primary = [entry for entry in short if "-repeat-" not in entry[0]["rawDirectory"]]
    repeats = [entry for entry in short if "-repeat-" in entry[0]["rawDirectory"]]
    figure, axes = plt.subplots(2, 2, figsize=(13, 9), constrained_layout=True)
    figure.suptitle(f'Local capacity study | 2 consumers | {rows[0]["dockerCpus"]} vCPU / '
                   f'{rows[0]["dockerMemoryBytes"] / 1024 ** 3:.2f} GiB | 100% accepted')
    rates = [entry[0]["TargetRate"] for entry in primary]
    axes[0, 0].plot(rates, rates, "--", color="#94a3b8", label="Target requests/s")
    axes[0, 0].plot(rates, [entry[0]["AchievedRate"] for entry in primary], "o-", label="HTTP admission/s")
    axes[0, 0].plot(rates, [entry[0]["ConsumerRateDuringLoad"] for entry in primary], "s-", label="Persisted orders/s (sampled)")
    axes[0, 0].set(title="60-second probes: admission vs persistence", xlabel="Target requests/s", ylabel="Per second")
    axes[0, 1].plot(rates, [entry[0]["AcceptedP95Ms"] for entry in primary], "o-", label="Admission P95")
    axes[0, 1].plot(rates, [entry[0]["AcceptedP99Ms"] for entry in primary], "s-", label="Admission P99")
    for entry in repeats:
        row = entry[0]
        axes[0, 0].scatter([row["TargetRate"]], [row["ConsumerRateDuringLoad"]], marker="D", color="#9333ea", label="Persistence repeat")
        axes[0, 1].scatter([row["TargetRate"]], [row["AcceptedP95Ms"]], marker="D", color="#2563eb", label="P95 repeat")
        axes[0, 1].scatter([row["TargetRate"]], [row["AcceptedP99Ms"]], marker="D", color="#ea580c", label="P99 repeat")
    axes[0, 1].set(title="Successful HTTP response latency (not order completion)", xlabel="Target requests/s", ylabel="Milliseconds")
    for entry in short:
        row, samples, started = entry
        axes[1, 0].plot([(sample["timestampMs"] - started) / 1000 for sample in samples],
                        [sample["lag"] + sample["pending"] for sample in samples],
                        label=f'{row["TargetRate"]}/s' + (" repeat" if "-repeat-" in row["rawDirectory"] else ""))
    axes[1, 0].set(title="Queue during short probes", xlabel="Seconds during request window", ylabel="Stream lag + pending")
    for entry in long:
        row, samples, started = entry
        label = row["rawDirectory"].split("-raw-")[0].removeprefix(args.prefix + "-")
        axes[1, 1].plot([(sample["timestampMs"] - started) / 60000 for sample in samples],
                        [sample["lag"] + sample["pending"] for sample in samples], label=label)
    axes[1, 1].set(title="Longer validation: queue growth or recovery", xlabel="Minutes during request window", ylabel="Stream lag + pending")
    for axis in axes.flat:
        axis.grid(alpha=0.2)
        axis.spines[["top", "right"]].set_visible(False)
        axis.set_ylim(bottom=0)
        if axis.lines:
            axis.legend(fontsize=8)
    figure.savefig(root / f"{args.output}.png", dpi=160)
    plt.close(figure)
    for row in sorted(rows, key=lambda row: (row["duration"], row["TargetRate"], row["rawDirectory"])):
        print(json.dumps({key: row[key] for key in (
            "rawDirectory", "duration", "TargetRate", "AchievedRate", "ConsumerRateDuringLoad",
            "OutstandingAtEnd", "activeQueueLast", "lateQueueSlopePerSecond", "Gate", "Consistency",
        )}, ensure_ascii=False))


if __name__ == "__main__":
    main()
