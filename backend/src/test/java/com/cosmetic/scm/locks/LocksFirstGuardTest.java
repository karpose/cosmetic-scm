package com.cosmetic.scm.locks;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.cosmetic.scm.common.LocksFirst;

import org.junit.jupiter.api.Test;
import org.springframework.aop.aspectj.annotation.AspectJProxyFactory;
import org.springframework.transaction.support.TransactionSynchronizationManager;

class LocksFirstGuardTest {
    private static final String READ = "select id from batch";
    private static final String LOCK = READ + " FOR UPDATE";

    private final LocksFirstStatementInspector inspector = new LocksFirstStatementInspector();
    private final SampleService service = proxy();

    private SampleService proxy() {
        var factory = new AspectJProxyFactory(new SampleService(inspector));
        factory.addAspect(new LocksFirstAspect());
        return factory.getProxy();
    }

    @Test
    void reportsFirstReadOnlyAfterMethodReturns() {
        assertThatThrownBy(() -> service.run(() -> {
            assertThat(inspector.inspect(READ)).isSameAs(READ);
            inspector.inspect(LOCK);
        })).isInstanceOf(AssertionError.class).hasMessageContaining("SampleService.run").hasMessageContaining(READ);
    }

    @Test
    void ignoresReadsAfterUppercaseLock() {
        service.run(() -> {
            assertThat(inspector.inspect(LOCK)).isSameAs(LOCK);
            inspector.inspect(READ);
        });
    }

    @Test
    void nestedProxyDoesNotRestartInspection() {
        SampleService inner = proxy();
        service.run(() -> {
            inspector.inspect(LOCK);
            inner.read();
        });
    }

    @Test
    void nestedFirstReadBelongsToOuterMethod() {
        SampleService inner = proxy();
        assertThatThrownBy(() -> service.run(inner::read))
                .isInstanceOf(AssertionError.class).hasMessageContaining("SampleService.run").hasMessageContaining(READ);
    }

    @Test
    void preservesFailureAndClearsStateForNextCall() {
        var failure = new IllegalStateException("业务失败");
        assertThatThrownBy(() -> service.run(() -> {
            inspector.inspect(READ);
            throw failure;
        })).isInstanceOf(AssertionError.class).hasMessageContaining(READ).hasSuppressedException(failure);

        assertThatCode(() -> service.run(() -> inspector.inspect(LOCK))).doesNotThrowAnyException();
        assertThatThrownBy(service::read).isInstanceOf(AssertionError.class).hasMessageContaining("SampleService.read");
    }

    @Test
    void failureBeforeSqlPropagatesUnchanged() {
        var failure = new IllegalArgumentException("参数校验失败");
        assertThatThrownBy(() -> service.run(() -> { throw failure; })).isSameAs(failure);
        assertThatThrownBy(service::read).isInstanceOf(AssertionError.class).hasMessageContaining("SampleService.read");
    }

    @Test
    void skipsCallsThatJoinAnExistingTransaction() {
        TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            assertThatCode(service::read).doesNotThrowAnyException();
            SampleService inner = proxy();
            assertThatCode(() -> service.run(inner::read)).doesNotThrowAnyException();
        } finally {
            TransactionSynchronizationManager.setActualTransactionActive(false);
        }
        assertThatThrownBy(service::read).isInstanceOf(AssertionError.class).hasMessageContaining("SampleService.read");
    }

    static class SampleService {
        private final LocksFirstStatementInspector inspector;

        SampleService(LocksFirstStatementInspector inspector) {
            this.inspector = inspector;
        }

        @LocksFirst
        public void run(Runnable action) {
            action.run();
        }

        @LocksFirst
        public void read() {
            inspector.inspect(READ);
        }
    }
}
