package com.jason.cleandialer

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * Chats are identified by the last 9 digits of the number ("+256 756 047041" and "0756047041" are the same chat),
 * or by the lower-cased sender name for senders such as "MTN MoMo".
 */
fun addrKey(address: String): String {
    val a = address.trim()
    return if (a.any { it.isLetter() }) a.lowercase() else a.filter { it.isDigit() }.takeLast(9)
}

/** Sender names ("MTN") and short codes ("165") are automated senders, not people. */
fun isAutomatedSender(address: String): Boolean {
    val a = address.trim()
    return a.any { it.isLetter() } || a.filter { it.isDigit() }.length <= 6
}

// ---------------------------------------------------------------------------------------------
// One-time codes
// ---------------------------------------------------------------------------------------------

private val otpKeywords = listOf(
    "otp", "code", "passcode", "verification", "verify", "one-time", "one time", "password", "pin", "authenticat",
)
private val digitRun = Regex("""(?<![\w.,])(\d{4,8})(?![\w])""")
private val dashedCode = Regex("""\b[A-Za-z]{1,3}-(\d{4,8})\b""")
private val currencyWords = listOf("ugx", "usd", "kes", "tzs", "shs", "sh.", "$", "£", "€")

/** Finds a login / verification code such as 482913 in a text, or null if the text does not look like one. */
fun extractOtp(body: String): String? = try {
    findOtp(body)
} catch (e: Exception) {
    null
}

private fun findOtp(body: String): String? {
    val lower = body.lowercase()
    if (otpKeywords.none { lower.contains(it) }) return null

    dashedCode.find(body)?.let { return it.groupValues[1] }

    for (m in digitRun.findAll(body)) {
        val start = m.range.first
        val end = m.range.last + 1
        val before = lower.substring(maxOf(0, start - 5), start)
        if (currencyWords.any { before.contains(it) }) continue
        if (end < body.length && (body[end] == '%')) continue

        // The number must sit close to a keyword such as "code" or "OTP".
        val window = lower.substring(maxOf(0, start - 40), minOf(lower.length, end + 40))
        if (otpKeywords.any { window.contains(it) }) return m.value
    }
    return null
}

// ---------------------------------------------------------------------------------------------
// Promotions
// ---------------------------------------------------------------------------------------------

private val promoWords = listOf(
    "offer", "discount", "promo", "bonus", "free ", "% off", "cashback", "bundle", "subscribe", "sale", "deal",
    "hurry", "limited", "exclusive", "gift", "reward", "congratulations", "dial *", "dial #", "unsubscribe",
    "opt out", "stop to", "click", "http", "www.", "apply now", "loan", "t&c", "terms and conditions",
    "upgrade", "enjoy", "special", "valid till", "valid until", "jackpot", "bet ", "betting", "download the app",
    "refer", "earn ", "win ", "you won", "shop", "order now", "buy ", "get 2", "get 3", "get 5", "get up to",
)

private val transactionWords = listOf(
    "you have received", "you have sent", "you have paid", "you have withdrawn", "you have deposited",
    "received ugx", "sent ugx", "payment of", "balance", "txn", "trans id", "transaction id", "withdraw",
    "deposit", "debited", "credited", "transferred", "ref:", "reference", "a/c", "your pin", "do not share",
    "never share", "successful", "confirmed", "fee ugx", "tid",
)

/** True when a single text looks like an advert. Codes and money confirmations never count. */
fun isPromoMessage(address: String, body: String): Boolean {
    if (extractOtp(body) != null) return false
    val lower = body.lowercase()
    if (transactionWords.any { lower.contains(it) }) return false
    val hits = promoWords.count { lower.contains(it) }
    val automated = isAutomatedSender(address)
    return (automated && hits >= 1) || hits >= 3
}

/**
 * Decides which list a chat belongs to. A manual choice (Move to Promotions) always wins, saved contacts
 * stay in the main list, and automated senders go to Promotions when most of their recent texts are adverts.
 */
fun isPromoChat(address: String, recentIncoming: List<String>, isContact: Boolean): Boolean {
    val key = addrKey(address)
    if (MessagePrefs.forcePromo.contains(key)) return true
    if (MessagePrefs.forceMain.contains(key)) return false
    if (isContact) return false
    if (!isAutomatedSender(address)) {
        // An unknown normal number: only advert-looking when every recent text is an advert.
        return recentIncoming.isNotEmpty() && recentIncoming.all { isPromoMessage(address, it) } && recentIncoming.size >= 2
    }
    if (recentIncoming.isEmpty()) return false
    val promos = recentIncoming.count { isPromoMessage(address, it) }
    return promos * 2 >= recentIncoming.size
}

// ---------------------------------------------------------------------------------------------
// Links
// ---------------------------------------------------------------------------------------------

private val linkRegex = Regex("""(https?://|www\.)[^\s]+""", RegexOption.IGNORE_CASE)

/** Web addresses in a text, without trailing punctuation. */
fun findLinks(body: String): List<String> =
    linkRegex.findAll(body).map { it.value.trimEnd('.', ',', ')', ';', '!', '?') }.toList()

fun openableLink(link: String): String =
    if (link.startsWith("http", ignoreCase = true)) link else "https://$link"

/** The text with web addresses underlined so they stand out as links. */
fun styledBody(body: String, linkColor: Color): AnnotatedString = buildAnnotatedString {
    var last = 0
    for (m in linkRegex.findAll(body)) {
        val link = m.value.trimEnd('.', ',', ')', ';', '!', '?')
        val start = m.range.first
        val end = start + link.length
        append(body.substring(last, start))
        pushStyle(SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline))
        append(body.substring(start, end))
        pop()
        last = end
    }
    append(body.substring(last))
}

// ---------------------------------------------------------------------------------------------
// Dates
// ---------------------------------------------------------------------------------------------

private fun dayStart(millis: Long): Long {
    val c = Calendar.getInstance().apply { timeInMillis = millis }
    c.set(Calendar.HOUR_OF_DAY, 0); c.set(Calendar.MINUTE, 0); c.set(Calendar.SECOND, 0); c.set(Calendar.MILLISECOND, 0)
    return c.timeInMillis
}

fun sameDay(a: Long, b: Long): Boolean = dayStart(a) == dayStart(b)

/** Centered time label in a chat: "Today 09:06", "Yesterday 14:20", "Mon 14:20", "3 Nov, 10:00". */
fun formatChatStamp(millis: Long): String {
    val date = Date(millis)
    val time = SimpleDateFormat("HH:mm", Locale.getDefault()).format(date)
    val days = (dayStart(System.currentTimeMillis()) - dayStart(millis)) / 86_400_000L
    return when {
        days <= 0L -> "Today $time"
        days == 1L -> "Yesterday $time"
        days < 7L -> SimpleDateFormat("EEEE", Locale.getDefault()).format(date) + " $time"
        else -> {
            val sameYear = Calendar.getInstance().get(Calendar.YEAR) == Calendar.getInstance().apply { timeInMillis = millis }.get(Calendar.YEAR)
            val pattern = if (sameYear) "d MMM, HH:mm" else "d MMM yyyy, HH:mm"
            SimpleDateFormat(pattern, Locale.getDefault()).format(date)
        }
    }
}

/** Short time shown next to a single bubble when its message is tapped. */
fun formatClock(millis: Long): String = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(millis))
