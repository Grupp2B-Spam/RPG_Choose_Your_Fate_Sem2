package dk.ek.gruppe2.accountmanager;

import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

@Configuration
public class DataSourceConfiguration {
    /** Match RecapManager: open connections on demand rather than retain an idle pool. */
    @Bean
    public DataSource dataSource(
            @Value("${spring.datasource.url}") String url,
            @Value("${spring.datasource.username}") String username,
            @Value("${spring.datasource.password}") String password) {
        // JDBC discovers the driver from the URL: MySQL at runtime, H2 in isolated tests.
        return new DriverManagerDataSource(url, username, password);
    }
}
