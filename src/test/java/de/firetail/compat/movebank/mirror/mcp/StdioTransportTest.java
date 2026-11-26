package de.firetail.compat.movebank.mirror.mcp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.modelcontextprotocol.json.McpJsonMapper;
import io.modelcontextprotocol.json.jackson.JacksonMcpJsonMapper;
import io.modelcontextprotocol.server.McpServer;
import io.modelcontextprotocol.server.McpServerFeatures.SyncToolSpecification;
import io.modelcontextprotocol.server.McpSyncServer;
import io.modelcontextprotocol.server.transport.StdioServerTransportProvider;
import io.modelcontextprotocol.spec.McpSchema;
import io.modelcontextprotocol.spec.McpServerTransportProvider;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PipedInputStream;
import java.io.PipedOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.TimeUnit;
import java.util.function.BiFunction;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Parallel tool calls over the real SDK stdio transport, through in-memory pipes. The tool handlers wait at a
 * barrier, so all replies are sent at the same moment: the case in which the bare SDK transport (mcp-core 0.18.x)
 * drops replies.
 */
class StdioTransportTest {

    /** At most as many handlers as boundedElastic runs at once (10 per core), so all can reach the barrier. */
    static final int CALLS = Math.min(32, reactor.core.scheduler.Schedulers.DEFAULT_BOUNDED_ELASTIC_SIZE);
    static final ObjectMapper JSON = new ObjectMapper();
    static final McpJsonMapper MAPPER = new JacksonMcpJsonMapper(JSON);

    @Test
    void everyParallelCallIsAnswered() throws Exception {
        for (int round = 0; round < 10; round++) {
            Result r = callInParallel((in, out) -> new StdioTransport(MAPPER, in, out));
            assertEquals(CALLS, r.answered().size(), "round " + round + ": answered " + r.answered());
            assertTrue(r.aliveAfter(), "round " + round + ": no answer to a call after the burst");
        }
    }

    /**
     * Guards the test above: without the wrapper, the same setup must lose replies, or it tests nothing. The bare
     * SDK transport doesn't just drop the reply: the failed send ends the session's inbound stream, and the server
     * answers nothing after it.
     */
    @Test
    void theBareSdkTransportFailsInThisSetup() throws Exception {
        Result r = null;
        for (int round = 0; round < 10; round++) {
            r = callInParallel((in, out) -> new StdioServerTransportProvider(MAPPER, in, out));
            if (r.answered().size() < CALLS) break;
        }
        assertTrue(r.answered().size() < CALLS, "the bare SDK transport answered every call in 10 rounds: the race "
                + "is not provoked (or fixed upstream: then StdioTransport can go)");
        assertFalse(r.aliveAfter(), "after losing a reply, the bare SDK session still answered");
    }

    record Result(Set<Integer> answered, boolean aliveAfter) {}

    /**
     * Starts a server on the given transport, sends CALLS tool calls without waiting, collects the ids answered,
     * then sends one more call and checks it is answered (the session survived).
     */
    static Result callInParallel(BiFunction<InputStream, OutputStream, McpServerTransportProvider> transport)
            throws Exception {
        PipedOutputStream toServer = new PipedOutputStream();
        PipedInputStream serverIn = new PipedInputStream(toServer, 1 << 16);
        ByteArrayOutputStream serverOut = new ByteArrayOutputStream();

        CyclicBarrier together = new CyclicBarrier(CALLS);
        McpSchema.Tool tool = McpSchema.Tool.builder().name("wait").inputSchema(MAPPER, "{\"type\":\"object\"}").build();
        SyncToolSpecification spec = SyncToolSpecification.builder()
                .tool(tool)
                .callHandler((exchange, request) -> {
                    try {
                        if (request.name().equals("wait")) together.await(3, TimeUnit.SECONDS);
                    } catch (Exception e) {
                        throw new IllegalStateException(e);
                    }
                    return McpSchema.CallToolResult.builder().textContent(List.of("ok")).isError(false).build();
                })
                .build();
        McpSyncServer server = McpServer.sync(transport.apply(serverIn, serverOut))
                .serverInfo("test", "1")
                .capabilities(McpSchema.ServerCapabilities.builder().tools(false).build())
                .tools(spec, SyncToolSpecification.builder()
                        .tool(McpSchema.Tool.builder().name("ping").inputSchema(MAPPER, "{\"type\":\"object\"}").build())
                        .callHandler(spec.callHandler())
                        .build())
                .build();
        try {
            send(toServer, "{\"jsonrpc\":\"2.0\",\"id\":0,\"method\":\"initialize\",\"params\":{\"protocolVersion\":"
                    + "\"2024-11-05\",\"capabilities\":{},\"clientInfo\":{\"name\":\"t\",\"version\":\"1\"}}}");
            await(serverOut, Set.of(0), 10_000);
            send(toServer, "{\"jsonrpc\":\"2.0\",\"method\":\"notifications/initialized\"}");
            StringBuilder calls = new StringBuilder();
            for (int id = 1; id <= CALLS; id++) {
                calls.append("{\"jsonrpc\":\"2.0\",\"id\":").append(id)
                        .append(",\"method\":\"tools/call\",\"params\":{\"name\":\"wait\",\"arguments\":{}}}\n");
            }
            send(toServer, calls.toString().strip());
            Set<Integer> all = new HashSet<>();
            for (int id = 1; id <= CALLS; id++) all.add(id);
            Set<Integer> answered = await(serverOut, all, 10_000);
            answered.remove(0);
            int after = CALLS + 1;
            boolean alive;
            try {
                send(toServer, "{\"jsonrpc\":\"2.0\",\"id\":" + after
                        + ",\"method\":\"tools/call\",\"params\":{\"name\":\"ping\",\"arguments\":{}}}");
                alive = await(serverOut, Set.of(after), 3_000).contains(after);
            } catch (IOException readEndDead) { // the server stopped reading its input: the session is gone
                alive = false;
            }
            answered.remove(after);
            return new Result(answered, alive);
        } finally {
            server.closeGracefully();
            toServer.close();
        }
    }

    static void send(OutputStream out, String lines) throws IOException {
        out.write((lines + "\n").getBytes(StandardCharsets.UTF_8));
        out.flush();
    }

    /** Waits until all wanted ids have a response or the time is up; returns the ids answered so far. */
    static Set<Integer> await(ByteArrayOutputStream out, Set<Integer> wanted, long millis) throws Exception {
        long end = System.currentTimeMillis() + millis;
        Set<Integer> ids = new HashSet<>();
        while (true) {
            String text;
            synchronized (out) {
                text = out.toString(StandardCharsets.UTF_8);
            }
            ids.clear();
            for (String line : text.split("\n")) {
                if (line.isBlank()) continue;
                JsonNode m = JSON.readTree(line);
                if (m.has("id") && (m.has("result") || m.has("error"))) ids.add(m.get("id").asInt());
            }
            if (ids.containsAll(wanted) || System.currentTimeMillis() > end) return new HashSet<>(ids);
            Thread.sleep(20);
        }
    }
}
