package io.docflow.cli;

import picocli.CommandLine;
import picocli.CommandLine.Command;

@Command(
    name = "docflow",
    description = "Docflow — document transformation server and CLI",
    subcommands = {
        ServerCommand.class,
        CheckCommand.class,
        ProjectCommand.class,
        CommandLine.HelpCommand.class
    },
    mixinStandardHelpOptions = true,
    version = "1.0.0-SNAPSHOT"
)
public class DocflowCli implements Runnable {

    public static void main(String[] args) {
        int exitCode = new CommandLine(new DocflowCli()).execute(args);
        System.exit(exitCode);
    }

    @Override
    public void run() {
        CommandLine.usage(this, System.out);
    }
}
