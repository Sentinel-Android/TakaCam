"""Verify cross-built PE files and an extracted MSI payload against its bundle."""
from pathlib import Path
import hashlib,json,struct,sys,re
bundle,extracted,baseline=map(Path,sys.argv[1:4]);out=Path(sys.argv[4])
def sha(p):return hashlib.file_digest(p.open('rb'),'sha256').hexdigest()
def pe(p):
 b=p.read_bytes();assert b[:2]==b'MZ',p
 off=struct.unpack_from('<I',b,0x3c)[0];assert b[off:off+4]==b'PE\0\0',p
 machine,count,_,_,_,osz,flags=struct.unpack_from('<HHIIIHH',b,off+4);assert machine in [0x8664,0x14c],p
 opt=off+24;magic=struct.unpack_from('<H',b,opt)[0];assert magic in [0x10b,0x20b],p
 assert (machine==0x8664)==(magic==0x20b),p
 sections=[]
 for i in range(count):
  s=opt+osz+i*40;vs,va,rawsize,raw=struct.unpack_from('<IIII',b,s+8)
  assert raw+rawsize<=len(b),f'{p}: truncated section'
  sections.append((va,max(vs,rawsize),raw))
 def rva(r):
  for va,n,raw in sections:
   if va<=r<va+n:return raw+r-va
  raise ValueError(f'{p}: invalid RVA {r}')
 def cstr(n):return b[n:b.index(b'\0',n)].decode('ascii')
 imports=[];irva,isz=struct.unpack_from('<II',b,opt+(112 if magic==0x20b else 96)+8)
 if irva:
  n=rva(irva)
  while any(b[n:n+20]):
   _,_,_,name,_=struct.unpack_from('<IIIII',b,n);imports.append(cstr(rva(name)));n+=20
 version=None
 sig=struct.pack('<II',0xfeef04bd,0x10000);n=b.find(sig)
 if n>=0:
  ms,ls=struct.unpack_from('<II',b,n+8);version=[ms>>16,ms&65535,ls>>16,ls&65535]
 return {'bytes':len(b),'machine':'AMD64' if machine==0x8664 else 'I386','dll':bool(flags&0x2000),'imports':imports,'version':version,'sha256':sha(p)}
files={p.relative_to(bundle).as_posix():sha(p) for p in bundle.rglob('*') if p.is_file() and not any(x.startswith('.') for x in p.relative_to(bundle).parts)}
actual={p.relative_to(extracted).as_posix():sha(p) for p in extracted.rglob('*') if p.is_file()}
assert files==actual,'MSI payload differs from bundle'
pes={p.relative_to(bundle).as_posix():pe(p) for p in bundle.rglob('*') if p.suffix.lower() in ['.exe','.dll']}
version=re.search(r'^version: (\d+)\.(\d+)\.(\d+)\+(\d+)$',(Path(__file__).resolve().parents[1]/'pubspec.yaml').read_text(),re.M)
assert pes['TakaCam.exe']['version']==list(map(int,version.groups()))
for name in ['TakaCam.exe','flutter_windows.dll','PhoneCamSource.dll','PhoneCamVirtualCameraHost.exe']:
 assert pes[name]['machine']=='AMD64',name
assert pes['flutter_windows.dll']['bytes']==46622208
system={'mfsensorgroup.dll','psapi.dll','uiautomationcore.dll','oleacc.dll','winusb.dll','bcryptprimitives.dll','advapi32.dll','avrt.dll','bcrypt.dll','cfgmgr32.dll','comctl32.dll','comdlg32.dll','crypt32.dll','d3d11.dll','d3d9.dll','dcomp.dll','dbghelp.dll','dnsapi.dll','dwmapi.dll','dxgi.dll','gdi32.dll','imm32.dll','iphlpapi.dll','kernel32.dll','mf.dll','mfplat.dll','mfreadwrite.dll','mfuuid.dll','msvcrt.dll','ntdll.dll','ole32.dll','oleaut32.dll','opengl32.dll','powrprof.dll','propsys.dll','rpcrt4.dll','secur32.dll','setupapi.dll','shell32.dll','shlwapi.dll','ucrtbase.dll','user32.dll','userenv.dll','usp10.dll','version.dll','winhttp.dll','wininet.dll','winmm.dll','winspool.drv','wintrust.dll','wlanapi.dll','ws2_32.dll','wtsapi32.dll'}
# Runtime dependencies must be shipped unless supplied by Windows.
shipped={p.name.lower() for p in bundle.rglob('*') if p.is_file()};missing={}
for name,d in pes.items():
 bad=[n for n in d['imports'] if n.lower() not in shipped and n.lower() not in system and not n.lower().startswith(('api-ms-','ext-ms-'))]
 if bad:missing[name]=bad
assert not missing,missing
retained={}
for name in ['PhoneCamSource.dll','PhoneCamVirtualCameraHost.exe','libwinpthread-1.dll','libc++.dll','libunwind.dll']:
 assert sha(bundle/name)==sha(baseline/name),name
 retained[name]=sha(bundle/name)
report={'payload_files':len(files),'all_payload_hashes_match':True,'pe_integrity':pes,'retained_baseline_components':retained,'missing_non_system_imports':missing,'hardware_run':False,'build_kind':'Linux MinGW cross-built preview with matching Flutter debug engine'}
out.write_text(json.dumps(report,indent=2));print('Verified',len(files),'MSI payload files and',len(pes),'PE files')
