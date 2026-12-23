package os.rovian.defender.calls

/**
 * Call Guard's decisions, kept free of Android so they can be tested. Every reason is something real the phone
 * knows about the call: what the network said about its caller ID, whether the number was hidden, where it's from,
 * and your own lists. There is no made-up scam score.
 */
enum class GuardLevel(val label: String, val blurb: String) {
    OFF("Off", "Calls ring as normal. Numbers you block are still stopped."),
    STANDARD("Standard", "Stops calls whose caller ID your network says is faked, and numbers you've blocked."),
    STRICT("Strict", "Also stops unknown numbers from other countries. Someone who calls twice within 3 minutes gets through."),
    CONTACTS("Contacts only", "Only people in your contacts ring. Someone who calls twice within 3 minutes gets through.");

    companion object { fun of(s: String?) = entries.firstOrNull { it.name == s } ?: STANDARD }
}

/** What the network said about the caller ID (STIR/SHAKEN, Android 11 and later). */
enum class Verification { PASSED, FAILED, NOT_VERIFIED }

data class IncomingCall(
    /** The number as Android gives it, or null when the caller hid it. */
    val number: String?,
    /** The caller hid their number (private, withheld, unknown). */
    val hidden: Boolean,
    val verification: Verification,
    /** Android only asks a screening app about numbers that aren't in your contacts; true means it's a contact. */
    val inContacts: Boolean = false,
)

enum class Reason(val title: String, val explanation: String, val textBackAllowed: Boolean) {
    SPOOFED("The caller ID was faked",
        "Your network checked this call and says the number it showed isn't where the call really came from. Most scam calls hide behind a faked number.",
        false),   // never text a faked number: it belongs to someone else
    BLOCKED("A number you blocked", "You asked Rovian Defender to stop calls from this number.", true),
    HIDDEN("A hidden number", "The caller hid their number, and you chose to stop hidden numbers.", false),
    INTERNATIONAL("An unknown number from another country",
        "The call came from another country and the number isn't in your contacts. Calls like this are a common scam (one ring, then a costly call back).", true),
    NOT_A_CONTACT("Not in your contacts", "You chose Contacts only, so numbers that aren't in your contacts don't ring.", true),
}

data class Verdict(val block: Boolean, val reason: Reason? = null)

object CallRules {
    /** A second call from the same number within this time gets through, in Strict and Contacts only. */
    const val REPEAT_WINDOW_MS = 3 * 60_000L

    fun decide(
        call: IncomingCall,
        level: GuardLevel,
        blockHidden: Boolean,
        blocked: Set<String>,
        allowed: Set<String>,
        /** Numbers Call Guard stopped recently, with when. */
        recentStops: Map<String, Long>,
        homeCallingCode: String?,
        now: Long,
    ): Verdict {
        val n = call.number?.let { normalize(it) }?.takeIf { it.isNotEmpty() && !call.hidden }
        if (call.inContacts) return Verdict(false)
        if (n != null && allowed.any { same(it, n) }) return Verdict(false)
        if (n != null && blocked.any { same(it, n) }) return Verdict(true, Reason.BLOCKED)
        if (level == GuardLevel.OFF) return Verdict(false)
        if (call.verification == Verification.FAILED) return Verdict(true, Reason.SPOOFED)
        if (n == null) return if (blockHidden || level == GuardLevel.CONTACTS) Verdict(true, Reason.HIDDEN) else Verdict(false)
        // Someone urgent tends to call straight back: the second call within 3 minutes rings.
        val calledJustNow = recentStops.entries.any { (k, t) -> same(k, n) && now - t in 0..REPEAT_WINDOW_MS }
        return when (level) {
            GuardLevel.CONTACTS -> if (calledJustNow) Verdict(false) else Verdict(true, Reason.NOT_A_CONTACT)
            GuardLevel.STRICT -> if (!calledJustNow && isInternational(n, homeCallingCode)) Verdict(true, Reason.INTERNATIONAL) else Verdict(false)
            else -> Verdict(false)
        }
    }

    /** "+27 82 555 0100" → "+27825550100"; "0027…" → "+27…"; national numbers keep their digits. */
    fun normalize(raw: String): String {
        val t = raw.trim()
        val digits = t.filter { it.isDigit() }
        return when {
            t.startsWith("+") -> "+$digits"
            digits.startsWith("00") && digits.length > 6 -> "+" + digits.drop(2)
            else -> digits
        }
    }

    /** The same number written two ways (international or national): the last 9 digits match. */
    fun same(a: String, b: String): Boolean {
        val x = normalize(a).filter { it.isDigit() }; val y = normalize(b).filter { it.isDigit() }
        if (x.isEmpty() || y.isEmpty()) return false
        if (x == y) return true
        val k = minOf(9, x.length, y.length)
        return k >= 7 && x.takeLast(k) == y.takeLast(k)
    }

    /** True when the number is written with a country code that isn't this phone's own. Unknown home: false. */
    fun isInternational(normalized: String, homeCallingCode: String?): Boolean {
        if (homeCallingCode.isNullOrEmpty() || !normalized.startsWith("+")) return false
        return !normalized.startsWith("+$homeCallingCode")
    }

    /** ITU calling codes by SIM country (ISO 3166). Phones elsewhere simply don't get the international check. */
    val callingCodes: Map<String, String> = """
        za 27, us 1, ca 1, gb 44, ie 353, fr 33, de 49, nl 31, be 32, lu 352, ch 41, at 43, it 39, es 34, pt 351, gr 30,
        se 46, no 47, dk 45, fi 358, is 354, pl 48, cz 420, sk 421, hu 36, ro 40, bg 359, hr 385, si 386, rs 381, ua 380,
        ru 7, kz 7, tr 90, il 972, ae 971, sa 966, qa 974, kw 965, bh 973, om 968, jo 962, lb 961, eg 20, ma 212, dz 213,
        tn 216, ly 218, ng 234, gh 233, ke 254, tz 255, ug 256, rw 250, et 251, zm 260, zw 263, mw 265, mz 258, na 264,
        bw 267, ls 266, sz 268, ao 244, cd 243, cm 237, sn 221, ci 225, mu 230, in 91, pk 92, bd 880, lk 94, np 977,
        cn 86, hk 852, mo 853, tw 886, jp 81, kr 82, sg 65, my 60, th 66, vn 84, ph 63, id 62, au 61, nz 64, mx 52,
        br 55, ar 54, cl 56, co 57, pe 51, ve 58, ec 593, uy 598, py 595, bo 591
    """.split(",").map { it.trim().split(" ") }.filter { it.size == 2 }.associate { (iso, code) -> iso to code }
}
