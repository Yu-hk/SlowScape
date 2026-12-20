package com.slowscape.config;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;

import java.sql.DriverManager;
import java.util.HashSet;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class FlywayMigrationTest {
    private static final String URL = "jdbc:h2:mem:flyway;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";

    @Test
    void baselineMigrationCreatesExpectedOwnershipSchemaAndIsRepeatable() throws Exception {
        Flyway flyway = Flyway.configure()
                .dataSource(URL, "sa", "")
                .locations("classpath:db/migration")
                .load();

        assertThat(flyway.migrate().migrationsExecuted).isEqualTo(7);
        assertThat(flyway.migrate().migrationsExecuted).isZero();

        try (var connection = DriverManager.getConnection(URL, "sa", "")) {
            assertThat(columns(connection, "video_assets")).contains("video_id", "owner_id", "source");
            assertThat(columns(connection, "generation_tasks"))
                    .contains("task_id", "owner_id", "status", "asset_video_id", "idempotency_key", "request_hash",
                            "worker_id", "lease_expires_at");
            assertThat(columns(connection, "comments")).contains("id", "video_id", "user_id");
            assertThat(columns(connection, "media_cleanup_jobs"))
                    .contains("video_id", "stored_object", "attempts", "next_attempt_at");
            try (var insert = connection.createStatement()) {
                insert.executeUpdate("INSERT INTO generation_tasks(task_id, status, created_at) "
                        + "VALUES ('legacy-worker', 'queued', '2026-01-01T00:00:00Z')");
            }
            try (var rows = connection.createStatement().executeQuery(
                    "SELECT lease_expires_at > CURRENT_TIMESTAMP FROM generation_tasks WHERE task_id = 'legacy-worker'")) {
                assertThat(rows.next()).isTrue();
                assertThat(rows.getBoolean(1)).isTrue();
            }
        }
    }

    @Test
    void metadataCorrectionOnlyChangesTheSeededLibraryAsset() throws Exception {
        String url = "jdbc:h2:mem:flyway_metadata;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";
        Flyway.configure().dataSource(url, "sa", "").locations("classpath:db/migration")
                .target("4").load().migrate();
        try (var connection = DriverManager.getConnection(url, "sa", "");
             var insert = connection.createStatement()) {
            insert.executeUpdate("INSERT INTO video_assets(video_id,title,poster,duration,width,height,looped,source,created_at) "
                    + "VALUES ('seed-513','风过整片草甸','https://assets.mixkit.co/videos/513/513-thumb-720-0.jpg',"
                    + "15,1920,1080,TRUE,'library','2026-01-01T00:00:00Z')");
            insert.executeUpdate("INSERT INTO video_assets(video_id,title,poster,duration,width,height,looped,source,created_at) "
                    + "VALUES ('user-513','用户作品','https://assets.mixkit.co/videos/513/513-thumb-720-0.jpg',"
                    + "15,1920,1080,TRUE,'happyhorse','2026-01-01T00:00:00Z')");
        }
        assertThat(Flyway.configure().dataSource(url, "sa", "")
                .locations("classpath:db/migration").load().migrate().migrationsExecuted).isEqualTo(3);
        try (var connection = DriverManager.getConnection(url, "sa", "");
             var rows = connection.createStatement().executeQuery(
                     "SELECT video_id,title,duration,scene_tags FROM video_assets ORDER BY video_id")) {
            assertThat(rows.next()).isTrue();
            assertThat(rows.getString("title")).isEqualTo("篝火旁的热饮");
            assertThat(rows.getInt("duration")).isEqualTo(20);
            assertThat(rows.getString("scene_tags")).isEqualTo("free|campfire|people");
            assertThat(rows.next()).isTrue();
            assertThat(rows.getString("title")).isEqualTo("用户作品");
            assertThat(rows.next()).isFalse();
        }
    }

    private static Set<String> columns(java.sql.Connection connection, String table) throws Exception {
        Set<String> result = new HashSet<>();
        try (var rows = connection.getMetaData().getColumns(null, null, table, null)) {
            while (rows.next()) result.add(rows.getString("COLUMN_NAME").toLowerCase());
        }
        return result;
    }
}
