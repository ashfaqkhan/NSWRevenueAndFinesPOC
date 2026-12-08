package au.gov.nsw.revenue.fines;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.UUID;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest(properties = {
        "fines.security.issuer=https://issuer.example",
        "fines.security.jwk-set-uri=https://issuer.example/keys",
        "fines.security.audience=fines-api"
})
@Transactional
class SchemaIntegrationTest {
    @Autowired
    private Flyway flyway;

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void migrationCreatesTables() {
        assertEquals("2", flyway.info().current().getVersion().getVersion());
        for (String table : new String[] {"FINES", "FINE_REVIEWS", "PAYMENTS", "NOTIFICATIONS", "AUDIT_EVENTS"}) {
            assertEquals(1, jdbc.queryForObject(
                    "select count(*) from information_schema.tables where table_schema = 'PUBLIC' and table_name = ?",
                    Integer.class, table));
        }
    }

    @Test
    void fineBalanceCannotBeNegative() {
        assertThrows(DataIntegrityViolationException.class, () -> jdbc.update("""
                insert into fines (id, fine_number, person_id, offence_code, description, original_amount,
                    outstanding_amount, currency, issued_date, due_date, status, created_at, updated_at, version)
                values (?, 'F-1', 'person', 'offence', 'description', 100, -1, 'AUD',
                    current_date, current_date, 'ISSUED', current_timestamp, current_timestamp, 0)
                """, UUID.randomUUID()));
    }
}
