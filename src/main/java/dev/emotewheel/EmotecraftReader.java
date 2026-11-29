package dev.emotewheel;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Reads Emotecraft animations: the binary ".emotecraft" format and the older Emotecraft JSON. */
final class EmotecraftReader {
    private EmotecraftReader() {}

    private static final Set<String> KNOWN = Set.of("head", "body", "torso", "rightArm", "leftArm", "rightLeg", "leftLeg", "rightItem", "leftItem");
    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A};
    private static final String[] JSON_AXES = {"x", "y", "z", "pitch", "yaw", "roll", null, "bend"};
    private static final Map<String, float[]> DEF = Map.of(
            "head", new float[]{0, 0, 0}, "body", new float[]{0, 0, 0},
            "rightArm", new float[]{-5, 2, 0}, "leftArm", new float[]{5, 2, 0},
            "rightLeg", new float[]{-1.9f, 12, 0}, "leftLeg", new float[]{1.9f, 12, 0});

    static boolean looksLikeJson(String s) { return s.contains("\"moves\""); }

    private static int i32(byte[] d, int p) {
        return ((d[p] & 0xff) << 24) | ((d[p + 1] & 0xff) << 16) | ((d[p + 2] & 0xff) << 8) | (d[p + 3] & 0xff);
    }

    private static float f32(byte[] d, int p) { return Float.intBitsToFloat(i32(d, p)); }

    private static String norm(String bone) { return bone.equals("torso") ? "body" : bone; }

    // ---------------------------------------------------------------- binary
    static Anim readBinary(byte[] d) {
        int first = -1;
        for (int i = 8; i + 8 < d.length; i++) {
            int len = i32(d, i - 4), cnt = i32(d, i - 8);
            if (cnt < 1 || cnt > 16 || len < 3 || len > 16 || i + len > d.length) continue;
            if (KNOWN.contains(new String(d, i, len, StandardCharsets.US_ASCII))) { first = i; break; }
        }
        if (first < 0) return null;

        Anim a = new Anim();
        int bp = first - 8;
        int nb = i32(d, bp);
        int p = bp + 4, maxTick = 0;
        for (int b = 0; b < nb; b++) {
            if (p + 4 > d.length) break;
            int len = i32(d, p);
            if (len < 1 || len > 32 || p + 4 + len > d.length) break;
            String name = new String(d, p + 4, len, StandardCharsets.US_ASCII);
            p += 4 + len;
            Anim.Track[] tr = new Anim.Track[8];
            int ai = 0;
            while (ai < 8 && p < d.length) {
                if (d[p] == 1) {
                    int c = i32(d, p + 1);
                    if (c < 0 || c > 100000 || p + 5 + 9 * c > d.length) break;
                    Anim.Track t = new Anim.Track(c);
                    int q = p + 5;
                    for (int k = 0; k < c; k++) {
                        t.ticks[k] = i32(d, q);
                        t.values[k] = f32(d, q + 4);
                        t.ease[k] = d[q + 8] & 0xff;
                        maxTick = Math.max(maxTick, t.ticks[k]);
                        q += 9;
                    }
                    tr[ai++] = t;
                    p = q;
                } else if (d[p] == 0 && p + 5 <= d.length && (i32(d, p + 1) == 0 || i32(d, p + 1) == -1)) {
                    ai++; // axis not animated
                    p += 5;
                } else {
                    break;
                }
            }
            a.bones.put(norm(name), tr);
        }

        // header (format version 8): end tick, loop flag and return tick sit right before the bone table
        if (bp >= 16 && i32(d, 0) == 8) {
            int end = i32(d, bp - 12);
            if (end > 0 && end < 100000) a.endTick = end;
            a.loop = d[bp - 8] != 0;
            int ret = i32(d, bp - 7);
            if (ret >= 0 && ret < Math.max(1, a.endTick)) a.returnTick = ret;
        }
        if (a.endTick <= 0) a.endTick = maxTick;

        // text section: 0x01, int size, then three length-prefixed JSON strings (name, description, author)
        int metaEnd = p;
        for (int s = p; s + 16 < d.length; s++) {
            if (d[s] != 1) continue;
            int size = i32(d, s + 1);
            if (size < 6 || size > 65536 || s + 5 + size > d.length) continue;
            List<String> strs = new ArrayList<>();
            int idx = s + 5, end = s + 5 + size;
            boolean ok = true;
            while (idx + 4 <= end) {
                int l = i32(d, idx);
                if (l < 2 || idx + 4 + l > end || d[idx + 4] != '"' || d[idx + 4 + l - 1] != '"') { ok = false; break; }
                strs.add(unquote(new String(d, idx + 4, l, StandardCharsets.UTF_8)));
                idx += 4 + l;
            }
            if (ok && idx == end && !strs.isEmpty()) {
                a.name = strs.get(0);
                if (strs.size() > 1) a.description = strs.get(1);
                if (strs.size() > 2) a.author = strs.get(2);
                metaEnd = end;
                break;
            }
        }

        // embedded PNG icon
        int sig = indexOf(d, PNG, metaEnd);
        if (sig >= 0) {
            int q = sig + 8;
            while (q + 12 <= d.length) {
                int len = i32(d, q);
                boolean iend = d[q + 4] == 'I' && d[q + 5] == 'E' && d[q + 6] == 'N' && d[q + 7] == 'D';
                if (len < 0 || q + 12 + len > d.length) break;
                q += 12 + len;
                if (iend) { a.icon = Arrays.copyOfRange(d, sig, q); break; }
            }
        }
        return a;
    }

    private static String unquote(String s) {
        try { return JsonParser.parseString(s).getAsString(); }
        catch (Exception e) { return s.length() >= 2 ? s.substring(1, s.length() - 1) : s; }
    }

    private static int indexOf(byte[] d, byte[] pat, int from) {
        outer:
        for (int i = Math.max(0, from); i + pat.length <= d.length; i++) {
            for (int j = 0; j < pat.length; j++) if (d[i + j] != pat[j]) continue outer;
            return i;
        }
        return -1;
    }

    // ------------------------------------------------------------------ json
    static Anim readJson(String text) {
        JsonObject root = JsonParser.parseString(text).getAsJsonObject();
        JsonObject em = root.has("emote") && root.get("emote").isJsonObject() ? root.getAsJsonObject("emote") : root;
        Anim a = new Anim();
        a.name = str(root, "name");
        a.description = str(root, "description");
        a.author = str(root, "author");
        a.loop = bool(em, "isLoop");
        a.returnTick = num(em, "returnTick");
        a.endTick = num(em, "endTick");
        boolean deg = bool(em, "degrees");

        Map<String, Map<Integer, List<float[]>>> tmp = new HashMap<>();
        int maxTick = 0;
        JsonElement mv = em.get("moves");
        if (mv != null && mv.isJsonArray()) {
            for (JsonElement me : mv.getAsJsonArray()) {
                if (!me.isJsonObject()) continue;
                JsonObject m = me.getAsJsonObject();
                int tick = num(m, "tick");
                maxTick = Math.max(maxTick, tick);
                String easing = str(m, "easing");
                int ease = easing == null ? 2 : easing.equalsIgnoreCase("linear") ? 0 : easing.equalsIgnoreCase("constant") ? 1 : 2;
                for (Map.Entry<String, JsonElement> be : m.entrySet()) {
                    if (!be.getValue().isJsonObject() || !KNOWN.contains(be.getKey())) continue;
                    String bone = norm(be.getKey());
                    JsonObject o = be.getValue().getAsJsonObject();
                    float[] def = DEF.getOrDefault(bone, new float[]{0, 0, 0});
                    for (int ai = 0; ai < JSON_AXES.length; ai++) {
                        String key = JSON_AXES[ai];
                        if (key == null || !o.has(key) || !o.get(key).isJsonPrimitive()) continue;
                        float v = o.get(key).getAsFloat();
                        if (ai < 3) v += def[ai];            // JSON positions are relative to the default pose
                        else if (deg) v = (float) Math.toRadians(v);
                        tmp.computeIfAbsent(bone, k -> new HashMap<>())
                                .computeIfAbsent(ai, k -> new ArrayList<>())
                                .add(new float[]{tick, v, ease});
                    }
                }
            }
        }
        for (Map.Entry<String, Map<Integer, List<float[]>>> be : tmp.entrySet()) {
            Anim.Track[] tr = new Anim.Track[8];
            for (Map.Entry<Integer, List<float[]>> ae : be.getValue().entrySet()) {
                List<float[]> keys = ae.getValue();
                keys.sort(Comparator.comparingDouble(k -> k[0]));
                Anim.Track t = new Anim.Track(keys.size());
                for (int i = 0; i < keys.size(); i++) {
                    t.ticks[i] = (int) keys.get(i)[0];
                    t.values[i] = keys.get(i)[1];
                    t.ease[i] = (int) keys.get(i)[2];
                }
                tr[ae.getKey()] = t;
            }
            a.bones.put(be.getKey(), tr);
        }
        if (a.endTick <= 0) a.endTick = maxTick;
        return a;
    }

    private static String str(JsonObject o, String k) {
        return o.has(k) && o.get(k).isJsonPrimitive() ? o.get(k).getAsString() : null;
    }

    private static int num(JsonObject o, String k) {
        return o.has(k) && o.get(k).isJsonPrimitive() ? o.get(k).getAsInt() : 0;
    }

    private static boolean bool(JsonObject o, String k) {
        return o.has(k) && o.get(k).isJsonPrimitive() && o.get(k).getAsBoolean();
    }
}
