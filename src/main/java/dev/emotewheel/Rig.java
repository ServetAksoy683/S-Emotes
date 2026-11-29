package dev.emotewheel;

import com.destroystokyo.paper.profile.ProfileProperty;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.awt.image.BufferedImage;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import javax.imageio.ImageIO;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Display;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.LeatherArmorMeta;
import org.bukkit.inventory.meta.SkullMeta;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Transformation;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * Plays a skeletal animation on vanilla clients: the player is hidden and replaced by a rig of display entities
 * (real head from the player's skin, limbs coloured from the skin). Model space = Minecraft player model
 * (pixels, y down, origin at the neck); parts are driven by the animation's bones.
 */
final class Rig {
    private static final Map<String, float[]> DEF = Map.of(
            "head", new float[]{0, 0, 0}, "body", new float[]{0, 0, 0},
            "rightArm", new float[]{-5, 2, 0}, "leftArm", new float[]{5, 2, 0},
            "rightLeg", new float[]{-1.9f, 12, 0}, "leftLeg", new float[]{1.9f, 12, 0});
    private static final float[] ZERO = {0, 0, 0};
    private static final int[] DEFAULT_COLORS = {0x1EB8B8, 0x1EB8B8, 0xC69C77, 0x1EB8B8, 0xC69C77, 0x3B4BA0, 0x3B4BA0, 0x3B4BA0, 0x3B4BA0};
    private static final Map<UUID, int[]> CACHE = new ConcurrentHashMap<>();

    private static final class Part {
        final String bone;
        final boolean lower;
        final float cx, cy, w, h, d, joint;
        final int colorIdx;
        ItemDisplay display;

        Part(String bone, boolean lower, float cx, float cy, float w, float h, float d, float joint, int colorIdx) {
            this.bone = bone; this.lower = lower; this.cx = cx; this.cy = cy;
            this.w = w; this.h = h; this.d = d; this.joint = joint; this.colorIdx = colorIdx;
        }
    }

    private final EmoteWheelPlugin pl;
    private final Player p;
    private final Anim an;
    private final List<Part> parts = new ArrayList<>();
    private final Quaternionf rootRot;
    private final float headScale;
    private final int interp;
    private final boolean hide;
    private boolean alive = true, addedInvis;
    private int[] colors;

    Rig(EmoteWheelPlugin pl, Player p, Anim an) {
        this.pl = pl; this.p = p; this.an = an;
        this.headScale = (float) pl.getConfig().getDouble("rig.head-scale", 1.0);
        this.interp = pl.getConfig().getInt("rig.interpolation", 2);
        this.hide = pl.getConfig().getBoolean("rig.hide-player", true);
        this.rootRot = new Quaternionf().rotationY((float) Math.toRadians(-p.getLocation().getYaw()));
        this.colors = CACHE.getOrDefault(p.getUniqueId(), DEFAULT_COLORS);

        //                bone,       lower, cx, cy,  w, h, d, joint, colour
        parts.add(new Part("head",     false,  0, -4, 8, 8, 8, 0, -1));
        parts.add(new Part("body",     false,  0,  6, 8, 12, 4, 0, 0));
        parts.add(new Part("rightArm", false, -1,  1, 4, 6, 4, 0, 1));
        parts.add(new Part("rightArm", true,  -1,  3, 4, 6, 4, 4, 2));
        parts.add(new Part("leftArm",  false,  1,  1, 4, 6, 4, 0, 3));
        parts.add(new Part("leftArm",  true,   1,  3, 4, 6, 4, 4, 4));
        parts.add(new Part("rightLeg", false,  0,  3, 4, 6, 4, 0, 5));
        parts.add(new Part("rightLeg", true,   0,  3, 4, 6, 4, 6, 6));
        parts.add(new Part("leftLeg",  false,  0,  3, 4, 6, 4, 0, 7));
        parts.add(new Part("leftLeg",  true,   0,  3, 4, 6, 4, 6, 8));

        Location base = p.getLocation();
        for (Part pt : parts) {
            ItemStack item = pt.bone.equals("head") ? headItem() : box(colors[pt.colorIdx]);
            pt.display = base.getWorld().spawn(base, ItemDisplay.class, x -> {
                x.setPersistent(false);
                x.setItemStack(item);
                x.setBrightness(new Display.Brightness(15, 15));
                x.setTransformation(new Transformation(new Vector3f(), new Quaternionf(), new Vector3f(0f, 0f, 0f), new Quaternionf()));
            });
        }
        if (hide) {
            for (Player v : Bukkit.getOnlinePlayers()) if (!v.equals(p)) v.hideEntity(pl, p);
            refreshInvisibility();
        }
        update(0, 0);
        loadColors();
    }

    // ------------------------------------------------------------ per tick
    void tick(int t) {
        if (!alive) return;
        if (hide && t % 20 == 0) refreshInvisibility();
        update(t, interp);
    }

    private void update(int t, int interpolation) {
        double tk = an.loopTick(t);
        float[] bp = pivot("body", tk);
        Quaternionf br = rot("body", tk);
        Vector3f pbDef = w(0, 0, 0);
        Vector3f pb = w(bp[0], bp[1], bp[2]);
        for (Part pt : parts) {
            float[] pv = pivot(pt.bone, tk);
            Vector3f pw = w(pv[0], pv[1], pv[2]);
            Quaternionf rw = rot(pt.bone, tk);
            if (pt.bone.equals("body")) {
                pw = new Vector3f(pb);
            } else if (pt.bone.equals("head") || pt.bone.endsWith("Arm")) {
                // head and arms follow the torso
                pw = br.transform(new Vector3f(pw).sub(pbDef)).add(pb);
                rw = new Quaternionf(br).mul(rw);
            }
            Vector3f center;
            Quaternionf rotPart;
            if (pt.lower) {
                float bend = (float) an.value(pt.bone, 7, tk, 0);
                Vector3f joint = rw.transform(new Vector3f(0, -pt.joint / 16f, 0)).add(pw);
                rotPart = new Quaternionf(rw).rotateX(bend);
                center = rotPart.transform(new Vector3f(pt.cx / 16f, -pt.cy / 16f, 0)).add(joint);
            } else {
                rotPart = rw;
                center = rw.transform(new Vector3f(pt.cx / 16f, -pt.cy / 16f, 0)).add(pw);
            }
            Vector3f translation = rootRot.transform(center);
            Quaternionf rotation = new Quaternionf(rootRot).mul(rotPart);
            Vector3f scale = pt.bone.equals("head") ? new Vector3f(headScale) : new Vector3f(pt.w / 16f, pt.h / 16f, pt.d / 16f);
            Util.anim(pt.display, new Transformation(translation, rotation, scale, new Quaternionf()), interpolation);
        }
    }

    /** Model pixels (y down, origin at the neck) to blocks relative to the feet (y up, +z forward). */
    private static Vector3f w(float x, float y, float z) {
        return new Vector3f(x / 16f, 24f / 16f - y / 16f, -z / 16f);
    }

    private float[] pivot(String bone, double tk) {
        float[] d = DEF.getOrDefault(bone, ZERO);
        return new float[]{(float) an.value(bone, 0, tk, d[0]), (float) an.value(bone, 1, tk, d[1]), (float) an.value(bone, 2, tk, d[2])};
    }

    private Quaternionf rot(String bone, double tk) {
        float pitch = (float) an.value(bone, 3, tk, 0), yaw = (float) an.value(bone, 4, tk, 0), roll = (float) an.value(bone, 5, tk, 0);
        return new Quaternionf().rotationZYX(-roll, -yaw, pitch);
    }

    // ------------------------------------------------------------ visuals
    private ItemStack headItem() {
        ItemStack it = new ItemStack(Material.PLAYER_HEAD);
        it.editMeta(SkullMeta.class, m -> m.setPlayerProfile(p.getPlayerProfile()));
        return it;
    }

    private static ItemStack box(int rgb) {
        ItemStack it = new ItemStack(Material.LEATHER_HORSE_ARMOR);
        it.editMeta(LeatherArmorMeta.class, m -> {
            m.setColor(Color.fromRGB(rgb & 0xFFFFFF));
            m.setItemModel(NamespacedKey.fromString(PackService.NS + ":rig_box"));
        });
        return it;
    }

    private void applyColors() {
        for (Part pt : parts) if (!pt.bone.equals("head")) pt.display.setItemStack(box(colors[pt.colorIdx]));
    }

    private void refreshInvisibility() {
        // short, constantly refreshed effect: it can never get stuck on the player after a crash
        if (!p.hasPotionEffect(PotionEffectType.INVISIBILITY)) addedInvis = true;
        if (addedInvis) p.addPotionEffect(new PotionEffect(PotionEffectType.INVISIBILITY, 100, 0, false, false, false));
    }

    // ------------------------------------------------------- skin colours
    private void loadColors() {
        UUID id = p.getUniqueId();
        if (CACHE.containsKey(id)) return;
        String url = skinUrl();
        if (url == null) return;
        Bukkit.getScheduler().runTaskAsynchronously(pl, () -> {
            try {
                BufferedImage img = ImageIO.read(new URL(url));
                if (img == null) return;
                int[] res = sample(img);
                CACHE.put(id, res);
                Bukkit.getScheduler().runTask(pl, () -> {
                    if (alive) { colors = res; applyColors(); }
                });
            } catch (Exception ignored) { }
        });
    }

    private String skinUrl() {
        try {
            for (ProfileProperty pr : p.getPlayerProfile().getProperties()) {
                if (!pr.getName().equals("textures")) continue;
                String json = new String(Base64.getDecoder().decode(pr.getValue()), StandardCharsets.UTF_8);
                JsonObject o = JsonParser.parseString(json).getAsJsonObject();
                return o.getAsJsonObject("textures").getAsJsonObject("SKIN").get("url").getAsString();
            }
        } catch (Exception ignored) { }
        return null;
    }

    private static int[] sample(BufferedImage s) {
        boolean legacy = s.getHeight() < 64;
        int lx = legacy ? 44 : 36, ly = legacy ? 20 : 52;
        int gx = legacy ? 4 : 20, gy = legacy ? 20 : 52;
        return new int[]{
                avg(s, 20, 20, 8, 12),
                avg(s, 44, 20, 4, 6), avg(s, 44, 26, 4, 6),
                avg(s, lx, ly, 4, 6), avg(s, lx, ly + 6, 4, 6),
                avg(s, 4, 20, 4, 6), avg(s, 4, 26, 4, 6),
                avg(s, gx, gy, 4, 6), avg(s, gx, gy + 6, 4, 6)};
    }

    private static int avg(BufferedImage s, int x, int y, int w, int h) {
        long r = 0, g = 0, b = 0;
        int n = 0;
        for (int yy = y; yy < y + h && yy < s.getHeight(); yy++) {
            for (int xx = x; xx < x + w && xx < s.getWidth(); xx++) {
                int px = s.getRGB(xx, yy);
                if ((px >>> 24) < 128) continue;
                r += (px >> 16) & 0xff; g += (px >> 8) & 0xff; b += px & 0xff;
                n++;
            }
        }
        return n == 0 ? 0x808080 : (int) (((r / n) << 16) | ((g / n) << 8) | (b / n));
    }

    // -------------------------------------------------------------- stop
    void stop() {
        if (!alive) return;
        alive = false;
        for (Part pt : parts) if (pt.display != null) pt.display.remove();
        if (hide) {
            for (Player v : Bukkit.getOnlinePlayers()) if (!v.equals(p)) v.showEntity(pl, p);
            if (addedInvis) p.removePotionEffect(PotionEffectType.INVISIBILITY);
        }
    }
}
