import json,re,sys,collections
base='/Users/ifteakarahmed/shromikai/'
sp='/private/tmp/claude-501/s/167056603693/scratchpad/'
K=5   # pre-registered: SEARCH position <= 5 (the M-15 hit@5 cut)
def norm(s): return ''.join(str('০১২৩৪৫৬৭৮৯'.index(c)) if c in '০১২৩৪৫৬৭৮৯' else c for c in s)
def lbl(s):
    m=re.search(r'(\d+)[^\d]*$',norm(s).strip()); return m.group(1) if m else s
def gold(cid):
    txt=open(base+f'eval/labels/{cid}.yaml').read()
    risks=txt.split('\nrisks:')[1].split('\nobligations:')[0]; out=[]
    for blk in re.split(r'\n  - id: ',risks)[1:]:
        g={'id':blk.split('\n')[0].strip()}
        g['labels']=[norm(x) for x in re.findall(r'"([^"]+)"',re.search(r'clauseLabels: \[(.*?)\]',blk).group(1))]
        g['type']=re.search(r'clauseType: (\w+)',blk).group(1)
        g['side']=re.search(r'side: (\w+)',blk).group(1)
        g['kind']=re.search(r'kind: (\w+)',blk).group(1)
        g['acc']=re.findall(r'"([^"]+)"',re.search(r'acceptableSectionKeys: \[(.*?)\]',blk).group(1))
        g['req']=re.search(r'requiresCitation: (\w+)',blk).group(1)=='true'
        out.append(g)
    return out
raw={}
for f in sys.argv[1:]: raw.update(json.load(open(f)))
# anchoring per citation
def anchored(f,key,clauses):
    best=None
    for cid in f['clauseIds']:
        cl=clauses.get(cid)
        for r in (cl['retrieved'] or []) if cl else []:
            if r['key']==key:
                rec=(r['origin'],r['searchPosition'],r['vectorRank'],r['textRank'])
                if best is None or (rec[0]=='SEARCH' and (best[0]!='SEARCH' or rec[1]<best[1])): best=rec
    ok = best is not None and best[0]=='SEARCH' and best[1]<=K
    return ok,best
def demoted(f,clauses):
    details=[]; keep=False
    for c in f['citations']:
        origin='RULE' if f['source']=='RULE_ENGINE' else 'LLM'
        if origin!='LLM':
            keep=True; details.append((c['key'],c['origin'],'bypass')); continue
        ok,best=anchored(f,c['key'],clauses)
        details.append((c['key'],'LLM',best)); keep|=ok
    return (not keep) and bool(f['citations']),details
rows=[];m11=[]
for cid,run in raw.items():
    if run['status']!='ANALYSED': print('NOT ANALYSED',cid,run['status'],run['failure']); continue
    clauses={c['id']:c for c in run['clauses']}
    G=gold(cid); taken=set(); match={}
    fs=sorted(run['findings'],key=lambda f:0)  # confidence not exported; order matches below
    for f in run['findings']:
        fl={lbl(x) for x in f['clauseLabels']}
        for g in G:
            if g['id'] in taken or f['clauseType']!=g['type']: continue
            if not (fl&set(g['labels'])): continue
            if g['side'] not in ('BOTH','WORKER'): continue
            if g['req'] and not (f['verification']=='VERIFIED' and {c['key'] for c in f['citations']}&set(g['acc'])): continue
            match[g['id']]=f; taken.add(g['id']); break
    mf={f['id']:g for g_id,f in match.items() for g in [next(x for x in G if x['id']==g_id)]}
    for f in run['findings']:
        if f['verification']!='VERIFIED': continue
        d,det=demoted(f,clauses)
        rows.append((cid,f,d,det,mf.get(f['id'])))
    for g in G:
        if g['acc']: continue
        f=match.get(g['id'])
        if f is None: continue
        d,det=demoted(f,clauses) if f['verification']=='VERIFIED' else (False,[])
        m11.append((cid,g['id'],g['type'],f['id'],f['verification'],[c['key'] for c in f['citations']],d,det))
print('== M-11 cases (replay)')
for r in m11: print(r[0],r[1],r[2],r[3],r[4],r[5],'DEMOTED' if r[6] else '-',r[7])
v=[r for r in m11 if r[4]=='VERIFIED']
print('verified empty-key matched:',len(v),'demoted:',sum(r[6] for r in v))
tot=len(m11); abst_before=sum(1 for r in m11 if r[4]=='UNCERTAIN')
abst_after=abst_before+sum(r[6] for r in v)
print('M-11 over all:',abst_before,'of',tot,'->',abst_after,'of',tot)
ex=[r for r in m11 if not (r[0]=='syn-en-01' and r[1]=='G2')]
print('M-11 excl. 148 wage case (en-01 G2):',sum(1 for r in ex if r[4]=='UNCERTAIN'),'of',len(ex),'->',sum(1 for r in ex if r[4]=='UNCERTAIN' or r[6]),'of',len(ex))
print('== VERIFIED CONFLICT findings')
c=[r for r in rows if r[1]['kind']=='CONFLICT']
print('count',len(c),'rule-engine',sum(1 for r in c if r[1]['source']=='RULE_ENGINE'),'llm',sum(1 for r in c if r[1]['source']!='RULE_ENGINE'))
dem=[r for r in c if r[2]]
print('demoted',len(dem))
for r in dem: print('  ',r[0],r[1]['id'],r[1]['clauseType'],'matched gold:',bool(r[4]),r[3])
print('== all VERIFIED findings by kind:',collections.Counter(r[1]['kind'] for r in rows), 'demoted by kind:',collections.Counter(r[1]['kind'] for r in rows if r[2]))
print('== detail of the 5 verified empty-key cases')
for r in v: print(r[0],r[1],r[7])
