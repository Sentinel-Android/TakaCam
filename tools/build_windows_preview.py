"""Cross-build the runner; retain an existing verified virtual-camera bundle.

Usage: python3 tools/build_windows_preview.py PATH_TO_EXTRACTED_BUNDLE OUTPUT_DIR
The engine and Flutter assets must already be generated for windows-x64 debug.
For a native optimized Windows build, use flutter build windows --release.
"""
from pathlib import Path
import re
import shutil
import subprocess
import sys
import os

project = Path(__file__).resolve().parents[1]
original = Path(sys.argv[1]).resolve()
output = Path(sys.argv[2]).resolve()
bundle = output / 'bundle'
output.mkdir(parents=True, exist_ok=True)
shutil.copytree(original, bundle, dirs_exist_ok=True, copy_function=shutil.copyfile, ignore=shutil.ignore_patterns(".*"))
for obsolete in ['PhoneCamLink.exe', 'phonecam_link.exe']:
    (bundle / obsolete).unlink(missing_ok=True)
if (bundle / 'data/flutter_assets').is_dir():
    shutil.rmtree(bundle / 'data/flutter_assets')
ephemeral = Path(os.environ['FLUTTER_ROOT']) / 'bin/cache/artifacts/engine/windows-x64' if 'FLUTTER_ROOT' in os.environ else project/'windows/flutter/ephemeral'
wrapper = ephemeral / 'cpp_client_wrapper'
runner = project / 'windows/runner'
version = re.search(r'^version: (\d+)\.(\d+)\.(\d+)\+(\d+)$',
                    (project / 'pubspec.yaml').read_text(), re.M).groups()
definitions = ['-DNOMINMAX', '-DUNICODE', '-D_UNICODE', '-D_WIN32_WINNT=0x0A00', '-DWINVER=0x0A00']
definitions += [f'-DFLUTTER_VERSION_{key}={value}' for key, value in zip(
    ['MAJOR', 'MINOR', 'PATCH', 'BUILD'], version)]
subprocess.run(['x86_64-w64-mingw32-windres', '--preprocessor='+str(shutil.which('x86_64-w64-mingw32-gcc-posix') or 'x86_64-w64-mingw32-gcc'), '--preprocessor-arg=-E', '--preprocessor-arg=-xc', '--preprocessor-arg=-DRC_INVOKED', *definitions, '-I', str(runner),
                str(runner / 'Runner.rc'), '-O', 'coff', '-o', str(output / 'runner.o')], check=True)
# Older MinGW import libraries omit this inbox Windows 11 API.
(output / 'mfplat-extra.def').write_text('LIBRARY MFPlat.dll\nEXPORTS\nMFTEnum2\n')
subprocess.run(['x86_64-w64-mingw32-dlltool', '-d', str(output / 'mfplat-extra.def'),
                '-l', str(output / 'libmfplat-extra.a')], check=True)
sources = [runner / name for name in [
    'main.cpp', 'flutter_window.cpp', 'phonecam_client.cpp', 'utils.cpp', 'win32_window.cpp',
    'experimental/backend.cpp', 'experimental/phonecam_client.cpp', 'experimental/group_roster.cpp']]
sources += [wrapper / name for name in [
    'core_implementations.cc', 'standard_codec.cc', 'flutter_engine.cc', 'flutter_view_controller.cc']]
sources += [project / 'windows/flutter/generated_plugin_registrant.cc']
command = [shutil.which('x86_64-w64-mingw32-g++-posix') or 'x86_64-w64-mingw32-g++', '-std=c++17', '-O2', '-mwindows', '-municode',
           '-static-libgcc', '-static-libstdc++', *definitions,
           '-I' + str(project / 'windows'), '-I' + str(ephemeral), '-I' + str(wrapper / 'include')]
command += list(map(str, sources)) + [str(output / 'runner.o'), str(ephemeral / 'flutter_windows.dll.lib'),
    str(output / 'libmfplat-extra.a')]
command += ['-l' + name for name in ['dwmapi', 'ws2_32', 'mf', 'mfplat', 'mfuuid', 'd3d11', 'dxgi',
            'iphlpapi', 'wlanapi', 'strmiids', 'uuid', 'ole32', 'oleaut32', 'shell32', 'advapi32']]
command += ['-o', str(bundle / 'TakaCam.exe')]
subprocess.run(command, check=True)
shutil.copyfile(ephemeral / 'flutter_windows.dll', bundle / 'flutter_windows.dll')
shutil.copyfile(ephemeral / 'icudtl.dat', bundle / 'data/icudtl.dat')
shutil.copytree(project / 'build/windows_assets/flutter_assets', bundle / 'data/flutter_assets', dirs_exist_ok=True, copy_function=shutil.copyfile, ignore=shutil.ignore_patterns(".*"))
for name in ['README.md', 'BUILDING.md', 'PROTOCOL.md', 'EXPERIMENTAL.md', 'ADVANCED_MODE.md', 'CAMERA_CAPABILITIES.md', 'PC_PIPELINE_TIMING.md', 'PC_NV12_COPY_FIX.md'] + [p.name for p in project.glob('RELEASE_*.md')]:
    if (project / name).exists(): shutil.copyfile(project / name, bundle / name)
shutil.copyfile(runner / 'wifi_direct_host.ps1', bundle / 'wifi_direct_host.ps1')
print(bundle)
