package vn.edu.fpt.paspm.storefront;

import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import vn.edu.fpt.paspm.deployment.MySqlTestDatabase;

@EnabledIfSystemProperty(named = "paspm.test.mysql", matches = "true")
class StorefrontInteractionMigrationMySqlTest {
    @Test
    void v41UpgradesV40WithoutRewritingExistingEvents() {
        StorefrontInteractionMigrationTest.verifyUpgrade(database());
    }

    @Test
    void freshDatabaseEnforcesInteractionIdentityAndContext() {
        StorefrontInteractionMigrationTest.verifyFresh(database());
    }

    private static DataSource database() {
        var db = MySqlTestDatabase.create();
        return new DriverManagerDataSource(db.url(), db.user(), db.password());
    }
    @Test void v47PreservesEventsAndSeparatesSuggestionClicks() {
        StorefrontInteractionMigrationTest.verifySuggestions(database());
    }
    @Test void v48LeavesHistoricalPickupDetailsNull() { StorefrontInteractionMigrationTest.verifyPickup(database()); }
}
