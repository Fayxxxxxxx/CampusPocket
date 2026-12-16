package dev.campuspocket.app;
class Store {
    static final class Voice {
        final String id, key;
        Voice() { this("", ""); }
        Voice(String id, String key) { this.id = id; this.key = key; }
    }
}
