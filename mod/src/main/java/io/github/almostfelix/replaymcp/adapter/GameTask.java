package io.github.almostfelix.replaymcp.adapter;

/** Work to run on the client thread. */
@FunctionalInterface
interface GameTask<T> {
    T run() throws Exception;
}
