package dev.challenge.portability;

import dev.challenge.portability.domain.AuthorizationRepository;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import tools.jackson.databind.json.JsonMapper;

/** API tests against PostgreSQL (Testcontainers) and a Central stub over real HTTP, shared by all tests. */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
@ActiveProfiles("test")
public abstract class IntegrationTest {

    protected static final String SECRET = "test-only-secret-not-used-outside-automated-tests";
    protected static final CentralStub CENTRAL = new CentralStub(SECRET);
    protected static final JsonMapper JSON = JsonMapper.builder().build();

    @DynamicPropertySource
    static void centralProperties(DynamicPropertyRegistry registry) {
        registry.add("central.base-url", CENTRAL::baseUrl);
    }

    @Autowired
    protected MockMvcTester mockMvc;

    @Autowired
    protected AuthorizationRepository authorizations;

    @Autowired
    protected JdbcTemplate jdbc;

    @Autowired
    Flyway flyway;

    /** Rebuilds the schema: audit events are append-only, so they cannot be truncated or deleted. */
    @BeforeEach
    protected void resetState() {
        CENTRAL.reset();
        flyway.clean();
        flyway.migrate();
    }
}
