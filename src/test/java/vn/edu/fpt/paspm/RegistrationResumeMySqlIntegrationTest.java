package vn.edu.fpt.paspm;

import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import vn.edu.fpt.paspm.deployment.MySqlTestDatabase;

/** The same REG-01 cases on MySQL, whose default isolation and row locks differ from H2. */
@EnabledIfSystemProperty(named = "paspm.test.mysql", matches = "true")
class RegistrationResumeMySqlIntegrationTest extends RegistrationResumeIntegrationTest {
    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        MySqlTestDatabase.create().register(registry);
    }
}
