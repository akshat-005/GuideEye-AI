package com.example.blindassistapp.speech

import android.content.Context
import android.speech.tts.TextToSpeech
import android.util.Log
import com.example.blindassistapp.fusion.NavigationAdvisor
import java.util.Locale

/**
 * Calm, patient voice guidance engine — like Google Maps lady.
 * Speaks navigation instructions with urgency-aware timing.
 * Won't repeat the same instruction unless the situation changes.
 */
class VoiceFeedbackEngine(context: Context) : TextToSpeech.OnInitListener {

    private var tts: TextToSpeech? = null
    private var isInitialized = false

    // Cooldowns
    private var lastSpokenTime = 0L
    private val NORMAL_COOLDOWN_MS = 4000L
    private val URGENT_COOLDOWN_MS = 2000L
    private val CALM_REASSURE_MS = 8000L  // "Path clear" every 8 secs

    // Track last spoken message to avoid repetition
    private var lastMessage = ""
    private var lastUrgency = NavigationAdvisor.Urgency.CALM

    init {
        tts = TextToSpeech(context, this)
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            val result = tts?.setLanguage(Locale.US)
            if (result == TextToSpeech.LANG_MISSING_DATA || result == TextToSpeech.LANG_NOT_SUPPORTED) {
                Log.e("VoiceFeedback", "Language not supported")
            } else {
                isInitialized = true
                // Calm, slightly slow pace — like Google Maps
                tts?.setSpeechRate(0.85f)
                tts?.setPitch(1.0f)
                Log.d("VoiceFeedback", "TTS initialized, calm mode")
            }
        }
    }

    fun speakNavigation(instruction: NavigationAdvisor.NavigationInstruction) {
        if (!isInitialized) return

        val currentTime = System.currentTimeMillis()
        val timeSinceLast = currentTime - lastSpokenTime
        val isNewMessage = instruction.message != lastMessage
        val urgencyChanged = instruction.urgency != lastUrgency

        // Determine cooldown based on urgency
        val cooldown = when (instruction.urgency) {
            NavigationAdvisor.Urgency.URGENT -> URGENT_COOLDOWN_MS
            NavigationAdvisor.Urgency.ALERT -> NORMAL_COOLDOWN_MS
            NavigationAdvisor.Urgency.CALM -> CALM_REASSURE_MS
        }

        val shouldSpeak = when {
            // Always speak urgent messages if enough time passed
            instruction.urgency == NavigationAdvisor.Urgency.URGENT && timeSinceLast >= URGENT_COOLDOWN_MS -> true
            // Speak if situation changed (new message or urgency changed)
            (isNewMessage || urgencyChanged) && timeSinceLast >= URGENT_COOLDOWN_MS -> true
            // Normal cooldown for same message
            timeSinceLast >= cooldown -> true
            else -> false
        }

        if (shouldSpeak) {
            // Set speech rate based on urgency
            when (instruction.urgency) {
                NavigationAdvisor.Urgency.URGENT -> tts?.setSpeechRate(0.95f)
                NavigationAdvisor.Urgency.ALERT -> tts?.setSpeechRate(0.85f)
                NavigationAdvisor.Urgency.CALM -> tts?.setSpeechRate(0.80f)
            }

            tts?.speak(instruction.message, TextToSpeech.QUEUE_FLUSH, null, "nav_${currentTime}")
            lastSpokenTime = currentTime
            lastMessage = instruction.message
            lastUrgency = instruction.urgency

            Log.d("VoiceFeedback", "[${instruction.urgency}] ${instruction.message}")
        }
    }

    fun shutdown() {
        tts?.stop()
        tts?.shutdown()
    }
}
