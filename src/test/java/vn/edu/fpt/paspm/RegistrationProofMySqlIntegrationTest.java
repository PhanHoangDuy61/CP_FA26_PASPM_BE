package vn.edu.fpt.paspm;

import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import vn.edu.fpt.paspm.deployment.MySqlTestDatabase;

/** The same cases on MySQL, whose default isolation and row locks differ from H2. */
@EnabledIfSystemProperty(named = "paspm.test.mysql", matches = "true")
class RegistrationProofMySqlIntegrationTest extends RegistrationProofIntegrationTest {
    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        MySqlTestDatabase.create().register(registry);
    }
}
