package com.university.backend.config;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.context.event.ApplicationPreparedEvent;
import org.springframework.boot.env.EnvironmentPostProcessor;
import org.springframework.boot.logging.DeferredLog;
import org.springframework.context.ApplicationListener;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Reads the .env file (located in the project working directory) at startup
 * and registers its contents as a Spring property source.
 *
 * After this runs, every key in .env is available like a real environment
 * variable: ${DB_PASSWORD}, ${JWT_SECRET}, etc. — no need to "set" anything
 * in cmd before launching the app.
 *
 * Real OS environment variables still take precedence over the .env file,
 * which is what you want for production.
 *
 * Logging note: this runs before Spring's LoggingSystem is initialized, so
 * we buffer messages through DeferredLog and flush them once logging is
 * ready (via the ApplicationPreparedEvent listener).
 */
public class DotenvEnvironmentPostProcessor implements EnvironmentPostProcessor,
        ApplicationListener<ApplicationPreparedEvent> {

    private static final String PROPERTY_SOURCE_NAME = "dotenvProperties";
    private static final DeferredLog log = new DeferredLog();

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        // Look for .env in the current working directory (where you run `mvn spring-boot:run`)
        Path envPath = Paths.get(".env").toAbsolutePath();
        if (!Files.exists(envPath)) {
            // Fall back to one level up, in case the app is run from target/
            Path alt = Paths.get("..", ".env").toAbsolutePath().normalize();
            if (Files.exists(alt)) {
                envPath = alt;
            } else {
                log.info("[dotenv] No .env file found at " + envPath + " — skipping.");
                return;
            }
        }

        Map<String, Object> values = new HashMap<>();
        try {
            List<String> lines = Files.readAllLines(envPath);
            for (String raw : lines) {
                String line = raw.trim();
                // Skip blanks and comments
                if (line.isEmpty() || line.startsWith("#")) {
                    continue;
                }
                int eq = line.indexOf('=');
                if (eq <= 0) {
                    continue;
                }
                String key = line.substring(0, eq).trim();
                String value = line.substring(eq + 1).trim();
                // Strip surrounding quotes if present
                if (value.length() >= 2
                        && ((value.startsWith("\"") && value.endsWith("\""))
                            || (value.startsWith("'") && value.endsWith("'")))) {
                    value = value.substring(1, value.length() - 1);
                }
                values.put(key, value);
            }
        } catch (IOException e) {
            log.error("[dotenv] Failed to read " + envPath + ": " + e.getMessage());
            return;
        }

        // Add the .env values BEHIND the OS env vars so real env vars still win in production.
        // We add it just before systemEnvironment so application.properties can resolve ${VAR}.
        environment.getPropertySources()
                .addLast(new MapPropertySource(PROPERTY_SOURCE_NAME, values));

        log.info("[dotenv] Loaded " + values.size() + " values from " + envPath);
    }

    @Override
    public void onApplicationEvent(ApplicationPreparedEvent event) {
        // Replay buffered messages now that the real LoggingSystem is up.
        log.replayTo(DotenvEnvironmentPostProcessor.class);
    }
}