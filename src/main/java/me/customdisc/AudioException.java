package me.customdisc;

/** An error whose message is safe to show to players. */
public final class AudioException extends RuntimeException {
    public AudioException(String message) {
        super(message);
    }
}
