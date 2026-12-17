package io.smallrye.context.test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.Map;

import org.eclipse.microprofile.context.spi.ThreadContextProvider;
import org.eclipse.microprofile.context.spi.ThreadContextSnapshot;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import io.smallrye.context.CleanAutoCloseable;
import io.smallrye.context.SmallRyeContextManager;
import io.smallrye.context.SmallRyeThreadContext;
import io.smallrye.context.impl.DefaultValues;
import io.smallrye.context.test.util.AbstractTest;

/**
 * A provider which throws from {@code begin()} or {@code endContext()} must not leave the contexts of the other
 * providers, or SmallRye's current {@code ThreadContext}, on the thread.
 */
class ProviderFailureCleanupTest extends AbstractTest {

    static final ThreadLocal<String> VALUE = new ThreadLocal<>();

    @AfterEach
    void clearValue() {
        VALUE.remove();
    }

    @Test
    void beginFailureEndsTheContextsThatAlreadyBegan() {
        Failure failure = new Failure(true);
        Runnable task = contextualTask(failure);
        try (CleanAutoCloseable ignored = SmallRyeThreadContext.withThreadContext(null)) {
            VALUE.set("caller");

            IllegalStateException thrown = assertThrows(IllegalStateException.class, task::run);

            assertEquals("begin failed", thrown.getMessage());
            assertEquals("caller", VALUE.get());
            assertNull(SmallRyeThreadContext.getCurrentThreadContext(null));
            assertEquals(2, failure.begins);
            assertEquals(1, failure.ends);
        }
    }

    @Test
    void endFailureStillEndsTheOtherContexts() {
        Failure failure = new Failure(false);
        Runnable task = contextualTask(failure);
        try (CleanAutoCloseable ignored = SmallRyeThreadContext.withThreadContext(null)) {
            VALUE.set("caller");

            IllegalStateException thrown = assertThrows(IllegalStateException.class, task::run);

            assertEquals("end failed", thrown.getMessage());
            assertEquals("caller", VALUE.get());
            assertNull(SmallRyeThreadContext.getCurrentThreadContext(null));
            assertEquals(2, failure.ends);
        }
    }

    @Test
    void taskFailureIsKeptWhenAnEndFails() {
        Failure failure = new Failure(false);
        RuntimeException taskFailure = new RuntimeException("task failed");
        Runnable task = contextualTask(failure, () -> {
            throw taskFailure;
        });
        try (CleanAutoCloseable ignored = SmallRyeThreadContext.withThreadContext(null)) {
            VALUE.set("caller");

            RuntimeException thrown = assertThrows(RuntimeException.class, task::run);

            assertSame(taskFailure, thrown);
            assertEquals("end failed", thrown.getSuppressed()[0].getMessage());
            assertEquals("caller", VALUE.get());
            assertNull(SmallRyeThreadContext.getCurrentThreadContext(null));
        }
    }

    private static Runnable contextualTask(Failure failure) {
        return contextualTask(failure, () -> {
        });
    }

    private static Runnable contextualTask(Failure failure, Runnable runnable) {
        SmallRyeContextManager manager = new SmallRyeContextManager.Builder()
                .withThreadContextProviders(new ValueProvider("one", failure), new ValueProvider("two", failure))
                .withDefaultValues(DefaultValues.empty())
                .build();
        return manager.allPropagatedThreadContext().contextualRunnable(runnable);
    }

    /**
     * Throws at the second begin, or else at the first end, counted across both providers, since the order of the
     * providers is not fixed.
     */
    static final class Failure {
        final boolean atBegin;
        int begins;
        int ends;

        Failure(boolean atBegin) {
            this.atBegin = atBegin;
        }
    }

    /**
     * Sets {@link #VALUE} to its own name at begin and restores the previous value at end.
     */
    static final class ValueProvider implements ThreadContextProvider {
        private final String name;
        private final Failure failure;

        ValueProvider(String name, Failure failure) {
            this.name = name;
            this.failure = failure;
        }

        @Override
        public ThreadContextSnapshot currentContext(Map<String, String> props) {
            return () -> {
                if (++failure.begins == 2 && failure.atBegin) {
                    throw new IllegalStateException("begin failed");
                }
                String previous = VALUE.get();
                VALUE.set(name);
                return () -> {
                    VALUE.set(previous);
                    if (++failure.ends == 1 && !failure.atBegin) {
                        throw new IllegalStateException("end failed");
                    }
                };
            };
        }

        @Override
        public ThreadContextSnapshot clearedContext(Map<String, String> props) {
            return currentContext(props);
        }

        @Override
        public String getThreadContextType() {
            return name;
        }
    }
}
