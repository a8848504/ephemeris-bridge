"""Build the self-contained x64 Windows GUI from the Maven shaded JAR."""
import hashlib
import os
from pathlib import Path
import shutil
import subprocess
import tempfile
import urllib.request
import zipfile
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[1]
BUILD = ROOT / "target" / "windows-build"
EXE = ROOT / "target" / "EphemerisBridge-Windows-x64.exe"
JAR = ROOT / "target" / "ephemeris-bridge.jar"
URL = ("https://github.com/adoptium/temurin17-binaries/releases/download/jdk-17.0.21.1%2B2/"
       "OpenJDK17U-jre_x64_windows_hotspot_17.0.21.1_2.zip")
SHA256 = "739d8f2fd286dc2736d55cc8c9260980baefd275ad48cda242335bb0f08e0795"


def get_runtime():
    archive = BUILD / "jre.zip"
    if not archive.exists():
        with tempfile.NamedTemporaryFile(dir=BUILD, delete=False) as tmp:
            pending = Path(tmp.name)
        try:
            with urllib.request.urlopen(URL, timeout=120) as response, pending.open("wb") as dest:
                shutil.copyfileobj(response, dest)
            if hashlib.sha256(pending.read_bytes()).hexdigest() != SHA256:
                raise SystemExit("Windows JRE 校验失败")
            pending.replace(archive)
        finally:
            pending.unlink(missing_ok=True)
    if hashlib.sha256(archive.read_bytes()).hexdigest() != SHA256:
        raise SystemExit(f"Windows JRE 校验失败，请删除 {archive} 后重试")
    return archive


def main():
    compiler = os.environ.get("MAKENSIS") or shutil.which("makensis")
    if not compiler or not JAR.is_file():
        raise SystemExit("请先运行 mvn verify，并安装 NSIS 3（或通过 MAKENSIS 指定编译器）")
    BUILD.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(dir=BUILD) as stage:
        stage = Path(stage)
        with zipfile.ZipFile(get_runtime()) as archive:
            archive.extractall(stage)
        runtime = next(stage.glob("*/bin/javaw.exe")).parents[1]
        output = stage / EXE.name
        prefix = "/" if os.name == "nt" else "-"
        version = ET.parse(ROOT / "pom.xml").getroot().findtext("{*}version")
        subprocess.run([compiler, prefix + "V2", prefix + "DVERSION=" + version, prefix + "DRUNTIME=" + str(runtime),
                        prefix + "DJAR=" + str(JAR), prefix + "DEXE=" + str(output),
                        str(ROOT / "deploy" / "windows.nsi")], check=True)
        output.replace(EXE)
    print(EXE)


if __name__ == "__main__":
    main()
