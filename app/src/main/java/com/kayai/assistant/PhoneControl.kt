package com.kayai.assistant

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.ContactsContract
import android.telecom.TelecomManager
import android.telephony.SmsManager

/** Voice/text commands that control the phone: calls, SMS, WhatsApp, email, answering calls. Sending always asks first. */
internal object PhoneControl {
    private class Pending(val prompt: String, val at: Long, val run: () -> String)
    private var pending: Pending? = null

    private val callRe = listOf(
        Regex("^(.+?)\\s+ko\\s+call\\s+(?:karo|lagao|laga do|kar do|kardo)$", RegexOption.IGNORE_CASE),
        Regex("^call\\s+(?:karo|lagao)\\s+(.+)$", RegexOption.IGNORE_CASE),
        Regex("^(?:call|phone|dial)\\s+(.+)$", RegexOption.IGNORE_CASE),
    )
    private val smsRe = listOf(
        Regex("^(.+?)\\s+ko\\s+sms\\s+(?:bhejo|karo)\\s+(.+)$", RegexOption.IGNORE_CASE),
        Regex("^sms\\s+(?:bhejo|karo)\\s+(.+?)\\s+ko\\s+(.+)$", RegexOption.IGNORE_CASE),
    )
    private val waRe = listOf(
        Regex("^(.+?)\\s+ko\\s+whatsapp\\s+(?:bhejo|karo)\\s+(.+)$", RegexOption.IGNORE_CASE),
        Regex("^whatsapp\\s+(?:bhejo|karo)\\s+(.+?)\\s+ko\\s+(.+)$", RegexOption.IGNORE_CASE),
    )
    private val mailRe = Regex("^email\\s+(?:bhejo|karo)\\s+(\\S+@\\S+)\\s+(.+)$", RegexOption.IGNORE_CASE)

    fun run(context: Context, text: String): String? {
        val p = pending
        if (p != null) {
            val said = text.lowercase().trim()
            if (System.currentTimeMillis() - p.at > 60_000) pending = null
            else if (said in setOf("haan", "ha", "yes", "bhejo", "kar do", "theek hai", "ok")) { pending = null; return p.run() }
            else if (said in setOf("nahi", "no", "cancel", "ruko", "mat bhejo")) { pending = null; return "Theek hai, cancel kar diya." }
        }
        when (text.lowercase().trim()) {
            "call utha lo", "call uthao", "phone uthao" -> return answer(context, true)
            "call kaat do", "call cut karo", "phone kaato" -> return answer(context, false)
        }
        callRe.firstNotNullOfOrNull { it.matchEntire(text.trim()) }?.let { return call(context, it.groupValues[1]) }
        smsRe.firstNotNullOfOrNull { it.matchEntire(text.trim()) }?.let { return ask(context, it.groupValues[1], it.groupValues[2], "SMS", ::sendSms) }
        waRe.firstNotNullOfOrNull { it.matchEntire(text.trim()) }?.let { return ask(context, it.groupValues[1], it.groupValues[2], "WhatsApp", ::sendWhatsApp) }
        mailRe.matchEntire(text.trim())?.let { m ->
            return runCatching {
                context.startActivity(Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:${m.groupValues[1]}")).putExtra(Intent.EXTRA_TEXT, m.groupValues[2]).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                "Email taiyaar hai, email app me Send dabaiye."
            }.getOrElse { "Email app nahi khul paya." }
        }
        return null
    }

    private fun has(context: Context, permission: String) = context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    private fun findNumber(context: Context, name: String): Pair<String, String>? {
        if (!has(context, Manifest.permission.READ_CONTACTS)) return null
        if (name.count { it.isDigit() } >= 8) return name to name
        return runCatching {
            context.contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER),
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME + " LIKE ?", arrayOf("%$name%"), null,
            )?.use { c -> if (c.moveToFirst()) c.getString(0).orEmpty() to c.getString(1).orEmpty() else null }
        }.getOrNull()
    }

    private fun call(context: Context, name: String): String {
        if (!has(context, Manifest.permission.READ_CONTACTS)) return "Contacts permission chahiye. Setup me allow karein."
        val (who, number) = findNumber(context, name) ?: return "$name contacts me nahi mila."
        val action = if (has(context, Manifest.permission.CALL_PHONE)) Intent.ACTION_CALL else Intent.ACTION_DIAL
        return runCatching {
            context.startActivity(Intent(action, Uri.fromParts("tel", number, null)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            "$who ko call laga rahi hoon."
        }.getOrElse { "Call nahi lag paya." }
    }

    private fun ask(context: Context, name: String, message: String, via: String, send: (Context, String, String) -> String): String {
        val (who, number) = findNumber(context, name) ?: return "$name contacts me nahi mila."
        val prompt = "$who ko $via par bhejun: \"$message\"? Bhejne ke liye \"haan\" boliye."
        pending = Pending(prompt, System.currentTimeMillis()) { send(context, number, message) }
        return prompt
    }

    private fun sendSms(context: Context, number: String, message: String): String {
        if (!has(context, Manifest.permission.SEND_SMS)) return "SMS permission chahiye. Setup me allow karein."
        return runCatching {
            val sms = context.getSystemService(SmsManager::class.java)
            sms.sendMultipartTextMessage(number, null, sms.divideMessage(message), null, null)
            "SMS bhej diya."
        }.getOrElse { "SMS nahi gaya." }
    }

    private fun sendWhatsApp(context: Context, number: String, message: String): String {
        var digits = number.filter { it.isDigit() }
        if (digits.length == 10) digits = "91$digits"
        val uri = Uri.parse("https://wa.me/$digits?text=" + Uri.encode(message))
        val opened = runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, uri).setPackage("com.whatsapp").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.isSuccess
        if (!opened) return "WhatsApp nahi khul paya."
        if (KayAiAccessibilityService.instance == null) return "WhatsApp khul gaya, Send dabaiye. Khud bhejne ke liye Accessibility on karein."
        val handler = Handler(Looper.getMainLooper())
        var tries = 0
        lateinit var attempt: Runnable
        attempt = Runnable {
            val service = KayAiAccessibilityService.instance
            if (service?.clickByText("Send") == true || service?.clickByText("भेजें") == true) return@Runnable
            if (++tries < 8) handler.postDelayed(attempt, 800)
        }
        handler.postDelayed(attempt, 2500)
        return "WhatsApp message bhej rahi hoon."
    }

    private fun answer(context: Context, accept: Boolean): String {
        if (!has(context, Manifest.permission.ANSWER_PHONE_CALLS)) return "Call sambhalne ki permission chahiye. Setup me allow karein."
        val telecom = context.getSystemService(Context.TELECOM_SERVICE) as TelecomManager
        return runCatching {
            if (accept) { telecom.acceptRingingCall(); "Call utha liya." } else { @Suppress("DEPRECATION") telecom.endCall(); "Call kaat diya." }
        }.getOrElse { "Abhi koi call nahi aa rahi." }
    }
}
