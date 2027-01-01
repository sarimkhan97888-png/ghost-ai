package com.ghost.ai

/**
 * Finds the user's chosen name in a speech transcript.
 *
 * Both the name and the transcript are reduced to a rough sound key, so "खान", "Khaan" and
 * "Khan" compare equal. Pure Kotlin with no Android types, so it is unit tested on the JVM.
 */
object WakeWord {

    enum class Matching { STRICT, NORMAL, LOOSE }

    val PRESETS = listOf("Jarvis", "Khan", "Alexa", "Ghost", "Friday")

    /** Spellings speech engines commonly return for the preset names. */
    private val KNOWN = mapOf(
        "jarvis" to listOf("jarvish", "jarviz", "jervis", "garvis", "jarvice", "जार्विस", "जारविस", "जार्विश"),
        "khan" to listOf("खान", "ख़ान"),
        "alexa" to listOf("अलेक्सा", "एलेक्सा", "अलैक्सा"),
        "ghost" to listOf("gost", "goast", "गोस्ट", "घोस्ट", "गॉस्ट", "घोश्ट"),
        "friday" to listOf("फ्राइडे", "फ्राईडे", "फ़्राइडे")
    )

    private val FILLERS = setOf("hey", "he", "hi", "ok", "okay", "o", "are", "arre", "oye", "suno", "helo", "hello")

    private val TRIM_CHARS = charArrayOf(' ', ',', '.', '!', '?', '-', ':', ';', '।')

    /**
     * @return null when the name is not present, otherwise the text spoken after it (possibly
     * empty): "jarvis open whatsapp" gives "open whatsapp".
     */
    fun match(
        transcript: String?,
        name: String,
        learned: Collection<String> = emptyList(),
        matching: Matching = Matching.NORMAL
    ): String? {
        if (transcript.isNullOrBlank()) return null
        val keys = (listOf(name) + learned + KNOWN[name.trim().lowercase()].orEmpty())
            .map { key(it) }
            .filter { it.length >= 2 }
            .toSet()
        if (keys.isEmpty()) return null

        val words = Regex("\\S+").findAll(transcript).toList()
        val soundKeys = words.map { key(it.value) }
        for (start in words.indices) {
            if (matching == Matching.STRICT && (0 until start).any { soundKeys[it] !in FILLERS }) break
            // A name can arrive split in two or three pieces ("jar vis").
            for (size in 1..3) {
                if (start + size > words.size) break
                val heard = soundKeys.subList(start, start + size).joinToString("")
                if (keys.any { sounds(heard, it, matching) }) {
                    val end = words[start + size - 1].range.last + 1
                    return transcript.substring(end).trim(*TRIM_CHARS)
                }
            }
        }
        return null
    }

    private fun sounds(heard: String, wanted: String, matching: Matching): Boolean {
        if (heard == wanted) return true
        val allowed = when (matching) {
            Matching.STRICT -> 0
            Matching.NORMAL -> if (wanted.length >= 5) 1 else 0
            Matching.LOOSE -> when {
                wanted.length >= 7 -> 2
                wanted.length >= 4 -> 1
                else -> 0
            }
        }
        return allowed > 0 && distance(heard, wanted) <= allowed
    }

    private fun distance(a: String, b: String): Int {
        var previous = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            val current = IntArray(b.length + 1)
            current[0] = i
            for (j in 1..b.length) {
                val swap = previous[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1
                current[j] = minOf(swap, previous[j] + 1, current[j - 1] + 1)
            }
            previous = current
        }
        return previous[b.length]
    }

    private const val CONSONANTS = "कखगघङचछजझञटठडढणतथदधनपफबभमयरलवशषसह"
    private val CONSONANT_SOUNDS = listOf(
        "k", "kh", "g", "gh", "n", "ch", "chh", "j", "jh", "n", "t", "th", "d", "dh", "n",
        "t", "th", "d", "dh", "n", "p", "f", "b", "bh", "m", "y", "r", "l", "v", "sh", "sh", "s", "h"
    )
    private val VOWELS = mapOf(
        'अ' to "a", 'आ' to "a", 'इ' to "i", 'ई' to "i", 'उ' to "u", 'ऊ' to "u", 'ऋ' to "ri",
        'ए' to "e", 'ऐ' to "e", 'ओ' to "o", 'औ' to "o", 'ऑ' to "o", 'ऍ' to "e"
    )
    private val MATRAS = mapOf(
        'ा' to "a", 'ि' to "i", 'ी' to "i", 'ु' to "u", 'ू' to "u", 'ृ' to "ri",
        'े' to "e", 'ै' to "e", 'ो' to "o", 'ौ' to "o", 'ॉ' to "o", 'ॅ' to "e"
    )

    private fun romanise(word: String): String {
        val out = StringBuilder()
        var pendingA = false
        for (c in word) {
            if (c == '़') continue
            val consonant = CONSONANTS.indexOf(c)
            val matra = MATRAS[c]
            when {
                consonant >= 0 -> {
                    if (pendingA) out.append('a')
                    out.append(CONSONANT_SOUNDS[consonant])
                    pendingA = true
                }
                matra != null -> {
                    out.append(matra)
                    pendingA = false
                }
                c == '्' -> pendingA = false
                else -> {
                    if (pendingA) out.append('a')
                    pendingA = false
                    when {
                        c == 'ं' || c == 'ँ' -> out.append('n')
                        VOWELS[c] != null -> out.append(VOWELS[c])
                        else -> out.append(c)
                    }
                }
            }
        }
        return out.toString()
    }

    /** Rough sound key of a word or name. */
    fun key(text: String): String {
        val latin = romanise(text.lowercase())
            .filter { it in 'a'..'z' || it in '0'..'9' || Character.isLetter(it) }
            .replace("ee", "i")
            .replace("oo", "u")
            .replace("ph", "f")
            .replace("ck", "k")
            .replace("x", "ks")
            .replace('w', 'v')
            .replace('z', 'j')
        val out = StringBuilder()
        for (c in latin) if (out.isEmpty() || out.last() != c) out.append(c)
        return out.toString()
    }
}
