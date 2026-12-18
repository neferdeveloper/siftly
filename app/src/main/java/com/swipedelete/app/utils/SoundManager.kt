package com.swipedelete.app.utils

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
import com.swipedelete.app.R

/**
 * Lightweight SoundPool-based sound manager.
 * Uses OnLoadCompleteListener to avoid playing before load finishes.
 */
class SoundManager(context: Context) {

    private val pool: SoundPool = SoundPool.Builder()
        .setMaxStreams(3)
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
        )
        .build()

    private val loadedSounds = mutableSetOf<Int>()
    private var released = false

    private val soundSwipeRight: Int
    private val soundSwipeLeft: Int
    private val soundTrashEmpty: Int

    // Volume: 0.25f = subtle
    private val volume = 0.25f

    init {
        pool.setOnLoadCompleteListener { _, sampleId, status ->
            if (status == 0) loadedSounds.add(sampleId)
        }
        soundSwipeRight = pool.load(context, R.raw.siftly_swipe_keep, 1)
        soundSwipeLeft = pool.load(context, R.raw.siftly_swipe_trash, 1)
        soundTrashEmpty = pool.load(context, R.raw.siftly_empty_trash, 1)
    }

    fun playSwipeRight() = playIfLoaded(soundSwipeRight)
    fun playSwipeLeft() = playIfLoaded(soundSwipeLeft)
    fun playTrashEmpty() = playIfLoaded(soundTrashEmpty)

    private fun playIfLoaded(soundId: Int) {
        if (!released && soundId in loadedSounds) {
            pool.play(soundId, volume, volume, 1, 0, 1f)
        }
    }

    fun release() {
        released = true
        pool.release()
    }
}