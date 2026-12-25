#!/usr/bin/env python3
"""Verify/restore pinned scanner runtime.

The GGUF/mmproj are intentionally downloaded by the Android app, after an explicit
setup action. No document, camera image, or user data is sent to a model service.
"""
from pathlib import Path
import argparse,json,shutil,zipfile
from pinned_download import scanner_archive, digest
ROOT=Path(__file__).resolve().parents[1]
def main():
 argparse.ArgumentParser(description=__doc__).parse_args();lock=json.loads((ROOT/'scanner-runtime.lock.json').read_text())
 for artifact in lock['artifacts']:
  missing=any(not (ROOT/f['path']).is_file() or digest(ROOT/f['path'])!=f['sha256'] for f in artifact['files'])
  if not missing:continue
  path=scanner_archive(ROOT,artifact)
  if path.suffix=='.aar':
   with zipfile.ZipFile(path) as z:
    for f in artifact['files']:
     dest=ROOT/f['path'];dest.parent.mkdir(parents=True,exist_ok=True);dest.write_bytes(z.read('classes.jar' if dest.suffix=='.jar' else 'jni/arm64-v8a/'+dest.name))
  else:shutil.copyfile(path,ROOT/artifact['files'][0]['path'])
 for f in lock['files']+[f for a in lock['artifacts'] for f in a['files']]:
  path=ROOT/f['path']
  if not path.is_file() or path.stat().st_size!=f['bytes'] or digest(path)!=f['sha256']:raise SystemExit('Scanner runtime mismatch: '+f['path']+'; restore the pinned dependency')
 print('Pinned scanner assets and runtime verified')
if __name__=='__main__':main()
