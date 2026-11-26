package io.docflow.cli;

import org.junit.jupiter.api.Test;
import picocli.CommandLine;

import static org.assertj.core.api.Assertions.assertThat;

class DocflowCliTest {

    @Test
    void help_exits_zero() {
        int code = new CommandLine(new DocflowCli()).execute("--help");
        assertThat(code).isZero();
    }

    @Test
    void server_subcommand_exists() {
        CommandLine cmd = new CommandLine(new DocflowCli());
        assertThat(cmd.getSubcommands()).containsKey("server");
    }

    @Test
    void project_subcommand_exists() {
        CommandLine cmd = new CommandLine(new DocflowCli());
        assertThat(cmd.getSubcommands()).containsKey("project");
    }

    @Test
    void check_subcommand_exists() {
        CommandLine cmd = new CommandLine(new DocflowCli());
        assertThat(cmd.getSubcommands()).containsKey("check");
    }

    @Test
    void project_has_list_and_create_subcommands() {
        CommandLine cmd = new CommandLine(new DocflowCli());
        CommandLine projectCmd = cmd.getSubcommands().get("project");
        assertThat(projectCmd.getSubcommands()).containsKeys("list", "create");
    }
}
