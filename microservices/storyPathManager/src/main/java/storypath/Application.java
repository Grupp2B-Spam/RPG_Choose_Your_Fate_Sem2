package storypath;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;

@SpringBootApplication
public class Application {
    public static void main(String[] args) throws Exception {
        if (args.length > 0 && args[0].equals("bind")) {
            if (args.length != 3) throw new IllegalArgumentException("Usage: bind CHARACTER_ID KEYCLOAK_SUB");
            String issuer = System.getenv("KEYCLOAK_ISSUER");
            if (issuer == null || issuer.isBlank()) throw new IllegalArgumentException("Set KEYCLOAK_ISSUER");
            new History(database()).bind(args[1], issuer, args[2]);
            return;
        }
        SpringApplication.run(Application.class, args);
    }

    private static String database() { return System.getenv().getOrDefault("HISTORY_DB", "history.sqlite3"); }

    @Bean History history(@org.springframework.beans.factory.annotation.Value("${HISTORY_DB:history.sqlite3}") String path) throws Exception { return new History(path); }
}
