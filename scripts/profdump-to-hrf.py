#!/usr/bin/env python3
"""Convert an ART profile dump (`adb shell cmd package dump-profiles <pkg>`, the
/data/misc/profman/<pkg>-primary.prof.txt file) into baseline-profile HRF rules
(`HSPLcom/foo/Bar;->baz(I)V`, `Lcom/foo/Bar;`), one per line, sorted.

Both the current and the reference profile sections are read. Only useful on a dump of an
unminified build (debug), where names are the real ones R8 maps the rules from.

    scripts/profdump-to-hrf.py dump.txt > rules.txt
"""
import re
import sys

PRIM = {"void": "V", "boolean": "Z", "byte": "B", "char": "C", "short": "S",
        "int": "I", "long": "J", "float": "F", "double": "D"}


def desc(t: str) -> str:
    t = t.strip()
    dims = 0
    while t.endswith("[]"):
        dims += 1
        t = t[:-2]
    d = PRIM.get(t) or "L" + t.replace(".", "/") + ";"
    return "[" * dims + d


def split_params(p: str):
    return [x for x in (s.strip() for s in p.split(",")) if x]


METHOD = re.compile(r"^(\S+) (\S+)\.([^.(\s]+)\(([^)]*)\)")


def main(path: str) -> None:
    flags: dict[str, set] = {}
    classes: set = set()
    section = None
    for raw in open(path, encoding="utf-8", errors="replace"):
        line = raw.strip().rstrip(",")
        if line.startswith("hot methods:"):
            section = "H"
        elif line.startswith("startup methods:"):
            section = "S"
        elif line.startswith("post startup methods:"):
            section = "P"
        elif line.startswith("classes:"):
            section = "C"
        elif line.startswith(("=== ", "ProfileInfo", "base.apk", "-empty-")) or not line:
            if line.startswith("==="):
                section = None
        elif section == "C":
            for c in line.split(","):
                c = c.strip()
                if c:
                    classes.add(desc(c))
        elif section in ("H", "S", "P"):
            m = METHOD.match(line)
            if not m:
                continue
            ret, cls, name, params = m.groups()
            rule = "%s->%s(%s)%s" % (desc(cls), name,
                                      "".join(desc(x) for x in split_params(params)), desc(ret))
            flags.setdefault(rule, set()).add(section)
    out = []
    for rule, f in flags.items():
        out.append("".join(x for x in "HSP" if x in f) + rule)
    out.extend(classes)
    out.sort(key=lambda r: r.lstrip("HSP"))
    sys.stdout.write("\n".join(out) + "\n")


if __name__ == "__main__":
    main(sys.argv[1])
