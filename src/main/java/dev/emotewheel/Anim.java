package dev.emotewheel;

import java.util.HashMap;
import java.util.Map;

/** Skeletal keyframe animation (Emotecraft style). Positions in model pixels, angles in radians. */
public final class Anim {
    /** Axis order inside a bone: position, rotation, then bend direction and bend angle. */
    public static final String[] AXES = {"x", "y", "z", "pitch", "yaw", "roll", "bendDir", "bend"};

    public static final class Track {
        public final int[] ticks;
        public final float[] values;
        public final int[] ease;

        public Track(int n) { ticks = new int[n]; values = new float[n]; ease = new int[n]; }
    }

    public String name, description, author;
    public byte[] icon;
    public int endTick, returnTick;
    public boolean loop;
    public final Map<String, Track[]> bones = new HashMap<>();

    Track track(String bone, int axis) {
        Track[] t = bones.get(bone);
        return t == null || axis < 0 || axis >= t.length ? null : t[axis];
    }

    double value(String bone, int axis, double tick, double def) {
        Track t = track(bone, axis);
        if (t == null || t.ticks.length == 0) return def;
        int n = t.ticks.length;
        if (tick <= t.ticks[0]) return t.values[0];
        if (tick >= t.ticks[n - 1]) return t.values[n - 1];
        int i = 0;
        while (i < n - 2 && tick >= t.ticks[i + 1]) i++;
        double span = t.ticks[i + 1] - t.ticks[i];
        double f = span <= 0 ? 1 : (tick - t.ticks[i]) / span;
        return t.values[i] + (t.values[i + 1] - t.values[i]) * ease(t.ease[i + 1], f);
    }

    /** 0 = linear, 1 = constant (hold), anything else = smooth in/out. */
    private static double ease(int id, double f) {
        return switch (id) {
            case 0 -> f;
            case 1 -> 0;
            default -> f * f * (3 - 2 * f);
        };
    }

    double loopTick(double t) {
        if (!loop || endTick <= 0 || t < endTick) return t;
        int len = Math.max(1, endTick - returnTick);
        return returnTick + ((t - endTick) % len);
    }
}
