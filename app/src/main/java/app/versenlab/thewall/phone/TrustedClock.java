package app.versenlab.thewall.phone;

/**
 * Time the phone's clock setting can't move. Every window and the 24 h notice run
 * on this, so setting the date forward earns nothing.
 *
 * It only ever adds elapsedRealtime deltas. A reboot resets elapsedRealtime, so a
 * new boot adds nothing for the time before it: the notice counts phone-on time,
 * and powering off can't shorten it.
 */
final class TrustedClock {
    long trusted;
    long elapsedAt;
    int bootCount;

    TrustedClock(long trusted, long elapsedAt, int bootCount) {
        this.trusted = trusted;
        this.elapsedAt = elapsedAt;
        this.bootCount = bootCount;
    }

    long now(long elapsed, int boot) {
        if (boot != bootCount || elapsed < elapsedAt) {
            bootCount = boot;
            elapsedAt = elapsed;
            return trusted;
        }
        trusted += elapsed - elapsedAt;
        elapsedAt = elapsed;
        return trusted;
    }
}
