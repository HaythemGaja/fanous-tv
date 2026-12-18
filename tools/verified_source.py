"""Compile and test a clean snapshot before producing its source ZIP."""
from pathlib import Path
import os
import shutil
import subprocess
import sys
import tempfile
import zipfile
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[1]
DIRECTORIES = {".github", "app", "gradle", "scripts", "tools", "docs", "media"}
IGNORED = {".git", ".gradle", "build", "dist", "__pycache__", ".idea", "local.properties",
           "api.properties", ".tv-address", "keystore.properties"}
PRIVATE = {".jks", ".keystore", ".p12", ".db", ".apk", ".zip", ".iml", ".pyc"}


def selected_files():
    for path in sorted(ROOT.rglob("*")):
        rel = path.relative_to(ROOT)
        if not path.is_file() or path.is_symlink() or IGNORED.intersection(rel.parts) or path.suffix in PRIVATE:
            continue
        if len(rel.parts) == 1:
            if path.suffix not in {".md", ".gradle"} and path.name not in {
                "LICENSE", ".gitignore", "gradle.properties", "gradlew", "gradlew.bat"
            }:
                continue
        elif rel.parts[0] not in DIRECTORIES:
            continue
        yield rel


def main():
    out = Path(sys.argv[1] if len(sys.argv) > 1 else ROOT / "dist" / "Fanous-TV-source.zip").resolve()
    with tempfile.TemporaryDirectory(prefix="tvtown-build-") as scratch:
        project = Path(scratch) / "Fanous-TV"
        files = list(selected_files())
        for rel in files:
            dest = project / rel
            dest.parent.mkdir(parents=True, exist_ok=True)
            shutil.copy2(ROOT / rel, dest)
        env = os.environ.copy()
        if (ROOT / "local.properties").is_file():
            shutil.copy2(ROOT / "local.properties", project / "local.properties")
        wrapper = project / ("gradlew.bat" if os.name == "nt" else "gradlew")
        if os.name != "nt":
            wrapper.chmod(0o755)
        subprocess.run([str(wrapper), "--no-daemon", ":app:assembleDebug", ":app:testDebugUnitTest"],
                       cwd=project, env=env, check=True)
        reports = list((project / "app/build/test-results/testDebugUnitTest").glob("TEST-*.xml"))
        suites = [ET.parse(report).getroot() for report in reports]
        if not any(int(s.get("tests", "0")) > int(s.get("skipped", "0")) for s in suites):
            raise SystemExit("No executed unit tests found. No ZIP produced.")
        if any(int(s.get(k, "0")) for s in suites for k in ("errors", "failures")):
            raise SystemExit("Unit tests failed. No ZIP produced.")
        out.parent.mkdir(parents=True, exist_ok=True)
        with tempfile.NamedTemporaryFile(dir=out.parent, delete=False) as tmp:
            staged = Path(tmp.name)
        try:
            with zipfile.ZipFile(staged, "w", zipfile.ZIP_DEFLATED) as archive:
                for rel in files:
                    archive.write(project / rel, str(Path("Fanous-TV") / rel))
            with zipfile.ZipFile(staged) as archive:
                if archive.testzip():
                    raise SystemExit("ZIP integrity check failed.")
            os.replace(staged, out)
        finally:
            staged.unlink(missing_ok=True)
        print(out)


if __name__ == "__main__":
    main()
