package com.rusefi.redesign;

import com.rusefi.core.SensorCentral;
import com.rusefi.core.SensorSubscription;

import javax.swing.Timer;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;

/**
 * Live output channels for the redesigned window. Channels are read from the stock connection
 * (SensorCentral) on the connection thread and handed to the EDT, where the window redraws at a fixed
 * {@link #RATE_HZ}. Only the channels the window shows are requested.
 */
final class LiveData {
    static final int RATE_HZ = 30;

    /** Where values come from: the stock connection, or a demo engine. Called off the EDT for the connection. */
    interface Source {
        Map<String, Double> read(Collection<String> channels);
    }

    private final Set<String> wanted = new LinkedHashSet<>();
    private final Map<String, Double> current = new HashMap<>();
    private final List<Runnable> listeners = new ArrayList<>();
    private final AtomicReference<Map<String, Double>> pending = new AtomicReference<>();
    private final AtomicInteger responses = new AtomicInteger();
    private final Timer timer;
    private long hzWindowStart = System.currentTimeMillis();
    private double responseHz;

    private Source demo;
    private SensorCentral.ResponseListenerToken token;
    private boolean subscriptionDirty = true;

    LiveData() {
        timer = new Timer(1000 / RATE_HZ, e -> tick());
        timer.setCoalesce(true);
    }

    void start() {
        timer.start();
    }

    void stop() {
        timer.stop();
        unsubscribe();
    }

    /** A demo engine in place of the connection: used when no ECU is attached. */
    void setDemoSource(Source source) {
        demo = source;
        subscriptionDirty = true;
    }

    void want(String... channels) {
        for (String channel : channels) {
            if (channel != null && !channel.isEmpty() && wanted.add(channel)) {
                subscriptionDirty = true;
            }
        }
    }

    void want(Collection<String> channels) {
        want(channels.toArray(new String[0]));
    }

    void addListener(Runnable listener) {
        listeners.add(listener);
    }

    double value(String channel) {
        Double v = current.get(channel);
        return v == null ? Double.NaN : v;
    }

    Map<String, Double> values() {
        return Collections.unmodifiableMap(current);
    }

    double responseHz() {
        return responseHz;
    }

    void tickForTests() {
        tick();
    }

    private void tick() {
        if (subscriptionDirty) {
            subscriptionDirty = false;
            resubscribe();
        }
        if (demo != null) {
            pending.set(demo.read(new ArrayList<>(wanted)));
            responses.incrementAndGet();
        }
        Map<String, Double> frame = pending.getAndSet(null);
        if (frame != null) {
            current.putAll(frame);
        }
        long now = System.currentTimeMillis();
        if (now - hzWindowStart >= 1000) {
            responseHz = responses.getAndSet(0) * 1000.0 / (now - hzWindowStart);
            hzWindowStart = now;
        }
        fire();
    }

    private void fire() {
        for (Runnable listener : listeners) {
            listener.run();
        }
    }

    private void resubscribe() {
        unsubscribe();
        if (demo != null || wanted.isEmpty()) {
            return;
        }
        String[] names = wanted.toArray(new String[0]);
        SensorCentral sensors = SensorCentral.getInstance();
        token = sensors.addListener(() -> {
            Map<String, Double> frame = new HashMap<>();
            Map<String, Double> all = sensors.getOutputChannelMap();
            for (String name : names) {
                Double v = all.get(name);
                frame.put(name, v == null ? Double.NaN : v);
            }
            pending.set(frame);
            responses.incrementAndGet();
        }, new SensorSubscription(names));
    }

    private void unsubscribe() {
        if (token != null) {
            token.remove();
            token = null;
        }
    }

    /** For a demo: applies a function per channel. */
    static Source demoOf(Function<String, Double> engine) {
        return channels -> {
            Map<String, Double> out = new HashMap<>();
            for (String c : channels) {
                out.put(c, engine.apply(c));
            }
            return out;
        };
    }
}
