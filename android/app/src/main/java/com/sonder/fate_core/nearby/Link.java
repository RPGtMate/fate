package com.sonder.fate_core.nearby;

/** One way of reaching other phones. Ids are unique within a link. All methods may be called from any thread. */
interface Link {
    interface Events {
        void state(boolean on, boolean visible, String error, String address);
        void found(String id, String name);
        void lost(String id);
        /** Both sides see the same code; each person compares it and accepts. */
        void request(String id, String name, String code, boolean incoming);
        void connected(String id, String name);
        void disconnected(String id);
        void message(String id, String text);
    }

    int MAX_TEXT = 24 * 1024;

    void start(String name, boolean visible);
    void stop();
    void connect(String id);
    void accept(String id);
    void reject(String id);
    void disconnect(String id);
    void send(String id, String text);
}
