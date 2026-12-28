package io.github.pulpogato.common;

/**
 * The type of the fancy type.
 */
public enum Mode {
    /**
     * Any of
     */
    ANY_OF,
    /**
     * All of
     */
    ALL_OF,
    /**
     * One of; the first successfully parsed declared branch wins if candidates overlap.
     */
    ONE_OF
}
