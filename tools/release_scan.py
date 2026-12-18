"""Scan the source tree for credentials and dead files, then write a clean source ZIP.

Usage: python3 tools/release_scan.py [out.zip]
Exit status 1 when the scan finds anything; no ZIP is written in that case.
"""
from pathlib import Path
import re
import sys
import zipfile

ROOT = Path(__file__).resolve().parents[1]
SKIP_DIRS = {".git", ".gradle", "build", "dist", "__pycache__", ".idea"}
SKIP_FILES = {"local.properties", "api.properties", ".tv-address", "keystore.properties"}
PRIVATE = {".jks", ".keystore", ".p12", ".db", ".apk", ".zip", ".iml", ".pyc"}
DEAD = re.compile(r"poppins", re.I)          # the dead font files must not ship (.24)
TEXT = {".java", ".xml", ".gradle", ".md", ".sh", ".py", ".properties", ".json", ".html", ".txt", ".kt", ".pro"}
SECRET = [
    re.compile(r"(?i)(password|passwd|secret|api[_-]?key|apikey|auth[_-]?token|access[_-]?token)\s*[=:]\s*['\"][^'\"\s]{6,}['\"]"),
    re.compile(r"(?i)[?&]password=[^&\s]{3,}"),
    re.compile(r"(?i)https?://[^/\s:@]+:[^/\s@]+@"),
    re.compile(r"(?i)\bbearer\s+[A-Za-z0-9._-]{20,}"),
    re.compile(r"eyJ[A-Za-z0-9_-]{20,}\.[A-Za-z0-9_-]{10,}"),          # a JWT (TMDB read token)
    re.compile(r"(?i)(paypal\.me|buymeacoffee|ko-fi\.com|patreon\.com|donate)"),
]
# The pinned debug key's published default password is the one allowed literal.
ALLOW = ("storePassword 'android'", "keyPassword 'android'")
# URL-building code and its placeholder test fixtures (example.test hosts), not credentials.
URL_FILES = {"XtreamWire.java", "XtreamTest.java"}
URL_PATTERNS = (1, 2)


def files():
    for path in sorted(ROOT.rglob("*")):
        rel = path.relative_to(ROOT)
        if not path.is_file() or path.is_symlink() or SKIP_DIRS.intersection(rel.parts):
            continue
        if path.name in SKIP_FILES or path.suffix in PRIVATE:
            continue
        yield path, rel


def scan():
    problems = []
    for path, rel in files():
        if DEAD.search(path.name):
            problems.append(f"dead file: {rel}")
        if path.suffix not in TEXT and path.name not in {"LICENSE", "gradlew"}:
            continue
        if rel.name == "release_scan.py":
            continue
        for number, line in enumerate(path.read_text(errors="ignore").splitlines(), 1):
            if any(a in line for a in ALLOW):
                continue
            if rel.name == "CHANGELOG.md" and DEAD.search(line):
                continue          # history may mention what was removed
            for index, pattern in enumerate(SECRET):
                if rel.name in URL_FILES and index in URL_PATTERNS:
                    continue
                if pattern.search(line):
                    problems.append(f"{rel}:{number}: {pattern.pattern[:40]}")
                    break
    return problems


def main():
    problems = scan()
    for p in problems:
        print("FOUND", p)
    if problems:
        return 1
    if len(sys.argv) > 1:
        out = Path(sys.argv[1]).resolve()
        top = ROOT.name
        with zipfile.ZipFile(out, "w", zipfile.ZIP_DEFLATED) as z:
            for path, rel in files():
                if path == out:
                    continue
                z.write(path, f"{top}/{rel.as_posix()}")
        print("wrote", out)
    print("clean")
    return 0


if __name__ == "__main__":
    sys.exit(main())
