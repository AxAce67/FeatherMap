package sh.aki.feathermap.paper;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class UpdatesTest {

    @Test
    void comparesVersionsByNumber() {
        assertTrue(Updates.isNewer("0.10.0", "0.9.3"));
        assertTrue(Updates.isNewer("1.0", "0.9.3"));
        assertTrue(Updates.isNewer("0.3.1.1", "0.3.1"));
        assertFalse(Updates.isNewer("0.3.1", "0.3.1"));
        assertFalse(Updates.isNewer("0.3", "0.3.0"));
        assertFalse(Updates.isNewer("0.2.9", "0.3.0"));
    }

    @Test
    void onlyTakesVersions() {
        assertFalse(Updates.isNewer("", "0.3.1"));
        assertFalse(Updates.isNewer("9.9/../../evil", "0.3.1"));
        assertFalse(Updates.isNewer("99999999999.0", "0.3.1"));
        assertFalse(Updates.isNewer("0.4.0", "dev"));
    }
}
