package com.gratilo.payment.controller;

import com.gratilo.payment.domain.TransactionEntity;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SctEventInboxTest {
    @Test void requiresCapturedChargeForTheSamePayment() {
        var tx = new TransactionEntity();
        tx.setId(UUID.randomUUID());
        tx.setProviderReference("cs_test_fixture");
        tx.setAmountMinor(300);
        var charge = new HashMap<String,Object>(Map.of("paid",true,"captured",true,"amount_captured",300,
                "currency","eur","transfer_group","gratilo_"+tx.getId()));
        var session = Map.of("id",tx.getProviderReference(),"livemode",false,"payment_status","paid",
                "status","complete","payment_intent",Map.of("id","pi_fixture","status","succeeded","latest_charge",charge));
        assertTrue(SctEventInbox.verified(session,tx,"pi_fixture"));
        assertFalse(SctEventInbox.verified(session,tx,"pi_wrong"));
        charge.put("captured",false);
        assertFalse(SctEventInbox.verified(session,tx,"pi_fixture"));
        charge.put("captured",true);
        charge.put("amount_captured",299);
        assertFalse(SctEventInbox.verified(session,tx,"pi_fixture"));
    }
}
