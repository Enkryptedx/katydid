#!/usr/bin/env python3
"""Robust summary of soak CSVs (tolerates the split rows the first harness wrote)."""
import sys,glob,os
def rows(path):
    out=[]
    for line in open(path).read().splitlines()[1:]:
        p=line.split(',')
        if len(p)>=11 and p[0].isdigit() and p[1].isdigit() and int(p[1])>0: out.append(p)
    return out
def mb(p,i): return int(p[i])//1024
for path in sorted(glob.glob(os.path.join(sys.argv[1],'*.csv'))):
    r=rows(path); name=os.path.basename(path)[:-4]
    if not r: print(f"{name}: no samples"); continue
    f,l=r[0],r[-1]
    five=[p for p in r if int(p[0])>=300]
    peak=max(mb(p,1) for p in r); peakn=max(mb(p,3) for p in r)
    dead='DEAD' in open(path).read()
    s=(f"{name}: {len(r)} samples / {int(l[0])//60} min | total {mb(f,1)}->{mb(l,1)} MB (peak {peak}) | native {mb(f,3)}->{mb(l,3)} (peak {peakn}) "
       f"| java {mb(f,2)}->{mb(l,2)} | threads {f[9]}->{l[9]} | fds {f[10]}->{l[10]}")
    if five: s+=f" | after 5 min: {mb(five[0],1)}->{mb(l,1)} MB"
    if dead: s+=" | PROCESS DIED"
    print(s)
