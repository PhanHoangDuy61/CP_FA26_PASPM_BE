package vn.edu.fpt.paspm.layout;

import javax.sql.DataSource;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import vn.edu.fpt.paspm.deployment.MySqlTestDatabase;

@EnabledIfSystemProperty(named = "paspm.test.mysql", matches = "true")
class StockZoneV46MySqlTest extends StockZoneV46MigrationTest {
    @Override
    DataSource database() {
        var database = MySqlTestDatabase.create();
        return new DriverManagerDataSource(database.url(), database.user(), database.password());
    }
}
