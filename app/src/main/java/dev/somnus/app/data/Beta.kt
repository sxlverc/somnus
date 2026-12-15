package dev.somnus.app.data

import androidx.annotation.StringRes
import dev.somnus.app.R

/**
 * What the beta switch currently unlocks.
 *
 * The switch means one thing - "I want the new stuff" - and does two: update
 * checks start accepting pre-releases, and everything listed here appears in
 * the app. Splitting those into two settings would be two bedtime decisions
 * for one intention, and [SettingsRepository] is deliberately small.
 *
 * This list exists so Settings can say what is actually in beta rather than
 * asking someone to accept an unnamed amount of risk. It is expected to be
 * empty between features, and Settings says so when it is; a switch that
 * promises nothing in particular is worse than one that admits there is
 * nothing to promise yet.
 *
 * Promoting a feature means deleting its entry here and dropping the `beta`
 * check at the place that reads it - nothing else holds on to the flag.
 */
enum class BetaFeature(
    @param:StringRes val labelRes: Int,
    @param:StringRes val explainRes: Int,
) {
    /**
     * The mix-wide effects: how closed-in, how far away, how large a room.
     *
     * In beta because the amounts behind them were reasoned rather than
     * heard. The reverb in particular has never been listened to on a phone,
     * and an ambient app whose reverb is wrong is worse than one that has
     * none.
     */
    EFFECTS(R.string.beta_effects, R.string.beta_effects_explain),
    ;

    companion object {
        /** Everything the switch currently turns on. */
        val all: List<BetaFeature> get() = entries
    }
}
