package com.sonder.fate_core.nearby;

import android.Manifest;
import android.os.Build;
import android.view.WindowManager;
import com.getcapacitor.JSObject;
import com.getcapacitor.PermissionState;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;
import com.getcapacitor.annotation.Permission;
import com.getcapacitor.annotation.PermissionCallback;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** The app's side of the "nearby" part of FateSDK (src/nearby). Everything that happens is sent as one "event" with a "type". */
@CapacitorPlugin(
    name = "Nearby",
    permissions = {
        @Permission(alias = "old", strings = { Manifest.permission.ACCESS_FINE_LOCATION }),
        @Permission(alias = "s", strings = { Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_ADVERTISE, Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.ACCESS_FINE_LOCATION }),
        @Permission(alias = "t", strings = { Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_ADVERTISE, Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.NEARBY_WIFI_DEVICES })
    }
)
public class NearbyPlugin extends Plugin {
    private final Map<String, Link> links = new HashMap<>();
    private final Set<Link> working = ConcurrentHashMap.newKeySet();

    private synchronized Link link(String medium) {
        Link link = links.get(medium);
        if (link == null) {
            Link.Events events = events(medium);
            link = medium.equals("wifi") ? new WifiLink(getContext(), events) : new BluetoothLink(getContext(), events);
            links.put(medium, link);
        }
        return link;
    }

    private Link of(PluginCall call) {
        String medium = call.getString("medium", "");
        if (!medium.equals("wifi") && !medium.equals("bluetooth")) {
            call.reject("medium must be wifi or bluetooth");
            return null;
        }
        return link(medium);
    }

    /** While phones are connected the screen stays on: a sleeping phone drops out of the game. */
    private void awake(Link link, boolean on) {
        if (on) working.add(link);
        else working.remove(link);
        boolean keep = !working.isEmpty();
        getActivity().runOnUiThread(() -> {
            if (keep) getActivity().getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            else getActivity().getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        });
    }

    private static String permission() {
        return Build.VERSION.SDK_INT >= 33 ? "t" : Build.VERSION.SDK_INT >= 31 ? "s" : "old";
    }

    @PluginMethod
    public void start(PluginCall call) {
        Link link = of(call);
        if (link == null) return;
        if (link instanceof BluetoothLink && getPermissionState(permission()) != PermissionState.GRANTED) requestPermissionForAlias(permission(), call, "allowed");
        else begin(call, link);
    }

    @PermissionCallback
    private void allowed(PluginCall call) {
        if (getPermissionState(permission()) == PermissionState.GRANTED) begin(call, link("bluetooth"));
        else {
            events("bluetooth").state(false, false, "permission", null);
            call.resolve();
        }
    }

    private void begin(PluginCall call, Link link) {
        awake(link, true);
        link.start(WifiLink.clean(call.getString("name", "")), Boolean.TRUE.equals(call.getBoolean("visible", false)));
        call.resolve();
    }

    @PluginMethod public void stop(PluginCall call) { Link link = of(call); if (link != null) { awake(link, false); link.stop(); call.resolve(); } }
    @PluginMethod public void connect(PluginCall call) { Link link = of(call); if (link != null) { link.connect(call.getString("id", "")); call.resolve(); } }
    @PluginMethod public void accept(PluginCall call) { Link link = of(call); if (link != null) { link.accept(call.getString("id", "")); call.resolve(); } }
    @PluginMethod public void reject(PluginCall call) { Link link = of(call); if (link != null) { link.reject(call.getString("id", "")); call.resolve(); } }
    @PluginMethod public void disconnect(PluginCall call) { Link link = of(call); if (link != null) { link.disconnect(call.getString("id", "")); call.resolve(); } }

    @PluginMethod
    public void send(PluginCall call) {
        Link link = of(call);
        if (link == null) return;
        String text = call.getString("text", "");
        if (text.getBytes(StandardCharsets.UTF_8).length > Link.MAX_TEXT) {
            call.reject("message too long");
            return;
        }
        link.send(call.getString("id", ""), text);
        call.resolve();
    }

    @Override
    protected void handleOnDestroy() {
        for (Link link : links.values()) link.stop();
        links.clear();
    }

    private Link.Events events(String medium) {
        return new Link.Events() {
            private void emit(String type, String... pairs) {
                JSObject data = new JSObject().put("type", type).put("medium", medium);
                for (int i = 0; i < pairs.length; i += 2) if (pairs[i + 1] != null) data.put(pairs[i], pairs[i + 1]);
                notifyListeners("event", data);
            }
            @Override public void state(boolean on, boolean visible, String error, String address) {
                notifyListeners("event", new JSObject().put("type", "state").put("medium", medium).put("on", on).put("visible", visible).put("error", error).put("address", address));
            }
            @Override public void found(String id, String name) { emit("found", "id", id, "name", name); }
            @Override public void lost(String id) { emit("lost", "id", id); }
            @Override public void request(String id, String name, String code, boolean incoming) {
                emit(incoming ? "request" : "calling", "id", id, "name", name, "code", code);
            }
            @Override public void connected(String id, String name) { emit("connected", "id", id, "name", name); }
            @Override public void disconnected(String id) { emit("disconnected", "id", id); }
            @Override public void message(String id, String text) { emit("message", "id", id, "text", text); }
        };
    }
}
