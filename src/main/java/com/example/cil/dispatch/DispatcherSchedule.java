package com.example.cil.dispatch;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Polls the outbox. Disabled in tests, which call {@link OutboxDispatcher#runOnce()} directly. */
@Component
@ConditionalOnProperty(name = "cil.dispatcher.enabled", havingValue = "true", matchIfMissing = true)
public class DispatcherSchedule {
    private final OutboxDispatcher dispatcher;

    public DispatcherSchedule(OutboxDispatcher dispatcher) {
        this.dispatcher = dispatcher;
    }

    @Scheduled(fixedDelayString = "${cil.dispatcher.poll-interval:1s}")
    public void poll() {
        dispatcher.runOnce();
    }
}
