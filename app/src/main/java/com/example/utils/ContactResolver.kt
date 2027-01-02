package com.example.utils

import android.content.Context
import android.content.pm.PackageManager
import android.database.Cursor
import android.net.Uri
import android.provider.ContactsContract
import androidx.core.content.ContextCompat

data class ResolvedContact(
    val name: String,
    val phoneNumber: String
)

sealed class ContactResolutionResult {
    data class SingleMatch(val contact: ResolvedContact) : ContactResolutionResult()
    data class MultipleMatches(val query: String, val matches: List<ResolvedContact>) : ContactResolutionResult()
    object NoMatch : ContactResolutionResult()
}

object ContactResolver {
    fun getContactName(context: Context, phoneNumber: String?): String {
        if (phoneNumber.isNullOrBlank()) return "Unknown Caller"

        if (ContextCompat.checkSelfPermission(context, android.Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
            return phoneNumber
        }

        return try {
            val uri: Uri = Uri.withAppendedPath(
                ContactsContract.PhoneLookup.CONTENT_FILTER_URI,
                Uri.encode(phoneNumber)
            )
            val projection = arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME)
            val cursor: Cursor? = context.contentResolver.query(uri, projection, null, null, null)
            cursor?.use {
                if (it.moveToFirst()) {
                    val nameIndex = it.getColumnIndex(ContactsContract.PhoneLookup.DISPLAY_NAME)
                    if (nameIndex != -1) {
                        return it.getString(nameIndex) ?: phoneNumber
                    }
                }
            }
            phoneNumber
        } catch (e: Exception) {
            phoneNumber
        }
    }

    fun resolveContact(context: Context, contactName: String?): ContactResolutionResult {
        if (contactName.isNullOrBlank()) return ContactResolutionResult.NoMatch
        if (ContextCompat.checkSelfPermission(context, android.Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
            return ContactResolutionResult.NoMatch
        }

        val cleanQuery = contactName.trim()
        val matches = mutableListOf<ResolvedContact>()

        try {
            val uri: Uri = ContactsContract.CommonDataKinds.Phone.CONTENT_URI
            val projection = arrayOf(
                ContactsContract.CommonDataKinds.Phone.NUMBER,
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME
            )
            val selection = "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} LIKE ?"
            val selectionArgs = arrayOf("%$cleanQuery%")

            context.contentResolver.query(uri, projection, selection, selectionArgs, null)?.use { cursor ->
                val numIndex = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
                val nameIndex = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
                val seenNames = mutableSetOf<String>()

                while (cursor.moveToNext()) {
                    val dName = if (nameIndex != -1) cursor.getString(nameIndex) ?: cleanQuery else cleanQuery
                    val num = if (numIndex != -1) cursor.getString(numIndex)?.replace(Regex("[^0-9+]"), "") ?: "" else ""
                    if (dName.isNotBlank() && num.isNotBlank() && seenNames.add(dName.lowercase())) {
                        matches.add(ResolvedContact(dName, num))
                    }
                }
            }
        } catch (_: Exception) {}

        // Check for exact match first (case-insensitive)
        val exactMatches = matches.filter { it.name.equals(cleanQuery, ignoreCase = true) }
        if (exactMatches.size == 1) {
            return ContactResolutionResult.SingleMatch(exactMatches.first())
        }

        return when {
            matches.size == 1 -> ContactResolutionResult.SingleMatch(matches.first())
            matches.size > 1 -> ContactResolutionResult.MultipleMatches(cleanQuery, matches)
            else -> ContactResolutionResult.NoMatch
        }
    }

    private var contactCache: Pair<Long, List<ResolvedContact>>? = null

    /** Every contact with a number (one entry per name), cached for a minute. */
    private fun allContacts(context: Context): List<ResolvedContact> {
        val now = System.currentTimeMillis()
        contactCache?.let { if (now - it.first < 60_000L) return it.second }
        if (ContextCompat.checkSelfPermission(context, android.Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) return emptyList()
        val out = LinkedHashMap<String, ResolvedContact>()
        try {
            val projection = arrayOf(ContactsContract.CommonDataKinds.Phone.NUMBER, ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
            context.contentResolver.query(ContactsContract.CommonDataKinds.Phone.CONTENT_URI, projection, null, null, null)?.use { c ->
                val ni = c.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
                val di = c.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
                while (c.moveToNext() && out.size < 5000) {
                    val name = if (di != -1) c.getString(di).orEmpty() else ""
                    val num = if (ni != -1) c.getString(ni)?.replace(Regex("[^0-9+]"), "").orEmpty() else ""
                    if (name.isNotBlank() && num.isNotBlank()) out.putIfAbsent(name.lowercase(), ResolvedContact(name, num))
                }
            }
        } catch (_: Exception) {}
        val list = out.values.toList()
        contactCache = Pair(now, list)
        return list
    }

    /** Gemini picks from a short list of REAL contact names which one the user meant (or none). Returns indexes into [names]. */
    private suspend fun pickWithGemini(context: Context, heard: String, names: List<String>): List<Int> {
        val apiKey = com.example.utils.PreferencesManager.getApiKey(context)
        if (apiKey.isBlank() || names.isEmpty()) return emptyList()
        val raw = try {
            com.example.ai.GeminiBrain().generateOnce(
                apiKey = apiKey,
                modelName = com.example.utils.PreferencesManager.getSelectedModel(context),
                systemText = "A speech recogniser heard a person's name and it may be spelled differently from the phone book (other script, other spelling, nickname). " +
                    "From the numbered list of REAL contact names choose the ones the speaker most likely meant. Choose only when the sound or the name clearly matches; " +
                    "if nothing fits return an empty list. Never invent an index. Answer with JSON only: {\"matches\": [up to 3 indexes, best first]}.",
                userText = "Heard: $heard\nContacts:\n" + names.mapIndexed { i, n -> "$i: $n" }.joinToString("\n"),
                json = true,
                temperature = 0.0
            )
        } catch (_: Exception) { null } ?: return emptyList()
        return try {
            val arr = org.json.JSONObject(raw).optJSONArray("matches")
            (0 until (arr?.length() ?: 0)).map { arr!!.optInt(it, -1) }.filter { it in names.indices }.distinct()
        } catch (_: Exception) { emptyList() }
    }

    /**
     * Finds a contact even when the name was heard in another script or spelled differently ("राहुल" / "Rahul", "Abhimanyu" / "Abhimanyoo").
     * 1. the phone's own name search (instant); 2. a sound match over all contacts on the phone; 3. only when that is not clear, Gemini
     * chooses among the closest real contact names.
     */
    suspend fun resolveSmart(context: Context, contactName: String?): ContactResolutionResult {
        val direct = resolveContact(context, contactName)
        if (direct !is ContactResolutionResult.NoMatch || contactName.isNullOrBlank()) return direct

        val all = allContacts(context)
        if (all.isEmpty()) return direct
        val names = all.map { it.name }

        val strong = NameMatch.rank(contactName, names, 0.8)
        if (strong.isNotEmpty()) {
            val top = strong.first().score
            val close = strong.filter { top - it.score <= 0.08 }.take(5)
            return if (close.size == 1) ContactResolutionResult.SingleMatch(all[close.first().index])
            else ContactResolutionResult.MultipleMatches(contactName.trim(), close.map { all[it.index] })
        }

        val shortlist = NameMatch.rank(contactName, names, 0.45).take(40).map { it.index }
            .ifEmpty { if (all.size <= 60) all.indices.toList() else emptyList() }
        if (shortlist.isEmpty()) return direct
        val picked = pickWithGemini(context, contactName, shortlist.map { names[it] }).map { all[shortlist[it]] }
        return when {
            picked.size == 1 -> ContactResolutionResult.SingleMatch(picked.first())
            picked.size > 1 -> ContactResolutionResult.MultipleMatches(contactName.trim(), picked)
            else -> direct
        }
    }

    fun getPhoneNumber(context: Context, contactName: String?): String? {
        val resolution = resolveContact(context, contactName)
        return when (resolution) {
            is ContactResolutionResult.SingleMatch -> resolution.contact.phoneNumber
            is ContactResolutionResult.MultipleMatches -> null   // never pick one of several people silently
            else -> null
        }
    }
}
