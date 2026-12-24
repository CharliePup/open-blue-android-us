package io.github.alamo3.openblue

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.alamo3.openblue.data.SecureStore
import io.github.alamo3.openblue.sound.EngineSound
import io.github.alamo3.openblue.sound.EngineSoundService
import io.github.alamo3.openblue.sound.SoundController
import io.github.alamo3.openblue.sound.SoundReadout
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The engine sound and its settings. */
class SoundModel(
    private val app: Application,
    private val store: SecureStore,
    private val online: Boolean,
    private val scope: CoroutineScope,
    private val say: (String) -> Unit,
) {
    // ----------------------------------------------------------- engine sound

    private val soundCtl: SoundController? get() = EngineSoundService.current
    var engineSound by mutableStateOf(store.engineSound?.let { n -> EngineSound.entries.firstOrNull { it.name == n } } ?: EngineSound.STARSHIP)
        private set
    var soundVolume by mutableStateOf(store.soundVolume)
        private set
    var holdRevs by mutableStateOf(store.holdRevs)
        private set
    var gearshifts by mutableStateOf(store.gearshifts)
        private set
    var soundLookaheadMs by mutableStateOf(store.soundLookaheadMs)
        private set
    var soundOn by mutableStateOf(online && EngineSoundService.current != null)
        private set
    /** Live gauge values while the sound runs. */
    var soundReadout by mutableStateOf<SoundReadout?>(null)
        private set
    /** Result of the last delay measurement, for the screen. */
    var soundDelayNote by mutableStateOf<String?>(null)
        private set
    var measuringDelay by mutableStateOf(false)
        private set
    private var soundPoll: Job? = null

    init {
        if (soundOn) pollSound()
    }

    /** Starts the engine sound (as a foreground service, so it keeps going under Android Auto). */
    fun startSound() {
        if (soundOn || !online) return
        EngineSoundService.start(app)
        soundOn = true
        pollSound()
    }

    private fun pollSound() {
        soundPoll?.cancel()
        soundPoll = scope.launch {
            var missing = 0
            while (true) {
                val c = soundCtl
                soundReadout = c?.readout
                // Stopped from the notification: reflect it here.
                missing = if (c == null) missing + 1 else 0
                if (missing > 40) {
                    soundOn = false
                    soundReadout = null
                    break
                }
                delay(50)
            }
        }
    }

    fun stopSound() {
        soundPoll?.cancel()
        soundPoll = null
        if (online && soundOn) EngineSoundService.stop(app)
        soundOn = false
        soundReadout = null
    }

    /** Revving in place: 0..1 while the slider is held, null when let go. */
    fun revEngine(throttle: Float?) {
        soundCtl?.revThrottle = throttle
    }

    fun changeEngineSound(s: EngineSound) {
        engineSound = s
        store.engineSound = s.name
        soundCtl?.sound = s
    }

    fun changeSoundVolume(v: Float) {
        soundVolume = v
        store.soundVolume = v
        soundCtl?.volume = v
    }

    fun changeHoldRevs(on: Boolean) {
        holdRevs = on
        store.holdRevs = on
        soundCtl?.holdRevs = on
    }

    fun changeGearshifts(on: Boolean) {
        gearshifts = on
        store.gearshifts = on
        soundCtl?.gearshifts = on
    }

    var soundPlacement by mutableStateOf(store.soundPlacement)
        private set

    fun changeSoundPlacement(p: Int) {
        soundPlacement = p
        store.soundPlacement = p
        soundCtl?.padSign = p.takeIf { it != 0 }
    }

    var autoSound by mutableStateOf(store.autoSound)
        private set
    var soundCarName by mutableStateOf(store.soundCarName)
        private set

    fun changeAutoSound(on: Boolean) {
        autoSound = on
        store.autoSound = on
    }

    /** The car whose Bluetooth starts and stops the sound. */
    fun setSoundCar(address: String, name: String) {
        store.soundCarAddress = address
        store.soundCarName = name
        soundCarName = name
        changeAutoSound(true)
    }

    fun forgetSoundCar() {
        store.soundCarAddress = null
        store.soundCarName = null
        soundCarName = null
        changeAutoSound(false)
    }

    fun soundMessage(text: String) {
        say(text)
    }

    fun changeSoundLookahead(ms: Int) {
        soundLookaheadMs = ms
        store.soundLookaheadMs = ms
        soundCtl?.lookaheadMs = ms.toFloat()
    }

    /** Plays clicks through the current speakers and times them with the microphone. */
    fun measureSoundDelay() {
        val c = soundCtl ?: return
        if (measuringDelay) return
        measuringDelay = true
        soundDelayNote = null
        scope.launch {
            val ms = withContext(Dispatchers.IO) { runCatching { c.measureDelayMs() }.getOrNull() }
            measuringDelay = false
            soundDelayNote = if (ms == null) {
                "Couldn't hear the clicks. Turn the volume up and try again, with the phone near a speaker."
            } else {
                // Predicting much past ~250 ms does more harm than good.
                val use = (ms - 15).coerceIn(0, 250)
                changeSoundLookahead((use / 10) * 10)
                "Measured ${ms} ms from the phone to your ears. Look-ahead set to ${soundLookaheadMs} ms."
            }
        }
    }

    /** Fills the sound screen with a mid-pull reading, for screenshots. */
    fun showDemoSound() {
        soundOn = true
        soundReadout = SoundReadout(4650f, -1, 92f, 2.6f, 0.68f, 1f, gpsFix = true, hasSensors = true)
        soundDelayNote = "Measured 182 ms from the phone to your ears. Look-ahead set to 160 ms."
        setSoundCar("00:11:22:33:44:55", "IONIQ 5")
        soundLookaheadMs = 160
    }

    /** The sound keeps running in its service; only stop watching it. */
    fun release() {
        soundPoll?.cancel()
    }
}
