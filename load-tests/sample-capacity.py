"""Sample an isolated capacity-test stack; standard library only, no credentials saved."""
import argparse
import json
import re
import subprocess
import time
import urllib.request
from pathlib import Path


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--project", required=True)
    parser.add_argument("--port", type=int, required=True)
    parser.add_argument("--base", type=int, required=True)
    parser.add_argument("--pool", type=int, required=True)
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--stop", type=Path, required=True)
    args = parser.parse_args()
    root = Path(__file__).resolve().parent.parent
    compose = ["docker", "compose", "-p", args.project, "-f", str(root / "docker-compose.yml"),
               "-f", str(root / "load-tests/docker-compose.load.yml")]

    def run(*command):
        return subprocess.check_output([*compose, *command], text=True, timeout=12,
                                       stderr=subprocess.DEVNULL).strip()

    def sample():
        result = {"timestampMs": int(time.time() * 1000)}
        url = f"http://127.0.0.1:{args.port}/actuator/prometheus"
        with urllib.request.urlopen(url, timeout=5) as response:
            metrics = response.read().decode()

        def metric(name, label=None):
            values = []
            for line in metrics.splitlines():
                match = re.fullmatch(re.escape(name) + r'(\{.*\})?\s+([-+\d.eE]+)', line)
                if match and (label is None or label in (match[1] or "")):
                    values.append(float(match[2]))
            return sum(values) if values else None

        result.update(
            accepted=metric("sky_seckill_admission_requests_total", 'outcome="accepted"'),
            soldOut=metric("sky_seckill_admission_requests_total", 'outcome="out_of_stock"'),
            created=metric("sky_seckill_processing_records_total", 'outcome="created"'),
            processingSeconds=metric("sky_seckill_processing_duration_seconds_sum", 'outcome="created"'),
            processCpu=metric("process_cpu_usage"), systemCpu=metric("system_cpu_usage"),
            heapBytes=metric("jvm_memory_used_bytes", 'area="heap"'),
            gcPauseSeconds=metric("jvm_gc_pause_seconds_sum"),
            gcPauseCount=metric("jvm_gc_pause_seconds_count"),
            threads=metric("jvm_threads_live_threads"),
        )
        query = ("SELECT COUNT(*) FROM tb_voucher_order WHERE voucher_id BETWEEN "
                 f"{args.base} AND {args.base + args.pool - 1}")
        result["orders"] = int(run("exec", "-T", "mysql", "sh", "-c",
            'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" exec mysql -uroot "$MYSQL_DATABASE" -N -B -e "$1"',
            "capacity-sample", query))
        groups = json.loads(run("exec", "-T", "redis", "sh", "-c",
            'REDISCLI_AUTH="$REDIS_PASSWORD" exec redis-cli -n 10 --json XINFO GROUPS stream.orders'))
        group = next(group for group in groups if group["name"] == "g1")
        result.update(lag=group["lag"], pending=group["pending"])
        # CPU percentages use Docker's convention: one fully busy core is 100%.
        stats = run("stats", "--no-stream", "--format", "{{json .}}")
        result["containers"] = [json.loads(line) for line in stats.splitlines() if line]
        return result

    with args.output.open("a", encoding="utf-8") as output:
        while True:
            started = time.monotonic()
            try:
                result = sample()
            except Exception as error:
                result = {"timestampMs": int(time.time() * 1000),
                          "error": f"{type(error).__name__}: {error}"}
            output.write(json.dumps(result, ensure_ascii=False) + "\n")
            output.flush()
            if args.stop.exists():
                break
            time.sleep(max(0, 5 - (time.monotonic() - started)))


if __name__ == "__main__":
    main()
