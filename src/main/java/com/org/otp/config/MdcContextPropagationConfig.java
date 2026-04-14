package com.org.otp.config;

import org.reactivestreams.Subscription;
import org.slf4j.MDC;
import org.springframework.context.annotation.Configuration;
import reactor.core.CoreSubscriber;
import reactor.core.publisher.Hooks;
import reactor.core.publisher.Operators;
import reactor.util.context.Context;

import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Propagates Reactor Context keys prefixed with "mdc." into SLF4J MDC
 * before each reactive operator executes.
 *
 * This is necessary because Reactor operators may run on different threads
 * and SLF4J MDC is ThreadLocal — without this hook, [reqId=] is always empty.
 *
 * Usage: write keys as "mdc.requestId", "mdc.tenantId" into the Reactor Context
 * (done in ApiKeyFilter via contextWrite). This hook then copies them to MDC.
 */
@Configuration
public class MdcContextPropagationConfig {

    static final String MDC_CONTEXT_REACTOR_KEY = "MdcContextPropagation";
    static final String MDC_KEY_PREFIX = "mdc.";

    @PostConstruct
    public void install() {
        Hooks.onEachOperator(MDC_CONTEXT_REACTOR_KEY,
                Operators.lift((scannable, subscriber) -> new MdcContextSubscriber<>(subscriber)));
    }

    @PreDestroy
    public void uninstall() {
        Hooks.resetOnEachOperator(MDC_CONTEXT_REACTOR_KEY);
    }

    /**
     * Subscriber wrapper that copies "mdc.*" keys from Reactor Context into
     * SLF4J MDC around each onNext/onError/onComplete signal.
     */
    static final class MdcContextSubscriber<T> implements CoreSubscriber<T> {

        private final CoreSubscriber<T> delegate;
        private final Context context;

        MdcContextSubscriber(CoreSubscriber<T> delegate) {
            this.delegate = delegate;
            this.context = delegate.currentContext();
        }

        @Override
        public Context currentContext() {
            return context;
        }

        @Override
        public void onSubscribe(Subscription s) {
            delegate.onSubscribe(s);
        }

        @Override
        public void onNext(T t) {
            Map<String, String> mdcEntries = extractMdcEntries();
            Map<String, String> previous = copyToMdc(mdcEntries);
            try {
                delegate.onNext(t);
            } finally {
                restoreMdc(previous, mdcEntries.keySet());
            }
        }

        @Override
        public void onError(Throwable t) {
            Map<String, String> mdcEntries = extractMdcEntries();
            Map<String, String> previous = copyToMdc(mdcEntries);
            try {
                delegate.onError(t);
            } finally {
                restoreMdc(previous, mdcEntries.keySet());
            }
        }

        @Override
        public void onComplete() {
            Map<String, String> mdcEntries = extractMdcEntries();
            Map<String, String> previous = copyToMdc(mdcEntries);
            try {
                delegate.onComplete();
            } finally {
                restoreMdc(previous, mdcEntries.keySet());
            }
        }

        private Map<String, String> extractMdcEntries() {
            return context.stream()
                    .filter(e -> e.getKey() instanceof String key && key.startsWith(MDC_KEY_PREFIX))
                    .collect(Collectors.toMap(
                            e -> ((String) e.getKey()).substring(MDC_KEY_PREFIX.length()),
                            e -> String.valueOf(e.getValue())));
        }

        private Map<String, String> copyToMdc(Map<String, String> entries) {
            Map<String, String> previous = entries.keySet().stream()
                    .filter(k -> MDC.get(k) != null)
                    .collect(Collectors.toMap(k -> k, MDC::get));
            entries.forEach(MDC::put);
            return previous;
        }

        private void restoreMdc(Map<String, String> previous, java.util.Set<String> added) {
            added.forEach(k -> {
                if (previous.containsKey(k)) {
                    MDC.put(k, previous.get(k));
                } else {
                    MDC.remove(k);
                }
            });
        }
    }
}
