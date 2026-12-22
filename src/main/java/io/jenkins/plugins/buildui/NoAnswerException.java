package io.jenkins.plugins.buildui;

/**
 * A repository or server that was asked gave no answer to go by: it could not
 * be reached, broke off or took too long. The value that needed the answer is
 * not known to be wrong. A form is told like any other error; a queued build
 * waits and is checked again ({@link RefGuard}).
 */
final class NoAnswerException extends IllegalArgumentException {

    private static final long serialVersionUID = 1L;

    NoAnswerException(String message) {
        super(message);
    }

    NoAnswerException(String message, Throwable cause) {
        super(message, cause);
    }
}
