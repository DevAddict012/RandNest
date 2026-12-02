package com.example.bank_system.domain.util;

import org.junit.Test;
import static org.junit.Assert.*;

/**
 * Pure JUnit tests for MoneyParser — no emulator needed.
 * Run with: .\gradlew.bat testDebugUnitTest
 */
public class MoneyParserTest {

    // -------------------------------------------------------------------------
    // Valid inputs
    // -------------------------------------------------------------------------

    @Test public void integer_parsesCorrectly() {
        assertEquals(100000L, MoneyParser.parsePositivePostingCents("1000"));
    }

    @Test public void oneDecimal_parsesCorrectly() {
        assertEquals(10050L, MoneyParser.parsePositivePostingCents("100.5"));
    }

    @Test public void twoDecimals_parsesCorrectly() {
        assertEquals(12575L, MoneyParser.parsePositivePostingCents("125.75"));
    }

    @Test public void smallestValidAmount() {
        assertEquals(1L, MoneyParser.parsePositivePostingCents("0.01"));
    }

    @Test public void maxPostingAmount() {
        assertEquals(MoneyParser.MAX_POSTING_CENTS,
                MoneyParser.parsePositivePostingCents("10000000"));
    }

    @Test public void zero_allowedForReserve() {
        assertEquals(0L, MoneyParser.parseNonNegativeReserveCents("0"));
    }

    @Test public void emptyString_zeroForReserve() {
        assertEquals(0L, MoneyParser.parseNonNegativeReserveCents(""));
    }

    @Test public void nullInput_zeroForReserve() {
        assertEquals(0L, MoneyParser.parseNonNegativeReserveCents(null));
    }

    // -------------------------------------------------------------------------
    // Invalid inputs — posting amounts
    // -------------------------------------------------------------------------

    @Test public void zero_rejectedForPosting() {
        try {
            MoneyParser.parsePositivePostingCents("0");
            fail("Should throw");
        } catch (IllegalArgumentException e) {
            assertEquals("error_amount_must_be_positive", e.getMessage());
        }
    }

    @Test public void negative_rejected() {
        try {
            MoneyParser.parsePositivePostingCents("-1");
            fail("Should throw");
        } catch (IllegalArgumentException e) {
            assertEquals("error_amount_invalid", e.getMessage());
        }
    }

    @Test public void blank_rejected() {
        try {
            MoneyParser.parsePositivePostingCents("   ");
            fail("Should throw");
        } catch (IllegalArgumentException e) {
            assertEquals("error_amount_required", e.getMessage());
        }
    }

    @Test public void null_rejected() {
        try {
            MoneyParser.parsePositivePostingCents(null);
            fail("Should throw");
        } catch (IllegalArgumentException e) {
            assertEquals("error_amount_required", e.getMessage());
        }
    }

    @Test public void threeDecimalPlaces_rejected() {
        try {
            MoneyParser.parsePositivePostingCents("12.345");
            fail("Should throw");
        } catch (IllegalArgumentException e) {
            assertEquals("error_amount_invalid", e.getMessage());
        }
    }

    @Test public void currencySymbol_rejected() {
        try {
            MoneyParser.parsePositivePostingCents("R100");
            fail("Should throw");
        } catch (IllegalArgumentException e) {
            assertEquals("error_amount_invalid", e.getMessage());
        }
    }

    @Test public void commaThousandSeparator_rejected() {
        try {
            MoneyParser.parsePositivePostingCents("1,000");
            fail("Should throw");
        } catch (IllegalArgumentException e) {
            assertEquals("error_amount_invalid", e.getMessage());
        }
    }

    @Test public void exponentNotation_rejected() {
        try {
            MoneyParser.parsePositivePostingCents("1e3");
            fail("Should throw");
        } catch (IllegalArgumentException e) {
            assertEquals("error_amount_invalid", e.getMessage());
        }
    }

    @Test public void aboveMaxPosting_rejected() {
        try {
            MoneyParser.parsePositivePostingCents("10000001");
            fail("Should throw");
        } catch (IllegalArgumentException e) {
            assertEquals("error_amount_too_large", e.getMessage());
        }
    }

    @Test public void leadingDot_rejected() {
        try {
            MoneyParser.parsePositivePostingCents(".50");
            fail("Should throw");
        } catch (IllegalArgumentException e) {
            assertEquals("error_amount_invalid", e.getMessage());
        }
    }

    // -------------------------------------------------------------------------
    // OperationPayload canonical JSON determinism
    // -------------------------------------------------------------------------

    @Test public void canonicalJson_sameTwice_identicalBytes() {
        com.example.bank_system.domain.model.OperationPayload p =
            com.example.bank_system.domain.model.OperationPayload.funding(
                "acct-uuid-123", 100000L, "opening funds", null);
        assertEquals(p.toCanonicalJson(), p.toCanonicalJson());
    }

    @Test public void canonicalJson_differentAmount_differentHash() {
        com.example.bank_system.domain.model.OperationPayload p1 =
            com.example.bank_system.domain.model.OperationPayload.funding(
                "acct-uuid-123", 100000L, null, null);
        com.example.bank_system.domain.model.OperationPayload p2 =
            com.example.bank_system.domain.model.OperationPayload.funding(
                "acct-uuid-123", 200000L, null, null);
        assertNotEquals(p1.toCanonicalJson(), p2.toCanonicalJson());
    }
}
