package os.rovian.defender

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import os.rovian.defender.calls.CallRules
import os.rovian.defender.calls.GuardLevel
import os.rovian.defender.calls.IncomingCall
import os.rovian.defender.calls.Reason
import os.rovian.defender.calls.Verification

class CallRulesTest {
    private val now = 1_800_000_000_000L
    private fun decide(
        number: String? = "+27825550100", hidden: Boolean = false, v: Verification = Verification.NOT_VERIFIED,
        level: GuardLevel = GuardLevel.STANDARD, blockHidden: Boolean = false, blocked: Set<String> = emptySet(),
        allowed: Set<String> = emptySet(), recent: Map<String, Long> = emptyMap(), home: String? = "27", contact: Boolean = false,
    ) = CallRules.decide(IncomingCall(number, hidden, v, contact), level, blockHidden, blocked, allowed, recent, home, now)

    @Test fun anOrdinaryUnknownLocalCallRings() = assertFalse(decide().block)

    @Test fun aFakedCallerIdIsStoppedInStandard() {
        val r = decide(v = Verification.FAILED)
        assertTrue(r.block); assertEquals(Reason.SPOOFED, r.reason)
    }

    @Test fun aFakedNumberIsNeverTextedBack() = assertFalse(Reason.SPOOFED.textBackAllowed)

    @Test fun offStillStopsBlockedNumbersButNothingElse() {
        assertTrue(decide(level = GuardLevel.OFF, blocked = setOf("0825550100")).block)
        assertFalse(decide(level = GuardLevel.OFF, v = Verification.FAILED).block)
    }

    @Test fun blockedNumbersMatchInEitherFormat() {
        val r = decide(number = "+27 82 555 0100", blocked = setOf("082 555 0100"))
        assertTrue(r.block); assertEquals(Reason.BLOCKED, r.reason)
    }

    @Test fun allowedNumbersAlwaysRingEvenIfFaked() = assertFalse(decide(v = Verification.FAILED, allowed = setOf("0825550100")).block)

    @Test fun contactsAlwaysRing() = assertFalse(decide(level = GuardLevel.CONTACTS, contact = true, v = Verification.FAILED).block)

    @Test fun hiddenNumbersOnlyStoppedWhenAsked() {
        assertFalse(decide(number = null, hidden = true).block)
        val r = decide(number = null, hidden = true, blockHidden = true)
        assertTrue(r.block); assertEquals(Reason.HIDDEN, r.reason)
    }

    @Test fun strictStopsForeignUnknownNumbersButNotLocalOnes() {
        val r = decide(number = "+2348012345678", level = GuardLevel.STRICT)
        assertTrue(r.block); assertEquals(Reason.INTERNATIONAL, r.reason)
        assertFalse(decide(number = "+27825550100", level = GuardLevel.STRICT).block)
        assertFalse(decide(number = "0825550100", level = GuardLevel.STRICT).block)
    }

    @Test fun strictWithoutAKnownHomeCountryDoesNotGuess() = assertFalse(decide(number = "+2348012345678", level = GuardLevel.STRICT, home = null).block)

    @Test fun contactsOnlyStopsEveryoneElse() {
        val r = decide(level = GuardLevel.CONTACTS)
        assertTrue(r.block); assertEquals(Reason.NOT_A_CONTACT, r.reason)
    }

    @Test fun aSecondCallWithinThreeMinutesGetsThrough() {
        assertFalse(decide(level = GuardLevel.CONTACTS, recent = mapOf("+27825550100" to now - 60_000)).block)
        assertTrue(decide(level = GuardLevel.CONTACTS, recent = mapOf("+27825550100" to now - 10 * 60_000)).block)
    }

    @Test fun aRepeatCallDoesNotGetPastAFakedCallerId() =
        assertTrue(decide(v = Verification.FAILED, recent = mapOf("+27825550100" to now - 30_000)).block)

    @Test fun normalizesInternationalPrefixes() {
        assertEquals("+27825550100", CallRules.normalize("0027 82 555 0100"))
        assertEquals("+27825550100", CallRules.normalize("+27 (82) 555-0100"))
        assertEquals("0825550100", CallRules.normalize("082 555 0100"))
    }

    @Test fun shortNumbersDoNotMatchByTheirEnds() = assertFalse(CallRules.same("112", "+27112"))

    @Test fun callingCodesCoverHomeCountries() {
        assertEquals("27", CallRules.callingCodes["za"])
        assertEquals("1", CallRules.callingCodes["us"])
        assertEquals("44", CallRules.callingCodes["gb"])
    }
}
