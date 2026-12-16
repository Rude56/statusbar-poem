package io.github.rude56.poemstatus;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.os.IBinder;
import android.os.ParcelFileDescriptor;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import kotlinx.coroutines.flow.StateFlow;

public final class ConfigProvider extends ContentProvider {
    private static final PlaybackStatusStore PLAYBACK = new PlaybackStatusStore();

    public static final String NO_WINDOW = PlaybackStatusReporter.NO_WINDOW;

    static IBinder logSource() { return PLAYBACK.logSource(); }

    public static String diagnosticPlaybackState() { return PLAYBACK.diagnosticState(); }

    public static StateFlow<PoemEngine.State> playbackState() {
        return PLAYBACK.state();
    }

    public static StateFlow<IconInventoryReport> scannedIcons() { return PLAYBACK.icons(); }

    @Override
    public boolean onCreate() {
        return true;
    }
    @Override
    public Bundle call(String method, String arg, Bundle extras) {
        if (PlaybackStatusReporter.METHOD.equals(method)) {
            acceptPlaybackStatus(extras);
            return null;
        }
        if (IconOcclusion.METHOD.equals(method)) {
            acceptIcons(extras);
            return null;
        }
        return FeatureAudit.PROVIDER_LOG_METHOD.equals(method) ? acceptLog(extras) : null;
    }

    private void acceptIcons(Bundle extras) {
        try {
            if (!reportAllowed(extras)) return;
            IBinder session = extras.getBinder(PlaybackStatusReporter.SESSION_KEY);
            var raw = extras.getStringArrayList(IconOcclusion.ICONS);
            if (session != null && (raw == null || raw.size() <= IconOcclusion.MAX_ICONS)) {
                var cleaned = raw == null ? null : IconOcclusion.cleanInventory(raw);
                Context ctx = getContext();
                if (cleaned != null && ctx != null) {
                    // Partial reports only add known types; saved historical choices are retained.
                    ConfigStore.mergeIconCatalog(ctx, cleaned);
                }
                IconInventoryReport report = cleaned == null ? null : new IconInventoryReport(
                        cleaned,
                        !extras.containsKey(IconOcclusion.COMPLETE)
                                || extras.getBoolean(IconOcclusion.COMPLETE, true),
                        Math.min(StatusIconScanner.MAX_REPORTED_VISITED,
                                Math.max(0, extras.getInt(IconOcclusion.VISITED_VIEWS, 0))),
                        extras.getString(IconOcclusion.TRUNCATION_REASON, ""));
                PLAYBACK.updateIcons(session, report);
            }
        } catch (RuntimeException ignored) {
            // Ignore malformed reports.
        }
    }

    private boolean reportAllowed(Bundle extras) {
        return FeatureAudit.SCOPE_PACKAGE.equals(getCallingPackage()) && extras != null
                && FeatureAudit.PROVIDER_TOKEN.equals(extras.getString("token"));
    }

    private void acceptPlaybackStatus(Bundle extras) {
        try {
            if (!reportAllowed(extras)) return;
            IBinder session = extras.getBinder(PlaybackStatusReporter.SESSION_KEY);
            String phase = extras.getString(PlaybackStatusReporter.PHASE_KEY);
            if (session != null && phase != null) {
                if (PlaybackStatusReporter.NO_WINDOW.equals(phase)) PLAYBACK.windowUnavailable(session);
                else PLAYBACK.update(session, PoemEngine.State.valueOf(phase));
            }
        } catch (RuntimeException ignored) {
            // Ignore malformed reports without changing the previous state.
        }
    }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        Context ctx = getContext();
        if (!"r".equals(mode) || !"/config".equals(uri.getPath()) || ctx == null
                || !FeatureAudit.PROVIDER_TOKEN.equals(uri.getQueryParameter("token"))
                || !isTrustedCaller()) {
            throw new FileNotFoundException("Configuration unavailable");
        }
        File snapshot = null;
        try {
            snapshot = File.createTempFile("poem-config-", ".json", ctx.getCacheDir());
            try (var writer = Files.newBufferedWriter(snapshot.toPath(), StandardCharsets.UTF_8)) {
                writer.write(ConfigStore.readJson(ctx));
            }
            return ParcelFileDescriptor.open(snapshot, ParcelFileDescriptor.MODE_READ_ONLY);
        } catch (IOException | RuntimeException e) {
            FileNotFoundException error = new FileNotFoundException("Configuration unavailable");
            error.initCause(e);
            throw error;
        } finally {
            // The descriptor remains readable after unlink and Android owns the Binder return handle.
            if (snapshot != null) snapshot.delete();
        }
    }

    private Bundle acceptLog(Bundle extras) {
        Context ctx = getContext();
        if (ctx == null || !isTrustedCaller() || extras == null
                || !FeatureAudit.PROVIDER_TOKEN.equals(extras.getString("token"))) {
            return null;
        }
        try {
            if (DebugLogStore.accept(ctx, extras.getString("session"), extras.getString("text"),
                    extras.getBoolean("complete"))) {
                Bundle reply = new Bundle();
                reply.putBoolean("accepted", true);
                return reply;
            }
        } catch (IOException | RuntimeException ignored) {
            // The sender may retry a periodic snapshot after a failed write.
        }
        return null;
    }

    /**
     * 调用方是否可信。
     *
     * <p>SystemUI 的 uid 不是 1000（实测 u0a105xx），只认 SYSTEM_UID 会把它挡在门外。
     */
    private boolean isTrustedCaller() {
        try {
            String pkg = getCallingPackage();
            if (FeatureAudit.SCOPE_PACKAGE.equals(pkg)
                    || FeatureAudit.SELF_PACKAGE.equals(pkg)) {
                return true;
            }
        } catch (Throwable ignored) {

        }
        try {
            int uid = android.os.Binder.getCallingUid();
            if (uid == android.os.Process.SYSTEM_UID || uid == 0
                    || uid == android.os.Process.myUid()) {
                return true;
            }
            android.content.Context ctx = getContext();
            if (ctx == null) {
                return false;
            }
            String[] pkgs = ctx.getPackageManager().getPackagesForUid(uid);
            if (pkgs != null) {
                for (String p : pkgs) {
                    if (FeatureAudit.SCOPE_PACKAGE.equals(p)
                            || FeatureAudit.SELF_PACKAGE.equals(p)) {
                        return true;
                    }
                }
            }
            return false;
        } catch (Throwable ignored) {
            return false;
        }
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection,
                        String[] selectionArgs, String sortOrder) {
        return null;
    }
    @Override
    public String getType(Uri uri) {
        return null;
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        return null;
    }

    @Override
    public int delete(Uri uri, String selection, String[] selectionArgs) {
        return 0;
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) {
        return 0;
    }
}
