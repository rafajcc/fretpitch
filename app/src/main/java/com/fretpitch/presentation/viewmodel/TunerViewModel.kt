package com.fretpitch.presentation.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.fretpitch.data.audio.TonePlayer
import com.fretpitch.data.mapper.FrequencyMapper
import com.fretpitch.domain.model.GuitarString
import com.fretpitch.domain.model.Note
import com.fretpitch.domain.model.TunerState
import com.fretpitch.domain.repository.PitchDetector
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import javax.inject.Inject
import kotlin.math.abs

@HiltViewModel
class TunerViewModel @Inject constructor(
    private val pitchDetector: PitchDetector,
    private val frequencyMapper: FrequencyMapper,
    private val tonePlayer: TonePlayer
) : ViewModel() {

    private val _tunerState = MutableStateFlow(TunerState())
    val tunerState: StateFlow<TunerState> = _tunerState.asStateFlow()

    private var listeningJob: Job? = null
    private var silenceJob: Job? = null
    private var lastTunedString: GuitarString? = null
    
    // Stability filter removed for higher sensitivity, 
    // relying on PitchDetectorImpl null return for floor noise.
    private var lastInTuneStatus: Boolean = false

    companion object {
        private const val GUITAR_MIN_FREQUENCY = 70f
        private const val GUITAR_MAX_FREQUENCY = 1100f
        private const val MIN_AMPLITUDE = 0.002f // Max sensitivity
        private const val PLAYED_NOTE_CONFIDENCE = 0.20f // Even more permissive
        private const val SILENCE_HOLD_MS = 1500L
        private const val TUNED_HOLD_MS = 2500L
    }

    fun startListening() {
        if (listeningJob?.isActive == true) return

        lastTunedString = null
        lastInTuneStatus = false
        
        _tunerState.update { it.copy(isListening = true) }
        pitchDetector.start()

        listeningJob = viewModelScope.launch {
            pitchDetector.pitchResults().collect { result ->
                // Basic filtering
                if (result.frequency < GUITAR_MIN_FREQUENCY ||
                    result.frequency > GUITAR_MAX_FREQUENCY ||
                    result.confidence > PLAYED_NOTE_CONFIDENCE ||
                    result.amplitude < MIN_AMPLITUDE
                ) {
                    lastInTuneStatus = false
                    return@collect
                }

                val midiNote = frequencyMapper.frequencyToMidiNote(result.frequency) ?: return@collect
                val note = frequencyMapper.midiNoteToNote(midiNote) ?: return@collect
                val exactFreq = frequencyMapper.midiNoteToFrequency(midiNote)
                
                // Frequency to cents offset calculation
                val cents = if (exactFreq > 0f) {
                    1200f * kotlin.math.log2(result.frequency / exactFreq)
                } else 0f
                
                val matchedString = findMatchingString(midiNote)
                val inTune = abs(cents) <= 5f
                
                // Success sound logic: transition from not-in-tune to in-tune
                val justTuned = inTune && !lastInTuneStatus && matchedString != null
                lastInTuneStatus = inTune

                if (matchedString != null && inTune &&
                    matchedString !in _tunerState.value.tunedStrings
                ) {
                    _tunerState.update {
                        it.copy(tunedStrings = it.tunedStrings + matchedString)
                    }
                }

                lastTunedString = matchedString?.takeIf { inTune }

                _tunerState.update {
                    it.copy(
                        detectedFrequency = result.frequency,
                        detectedNote = note,
                        centsOffset = cents,
                        matchedString = matchedString,
                        confidence = result.confidence,
                        lastUpdateTimeMs = System.currentTimeMillis(),
                        isStringTuned = justTuned
                    )
                }

                if (justTuned) {
                    viewModelScope.launch { tonePlayer.playStringTuned() }
                }

                resetSilenceTimer(if (inTune) TUNED_HOLD_MS else SILENCE_HOLD_MS)
            }
        }
    }

    fun stopListening() {
        listeningJob?.cancel()
        listeningJob = null
        silenceJob?.cancel()
        silenceJob = null
        lastTunedString = null
        pitchDetector.stop()
        _tunerState.update {
            it.copy(
                isListening = false,
                detectedFrequency = 0f,
                detectedNote = null,
                centsOffset = 0f,
                matchedString = null,
                confidence = 0f,
                lastUpdateTimeMs = 0L,
                isStringTuned = false,
                tunedStrings = emptySet()
            )
        }
    }

    private fun resetSilenceTimer(holdMs: Long) {
        silenceJob?.cancel()
        silenceJob = viewModelScope.launch {
            delay(holdMs)
            if (isActive) {
                lastInTuneStatus = false
                _tunerState.update {
                    it.copy(
                        detectedFrequency = 0f,
                        detectedNote = null,
                        centsOffset = 0f,
                        matchedString = null,
                        confidence = 0f,
                        isStringTuned = false
                    )
                }
            }
        }
    }

    private fun findMatchingString(midiNote: Int): GuitarString? {
        return GuitarString.all().find { it.openNoteMidi == midiNote }
    }
}
