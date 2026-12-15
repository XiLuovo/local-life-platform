"""Exercise real payment HTTP -> Outbox -> Kafka -> two MySQL projections.

Uses a unique disposable Compose project. Unpaid orders are SQL fixtures; the
measured path begins at the authenticated mock payment API, not order creation.
The third stage pauses the broker for 10 seconds under payment load.
"""
import argparse
import json
import os
import subprocess
import time
import urllib.request
import uuid
from contextlib import ExitStack
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('--image', required=True)
    args = parser.parse_args()
    run_id = uuid.uuid4().hex[:12]
    project = f'local-life-events-capacity-{run_id}'
    output = ROOT / 'docs' / 'performance' / f'kafka-capacity-raw-{run_id}'
    output.mkdir(parents=True)
    override = output / 'compose.yml'
    override.write_text('services:\n  app:\n    image: ' + json.dumps(args.image) + '\n', encoding='utf-8')
    compose = ['docker', 'compose', '-p', project,
               '-f', str(ROOT / 'docker-compose.yml'),
               '-f', str(ROOT / 'load-tests/docker-compose.load.yml'), '-f', str(override)]
    env = dict(os.environ, APP_PORT='0', MANAGEMENT_PORT='0', MYSQL_PORT='0',
               REDIS_PORT='0', KAFKA_PORT='0', SKY_PAY_MOCK_ENABLED='true',
               SKY_AUTH_FIXED_LOGIN_CODE='123456',
               MYSQL_ROOT_PASSWORD='capacity-test-root', MYSQL_PASSWORD='capacity-test-app',
               REDIS_PASSWORD='capacity-test-redis', MYSQL_DATABASE='sky_take_out', MYSQL_USER='sky',
               SKY_ORDER_EVENTS_ENABLED='true', SKY_ORDER_EVENTS_PUBLISHER_ENABLED='true',
               K6_RESULTS_DIR='./docs/performance/' + output.name)
    for script in ('run-order-events-capacity.py', 'order-events-capacity.js'):
        (output/script).write_bytes((ROOT/'load-tests'/script).read_bytes())

    def command(*parts, stdin=None, timeout=180):
        return subprocess.check_output([*compose, *parts], input=stdin, text=True,
            encoding='utf-8', env=env, cwd=ROOT, stderr=log, timeout=timeout).strip()

    def sql(statement):
        return command('exec', '-T', 'mysql', 'sh', '-c',
            'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" exec mysql -uroot "$MYSQL_DATABASE" -N -B',
            stdin=statement)

    def http(path, payload=None):
        body = json.dumps(payload).encode() if payload is not None else None
        request = urllib.request.Request(base + path, data=body,
            headers={'Content-Type': 'application/json'}, method='POST' if body is not None else 'GET')
        with urllib.request.urlopen(request, timeout=5) as response:
            return json.load(response)

    def state():
        row = sql('SELECT '
            '(SELECT COUNT(*) FROM orders WHERE pay_status=1),'
            '(SELECT COUNT(*) FROM order_event_outbox),'
            '(SELECT COUNT(*) FROM order_event_outbox WHERE published_at IS NULL),'
            '(SELECT COUNT(*) FROM merchant_notification),'
            '(SELECT COUNT(*) FROM order_event_receipt),'
            '(SELECT COALESCE(SUM(paid_order_count),0) FROM order_payment_daily_stat),'
            '(SELECT COALESCE(SUM(paid_amount),0) FROM order_payment_daily_stat);')
        paid, outbox, pending, notices, receipts, stats, amount = row.split('\t')
        return dict(timestampMs=int(time.time()*1000), paid=int(paid), outbox=int(outbox),
                    pending=int(pending), notices=int(notices), receipts=int(receipts),
                    statistics=int(stats), amount=amount)

    paused = False
    summaries = []
    with ExitStack() as cleanup:
        log = cleanup.enter_context((output / 'run.log').open('w', encoding='utf-8'))
        cleanup.callback(command, 'down', '-v', '--remove-orphans')
        command('up', '-d', '--no-build', 'mysql', 'redis', 'app')
        app_port = command('port', 'app', '8080').splitlines()[0].rsplit(':', 1)[1]
        base = f'http://127.0.0.1:{app_port}'
        for _ in range(90):
            try:
                if http('/user/store-type/list')['code'] == 1:
                    break
            except Exception:
                pass
            time.sleep(2)
        else:
            raise RuntimeError('Application did not start')
        http('/user/user/code?phone=13908000001', {})
        user = http('/user/user/login', {'phone': '13908000001', 'code': '123456'})['data']
        user_id = int(user['id'])
        del user  # Never persist credentials or tokens.
        info = json.loads(subprocess.check_output(['docker', 'info', '--format', '{{json .}}'], text=True))
        (output/'environment.json').write_text(json.dumps(dict(project=project, image=args.image,
            dockerCpus=info['NCPU'], dockerMemoryBytes=info['MemTotal'],
            appImageId=command('images', '-q', 'app'),
            fixture='unpaid SQL orders; authenticated mock payment HTTP is measured'), indent=2))
        expected_total = 0
        for index, (rate, seconds, outage) in enumerate(((20, 30, False), (60, 30, False), (20, 30, True))):
            name = 'outage' if outage else f'rate-{rate}'
            prefix = f'capacity{run_id}{index}-'
            expected = rate * seconds
            rows = [f"('{prefix}{i}',1,{user_id},1,NOW(),1,0,18.00)" for i in range(expected)]
            sql('INSERT INTO orders (number,status,user_id,address_book_id,order_time,pay_method,pay_status,amount) VALUES '
                + ','.join(rows) + ';')
            expected_total += expected
            k6_command = [*compose, 'run', '--rm', '--no-deps', '-e', f'RATE={rate}',
                '-e', f'SECONDS={seconds}', '-e', f'ORDER_PREFIX={prefix}',
                '-e', f'SUMMARY_PATH=/results/{name}.json', 'k6', 'run', '--quiet',
                '/scripts/order-events-capacity.js']
            process = subprocess.Popen(k6_command, cwd=ROOT, env=env, stdout=log, stderr=log)
            stage_start = time.monotonic()
            observations = []
            outage_events = []
            with ExitStack() as stage, (output/f'{name}-samples.jsonl').open('w') as samples:
                while process.poll() is None:
                    elapsed = time.monotonic() - stage_start
                    if outage and 8 <= elapsed < 18 and not paused:
                        command('pause', 'kafka')
                        stage.callback(command, 'unpause', 'kafka')
                        paused = True
                        outage_events.append(dict(action='pause', timestampMs=int(time.time()*1000)))
                    if paused and elapsed >= 18:
                        stage.close()
                        paused = False
                        outage_events.append(dict(action='unpause', timestampMs=int(time.time()*1000)))
                    snapshot = state()
                    snapshot['brokerPaused'] = paused
                    observations.append(snapshot)
                    samples.write(json.dumps(snapshot)+'\n')
                    samples.flush()
                    time.sleep(2)
                if paused:
                    stage.close()
                    paused = False
                    outage_events.append(dict(action='unpause', timestampMs=int(time.time()*1000)))
                if process.returncode:
                    raise RuntimeError(f'k6 {name} failed: {process.returncode}')
                snapshot = state()
                outstanding = snapshot['pending']
                drain_start = time.monotonic()
                while True:
                    snapshot = state()
                    observations.append(snapshot)
                    samples.write(json.dumps(snapshot)+'\n')
                    samples.flush()
                    if (snapshot['pending'] == 0 and snapshot['paid'] == expected_total
                            and snapshot['outbox'] == expected_total and snapshot['notices'] == expected_total
                            and snapshot['receipts'] == 2*expected_total and snapshot['statistics'] == expected_total):
                        break
                    if time.monotonic() - drain_start > 180:
                        raise RuntimeError(f'Projections did not drain: {snapshot}')
                    time.sleep(2)
            if snapshot['amount'] != f'{18*expected_total:.2f}':
                raise RuntimeError(f'{name} payment amount mismatch: {snapshot}')
            result = json.loads((output/f'{name}.json').read_text())
            if result['success'] != expected or result['errors'] != 0 or result['dropped'] != 0:
                raise RuntimeError(f'{name} payment counts mismatch: {result}')
            result.update(stage=name, expectedTotal=expected_total, outboxPendingAfterRun=outstanding,
                maxOutboxPending=max(s['pending'] for s in observations),
                extraDrainSeconds=round(time.monotonic()-drain_start, 2),
                outageEvents=outage_events, consistency='PASS', finalState=snapshot)
            if outage:
                during_outage = [s for s in observations if s.get('brokerPaused')]
                if not during_outage or during_outage[-1]['paid'] <= during_outage[0]['paid']:
                    raise RuntimeError(f'No payment progress while Kafka was paused: {during_outage}')
            for group in ('order-paid-notifications', 'order-paid-payment-statistics'):
                offsets = command('exec', '-T', 'kafka', 'kafka-consumer-groups',
                    '--bootstrap-server', 'kafka:29092', '--describe', '--group', group)
                (output/f'{name}-{group}-offsets.txt').write_text(offsets)
                records = [line.split() for line in offsets.splitlines() if line.split()[:1] == [group]]
                if not records or any(len(row) < 6 or row[5] != '0' for row in records):
                    raise RuntimeError(f'{name} missing or nonzero consumer lag for {group}: {offsets}')
            for topic in ('order.paid.v1.notifications.DLT', 'order.paid.v1.payment-statistics.DLT'):
                offsets = command('exec', '-T', 'kafka', 'kafka-run-class',
                    'kafka.tools.GetOffsetShell', '--broker-list', 'kafka:29092', '--topic', topic, '--time', '-1')
                (output/f'{name}-{topic}-offsets.txt').write_text(offsets)
                partitions = [line.split(':') for line in offsets.splitlines() if line.strip()]
                if not partitions or any(len(row) != 3 or row[0] != topic or row[2] != '0' for row in partitions):
                    raise RuntimeError(f'{name} missing or nonzero dead-letter offsets for {topic}: {offsets}')
            summaries.append(result)
            (output/'results.json').write_text(json.dumps(summaries, indent=2))
            print(f'{name}: success={expected}, max_outbox={result["maxOutboxPending"]}, '
                  f'additional_drain={result["extraDrainSeconds"]}s, consistency=PASS', flush=True)
        sql_digest = sql('SELECT LEFT(DIGEST_TEXT,180),COUNT_STAR,ROUND(AVG_TIMER_WAIT/1000000000,3),'
            'ROUND(SUM_TIMER_WAIT/1000000000000,2) FROM performance_schema.events_statements_summary_by_digest '
            'WHERE SCHEMA_NAME=DATABASE() ORDER BY SUM_TIMER_WAIT DESC LIMIT 15;')
        (output/'sql-digests.tsv').write_text(sql_digest)
        print(f'Results: {output}', flush=True)


if __name__ == '__main__':
    main()
