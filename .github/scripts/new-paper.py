#!/usr/bin/env python3
"""Keeps the Modrinth page in step with new Paper releases. Used by .github/workflows/new-paper.yml.

  new-paper.py check [ver]  prints version= and stable= for the workflow: the newest stable Paper version the latest
                            release doesn't list yet, or else a newer one still in development, or else nothing.
                            With a version, that one.
  new-paper.py add <ver>    adds <ver> to the game versions of the latest release (its Paper/Purpur/Folia/Velocity files)

Needs MODRINTH_PROJECT (slug or id); "add" also needs MODRINTH_TOKEN.
"""
import json, os, sys, urllib.request

UA = "AxAce67/new-paper (github.com/AxAce67)"
SERVER_LOADERS = {"paper", "purpur", "folia", "spigot", "bukkit", "velocity"}


def get(url, token=None):
    headers = {"User-Agent": UA}
    if token:
        headers["Authorization"] = token
    with urllib.request.urlopen(urllib.request.Request(url, headers=headers), timeout=30) as r:
        return json.load(r)


def key(v):
    """Sort key for versions like 1.21.11 and 26.3."""
    return tuple(int(p) for p in v.split("."))


def latest_release():
    """The files of the newest release that run on a server (not the Fabric or NeoForge builds)."""
    project = os.environ["MODRINTH_PROJECT"]
    versions = get(f"https://api.modrinth.com/v2/project/{project}/version", os.environ.get("MODRINTH_TOKEN"))
    server = [v for v in versions if SERVER_LOADERS & set(v["loaders"])]
    if not server:
        sys.exit("no Paper/Velocity release on Modrinth")
    newest = max(server, key=lambda v: v["date_published"])["version_number"]
    return [v for v in server if v["version_number"] == newest]


def stable(version):
    """Whether the latest build of a Paper version is on the STABLE channel (not ALPHA or BETA)."""
    return get(f"https://fill.papermc.io/v3/projects/paper/versions/{version}/builds/latest")["channel"] == "STABLE"


def newest_papers():
    """The highest stable Paper version, and the highest of all (neither a pre-release or rc)."""
    groups = get("https://fill.papermc.io/v3/projects/paper")["versions"]
    candidates = sorted((v for vs in groups.values() for v in vs if v.replace(".", "").isdigit()), key=key, reverse=True)
    return next((v for v in candidates[:4] if stable(v)), None), candidates[0]


def check(wanted=None):
    found = wanted or to_try()
    print(f"version={found or ''}")
    print(f"stable={'true' if found and stable(found) else 'false'}")


def to_try():
    listed = {g for v in latest_release() for g in v["game_versions"]}
    newest_listed = max((g for g in listed if g.replace(".", "").isdigit()), key=key)
    return next((v for v in newest_papers() if v and key(v) > key(newest_listed)), None)


def add(version):
    token = os.environ["MODRINTH_TOKEN"]
    for v in latest_release():
        if version in v["game_versions"]:
            print(f"{v['name']}: already lists {version}")
            continue
        body = json.dumps({"game_versions": v["game_versions"] + [version]}).encode()
        req = urllib.request.Request(f"https://api.modrinth.com/v2/version/{v['id']}", data=body, method="PATCH",
                                     headers={"User-Agent": UA, "Authorization": token,
                                              "Content-Type": "application/json"})
        urllib.request.urlopen(req, timeout=30).read()
        print(f"{v['name']}: added {version}")


if __name__ == "__main__":
    if len(sys.argv) in (2, 3) and sys.argv[1] == "check":
        check(*sys.argv[2:])
    elif len(sys.argv) == 3 and sys.argv[1] == "add":
        add(sys.argv[2])
    else:
        sys.exit(__doc__)
