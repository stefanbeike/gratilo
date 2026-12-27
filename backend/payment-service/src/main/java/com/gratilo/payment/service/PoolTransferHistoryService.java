package com.gratilo.payment.service;

import com.gratilo.payment.api.PoolTransferResponse;
import com.gratilo.payment.repository.PoolTransferRepository;
import com.gratilo.payment.repository.TransactionRepository;
import io.micronaut.json.JsonMapper;
import jakarta.inject.Singleton;
import java.util.*;
import java.math.BigDecimal;
import java.math.RoundingMode;
import com.gratilo.payment.domain.PoolTransferEntity;

@Singleton
public class PoolTransferHistoryService {
    private final PoolTransferRepository transfers;
    private final TransactionRepository transactions;
    public PoolTransferHistoryService(PoolTransferRepository transfers, TransactionRepository transactions) {
        this.transfers = transfers; this.transactions = transactions;
    }
    public List<PoolTransferResponse> list(UUID userId) {
        return transfers.findByRecipientUserIdOrderByCreatedAtDesc(userId).stream().map(item -> {
            String poolName = "Team-Trinkgeld";
            UUID poolId=null;
            Long selected = null, distribution = null, commission=null,stripeFee=null,commissionNet=null,commissionTax=null;
            BigDecimal vatPercent=null;
            Boolean covered=null;
            var transaction = transactions.findById(item.getTransactionId()).orElse(null);
            Long frozenGross = null, frozenFee = null;
            boolean tiered = false;
            if (transaction != null) {
                try {
                    var metadata = JsonMapper.createDefault().readValue(transaction.getMetadata(), Map.class);
                    if ("SCT_SINGLE".equals(metadata.get("chargeModel"))) return null;
                    tiered = metadata.get("pricingVersion") instanceof Number n && n.intValue() == 19;
                    if (tiered && metadata.get("allocations") instanceof List<?> entries) {
                        for (var entry : entries) {
                            if (entry instanceof Map<?,?> row && userId.toString().equals(row.get("userId"))
                                    && row.get("gross") instanceof Number gross && row.get("fee") instanceof Number fee
                                    && gross.longValue() - fee.longValue() == item.getAmountMinor()) {
                                frozenGross = gross.longValue();
                                frozenFee = fee.longValue();
                            }
                        }
                    }
                    if (metadata.get("poolName") instanceof String name) poolName = name;
                    if (metadata.get("poolId") instanceof String id) poolId=UUID.fromString(id);
                } catch (Exception ignored) { }
                if (transaction.getAmountMinor() > 0) selected = transaction.getAmountMinor();
                try {
                    var pricing=TipPricingSnapshot.from(transaction);
                    long frozen = pricing.recipientMinor();
                    if(pricing.version()>=4){commission=pricing.platformFeeMinor();commissionNet=pricing.platformFeeNetMinor();commissionTax=pricing.platformFeeTaxMinor();vatPercent=pricing.platformFeeVatPercent();stripeFee=pricing.estimatedFeeMinor();covered=pricing.feeCovered();}
                    if (frozen > 0) distribution = frozen;
                } catch (IllegalStateException ignored) {
                    // Missing/corrupt historical pricing is unknown, never the recipient's amount.
                }
            }
            var frozen = transfers.findByTransactionId(item.getTransactionId());
            var historicalShare = historicalShare(item, frozen, distribution);
            Long gross = frozenGross, fee = frozenFee;
            if(!tiered&&historicalShare!=null&&transaction!=null)try{
                var pricing=TipPricingSnapshot.from(transaction);
                if(TipPricingSnapshot.isGrossFeeVersion(pricing.version())){gross=item.getAmountMinor();fee=0L;}
            }catch(IllegalStateException ignored){}
            if (!tiered&&gross==null&&historicalShare != null && selected != null) {
                try {
                    var weights = frozen.stream().map(row -> new PoolAllocation.Weight(row.getRecipientUserId(),row.getSharePercent())).toList();
                    var original = PoolAllocation.split(selected,weights).stream().filter(row -> row.userId().equals(userId)).findFirst().orElseThrow().amountMinor();
                    if (original >= item.getAmountMinor()) { gross=original;fee=original-item.getAmountMinor(); }
                } catch (RuntimeException invalid) { /* An unavailable historical breakdown stays unknown. */ }
            }
            return new PoolTransferResponse(item.getId(), item.getTransactionId(), poolName, item.getAmountMinor(),
                    item.getReversedAmountMinor(), item.getStatus(), item.getStripeTransferId(),
                    item.getStripeReversalId(), item.getCreatedAt(), item.getFailureCode(), item.getFundsAvailableAt(), item.getLastAttemptAt(),
                    historicalShare, distribution, selected, gross, fee, transaction == null || transaction.getStatus() == null ? null : transaction.getStatus().name(),commission,stripeFee,covered,poolId,commissionNet,commissionTax,vatPercent);
        }).filter(Objects::nonNull).toList();
    }

    /** Stored share_percent is an original weight, not necessarily an effective percentage. */
    private static BigDecimal historicalShare(PoolTransferEntity item, List<PoolTransferEntity> frozen, Long distribution) {
        if (distribution == null || frozen.isEmpty() || item.getId() == null || item.getTransactionId() == null || item.getSharePercent() == null) return null;
        var members = new HashSet<UUID>();
        var ids = new HashSet<UUID>();
        BigDecimal totalWeight = BigDecimal.ZERO;
        long amount = 0;
        boolean found = false;
        try {
            for (var row : frozen) {
                if (!item.getTransactionId().equals(row.getTransactionId()) || row.getId() == null || !ids.add(row.getId())
                        || row.getRecipientUserId() == null || !members.add(row.getRecipientUserId()) || row.getAmountMinor() <= 0
                        || row.getSharePercent() == null || row.getSharePercent().signum() <= 0
                        || row.getSharePercent().compareTo(BigDecimal.valueOf(100)) > 0) return null;
                if (item.getId().equals(row.getId())) {
                    if (!Objects.equals(item.getRecipientUserId(), row.getRecipientUserId())
                            || item.getSharePercent().compareTo(row.getSharePercent()) != 0) return null;
                    found = true;
                }
                amount = Math.addExact(amount, row.getAmountMinor());
                totalWeight = totalWeight.add(row.getSharePercent());
            }
            if (!found || amount != distribution) return null;
            var percent = item.getSharePercent().multiply(BigDecimal.valueOf(100)).divide(totalWeight, 4, RoundingMode.HALF_UP);
            return percent.signum() > 0 ? percent : null;
        } catch (ArithmeticException invalid) { return null; }
    }
}
