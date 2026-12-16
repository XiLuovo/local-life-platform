"""Analyze interleaved short probes and sustained validation from raw artifacts."""
import argparse
import importlib.util
import json
import math
import statistics
from pathlib import Path
import matplotlib
matplotlib.use('Agg')
import matplotlib.pyplot as plt


def duration_seconds(value):
    return int(value[:-1]) * (60 if value.endswith('m') else 1)


def main():
    parser=argparse.ArgumentParser()
    parser.add_argument('--pattern',required=True)
    parser.add_argument('--output',required=True)
    args=parser.parse_args()
    root=Path(__file__).resolve().parent.parent/'docs'/'performance'
    spec=importlib.util.spec_from_file_location('capacity',Path(__file__).with_name('analyze-seckill-capacity-study.py'))
    mod=importlib.util.module_from_spec(spec);spec.loader.exec_module(mod)
    entries=[]
    for folder in root.glob(args.pattern):
        if not (folder/'results.json').exists(): continue
        env=mod.load_json(folder/'environment.json')
        results=mod.load_json(folder/'results.json')
        for result in results if isinstance(results,list) else [results]:
            row,samples,started=mod.inspect_run(folder,result,env)
            summary=mod.load_json(folder/f"k6-capacity-{row['TargetRate']}.json")
            completed=summary['derived']['completedAtMs']
            windows=[]
            for minute in range(math.ceil((completed-started)/60000)):
                selected=[s for s in samples if started+minute*60000<=s['timestampMs']<min(completed+1,started+(minute+1)*60000)]
                if not selected: continue
                queues=[s['lag']+s['pending'] for s in selected]
                windows.append(dict(minute=minute+1,sampleCount=len(selected),queueFirst=queues[0],queueLast=queues[-1],queueMin=min(queues),queueMax=max(queues),queueMean=round(statistics.mean(queues),2),queueSlope=mod.slope(selected)))
            warmup=mod.load_json(folder/'k6-warmup.json')
            row.update(expectedRequests=row['TargetRate']*duration_seconds(row['duration']),duplicateResponses=summary['outcomes']['duplicate'],unexpectedResponses=summary['outcomes']['unexpected'],startedAtMs=started,completedAtMs=completed,warmupRate=env.get('warmupRate'),warmupDuration=env.get('warmupDuration'),warmupAccepted=warmup['outcomes']['accepted'],warmupDropped=warmup['derived']['droppedIterations'],rateOrder=env['rates'],minuteWindows=windows)
            entries.append((row,samples,started))
    entries.sort(key=lambda entry:entry[0]['startedAtMs'])
    if not entries: raise SystemExit('No completed runs')
    rows=[e[0] for e in entries]
    (root/(args.output+'.json')).write_text(json.dumps(rows,indent=2,ensure_ascii=False),encoding='utf8')
    panels=sorted({(duration_seconds(r['duration']),r['TargetRate']) for r in rows})
    columns=min(2,len(panels));nrows=math.ceil(len(panels)/columns)
    fig,axes=plt.subplots(nrows,columns,figsize=(7*columns,4.6*nrows),squeeze=False,constrained_layout=True)
    fig.suptitle('Interleaved consumer validation | 4 vCPU / 3.82 GiB | warmup 200/s for 60s')
    colors={2:'#2563eb',3:'#d97706',4:'#7c3aed',6:'#059669'}
    for ax,(seconds,rate) in zip(axes.flat,panels):
        selected=[e for e in entries if duration_seconds(e[0]['duration'])==seconds and e[0]['TargetRate']==rate]
        counters={}
        for row,samples,started in selected:
            n=row['consumerConcurrency'];counters[n]=counters.get(n,0)+1
            label=f'{n} consumers, run {counters[n]}'
            ax.plot([(s['timestampMs']-started)/1000 for s in samples],[s['lag']+s['pending'] for s in samples],color=colors.get(n),ls='-' if counters[n]==1 else '--',label=label,linewidth=1.4)
        ax.set(title=f'{rate} requests/s for {seconds}s',xlabel='Seconds during requests',ylabel='Stream lag + pending',ylim=(0,None))
        ax.grid(alpha=.2);ax.spines[['top','right']].set_visible(False);ax.legend(fontsize=9)
    for ax in list(axes.flat)[len(panels):]:ax.set_visible(False)
    fig.savefig(root/(args.output+'.png'),dpi=150);plt.close(fig)
    keys=('rawDirectory','consumerConcurrency','duration','TargetRate','AchievedRate','ConsumerRateDuringLoad','OutstandingAtEnd','MaxLag','activeQueueLast','lateQueueSlopePerSecond','Gate','Consistency')
    for row in rows:print(json.dumps({k:row[k] for k in keys},ensure_ascii=False))

if __name__=='__main__':main()
