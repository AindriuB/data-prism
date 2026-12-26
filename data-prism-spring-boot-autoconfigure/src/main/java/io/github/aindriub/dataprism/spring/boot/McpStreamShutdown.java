package io.github.aindriub.dataprism.spring.boot;

import io.github.aindriub.dataprism.mcp.DataPrismMcpServer;
import jakarta.servlet.http.HttpServlet;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.BeansException;
import org.springframework.boot.web.servlet.ServletRegistrationBean;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ApplicationContextAware;
import org.springframework.context.ApplicationListener;
import org.springframework.context.SmartLifecycle;
import org.springframework.context.event.ContextClosedEvent;

import java.time.Duration;

/**
 * The MCP servlet's registration, which also ends the MCP streams before the web server waits for them: a
 * listening stream never ends by itself, so graceful shutdown would otherwise wait out its whole timeout.
 *
 * <p>At a stop the guard refuses new requests, and the transport is closed once no call is left running.
 * {@link #stop(Runnable)} does not wait for the calls: the web server's graceful shutdown does, so a call
 * that never ends costs one phase timeout and not two.
 *
 * <p>Only a closing context does this. A closed transport cannot be reopened, so a stop that may be followed
 * by a start leaves it alone. An application that replaces {@code dataPrismMcpServlet} gets none of it,
 * because a mount without the guard has calls nobody counts.
 */
final class McpStreamShutdown extends ServletRegistrationBean<HttpServlet>
        implements SmartLifecycle, ApplicationContextAware, ApplicationListener<ContextClosedEvent> {

    /** Above the web server's graceful shutdown ({@code DEFAULT_PHASE - 1024}), so this stops first. */
    static final int PHASE = SmartLifecycle.DEFAULT_PHASE - 512;

    private static final Logger LOG = LoggerFactory.getLogger(McpStreamShutdown.class);

    private final DataPrismMcpServer.HttpTransport transport;
    private ApplicationContext context;
    private volatile boolean closing;
    private volatile boolean running;

    McpStreamShutdown(DataPrismMcpServer.HttpTransport transport, String path) {
        super(transport.servlet(), path);
        this.transport = transport;
    }

    @Override
    public void setApplicationContext(ApplicationContext applicationContext) throws BeansException {
        this.context = applicationContext;
    }

    @Override
    public void onApplicationEvent(ContextClosedEvent event) {
        // a child context's close reaches its parent's listeners too
        if (event.getApplicationContext() == context) {
            closing = true;
        }
    }

    @Override
    public void start() {
        running = true;
    }

    @Override
    public void stop() {
        running = false;
        if (closing) {
            transport.refuseAndAwaitIdle(this::closeStreams);
        }
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    @Override
    public int getPhase() {
        return PHASE;
    }

    private void closeStreams() {
        try {
            transport.transportProvider().closeGracefully().block(Duration.ofSeconds(5));
        } catch (RuntimeException e) {
            // the web server's timeout and the server bean's destroy method still apply
            LOG.warn("http: the MCP streams could not be closed early ({})", e.getClass().getSimpleName());
        }
    }
}
