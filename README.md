# NSW Revenue and Fines API

This repository is an interview exercise, not an implementation of Revenue NSW
business rules. Actual eligibility and review outcomes may differ.

## Current status

The project currently contains the Maven application skeleton and initial Flyway
schema only. Fine, review, payment, notification and OAuth2 workflows are not
implemented. It is not suitable for deployment or real data.

Run the schema integration tests with Java 17 and Maven:

```shell
mvn test
```

The H2 database is in memory and is recreated when the application stops. Flyway
creates `fines`, `fine_reviews`, `payments`, `notifications` and `audit_events`.
Reviews, payments and notifications reference their fine; notifications can
also reference a review or payment.
