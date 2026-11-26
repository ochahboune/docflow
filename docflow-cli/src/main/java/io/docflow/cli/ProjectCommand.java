package io.docflow.cli;

import com.fasterxml.jackson.databind.ObjectMapper;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;
import picocli.CommandLine.ParentCommand;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Base64;
import java.util.List;
import java.util.Map;

@Command(
    name = "project",
    description = "Manage projects",
    subcommands = {
        ProjectCommand.ListCmd.class,
        ProjectCommand.CreateCmd.class
    },
    mixinStandardHelpOptions = true
)
public class ProjectCommand implements Runnable {

    @Override
    public void run() {
        picocli.CommandLine.usage(this, System.out);
    }

    // ---- shared HTTP helper --------------------------------------------------

    static String basicAuth(String userpass) {
        return "Basic " + Base64.getEncoder().encodeToString(userpass.getBytes());
    }

    // ---- list ---------------------------------------------------------------

    @Command(name = "list", description = "List all projects")
    static class ListCmd implements Runnable {
        @Option(names = {"--url"}, defaultValue = "http://localhost:8080", description = "Server URL")
        String url;
        @Option(names = {"--user"}, defaultValue = "admin:changeme", description = "user:password")
        String user;

        @Override
        public void run() {
            try {
                HttpClient client = HttpClient.newHttpClient();
                HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create(url + "/api/v1/projects"))
                    .header("Authorization", basicAuth(user))
                    .header("Accept", "application/json")
                    .GET().build();
                HttpResponse<String> res = client.send(req, HttpResponse.BodyHandlers.ofString());
                if (res.statusCode() != 200) {
                    System.err.println("Error " + res.statusCode() + ": " + res.body());
                    return;
                }
                ObjectMapper mapper = new ObjectMapper();
                List<?> projects = mapper.readValue(res.body(), List.class);
                if (projects.isEmpty()) {
                    System.out.println("No projects.");
                    return;
                }
                System.out.printf("%-6s %-30s %-12s%n", "ID", "NAME", "CLOUD POLICY");
                System.out.println("-".repeat(52));
                for (Object o : projects) {
                    @SuppressWarnings("unchecked")
                    Map<String, Object> p = (Map<String, Object>) o;
                    System.out.printf("%-6s %-30s %-12s%n",
                        p.get("id"), p.get("name"), p.get("cloudPolicy"));
                }
            } catch (Exception e) {
                System.err.println("Failed to list projects: " + e.getMessage());
            }
        }
    }

    // ---- create -------------------------------------------------------------

    @Command(name = "create", description = "Create a project")
    static class CreateCmd implements Runnable {
        @Option(names = {"--url"}, defaultValue = "http://localhost:8080", description = "Server URL")
        String url;
        @Option(names = {"--user"}, defaultValue = "admin:changeme", description = "user:password")
        String user;
        @Option(names = {"--name"}, required = true, description = "Project name")
        String name;
        @Option(names = {"--cloud-policy"}, defaultValue = "local", description = "Cloud policy: local, claude, ollama")
        String cloudPolicy;

        @Override
        public void run() {
            try {
                ObjectMapper mapper = new ObjectMapper();
                String body = mapper.writeValueAsString(Map.of("name", name, "cloudPolicy", cloudPolicy));
                HttpClient client = HttpClient.newHttpClient();
                HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create(url + "/api/v1/projects"))
                    .header("Authorization", basicAuth(user))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(body)).build();
                HttpResponse<String> res = client.send(req, HttpResponse.BodyHandlers.ofString());
                if (res.statusCode() == 201) {
                    @SuppressWarnings("unchecked")
                    Map<String, Object> p = mapper.readValue(res.body(), Map.class);
                    System.out.println("Created project: id=" + p.get("id") + " name=" + p.get("name"));
                } else {
                    System.err.println("Error " + res.statusCode() + ": " + res.body());
                }
            } catch (Exception e) {
                System.err.println("Failed to create project: " + e.getMessage());
            }
        }
    }
}
