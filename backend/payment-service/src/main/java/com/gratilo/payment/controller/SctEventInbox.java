package com.gratilo.payment.controller;

import com.gratilo.payment.domain.TransactionEntity;
import com.gratilo.payment.service.StripePaymentAuditClient;
import com.gratilo.payment.service.TipPricingSnapshot;
import io.micronaut.json.JsonMapper;
import io.micronaut.scheduling.annotation.Scheduled;
import jakarta.inject.Provider;
import jakarta.inject.Singleton;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import jakarta.transaction.Transactional;
import java.util.*;

@Singleton
@io.micronaut.context.annotation.Requires(beans = EntityManager.class)
public class SctEventInbox {
    private final EntityManager db;
    private final Provider<StripeWebhookController> handler;
    private final StripePaymentAuditClient stripe;
    private final JsonMapper json;

    public SctEventInbox(EntityManager db, Provider<StripeWebhookController> handler,
                         StripePaymentAuditClient stripe, JsonMapper json) {
        this.db = db;
        this.handler = handler;
        this.stripe = stripe;
        this.json = json;
    }

    private static Map<?,?> object(Map<?,?> event) {
        return event.get("data") instanceof Map<?,?> data && data.get("object") instanceof Map<?,?> value
                ? value : Map.of();
    }

    @Transactional
    public boolean accept(Map<?,?> event) {
        if (!(object(event).get("metadata") instanceof Map<?,?> meta)
                || !(meta.get("quote_id") instanceof String quote) || !quote.startsWith("sct_")) return false;
        if (!(event.get("id") instanceof String id) || !id.matches("evt_[A-Za-z0-9_]{1,251}"))
            throw new IllegalArgumentException("Invalid event ID");
        db.createNativeQuery("insert into payment_mgmt.sct_events(event_id) values (:id) on conflict do nothing")
                .setParameter("id", id).executeUpdate();
        return true;
    }

    // Claim and commit the retry deadline separately so a failed handler can roll back all financial writes.
    @Transactional
    public Optional<String> claim() {
        var ids = db.createNativeQuery("""
                select event_id from payment_mgmt.sct_events where processed_at is null and next_attempt <= now()
                order by next_attempt limit 1 for update skip locked
                """).getResultList();
        if (ids.isEmpty()) return Optional.empty();
        String id = ids.getFirst().toString();
        db.createNativeQuery("""
                update payment_mgmt.sct_events set attempts=attempts+1,
                next_attempt=now()+interval '60 seconds' * power(2,least(attempts,6)) where event_id=:id
                """).setParameter("id",id).executeUpdate();
        return Optional.of(id);
    }

    @Transactional(rollbackOn=Exception.class)
    public void process(String id) throws Exception {
        if (db.createNativeQuery("select event_id from payment_mgmt.sct_events where event_id=:id and processed_at is null for update")
                .setParameter("id",id).getResultList().isEmpty()) return;
        var event = stripe.get("/v1/events/" + id,null);
        var obj = object(event);
        if (!id.equals(event.get("id")) || !Boolean.FALSE.equals(event.get("livemode")) || event.get("account") != null
                || !(obj.get("metadata") instanceof Map<?,?> meta)) throw new IllegalStateException("Invalid platform event");
        var tx = db.find(TransactionEntity.class, UUID.fromString((String)meta.get("transaction_id")), LockModeType.PESSIMISTIC_WRITE);
        if (tx == null || tx.getProviderReference() == null || TipPricingSnapshot.from(tx).version() != 19
                || !tx.getIdempotencyKey().equals(meta.get("quote_id"))) throw new IllegalStateException("Unmatched SCT event");
        String type = Objects.toString(event.get("type"));
        if (type.equals("payment_intent.succeeded") || type.equals("checkout.session.async_payment_succeeded")
                || type.equals("checkout.session.completed") && "paid".equals(obj.get("payment_status"))) {
            var session = stripe.get("/v1/checkout/sessions/" + tx.getProviderReference() + "?expand%5B%5D=payment_intent.latest_charge",null);
            if (!verified(session, tx, type.startsWith("payment_intent.") ? obj.get("id") : obj.get("payment_intent")))
                throw new IllegalStateException("Capture unverified");
        }
        if (handler.get().processVerified(json.writeValueAsString(event),false).code() != 200)
            throw new IllegalStateException("Event rejected");
        db.createNativeQuery("update payment_mgmt.sct_events set processed_at=now() where event_id=:id")
                .setParameter("id",id).executeUpdate();
    }

    static boolean verified(Map<?,?> session, TransactionEntity tx, Object intentId) {
        return Boolean.FALSE.equals(session.get("livemode")) && tx.getProviderReference().equals(session.get("id"))
                && "paid".equals(session.get("payment_status")) && "complete".equals(session.get("status"))
                && session.get("payment_intent") instanceof Map<?,?> intent && intentId instanceof String id
                && id.equals(intent.get("id")) && "succeeded".equals(intent.get("status"))
                && intent.get("latest_charge") instanceof Map<?,?> charge && Boolean.TRUE.equals(charge.get("captured"))
                && Boolean.TRUE.equals(charge.get("paid")) && "eur".equals(charge.get("currency"))
                && charge.get("amount_captured") instanceof Number amount && amount.longValue() == tx.getAmountMinor()
                && ("gratilo_" + tx.getId()).equals(charge.get("transfer_group"));
    }

    @Singleton
    @io.micronaut.context.annotation.Requires(beans = EntityManager.class)
    public static class Worker {
        private final SctEventInbox inbox;
        private final StripePaymentAuditClient stripe;

        public Worker(SctEventInbox inbox, StripePaymentAuditClient stripe) {
            this.inbox = inbox;
            this.stripe = stripe;
        }

        @Scheduled(fixedDelay="PT5S")
        public void poll() {
            if (!stripe.configured()) return;
            for (int i = 0; i < 20; i++) {
                var id = inbox.claim();
                if (id.isEmpty()) return;
                try {
                    inbox.process(id.get());
                } catch (Exception failure) {
                    org.slf4j.LoggerFactory.getLogger(Worker.class).warn("SCT event retry category={}",failure.getClass().getSimpleName());
                }
            }
        }
    }
}
