package org.openysm.showcase.molang.runtime;

import org.openysm.showcase.OpenYsmShowcase;
import org.openysm.showcase.molang.parser.ast.Expression;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

public interface ExecutionContext<TEntity> {
    TEntity entity();

    default boolean restricted() {
        return false;
    }

    /** False after published MoLang switches to an arrow target. */
    default boolean isPublishedRoot() {
        return false;
    }

    default void spend(int operations) {
    }

    default int claimEffect(PublishedExecution.Effect effect, int requested) {
        return requested;
    }

    @Nullable
    Object eval(@NotNull Expression expression2);

    @Nullable
    Object evalAll(@NotNull Iterable<Expression> iterable, boolean z);

    @Nullable
    default Object evalSafe(@NotNull Expression expression2) {
        try {
            return eval(expression2);
        } catch (PublishedExecution.LimitExceeded limit) {
            throw limit;
        } catch (Exception e) {
            if (restricted()) return null;
            OpenYsmShowcase.LOGGER.debug("Failed to evaluate molang expression.", e);
            return null;
        }
    }

    @Nullable
    default Object evalAllSafe(@NotNull Iterable<Expression> iterable, boolean z) {
        try {
            return evalAll(iterable, z);
        } catch (PublishedExecution.LimitExceeded limit) {
            throw limit;
        } catch (Exception e) {
            if (restricted()) return null;
            OpenYsmShowcase.LOGGER.debug("Failed to evaluate molang expression.", e);
            return null;
        }
    }
}