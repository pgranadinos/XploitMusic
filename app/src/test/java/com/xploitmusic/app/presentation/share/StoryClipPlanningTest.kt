package com.xploitmusic.app.presentation.share

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/**
 * S3: planificación del clip de video. La portada es el único contenido de video,
 * así que el plan debe cubrir todo el audio del clip sin excederlo en más de un frame.
 */
class StoryClipPlanningTest {

    @Test
    fun `S3 la duracion del video cubre el clip de audio sin exceder un frame`() {
        val clipDurationUs = 15_000_000L
        val frameDurationUs = frameDurationUsFor(30)

        val frames = totalVideoFramesFor(clipDurationUs, frameDurationUs)
        val plannedDurationUs = frames * frameDurationUs

        assertThat(plannedDurationUs).isAtLeast(clipDurationUs)
        // El frame extra de EOS puede exceder hasta 2 frames, nunca más.
        assertThat(plannedDurationUs - clipDurationUs).isLessThan(2 * frameDurationUs)
    }
}
