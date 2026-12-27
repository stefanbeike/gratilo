package com.gratilo.payment.service;

import com.gratilo.payment.api.TipPaymentRequest;
import com.gratilo.payment.domain.*;
import com.gratilo.payment.repository.*;
import org.junit.jupiter.api.Test;
import java.lang.reflect.Proxy;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class PoolCheckoutTest {
    @Test void approvedFullCompensationIsAllocatedOnceAcrossMembers() throws Exception {
        for(boolean covered:new boolean[]{false,true})
            assertPoolCharge(covered,500,new java.math.BigDecimal("3.15"),List.of(20.0,30.0,50.0),"application",true);
    }
    @Test void memberFeeCollectorNeverChangesThePlatformPoolChargeOrItsSingleCommission() throws Exception {
        // A pool charge is always platform-scoped, even for a stripe-fee-collector recipient.
        for (boolean covered : new boolean[]{false, true})
            assertPoolCharge(covered, 2500, new java.math.BigDecimal("3.15"), List.of(50.0, 50.0), "stripe");
    }
    @Test void poolLimitsAreInclusiveAndApplyBeforeTheGuestSurcharge()throws Exception {
        for(long amount:new long[]{200,201,50000})for(boolean covered:new boolean[]{true,false})
            assertPoolCharge(covered,amount,new java.math.BigDecimal("3.15"));
        var limits=new PoolPaymentLimits(200,50000);
        for(long amount:new long[]{-1,0,199,50001,Long.MAX_VALUE})assertThrows(PoolPaymentLimits.InvalidPoolAmount.class,()->limits.validate(amount));
        assertThrows(IllegalArgumentException.class,()->new PoolPaymentLimits(100,50000));
        assertThrows(IllegalArgumentException.class,()->new PoolPaymentLimits(200,50001));
    }
    @Test void historicalOutOfRangePoolSessionResumesItsOriginalFortyFiveCentAgreement()throws Exception {
        UUID owner=UUID.randomUUID(), poolId=UUID.randomUUID();
        var tx=new TransactionEntity();tx.setId(UUID.randomUUID());tx.setAmountMinor(100000);tx.setType(TransactionType.TIP);
        tx.setProvider("STRIPE");tx.setProviderReference("cs_test_historical");tx.setStatus(TransactionStatus.PENDING);
        var old=new com.gratilo.payment.api.TipQuote(100000,3278,103278,"EUR",new java.math.BigDecimal("3.15"),25,99955,true,3278,"Historical",5,java.math.BigDecimal.ZERO,45);
        var data=TipPricingSnapshot.metadata(old,true);data.put("poolId",poolId.toString());data.put("chargeModel","POOL");
        tx.setMetadata(io.micronaut.json.JsonMapper.createDefault().writeValueAsString(data));var original=tx.getMetadata();
        var repo=proxy(TransactionRepository.class,(p,m,a)->{assertEquals("findByAccountUserIdAndIdempotencyKey",m.getName());return Optional.of(tx);});
        var allocations=proxy(PoolTransferRepository.class,(p,m,a)->{throw new AssertionError("Historical allocations must not be changed");});
        var poolClient=new PoolDistributionClient("http://localhost","fixture",true){@Override public Optional<Distribution> find(UUID requested){return Optional.of(new Distribution(poolId,"Old team",List.of(new Member(owner,"A",100,true)),owner));}};
        var service=new StripeCheckoutService(repo,null,null,"sk_test_fixture","http://localhost/success","http://localhost/cancel",new java.math.BigDecimal("3.15"),25,null,poolClient,allocations){
            @Override protected String stripeRequest(String path,String form,String key){assertNull(form);return "{\"id\":\"cs_test_historical\",\"livemode\":false,\"url\":\"https://checkout.stripe.com/old\"}";}
        };
        var result=service.createPool(poolId,new TipPaymentRequest(100000L,null,"old",true)).orElseThrow();
        assertEquals(5,result.quote().pricingVersion());assertEquals(45,result.quote().platformFeeMinor());assertEquals(99955,result.quote().recipientAmountMinor());
        assertEquals(original,tx.getMetadata());
    }
    @Test void manipulatedNewPoolAmountsAreRejectedBeforeProviderOrAllocationOperations()throws Exception{
        UUID owner=UUID.randomUUID(), poolId=UUID.randomUUID();
        var repo=proxy(TransactionRepository.class,(p,m,a)->{assertEquals("findByAccountUserIdAndIdempotencyKey",m.getName());return Optional.empty();});
        var allocations=proxy(PoolTransferRepository.class,(p,m,a)->{throw new AssertionError("No allocation writes");});
        var poolClient=new PoolDistributionClient("http://localhost","fixture",true){@Override public Optional<Distribution> find(UUID requested){return Optional.of(new Distribution(poolId,"Team",List.of(),owner));}};
        var service=new StripeCheckoutService(repo,null,null,"sk_test_fixture","http://localhost/success","http://localhost/cancel",new java.math.BigDecimal("3.15"),25,null,poolClient,allocations);
        for(long amount:new long[]{199,50001})for(boolean covered:new boolean[]{true,false}){
            assertThrows(PoolPaymentLimits.InvalidPoolAmount.class,()->service.createPool(UUID.randomUUID(),new TipPaymentRequest(amount,null,"invalid",covered)));
            var response=new com.gratilo.payment.controller.TipController(coordinator(service),service,new java.math.BigDecimal("3.15"),25)
                    .poolCheckout(UUID.randomUUID(),"false",new TipPaymentRequest(amount,null,"invalid",covered));
            assertEquals(io.micronaut.http.HttpStatus.BAD_REQUEST,response.getStatus());
        }
    }
    @Test void coveredChargePreservesPoolTipAndFeeSnapshot() throws Exception { assertPoolCharge(true); }
    @Test void uncoveredChargePreservesPoolTipWithoutSurcharge() throws Exception { assertPoolCharge(false); }
    @Test void configuredGrossUpIsSharedByPoolCheckoutsAtTenAndTwentyFiveEuros() throws Exception {
        for(long tip:new long[]{1000,2500})for(String rate:List.of("1.5","2.8","3.15"))for(boolean covered:new boolean[]{true,false})
            assertPoolCharge(covered,tip,new java.math.BigDecimal(rate));
    }
    private void assertPoolCharge(boolean covered) throws Exception { assertPoolCharge(covered,501,new java.math.BigDecimal("1.5")); }
    @Test void threeUnequalSharesUseTheNetBudgetOnceAndPreserveCents() throws Exception {
        assertPoolCharge(false,2500,new java.math.BigDecimal("3.15"),List.of(20.0,30.0,50.0));
        assertPoolCharge(true,2500,new java.math.BigDecimal("3.15"),List.of(20.0,30.0,50.0));
    }
    @Test void twentyFiveEurosDeductsPercentageCommissionOnceBeforeSplitting() throws Exception {
        assertPoolCharge(false,2500,new java.math.BigDecimal("3.15"));
    }
    @Test void tinySharesAreRejectedBeforeCheckoutOrAllocationWrites() {
        assertThrows(TipPricing.NoDistributableTipException.class,()->assertPoolCharge(false,200,new java.math.BigDecimal("3.15"),List.of(99.99,0.01)));
    }
    private void assertPoolCharge(boolean covered,long tip,java.math.BigDecimal rate) throws Exception {
        assertPoolCharge(covered,tip,rate,List.of(50.0,50.0));
    }
    private void assertPoolCharge(boolean covered,long tip,java.math.BigDecimal rate,List<Double> distribution) throws Exception {
        assertPoolCharge(covered,tip,rate,distribution,"application");
    }
    private void assertPoolCharge(boolean covered,long tip,java.math.BigDecimal rate,List<Double> distribution,String feeCollector) throws Exception {
        assertPoolCharge(covered,tip,rate,distribution,feeCollector,false);
    }
    private void assertPoolCharge(boolean covered,long tip,java.math.BigDecimal rate,List<Double> distribution,String feeCollector,boolean compensation) throws Exception {
        assertPoolCharge(covered,tip,rate,distribution,feeCollector,compensation,false,false);
    }

    @Test void sctCardOnlyForBothTargets() throws Exception {
        for (boolean single : List.of(true,false))
            assertPoolCharge(false, 300, new java.math.BigDecimal("3.15"), List.of(50d,50d), "application", true, true, single);
    }

    private void assertPoolCharge(boolean covered,long tip,java.math.BigDecimal rate,List<Double> distribution,
                                  String feeCollector,boolean compensation,boolean sct,boolean single) throws Exception {
        var expected=compensation ? TipPricing.compensationQuote(tip,covered,rate,25,TipPricing.DEFAULT_PLATFORM_PERCENT,TipPricing.DEFAULT_PLATFORM_VAT_PERCENT,true) : TipPricing.poolRecipientExtraVatQuote(tip,covered,rate,25,TipPricing.DEFAULT_PLATFORM_PERCENT,TipPricing.DEFAULT_PLATFORM_VAT_PERCENT);
        UUID owner = UUID.randomUUID(), first = new UUID(0,1), second = new UUID(0,2), third = new UUID(0,3);
        var members=new ArrayList<PoolDistributionClient.Member>();
        members.add(new PoolDistributionClient.Member(first,"A",distribution.get(0),true));
        members.add(new PoolDistributionClient.Member(second,"B",distribution.get(1),true));
        if(distribution.size()==3)members.add(new PoolDistributionClient.Member(third,"C",distribution.get(2),true));
        if (sct) members.replaceAll(m -> new PoolDistributionClient.Member(m.userId(),m.name(),m.sharePercent(),true,UUID.randomUUID()));
        UUID frozenPoolId=UUID.randomUUID();
        var poolClient = new PoolDistributionClient("http://localhost", "fixture", true) {
            @Override public Optional<Distribution> find(UUID id) { assertEquals(frozenPoolId,id);return Optional.of(new Distribution(frozenPoolId, "Team",
                    members,owner)); }
        };
        var accounts = accountRepository(Map.of(first, "acct_first", second, "acct_second",third,"acct_third"));
        var connect = new StripeConnectService("sk_test_fixture", "https://gratilo.test") {
            @Override public String retrieveAccount(String id) {
                return StripeAccountFixtures.changed("defaults.responsibilities",Map.of("fees_collector",feeCollector,"losses_collector",feeCollector),false)
                        .replace("acct_fixture", id);
            }
        };
        var recipients = new RecipientAvailability("http://localhost") { @Override public void requireEnabled(UUID userId) {} @Override public void requirePoolMemberEnabled(UUID userId) {} };
        var stored = new java.util.concurrent.atomic.AtomicReference<TransactionEntity>();
        var transactionRepo = proxy(TransactionRepository.class, (p, m, a) -> switch (m.getName()) {
            case "findByAccountUserIdAndIdempotencyKey" -> Optional.ofNullable(stored.get());
            case "findById" -> Optional.ofNullable(stored.get()).filter(tx -> tx.getId().equals(a[0]));
            case "save", "update" -> { var tx = (TransactionEntity) a[0]; if (tx.getId() == null) tx.setId(UUID.randomUUID()); stored.set(tx); yield tx; }
            default -> defaultValue(m.getReturnType());
        });
        var snapshots = new ArrayList<PoolTransferEntity>();
        var transferRepo = proxy(PoolTransferRepository.class, (p, m, a) -> switch (m.getName()) {
            case "save" -> { snapshots.add((PoolTransferEntity) a[0]); yield a[0]; }
            case "findByTransactionId" -> snapshots.stream().filter(row -> row.getTransactionId().equals(a[0])).toList();
            case "findByStatus" -> snapshots.stream().filter(row -> row.getStatus().equals(a[0])).toList();
            case "update" -> a[0];
            default -> defaultValue(m.getReturnType());
        });
        var auditRows=new HashMap<UUID,PaymentFeeAuditEntity>();
        var auditRepository=proxy(PaymentFeeAuditRepository.class,(p,m,a)->switch(m.getName()){
            case "findById" -> Optional.ofNullable(auditRows.get(a[0]));
            case "save" -> {var row=(PaymentFeeAuditEntity)a[0];auditRows.put(row.getTransactionId(),row);yield row;}
            default -> throw new AssertionError(m.getName());
        });
        var feeAudit=new StripeFeeAuditService(auditRepository,transactionRepo,"sk_test_fixture");
        var calls = new ArrayList<String>();
        var service = new StripeCheckoutService(transactionRepo, accounts, connect, "sk_test_fixture",
                "https://gratilo.test/pay/success?session_id={CHECKOUT_SESSION_ID}", "https://gratilo.test/pay/cancelled",
                rate, 25, recipients, poolClient, transferRepo, feeAudit) {
            @Override protected String stripeRequest(String path, String form, String key, String account) {
                assertNull(account, "Pool charges must never use a Connected Account header");
                return stripeRequest(path,form,key);
            }
            @Override protected String stripeRequest(String path, String form, String key) {
                calls.add(path + " " + Objects.toString(form, ""));
                return "{\"livemode\":false,\"id\":\"cs_test_pool\",\"url\":\"https://checkout.stripe.com/test\"}";
            }
        };
        var fullAuditStore=new StripePaymentAuditorTest.MemoryStore();
        service.paymentAuditor=new StripePaymentAuditor(fullAuditStore,new StripePaymentAuditorTest.FakeClient(),null);
        service.fullFeeCompensationEnabled=compensation;
        if (sct) {
            service.sctWeb = true;
            service.sctQuotes = new SctQuotes(null,io.micronaut.json.JsonMapper.createDefault()) {
                @Override public void verify(String id, Snapshot snapshot) {
                    assertEquals("sct_fixture",id);
                    assertEquals(single ? 1 : 2,snapshot.count());
                }
            };
            var request = new TipPaymentRequest(300L,null,"sct_fixture",false,300L,240L);
            var result = (single ? service.create(first,request) : service.createPool(frozenPoolId,request)).orElseThrow();
            assertEquals(19,result.quote().pricingVersion());
            assertEquals(single ? 1 : 2,snapshots.size());
            assertEquals(240,snapshots.stream().mapToLong(PoolTransferEntity::getAmountMinor).sum());
            assertEquals(240,TipPricingSnapshot.from(stored.get()).recipientMinor());
            var metadata = com.gratilo.payment.api.TransactionResponse.from(stored.get()).metadata();
            assertFalse(metadata.contains("allocations"));
            assertFalse(metadata.contains("sct_fixture"));
            String payload = java.net.URLDecoder.decode(calls.getFirst(),java.nio.charset.StandardCharsets.UTF_8);
            assertTrue(payload.contains("payment_method_types[0]=card"));
            assertTrue(payload.contains("payment_intent_data[metadata][quote_id]=sct_fixture"));
            for (String forbidden : List.of("on_behalf_of","application_fee_amount","transfer_data","paypal"))
                assertFalse(payload.contains(forbidden));
            return;
        }
        assertThrows(StripeCheckoutService.PoolNotReadyException.class,()->service.createPool(frozenPoolId,
                new TipPaymentRequest(tip,"Team danke","wrong-target",covered,null,null,UUID.randomUUID())));
        assertTrue(calls.isEmpty());assertNull(stored.get());assertTrue(snapshots.isEmpty());
        var response = service.createPool(frozenPoolId, new TipPaymentRequest(tip, "Team danke", "pool-key", covered,null,null,frozenPoolId)).orElseThrow();
        assertEquals(owner,stored.get().getAccountUserId(),"Pool transactions remain attached to their actual owner for legacy payment and audit records");
        assertThrows(StripeCheckoutService.CheckoutConflictException.class,()->service.createPool(frozenPoolId,
                new TipPaymentRequest(tip,"Team danke","pool-key",covered,null,null,UUID.randomUUID())));
        assertEquals("https://checkout.stripe.com/test", response.checkoutUrl());
        var form = calls.getFirst();
        assertTrue(form.contains("metadata%5Bcheckout_key%5D=pool-key"));
        assertTrue(form.contains("payment_intent_data%5Bmetadata%5D%5Bcheckout_key%5D=pool-key"));
        assertTrue(form.contains("line_items%5B0%5D%5Bprice_data%5D%5Bunit_amount%5D="+expected.totalAmountMinor()));
        assertTrue(form.contains("payment_intent_data%5Btransfer_group%5D=gratilo_"));
        assertFalse(form.contains("transfer_data%5Bdestination%5D"));
        assertFalse(form.contains("application_fee_amount"));
        assertFalse(form.contains("payment_method_types"));
        service.createPool(frozenPoolId,new TipPaymentRequest(tip,"Team danke","pool-key",covered));
        assertEquals(1,calls.stream().filter(c->c.contains("unit_amount")).count());
        assertEquals(distribution.size(), snapshots.size());
        assertEquals(expected,response.quote());
        var fullAudit=fullAuditStore.find(stored.get().getId()).orElseThrow();assertEquals("POOL",fullAudit.getPaymentType());assertEquals("cs_test_pool",fullAudit.getCheckoutSessionId());assertEquals(1,fullAuditStore.rows.size());
        assertEquals(expected.recipientAmountMinor(),TipPricingSnapshot.from(stored.get()).recipientMinor());
        if(tip==2500&&rate.toString().equals("3.15")) {
            var actual=snapshots.stream().sorted(java.util.Comparator.comparing(a->a.getRecipientUserId().toString())).map(PoolTransferEntity::getAmountMinor).toList();
            assertEquals(distribution.size()==3?(covered?List.of(487L,731L,1219L):List.of(466L,699L,1165L)):(covered?List.of(1219L,1218L):List.of(1165L,1165L)),actual);
        }
        assertEquals(1,auditRows.size());var audit=auditRows.get(stored.get().getId());
        assertEquals(expected.totalAmountMinor(),audit.getChargedMinor());assertEquals(expected.serviceFeeMinor(),audit.getSurchargeMinor());
        assertEquals("Team danke",stored.get().getDescription());
        assertTrue(snapshots.stream().allMatch(PoolTransferEntity::isSettlementApproved));
        assertEquals(expected.recipientAmountMinor(), snapshots.stream().mapToLong(PoolTransferEntity::getAmountMinor).sum());
        assertTrue(snapshots.stream().allMatch(item -> item.getStatus().equals("PENDING")));
    }

    @Test void blocksTheWholePoolUntilEveryRequiredMemberIsReadyWithoutRedistribution() throws Exception {
        UUID owner=UUID.randomUUID(), other=UUID.randomUUID();
        var pool=new PoolDistributionClient("http://localhost", "fixture", true) {
            @Override public Optional<Distribution> find(UUID id) { return Optional.of(new Distribution(UUID.randomUUID(), "Team", List.of(new Member(owner,"A",50,true),new Member(other,"B",50,true)))); }
        };
        var ready=new java.util.concurrent.atomic.AtomicBoolean(false);
        var connect=new StripeConnectService("sk_test_fixture", "http://localhost") {
            @Override public String retrieveAccount(String id) { return StripeAccountFixtures.readyJson().replace("acct_fixture",id).replace("active", id.equals("acct_second") && !ready.get() ? "pending" : "active").replace("\"payouts\":{\"status\":\"active\"}","\"payouts\":{\"status\":\"pending\"}"); }
        };
        var recipients=new RecipientAvailability("http://localhost") { @Override public void requireEnabled(UUID id) { throw new AssertionError("Pool cannot depend on personal link"); } @Override public void requirePoolMemberEnabled(UUID id) {} };
        var txRepo=proxy(TransactionRepository.class,(p,m,a)->{if(m.getName().equals("findByAccountUserIdAndIdempotencyKey"))return Optional.empty();throw new AssertionError("No writes before eligibility");});
        var transferRepo=proxy(PoolTransferRepository.class,(p,m,a)->{throw new AssertionError("No allocations before eligibility");});
        var service=new StripeCheckoutService(txRepo,accountRepository(Map.of(owner,"acct_first",other,"acct_second")),connect,"sk_test_fixture","http://localhost/pay/success","http://localhost/pay/cancelled",new java.math.BigDecimal("1.5"),25,recipients,pool,transferRepo);
        assertFalse(service.checkPoolEligibility(owner));
        assertThrows(StripeCheckoutService.PoolNotReadyException.class,()->service.createPool(owner,new TipPaymentRequest(1000L,"Danke","pool-blocked",true)));
        ready.set(true);
        assertTrue(service.checkPoolEligibility(owner));
    }

    @Test void transientRecipientProfileFailureReturnsUnknownInsteadOfConfirmedPoolBlock()throws Exception{
        UUID owner=UUID.randomUUID(),poolId=UUID.randomUUID();
        var pool=new PoolDistributionClient("http://localhost","fixture",true){@Override public Optional<Distribution> find(UUID id){return Optional.of(new Distribution(poolId,"Team",List.of(new Member(owner,"A",100,true)),owner));}};
        var accounts=accountRepository(Map.of(owner,"acct_owner"));
        var stripe=new StripeConnectService("sk_test_fixture","http://localhost"){@Override public String retrieveAccount(String id){return StripeAccountFixtures.readyJson().replace("acct_fixture",id);}};
        var recipient=new RecipientAvailability("http://localhost"){@Override public void requirePoolMemberEnabled(UUID id){throw new IllegalStateException("user service HTTP 503");}};
        var transactions=proxy(TransactionRepository.class,(p,m,a)->switch(m.getName()){
            case "findByAccountUserIdAndIdempotencyKey","findById"->Optional.empty();default->defaultValue(m.getReturnType());});
        var allocations=proxy(PoolTransferRepository.class,(p,m,a)->{throw new AssertionError("Unknown eligibility must not create allocations");});
        var service=new StripeCheckoutService(transactions,accounts,stripe,"sk_test_fixture","http://localhost/success","http://localhost/cancel",new java.math.BigDecimal("1.5"),25,recipient,pool,allocations);
        assertThrows(StripeCheckoutService.PoolEligibilityUnavailableException.class,()->service.createPool(poolId,new TipPaymentRequest(1000L,"Danke","unknown-status",false,null,null,poolId)));
        var response=new com.gratilo.payment.controller.TipController(coordinator(service),service,new java.math.BigDecimal("1.5"),25).poolCheckout(poolId,"false",new TipPaymentRequest(1000L,"Danke","unknown-status-http",false,null,null,poolId));
        assertEquals(io.micronaut.http.HttpStatus.SERVICE_UNAVAILABLE,response.getStatus());assertEquals("POOL_ELIGIBILITY_UNKNOWN",((Map<?,?>)response.body()).get("code"));
    }

    private static ConnectedAccountRepository accountRepository(Map<UUID, String> ids) {
        return proxy(ConnectedAccountRepository.class, (proxy, method, args) -> {
            if (method.getName().equals("findByUserId")) {
                String accountId = ids.get((UUID) args[0]);
                if (accountId == null) return Optional.empty();
                var account = new ConnectedAccountEntity(); account.setUserId((UUID) args[0]); account.setStripeAccountId(accountId);
                return Optional.of(account);
            }
            if (method.getName().equals("update")) return args[0];
            return defaultValue(method.getReturnType());
        });
    }

    @SuppressWarnings("unchecked")
    private static <T> T proxy(Class<T> type, java.lang.reflect.InvocationHandler handler) {
        return (T) Proxy.newProxyInstance(type.getClassLoader(), new Class[]{type}, handler);
    }

    private static Object defaultValue(Class<?> type) {
        if (type == Optional.class) return Optional.empty();
        if (type == List.class) return List.of();
        if (type == boolean.class) return false;
        if (type == int.class) return 0;
        if (type == long.class) return 0L;
        return null;
    }
    private static jakarta.inject.Provider<PoolCheckoutCoordinator> coordinator(StripeCheckoutService service)throws Exception{
        var coordinator=org.mockito.Mockito.mock(PoolCheckoutCoordinator.class);
        org.mockito.Mockito.when(coordinator.create(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any())).thenAnswer(call->service.createPool(call.getArgument(0),call.getArgument(1)));
        return ()->coordinator;
    }
}
