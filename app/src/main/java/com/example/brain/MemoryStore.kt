package com.example.brain

import android.content.Context
import com.example.data.JarvisDatabase
import com.example.data.MemoryItemEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The ONE place every memory is written to and read from. MemoryManager, MemoryBrain and MemoryAIEngine used to write to the same table
 * on their own, with their own key styles, no duplicate check and no way for the user to see or erase anything. They now call this.
 *
 * Kinds (stored in the `category` column, so no database change is needed): short_term (expires after 24 h), long_term, preference,
 * conversation, personal, project, task, style, device, automation. A memory Jarvis only GUESSED is stored as "<kind>:assumed" and
 * never overwrites something the user really said; old rows with other categories (system, profile, personality ...) keep working.
 */
object MemoryStore {

    const val SHORT_TERM = "short_term"
    const val LONG_TERM = "long_term"
    const val PREFERENCE = "preference"
    const val CONVERSATION = "conversation"
    const val PERSONAL = "personal"
    const val PROJECT = "project"
    const val TASK = "task"
    const val STYLE = "style"
    const val DEVICE = "device"
    const val AUTOMATION = "automation"

    /** What the user may inspect and erase. System / profile rows that Jarvis needs to run are not in this list. */
    val USER_KINDS = listOf(SHORT_TERM, LONG_TERM, PREFERENCE, CONVERSATION, PERSONAL, PROJECT, TASK, STYLE, DEVICE, AUTOMATION)

    private const val SHORT_TERM_LIFE_MS = 24L * 60 * 60 * 1000

    // ------------------------------------------------------------------ pure helpers (unit-tested)

    fun kindOf(category: String): String = category.substringBefore(':')
    fun isAssumed(category: String): Boolean = category.endsWith(":assumed")

    fun cleanKey(raw: String): String =
        raw.trim().lowercase().replace(Regex("[^\\p{L}\\p{M}\\p{N}]+"), "_").trim('_').take(60)

    private fun tokens(s: String): Set<String> =
        s.lowercase().split(Regex("[^\\p{L}\\p{M}\\p{N}]+")).filter { it.length > 1 }.toSet()

    private fun sameText(a: String, b: String) = a.trim().lowercase().replace(Regex("\\s+"), " ") == b.trim().lowercase().replace(Regex("\\s+"), " ")

    /** Relevance of one memory to a question: shared words (key words count double), a little for freshness, a little less when only guessed. */
    fun score(query: String, item: MemoryItemEntity, now: Long): Double {
        val q = tokens(query)
        if (q.isEmpty()) return 0.0
        val keyT = tokens(item.key.replace('_', ' '))
        val valT = tokens(item.value)
        val hits = q.count { it in keyT } * 2.0 + q.count { it in valT } * 1.0
        if (hits == 0.0) return 0.0
        val ageDays = ((now - item.updatedAt).coerceAtLeast(0L)) / 86_400_000.0
        val fresh = 1.0 / (1.0 + ageDays / 30.0)
        return (hits + fresh) * (if (isAssumed(item.category)) 0.7 else 1.0)
    }

    fun rankRelevant(query: String, items: List<MemoryItemEntity>, now: Long, limit: Int): List<MemoryItemEntity> =
        items.map { it to score(query, it, now) }.filter { it.second > 0.0 }.sortedByDescending { it.second }.take(limit).map { it.first }

    /** The block that goes into the prompt: confirmed facts and guesses are labelled differently, so a guess is never presented as a fact. */
    fun contextBlock(items: List<MemoryItemEntity>): String {
        if (items.isEmpty()) return ""
        val sb = StringBuilder("--- RELEVANT MEMORIES (facts the user stated; items marked GUESS are unconfirmed, never present them as certain) ---\n")
        for (i in items) sb.append("- ${i.key.replace('_', ' ')}: ${i.value.take(200)}${if (isAssumed(i.category)) "  [GUESS]" else ""}\n")
        sb.append("---\n")
        return sb.toString()
    }

    enum class PutResult { NEW, UPDATED, UNCHANGED, KEPT_CONFIRMED }

    /** Pure decision for a write. [existing] = row with the same key, [sameValueElsewhere] = row with identical text under another key. */
    fun decide(existing: MemoryItemEntity?, newValue: String, newCategory: String): PutResult = when {
        existing == null -> PutResult.NEW
        sameText(existing.value, newValue) && existing.category == newCategory -> PutResult.UNCHANGED
        isAssumed(newCategory) && !isAssumed(existing.category) && !sameText(existing.value, newValue) -> PutResult.KEPT_CONFIRMED
        else -> PutResult.UPDATED
    }

    // ------------------------------------------------------------------ storage

    private fun dao(context: Context) = JarvisDatabase.getInstance(context.applicationContext).memoryDao()

    /** [kind] is one of the kinds above (or an older category name). Guesses pass assumed = true. */
    suspend fun put(context: Context, key: String, value: String, kind: String = LONG_TERM, assumed: Boolean = false): PutResult = withContext(Dispatchers.IO) {
        val k = cleanKey(key)
        val v = value.trim()
        if (k.isEmpty() || v.isEmpty()) return@withContext PutResult.UNCHANGED
        val category = if (assumed && kindOf(kind) in USER_KINDS) "${kindOf(kind)}:assumed" else kind
        val d = dao(context)
        val existing = d.getMemoryItem(k)
        // The same sentence already stored under a different key (same kind): reuse that row instead of keeping two copies.
        if (existing == null && kindOf(kind) in USER_KINDS) {
            d.getByKind(kindOf(kind)).firstOrNull { sameText(it.value, v) }?.let { dup ->
                d.setMemoryItem(dup.copy(category = if (isAssumed(dup.category) && !assumed) kindOf(kind) else dup.category, updatedAt = System.currentTimeMillis()))
                return@withContext PutResult.UNCHANGED
            }
        }
        val result = decide(existing, v, category)
        if (result == PutResult.NEW || result == PutResult.UPDATED) d.setMemoryItem(MemoryItemEntity(key = k, value = v, category = category))
        result
    }

    suspend fun get(context: Context, key: String): MemoryItemEntity? = withContext(Dispatchers.IO) { dao(context).getMemoryItem(cleanKey(key)) }

    private suspend fun pruneShortTerm(context: Context) {
        dao(context).pruneKindOlderThan(SHORT_TERM, System.currentTimeMillis() - SHORT_TERM_LIFE_MS)
    }

    suspend fun list(context: Context, kind: String? = null): List<MemoryItemEntity> = withContext(Dispatchers.IO) {
        pruneShortTerm(context)
        val d = dao(context)
        if (kind != null) d.getByKind(kind) else d.getAllMemoryItems().filter { kindOf(it.category) in USER_KINDS }.sortedByDescending { it.updatedAt }
    }

    suspend fun search(context: Context, query: String, limit: Int = 8): List<MemoryItemEntity> = withContext(Dispatchers.IO) {
        pruneShortTerm(context)
        rankRelevant(query, dao(context).getAllMemoryItems().filter { kindOf(it.category) in USER_KINDS }, System.currentTimeMillis(), limit)
    }

    /** Memories that match the user's sentence, as prompt text. Empty when nothing is related. Runs before every answer. */
    suspend fun relevantContext(context: Context, query: String): String = try { contextBlock(search(context, query, 6)) } catch (_: Exception) { "" }

    /** Erase memories the user names: an exact key, or the best matches of a phrase. Returns how many rows were removed. */
    suspend fun forget(context: Context, keyOrPhrase: String): Int = withContext(Dispatchers.IO) {
        val d = dao(context)
        val k = cleanKey(keyOrPhrase)
        val direct = d.getMemoryItem(k)
        if (direct != null && kindOf(direct.category) in USER_KINDS) { d.deleteMemoryItem(k); return@withContext 1 }
        val hits = rankRelevant(keyOrPhrase, d.getAllMemoryItems().filter { kindOf(it.category) in USER_KINDS }, System.currentTimeMillis(), 3)
        hits.forEach { d.deleteMemoryItem(it.key) }
        hits.size
    }

    suspend fun forgetKind(context: Context, kind: String): Int = withContext(Dispatchers.IO) {
        if (kind !in USER_KINDS) 0 else dao(context).deleteKind(kind)
    }

    suspend fun forgetAll(context: Context): Int = withContext(Dispatchers.IO) { USER_KINDS.sumOf { dao(context).deleteKind(it) } }

    fun describe(items: List<MemoryItemEntity>): String =
        if (items.isEmpty()) "no memories" else items.joinToString("; ") { "${it.key} = ${it.value.take(80)} (${kindOf(it.category)}${if (isAssumed(it.category)) ", guess" else ""})" }
}
