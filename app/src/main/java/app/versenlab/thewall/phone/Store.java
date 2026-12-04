package app.versenlab.thewall.phone;

import android.content.Context;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.Log;

import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;

/**
 * The one State in this process, its file, and its clock. Written atomically, with
 * the previous file kept as a fallback. Everything that touches State holds this
 * object's lock.
 */
final class Store {
    private static final String TAG = "WallStore";
    private static Store instance;

    static synchronized Store get(Context ctx) {
        if (instance == null) instance = new Store(ctx.getApplicationContext());
        return instance;
    }

    final State state;
    private final Context ctx;
    private final File file;
    private final File backup;
    private final TrustedClock clock;
    private final List<Runnable> listeners = new ArrayList<>();
    private long lastClockSave = 0;

    private Store(Context ctx) {
        this.ctx = ctx;
        file = new File(ctx.getFilesDir(), "state.json");
        backup = new File(ctx.getFilesDir(), "state.json.bak");
        state = load();
        clock = new TrustedClock(state.clockTrusted, state.clockElapsedAt, state.clockBoot);
        if (state.clockTrusted == 0) clock.trusted = System.currentTimeMillis(); // where it starts doesn't matter, only that it never jumps
    }

    private State load() {
        for (File f : new File[] {file, backup}) {
            try {
                if (!f.exists()) continue;
                String raw = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
                return State.fromJson(new JSONObject(raw));
            } catch (Exception e) {
                Log.e(TAG, "couldn't read " + f.getName(), e);
            }
        }
        return new State();
    }

    /** Trusted time. Saves itself now and then, so a crash loses at most half a minute of the notice. */
    synchronized long now() {
        long elapsed = SystemClock.elapsedRealtime();
        long t = clock.now(elapsed, Settings.Global.getInt(ctx.getContentResolver(), Settings.Global.BOOT_COUNT, 0));
        if (elapsed - lastClockSave > 30000) {
            lastClockSave = elapsed;
            writeFile();
        }
        return t;
    }

    /** Debug builds only, from SyncProvider: stands in for waiting. */
    synchronized void advanceForTest(long ms) {
        if (BuildConfig.DEBUG) clock.trusted += ms;
    }

    /** Call after changing state, while holding the lock. Tells the service to look again. */
    synchronized void changed() {
        writeFile();
        for (Runnable r : listeners) r.run();
    }

    synchronized void listen(Runnable r) {
        listeners.add(r);
    }

    synchronized void unlisten(Runnable r) {
        listeners.remove(r);
    }

    private void writeFile() {
        try {
            state.clockTrusted = clock.trusted;
            state.clockElapsedAt = clock.elapsedAt;
            state.clockBoot = clock.bootCount;
            byte[] bytes = state.toJson().toString().getBytes(StandardCharsets.UTF_8);
            File tmp = new File(file.getParentFile(), "state.json.tmp");
            try (FileOutputStream out = new FileOutputStream(tmp)) {
                out.write(bytes);
                out.getFD().sync();
            }
            if (file.exists()) Files.copy(file.toPath(), backup.toPath(), StandardCopyOption.REPLACE_EXISTING);
            Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (Exception e) {
            Log.e(TAG, "couldn't save", e);
        }
    }
}
