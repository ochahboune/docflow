package io.docflow.engine.web;

import io.docflow.engine.SingleInstance;
import io.docflow.engine.StartupTimings;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.boot.web.context.WebServerInitializedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.nio.file.Path;

/** Writes the bound HTTP port to {@code <data-dir>/docflow.port} once Tomcat
 *  has started, so the next engine launch (same data-dir) can probe and
 *  open the browser on this engine instead of starting a second one. */
@Component
public class PortPublisher {

    private final Path dataDir;

    public PortPublisher(@Value("${docflow.data-dir:./data}") String dataDir) {
        this.dataDir = Path.of(dataDir);
    }

    @EventListener
    public void onReady(WebServerInitializedEvent evt) {
        SingleInstance.publishPort(dataDir, evt.getWebServer().getPort());
    }

    /** Dumps the startup-phase timing table as soon as the context is
     *  ready and /health can be answered. One table per primary. */
    @EventListener
    public void onAppReady(ApplicationReadyEvent evt) {
        StartupTimings.logSummary();
    }
}
