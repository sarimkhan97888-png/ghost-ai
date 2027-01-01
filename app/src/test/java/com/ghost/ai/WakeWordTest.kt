package com.ghost.ai

import com.ghost.ai.WakeWord.Matching
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WakeWordTest {
    @Test fun latinAndHindiNames() {
        assertEquals("open WhatsApp", WakeWord.match("Jarvis open WhatsApp", "Jarvis"))
        assertEquals("यूट्यूब खोलो", WakeWord.match("जार्विस यूट्यूब खोलो", "Jarvis"))
        assertEquals("torch on karo", WakeWord.match("खान torch on karo", "Khan"))
        assertEquals("time batao", WakeWord.match("hey Khaan time batao", "Khan"))
        assertEquals("", WakeWord.match("अलेक्सा", "Alexa"))
        assertEquals("", WakeWord.match("jar vis", "Jarvis"))
    }

    @Test fun shortNamesDoNotWakeOnSimilarWords() {
        assertNull(WakeWord.match("kaun hai wahan", "Khan"))
        assertNull(WakeWord.match("कहाँ जा रहे हो", "Khan"))
        assertNull(WakeWord.match("can you hear me", "Khan"))
    }

    @Test fun customAndLearnedNames() {
        assertEquals("call mom", WakeWord.match("Sheru call mom", "Sheru"))
        assertEquals("call mom", WakeWord.match("शेरू call mom", "Sheru"))
        assertEquals("call mom", WakeWord.match("zero call mom", "Sheru", listOf("zero")))
    }

    @Test fun strictnessLevels() {
        assertNull(WakeWord.match("I asked jarvis yesterday", "Jarvis", matching = Matching.STRICT))
        assertEquals("yesterday", WakeWord.match("I asked jarvis yesterday", "Jarvis"))
        assertNull(WakeWord.match("kham open maps", "Khan"))
        assertEquals("open maps", WakeWord.match("kham open maps", "Khan", matching = Matching.LOOSE))
    }

    @Test fun otherSpeechIsIgnored() {
        assertNull(WakeWord.match("open the camera", "Jarvis"))
        assertNull(WakeWord.match("", "Jarvis"))
    }
}
