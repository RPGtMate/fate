package com.sonder.fate_core.nearby;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothManager;
import android.content.Context;
import androidx.annotation.NonNull;
import com.google.android.gms.common.ConnectionResult;
import com.google.android.gms.common.GoogleApiAvailability;
import com.google.android.gms.nearby.Nearby;
import com.google.android.gms.nearby.connection.AdvertisingOptions;
import com.google.android.gms.nearby.connection.ConnectionInfo;
import com.google.android.gms.nearby.connection.ConnectionLifecycleCallback;
import com.google.android.gms.nearby.connection.ConnectionOptions;
import com.google.android.gms.nearby.connection.ConnectionResolution;
import com.google.android.gms.nearby.connection.ConnectionsClient;
import com.google.android.gms.nearby.connection.DiscoveredEndpointInfo;
import com.google.android.gms.nearby.connection.DiscoveryOptions;
import com.google.android.gms.nearby.connection.EndpointDiscoveryCallback;
import com.google.android.gms.nearby.connection.Payload;
import com.google.android.gms.nearby.connection.PayloadCallback;
import com.google.android.gms.nearby.connection.PayloadTransferUpdate;
import com.google.android.gms.nearby.connection.Strategy;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** Phones close by over Bluetooth, through Google's Nearby Connections. It encrypts the connection and makes the code. */
final class BluetoothLink implements Link {
    private static final String SERVICE = "org.fatetable.game";

    private final Context context;
    private final Events events;
    private final ConnectionsClient client;
    private final Map<String, String> names = new ConcurrentHashMap<>();
    private final Set<String> found = ConcurrentHashMap.newKeySet(), up = ConcurrentHashMap.newKeySet();
    private volatile String name = "";
    private volatile int run;

    BluetoothLink(Context context, Events events) {
        this.context = context;
        this.events = events;
        client = Nearby.getConnectionsClient(context);
    }

    @Override
    public synchronized void start(String ownName, boolean visible) {
        halt();
        name = ownName;
        int current = ++run;
        if (GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(context) != ConnectionResult.SUCCESS) {
            events.state(false, visible, "no_google", null);
            return;
        }
        BluetoothManager manager = (BluetoothManager) context.getSystemService(Context.BLUETOOTH_SERVICE);
        BluetoothAdapter adapter = manager == null ? null : manager.getAdapter();
        if (adapter == null || !adapter.isEnabled()) {
            events.state(false, visible, "bluetooth_off", null);
            return;
        }
        // Low power keeps the link on Bluetooth and leaves the phone's Wi-Fi alone.
        client.startDiscovery(SERVICE, discovery, new DiscoveryOptions.Builder().setStrategy(Strategy.P2P_CLUSTER).setLowPower(true).build())
            .addOnSuccessListener(ok -> {
                if (run != current) return;
                if (!visible) {
                    events.state(true, false, null, null);
                    return;
                }
                client.startAdvertising(name.getBytes(StandardCharsets.UTF_8), SERVICE, lifecycle,
                        new AdvertisingOptions.Builder().setStrategy(Strategy.P2P_CLUSTER).setLowPower(true).build())
                    .addOnSuccessListener(done -> { if (run == current) events.state(true, true, null, null); })
                    .addOnFailureListener(e -> { if (run == current) events.state(true, false, "failed", null); });
            })
            .addOnFailureListener(e -> { if (run == current) events.state(false, visible, "failed", null); });
    }

    private void halt() {
        run++;
        client.stopAdvertising();
        client.stopDiscovery();
        for (String id : found) events.lost(id);
        found.clear();
    }

    @Override
    public synchronized void stop() {
        halt();
        client.stopAllEndpoints();
        for (String id : up) events.disconnected(id);
        up.clear();
        events.state(false, false, null, null);
    }

    private final EndpointDiscoveryCallback discovery = new EndpointDiscoveryCallback() {
        @Override public void onEndpointFound(@NonNull String id, @NonNull DiscoveredEndpointInfo info) {
            String shown = WifiLink.clean(new String(info.getEndpointInfo(), StandardCharsets.UTF_8));
            names.put(id, shown);
            found.add(id);
            events.found(id, shown);
        }
        @Override public void onEndpointLost(@NonNull String id) {
            if (found.remove(id)) events.lost(id);
        }
    };

    private final ConnectionLifecycleCallback lifecycle = new ConnectionLifecycleCallback() {
        @Override public void onConnectionInitiated(@NonNull String id, @NonNull ConnectionInfo info) {
            String shown = WifiLink.clean(new String(info.getEndpointInfo(), StandardCharsets.UTF_8));
            names.put(id, shown);
            events.request(id, shown, info.getAuthenticationDigits(), info.isIncomingConnection());
        }
        @Override public void onConnectionResult(@NonNull String id, @NonNull ConnectionResolution result) {
            if (result.getStatus().isSuccess()) {
                up.add(id);
                events.connected(id, String.valueOf(names.get(id)));
            } else events.disconnected(id);
        }
        @Override public void onDisconnected(@NonNull String id) {
            up.remove(id);
            events.disconnected(id);
        }
    };

    private final PayloadCallback payloads = new PayloadCallback() {
        @Override public void onPayloadReceived(@NonNull String id, @NonNull Payload payload) {
            byte[] data = payload.asBytes();
            if (data != null && up.contains(id)) events.message(id, new String(data, StandardCharsets.UTF_8));
        }
        @Override public void onPayloadTransferUpdate(@NonNull String id, @NonNull PayloadTransferUpdate update) { }
    };

    @Override
    public void connect(String id) {
        client.requestConnection(name.getBytes(StandardCharsets.UTF_8), id, lifecycle, new ConnectionOptions.Builder().setLowPower(true).build())
            .addOnFailureListener(e -> events.disconnected(id));
    }
    @Override public void accept(String id) { client.acceptConnection(id, payloads).addOnFailureListener(e -> events.disconnected(id)); }
    @Override public void reject(String id) { client.rejectConnection(id).addOnFailureListener(e -> { }); events.disconnected(id); }
    @Override public void disconnect(String id) {
        client.disconnectFromEndpoint(id);
        up.remove(id);
        events.disconnected(id);
    }
    @Override public void send(String id, String text) { client.sendPayload(id, Payload.fromBytes(text.getBytes(StandardCharsets.UTF_8))); }
}
