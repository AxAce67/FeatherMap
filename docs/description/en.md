See your Minecraft world as a 3D map in the browser, on a computer or a phone. Nobody has to install anything to look at it.

The server only sends the blocks that can be seen from outside, and the browser builds the shapes. That keeps the server's work and the map files small.

## What the map looks like

### See far

![The view from afar](https://shelf.aki.sh/media/df3ae0a8692220a3cc10c900e62ca25b071d352d0af4d104e343d3618ee6db79)

Turn the map, tilt it and zoom in, or switch to 2D and look straight down.

### Day and night

![Torches and lamps glow at night](https://shelf.aki.sh/media/90b24d9a98e9aa335af7551e04670c1ca2bbb90052e25e7a202e25e0e5f244fb)

Day and night follow the time on your server, and torches and lamps glow at night.

### The Nether

![The Nether, without its roof](https://shelf.aki.sh/media/4c5665e7db4bebbf4d500a42a6d45ee978b39cd2ed167080489d7cb33544d1bd)

The Nether is shown without its roof.

### The End

![The End](https://shelf.aki.sh/media/16d216ef9ca105664f46377634b695de08875a1a19983c10cbc31f58b8e62912)

You can look at the End islands from the side and from below.

### Search and measure

![Measuring a distance](https://shelf.aki.sh/media/63c49e7dcbd6c589d5ec407d9f55a78d191dbabf061a54feac6a4d3e0919719c)

Search for players, markers, areas and coordinates, and measure how many blocks lie between two places.

## Features

### The look of the game

- Stairs, fences, chests, signs and flowing water have their real shapes
- Block textures come from Mojang, only if you agree to the download. Otherwise blocks have plain colours
- Caves are not on the map

### Players

- Faces show where players are. Pick one and the map follows
- Players can hide their own place with `/map hide`

### Markers and land

- Put markers on shops, stations and other places
- The world border, ChunkyBorder, WorldGuard regions and GriefPrevention claims are shown too

### Several servers

- Switch between the maps of several servers on one page

## Getting started

1. Put the jar in `plugins/` and start the server.
2. Type `/map` in the game and click the link, or open `http://<your server>:8190/` in a browser.
3. For real block textures, set `textures.accept-download: true` in `plugins/FeatherMap/config.yml` and run `/feathermap reload`. By doing so you agree to download Minecraft's files from Mojang (about 30 MB, once).

The map of land that already exists is made little by little in the background. Places someone is looking at come first. Later changes appear by themselves while the page is open.

**Anyone who can reach port 8190 can see the map.** Open it only if that is what you want. Worlds you do not want to show can be hidden in the settings.

## Commands

| Command | |
|---|---|
| `/map` | A link to the map where you are |
| `/map hide`, `/map show` | Hide where you are, or show it again |
| `/map marker add <name>` | Put a marker where you stand (operators) |
| `/map marker look <name>` | Choose its icon and colour by clicking (operators) |
| `/feathermap status` | How the map is doing (operators) |

The rest, with the permissions and settings, is in the [README](https://github.com/AxAce67/FeatherMap#readme).

## Troubleshooting

### The map page does not open

Run `/feathermap status`. If it says the page is not running, another program is most likely using port 8190. Change `web.port` to a free number and run `/feathermap reload`.

If the page is running but cannot be opened from outside, open port 8190 (TCP) in your firewall or your host's settings.

### The `/map` link has the wrong address

The link is made from the address the player used to join. If you use a proxy, or share the map at another address, write that address in `web.address`.

### Blocks are shown in plain colours

Block textures are off by default. Set `textures.accept-download` to `true` and run `/feathermap reload`. The textures are then downloaded from Mojang.

### Some places are missing

The map only shows land that already exists in the world. Places nobody has visited are not there. Right after installing, the map may still be in the making; `/feathermap status` shows how many tiles are left.

Changes made with WorldEdit and similar tools may not show at once. `/feathermap render <world>` makes the map again.

### A player is not on the map

Spectators, invisible players and players hidden by another plugin are not shown. For players who used `/map hide`, only the position is hidden.

## Requirements

- Paper or Purpur, 1.21.1 or newer
- Java 21 or newer
- A free port for the page (8190 by default)
- To look at the map: a browser with WebGL2, which current browsers have
- The page and the messages are in English and Japanese, in each reader's language

### Connections to other sites

- Sends anonymous usage statistics (server version, number of players and the like) to [bStats](https://bstats.org). To turn it off, set `enabled: false` in `plugins/bStats/config.yml`
- Asks [CraftShelf](https://shelf.aki.sh) twice a day whether a new version is out. It sends only the versions of this plugin and of Minecraft. To turn it off, set `update-check: false` in `config.yml`

This is a beta. If something is wrong, please report it on [GitHub](https://github.com/AxAce67/FeatherMap/issues).

Not an official Minecraft product. Not approved by or associated with Mojang or Microsoft. Block textures belong to Mojang and are not included.
