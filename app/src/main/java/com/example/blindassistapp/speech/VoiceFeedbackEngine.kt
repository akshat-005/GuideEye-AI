package com.example.blindassistapp.speech

import android.content.Context
import android.speech.tts.TextToSpeech
import android.util.Log
import com.example.blindassistapp.fusion.NavigationAdvisor
import java.util.Locale

class VoiceFeedbackEngine(context: Context) : TextToSpeech.OnInitListener {

    private var tts: TextToSpeech? = null
    private var isInitialized = false

    // Cooldown between announcements
    private var lastSpokenTime = 0L
    private val NORMAL_COOLDOWN_MS = 4000L
    private val URGENT_COOLDOWN_MS = 2000L

    // Track last message to avoid repeating the same thing
    private var lastMessage = ""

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
                
                // Set a calm, slightly slower speech rate (like Google Maps)
                tts?.setSpeechRate(0.85f)
                tts?.setPitch(1.0f)
                
                Log.d("VoiceFeedback", "TTS initialized successfully")
            }
        }
    }

    /**
     * Speaks a navigation instruction with urgency-aware timing and tone.
     */
    fun speakNavigation(instruction: NavigationAdvisor.NavigationInstruction) {
        if (!isInitialized) return

        val currentTime = System.currentTimeMillis()
        val cooldown = when (instruction.urgency) {
            NavigationAdvisor.Urgency.URGENT -> URGENT_COOLDOWN_MS
            NavigationAdvisor.Urgency.ALERT -> NORMAL_COOLDOWN_MS
            NavigationAdvisor.Urgency.CALM -> NORMAL_COOLDOWN_MS + 1000L // extra pause for calm messages
        }

        // Don't repeat the exact same message unless enough time has passed
        val isNewMessage = instruction.message != lastMessage

        if (currentTime - lastSpokenTime >= cooldown || (isNewMessage && currentTime - lastSpokenTime >= URGENT_COOLDOWN_MS)) {
            // Adjust speech rate based on urgency
            when (instruction.urgency) {
                NavigationAdvisor.Urgency.URGENT -> tts?.setSpeechRate(0.95f)  // slightly faster for urgency
                NavigationAdvisor.Urgency.ALERT -> tts?.setSpeechRate(0.85f)   // normal calm pace
                NavigationAdvisor.Urgency.CALM -> tts?.setSpeechRate(0.80f)    // relaxed pace
            }

            tts?.speak(instruction.message, TextToSpeech.QUEUE_FLUSH, null, "nav_${currentTime}")
            lastSpokenTime = currentTime
            lastMessage = instruction.message
            
            Log.d("VoiceFeedback", "Speaking [${instruction.urgency}]: ${instruction.message}")
        }
    }

    fun shutdown() {
        tts?.stop()
        tts?.shutdown()
    }
}
