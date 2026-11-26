package de.firetail.compat.movebank.mirror.mcp;

import io.modelcontextprotocol.spec.McpServerTransportProviderBase;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

/**
 * Which MCP transport the application really gets. If a Spring AI upgrade renames the stdio property or changes
 * how its default transport backs off, stdio mode would silently fall back to the SDK transport that loses
 * replies (see {@link StdioTransport}); this catches that.
 */
class TransportWiringTest {

    @Nested
    @SpringBootTest(classes = McpServerApplication.class)
    @ActiveProfiles("stdio")
    class Stdio {
        @Autowired
        McpServerTransportProviderBase transport;

        @Test
        void usesTheRetryingTransport() {
            assertInstanceOf(StdioTransport.class, transport);
        }
    }

    @Nested
    @SpringBootTest(classes = McpServerApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
    class Http {
        @Autowired
        McpServerTransportProviderBase transport;

        @Test
        void keepsTheSseTransport() {
            assertFalse(transport instanceof StdioTransport, "HTTP mode got " + transport.getClass());
        }
    }
}
