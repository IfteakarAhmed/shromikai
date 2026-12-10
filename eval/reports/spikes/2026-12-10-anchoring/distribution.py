import json,collections,sys
raw={}
for f in sys.argv[1:]: raw.update(json.load(open(f)))
rows=[]
for cid,run in raw.items():
    cl={c['id']:c for c in run['clauses']}
    for f in run['findings']:
        if f['verification']!='VERIFIED' or f['source']=='RULE_ENGINE': continue
        for c in f['citations']:
            best=None
            for i in f['clauseIds']:
                for r in (cl[i]['retrieved'] or []):
                    if r['key']==c['key']:
                        rec=(r['origin'],r['searchPosition'])
                        if best is None or (rec[0]=='SEARCH' and (best[0]!='SEARCH' or rec[1]<best[1])): best=rec
            rows.append((cid,f['id'],f['kind'],c['key'],best))
cnt=collections.Counter()
for r in rows:
    b=r[4]; cnt[(r[2],'NONE' if b is None else (b[0] if b[0]!='SEARCH' else 'SEARCH@%d'%b[1]))]+=1
for k,v in sorted(cnt.items()): print(v,k)
print('LLM VERIFIED citations total',len(rows))
print('SEARCH position<=5:',sum(1 for r in rows if r[4] and r[4][0]=='SEARCH' and r[4][1]<=5),'TOPIC_MAP only:',sum(1 for r in rows if r[4] and r[4][0]=='TOPIC_MAP'),'GRAPH:',sum(1 for r in rows if r[4] and r[4][0]=='GRAPH'),'absent:',sum(1 for r in rows if r[4] is None))
