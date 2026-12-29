package dev.curio.engine.release;

/** A release that must not be served: damaged, incomplete, or giving different answers than when it was built. */
public class InvalidReleaseException extends RuntimeException {

    public InvalidReleaseException(String message) {
        super(message);
    }

    public InvalidReleaseException(String message, Throwable cause) {
        super(message, cause);
    }
}
