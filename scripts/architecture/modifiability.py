"""Exercise a strategy substitution in a disposable copy of the actual Agent."""
from pathlib import Path
from tempfile import TemporaryDirectory
import shutil, subprocess, sys, difflib, json, hashlib
import xml.etree.ElementTree as ET

root = Path(__file__).resolve().parents[2]
out = root/'backend/target'
out.mkdir(exist_ok=True, parents=True)
probe = """
from app.llm.provider import LlmProvider
from unittest.mock import patch
import sys
p=LlmProvider()
for n in (0,3999,4000,4001,12000,24000):
    text=('A'*max(0,n-4)+'STOP')[:n]
    with patch.object(p,'complete',return_value=None) as call:
        p.analyze_mail(subject='test',sender='a@example.test',content=text,categories=[])
        body=call.call_args.args[0][1]['content'].split('正文：\\n',1)[1]
        if n<=4000:
            assert body==text
        elif sys.argv[1]=='candidate':
            assert body==text[:2000]+'...'+text[-2000:]
        else:
            assert body==text[:4000]+'...'
        print(n,len(body),body.endswith('STOP'))
"""
with TemporaryDirectory() as folder:
    work=Path(folder)
    for name in ['app','tests']:
        shutil.copytree(root/'agent'/name,work/name,ignore=shutil.ignore_patterns('__pycache__'))
    target=work/'app/llm/provider.py'
    before=target.read_text('utf8')
    new=before.replace('def _clip(','''def _analysis_window(text: str) -> str:
    text = text or ""
    return text if len(text) <= 4000 else text[:2000] + "..." + text[-2000:]


def _clip(''',1).replace('_clip(content, 4000)','_analysis_window(content)',1)
    delta=''.join(difflib.unified_diff(before.splitlines(True),new.splitlines(True),
                  'a/agent/app/llm/provider.py','b/agent/app/llm/provider.py'))
    assert new!=before
    results={}
    for name in ['baseline','candidate']:
        if name=='candidate':
            target.write_text(new,encoding='utf8',newline='\n')
        subprocess.run([sys.executable,'-B','-m','pytest','-q','-p','no:cacheprovider','--junitxml=cases.xml','tests'],cwd=work,check=True)
        cases=ET.parse(work/'cases.xml').findall('.//testcase')
        assert cases and all(not list(c) for c in cases)
        checks=subprocess.check_output([sys.executable,'-B','-c',probe,name],cwd=work,text=True)
        results[name]=dict(passed=len(cases),cases=sorted(c.get('classname')+'.'+c.get('name') for c in cases),
                           probes=checks.splitlines(),sha256=hashlib.sha256(target.read_text('utf8').encode()).hexdigest())
        print(name,len(cases),checks)
    assert results['baseline']['cases']==results['candidate']['cases']
    results['patch']=delta
    (out/'modifiability.json').write_text(json.dumps(results,ensure_ascii=False,indent=2)+'\n',encoding='utf8',newline='\n')
