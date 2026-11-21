package ro.einvoice;

import org.springframework.boot.Banner;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import ro.einvoice.cli.Cli;

/**
 * Entry point. {@code mcp} starts the Spring Boot MCP server on stdio; every other command runs the plain CLI.
 */
@SpringBootApplication
@ConfigurationPropertiesScan
public class EInvoiceApplication {

    public static void main(String[] args) throws Exception {
        if (args.length > 0 && args[0].equals("mcp")) {
            var app = new SpringApplication(EInvoiceApplication.class);
            app.setWebApplicationType(WebApplicationType.NONE);
            app.setBannerMode(Banner.Mode.OFF);
            app.run(args);
            return;
        }
        // Windows consoles default to a legacy code page; Romanian diacritics need UTF-8.
        System.setOut(new java.io.PrintStream(new java.io.FileOutputStream(java.io.FileDescriptor.out), true,
                java.nio.charset.StandardCharsets.UTF_8));
        System.exit(Cli.run(args));
    }
}
