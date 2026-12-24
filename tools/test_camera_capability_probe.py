#!/usr/bin/env python3
"""Compile and run the portable diagnostic core tests with JDK 11+, without Android stubs."""
from pathlib import Path
import shutil
import subprocess
import tempfile


def main():
    root = Path(__file__).resolve().parents[1]
    java = shutil.which("java")
    if not java:
        raise SystemExit("JDK 11+ is required (java with the jdk.compiler module).")
    package = root / "android/app/src/main/java/com/adityavarma/phonecam_link"
    sources = [package / "CameraDiagnosticFailure.java", package / "CameraCapabilityProbe.java",
               root / "tools/tests/CameraCapabilityProbeTest.java"]
    with tempfile.TemporaryDirectory(prefix="phonecam-metadata-test-") as output:
        subprocess.run([java, "com.sun.tools.javac.Main", "--release", "11", "-Xlint:all", "-Werror",
                        "-d", output, *map(str, sources)], check=True)
        subprocess.run([java, "-cp", output, "com.adityavarma.phonecam_link.CameraCapabilityProbeTest"], check=True)


if __name__ == "__main__":
    main()
