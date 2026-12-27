package com.kayai.assistant

import org.junit.Assert.assertEquals
import org.junit.Test

class PhoneConfirmationPolicyTest {
    @Test fun acceptsExplicitHindiAndEnglishConfirmation() {
        assertEquals(PhoneConfirmationPolicy.Reply.CONFIRM, PhoneConfirmationPolicy.classify("haan", 1_000, 2_000))
        assertEquals(PhoneConfirmationPolicy.Reply.CONFIRM, PhoneConfirmationPolicy.classify("YES!", 1_000, 2_000))
        assertEquals(PhoneConfirmationPolicy.Reply.CONFIRM, PhoneConfirmationPolicy.classify("बिल्कुल", 1_000, 2_000))
    }

    @Test fun acknowledgementsAndImperativesAreNotApproval() {
        assertEquals(PhoneConfirmationPolicy.Reply.OTHER, PhoneConfirmationPolicy.classify("ok", 1_000, 2_000))
        assertEquals(PhoneConfirmationPolicy.Reply.OTHER, PhoneConfirmationPolicy.classify("theek hai", 1_000, 2_000))
        assertEquals(PhoneConfirmationPolicy.Reply.OTHER, PhoneConfirmationPolicy.classify("ठीक है", 1_000, 2_000))
        assertEquals(PhoneConfirmationPolicy.Reply.OTHER, PhoneConfirmationPolicy.classify("bhejo", 1_000, 2_000))
    }

    @Test fun recognizesExplicitCancellation() {
        assertEquals(PhoneConfirmationPolicy.Reply.CANCEL, PhoneConfirmationPolicy.classify("nahi", 1_000, 2_000))
        assertEquals(PhoneConfirmationPolicy.Reply.CANCEL, PhoneConfirmationPolicy.classify("मत भेजो", 1_000, 2_000))
    }

    @Test fun unrelatedNewCommandCannotApprovePendingAction() {
        assertEquals(PhoneConfirmationPolicy.Reply.OTHER, PhoneConfirmationPolicy.classify("Open WhatsApp", 1_000, 2_000))
        assertEquals(PhoneConfirmationPolicy.Reply.OTHER, PhoneConfirmationPolicy.classify("haan, send it tomorrow", 1_000, 2_000))
    }

    @Test fun expiresAfterOneMinuteAndRejectsClockRollback() {
        assertEquals(PhoneConfirmationPolicy.Reply.EXPIRED, PhoneConfirmationPolicy.classify("haan", 1_000, 61_001))
        assertEquals(PhoneConfirmationPolicy.Reply.EXPIRED, PhoneConfirmationPolicy.classify("haan", 2_000, 1_000))
    }

    @Test fun acceptsAtExactTimeoutBoundary() {
        assertEquals(PhoneConfirmationPolicy.Reply.CONFIRM, PhoneConfirmationPolicy.classify("haan", 1_000, 61_000))
    }
}
