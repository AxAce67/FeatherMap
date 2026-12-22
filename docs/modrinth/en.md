![A village by day](https://cdn.modrinth.com/data/zhLXXkSH/images/7474ef313efa48b9f6de30121f72d42434e2b7db.jpg)

See your Minecraft world as a 3D map in the browser, on a computer or a phone. Nobody has to install anything to look at it.

The server only sends the blocks that can be seen from outside, and the browser builds the shapes. That keeps the server's work and the map files small.

## Features

![Torches and lamps glow at night](https://cdn.modrinth.com/data/zhLXXkSH/images/a79514811fbc591d5906aab781fca8f96d6c1f76.jpg)

![The Nether, without its roof](https://cdn.modrinth.com/data/zhLXXkSH/images/581f02a108771b2a580eea6e108bb7184adf0b14.jpg)

- Turn the map, tilt it and zoom in, or switch to 2D and look straight down
- Stairs, fences, chests, signs and flowing water look as they do in the game. This needs textures from Mojang, which are only downloaded if you agree. Otherwise blocks have plain colours
- Day and night follow the time on your server, and torches and lamps glow at night
- The Nether is shown without its roof, and you can look at the End islands from the side and from below
- See where players are, with their faces, and pick one to follow. Players can hide their own place with `/map hide`
- Put markers on shops, stations and other places. The world border, ChunkyBorder, WorldGuard regions and GriefPrevention claims are shown too
- Search for players, markers, areas and coordinates, and measure how many blocks lie between two places
- Switch between the maps of several servers on one page

Caves are not on the map.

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

## Requirements

- Paper or Purpur, 1.21.8 or newer
- Java 21 or newer
- A free port for the page (8190 by default)
- To look at the map: a browser with WebGL2, which current browsers have
- The page and the messages are in English and Japanese, in each reader's language
- Sends anonymous usage statistics (server version, number of players and the like) to [bStats](https://bstats.org). To turn it off, set `enabled: false` in `plugins/bStats/config.yml`

This is a beta. If something is wrong, please report it on [GitHub](https://github.com/AxAce67/FeatherMap/issues).

Not an official Minecraft product. Not approved by or associated with Mojang or Microsoft. Block textures belong to Mojang and are not included.
