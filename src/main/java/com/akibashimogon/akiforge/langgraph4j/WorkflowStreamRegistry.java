package com.akibashimogon.akiforge.langgraph4j;

import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

public final class WorkflowStreamRegistry {

    private static final ConcurrentHashMap<String, StreamChannel> CHANNELS = new ConcurrentHashMap<>();

    private WorkflowStreamRegistry() {
    }

    public static String register(Consumer<String> consumer) {
        String channelId = UUID.randomUUID().toString();
        CHANNELS.put(channelId, new StreamChannel(consumer));
        return channelId;
    }

    public static StreamChannel get(String channelId) {
        return CHANNELS.get(channelId);
    }

    public static void remove(String channelId) {
        CHANNELS.remove(channelId);
    }

    public static final class StreamChannel {

        private final Consumer<String> consumer;
        private final AtomicBoolean consumed = new AtomicBoolean();

        private StreamChannel(Consumer<String> consumer) {
            this.consumer = consumer;
        }

        public Consumer<String> getConsumer() {
            return consumer;
        }

        public boolean tryConsume() {
            return consumed.compareAndSet(false, true);
        }
    }
}
