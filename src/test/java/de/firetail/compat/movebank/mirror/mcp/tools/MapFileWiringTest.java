package de.firetail.compat.movebank.mirror.mcp.tools;

import de.firetail.compat.movebank.mirror.mcp.McpServerApplication;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** MOVEBANK_MIRROR_MCP_MAP_FILE through the real property binding (application.yml: movebank.output.map-file). */
class MapFileWiringTest {

    @Nested
    @SpringBootTest(classes = McpServerApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
            properties = "MOVEBANK_MIRROR_MCP_MAP_FILE=")
    class Blank {
        @Autowired MapTools maps;

        @Test
        void writesTheFile() {
            assertTrue(maps.writesFile());
        }
    }

    @Nested
    @SpringBootTest(classes = McpServerApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
            properties = "MOVEBANK_MIRROR_MCP_MAP_FILE=false")
    class Off {
        @Autowired MapTools maps;

        @Test
        void writesNoFile() {
            assertFalse(maps.writesFile());
        }
    }
}
