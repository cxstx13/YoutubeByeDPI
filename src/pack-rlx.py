from pathlib import Path
import json
import hashlib, zipfile, os, struct, zlib, re
defaults_path = 'app/rlx/defaults.json'
labels = {
 'addresources/values/rlx-youtube/strings.xml': {
  b'>YouTube RLX<': b'>YouTube<'
 }
}
profile = json.loads(Path('cxstx.json').read_text())
if any(k.endswith(('_token','_password','_secret','_api_key')) for k in profile):
 raise ValueError('Private setting in preset')

# RlxDefaults applies each key once. Keep the Music profile unchanged.
def configure(data):
 config = json.loads(data)
 config['youtube'] = profile
 config['replaced']['youtube'] = {
  'settings_name': ['cxstx'],
  'patches_update_notice': ['stable']
 }
 return json.dumps(config,ensure_ascii=False,indent=2).encode()

sha=lambda b:hashlib.sha256(b).hexdigest()
base=Path(os.environ['TOOLS'])/'rlx.jar'
p=Path('work'); dst=Path('YouTubeByeDPI-1.0.0.mpp')
assert len(list((p/'combo').glob('*.dex')))==1
with zipfile.ZipFile(base) as orig,zipfile.ZipFile(p/'patch.jar') as kotlin,zipfile.ZipFile(dst,'w',zipfile.ZIP_DEFLATED,compresslevel=9) as out:
 for n in orig.namelist():
  if n=='classes.dex':continue
  data=orig.read(n)
  for old,new in labels.get(n,{}).items():
   assert old in data
   data=data.replace(old,new)
  if n==defaults_path: data=configure(data)
  if n=='META-INF/MANIFEST.MF':
   data=re.sub(br'(?m)^Description: .*?(?:\r\n [^\r\n]*)*\r\n',b'Description: YouTube with ByeDPI and preset preferences\r\n',data)
   data=data.replace(b'Name: RLX Patches',b'Name: YouTubeByeDPI').replace(b'Version: 2.6.0\r',b'Version: 1.0.0\r').replace(b'Patcher-Version: 2.8.2',b'Patcher-Version: 2.9.0')
   data=re.sub(br'(?m)^(?:Contact|Source|Website): [^\r\n]+\r?\n',b'',data)
   data=data.replace(b'Author: Ramik4',b'Author: cxstx')
   data=re.sub(br'Timestamp: [0-9]+',b'Timestamp: 1797110400000',data)
   assert b'Name: YouTubeByeDPI' in data and b'Version: 1.0.0' in data
  out.writestr(n,data)
 for n in kotlin.namelist():
  if n.endswith(('.class','.kotlin_module')):out.writestr(n,kotlin.read(n))
 out.write(p/'combo/classes.dex','classes.dex');out.write(p/'ext/classes.dex','extensions/cxstx-byedpi.mpe')
 for abi, machine in [('arm64-v8a',183),('armeabi-v7a',40)]:
  lib=(p/abi/'libbyedpi_hook.so').read_bytes()
  assert lib[:4]==b'\x7fELF' and int.from_bytes(lib[18:20],'little')==machine
  out.writestr(f'assets/cxstx/byedpi/{abi}/libbyedpi_hook.so',lib)
 for n in ['NOTICE','LICENSE','ShadowHook-LICENSE.txt','ByeDPI-LICENSE.txt']:out.write(n,'license/cxstx/'+n)
 out.writestr('license/cxstx/ORIGIN.txt','Unofficial derivative by cxstx. RLX 2.6.0 by Ramik4; Morphe patches; cxstx13/revanced-byedpi-patch. Local test, not official. See NOTICE, LICENSE, corresponding source and build instructions provided with this package.')
with zipfile.ZipFile(base) as orig,zipfile.ZipFile(dst) as z:
 assert not z.comment and len(set(z.namelist()))==len(z.namelist()) and z.testzip() is None
 assert json.loads(z.read(defaults_path))["youtube"] == profile
 for n in orig.namelist():
  if n in labels:
   for old,new in labels[n].items(): assert old not in z.read(n) and new in z.read(n)
  elif n not in ['META-INF/MANIFEST.MF','classes.dex',defaults_path]:assert orig.read(n)==z.read(n)
 for n in ['classes.dex','extensions/cxstx-byedpi.mpe']:
  d=z.read(n);assert hashlib.sha1(d[32:]).digest()==d[12:32] and zlib.adler32(d[12:])==int.from_bytes(d[8:12],'little')
  if n=='classes.dex':assert int.from_bytes(d[96:100],'little')==sum(int.from_bytes(t[96:100],'little') for t in [orig.read(n),(p/'kdex/classes.dex').read_bytes()])
  else:assert b'injectSettingsButton' not in d and b'ByeDpiPreference;' in d and b'showSettingsDialog' in d
print(dst,dst.stat().st_size,sha(dst.read_bytes()))
