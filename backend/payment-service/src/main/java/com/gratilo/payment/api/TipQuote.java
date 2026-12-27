package com.gratilo.payment.api;
import io.micronaut.serde.annotation.Serdeable;
import java.math.BigDecimal;
@Serdeable public record TipQuote(long tipAmountMinor,long serviceFeeMinor,long totalAmountMinor,String currency,
 BigDecimal serviceFeePercent,long fixedFeeMinor,long recipientAmountMinor,boolean feeEstimated,long estimatedStripeFeeMinor,String feeEstimateBasis,
 int pricingVersion,BigDecimal platformFeePercent,long platformFeeMinor,String feesCollector,boolean recipientAmountEstimated,
 long platformFeeNetMinor,long platformFeeTaxMinor,BigDecimal platformFeeVatPercent,
 @io.micronaut.core.annotation.Nullable String quoteId, @io.micronaut.core.annotation.Nullable String tariffVersion,
 @io.micronaut.core.annotation.Nullable Integer participantCount, @io.micronaut.core.annotation.Nullable String poolVersion,
 @io.micronaut.core.annotation.Nullable String expiresAt) {
 public TipQuote(long tipAmountMinor,long serviceFeeMinor,long totalAmountMinor,String currency,
 BigDecimal serviceFeePercent,long fixedFeeMinor,long recipientAmountMinor,boolean feeEstimated,long estimatedStripeFeeMinor,String feeEstimateBasis,
 int pricingVersion,BigDecimal platformFeePercent,long platformFeeMinor,String feesCollector,boolean recipientAmountEstimated,
 long platformFeeNetMinor,long platformFeeTaxMinor,BigDecimal platformFeeVatPercent) {
  this(tipAmountMinor, serviceFeeMinor, totalAmountMinor, currency, serviceFeePercent, fixedFeeMinor, recipientAmountMinor, feeEstimated, estimatedStripeFeeMinor, feeEstimateBasis, pricingVersion, platformFeePercent, platformFeeMinor, feesCollector, recipientAmountEstimated, platformFeeNetMinor, platformFeeTaxMinor, platformFeeVatPercent, null,null,null,null,null);
 }
 public TipQuote(long tip,long surcharge,long total,String currency,BigDecimal percent,long fixed,long recipient,boolean estimated,long stripeFee,String basis,int version,BigDecimal platformPercent,long platformFee,String collector,boolean recipientEstimated){
  this(tip,surcharge,total,currency,percent,fixed,recipient,estimated,stripeFee,basis,version,platformPercent,platformFee,collector,recipientEstimated,platformFee,0,BigDecimal.ZERO);
 }
 public TipQuote(long tip,long surcharge,long total,String currency,BigDecimal percent,long fixed,long recipient,boolean estimated,long stripeFee,String basis,int version,BigDecimal platformPercent,long platformFee){
  this(tip,surcharge,total,currency,percent,fixed,recipient,estimated,stripeFee,basis,version,platformPercent,platformFee,"application",false);
 }
 public TipQuote(long tip,long surcharge,long total,String currency,BigDecimal percent,long fixed,long recipient,boolean estimated,long stripeFee,String basis){
  this(tip,surcharge,total,currency,percent,fixed,recipient,estimated,stripeFee,basis,2,BigDecimal.ZERO,0);
 }
 public long stripeFeeSurchargeMinor(){return serviceFeeMinor;}
 public long totalChargedMinor(){return totalAmountMinor;}
 public long recipientTotalMinor(){return recipientAmountMinor;}
}
