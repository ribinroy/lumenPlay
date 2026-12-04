#!/usr/bin/env python3
"""Turn journey rules (scripts/profdump-to-hrf.py output) into the library section of
app/src/main/baseline-prof.txt.

Drops rules for LumenPlay's own code (covered by the wildcard rules at the top of
baseline-prof.txt and core/src/main/baseline-prof.txt) and rules already covered by the
profiles the libraries ship (AGP's merged profile of a release build:
app/build/intermediates/merged_art_profile/release/mergeReleaseArtProfile/baseline-prof.txt,
wildcards included).

    scripts/merge-baseline-profile.py journey-rules.txt merged-library-profile.txt > lib-rules.txt
"""
import re
import sys

OWN = ("Lcom/ribin/lumenplay/", "[Lcom/ribin/lumenplay/")


def body(rule: str) -> str:
    return rule.lstrip("HSP")


def glob_re(pattern: str) -> str:
    out, i = [], 0
    while i < len(pattern):
        if pattern.startswith("**", i):
            out.append(".*"); i += 2
        elif pattern[i] == "*":
            out.append("[^/;]*"); i += 1
        elif pattern[i] == "?":
            out.append("."); i += 1
        else:
            out.append(re.escape(pattern[i])); i += 1
    return "".join(out)


def main(captured_path: str, shipped_path: str) -> None:
    exact, globs = set(), []
    for line in open(shipped_path, encoding="utf-8"):
        line = line.split("#", 1)[0].strip()
        if not line:
            continue
        b = body(line)
        if "*" in b or "?" in b:
            globs.append(glob_re(b))
        else:
            exact.add(b)
    shipped_glob = re.compile("^(?:%s)$" % "|".join(globs)) if globs else None

    for line in open(captured_path, encoding="utf-8"):
        line = line.strip()
        if not line:
            continue
        b = body(line)
        if b.startswith(OWN) or b in exact:
            continue
        if shipped_glob and shipped_glob.match(b):
            continue
        print(line)


if __name__ == "__main__":
    main(sys.argv[1], sys.argv[2])
