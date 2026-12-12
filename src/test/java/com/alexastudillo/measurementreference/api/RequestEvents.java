package com.alexastudillo.measurementreference.api;

import java.util.List;
import java.util.concurrent.*;
import java.util.logging.*;
import org.jboss.logmanager.ExtLogRecord;
import org.jboss.logmanager.formatters.PatternFormatter;

final class RequestEvents extends Handler implements AutoCloseable {
    record Event(String process,String actor,String message,String thread) {}
    final List<Event> events = new CopyOnWriteArrayList<>();
    final ConcurrentMap<String,CompletableFuture<Void>> done = new ConcurrentHashMap<>();

    void awaitCompletion(String id) {
        done.computeIfAbsent(id,k->new CompletableFuture<>()).orTimeout(5,TimeUnit.SECONDS).join();
    }
    private final Logger root = Logger.getLogger("");
    private final PatternFormatter format = new PatternFormatter("%s");

    RequestEvents() {
        root.addHandler(this);
    }

    @Override public void publish(LogRecord record) {
        if (record instanceof ExtLogRecord event) {
            String message = format.format(event);
            events.add(new Event(event.getMdc("processId"),event.getMdc("userId"),
                message,event.getThreadName()));
            String id=event.getMdc("processId");
            if (id!=null && message.startsWith("HTTP "))
                done.computeIfAbsent(id,k->new CompletableFuture<>()).complete(null);
        }
    }

    List<Event> forId(String id) {
        return events.stream().filter(e -> id.equals(e.process())).toList();
    }

    @Override public void flush() {}
    @Override public void close() { root.removeHandler(this); }
}
