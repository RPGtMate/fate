package com.sonder.fate_core.ai;

import android.app.ActivityManager;
import android.app.DownloadManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;
import com.google.ai.edge.litertlm.Backend;
import com.google.ai.edge.litertlm.Contents;
import com.google.ai.edge.litertlm.Content;
import com.google.ai.edge.litertlm.Conversation;
import com.google.ai.edge.litertlm.ConversationConfig;
import com.google.ai.edge.litertlm.Engine;
import com.google.ai.edge.litertlm.EngineConfig;
import com.google.ai.edge.litertlm.Message;
import com.google.ai.edge.litertlm.ResponseFormat;
import com.google.ai.edge.litertlm.SamplerConfig;
import com.google.ai.edge.litertlm.ThinkingConfig;
import com.google.ai.edge.litertlm.ToolProvider;
import java.io.File;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * A language model on this phone (LiteRT-LM), for the mod "AI on this phone". Which models there are is the mod's business: it names a file,
 * where to get it, its size and its SHA-256. Nothing is downloaded, loaded or kept in memory until the mod asks for it.
 */
@CapacitorPlugin(name = "LocalAi")
public class LocalAiPlugin extends Plugin {

    private static final int MIN_SDK = 24, MAX_TOKENS = 4096, IDLE_MINUTES = 3, GPU_SECONDS = 90;
    /** All work with the engine, one thing at a time. */
    private final ScheduledExecutorService work = Executors.newSingleThreadScheduledExecutor();
    /** The clock for an answer that takes too long. */
    private final ScheduledExecutorService clocks = Executors.newSingleThreadScheduledExecutor();
    private Engine engine;
    private String loaded = "", backend = "";
    private volatile Conversation talk;
    private volatile boolean cancelled;
    private ScheduledFuture<?> rest;

    private SharedPreferences prefs() {
        return getContext().getSharedPreferences("local-ai", Context.MODE_PRIVATE);
    }

    /** Only plain names: the mod must not reach other files. */
    private File fileOf(PluginCall call) {
        String name = call.getString("file", "");
        File dir = getContext().getExternalFilesDir("ai");
        return dir != null && name.matches("[A-Za-z0-9._-]+\\.litertlm") ? new File(dir, name) : null;
    }

    @PluginMethod
    public void device(PluginCall call) {
        ActivityManager.MemoryInfo memory = new ActivityManager.MemoryInfo();
        ((ActivityManager) getContext().getSystemService(Context.ACTIVITY_SERVICE)).getMemoryInfo(memory);
        File dir = getContext().getExternalFilesDir("ai");
        boolean known = false;
        for (String abi : Build.SUPPORTED_64_BIT_ABIS) known |= abi.equals("arm64-v8a") || abi.equals("x86_64");
        JSObject result = new JSObject();
        result.put("supported", known && Build.VERSION.SDK_INT >= MIN_SDK && dir != null);
        result.put("memory", memory.totalMem);
        result.put("space", dir == null ? 0 : dir.getUsableSpace());
        call.resolve(result);
    }

    /** `state`: none, loading, checking, ready or failed. While loading, `wait` can be wifi, network or retry; after a failure `reason` is SPACE, GONE or WRONG. */
    @PluginMethod
    public void status(PluginCall call) {
        File file = fileOf(call);
        if (file == null) {
            call.reject("bad file name");
            return;
        }
        String name = file.getName(), state = "none", wait = "", reason = "";
        leaveOld(file);
        if (prefs().getBoolean("ok:" + name, false) && file.exists()) state = "ready";
        else if (ModelDownload.isWanted(getContext(), name)) {
            // It may have been stopped together with the app.
            ModelDownload.start(getContext());
            String now = ModelDownload.stateOf(name);
            state = now.equals("checking") ? "checking" : "loading";
            if (state.equals("loading") && !now.equals("loading")) wait = now;
        } else if (prefs().contains("bad:" + name)) {
            state = "failed";
            reason = prefs().getString("bad:" + name, "");
        }
        JSObject result = new JSObject();
        result.put("state", state);
        result.put("done", ModelDownload.partOf(file).length());
        result.put("wait", wait);
        result.put("reason", reason);
        call.resolve(result);
    }

    /** What an earlier download has brought is kept: it goes on from there. */
    @PluginMethod
    public void download(PluginCall call) {
        File file = fileOf(call);
        String url = call.getString("url", ""), hash = call.getString("sha256", "");
        if (file == null || !url.startsWith("https://") || !hash.matches("[0-9a-f]{64}")) {
            call.reject("bad download");
            return;
        }
        leaveOld(file);
        if (!hash.equals(prefs().getString("hash:" + file.getName(), hash))) ModelDownload.partOf(file).delete();
        file.delete();
        prefs().edit().remove("ok:" + file.getName()).commit();
        ModelDownload.want(getContext(), file, url, hash, call.getString("title", file.getName()), Boolean.TRUE.equals(call.getBoolean("metered", false)));
        call.resolve();
    }

    @PluginMethod
    public void remove(PluginCall call) {
        File file = fileOf(call);
        if (file == null) {
            call.reject("bad file name");
            return;
        }
        ModelDownload.unwant(getContext(), file.getName());
        work.execute(() -> {
            if (loaded.equals(file.getName())) unload();
            leaveOld(file);
            file.delete();
            ModelDownload.partOf(file).delete();
            prefs().edit().remove("ok:" + file.getName()).commit();
            call.resolve();
        });
    }

    /** Up to version table.15 the download manager of Android did this. It could stand still or begin again, so its unfinished downloads are dropped. */
    private synchronized void leaveOld(File file) {
        String key = "id:" + file.getName();
        long id = prefs().getLong(key, -1);
        if (id < 0) return;
        prefs().edit().remove(key).commit();
        if (prefs().getBoolean("ok:" + file.getName(), false)) return;
        ((DownloadManager) getContext().getSystemService(Context.DOWNLOAD_SERVICE)).remove(id);
        file.delete();
    }

    /** `system`, `prompt`, `schema` (JSON Schema as text; the answer always fits it), `maxTokens`, `temperature`. */
    @PluginMethod
    public void ask(PluginCall call) {
        File file = fileOf(call);
        if (file == null || !file.exists() || !prefs().getBoolean("ok:" + file.getName(), false)) {
            call.reject("the model is not on this phone");
            return;
        }
        cancelled = false;
        work.execute(() -> {
            if (rest != null) rest.cancel(false);
            try {
                if (cancelled) throw new IllegalStateException("cancelled");
                long start = System.nanoTime();
                load(file);
                long ready = System.nanoTime();
                String schema = call.getString("schema");
                Contents system = Contents.Companion.of(call.getString("system", " "));
                SamplerConfig sampler = new SamplerConfig(40, 0.95, call.getDouble("temperature", 0.8), (int) (start & 0xffff));
                List<Message> before = Collections.emptyList();
                List<ToolProvider> tools = Collections.emptyList();
                ThinkingConfig thinking = new ThinkingConfig(false, 0);
                int most = call.getInt("maxTokens", 600);
                ConversationConfig config = new ConversationConfig(
                    system, before, tools, sampler, false, null, Collections.singletonMap("enable_thinking", false), null, false, most, thinking, schema != null
                );
                String text;
                try {
                    text = backend.equals("GPU") && prefs().getBoolean(trying(file), false)
                        ? firstOnGpu(call, config, most, thinking, schema)
                        : talk(call, config, most, thinking, schema);
                    if (backend.equals("GPU")) prefs().edit().remove(trying(file)).commit();
                } catch (Exception | LinkageError e) {
                    // Some drivers load the model and fail, or crawl, only at the first answer.
                    if (cancelled || !backend.equals("GPU")) throw e;
                    unload();
                    start(file, new Backend.CPU(), "CPU");
                    ready = System.nanoTime();
                    text = talk(call, config, most, thinking, schema);
                }
                if (cancelled) throw new IllegalStateException("cancelled");
                JSObject result = new JSObject();
                result.put("text", text);
                result.put("backend", backend);
                result.put("loadMs", (ready - start) / 1_000_000);
                result.put("ms", (System.nanoTime() - ready) / 1_000_000);
                call.resolve(result);
            } catch (Throwable e) {
                // Stopped by the user before the graphics processor could show that it works: try it again next time.
                if (cancelled) prefs().edit().remove(trying(file)).commit();
                call.reject(cancelled ? "cancelled" : String.valueOf(e.getMessage()));
            } finally {
                rest = work.schedule(this::unload, IDLE_MINUTES, TimeUnit.MINUTES);
            }
        });
    }

    /** The first answer shows whether the graphics processor is of any use: a driver without the right functions can take many minutes. */
    private String firstOnGpu(PluginCall call, ConversationConfig config, int most, ThinkingConfig thinking, String schema) {
        AtomicBoolean slow = new AtomicBoolean();
        ScheduledFuture<?> clock = clocks.schedule(() -> {
            slow.set(true);
            stop();
        }, GPU_SECONDS, TimeUnit.SECONDS);
        try {
            String text = talk(call, config, most, thinking, schema);
            if (slow.get()) throw new IllegalStateException("the graphics processor is too slow");
            return text;
        } finally {
            clock.cancel(false);
        }
    }

    private String talk(PluginCall call, ConversationConfig config, int most, ThinkingConfig thinking, String schema) {
        try (Conversation conversation = engine.createConversation(config)) {
            talk = conversation;
            if (cancelled) throw new IllegalStateException("cancelled");
            return textOf(conversation.sendMessage(
                call.getString("prompt", ""), Collections.emptyMap(), null, null, null, most, thinking,
                schema == null ? null : ResponseFormat.json(schema)
            ));
        } finally {
            talk = null;
        }
    }

    @PluginMethod
    public void cancel(PluginCall call) {
        cancelled = true;
        stop();
        call.resolve();
    }

    private void stop() {
        Conversation now = talk;
        try {
            if (now != null) now.cancelProcess();
        } catch (RuntimeException ignored) {
            // It has just finished.
        }
    }

    private static String textOf(Message message) {
        StringBuilder text = new StringBuilder();
        for (Content one : message.getContents().getContents()) if (one instanceof Content.Text) text.append(((Content.Text) one).getText());
        return text.toString();
    }

    /** The graphics processor is much faster, but on some phones its driver fails, or takes the whole app down. Then the ordinary processor is used from the next time on. */
    private void load(File file) {
        if (loaded.equals(file.getName())) return;
        unload();
        ActivityManager.MemoryInfo memory = new ActivityManager.MemoryInfo();
        ((ActivityManager) getContext().getSystemService(Context.ACTIVITY_SERVICE)).getMemoryInfo(memory);
        if (memory.lowMemory) throw new IllegalStateException("not enough free memory");
        if (!prefs().getBoolean(trying(file), false)) {
            // Taken away after the first good answer; if the app dies before that, the mark stays.
            prefs().edit().putBoolean(trying(file), true).commit();
            try {
                start(file, new Backend.GPU(), "GPU");
                return;
            } catch (Exception | LinkageError e) {
                unload();
            }
        }
        start(file, new Backend.CPU(), "CPU");
    }

    private static String trying(File file) {
        return "gpu:" + file.getName();
    }

    private void start(File file, Backend on, String name) {
        engine = new Engine(new EngineConfig(file.getPath(), on, null, null, MAX_TOKENS, null, getContext().getCacheDir().getPath()));
        engine.initialize();
        loaded = file.getName();
        backend = name;
    }

    private void unload() {
        Engine old = engine;
        engine = null;
        loaded = "";
        if (old != null) old.close();
    }

    @Override
    protected void handleOnDestroy() {
        cancelled = true;
        work.execute(this::unload);
        work.shutdown();
        clocks.shutdown();
    }
}
