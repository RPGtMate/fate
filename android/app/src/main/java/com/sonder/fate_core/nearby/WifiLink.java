package com.sonder.fate_core.nearby;

import android.content.Context;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import java.io.IOException;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.Collections;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;

/** Phones in the same Wi-Fi network or hotspot: found with mDNS, joined over TCP inside a SecureChannel. No internet, no Google. */
final class WifiLink implements Link {
    private static final String SERVICE = "_fatetable._tcp.";
    private static final byte NAME = 0, ACCEPT = 1, TEXT = 2, PING = 3;
    private static final int MAX_PEERS = 12, PING_MS = 10_000, SILENCE_MS = 35_000;

    private final class Peer {
        final String id;
        final Socket socket;
        final boolean incoming;
        volatile SecureChannel channel;
        volatile String name = "";
        /** One thread, so messages leave in the order they were given. */
        final ExecutorService out = Executors.newSingleThreadExecutor();
        boolean weAccepted, theyAccepted, announced, up;

        Peer(String id, Socket socket, boolean incoming) {
            this.id = id;
            this.socket = socket;
            this.incoming = incoming;
        }
    }

    private final Events events;
    private final NsdManager nsd;
    private final Map<String, Peer> peers = new ConcurrentHashMap<>();
    private final Map<String, InetSocketAddress> found = new ConcurrentHashMap<>();
    private final ArrayDeque<NsdServiceInfo> toResolve = new ArrayDeque<>();
    private boolean resolving;
    private volatile String name = "";
    private volatile String ownId = "";
    private volatile ServerSocket server;
    private NsdManager.RegistrationListener registration;
    private NsdManager.DiscoveryListener discovery;
    private volatile int run;

    WifiLink(Context context, Events events) {
        this.events = events;
        nsd = (NsdManager) context.getSystemService(Context.NSD_SERVICE);
    }

    @Override
    public synchronized void start(String ownName, boolean visible) {
        halt(false);
        name = ownName;
        ownId = "fate-" + UUID.randomUUID().toString().substring(0, 12);
        int current = ++run;
        String address = localAddress();
        if (address == null) {
            events.state(false, visible, "wifi_off", null);
            return;
        }
        String shown = null;
        if (visible) {   // hidden means hidden: no announcement and no open port
            try {
                ServerSocket socket = new ServerSocket(0);
                server = socket;
                shown = address + ":" + socket.getLocalPort();
                new Thread(() -> listen(socket, current), "fate-wifi-listen").start();
                announce(socket.getLocalPort());
            } catch (IOException e) {
                events.state(false, true, "failed", null);
                return;
            }
        }
        discover(current);
        events.state(true, visible, null, shown);
    }

    @Override
    public synchronized void stop() {
        halt(true);
        events.state(false, false, null, null);
    }

    /** Restarting (a new name, visible or hidden) keeps the phones that are already connected. */
    private void halt(boolean dropPeers) {
        run++;
        try { if (registration != null) nsd.unregisterService(registration); } catch (IllegalArgumentException ignored) { }
        try { if (discovery != null) nsd.stopServiceDiscovery(discovery); } catch (IllegalArgumentException ignored) { }
        registration = null;
        discovery = null;
        ServerSocket old = server;
        server = null;
        try { if (old != null) old.close(); } catch (IOException ignored) { }
        for (String id : found.keySet()) events.lost(id);
        found.clear();
        synchronized (toResolve) { toResolve.clear(); }
        if (dropPeers) for (Peer peer : peers.values()) close(peer);
    }

    private void announce(int port) {
        NsdServiceInfo info = new NsdServiceInfo();
        info.setServiceName(ownId);
        info.setServiceType(SERVICE);
        info.setPort(port);
        info.setAttribute("n", name);
        registration = new NsdManager.RegistrationListener() {
            @Override public void onRegistrationFailed(NsdServiceInfo service, int error) { events.state(true, false, "failed", null); }
            @Override public void onUnregistrationFailed(NsdServiceInfo service, int error) { }
            @Override public void onServiceRegistered(NsdServiceInfo service) { }
            @Override public void onServiceUnregistered(NsdServiceInfo service) { }
        };
        nsd.registerService(info, NsdManager.PROTOCOL_DNS_SD, registration);
    }

    private void discover(int current) {
        discovery = new NsdManager.DiscoveryListener() {
            @Override public void onStartDiscoveryFailed(String type, int error) { if (run == current) events.state(false, false, "failed", null); }
            @Override public void onStopDiscoveryFailed(String type, int error) { }
            @Override public void onDiscoveryStarted(String type) { }
            @Override public void onDiscoveryStopped(String type) { }
            @Override public void onServiceFound(NsdServiceInfo service) {
                if (run != current || ownId.equals(service.getServiceName())) return;
                synchronized (toResolve) { toResolve.add(service); }
                resolveNext(current);
            }
            @Override public void onServiceLost(NsdServiceInfo service) {
                if (found.remove(service.getServiceName()) != null) events.lost(service.getServiceName());
            }
        };
        nsd.discoverServices(SERVICE, NsdManager.PROTOCOL_DNS_SD, discovery);
    }

    /** Older Androids resolve only one service at a time. */
    private void resolveNext(int current) {
        NsdServiceInfo next;
        synchronized (toResolve) {
            if (resolving || (next = toResolve.poll()) == null) return;
            resolving = true;
        }
        nsd.resolveService(next, new NsdManager.ResolveListener() {
            @Override public void onResolveFailed(NsdServiceInfo service, int error) { done(); }
            @Override public void onServiceResolved(NsdServiceInfo service) {
                InetAddress host = service.getHost();
                if (run == current && host != null) {
                    byte[] shown = service.getAttributes().get("n");
                    found.put(service.getServiceName(), new InetSocketAddress(host, service.getPort()));
                    events.found(service.getServiceName(), clean(shown == null ? "" : new String(shown, StandardCharsets.UTF_8)));
                }
                done();
            }
            private void done() {
                synchronized (toResolve) { resolving = false; }
                resolveNext(current);
            }
        });
    }

    private void listen(ServerSocket socket, int current) {
        while (run == current) {
            try {
                Socket next = socket.accept();
                if (peers.size() >= MAX_PEERS) next.close();
                else talk(new Peer("in-" + UUID.randomUUID(), next, true));
            } catch (IOException e) {
                return;
            }
        }
    }

    /** id: a found phone, or an address typed by hand such as 192.168.1.20:40123. */
    @Override
    public void connect(String id) {
        InetSocketAddress target = found.get(id);
        if (target == null) {
            int colon = id.lastIndexOf(':');
            try {
                String host = id.substring(0, colon);
                if (!host.matches("\\d{1,3}(\\.\\d{1,3}){3}")) throw new IllegalArgumentException();
                target = new InetSocketAddress(host, Integer.parseInt(id.substring(colon + 1).trim()));
            } catch (RuntimeException e) {
                events.disconnected(id);
                return;
            }
        }
        if (peers.containsKey(id)) return;
        InetSocketAddress address = target;
        Peer peer = new Peer(id, new Socket(), false);
        new Thread(() -> {
            try {
                peer.socket.connect(address, 8000);
                talk(peer);
            } catch (IOException e) {
                events.disconnected(id);
            }
        }, "fate-wifi-connect").start();
    }

    private void talk(Peer peer) {
        peers.put(peer.id, peer);
        new Thread(() -> {
            try {
                peer.socket.setTcpNoDelay(true);
                peer.socket.setSoTimeout(SILENCE_MS);
                SecureChannel channel = new SecureChannel(peer.socket.getInputStream(), peer.socket.getOutputStream(), !peer.incoming);
                peer.channel = channel;
                channel.send(NAME, name.getBytes(StandardCharsets.UTF_8));
                Thread ping = new Thread(() -> ping(peer), "fate-wifi-ping");
                ping.setDaemon(true);
                ping.start();
                while (true) handle(peer, channel.receive());
            } catch (IOException e) {
                close(peer);
            }
        }, "fate-wifi-peer").start();
    }

    private void ping(Peer peer) {
        try {
            while (peers.get(peer.id) == peer) {
                Thread.sleep(PING_MS);
                peer.channel.send(PING, new byte[0]);
            }
        } catch (IOException | InterruptedException e) {
            close(peer);
        }
    }

    private void handle(Peer peer, byte[] message) throws IOException {
        String text = new String(message, 1, message.length - 1, StandardCharsets.UTF_8);
        boolean came = false;
        synchronized (peer) {
            switch (message[0]) {
                case NAME:
                    if (peer.announced) return;
                    peer.announced = true;
                    peer.name = clean(text);
                    break;
                case ACCEPT:
                    peer.theyAccepted = true;
                    came = up(peer);
                    break;
                case TEXT:
                    if (!peer.up) throw new IOException("Message before both people agreed");
                    break;
                default:
                    return;
            }
        }
        if (message[0] == NAME) events.request(peer.id, peer.name, peer.channel.code, peer.incoming);
        else if (came) events.connected(peer.id, peer.name);
        else if (message[0] == TEXT) events.message(peer.id, text);
    }

    private boolean up(Peer peer) {
        if (peer.up || !peer.weAccepted || !peer.theyAccepted) return false;
        return peer.up = true;
    }

    @Override
    public void accept(String id) {
        Peer peer = peers.get(id);
        if (peer == null) return;
        background(peer, () -> {
            boolean came;
            peer.channel.send(ACCEPT, new byte[0]);
            synchronized (peer) {
                peer.weAccepted = true;
                came = up(peer);
            }
            if (came) events.connected(peer.id, peer.name);
        });
    }

    @Override public void reject(String id) { disconnect(id); }

    @Override
    public void disconnect(String id) {
        Peer peer = peers.get(id);
        if (peer != null) close(peer);
    }

    @Override
    public void send(String id, String text) {
        Peer peer = peers.get(id);
        if (peer != null && peer.up) background(peer, () -> peer.channel.send(TEXT, text.getBytes(StandardCharsets.UTF_8)));
    }

    private interface Work { void run() throws IOException; }

    private void background(Peer peer, Work work) {
        try {
            peer.out.execute(() -> {
                try {
                    work.run();
                } catch (IOException e) {
                    close(peer);
                }
            });
        } catch (RejectedExecutionException ignored) { }   // closed in the meantime
    }

    private void close(Peer peer) {
        if (!peers.remove(peer.id, peer)) return;
        peer.out.shutdown();
        new Thread(() -> {
            try { peer.socket.close(); } catch (IOException ignored) { }
        }).start();
        events.disconnected(peer.id);
    }

    static String clean(String name) {
        String text = name.replaceAll("[\\p{Cntrl}\\p{Cf}]", "").trim();
        return text.length() > 40 ? text.substring(0, 40) : text;
    }

    private static String localAddress() {
        String other = null;
        try {
            for (NetworkInterface net : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!net.isUp() || net.isLoopback() || net.isPointToPoint()) continue;
                for (InetAddress address : Collections.list(net.getInetAddresses())) {
                    if (!(address instanceof Inet4Address) || !address.isSiteLocalAddress()) continue;
                    if (net.getName().matches("(wlan|ap|swlan|softap).*")) return address.getHostAddress();
                    if (!net.getName().matches("(rmnet|ccmni|pdp).*")) other = address.getHostAddress();   // never the mobile network
                }
            }
        } catch (IOException ignored) { }
        return other;
    }
}
