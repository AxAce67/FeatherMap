package sh.aki.feathermap.api;

/** Markers and areas that belong together, such as all shops. Ids are your own; the same id again replaces. */
public interface MarkerGroup {

    void put(String id, Marker marker);

    void put(String id, Area area);

    /** Takes the marker or area with this id off the map; nothing happens if there is none. */
    void remove(String id);

    /** Takes everything in this group off the map. */
    void clear();
}
