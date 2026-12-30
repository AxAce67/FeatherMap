# Changelog

All notable changes to this project are documented here. Versions follow
[Semantic Versioning](https://semver.org/).

## 0.2.2 - 2026-12-30

### Fixed

- Included the bStats license in the plugin jar

## 0.2.1 - 2026-12-30

### Fixed

- Two renders of the same map tile could interfere when saving it
- Tiles from the previous world could appear after a reset, and the overview could fall behind the detailed map

## 0.2.0 - 2026-12-25

### Added

- Admins and the console are told when a new version is out, with a link to what changed. `update-check: false` turns that off

## 0.1.4 - 2026-12-24

### Added

- `/map marker list` shows each marker's icon and has buttons to change or remove it

### Changed

- New look for the chat: a mark shows whether something worked, and commands can be clicked

## 0.1.3 - 2026-12-24

### Added

- Works on Paper 1.21.1 to 1.21.7 too

## 0.1.2 - 2026-12-24

### Fixed

- When a world was made anew under the same name (as resource worlds are), the map went on showing the old land
- On newer servers, unloading a world while its map was being made could leave those tiles without an answer until a restart
- `/feathermap reload` with a mistake in `config.yml` went back to the default settings, port included
- After `/feathermap render`, pages already open went on showing the old tiles
- The edge of a tile was not made again when the land beside it was generated
- The link in `/map` opened as https when `web.address` had a port but no `http://`
- A link with a mistyped world name could keep the page from starting
- After changing worlds quickly, far land of the world before could stay at the edges

## 0.1.1 - 2026-12-23

### Added

- Sends anonymous usage statistics to bStats; turn it off in `plugins/bStats/config.yml`

### Fixed

- Making tiles ahead of time stopped for good after an unexpected error
- A request that failed unexpectedly was left without an answer
- Visitors who never finished reading kept their connection open

## 0.1.0 - 2026-12-23

First version.

### Added

- 3D map of every world in the browser, on computers and phones; straight down in 2D too
- Far land in less detail, so the view reaches a long way
- The Nether without its roof, and the End's islands from every side
- Real block textures and shapes, chests, beds, signs, banners and heads included, downloaded from Mojang if you agree; plain colours otherwise
- Day and night with the server's time; torches and lamps glow
- Players with their faces, a click to follow one, and `/map hide`
- Markers with 14 icons and any colour (`/map marker`)
- World border, ChunkyBorder, WorldGuard regions and GriefPrevention claims
- Search for players, markers, areas and coordinates
- Distances can be measured
- Block and biome names, and coordinates to copy or share as a link
- The maps of several servers on one page
- Changes in the world appear while the page is open
- The map of existing land is made little by little in the background
- An API for other plugins to put markers and areas on the map
- English and Japanese, in each reader's language
