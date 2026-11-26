package io.aibot.agent.config;

import java.nio.file.Files;
import java.nio.file.Path;
import javax.sql.DataSource;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;

/** Creates the local data directory before the SQLite connection pool starts. */
@Configuration
public class DatabaseConfiguration {
    @Bean
    @Primary
    public DataSource dataSource(@Value("${aibot.data-dir}") String dataDirectory) throws Exception {
        Path directory = Path.of(dataDirectory).toAbsolutePath().normalize();
        Files.createDirectories(directory);
        HikariConfig config = new HikariConfig();
        config.setJdbcUrl("jdbc:sqlite:" + directory.resolve("aibot-agent.db").toString().replace(java.io.File.separatorChar, '/'));
        config.setDriverClassName("org.sqlite.JDBC");
        config.setMaximumPoolSize(1);
        config.setMinimumIdle(1);
        config.setConnectionTimeout(30000);
        config.setPoolName("AIBOT-SQLite");
        return new HikariDataSource(config);
    }
}
