package au.gov.nsw.revenue.fines;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
class FinesService {
    private final JdbcTemplate jdbc;

    FinesService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    record Fine(UUID id, String fineNumber, String description, BigDecimal outstandingAmount,
                String currency, LocalDate issuedDate, LocalDate dueDate, String status) {}
    record Created(UUID id, String status) {}

    @Transactional(readOnly = true)
    Fine fine(UUID id, String subject) {
        return ownedFine(id, subject, false);
    }

    @Transactional
    Created submitReview(UUID fineId, String subject, String reason) {
        ownedFine(fineId, subject, true);
        UUID id = UUID.randomUUID();
        jdbc.update("""
                insert into fine_reviews (id, review_number, fine_id, applicant_id, reason, status,
                    submitted_at, version) values (?, ?, ?, ?, ?, 'SUBMITTED', ?, 0)
                """, id, id.toString(), fineId, subject, reason, now());
        audit(subject, "REVIEW_SUBMITTED", id);
        return new Created(id, "SUBMITTED");
    }

    @Transactional
    Created requestPayment(UUID fineId, String subject, BigDecimal amount, String currency, String key) {
        Fine fine = ownedFine(fineId, subject, true);
        if (!fine.currency().equals(currency) || amount.compareTo(fine.outstandingAmount()) > 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid payment amount or currency");
        }
        UUID id = UUID.randomUUID();
        try {
            jdbc.update("""
                    insert into payments (id, payment_reference, fine_id, amount, currency, status,
                        idempotency_key, created_at, version) values (?, ?, ?, ?, ?, 'PENDING', ?, ?, 0)
                    """, id, id.toString(), fineId, amount, currency, key, now());
        } catch (DuplicateKeyException ex) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Payment request already exists");
        }
        audit(subject, "PAYMENT_REQUESTED", id);
        return new Created(id, "PENDING");
    }

    @Transactional
    void assignReview(UUID id, String actorId, String officerId) {
        int updated = jdbc.update("""
                update fine_reviews set assigned_officer_id = ?, version = version + 1
                where id = ? and status = 'SUBMITTED'
                """, officerId, id);
        if (updated != 1) {
            throw notFound();
        }
        audit(actorId, "REVIEW_ASSIGNED", id);
    }

    @Transactional
    void decideReview(UUID id, String officerId, String decision, String reason) {
        int updated = jdbc.update("""
                update fine_reviews set status = ?, reviewer_id = ?, decision_reason = ?,
                    reviewed_at = ?, version = version + 1
                where id = ? and status = 'SUBMITTED' and assigned_officer_id = ?
                    and applicant_id <> ?
                    and exists (select 1 from fines where fines.id = fine_reviews.fine_id
                        and fines.person_id <> ?)
                """, decision, officerId, reason, now(), id, officerId, officerId, officerId);
        if (updated != 1) {
            throw notFound();
        }
        audit(officerId, "REVIEW_DECIDED", id);
    }

    private Fine ownedFine(UUID id, String subject, boolean lock) {
        String sql = """
                select id, fine_number, description, outstanding_amount, currency, issued_date, due_date, status
                from fines where id = ? and person_id = ?
                """ + (lock ? " for update" : "");
        List<Fine> fines = jdbc.query(sql, (rs, row) -> new Fine(
                rs.getObject("id", UUID.class), rs.getString("fine_number"), rs.getString("description"),
                rs.getBigDecimal("outstanding_amount"), rs.getString("currency"),
                rs.getObject("issued_date", LocalDate.class), rs.getObject("due_date", LocalDate.class),
                rs.getString("status")), id, subject);
        if (fines.isEmpty()) {
            throw notFound();
        }
        return fines.get(0);
    }

    private static OffsetDateTime now() {
        return OffsetDateTime.now(ZoneOffset.UTC);
    }

    private void audit(String actorId, String action, UUID resourceId) {
        jdbc.update("""
                insert into audit_events (id, actor_id, action, resource_id, created_at)
                values (?, ?, ?, ?, ?)
                """, UUID.randomUUID(), actorId, action, resourceId, now());
    }

    private static ResponseStatusException notFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND);
    }
}
