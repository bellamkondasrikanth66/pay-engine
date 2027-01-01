package com.payengine.observability;

import java.util.function.Function;

import javax.sql.DataSource;

import io.micrometer.core.instrument.Tags;

import org.springframework.beans.factory.InitializingBean;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * What PostgreSQL itself knows about the service's database. An exporter would need a login that can
 * look into all databases. Here, each service asks about its own one, with the rights it has anyway.
 */
@AutoConfiguration(after = ObservabilityAutoConfiguration.class,
        afterName = "org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration")
@ConditionalOnClass(JdbcTemplate.class)
@ConditionalOnBean(DataSource.class)
public class DatabaseMetrics {

    @Bean
    InitializingBean databaseActivity(DataSource database, SampledGauges gauges) {
        JdbcTemplate jdbc = new JdbcTemplate(database);
        return () -> describe(gauges.from(() -> jdbc.queryForObject("""
                SELECT xact_commit, xact_rollback, deadlocks, numbackends,
                    pg_database_size(current_database()) AS size,
                    (SELECT count(*) FROM pg_stat_activity
                     WHERE datname = current_database() AND wait_event_type = 'Lock') AS waiting
                FROM pg_stat_database WHERE datname = current_database()
                """, (row, number) -> new Activity(row.getLong("xact_commit"), row.getLong("xact_rollback"),
                        row.getLong("deadlocks"), row.getLong("numbackends"), row.getLong("waiting"),
                        row.getLong("size")))));
    }

    /** The first three only grow, until the statistics of the database are reset. */
    private static void describe(SampledGauges.Source<Activity> source) {
        add(source, "committed", "Transactions that the database has committed", Activity::committed);
        add(source, "rolled.back", "Transactions that the database has rolled back", Activity::rolledBack);
        add(source, "deadlocks", "Transactions that were ended because of a deadlock", Activity::deadlocks);
        add(source, "sessions", "Connections to the database, from all clients", Activity::sessions);
        add(source, "lock.waits", "Statements of this service that wait for a lock", Activity::waiting);
        source.gauge("payengine.database.size", "Size of the database on the disk", "bytes", Tags.empty(), Activity::size);
    }

    private static void add(SampledGauges.Source<Activity> source, String name, String description,
            Function<Activity, Number> value) {
        source.gauge("payengine.database." + name, description, value);
    }

    private record Activity(long committed, long rolledBack, long deadlocks, long sessions, long waiting,
            long size) {
    }
}
