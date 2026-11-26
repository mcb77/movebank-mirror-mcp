package de.firetail.compat.movebank.mirror.mcp.tools;

import de.firetail.compat.movebank.mirror.mcp.McpServerApplication;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.SpringBootTest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The size budget through the real property binding (application.yml: movebank.page.max-kb from
 * MOVEBANK_MIRROR_MCP_PAGE_KB). A blank value, as MCP client configs often set, must mean the default, not stop
 * the server; a bad one must stop it with a message that names the variable.
 */
class PageBudgetWiringTest {

    @Nested
    @SpringBootTest(classes = McpServerApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
            properties = "MOVEBANK_MIRROR_MCP_PAGE_KB=")
    class Blank {
        @Autowired CatalogTools catalog;
        @Autowired CrossStudyTools crossStudy;

        @Test
        void isTheDefault() {
            assertEquals(16 * 1024, catalog.pageBytes());
            assertEquals(16 * 1024, crossStudy.pageBytes());
        }
    }

    @Nested
    @SpringBootTest(classes = McpServerApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
            properties = "MOVEBANK_MIRROR_MCP_PAGE_KB=8")
    class Set {
        @Autowired CatalogTools catalog;
        @Autowired CrossStudyTools crossStudy;

        @Test
        void reachesBothToolClasses() {
            assertEquals(8 * 1024, catalog.pageBytes());
            assertEquals(8 * 1024, crossStudy.pageBytes());
        }
    }

    @Test
    void aBadValueStopsStartupNamingTheVariable() {
        Exception e = assertThrows(Exception.class, () -> new SpringApplicationBuilder(McpServerApplication.class)
                .properties("MOVEBANK_MIRROR_MCP_PAGE_KB=16KB", "server.port=0").run().close());
        Throwable root = e;
        while (root.getCause() != null) root = root.getCause();
        assertTrue(root.getMessage().contains("MOVEBANK_MIRROR_MCP_PAGE_KB") && root.getMessage().contains("'16KB'"),
                root.getMessage());
    }
}
