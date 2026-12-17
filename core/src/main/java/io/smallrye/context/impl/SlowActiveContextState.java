package io.smallrye.context.impl;

import java.util.List;

import org.eclipse.microprofile.context.spi.ThreadContextController;
import org.eclipse.microprofile.context.spi.ThreadContextSnapshot;

import io.smallrye.context.CleanAutoCloseable;
import io.smallrye.context.SmallRyeThreadContext;

/**
 * Restores a context and allows you to clean it up (unrestore it).
 */
public class SlowActiveContextState implements CleanAutoCloseable {

    private final ThreadContextController[] activeContext;
    private final CleanAutoCloseable activeThreadContext;

    /**
     * Restores a previously captured context.
     *
     * @param threadContext the thread context
     * @param threadContextSnapshots the captured snapshots
     */
    public SlowActiveContextState(SmallRyeThreadContext threadContext, List<ThreadContextSnapshot> threadContextSnapshots) {
        activeContext = new ThreadContextController[threadContextSnapshots.size()];
        int begun = 0;
        try {
            for (ThreadContextSnapshot threadContextSnapshot : threadContextSnapshots) {
                activeContext[begun] = threadContextSnapshot.begin();
                begun++;
            }
        } catch (RuntimeException | Error e) {
            // restore the contexts that already began, so that they don't stay on the thread
            endContexts(begun, e);
            throw e;
        }
        activeThreadContext = SmallRyeThreadContext.withThreadContext(threadContext);
    }

    /**
     * Unrestores / clean-up a previously restored context.
     */
    @Override
    public void close() {
        Throwable failure = endContexts(activeContext.length, null);
        activeThreadContext.close();
        if (failure instanceof RuntimeException) {
            throw (RuntimeException) failure;
        }
        if (failure instanceof Error) {
            throw (Error) failure;
        }
    }

    /**
     * Ends the first {@code count} contexts in reverse order, even if some of them throw.
     *
     * @param count the number of contexts to end
     * @param failure the failure so far, or {@code null}
     * @return the first failure, with the later ones suppressed, or {@code null}
     */
    private Throwable endContexts(int count, Throwable failure) {
        for (int i = count - 1; i >= 0; i--) {
            try {
                activeContext[i].endContext();
            } catch (RuntimeException | Error e) {
                if (failure == null) {
                    failure = e;
                } else {
                    failure.addSuppressed(e);
                }
            }
        }
        return failure;
    }
}
