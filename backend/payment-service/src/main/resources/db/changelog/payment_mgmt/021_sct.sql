--liquibase formatted sql
--changeset gratilo:021-sct-quotes splitStatements:false
CREATE OR REPLACE FUNCTION payment_mgmt.guard_pricing_history() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 IF TG_TABLE_NAME = 'payment_fee_events' THEN RAISE EXCEPTION 'Financial events are append-only'; END IF;
 IF OLD.metadata->>'pricingVersion' IN ('3','4','5','6','7','8','9','10','11','12','13','14','15','16','17','18','19') AND
  (OLD.metadata IS DISTINCT FROM NEW.metadata OR OLD.amount_minor IS DISTINCT FROM NEW.amount_minor OR OLD.currency IS DISTINCT FROM NEW.currency) THEN
  RAISE EXCEPTION 'Frozen pricing must not be rewritten';
 END IF;
 RETURN NEW;
END;
$$;

CREATE TABLE payment_mgmt.sct_quotes (
    id varchar(40) PRIMARY KEY,
    snapshot jsonb NOT NULL,
    expires_at timestamptz NOT NULL
);
CREATE INDEX sct_quotes_expiry ON payment_mgmt.sct_quotes(expires_at);

--changeset gratilo:021-sct-events
CREATE TABLE payment_mgmt.sct_events (
    event_id varchar(255) PRIMARY KEY,
    attempts integer NOT NULL DEFAULT 0,
    next_attempt timestamptz NOT NULL DEFAULT now(),
    processed_at timestamptz
);
CREATE INDEX sct_events_due ON payment_mgmt.sct_events(next_attempt) WHERE processed_at IS NULL;
