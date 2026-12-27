package com.gratilo.payment.service;

import com.gratilo.payment.api.TipQuote;
import io.micronaut.json.JsonMapper;
import jakarta.inject.Singleton;
import jakarta.persistence.EntityManager;
import jakarta.transaction.Transactional;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.*;

@Singleton
@io.micronaut.context.annotation.Requires(beans = EntityManager.class)
public class SctQuotes {
    private final EntityManager db;
    private final JsonMapper json;

    public SctQuotes(EntityManager db, JsonMapper json) {
        this.db = db;
        this.json = json;
    }

    record Snapshot(TipQuote price, String version, String payload, int count) {}

    Snapshot snapshot(PoolDistributionClient.Distribution pool, boolean single, long amount,
                      java.math.BigDecimal estimate, long fixed) throws Exception {
        var members = new TreeMap<String,String>();
        var users = new HashSet<UUID>();
        for (var member : pool.members()) {
            if (!member.active() || member.sharePercent() == 0) continue;
            if (member.membershipId() == null || !users.add(member.userId()) ||
                    !Double.isFinite(member.sharePercent()) || member.sharePercent() < 0 || member.sharePercent() > 100)
                throw new StripeCheckoutService.PoolNotReadyException();
            long weight = java.math.BigDecimal.valueOf(member.sharePercent()).movePointRight(2).longValueExact();
            if (members.put(member.membershipId().toString(), member.userId() + "/" + weight) != null)
                throw new StripeCheckoutService.PoolNotReadyException();
        }
        var price = SctTariff.price(amount, members.size(), estimate, fixed);
        var target = List.of(single ? "recipient" : "pool", pool.poolId().toString(), members);
        String version = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(json.writeValueAsString(target).getBytes(StandardCharsets.UTF_8)));
        String payload = json.writeValueAsString(Map.of("target", target, "version", version,
                "tariff", SctTariff.VERSION, "gross", amount, "fee", price.platformFeeMinor()));
        return new Snapshot(price, version, payload, members.size());
    }

    @Transactional
    public TipQuote issue(Snapshot snapshot) {
        String id = "sct_" + UUID.randomUUID();
        var expires = Instant.now().plusSeconds(900);
        db.createNativeQuery("insert into payment_mgmt.sct_quotes values (:id, cast(:data as jsonb), :expiry)")
                .setParameter("id", id).setParameter("data", snapshot.payload()).setParameter("expiry", expires).executeUpdate();
        var p = snapshot.price();
        return new TipQuote(p.tipAmountMinor(), 0, p.totalAmountMinor(), "EUR", p.serviceFeePercent(),
                p.fixedFeeMinor(), p.recipientAmountMinor(), false, p.estimatedStripeFeeMinor(), p.feeEstimateBasis(),
                19, p.platformFeePercent(), p.platformFeeMinor(), "application", false, p.platformFeeNetMinor(),
                p.platformFeeTaxMinor(), p.platformFeeVatPercent(), id, SctTariff.VERSION, snapshot.count(),
                snapshot.version(), expires.toString());
    }

    @Transactional
    public void verify(String id, Snapshot snapshot) {
        if (db.createNativeQuery("""
                select id from payment_mgmt.sct_quotes where id=:id and expires_at > clock_timestamp()
                and snapshot=cast(:data as jsonb) for update
                """).setParameter("id", id).setParameter("data", snapshot.payload()).getResultList().isEmpty())
            throw new StripeCheckoutService.QuoteChangedException();
    }

    @io.micronaut.scheduling.annotation.Scheduled(fixedDelay = "PT1H")
    @Transactional
    public void prune() {
        db.createNativeQuery("delete from payment_mgmt.sct_quotes where expires_at < now()").executeUpdate();
    }
}
