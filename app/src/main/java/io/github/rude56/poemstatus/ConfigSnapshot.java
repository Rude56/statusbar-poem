package io.github.rude56.poemstatus;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.List;

record ConfigSnapshot(PoemConfig config, List<PoemItem> enabledPoems, byte[] digest) {
    // A successful read may confirm the existing snapshot without parsing it again.
    record ReadResult(ConfigSnapshot snapshot) {
        static final ReadResult UNCHANGED = new ReadResult(null);
    }

    // The snapshot wraps the library in another JSON string; IDs and escaping add overhead.
    static final int MAX_SNAPSHOT_BYTES = 32 * 1024 * 1024;

    static ReadResult read(InputStream input, byte[] lastDigest) throws Exception {
        byte[] bytes = input.readNBytes(MAX_SNAPSHOT_BYTES + 1);
        if (bytes.length > MAX_SNAPSHOT_BYTES) {
            throw new IOException("Configuration snapshot exceeds byte limit");
        }
        byte[] digest = MessageDigest.getInstance("SHA-256").digest(bytes);
        if (Arrays.equals(digest, lastDigest)) return ReadResult.UNCHANGED;
        var packet = new org.json.JSONTokener(StandardCharsets.UTF_8.newDecoder()
                .decode(ByteBuffer.wrap(bytes)).toString());
        if (!(packet.nextValue() instanceof JSONObject o) || packet.nextClean() != 0) {
            throw new JSONException("Expected a complete configuration object");
        }
        o.getBoolean(ConfigKeys.ENABLED);
        o.getInt(ConfigKeys.SPEED_PX);
        o.getInt(ConfigKeys.CLOCK_SECONDS);
        o.getBoolean(ConfigKeys.BOB_ENABLED);
        o.getBoolean(ConfigKeys.LANDSCAPE_PAUSE);
        o.getBoolean(ConfigKeys.LOCKSCREEN_PAUSE);
        o.getString(ConfigKeys.ORDER_MODE);
        o.getJSONArray(ConfigKeys.WHITELIST);
        o.getBoolean(ConfigKeys.WHITELIST_SEEDED);
        o.getBoolean(ConfigKeys.POEMS_SEEDED);
        if (!(o.get(ConfigKeys.POEMS_JSON) instanceof String library)) {
            throw new JSONException("Invalid poem library field");
        }
        o.getString(ConfigKeys.HOLES_JSON);
        // 非字符串（对象/数组/数字）在快照层直接拒绝：org.json 的 getString 对非字符串
        // 的行为随实现不同（Android 容忍、JSON-java 抛错），显式 instanceof 保证两端一致，
        // 整包被拒后 SystemUI 保留上一次有效配置。
        if (o.has(ConfigKeys.ICON_OCCLUSION)
                && !(o.get(ConfigKeys.ICON_OCCLUSION) instanceof String)) {
            throw new JSONException("Invalid icon occlusion field");
        }
        o.getLong(ConfigKeys.CONFIG_REVISION);
        o.getBoolean(ConfigKeys.DEBUG_LOG);
        PoemConfig config = ConfigCodec.decodeObject(o);
        List<PoemItem> poems = config.poemsSeeded
                ? readLibrary(library)
                : PoemLibrary.defaults();
        return new ReadResult(new ConfigSnapshot(config,
                PoemLibrary.enabledOnly(PoemLibrary.dedupeById(poems)), digest));
    }

    private static List<PoemItem> readLibrary(String json) throws JSONException {
        var input = new org.json.JSONTokener(json);
        if (!(input.nextValue() instanceof JSONArray rows) || input.nextClean() != 0) {
            throw new JSONException("Expected a complete poem array");
        }
        var poems = new java.util.ArrayList<PoemItem>(rows.length());
        for (int i = 0; i < rows.length(); i++) {
            JSONObject row = rows.getJSONObject(i);
            if (!(row.opt("text") instanceof String body) || body.isEmpty()
                    || (row.has("id") && !(row.opt("id") instanceof String))
                    || (row.has("enabled") && !(row.opt("enabled") instanceof Boolean))) {
                throw new JSONException("Invalid poem at index " + i);
            }
            poems.add(PoemItem.fromJson(row));
        }
        return poems;
    }
}
