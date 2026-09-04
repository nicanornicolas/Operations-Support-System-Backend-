package com.ikonex.ibs_api.config.env;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.env.EnvironmentPostProcessor;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.PropertiesPropertySource;
import org.springframework.core.io.DefaultResourceLoader;
import org.springframework.core.io.Resource;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Properties;

/**
 * Loads a local {@code .env} file into the Spring {@link ConfigurableEnvironment}
 * so the application can be run directly (e.g. {@code mvn spring-boot:run} or
 * {@code java -jar}) without manually exporting every environment variable.
 *
 * <p>Spring Boot does <em>not</em> read {@code .env} files by default; environment
 * variables are normally injected by docker-compose as container environment
 * variables. When the app is launched outside of docker-compose those variables are
 * absent, which previously caused a fatal
 * {@code Could not resolve placeholder 'ENCRYPTION_SECRET_KEY'} startup failure.</p>
 *
 * <p>The {@code .env} values are added as the <em>lowest precedence</em> property
 * source, so real OS environment variables (as provided by docker-compose in
 * production) always win. This mirrors the docker-compose behaviour locally.</p>
 *
 * <p>Additionally, all required variables (those referenced in
 * {@code application*.properties} without a default) are validated and a clear
 * notification is logged listing each variable and, when missing, its expected
 * value taken from {@code .env.example}.</p>
 */
public class DotEnvEnvironmentPostProcessor implements EnvironmentPostProcessor {

    private static final Logger log = LoggerFactory.getLogger(DotEnvEnvironmentPostProcessor.class);

    private static final String DOTENV_NAME = "dotEnvFile";
    private static final String[] DOTENV_CANDIDATES = { ".env", "src/main/resources/.env" };
    private static final String[] EXAMPLE_CANDIDATES = { ".env.example", ".env.sample" };

    /**
     * Variables that are required by {@code application.properties} /
     * {@code application-*.properties} but have <strong>no default value</strong>
     * (e.g. {@code encryption.secret-key=${ENCRYPTION_SECRET_KEY}}). If any of these
     * are missing the application cannot start.
     */
    private static final String[] REQUIRED_ENV_VARS = {
            "JWT_SECRET",
            "ENCRYPTION_SECRET_KEY",
            "MIKROTIK_ENCRYPTION_KEY"
    };

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        Map<String, String> dotEnv = loadDotEnv();
        if (!dotEnv.isEmpty()) {
            // addLast => lowest precedence: OS env vars and application*.properties win.
            environment.getPropertySources().addLast(
                    new PropertiesPropertySource(DOTENV_NAME, toProperties(dotEnv)));
            // NOTE: SLF4J logging is not yet initialised during environment preparation,
            // so we print to System.out to guarantee the operator sees this message.
            System.out.println("[env] Loaded " + dotEnv.size()
                    + " variable(s) from local .env file (lowest precedence).");
        }

        Map<String, String> expected = loadExample();
        notifyRequiredVariables(environment, expected);
    }

    private Map<String, String> loadDotEnv() {
        Map<String, String> result = new LinkedHashMap<>();
        String userDir = System.getProperty("user.dir");
        for (String candidate : DOTENV_CANDIDATES) {
            File f = new File(userDir, candidate);
            if (!f.exists() && !f.isAbsolute()) {
                f = new File(candidate);
            }
            if (f.exists() && f.isFile()) {
                parseFile(f, result);
                return result;
            }
        }
        Resource res = new DefaultResourceLoader().getResource("classpath:.env");
        if (res.exists()) {
            parseResource(res, result);
        }
        return result;
    }

    private Map<String, String> loadExample() {
        Map<String, String> result = new LinkedHashMap<>();
        String userDir = System.getProperty("user.dir");
        for (String candidate : EXAMPLE_CANDIDATES) {
            File f = new File(userDir, candidate);
            if (!f.exists()) {
                f = new File(candidate);
            }
            if (f.exists() && f.isFile()) {
                parseFile(f, result);
                return result;
            }
        }
        Resource res = new DefaultResourceLoader().getResource("classpath:.env.example");
        if (res.exists()) {
            parseResource(res, result);
        }
        return result;
    }

    private void parseFile(File file, Map<String, String> target) {
        try (BufferedReader br = new BufferedReader(new java.io.FileReader(file, StandardCharsets.UTF_8))) {
            readLines(br, target);
        } catch (IOException e) {
            log.debug("[env] Could not read .env file {}: {}", file, e.getMessage());
        }
    }

    private void parseResource(Resource res, Map<String, String> target) {
        try (InputStream is = res.getInputStream();
             BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
            readLines(br, target);
        } catch (IOException e) {
            log.debug("[env] Could not read resource {}: {}", res, e.getMessage());
        }
    }

    private void readLines(BufferedReader br, Map<String, String> target) throws IOException {
        String line;
        while ((line = br.readLine()) != null) {
            String trimmed = line.trim();
            if (trimmed.isEmpty() || trimmed.startsWith("#")) {
                continue;
            }
            int eq = trimmed.indexOf('=');
            if (eq < 0) {
                continue;
            }
            String key = trimmed.substring(0, eq).trim();
            String value = trimmed.substring(eq + 1).trim();
            if (value.length() >= 2
                    && ((value.startsWith("\"") && value.endsWith("\""))
                        || (value.startsWith("'") && value.endsWith("'")))) {
                value = value.substring(1, value.length() - 1);
            }
            target.put(key, value);
        }
    }

    private static Properties toProperties(Map<String, String> map) {
        Properties p = new Properties();
        p.putAll(map);
        return p;
    }

    private void notifyRequiredVariables(ConfigurableEnvironment environment, Map<String, String> expected) {
        StringBuilder sb = new StringBuilder(System.lineSeparator());
        sb.append("=================================================================").append(System.lineSeparator());
        sb.append(" IBS-API ENVIRONMENT CONFIGURATION NOTIFICATION").append(System.lineSeparator());
        sb.append("-----------------------------------------------------------------").append(System.lineSeparator());
        boolean anyMissing = false;
        for (String key : REQUIRED_ENV_VARS) {
            String value = environment.getProperty(key);
            boolean set = value != null && !value.isBlank();
            if (set) {
                sb.append(String.format("   %-28s : SET (%d chars)%n", key, value.length()));
            } else {
                anyMissing = true;
                String expectedVal = expected.get(key);
                String note = expectedVal != null
                        ? " expected from .env.example: " + mask(expectedVal)
                        : " (no example value found - check .env.example)";
                sb.append(String.format("   %-28s : MISSING%s%n", key, note));
            }
        }
        sb.append("-----------------------------------------------------------------").append(System.lineSeparator());
        if (anyMissing) {
            sb.append(" One or more required variables are MISSING. The application").append(System.lineSeparator());
            sb.append(" will fail to start. Set them as OS environment variables or").append(System.lineSeparator());
            sb.append(" copy .env.example to .env and fill in the values.").append(System.lineSeparator());
        } else {
            sb.append(" All required environment variables are present.").append(System.lineSeparator());
        }
        sb.append("=================================================================");

        if (anyMissing) {
            System.out.println("[env]" + sb);
        } else {
            System.out.println("[env]" + sb);
        }
    }

    private static String mask(String value) {
        if (value == null) {
            return "****";
        }
        if (value.length() <= 4) {
            return "****";
        }
        return value.substring(0, 4) + "****";
    }
}
