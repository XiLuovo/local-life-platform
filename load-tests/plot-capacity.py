"""Render the recorded capacity runs without rerunning load."""
import json
from pathlib import Path

import matplotlib
matplotlib.use('Agg')
import matplotlib.pyplot as plt

ROOT = Path(__file__).resolve().parent.parent / 'docs' / 'performance'


def results(folder):
    data = json.loads((folder/'results.json').read_text(encoding='utf-8-sig'))
    return [data] if isinstance(data, dict) else data


def main():
    baseline = next(ROOT.glob('baseline-20261106-raw-*'))
    rows = results(baseline)
    for stress in ROOT.glob('stress-20261106-raw-*'):
        rows += results(stress)
    rows.sort(key=lambda row: row['TargetRate'])
    fig, axes = plt.subplots(2, 2, figsize=(13, 9), constrained_layout=True)
    fig.suptitle('Local capacity experiment | 4 vCPU, 3.82 GiB Docker VM | 2026-11-06', fontsize=15)
    rates = [r['TargetRate'] for r in rows]
    axes[0, 0].plot(rates, rates, '--', color='#9ca3af', label='Target HTTP requests/s')
    axes[0, 0].plot(rates, [r['AchievedRate'] for r in rows], 'o-', color='#2563eb', label='Achieved HTTP requests/s')
    axes[0, 0].plot(rates, [r['ConsumerRateDuringLoad'] for r in rows], 's-', color='#ea580c', label='Persisted orders/s during load')
    axes[0, 0].set(title='Admission and persistence have different limits', xlabel='Target HTTP requests/s', ylabel='Per second')
    axes[0, 0].legend(fontsize=8)
    axes[0, 1].plot(rates, [r['AcceptedP95Ms'] for r in rows], 'o-', label='Accepted P95', color='#2563eb')
    axes[0, 1].plot(rates, [r['AcceptedP99Ms'] for r in rows], 's-', label='Accepted P99', color='#9333ea')
    axes[0, 1].axhline(400, linestyle='--', color='#9ca3af', label='P95 admission gate')
    axes[0, 1].set(title='Latency of successful admission', xlabel='Target HTTP requests/s', ylabel='Milliseconds')
    axes[0, 1].legend(fontsize=8)
    for rate in (500, 1000, 1500, 2000):
        path = baseline/f'samples-{rate}.jsonl'
        samples = [json.loads(s) for s in path.read_text().splitlines()]
        samples = [s for s in samples if 'lag' in s]
        axes[1, 0].plot([(s['timestampMs']-samples[0]['timestampMs'])/1000 for s in samples],
                        [s['lag'] for s in samples], label=f'{rate} HTTP/s')
    axes[1, 0].set(title='25% accepted workload: queue growth and recovery', xlabel='Seconds from first sample', ylabel='Stream group lag (messages)')
    axes[1, 0].legend(fontsize=8)
    for folder in ROOT.glob('soak-20261106-raw-*'):
        samples = [json.loads(s) for s in (folder/'samples-150.jsonl').read_text().splitlines()]
        samples = [s for s in samples if 'lag' in s]
        axes[1, 1].plot([(s['timestampMs']-samples[0]['timestampMs'])/60000 for s in samples],
                        [s['lag'] for s in samples], color='#059669')
    axes[1, 1].set(title='150 accepted orders/s for 10 minutes', xlabel='Minutes from first sample', ylabel='Stream group lag (messages)')
    for axis in axes.flat:
        axis.grid(alpha=0.2)
        axis.spines[['top', 'right']].set_visible(False)
        axis.set_ylim(bottom=0)
    fig.savefig(ROOT/'capacity-20261106.png', dpi=160)
    plt.close(fig)


if __name__ == '__main__':
    main()
