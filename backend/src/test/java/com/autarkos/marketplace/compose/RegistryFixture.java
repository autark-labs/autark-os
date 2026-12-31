package com.autarkos.marketplace.compose;

import java.nio.file.Path;
import org.flywaydb.core.Flyway;
import org.sqlite.SQLiteDataSource;

final class RegistryFixture {
    static ProjectRegistry open(Path root) {
        var db = new SQLiteDataSource();
        db.setUrl("jdbc:sqlite:" + root.resolve("autark-os.db"));
        Flyway.configure().dataSource(db).load().migrate();
        return new ProjectRegistry(db);
    }
}
