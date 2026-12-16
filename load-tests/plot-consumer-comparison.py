"""Plot recorded 1/2/4-consumer results; does not run load or modify raw evidence."""
import argparse
import json
from pathlib import Path

import matplotlib
matplotlib.use("Agg")
import matplotlib.pyplot as plt


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--date", default="20261106")
    args = parser.parse_args()
    root = Path(__file__).resolve().parent.parent / "docs/performance"
    fig, axes = plt.subplots(1, 3, figsize=(15, 4.5), constrained_layout=True)
    colors = {1: "#64748b", 2: "#2563eb", 4: "#059669"}
    rows = []
    for count in (1, 2, 4):
        folders = list(root.glob(f"consumer{count}-{args.date}-raw-*"))
        if len(folders) != 1:
            raise ValueError(f"Expected one raw folder for {count} consumers, found {len(folders)}")
        folder = folders[0]
        env = json.loads((folder / "environment.json").read_text(encoding="utf-8-sig"))
        data = json.loads((folder / "results.json").read_text(encoding="utf-8-sig"))
        row = data[0] if isinstance(data, list) else data
        if env["consumerConcurrency"] != count:
            raise ValueError(f"Expected {count} consumers in {folder.name}")
        if len(env["redisConsumers"]) != count:
            raise ValueError(f"Expected {count} Redis consumers in {folder.name}")
        if row["Consistency"] != "PASS":
            raise ValueError(f"Consistency check failed in {folder.name}")
        rows.append((env, row))
        summary = json.loads((folder / "k6-capacity-300.json").read_text(encoding="utf-8-sig"))
        started = summary["derived"]["startedAtMs"]
        samples = [json.loads(line) for line in (folder / "samples-300.jsonl").read_text().splitlines()]
        samples = [sample for sample in samples if "lag" in sample]
        axes[1].plot([(sample["timestampMs"] - started) / 1000 for sample in samples],
                     [sample["lag"] for sample in samples], color=colors[count], label=f"{count} consumers")
        axes[0].bar(str(count), row["ConsumerRateDuringLoad"], color=colors[count])
        axes[0].text(str(count), row["ConsumerRateDuringLoad"] + 3,
                     str(row["ConsumerRateDuringLoad"]), ha="center")
        axes[2].bar(str(count), row["OutstandingAtEnd"], color=colors[count])
        axes[2].text(str(count), row["OutstandingAtEnd"] + 100, str(row["OutstandingAtEnd"]), ha="center")
    if len({env["appImageId"] for env, _ in rows}) != 1:
        raise ValueError("Compare the same application build")
    if not all(env["duration"] == "60s" and env["stockPerVoucher"] == env["users"] == 500
               and env["dockerCpus"] == 4 and row["TargetRate"] == 300 for env, row in rows):
        raise ValueError("Consumer runs must use 60s, 500/500 stock/users, 4 Docker CPUs, and 300 requests/s")
    axes[0].axhline(300, color="#dc2626", linestyle="--", label="Arrival rate: 300/s")
    axes[0].set(title="Persistence during load", xlabel="Consumers", ylabel="Orders / second", ylim=(0, 330))
    axes[0].legend(fontsize=8)
    axes[1].axvline(60, color="#94a3b8", linestyle="--", label="Load ends")
    axes[1].set(title="Stream backlog and recovery", xlabel="Seconds from load start", ylabel="Undelivered messages")
    axes[1].legend(fontsize=8)
    axes[2].set(title="Outstanding orders after load", xlabel="Consumers", ylabel="Orders")
    for ax in axes:
        ax.grid(axis="y", alpha=0.2)
        ax.set_axisbelow(True)
    fig.suptitle("Same build | 300 accepted requests/s, 60s | Docker: 4 vCPU / 3.82 GiB", fontsize=13)
    output = root / f"consumer-comparison-{args.date}.png"
    fig.savefig(output, dpi=160)
    print(output)


if __name__ == "__main__":
    main()
