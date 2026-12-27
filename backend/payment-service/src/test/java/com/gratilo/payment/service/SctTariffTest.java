package com.gratilo.payment.service;

import com.gratilo.payment.domain.TransactionEntity;
import io.micronaut.json.JsonMapper;
import java.math.BigDecimal;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SctTariffTest {
    private static final BigDecimal ESTIMATE = new BigDecimal("3.15");

    @Test void allTiersAndSnapshots() throws Exception {
        int[] rates = {5,5,5,6,7,8,9,10};
        for (int n = 1; n <= 8; n++) {
            for (long amount : new long[]{200, 300, 500, 2563, 210}) {
                var quote = SctTariff.price(amount, n, ESTIMATE, 25);
                long fee = 45 + (amount * rates[n-1] + 50) / 100;
                assertEquals(fee, quote.platformFeeMinor());
                assertEquals(amount - fee, quote.recipientAmountMinor());
                assertEquals(amount, quote.totalAmountMinor());
                var data = TipPricingSnapshot.metadata(quote, false);
                data.put("participantCount", n);
                var tx = new TransactionEntity();
                tx.setAmountMinor(amount);
                tx.setMetadata(JsonMapper.createDefault().writeValueAsString(data));
                var restored = TipPricingSnapshot.from(tx).quote();
                assertEquals(fee, restored.platformFeeMinor());
                assertEquals(amount - fee, restored.recipientAmountMinor());
                assertEquals(0, quote.platformFeeVatPercent().compareTo(restored.platformFeeVatPercent()));
            }
        }
        assertThrows(StripeCheckoutService.InvalidCheckoutRequestException.class, () -> SctTariff.price(199, 1, ESTIMATE, 25));
        for (int n : new int[]{0,9})
            assertThrows(StripeCheckoutService.PoolNotReadyException.class, () -> SctTariff.price(300,n,ESTIMATE,25));
    }

    @Test void regression2563WithUnequalWeightsAndStableRemainders() {
        var weights = new ArrayList<PoolAllocation.Weight>();
        for (int i = 1; i <= 3; i++)
            weights.add(new PoolAllocation.Weight(new UUID(0,i), BigDecimal.valueOf(i == 3 ? 50 : 25)));
        var quote = SctTariff.price(2563, 3, ESTIMATE, 25);
        var journal = new ArrayList<Map<String,Object>>();
        var shares = SctTariff.allocate(quote, weights, journal);
        assertEquals(List.of(641L,641L,1281L), journal.stream().map(row -> row.get("gross")).toList());
        assertEquals(List.of(43L,43L,87L), journal.stream().map(row -> row.get("fee")).toList());
        assertEquals(2390, shares.stream().mapToLong(PoolAllocation.Share::amountMinor).sum());
        Collections.reverse(weights);
        assertEquals(shares, SctTariff.allocate(quote, weights, new ArrayList<>()));
    }

    @Test void snapshotBindsMembershipAndWeightsEvenWhenTariffIsUnchanged() throws Exception {
        var quotes = new SctQuotes(null, JsonMapper.createDefault());
        UUID ref = UUID.randomUUID(), user = UUID.randomUUID();
        var admin = new PoolDistributionClient.Member(ref,"",0,true,ref);
        var active = new PoolDistributionClient.Member(user,"",100,true,UUID.randomUUID());
        var changed = new PoolDistributionClient.Member(user,"",100,true,UUID.randomUUID());
        var original = quotes.snapshot(new PoolDistributionClient.Distribution(ref,"",List.of(admin,active)),false,300,ESTIMATE,25);
        assertEquals(1,original.count());
        assertNotEquals(original.version(),quotes.snapshot(new PoolDistributionClient.Distribution(ref,"",List.of(changed)),false,300,ESTIMATE,25).version());
    }
}
