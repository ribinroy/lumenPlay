package com.ribin.lumenplay.core.music

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged

/**
 * No navigation sound over music: none while it plays or is about to go on (buffering, the next song),
 * as Settings → Sound says while it is paused, stopped or muted. Theme music is not meant. The same rule
 * as the web app's `navSound.ts` (spec/cases/nav-sound.json).
 */
object NavSoundRule {
    fun silent(state: PlayState, muted: Boolean): Boolean = !muted && (state == PlayState.PLAYING || state == PlayState.LOADING)

    /** Right now. */
    fun silent(p: MusicPlayer): Boolean = silent(p.state.value, p.muted.value)
    fun silence(p: MusicPlayer): Flow<Boolean> = combine(p.state, p.muted, ::silent).distinctUntilChanged()
}
