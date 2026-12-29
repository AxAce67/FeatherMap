<div align="center">

<img src=".github/icon.png" width="96" height="96" alt="">

# FeatherMap

Shows your world as a light 3D map in the browser (Minecraft plugin, Paper / Purpur)

[![build](https://img.shields.io/github/actions/workflow/status/AxAce67/FeatherMap/ci.yml?branch=main&label=build)](https://github.com/AxAce67/FeatherMap/actions/workflows/ci.yml) [![release](https://img.shields.io/github/v/release/AxAce67/FeatherMap?include_prereleases&label=release)](https://github.com/AxAce67/FeatherMap/releases) [![license](https://img.shields.io/github/license/AxAce67/FeatherMap)](LICENSE)<br>
![Minecraft](https://img.shields.io/badge/Minecraft-1.21.1%2B-62B47A) ![server](https://img.shields.io/badge/server-Paper%20%7C%20Purpur-1E88E5) ![Java](https://img.shields.io/badge/Java-21%2B-E76F00)

**English** | [日本語](README.ja.md)

</div>

Download: [CraftShelf](https://shelf.aki.sh/en/p/feathermap) · [GitHub Releases](https://github.com/AxAce67/FeatherMap/releases)

Type `/map` in Minecraft and follow the link to see where you are on a 3D map. The link works on phones and computers, and anyone with access to the map can open it without installing a mod.

<img src=".github/images/en/day.jpg" width="100%" alt="A village by day, with markers">

## Features

- Right-drag to rotate or tilt the map and scroll to zoom. Use two fingers on a phone. Select 2D for a view from above
- Stairs, fences, chests, signs and flowing water look as they do in the game. This needs textures from Mojang, which are only downloaded if you agree. Otherwise blocks have plain colours
- Day and night follow the time on your server, and torches and lamps glow at night
- The Nether is shown without its roof, and you can look at the End islands from the side and from below
- See where players are, with their faces, and pick one to follow. Players can hide their own place with `/map hide`
- Put markers on shops, stations and other places. The world border, ChunkyBorder, WorldGuard regions and GriefPrevention claims are shown too
- Search for players, markers, areas and coordinates, and measure how many blocks lie between two places
- Switch between the maps of several servers on one page

The server sends only the blocks visible from outside. Your browser builds the terrain from those blocks. Caves stay hidden.

## Screenshots

| The view from afar | At night, torches and lamps glow |
| --- | --- |
| <img src=".github/images/en/far.jpg" width="100%" alt="The view from afar"> | <img src=".github/images/en/night.jpg" width="100%" alt="At night, torches and lamps glow"> |

| The Nether, without its roof | The End |
| --- | --- |
| <img src=".github/images/en/nether.jpg" width="100%" alt="The Nether, without its roof"> | <img src=".github/images/en/end.jpg" width="100%" alt="The End"> |

| Measuring a distance | On a phone |
| --- | --- |
| <img src=".github/images/en/measure.jpg" width="100%" alt="Measuring a distance"> | <img src=".github/images/en/phone.jpg" width="240" alt="On a phone"> |

## Getting started

1. Put the jar in `plugins/` and start the server.
2. Type `/map` in the game and click the link, or open `http://<your server>:8190/` in a browser.
3. For real block textures, set `textures.accept-download: true` in `plugins/FeatherMap/config.yml` and run `/feathermap reload`. By doing so you agree to download Minecraft's files from Mojang (about 30 MB, once).

FeatherMap maps existing terrain in the background, starting with areas people are viewing. Keep the page open to see new changes as they happen.

**Anyone who can reach port 8190 can see the map.** Open it only if that is what you want. Worlds you do not want to show can be hidden in the settings.

### Mark a meeting point

Stand outside the station and run `/map marker add Station`. Choose a symbol and colour with `/map marker look Station`. Both commands require `feathermap.marker`.

If buildings hide the approach, right-drag to rotate the map or switch to 2D for a view from above. Run `/map marker remove Station` when the group has arrived.

![Rotating the map to see the village from across the hill](docs/images/rotate-en.gif)

### Measure a route through the village

Search for the marker named `Village`, click your starting block and choose “Measure”. Click a bend in the road, then your destination. The first leg is 36 blocks and the full route is 84 blocks.

To try this on your map, stand in the village and run `/map marker add Village`. For a straight line, click the destination without adding a bend.

<details>
<summary>Watch · Measure a route through the village</summary>

![Searching for Village and extending a 36-block segment to an 84-block route](docs/images/route-en.gif)

</details>

## Commands and permissions

| Command | Permission | |
|---|---|---|
| `/map` | `feathermap.map` | A link to the map where you are |
| `/map hide`, `show` | `feathermap.hide` | Hide where you are, or show it again. Your name stays in the player list |
| `/map marker add <name>` | `feathermap.marker` | Put a marker where you stand |
| `/map marker remove <name>`, `list` | `feathermap.marker` | Remove or list markers |
| `/map marker look <name>` | `feathermap.marker` | Click an icon and a colour for a marker |
| `/map marker icon <icon> <name>`, `color <colour> <name>` | `feathermap.marker` | The same by typing; colours also as `#2e7d32` |
| `/feathermap status` | `feathermap.admin` | State, map files and connected servers |
| `/feathermap reload` | `feathermap.admin` | Read the settings again |
| `/feathermap render [world]` | `feathermap.admin` | Make the map again, a little at a time |
| `/feathermap pause`, `resume` | `feathermap.admin` | Pause or resume making the map ahead of time |

Everyone has the first two permissions. The others default to operators.

## Configuration

`plugins/FeatherMap/config.yml`. Every option is explained there. The ones you are most likely to change:

| Option | Default | |
|---|---|---|
| `web.port` | `8190` | Port of the page |
| `web.address` | empty | The address players open, e.g. `https://map.example.com` |
| `web.title` | `FeatherMap` | Shown at the top of the page |
| `worlds` | all | Names, order and hidden worlds |
| `servers` | this one | Other servers on the page (below) |
| `folders` | the plugin's | Where the map files are kept |
| `textures.accept-download` | `false` | Real block textures, downloaded from Mojang |
| `render-threads` | `1` | Threads that make the map |
| `premake` | `true` | Make the map of existing land ahead of time |
| `refresh-minutes` | `360` | Make older parts again when looked at, to catch WorldEdit and the like |
| `show-players` | `true` | Show players on the map |

## Several servers

Install FeatherMap on every server, and choose one whose page the players open. List the others in its `config.yml`:

```yaml
servers:
  this:
    name: Survival
  creative:
    address: http://10.0.0.2:8190
    name: Creative
```

The chosen server passes the others' maps on, so the others only need to be reachable from it, not from outside.
Spectators, invisible and vanished players stay hidden on every server.

To make `/map` on the other servers open this page, set these in each of their `config.yml` files:

```yaml
web:
  address: https://map.example.com
  server-id: creative
```

## Compared with BlueMap

Making the whole map of the same world (2048×2048 blocks and its surroundings, 23,716 chunks), one thread each, on an Apple M5 Mac
with Paper 1.21.8. Measured once each, on 22 December 2026, by the author of FeatherMap.

| | FeatherMap 0.1.0 | BlueMap 5.16 |
|---|---|---|
| Time | about 3 min 40 s | about 17 min |
| CPU time | about 310 s | about 1,620 s |
| Map files | 11.6 MB | 345 MB |

They do not do the same work: BlueMap also keeps caves, so you can walk through them on its map. Results differ by world and machine.

## For other plugins

Your plugin can put its shops, warps or towns on the map. Add `softdepend: [FeatherMap]` to your `plugin.yml`:

```java
FeatherMapApi map = Bukkit.getServicesManager().load(FeatherMapApi.class); // null without FeatherMap
if (map != null) {
    MarkerGroup shops = map.group(this, "shops", "Shops");
    shops.put("shop-1", Marker.at(location, "Bakery").icon(Icon.SHOP).color(0x2e7d32).text("Open 10 to 18"));
    shops.put("street", Area.box("world", 0, 0, 40, 60, 60, 90, "Market street").color(0x8e63ce));
}
```

Nothing is saved, so add them each time your plugin is enabled. More in [docs/api.md](docs/api.md) (Japanese).

## Requirements

- Paper 1.21.1 or newer, or a fork such as Purpur. Tested on Paper 1.21.1, 1.21.4, 1.21.8, 1.21.11, 26.1.2, 26.2, 26.3 and 26.4.1 (alpha).
- Java 21 or newer (whatever your Paper version needs)
- A free port for the page (8190 by default)
- A browser with WebGL2
- The page and the messages are in English and Japanese, in each reader's language
- Sends anonymous usage statistics (server version, number of players and the like) to [bStats](https://bstats.org). To turn it off, set `enabled: false` in `plugins/bStats/config.yml`
- Asks [CraftShelf](https://shelf.aki.sh) twice a day whether a new version is out. It sends only the versions of this plugin and of Minecraft. To turn it off, set `update-check: false` in `config.yml`

## Building

```bash
./gradlew build   # compile, unit tests, paper/build/libs/FeatherMap-<version>.jar
```

| Folder | |
|---|---|
| `core` | Which blocks are sent and how they are packed; no server API, unit tested |
| `paper` | The plugin: web server, reading chunks, following changes, commands |
| `paper/src/main/resources/web` | The page |
| `docs/設計.md` | How it works, and why (Japanese) |

## License

[MIT](LICENSE). The page includes Material Web, Material Symbols, Lit and tslib under
[their own licenses](paper/src/main/resources/web/LICENSES.txt).

Not an official Minecraft product. Not approved by or associated with Mojang or Microsoft. Block textures belong to
Mojang and are not included.
