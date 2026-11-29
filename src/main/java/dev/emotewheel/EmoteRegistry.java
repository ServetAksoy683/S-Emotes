package dev.emotewheel;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import javax.imageio.ImageIO;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

/** Scans the emotes folder (images, yml/json definitions, zip packs) and builds the emote list. */
public final class EmoteRegistry {
    private static final Set<String> IMG = Set.of("png", "jpg", "jpeg", "gif", "bmp", "wbmp");
    private static final Set<String> DEF = Set.of("yml", "yaml", "json");
    private static final Set<String> EC = Set.of("emotecraft");

    private record Res(String path, byte[] data) {}

    private final EmoteWheelPlugin pl;
    private final Map<String, Emote> emotes = new LinkedHashMap<>();
    private volatile long signature;

    public EmoteRegistry(EmoteWheelPlugin pl) { this.pl = pl; }

    private File dir() { return new File(pl.getDataFolder(), pl.getConfig().getString("emotes.folder", "emotes")); }

    public Collection<Emote> all() { return emotes.values(); }
    public Emote get(String id) { return id == null ? null : emotes.get(id.toLowerCase(Locale.ROOT)); }
    public boolean changed() { return sig(dir()) != signature; }

    public void load() {
        emotes.clear();
        File dir = dir();
        if (!dir.exists()) { dir.mkdirs(); DefaultEmotes.generate(pl, dir); }
        DefaultEmotes.ensureMotion(pl, dir);
        List<Res> res = new ArrayList<>();
        collect(dir, res);
        Map<String, Res> idx = new HashMap<>();
        for (Res r : res) idx.put(r.path().toLowerCase(Locale.ROOT), r);
        Set<String> used = new HashSet<>();
        Set<String> skip = new HashSet<>();
        for (Res r : res) if (EC.contains(ext(r.path()))) loadEmotecraft(r, idx, used, skip);
        for (Res r : res) if (DEF.contains(ext(r.path())) && !skip.contains(r.path().toLowerCase(Locale.ROOT))) parseDef(r, idx, used, skip);
        for (Res r : res) {
            if (!IMG.contains(ext(r.path())) || used.contains(r.path().toLowerCase(Locale.ROOT))) continue;
            String id = norm(baseName(r.path()));
            if (emotes.containsKey(id)) continue;
            Emote e = fresh(id, null, r.path());
            attach(e, r);
            if (e.hasImage()) emotes.put(id, e);
        }
        signature = sig(dir);
        pl.getLogger().info(emotes.size() + " emote yüklendi.");
    }

    private void parseDef(Res r, Map<String, Res> idx, Set<String> used, Set<String> skip) {
        String text = new String(r.data(), StandardCharsets.UTF_8);
        if (ext(r.path()).equals("json") && EmotecraftReader.looksLikeJson(text)) { loadEmotecraftJson(r, text, idx, used, skip); return; }
        YamlConfiguration y = new YamlConfiguration();
        try { y.loadFromString(text); }
        catch (Exception ex) { pl.getLogger().warning(r.path() + " okunamadı: " + ex.getMessage()); return; }
        String dir = parent(r.path());
        if (y.isConfigurationSection("emotes")) {
            ConfigurationSection root = y.getConfigurationSection("emotes");
            for (String k : root.getKeys(false)) {
                ConfigurationSection s = root.getConfigurationSection(k);
                if (s != null) build(norm(k), s, dir, null, idx, used, r.path());
            }
        } else {
            String noExt = r.path().substring(0, r.path().lastIndexOf('.'));
            build(norm(y.getString("id", baseName(r.path()))), y, dir, noExt, idx, used, r.path());
        }
    }

    private void build(String id, ConfigurationSection s, String dir, String sidecar, Map<String, Res> idx, Set<String> used, String src) {
        Emote e = fresh(id, s, src);
        Res ir = null;
        String img = s.getString("image");
        if (img != null) ir = find(idx, dir, img);
        if (ir == null && sidecar != null) ir = withExt(idx, sidecar);
        if (ir == null) ir = withExt(idx, dir + id);
        if (ir != null) { used.add(ir.path().toLowerCase(Locale.ROOT)); attach(e, ir); }
        if (!e.hasImage() && e.text == null) { pl.getLogger().warning(src + " -> '" + id + "' için resim veya text bulunamadı, atlandı."); return; }
        emotes.put(id, e);
    }

    private Emote fresh(String id, ConfigurationSection s, String src) {
        var c = pl.getConfig();
        Emote e = new Emote(id);
        e.source = src;
        e.name = pretty(id);
        e.free = c.getBoolean("emotes.free-by-default", false);
        e.duration = c.getInt("emotes.default-duration-ticks", 60);
        if (s == null) return e;
        e.name = s.getString("name", e.name);
        e.description = s.isList("description") ? String.join("\n", s.getStringList("description")) : s.getString("description", "");
        e.free = s.getBoolean("free", e.free);
        e.permission = s.getString("permission");
        e.text = s.getString("text");
        e.sound = s.getString("sound");
        e.volume = (float) s.getDouble("volume", 1);
        e.pitch = (float) s.getDouble("pitch", 1);
        e.duration = s.getInt("duration", e.duration);
        e.particleCount = s.getInt("particle-count", 5);
        for (String a : s.getStringList("actions")) e.actions.add(a.toLowerCase(Locale.ROOT));
        String p = s.getString("particle");
        if (p != null) {
            try { e.particle = Particle.valueOf(p.toUpperCase(Locale.ROOT)); }
            catch (IllegalArgumentException ex) { pl.getLogger().warning(src + ": bilinmeyen particle " + p); }
        }
        Material m = Material.matchMaterial(s.getString("icon", ""));
        if (m != null) e.fallbackIcon = m;
        List<Map<?, ?>> tl = s.getMapList("timeline");
        String pose = s.getString("pose");
        if (pose != null) { Emote.Step ps = new Emote.Step(); ps.pose = pose; e.timeline.add(ps); }
        for (Map<?, ?> mp : tl) addSteps(e, mp);
        e.timeline.sort(Comparator.comparingInt((Emote.Step x) -> x.at));
        e.motion = !e.timeline.isEmpty();
        e.bubble = s.getBoolean("bubble", !e.motion);
        if (e.motion && !s.contains("duration")) {
            int lastAt = e.timeline.get(e.timeline.size() - 1).at;
            e.duration = lastAt > 0 ? lastAt + 20 : 0;
        }
        return e;
    }

    // ---- Emotecraft files ----
    private void loadEmotecraft(Res r, Map<String, Res> idx, Set<String> used, Set<String> skip) {
        Anim an;
        try { an = EmotecraftReader.readBinary(r.data()); }
        catch (Exception ex) { pl.getLogger().warning(r.path() + " okunamadi: " + ex); return; }
        if (an == null || an.bones.isEmpty()) { pl.getLogger().warning(r.path() + ": Emotecraft animasyonu taninmadi (desteklenmeyen surum?)"); return; }
        finishAnim(an, r.path(), idx, used, skip);
    }

    private void loadEmotecraftJson(Res r, String text, Map<String, Res> idx, Set<String> used, Set<String> skip) {
        Anim an;
        try { an = EmotecraftReader.readJson(text); }
        catch (Exception ex) { pl.getLogger().warning(r.path() + " okunamadi: " + ex); return; }
        if (an.bones.isEmpty()) { pl.getLogger().warning(r.path() + ": hareket bulunamadi"); return; }
        finishAnim(an, r.path(), idx, used, skip);
    }

    /** Builds an emote from a parsed animation. Optional "<name>.yml" next to the file overrides name, free, sound, duration ... */
    private void finishAnim(Anim an, String src, Map<String, Res> idx, Set<String> used, Set<String> skip) {
        String noExt = src.substring(0, src.lastIndexOf('.'));
        String id = norm(baseName(src));
        if (emotes.containsKey(id)) { pl.getLogger().warning(src + ": '" + id + "' adi zaten var, atlandi."); return; }
        ConfigurationSection sc = null;
        for (String ye : new String[]{".yml", ".yaml", ".json"}) {
            Res yr = idx.get((noExt + ye).toLowerCase(Locale.ROOT));
            if (yr == null || yr.path().equalsIgnoreCase(src)) continue;
            try {
                YamlConfiguration y = new YamlConfiguration();
                y.loadFromString(new String(yr.data(), StandardCharsets.UTF_8));
                sc = y;
                skip.add(yr.path().toLowerCase(Locale.ROOT));
                break;
            } catch (Exception ignored) { }
        }
        Emote e = fresh(id, sc, src);
        var mini = net.kyori.adventure.text.minimessage.MiniMessage.miniMessage();
        if ((sc == null || !sc.contains("name")) && an.name != null && !an.name.isBlank()) e.name = mini.escapeTags(an.name);
        if (sc == null || !sc.contains("description")) {
            String desc = an.description == null ? "" : an.description;
            if (an.author != null && !an.author.isBlank()) desc = (desc.isEmpty() ? "" : desc + "\n") + "by " + an.author;
            e.description = mini.escapeTags(desc);
        }
        e.anim = an;
        e.motion = true;
        e.bubble = sc != null && sc.getBoolean("bubble", false);
        if (sc == null || !sc.contains("duration")) e.duration = an.loop ? 0 : Math.max(20, an.endTick + 10);

        Res ir = null;
        String img = sc == null ? null : sc.getString("image");
        if (img != null) ir = find(idx, parent(src), img);
        if (ir == null) ir = withExt(idx, noExt);
        try {
            if (ir != null) { used.add(ir.path().toLowerCase(Locale.ROOT)); attach(e, ir); }
            else if (an.icon != null) e.texture = ImageUtil.strip(List.of(ImageIO.read(new ByteArrayInputStream(an.icon))));
        } catch (Exception ex) {
            pl.getLogger().warning(src + ": ikon okunamadi: " + ex.getMessage());
        }
        if (!e.hasImage()) {
            try { e.texture = ImageUtil.strip(List.of(DefaultEmotes.genericIcon())); } catch (Exception ignored) { }
        }
        emotes.put(id, e);
    }

    private void addSteps(Emote e, Map<?, ?> m) {
        int at = intOf(m, "at", 0), every = intOf(m, "every", 0);
        int times = every > 0 ? Math.max(1, intOf(m, "times", 1)) : 1;
        for (int k = 0; k < times; k++) {
            Emote.Step st = new Emote.Step();
            st.at = at + k * every;
            st.pose = strOf(m, "pose");
            st.swing = strOf(m, "swing");
            st.sound = strOf(m, "sound");
            st.particle = strOf(m, "particle");
            st.yaw = dblOf(m, "yaw");
            st.pitch = dblOf(m, "pitch");
            st.jump = dblOf(m, "jump");
            st.over = intOf(m, "over", 1);
            e.timeline.add(st);
        }
    }

    private static int intOf(Map<?, ?> m, String k, int d) { Object o = m.get(k); return o instanceof Number n ? n.intValue() : d; }
    private static Double dblOf(Map<?, ?> m, String k) { Object o = m.get(k); return o instanceof Number n ? n.doubleValue() : null; }
    private static String strOf(Map<?, ?> m, String k) { Object o = m.get(k); return o == null ? null : String.valueOf(o); }

    private void attach(Emote e, Res r) {
        try {
            List<BufferedImage> frames;
            if (ext(r.path()).equals("gif")) {
                ImageUtil.Gif g = ImageUtil.readGif(r.data(), pl.getConfig().getInt("emotes.max-frames", 24));
                frames = g.frames();
                e.frameDelay = g.delayTicks();
            } else {
                BufferedImage bi = ImageIO.read(new ByteArrayInputStream(r.data()));
                if (bi == null) throw new IOException("desteklenmeyen/bozuk resim");
                frames = List.of(bi);
            }
            e.frameTime = frames.size() > 1 ? Math.max(1, e.frameDelay) : 0;
            e.texture = ImageUtil.strip(frames);
        } catch (Exception ex) {
            pl.getLogger().warning(r.path() + " yüklenemedi: " + ex.getMessage());
        }
    }

    private void collect(File dir, List<Res> out) {
        Path root = dir.toPath();
        try (Stream<Path> s = Files.walk(root)) {
            for (Path p : s.filter(Files::isRegularFile).toList()) {
                String rel = root.relativize(p).toString().replace('\\', '/');
                String ext = ext(rel);
                if (ext.equals("zip")) readZip(p.toFile(), rel, out);
                else if (IMG.contains(ext) || DEF.contains(ext) || EC.contains(ext)) out.add(new Res(rel, Files.readAllBytes(p)));
            }
        } catch (IOException ex) {
            pl.getLogger().warning("Emote klasörü okunamadı: " + ex.getMessage());
        }
    }

    private void readZip(File f, String rel, List<Res> out) {
        try (ZipInputStream z = new ZipInputStream(new FileInputStream(f))) {
            ZipEntry en;
            while ((en = z.getNextEntry()) != null) {
                if (en.isDirectory()) continue;
                String name = en.getName().replace('\\', '/');
                String ext = ext(name);
                if (name.contains("..") || (!IMG.contains(ext) && !DEF.contains(ext) && !EC.contains(ext))) continue;
                out.add(new Res(rel + "/" + name, z.readAllBytes()));
            }
        } catch (IOException ex) {
            pl.getLogger().warning(rel + " açılamadı: " + ex.getMessage());
        }
    }

    private Res find(Map<String, Res> idx, String dir, String name) {
        String n = name.replace('\\', '/').toLowerCase(Locale.ROOT);
        Res r = idx.get(dir + n);
        if (r == null) r = idx.get(n);
        if (r != null) return r;
        String file = n.substring(n.lastIndexOf('/') + 1);
        for (Map.Entry<String, Res> en : idx.entrySet())
            if (en.getKey().equals(file) || en.getKey().endsWith("/" + file)) return en.getValue();
        return null;
    }

    private Res withExt(Map<String, Res> idx, String noExt) {
        for (String e : IMG) {
            Res r = idx.get((noExt + "." + e).toLowerCase(Locale.ROOT));
            if (r != null) return r;
        }
        return null;
    }

    private long sig(File dir) {
        long h = 17;
        try (Stream<Path> s = Files.walk(dir.toPath())) {
            for (Path p : s.filter(Files::isRegularFile).toList()) {
                h = h * 31 + p.toString().hashCode();
                h = h * 31 + p.toFile().length();
                h = h * 31 + p.toFile().lastModified();
            }
        } catch (IOException ignored) {}
        return h;
    }

    private static String ext(String p) { int i = p.lastIndexOf('.'); return i < 0 ? "" : p.substring(i + 1).toLowerCase(Locale.ROOT); }
    private static String parent(String p) { int i = p.lastIndexOf('/'); return i < 0 ? "" : p.substring(0, i + 1).toLowerCase(Locale.ROOT); }
    private static String baseName(String p) {
        String f = p.substring(p.lastIndexOf('/') + 1);
        int i = f.lastIndexOf('.');
        return i < 0 ? f : f.substring(0, i);
    }
    private static String norm(String s) { return s.toLowerCase(Locale.ROOT).trim().replaceAll("[^a-z0-9_-]+", "_"); }
    private static String pretty(String id) {
        String s = id.replace('_', ' ').replace('-', ' ');
        return s.isEmpty() ? id : Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }
}
