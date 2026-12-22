![A village by day](https://cdn.modrinth.com/data/zhLXXkSH/images/7474ef313efa48b9f6de30121f72d42434e2b7db.jpg)

See your Minecraft world as a 3D map in the browser. Turn it, tilt it, zoom in on a village or look across the whole land, on a computer or a phone. Nobody has to install anything to look at it.

The server only sends the blocks that can be seen from outside, and the browser builds the picture. That keeps the work for your server and the files on its disk small.

## Features

![Torches and lamps glow at night](https://cdn.modrinth.com/data/zhLXXkSH/images/a79514811fbc591d5906aab781fca8f96d6c1f76.jpg)

![The Nether, without its roof](https://cdn.modrinth.com/data/zhLXXkSH/images/581f02a108771b2a580eea6e108bb7184adf0b14.jpg)

- **3D and 2D**: move around freely, or look straight down. Far land is drawn in less detail, so you can see a long way
- **Real block textures and shapes**: stairs, fences, chests, beds, signs, flowers and flowing water look like in the game
- **The Nether and the End too**: the Nether is shown without its roof
- **Day and night**: the map follows the time on your server, and torches and lamps glow in the dark
- **Players**: see who is where, with their faces, and follow someone. Anyone can hide their place with `/map hide`
- **Markers**: put a shop, a home or a station on the map, with 14 icons and any colour
- **Areas**: the world border, ChunkyBorder, WorldGuard regions and GriefPrevention claims
- **Search and measure**: find players, markers and coordinates, and count the blocks from one place to the next
- **Several servers on one page**: switch between the maps of all your servers
- **Always up to date**: changes in the world appear while the page is open
- **For other plugins**: an API to put your own markers and areas on the map
- English and Japanese, in each reader's language

Caves are not on the map: it shows the world from outside.

## Getting started

1. Put the jar in `plugins/` and start the server.
2. For real textures, set `textures.accept-download: true` in `plugins/FeatherMap/config.yml` and run `/feathermap reload`. By doing so you agree to download Minecraft's files from Mojang (about 30 MB, once). Without this, blocks have plain colours.
3. Type `/map` in the game and click the link, or open `http://<your server>:8190/`.

The map of land that already exists is made little by little in the background, starting with what someone is looking at.

**Anyone who can reach the port can see the map.** Open it only if that is what you want. You can hide whole worlds in the config.

## Commands

| Command | |
|---|---|
| `/map` | A link to the map where you are |
| `/map hide`, `/map show` | Hide where you are, or show it again |
| `/map marker add <name>` | Put a marker where you stand (operators) |
| `/map marker look <name>` | Choose its icon and colour by clicking (operators) |
| `/feathermap status` | How the map is doing (operators) |

The rest, with the permissions and settings, is in the [README](https://github.com/AxAce67/FeatherMap#readme).

## Requirements

- Paper or Purpur, 1.21.8 or newer
- Java 21 or newer
- A free port for the page (8190 by default)
- To look at the map: a browser with WebGL2, which current browsers have

This is a beta. If something looks wrong, please [open an issue](https://github.com/AxAce67/FeatherMap/issues).

Not an official Minecraft product. Not approved by or associated with Mojang or Microsoft. Block textures belong to Mojang and are not included.
