package com.example.tuxracer_android.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.SoundPool
import kotlin.random.Random

/**
 * Plays authentic Extreme Tux Racer WAV sound effects (SoundPool) and OGG music tracks (MediaPlayer).
 */
class GameAudioManager(private val context: Context) {
    private val soundPool: SoundPool
    private val soundIds = HashMap<String, Int>()
    private var mediaPlayer: MediaPlayer? = null
    private var currentMusicAsset: String? = null

    private var activeSlideSoundName: String = ""
    private var activeSlideStreamId: Int = 0

    @Volatile
    var musicEnabled: Boolean = true
        set(value) {
            field = value
            if (!value) {
                mediaPlayer?.pause()
            } else {
                mediaPlayer?.let { mp ->
                    if (!mp.isPlaying) {
                        try { mp.start() } catch (_: Exception) {}
                    }
                }
            }
        }

    @Volatile
    var sfxEnabled: Boolean = true
        set(value) {
            field = value
            if (!value) stopTerrainSlide()
        }

    @Volatile
    var musicVolume: Float = 0.55f
        set(value) {
            field = value.coerceIn(0f, 1f)
            try { mediaPlayer?.setVolume(field, field) } catch (_: Exception) {}
        }

    @Volatile
    var sfxVolume: Float = 0.85f
        set(value) {
            field = value.coerceIn(0f, 1f)
        }

    init {
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_GAME)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        soundPool = SoundPool.Builder()
            .setMaxStreams(8)
            .setAudioAttributes(attrs)
            .build()

        val sfxMap = mapOf(
            "tree_hit" to "etr/sounds/tree_hit.wav",
            "snow_sound" to "etr/sounds/snow_slide.wav",
            "ice_sound" to "etr/sounds/ice_slide.wav",
            "rock_sound" to "etr/sounds/rock_slide.wav",
            "grass_sound" to "etr/sounds/grass_slide.wav",
            "mud_sound" to "etr/sounds/mud_slide.wav",
            "leaves_sound" to "etr/sounds/leaves_slide.wav",
            "pickup1" to "etr/sounds/pickup1.wav",
            "pickup2" to "etr/sounds/pickup2.wav",
            "pickup3" to "etr/sounds/pickup3.wav"
        )
        for ((name, assetPath) in sfxMap) {
            try {
                context.assets.openFd(assetPath).use { afd ->
                    soundIds[name] = soundPool.load(afd, 1)
                }
            } catch (_: Exception) {
            }
        }
    }

    fun playMenuMusic() = playMusic("etr/music/start1-jt.ogg", loop = true)

    fun playRaceMusic(theme: String) {
        val asset = when (theme.lowercase()) {
            "calm" -> "etr/music/calmrace-ks.ogg"
            "spunky" -> "etr/music/spunkyrace-ks.ogg"
            else -> "etr/music/race1-jt.ogg"
        }
        playMusic(asset, loop = true)
    }

    fun playFinishMusic(won: Boolean) {
        val asset = if (won) "etr/music/wonrace1-jt.ogg" else "etr/music/lostrace-ks.ogg"
        playMusic(asset, loop = false)
    }

    private fun playMusic(assetPath: String, loop: Boolean) {
        if (currentMusicAsset == assetPath && mediaPlayer != null) {
            if (musicEnabled && mediaPlayer?.isPlaying == false) {
                try { mediaPlayer?.start() } catch (_: Exception) {}
            }
            return
        }
        stopMusic()
        currentMusicAsset = assetPath
        try {
            val afd = context.assets.openFd(assetPath)
            val mp = MediaPlayer()
            mp.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_GAME)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            mp.setDataSource(afd.fileDescriptor, afd.startOffset, afd.length)
            afd.close()
            mp.isLooping = loop
            mp.setVolume(musicVolume, musicVolume)
            mp.prepare()
            if (musicEnabled) {
                mp.start()
            }
            mediaPlayer = mp
        } catch (_: Exception) {
            currentMusicAsset = null
        }
    }

    fun stopMusic() {
        try {
            mediaPlayer?.stop()
            mediaPlayer?.release()
        } catch (_: Exception) {
        }
        mediaPlayer = null
        currentMusicAsset = null
    }

    fun playTreeHit() {
        if (!sfxEnabled) return
        val id = soundIds["tree_hit"] ?: return
        soundPool.play(id, sfxVolume, sfxVolume, 2, 0, 1.0f)
    }

    fun playHerringPickup() {
        if (!sfxEnabled) return
        val pick = when (Random.nextInt(3)) {
            0 -> "pickup1"
            1 -> "pickup2"
            else -> "pickup3"
        }
        val id = soundIds[pick] ?: return
        soundPool.play(id, sfxVolume * 0.9f, sfxVolume * 0.9f, 2, 0, 1.0f)
    }

    fun updateTerrainSlide(soundName: String, speedNorm: Float) {
        if (!sfxEnabled || soundName.isEmpty() || speedNorm < 0.05f) {
            stopTerrainSlide()
            return
        }
        val baseGain = when (soundName) {
            "snow_sound" -> 0.25f
            "ice_sound" -> 0.45f
            else -> 0.65f
        }
        val vol = (sfxVolume * baseGain * (0.25f + 0.75f * speedNorm)).coerceIn(0f, 1f)
        val pitch = (0.85f + 0.35f * speedNorm).coerceIn(0.75f, 1.35f)

        if (soundName != activeSlideSoundName || activeSlideStreamId == 0) {
            stopTerrainSlide()
            val id = soundIds[soundName] ?: return
            activeSlideSoundName = soundName
            activeSlideStreamId = soundPool.play(id, vol, vol, 1, -1, pitch)
        } else {
            soundPool.setVolume(activeSlideStreamId, vol, vol)
            soundPool.setRate(activeSlideStreamId, pitch)
        }
    }

    fun stopTerrainSlide() {
        if (activeSlideStreamId != 0) {
            try { soundPool.stop(activeSlideStreamId) } catch (_: Exception) {}
            activeSlideStreamId = 0
        }
        activeSlideSoundName = ""
    }

    fun onPause() {
        stopTerrainSlide()
        try { mediaPlayer?.pause() } catch (_: Exception) {}
    }

    fun onResume() {
        if (musicEnabled) {
            try {
                if (mediaPlayer?.isPlaying == false) mediaPlayer?.start()
            } catch (_: Exception) {}
        }
    }

    fun release() {
        stopTerrainSlide()
        stopMusic()
        soundPool.release()
    }
}
