package com.example.utils

import android.content.Context
import android.telephony.PhoneNumberUtils

/**
 * Turns a number the way people say or save it ("98XXXXXXXX", "098...", "+977 98...") into the international digits WhatsApp needs.
 * The country is NOT fixed in the code any more: before, every 10-digit number silently got India's 91. Now it comes from the user's
 * setting (default Nepal, the user's country; changeable by voice) and the conversion is done by Android's own phone-number library,
 * which knows each country's rules (leading 0, number length), so a Nepali number can never become an Indian one.
 */
object PhoneNumbers {
    private const val KEY_COUNTRY = "phone_country_iso"
    const val DEFAULT_COUNTRY = "NP"

    fun getCountry(context: Context): String =
        PreferencesManager.getString(context, KEY_COUNTRY, DEFAULT_COUNTRY).trim().uppercase().takeIf { it.length == 2 } ?: DEFAULT_COUNTRY

    fun setCountry(context: Context, iso: String): Boolean {
        val c = iso.trim().uppercase()
        if (!Regex("[A-Z]{2}").matches(c) || java.util.Locale.getISOCountries().none { it == c }) return false
        PreferencesManager.putString(context, KEY_COUNTRY, c)
        return true
    }

    /** Country name or code spoken by the user ("Nepal", "नेपाल", "India", "NP") to an ISO code, using the phone's own country list; null if unknown. */
    fun isoFromSpoken(text: String): String? {
        val t = text.trim()
        if (t.length == 2) return t.uppercase().takeIf { c -> java.util.Locale.getISOCountries().any { it == c } }
        for (loc in listOf(java.util.Locale("en"), java.util.Locale("hi"), java.util.Locale("ne"))) {
            for (c in java.util.Locale.getISOCountries()) {
                if (java.util.Locale("", c).getDisplayCountry(loc).equals(t, ignoreCase = true)) return c
            }
        }
        return null
    }

    /** Digits only, with country code, for wa.me / api.whatsapp.com. A number that already has a code (+ or 00) is kept; nothing is guessed beyond the user's country. */
    fun toInternationalDigits(raw: String?, countryIso: String): String {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return ""
        var digits = text.replace(Regex("[^0-9]"), "")
        if (text.startsWith("+")) return digits
        if (digits.startsWith("00")) return digits.substring(2)
        val e164 = try { PhoneNumberUtils.formatNumberToE164(digits, countryIso) } catch (_: Exception) { null }
        if (e164 != null) return e164.filter { it.isDigit() }
        // Android could not parse it: leave it as typed (without a leading 0) rather than invent a country code.
        if (digits.startsWith("0")) digits = digits.substring(1)
        return digits
    }

    fun toInternationalDigits(context: Context, raw: String?): String = toInternationalDigits(raw, getCountry(context))
}
