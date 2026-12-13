#!/usr/bin/env python3
"""Cross-checks the entries a --write-verification-metadata run added (used by refresh-verification.sh).

    python3 -I scripts/verification-check.py BEFORE.xml gradle/verification-metadata.xml DOWNLOAD_DIR

1. Every entry of BEFORE must still be in the new file (Gradle only adds; a lost entry stops).
2. A new aapt2 version (new AGP): Gradle only resolves the jar for the OS it runs on, so the linux
   (CI) and windows jars are added here from Google Maven, each only if its sha1 matches the
   repo's published .sha1 (the same check the existing entries had).
3. Every NEW (component, artifact) entry is downloaded straight from Google Maven / Maven Central /
   the Gradle Plugin Portal; its sha256 must equal the entry and its sha1 the repo's published
   .sha1. Prints a table; exits 1 on any mismatch or artifact it can't find.

Python 3 stdlib only; downloads with curl into DOWNLOAD_DIR (never executed, only hashed).
"""
import hashlib
import os
import re
import subprocess
import sys
import xml.etree.ElementTree as ET

NS = {"v": "https://schema.gradle.org/dependency-verification"}
REPOS = [
    ("Google Maven", "https://dl.google.com/dl/android/maven2"),
    ("Maven Central", "https://repo.maven.apache.org/maven2"),
    ("Gradle Plugin Portal", "https://plugins.gradle.org/m2"),
]
GOOGLE = REPOS[0][1]
AAPT2_ORIGIN = {
    "linux": "Google Maven (sha1 matches its .sha1); CI runs on Linux",
    "windows": "Google Maven (sha1 matches its .sha1)",
}


def entries(path):
    """{(group, name, version, artifact): sha256} of a verification-metadata file."""
    out = {}
    root = ET.parse(path).getroot()
    for c in root.iterfind("v:components/v:component", NS):
        key = (c.get("group"), c.get("name"), c.get("version"))
        for a in c.iterfind("v:artifact", NS):
            s = a.find("v:sha256", NS)
            if s is not None:
                out[key + (a.get("name"),)] = s.get("value")
    return out


def fetch(url, dest):
    """Downloads url to dest; False when the repo doesn't have it."""
    os.makedirs(os.path.dirname(dest), exist_ok=True)
    r = subprocess.run(["curl", "-fsSL", "--retry", "2", "-o", dest, url], capture_output=True)
    return r.returncode == 0


def hashes(path):
    s256, s1 = hashlib.sha256(), hashlib.sha1()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(1 << 16), b""):
            s256.update(chunk)
            s1.update(chunk)
    return s256.hexdigest(), s1.hexdigest()


def published_sha1(path):
    with open(path, encoding="ascii", errors="replace") as f:
        words = f.read().split()
    return words[0].lower() if words else ""


def download(group, name, version, artifact, dldir, repos=REPOS):
    """(repo name, sha256, sha1, published sha1) of the first repo that has it, or None."""
    rel = "/".join(group.split(".") + [name, version, artifact])
    for label, base in repos:
        dest = os.path.join(dldir, label.replace(" ", "-"), rel)
        if fetch(f"{base}/{rel}", dest) and fetch(f"{base}/{rel}.sha1", dest + ".sha1"):
            s256, s1 = hashes(dest)
            return label, s256, s1, published_sha1(dest + ".sha1")
    return None


def add_aapt2(before, path, dldir):
    """Adds the linux + windows aapt2 jars of every aapt2 version that is new in [path]."""
    after = entries(path)
    old_versions = {k[2] for k in before if k[:2] == ("com.android.tools.build", "aapt2")}
    new_versions = sorted({k[2] for k in after if k[:2] == ("com.android.tools.build", "aapt2")} - old_versions)
    text = open(path, encoding="utf-8").read()
    ok = True
    for v in new_versions:
        comp = re.compile(
            r'(<component group="com\.android\.tools\.build" name="aapt2" version="%s">\n)(.*?)(\n(\s*)</component>)'
            % re.escape(v), re.S)
        m = comp.search(text)
        if not m:
            print(f"!! aapt2 {v}: component not found in {path}")
            ok = False
            continue
        blocks = re.findall(r'(\s*<artifact name="([^"]+)">.*?</artifact>)', m.group(2), re.S)
        by_name = {n: b.lstrip("\n") for b, n in blocks}
        indent = re.match(r"\s*", blocks[0][0].lstrip("\n")).group(0) if blocks else "         "
        for os_name in ("linux", "windows"):
            art = f"aapt2-{v}-{os_name}.jar"
            if art in by_name:
                continue
            got = download("com.android.tools.build", "aapt2", v, art, dldir, repos=[REPOS[0]])
            if got is None:
                print(f"!! aapt2 {v}: {art} not found on Google Maven")
                ok = False
                continue
            _, s256, s1, pub = got
            if s1 != pub:
                print(f"!! aapt2 {v}: {art} sha1 {s1} != published {pub}")
                ok = False
                continue
            print(f"+  added {art} from Google Maven (sha1 matches its .sha1): sha256 {s256}")
            by_name[art] = (f'{indent}<artifact name="{art}">\n'
                            f'{indent}   <sha256 value="{s256}" origin="{AAPT2_ORIGIN[os_name]}"/>\n'
                            f'{indent}</artifact>')
        body = "\n".join(by_name[n] for n in sorted(by_name))
        text = text[:m.start()] + m.group(1) + body + m.group(3) + text[m.end():]
    with open(path, "w", encoding="utf-8") as f:
        f.write(text)
    return ok


def main():
    if len(sys.argv) != 4:
        sys.exit(__doc__)
    before_path, path, dldir = sys.argv[1:]
    before = entries(before_path)
    lost = [k for k in before if k not in entries(path)]
    if lost:
        for k in lost:
            print("!! entry lost: %s:%s:%s %s" % k)
        sys.exit("Stopped: the new file lost existing entries.")
    changed = [k for k, v in entries(path).items() if k in before and before[k] != v]
    if changed:
        for k in changed:
            print("!! checksum changed for an existing entry: %s:%s:%s %s" % k)
        sys.exit("Stopped: an existing checksum changed.")

    trust_before = open(before_path, encoding="utf-8").read().count("<also-trust")
    if open(path, encoding="utf-8").read().count("<also-trust") != trust_before:
        sys.exit("Stopped: the new file adds <also-trust> checksums (a second checksum for an existing artifact).")

    ok = add_aapt2(before, path, dldir)
    new = sorted((k, v) for k, v in entries(path).items() if k not in before)
    if not new:
        print("No new entries.")
        sys.exit(0 if ok else 1)

    rows = []
    for (g, n, ver, art), s256 in new:
        got = download(g, n, ver, art, dldir)
        if got is None:
            rows.append((f"{g}:{n}:{ver}", art, s256, "not found", "no", "-"))
            ok = False
            continue
        repo, d256, d1, pub = got
        same = d256 == s256
        ok = ok and same and d1 == pub
        rows.append((f"{g}:{n}:{ver}", art, s256, "yes" if same else f"NO ({d256})", "yes" if d1 == pub else "NO", repo))

    head = ("component", "artifact", "sha256", "sha256 matches download", "sha1 matches .sha1", "from")
    widths = [max(len(r[i]) for r in rows + [head]) for i in range(len(head))]
    for r in [head, tuple("-" * w for w in widths)] + rows:
        print("  ".join(c.ljust(w) for c, w in zip(r, widths)).rstrip())
    print(f"\n{len(rows)} new entries.")
    if not ok:
        sys.exit("Stopped: a new entry doesn't match what the repository serves (see above).")


if __name__ == "__main__":
    main()
