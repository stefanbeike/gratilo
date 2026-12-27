package com.gratilo.payment.service;

import com.gratilo.payment.api.TipQuote;
import java.math.BigDecimal;
import java.util.*;

final class SctTariff {
    static final String VERSION = "POOL_2026_12_20";

    static BigDecimal percent(long count) {
        if (count < 1 || count > 8) throw new StripeCheckoutService.PoolNotReadyException();
        return BigDecimal.valueOf(5 + Math.max(0, count - 3));
    }

    static TipQuote price(long amount, int count, BigDecimal stripeEstimate, long fixedEstimate) {
        if (amount < 200) throw new StripeCheckoutService.InvalidCheckoutRequestException();
        var rate = percent(count);
        long gross = 45 + TipPricing.platformFee(amount, rate);
        long tax = (gross * 19 + 59) / 119;
        return new TipQuote(amount, 0, amount, "EUR", stripeEstimate, fixedEstimate, amount - gross,
                false, TipPricing.serviceFeeMinor(amount, stripeEstimate, fixedEstimate),
                "Reguläre Zahlungskosten und Umsatzsteuer sind in der Servicegebühr enthalten.",
                19, rate, gross, "application", false, gross - tax, tax, TipPricing.DEFAULT_PLATFORM_VAT_PERCENT);
    }

    // Weight.userId is the stable membership key here, including for remainder ties.
    static List<PoolAllocation.Share> allocate(TipQuote price, List<PoolAllocation.Weight> weights,
                                               List<Map<String,Object>> journal) {
        var gross = PoolAllocation.split(price.tipAmountMinor(), weights);
        if (gross.stream().anyMatch(row -> row.amountMinor() == 0)) throw new TipPricing.NoDistributableTipException();
        var fees = PoolAllocation.split(price.platformFeeMinor(), gross.stream()
                .map(row -> new PoolAllocation.Weight(row.userId(), BigDecimal.valueOf(row.amountMinor()))).toList());
        var result = new ArrayList<PoolAllocation.Share>();
        for (int i = 0; i < gross.size(); i++) {
            var row = gross.get(i);
            long fee = fees.get(i).amountMinor();
            long net = row.amountMinor() - fee;
            if (net < 1) throw new TipPricing.NoDistributableTipException();
            journal.add(Map.of("membershipId", row.userId().toString(), "gross", row.amountMinor(), "fee", fee, "net", net));
            result.add(new PoolAllocation.Share(row.userId(), net));
        }
        return result;
    }
}
