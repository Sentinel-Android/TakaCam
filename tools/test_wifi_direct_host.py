"""Compile and test the exact CLR bridge embedded in the Windows host helper."""
from pathlib import Path
import re
import subprocess
import tempfile

root = Path(__file__).resolve().parents[1]
script = (root / 'windows/runner/wifi_direct_host.ps1').read_text()
code = re.search(r"Add-Type -TypeDefinition @'\n(.*?)\n'@", script, re.S).group(1)
with tempfile.TemporaryDirectory(prefix='phonecam-host-test-') as directory:
    folder = Path(directory)
    source = folder / 'SessionKeeper.cs'
    source.write_text(code)
    library = folder / 'SessionKeeper.dll'
    exe = folder / 'SessionKeeperTests.exe'
    subprocess.run(['mcs', '-langversion:5', '-target:library', '-out:' + str(library), str(source)], check=True)
    subprocess.run(['mcs', '-r:' + str(library), '-out:' + str(exe), str(root / 'tools/tests/session_keeper_tests.cs')], check=True)
    subprocess.run(['mono', str(exe)], check=True)
