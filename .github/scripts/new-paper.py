#!/usr/bin/env python3
"""Finds the Paper version to try. Used by .github/workflows/new-paper.yml.

  new-paper.py [ver]   prints version= and stable= for the workflow: the newest stable Paper version if it is newer than
                       TESTED_PAPER, or else a newer one still in development, or else nothing. With a version, that one.
"""
import json, os, sys, urllib.request


def get(url):
    with urllib.request.urlopen(urllib.request.Request(url, headers={"User-Agent": "new-paper-check/1.0"}), timeout=30) as r:
        return json.load(r)


def key(v):
    """Sort key for versions like 1.21.11 and 26.3."""
    return tuple(int(p) for p in v.split("."))


def stable(version):
    """Whether the latest build of a Paper version is on the STABLE channel (not ALPHA or BETA)."""
    return get(f"https://fill.papermc.io/v3/projects/paper/versions/{version}/builds/latest")["channel"] == "STABLE"


def newest_papers():
    """The highest stable Paper version, and the highest of all (neither a pre-release or rc)."""
    groups = get("https://fill.papermc.io/v3/projects/paper")["versions"]
    candidates = sorted((v for vs in groups.values() for v in vs if v.replace(".", "").isdigit()), key=key, reverse=True)
    return next((v for v in candidates[:4] if stable(v)), None), candidates[0]


def main(wanted=None):
    tested = key(os.environ["TESTED_PAPER"])
    found = wanted or next((v for v in newest_papers() if v and key(v) > tested), None)
    print(f"version={found or ''}")
    print(f"stable={'true' if found and stable(found) else 'false'}")


if __name__ == "__main__":
    if len(sys.argv) > 2:
        sys.exit(__doc__)
    main(*sys.argv[1:])
