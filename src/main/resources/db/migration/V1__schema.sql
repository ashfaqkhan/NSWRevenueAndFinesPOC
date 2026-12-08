CREATE TABLE fines (
    id UUID PRIMARY KEY,
    fine_number VARCHAR(100) NOT NULL UNIQUE,
    person_id VARCHAR(100) NOT NULL,
    offence_code VARCHAR(100) NOT NULL,
    description VARCHAR(1000) NOT NULL,
    original_amount DECIMAL(19,2) NOT NULL CHECK (original_amount > 0),
    outstanding_amount DECIMAL(19,2) NOT NULL CHECK (outstanding_amount >= 0 AND outstanding_amount <= original_amount),
    currency VARCHAR(3) NOT NULL,
    issued_date DATE NOT NULL,
    due_date DATE NOT NULL,
    status VARCHAR(32) NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL,
    version BIGINT NOT NULL
);
CREATE INDEX idx_fines_person ON fines(person_id);
CREATE INDEX idx_fines_status ON fines(status);

CREATE TABLE fine_reviews (
    id UUID PRIMARY KEY,
    review_number VARCHAR(100) NOT NULL UNIQUE,
    fine_id UUID NOT NULL REFERENCES fines(id),
    applicant_id VARCHAR(100) NOT NULL,
    reason VARCHAR(2000) NOT NULL,
    status VARCHAR(32) NOT NULL,
    submitted_at TIMESTAMP WITH TIME ZONE NOT NULL,
    reviewed_at TIMESTAMP WITH TIME ZONE,
    reviewer_id VARCHAR(100),
    decision_reason VARCHAR(2000),
    version BIGINT NOT NULL
);
CREATE INDEX idx_reviews_fine ON fine_reviews(fine_id);
CREATE INDEX idx_reviews_status ON fine_reviews(status);
CREATE INDEX idx_reviews_applicant ON fine_reviews(applicant_id);

CREATE TABLE payments (
    id UUID PRIMARY KEY,
    payment_reference VARCHAR(100) NOT NULL UNIQUE,
    fine_id UUID NOT NULL REFERENCES fines(id),
    amount DECIMAL(19,2) NOT NULL CHECK (amount > 0),
    currency VARCHAR(3) NOT NULL,
    status VARCHAR(32) NOT NULL,
    idempotency_key VARCHAR(100) NOT NULL UNIQUE,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    completed_at TIMESTAMP WITH TIME ZONE,
    failure_reason VARCHAR(2000),
    version BIGINT NOT NULL
);
CREATE INDEX idx_payments_fine ON payments(fine_id);

CREATE TABLE notifications (
    id UUID PRIMARY KEY,
    recipient_id VARCHAR(100) NOT NULL,
    fine_id UUID NOT NULL REFERENCES fines(id),
    review_id UUID REFERENCES fine_reviews(id),
    payment_id UUID REFERENCES payments(id),
    notification_type VARCHAR(32) NOT NULL,
    message VARCHAR(2000) NOT NULL,
    status VARCHAR(32) NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    sent_at TIMESTAMP WITH TIME ZONE
);
CREATE INDEX idx_notifications_fine ON notifications(fine_id);
CREATE INDEX idx_notifications_review ON notifications(review_id);
CREATE INDEX idx_notifications_payment ON notifications(payment_id);
CREATE INDEX idx_notifications_recipient ON notifications(recipient_id);

CREATE TABLE audit_events (
    id UUID PRIMARY KEY,
    actor_id VARCHAR(100) NOT NULL,
    action VARCHAR(100) NOT NULL,
    resource_id UUID NOT NULL,
    details VARCHAR(2000),
    created_at TIMESTAMP WITH TIME ZONE NOT NULL
);
