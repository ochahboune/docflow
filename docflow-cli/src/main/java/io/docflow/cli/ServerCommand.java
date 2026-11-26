package io.docflow.cli;

import picocli.CommandLine.Command;
import picocli.CommandLine.Option;

@Command(name = "server", description = "Start the Docflow server")
public class ServerCommand implements Runnable {

    @Option(names = {"--port"}, defaultValue = "8080", description = "HTTP port")
    private int port;

    @Option(names = {"--no-ui"}, description = "Disable the web UI")
    private boolean noUi;

    @Option(names = {"--data-dir"}, description = "Data directory")
    private String dataDir;

    @Option(names = {"--db"}, defaultValue = "h2", description = "Database: h2 or postgres")
    private String db;

    @Override
    public void run() {
        System.out.println("Starting Docflow server on port " + port + " (db=" + db + ")");
        System.setProperty("server.port", String.valueOf(port));
        if (dataDir != null) System.setProperty("docflow.data-dir", dataDir);
        if ("postgres".equals(db)) {
            String existing = System.getProperty("spring.profiles.active", "");
            System.setProperty("spring.profiles.active",
                existing.isEmpty() ? "postgres" : existing + ",postgres");
        }
        if (noUi) System.setProperty("docflow.ui.enabled", "false");

        try {
            // DocflowApplication is on the classpath when running from the combined JAR
            Class<?> appClass = Class.forName("io.docflow.app.DocflowApplication");
            java.lang.reflect.Method main = appClass.getMethod("main", String[].class);
            main.invoke(null, (Object) new String[0]);
        } catch (ClassNotFoundException e) {
            System.err.println(
                "DocflowApplication not found on classpath.\n" +
                "Run the server JAR directly: java -jar docflow-app-exec.jar");
            System.exit(1);
        } catch (Exception e) {
            System.err.println("Failed to start server: " + e.getMessage());
            System.exit(1);
        }
    }
}
