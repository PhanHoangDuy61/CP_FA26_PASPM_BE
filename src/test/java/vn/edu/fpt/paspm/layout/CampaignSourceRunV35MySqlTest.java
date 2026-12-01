package vn.edu.fpt.paspm.layout;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import vn.edu.fpt.paspm.deployment.MySqlTestDatabase;

/** The same V35 assertions as {@link CampaignSourceRunV35MigrationTest}, on a disposable MySQL 8.4 schema. */
@EnabledIfSystemProperty(named = "paspm.test.mysql", matches = "true")
class CampaignSourceRunV35MySqlTest {
    @Test void v35AddsTheNullableSourceRunWithoutTouchingExistingCampaignsOnMySql() {
        var db = MySqlTestDatabase.create();
        CampaignSourceRunV35MigrationTest.verify(db.url(), db.user(), db.password());
    }
}
