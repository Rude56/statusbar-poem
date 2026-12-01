package io.github.rude56.poemstatus;

import org.json.JSONArray;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;

public final class PoemItem {
    public final String id;
    public final String text;

    public final boolean enabled;

    public final int charCount;

    public PoemItem(String id, String text, boolean enabled) {
        this.text = text == null ? "" : text.trim();
        this.id = (id == null || id.isEmpty()) ? stableId(this.text) : id;
        this.enabled = enabled;
        this.charCount = this.text.codePointCount(0, this.text.length());
    }

    public PoemItem withEnabled(boolean value) {
        return new PoemItem(id, text, value);
    }

    public JSONObject toJson() {
        JSONObject o = new JSONObject();
        try {
            o.put("id", id);
            o.put("text", text);
            o.put("enabled", enabled);
        } catch (Throwable ignored) {

        }
        return o;
    }

    public static PoemItem fromJson(JSONObject o) {
        if (o == null) {
            return null;
        }
        String text = o.optString("text", "");
        if (text.trim().isEmpty()) {
            return null;
        }
        return new PoemItem(
                o.optString("id", ""),
                text,
                o.optBoolean("enabled", true));
    }

    public static String listToJson(List<PoemItem> items) {
        JSONArray out = new JSONArray();
        if (items != null) {
            for (PoemItem poem : items) {
                if (poem != null && !poem.text.isEmpty()) out.put(poem.toJson());
            }
        }
        return out.toString();
    }

    public static List<PoemItem> listFromJson(String json) {
        if (json == null || json.isBlank()) return new ArrayList<>();
        try {
            return listFromArray(new JSONArray(json));
        } catch (org.json.JSONException ignored) {
            return new ArrayList<>();
        }
    }

    static List<PoemItem> listFromArray(JSONArray arr) {
        List<PoemItem> out = new ArrayList<>(arr.length());
        for (int i = 0; i < arr.length(); i++) {
            PoemItem poem = fromJson(arr.optJSONObject(i));
            if (poem != null) out.add(poem);
        }
        return out;
    }

    public static String stableId(String text) {
        String raw = text == null ? "" : text.trim();
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(raw.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(20);
            for (int i = 0; i < 10; i++) {
                sb.append(Character.forDigit((digest[i] >> 4) & 0xF, 16));
                sb.append(Character.forDigit(digest[i] & 0xF, 16));
            }
            return sb.toString();
        } catch (Throwable ignored) {
            return "h" + Integer.toHexString(raw.hashCode());
        }
    }
}
