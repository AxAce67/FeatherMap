#!/usr/bin/env python3
"""Starts a real server of one version with the plugin and checks that the map works: the page, a map tile, the block
textures, the console commands, and no errors in the log. Used by ci.yml and new-paper.yml.

  server-smoke.py <version>            Paper, e.g. 1.21.8
  server-smoke.py purpur-<version>     Purpur

The server comes from PaperMC or Purpur (checksum verified) into run/smoke/<version>/. JAVA picks the Java to use,
SERVER_JAR a server that is already here, and TEXTURES=0 leaves the block textures out (they come from Mojang).
"""
import gzip, hashlib, json, os, pathlib, re, shutil, subprocess, sys, threading, time, urllib.error, urllib.request

UA = "AxAce67-server-smoke (github.com/AxAce67)"
ROOT = pathlib.Path(__file__).resolve().parents[2]
BAD = re.compile(r"Exception|SEVERE|\bERROR\]|Error occurred")


def fetch(url):
    with urllib.request.urlopen(urllib.request.Request(url, headers={"User-Agent": UA}), timeout=120) as r:
        return r.read()


def download(server, to):
    if server.startswith("purpur-"):
        base = f"https://api.purpurmc.org/v2/purpur/{server[7:]}"
        build = json.loads(fetch(base))["builds"]["latest"]
        md5 = json.loads(fetch(f"{base}/{build}"))["md5"]
        jar = fetch(f"{base}/{build}/download")
        good = hashlib.md5(jar).hexdigest() == md5
    else:
        file = json.loads(fetch(f"https://fill.papermc.io/v3/projects/paper/versions/{server}/builds/latest"))["downloads"]["server:default"]
        jar = fetch(file["url"])
        good = hashlib.sha256(jar).hexdigest() == file["checksums"]["sha256"]
    if not good:
        sys.exit("the server's checksum is wrong")
    to.write_bytes(jar)


class Failed(Exception):
    pass


def main(server):
    n = int(os.environ.get("SLOT", "0"))  # another port for each server run side by side
    web, textures = 28190 + n, os.environ.get("TEXTURES", "1") != "0"
    folder = ROOT / "run" / "smoke" / server
    data = folder / "plugins" / "FeatherMap"
    data.mkdir(parents=True, exist_ok=True)
    jars = [j for j in (ROOT / "paper/build/libs").glob("FeatherMap-*.jar")]
    if len(jars) != 1:
        sys.exit(f"expected one plugin jar in paper/build/libs, found {len(jars)}")
    shutil.copy(jars[0], folder / "plugins" / "FeatherMap.jar")
    if os.environ.get("SERVER_JAR"):
        shutil.copy(os.environ["SERVER_JAR"], folder / "server.jar")
    else:
        download(server, folder / "server.jar")
    (folder / "eula.txt").write_text("eula=true\n")
    (folder / "server.properties").write_text(
        f"server-ip=127.0.0.1\nserver-port={25690 + n}\nonline-mode=false\nlevel-seed=228\nview-distance=4\nsimulation-distance=4\n")
    (data / "config.yml").write_text(
        f"web:\n  bind: 127.0.0.1\n  port: {web}\ntextures:\n  accept-download: {str(textures).lower()}\n")

    log = folder / "console.log"
    text = lambda: log.read_text(errors="replace") if log.exists() else ""

    def get(path):
        try:
            with urllib.request.urlopen(f"http://127.0.0.1:{web}{path}", timeout=20) as r:
                return r.status, r.read()
        except urllib.error.HTTPError as e:
            return e.code, b""
        except OSError:
            return 0, b""

    def until(what, seconds, test):
        end = time.monotonic() + seconds
        while time.monotonic() < end:
            value = test()
            if value:
                print("ok:", what, flush=True)
                return value
            if process.poll() is not None:
                raise Failed(f"the server stopped while waiting for: {what}")
            time.sleep(1)
        raise Failed(what)

    def say(command):
        process.stdin.write(command + "\n")
        process.stdin.flush()

    problem = None
    with open(log, "w") as out:
        process = subprocess.Popen([os.environ.get("JAVA", "java"), "-Xmx2G", "-jar", "server.jar", "nogui"],
                                   cwd=folder, stdin=subprocess.PIPE, stdout=out, stderr=subprocess.STDOUT, text=True)
        try:
            until("server started", 300, lambda: "Done (" in text())
            until("page", 30, lambda: all(get(p)[0] == 200 for p in ("/", "/app.js", "/controls.js", "/ui.js", "/worker.js", "/style.css")))
            status, body = get("/api/servers")
            world = json.loads(body)["servers"][0]["worlds"][0]
            x, _, z = (int(v) for v in world["spawn"])
            say(f"forceload add {x - 40} {z - 40} {x + 40} {z + 40}")

            def tile():
                code, packed = get(f"/api/tile/{world['name']}/{x // 32}/{z // 32}")
                if code != 200:
                    return False
                return len(gzip.decompress(packed) if packed[:2] == b"\x1f\x8b" else packed) > 300
            until("map tile", 90, tile)
            until("distant map tile", 60, lambda: len(get(f"/api/far/{world['name']}?t={x // 32},{z // 32}")[1]) > 100)
            if textures:
                until("block textures and names", 180, lambda: all(
                    get(f"/api/{p}")[0] == 200 for p in ("atlas.png", "atlas.json", "blocks.json", "biomes.json", "names/en.json", "names/ja.json")))
            for command in ("feathermap status", "feathermap pause", "feathermap resume", "feathermap render", "map marker list"):
                say(command)
                time.sleep(1)
            before = text().count("Map ready on port")
            say("feathermap reload")
            until("reload", 30, lambda: text().count("Map ready on port") > before and get("/api/servers")[0] == 200)
            time.sleep(3)
        except Failed as e:
            problem = str(e)
        finally:
            if process.poll() is None:
                try:
                    say("stop")
                    process.wait(90)
                except (OSError, subprocess.TimeoutExpired):
                    process.kill()
                    problem = problem or "the server did not stop"
    bad = [line for line in text().splitlines() if BAD.search(line) or re.search(r"\bWARN\]:? .*\[FeatherMap\]", line)]
    for line in bad[:20]:
        print("  " + line)
    if not problem and bad:
        problem = f"{len(bad)} error lines in the log"
    print(f"[{server}] {'FAIL: ' + problem if problem else 'PASS'}")
    return 1 if problem else 0


if __name__ == "__main__":
    if len(sys.argv) != 2:
        sys.exit(__doc__)
    sys.exit(main(sys.argv[1]))
