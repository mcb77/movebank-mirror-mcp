package de.firetail.compat.movebank.mirror.mcp;

import io.modelcontextprotocol.json.McpJsonMapper;
import io.modelcontextprotocol.json.TypeRef;
import io.modelcontextprotocol.server.transport.StdioServerTransportProvider;
import io.modelcontextprotocol.spec.McpSchema;
import io.modelcontextprotocol.spec.McpServerSession;
import io.modelcontextprotocol.spec.McpServerTransport;
import io.modelcontextprotocol.spec.McpServerTransportProvider;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import reactor.core.publisher.Mono;
import reactor.util.retry.Retry;

import java.io.InputStream;
import java.io.OutputStream;
import java.time.Duration;
import java.util.List;

/**
 * The MCP SDK's stdio transport, with replies that can't get lost when several tool calls finish at once.
 *
 * <p>In mcp-core 0.18.x (Spring AI 1.1.x), {@code StdioServerTransportProvider} queues each outgoing message with
 * {@code tryEmitNext} on a unicast Reactor sink. A sink accepts one emitter at a time; a second, concurrent
 * one fails with FAIL_NON_SERIALIZED, and the SDK answers that with {@code RuntimeException("Failed to enqueue
 * message")}. That error ends the session's single inbound stream ({@code inboundSink.asFlux().flatMap(
 * session::handle)}): the reply is lost, and the server answers no request after it while the process keeps
 * running. Clients that call tools in parallel (pi, Claude Code) hit this, most often right after startup, when
 * all calls waiting for the metadata index finish together. Fixed upstream in mcp-core 2.1.0 ({@code emitNext}
 * with a 100 ms busy-loop, modelcontextprotocol/java-sdk#875).
 *
 * <p>This wraps the SDK provider; every outgoing message of the session (replies, notifications, requests to
 * the client) goes through {@link RetryingTransport#sendMessage}, which retries a send that failed with that
 * message, up to {@link #MAX_RETRIES} times {@link #RETRY_DELAY} apart (100-200 ms in all, about the upstream
 * window). Retrying is safe: a failed {@code tryEmitNext} queued nothing, so nothing is sent twice; a retried
 * reply may overtake none or be overtaken by later messages, which JSON-RPC matches by id. The SDK uses the
 * same message for a sink that is already terminated or cancelled (shutdown, or a session already dead), so
 * those are retried too, which only costs the retry window. If the retries run out, the error goes on to the
 * SDK as before, and the session ends. Remove this class when Spring AI brings mcp-core 2.1 or later.
 */
public final class StdioTransport implements McpServerTransportProvider {

    private static final Logger log = LoggerFactory.getLogger(StdioTransport.class);

    /** The SDK's message for a failed tryEmitNext (StdioServerTransportProvider.StdioMcpSessionTransport#sendMessage). */
    static final String ENQUEUE_FAILURE = "Failed to enqueue message";

    static final int MAX_RETRIES = 100;

    static final Duration RETRY_DELAY = Duration.ofMillis(1);

    private final StdioServerTransportProvider delegate;

    public StdioTransport(McpJsonMapper jsonMapper) {
        this(new StdioServerTransportProvider(jsonMapper));
    }

    StdioTransport(McpJsonMapper jsonMapper, InputStream in, OutputStream out) {
        this(new StdioServerTransportProvider(jsonMapper, in, out));
    }

    private StdioTransport(StdioServerTransportProvider delegate) {
        this.delegate = delegate;
    }

    @Override
    public void setSessionFactory(McpServerSession.Factory sessionFactory) {
        delegate.setSessionFactory(transport -> sessionFactory.create(new RetryingTransport(transport)));
    }

    @Override
    public Mono<Void> notifyClients(String method, Object params) {
        return delegate.notifyClients(method, params);
    }

    @Override
    public Mono<Void> closeGracefully() {
        return delegate.closeGracefully();
    }

    @Override
    public void close() {
        delegate.close();
    }

    @Override
    public List<String> protocolVersions() {
        return delegate.protocolVersions();
    }

    static boolean isEnqueueFailure(Throwable t) {
        return t instanceof RuntimeException && ENQUEUE_FAILURE.equals(t.getMessage());
    }

    /** The SDK's session transport, with sendMessage retried after a concurrent-emit failure. */
    private record RetryingTransport(McpServerTransport transport) implements McpServerTransport {

        @Override
        public Mono<Void> sendMessage(McpSchema.JSONRPCMessage message) {
            return transport.sendMessage(message) // re-subscribing re-runs the SDK's tryEmitNext
                    .retryWhen(Retry.fixedDelay(MAX_RETRIES, RETRY_DELAY)
                            .filter(StdioTransport::isEnqueueFailure)
                            .onRetryExhaustedThrow((spec, signal) -> signal.failure()))
                    .doOnError(StdioTransport::isEnqueueFailure, e -> log.error("MCP message not sent after {} retries; "
                            + "the SDK ends the stdio session, later requests get no answer: {}", MAX_RETRIES,
                            e.getMessage()));
        }

        @Override
        public Mono<Void> closeGracefully() {
            return transport.closeGracefully();
        }

        @Override
        public void close() {
            transport.close();
        }

        @Override
        public <T> T unmarshalFrom(Object data, TypeRef<T> typeRef) {
            return transport.unmarshalFrom(data, typeRef);
        }

        @Override
        public List<String> protocolVersions() {
            return transport.protocolVersions();
        }
    }
}
