"""Inspect APK identity, signature continuity, ZIP and native library integrity."""
from pathlib import Path
import hashlib,json,os,re,struct,subprocess,sys,zipfile
apk,baseline,out=map(Path,sys.argv[1:4]);sdk=Path(os.environ['ANDROID_SDK_ROOT'])/'build-tools/36.0.0'
version=re.search(r'^version: ([0-9.]+)\+(\d+)$',(Path(__file__).resolve().parents[1]/'pubspec.yaml').read_text(),re.M)
def run(*args):return subprocess.run(list(map(str,args)),check=True,text=True,capture_output=True).stdout
def signer(p):
 text=run(sdk/'apksigner','verify','--verbose','--print-certs',p)
 return re.search(r'Signer #1 certificate SHA-256 digest: (\w+)',text)[1],text
sig,details=signer(apk);old,_=signer(baseline);assert sig==old
badging=run(sdk/'aapt','dump','badging',apk)
assert f"versionCode='{version[2]}'" in badging and f"versionName='{version[1]}'" in badging
alignment=run(sdk/'zipalign','-c','-P','16','-v','4',apk)
libs=[]
with zipfile.ZipFile(apk) as z,zipfile.ZipFile(baseline) as old:
 assert z.testzip() is None
 for name in z.namelist():
  if not name.endswith('.so'):continue
  b=z.read(name);assert b[:4]==b'\x7fELF' and b[5]==1,name
  bits=64 if b[4]==2 else 32
  if bits==64:
   phoff,shoff=struct.unpack_from('<QQ',b,32);phent,phnum,shent,shnum=struct.unpack_from('<HHHH',b,54)
  else:
   phoff,shoff=struct.unpack_from('<II',b,28);phent,phnum,shent,shnum=struct.unpack_from('<HHHH',b,42)
  assert phoff+phent*phnum<=len(b) and shoff+shent*shnum<=len(b),name
  for i in range(shnum):
   n=shoff+i*shent;stype=struct.unpack_from('<I',b,n+4)[0]
   offset,size=struct.unpack_from('<QQ' if bits==64 else '<II',b,n+(24 if bits==64 else 16))
   if stype!=8:assert offset+size<=len(b),f'{name}: truncated section'
  aligns=[]
  for i in range(phnum):
   fields=struct.unpack_from('<IIQQQQQQ' if bits==64 else '<IIIIIIII',b,phoff+i*phent)
   if bits==64:typ,flags,offset,va,pa,size,mem,align=fields
   else:typ,offset,va,pa,size,mem,flags,align=fields
   assert offset+size<=len(b),name
   if typ==1:
    aligns.append(align);assert offset%align==va%align,name
    if bits==64:assert align>=16384,name
  same=b==old.read(name) if name.endswith('libflutter.so') else None
  if same is not None:assert same,f'{name}: engine differs from verified baseline'
  libs.append({'path':name,'bytes':len(b),'bits':bits,'sha256':hashlib.sha256(b).hexdigest(),'load_alignments':aligns,'all_sections_in_bounds':True,'flutter_engine_matches_baseline':same})
assert len(libs)==6
report={'versionName':version[1],'versionCode':int(version[2]),'bytes':apk.stat().st_size,'sha256':hashlib.file_digest(apk.open('rb'),'sha256').hexdigest(),'signature_matches_baseline':True,'signer_sha256':sig,'signature_verification':details,'zip_crc':'passed','native_zip_alignment':'16 KB passed','native_libraries':libs,'hardware_run':False}
out.write_text(json.dumps(report,indent=2));print('APK identity, signature, CRC, 16 KB alignment and all six native libraries verified')
