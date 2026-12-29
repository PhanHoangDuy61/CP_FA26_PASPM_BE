package vn.edu.fpt.paspm.catalog;

import org.junit.jupiter.api.BeforeEach;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import vn.edu.fpt.paspm.deployment.MySqlTestDatabase;

@EnabledIfSystemProperty(named="paspm.test.mysql",matches="true")
class CatalogMySqlIntegrationTest extends CatalogIntegrationTest {
    @DynamicPropertySource static void database(DynamicPropertyRegistry registry) { MySqlTestDatabase.create().register(registry); }

    @BeforeEach
    void translateMySqlCheckViolationsForDirectFixtureWrites() {
        // MySQL reports ER_CHECK_CONSTRAINT_VIOLATED with generic SQLState HY000.
        // Only the test's direct JDBC assertions use this driver-specific adapter.
        var direct = new JdbcTemplate(jdbc.getDataSource());
        var fallback = direct.getExceptionTranslator();
        direct.setExceptionTranslator((task, sql, error) -> error.getErrorCode() == 3819
                ? new DataIntegrityViolationException(error.getMessage(), error)
                : fallback.translate(task, sql, error));
        jdbc = direct;
    }
}
