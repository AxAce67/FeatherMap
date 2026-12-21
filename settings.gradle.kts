rootProject.name = "FeatherMap"

// core: which blocks a tile keeps and how a tile is packed, with no server API, so it can be tested on its own.
// paper: the plugin, with the web server, chunk reading and change tracking.
include(":core", ":paper")
