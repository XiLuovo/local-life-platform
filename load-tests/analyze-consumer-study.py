"""Summarize completed multi-consumer capacity runs without conflating gates."""
import argparse
import importlib.util
import json
from pathlib import Path
import matplotlib
matplotlib.use('Agg')
import matplotlib.pyplot as plt


def main():
    parser=argparse.ArgumentParser()
    parser.add_argument('--pattern',required=True)
    parser.add_argument('--output',required=True)
    args=parser.parse_args()
    root=Path(__file__).resolve().parent.parent/'docs'/'performance'
    spec=importlib.util.spec_from_file_location('capacity_analysis',Path(__file__).with_name('analyze-seckill-capacity-study.py'))
    module=importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    entries=[]
    for folder in sorted(root.glob(args.pattern)):
        if not (folder/'results.json').exists(): continue
        env=module.load_json(folder/'environment.json')
        results=module.load_json(folder/'results.json')
        for result in results if isinstance(results,list) else [results]:
            entries.append(module.inspect_run(folder,result,env))
    if not entries: raise SystemExit('No completed results')
    rows=[entry[0] for entry in entries]
    db_path=root/'capacity-study-20261129-db-waits.jsonl'
    db_samples=[json.loads(line) for line in db_path.read_text(encoding='utf8').splitlines()] if db_path.exists() else []
    for row,samples,started in entries:
        folder=root/row['rawDirectory']
        summary=module.load_json(folder/f"k6-capacity-{row['TargetRate']}.json")
        suffix=row['rawDirectory'].split('-raw-')[-1]
        db=[sample for sample in db_samples if 'values' in sample and suffix in sample.get('container','') and started<=sample['timestampMs']<=summary['derived']['completedAtMs']]
        row['dbActiveSamples']=len(db)
        if len(db)>=2:
            first,last=db[0],db[-1]
            elapsed=last['timestampMs']-first['timestampMs']
            waits=int(last['values']['Innodb_row_lock_waits'])-int(first['values']['Innodb_row_lock_waits'])
            waited=int(last['values']['Innodb_row_lock_time'])-int(first['values']['Innodb_row_lock_time'])
            row['dbLockWaitSampleSeconds']=round(elapsed/1000,2)
            row['dbRowLockWaitsDelta']=waits
            row['dbRowLockTimeDeltaMs']=waited
            row['dbAverageThreadsWaitingOnRowLocks']=round(waited/elapsed,3) if elapsed else None
            row['dbMeanRowLockWaitMs']=round(waited/waits,3) if waits else None
    (root/(args.output+'.json')).write_text(json.dumps(rows,indent=2,ensure_ascii=False),encoding='utf8')
    rates=sorted(set(row['TargetRate'] for row in rows))
    fig,axes=plt.subplots(2,len(rates),figsize=(max(10,5*len(rates)),8),squeeze=False,constrained_layout=True)
    fig.suptitle(f"Consumer capacity probes | {rows[0]['dockerCpus']} vCPU / {rows[0]['dockerMemoryBytes']/1024**3:.2f} GiB | 100% admission workload")
    colors={2:'#2563eb',3:'#d97706',4:'#7c3aed',5:'#db2777',6:'#059669'}
    for col,rate in enumerate(rates):
        selected=sorted([entry for entry in entries if entry[0]['TargetRate']==rate],key=lambda e:(e[0]['consumerConcurrency'],e[0]['rawDirectory']))
        axes[0,col].axhline(rate,ls='--',color='#94a3b8',label='Target input')
        for row,samples,started in selected:
            n=row['consumerConcurrency'];repeat='repeat' in row['rawDirectory']
            label=f"{n} consumers"+(' repeat' if repeat else '')
            color=colors.get(n)
            axes[0,col].scatter(n,row['ConsumerRateDuringLoad'],marker='D' if repeat else 'o',s=65,color=color,label=label)
            axes[1,col].plot([(sample['timestampMs']-started)/1000 for sample in samples],[sample['lag']+sample['pending'] for sample in samples],ls='--' if repeat else '-',color=color,label=label)
        axes[0,col].set(title=f'{rate} requests/s: sampled persistence',xlabel='Consumer threads',ylabel='Orders/s',ylim=(0,None),xlim=(1.5,6.5),xticks=[2,3,4,5,6])
        axes[1,col].set(title=f'{rate} requests/s: queue during load',xlabel='Seconds',ylabel='Stream lag + pending',ylim=(0,None))
        for axis in axes[:,col]:
            axis.grid(alpha=.2);axis.spines[['top','right']].set_visible(False);axis.legend(fontsize=8)
    fig.savefig(root/(args.output+'.png'),dpi=150);plt.close(fig)
    keys=('rawDirectory','consumerConcurrency','TargetRate','AchievedRate','ConsumerRateDuringLoad','OutstandingAtEnd','AcceptedP95Ms','lateQueueSlopePerSecond','Gate','Consistency')
    for row in rows: print(json.dumps({key:row[key] for key in keys},ensure_ascii=False))

if __name__=='__main__': main()
