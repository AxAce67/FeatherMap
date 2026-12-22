#!/usr/bin/env python3
"""Keeps the Modrinth page in step with new Paper releases. Used by .github/workflows/new-paper.yml.

  new-paper.py check        prints the newest stable Paper version the latest release doesn't list yet (or nothing)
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


def newest_stable_paper():
    """The highest Paper version (not a pre-release or rc) whose latest build is on the STABLE channel."""
    groups = get("https://fill.papermc.io/v3/projects/paper")["versions"]
    candidates = sorted((v for vs in groups.values() for v in vs if v.replace(".", "").isdigit()), key=key, reverse=True)
    for v in candidates[:4]:
        if get(f"https://fill.papermc.io/v3/projects/paper/versions/{v}/builds/latest")["channel"] == "STABLE":
            return v
    return None


def check():
    paper = newest_stable_paper()
    listed = {g for v in latest_release() for g in v["game_versions"]}
    newest_listed = max((g for g in listed if g.replace(".", "").isdigit()), key=key)
    if paper and paper not in listed and key(paper) > key(newest_listed):
        print(paper)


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
    if sys.argv[1:] == ["check"]:
        check()
    elif len(sys.argv) == 3 and sys.argv[1] == "add":
        add(sys.argv[2])
    else:
        sys.exit(__doc__)
