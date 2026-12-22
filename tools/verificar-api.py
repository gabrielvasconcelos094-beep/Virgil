#!/usr/bin/env python3
"""Procura, no código já compilado do Virgil, chamadas a APIs que não existem na versão mínima do Android (minSdk).

Os testes rodam na JVM do computador, que tem métodos que o aparelho pode não ter: sem esta conferência o erro só
aparece no telefone. Uso, depois de compilar (./gradlew assembleDebug): python3 tools/verificar-api.py
Cada linha é 'versão em que a API surgiu, API, classes que a usam'; as que ficam atrás de um teste de SDK_INT são normais.
"""
import re,subprocess,sys,glob,os,xml.etree.ElementTree as ET
from concurrent.futures import ThreadPoolExecutor
SDK=sorted(glob.glob(os.environ.get('ANDROID_HOME','/root/android-sdk')+'/platforms/android-*/data/api-versions.xml'))[-1]
MIN=28
api={}
for c in ET.parse(SDK).getroot().findall('class'):
    s=int(float(c.get('since','1').split('.')[0])); sup=[(e.get('name'),int(float(e.get('since',str(s))))) for e in c if e.tag in('extends','implements')]
    api[c.get('name')]=(s,sup,{(e.tag[0],e.get('name')):int(float(e.get('since',str(s)))) for e in c if e.tag in('method','field')})
def since(cls,k,seen=()):
    if cls not in api or cls in seen: return None
    s,sup,m=api[cls]
    best=max(s,m[k]) if k in m else None
    for n,ss in sup:
        r=since(n,k,seen+(cls,))
        if r is not None: r=max(r,ss,s); best=r if best is None else min(best,r)
    return best
roots=[d for d in glob.glob('*/build/intermediates/built_in_kotlinc/debug/**/classes',recursive=True)+glob.glob('*/*/build/intermediates/built_in_kotlinc/debug/**/classes',recursive=True)+glob.glob('*/*/build/classes/kotlin/main')+glob.glob('*/build/tmp/kotlin-classes/debug')+glob.glob('*/*/build/tmp/kotlin-classes/debug') if os.path.isdir(d)]
files=[f for r in roots for f in glob.glob(r+'/**/*.class',recursive=True)]
print(len(roots),'raízes',len(files),'classes',SDK)
env={k:v for k,v in os.environ.items() if k not in('JAVA_TOOL_OPTIONS','_JAVA_OPTIONS')}
def run(chunk): return subprocess.run(['javap','-p','-c']+chunk,capture_output=True,text=True,env=env).stdout
hits={}
with ThreadPoolExecutor(3) as ex:
    for out in ex.map(run,[files[i:i+250] for i in range(0,len(files),250)]):
        cur=''
        for l in out.splitlines():
            m=re.match(r'^\S.*\b(?:class|interface) ([\w.$]+)',l)
            if m: cur=m.group(1)
            m=re.search(r'// (Interface)?(Method|Field) ([\w/$]+)\.("?[\w$<>]+"?):(\S+)',l)
            if m:
                name=m.group(4).strip('"'); k=('m',name+m.group(5)) if m.group(2)=='Method' else ('f',name)
                s=since(m.group(3),k)
                known=m.group(3) in api
                if s is not None and s>MIN: hits.setdefault((m.group(3)+'.'+name,s),set()).add(cur)
                elif s is None and known and re.match(r'java/|javax/|android/',m.group(3)) and k[0]=='m' and k[1].split('(')[0]!='<clinit>': hits.setdefault((m.group(3)+'.'+k[1],'NÃO EXISTE'),set()).add(cur)
for (n,s),c in sorted(hits.items(),key=str): print(s,n,sorted({x.split('$')[0] for x in c})[:5])
